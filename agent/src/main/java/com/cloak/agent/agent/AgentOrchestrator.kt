package com.cloak.agent.agent

import com.cloak.agent.ai.ChatRole
import com.cloak.agent.ai.ChatTurn
import com.cloak.agent.ai.DecisionRequest
import com.cloak.agent.ai.ModelDecision
import com.cloak.agent.ai.ToolCallingEngine
import com.cloak.agent.ai.ToolCatalog
import com.cloak.agent.domain.model.AgentState
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.PendingApproval
import com.cloak.agent.domain.model.Plan
import com.cloak.agent.domain.model.PlannedStep
import com.cloak.agent.domain.model.StepRecord
import com.cloak.agent.domain.model.StepState
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskOutcome
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.domain.model.ToolLogEntry
import com.cloak.agent.domain.model.ToolOutcome
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolRegistry
import com.cloak.agent.tools.ToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Runs one task at a time and owns the task state machine:
 *
 *   IDLE -> PLANNING -> RUNNING_STEP <-> WAITING_APPROVAL -> DONE | FAILED | CANCELLED
 *
 * Guarantees:
 * - a tool is only called by name through [ToolRegistry], with validated arguments,
 * - a step is retried only for retryable errors and only up to maxRetries,
 * - every step has a timeout, every task has a timeout,
 * - the same tool + arguments pair does not run twice in one task,
 * - every step, tool call and message is written to the [ExecutionRecorder],
 * - success is reported only from a tool result, never from the plan.
 */
class AgentOrchestrator(
    private val engine: LocalAiEngine,
    private val registry: ToolRegistry,
    private val recorder: ExecutionRecorder,
    private val approvalGate: ApprovalGate = ApprovalGate.DENY_ALL,
    limits: ExecutionLimits = ExecutionLimits(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val toolContextFactory: (Long) -> ToolContext = { ToolContext() },
    /** Picks the engine at task start (phase 4). Defaults to the fixed engine. */
    private val engineProvider: suspend () -> LocalAiEngine = { engine },
    /** Builds the bounded memory block for a request (phase 5). */
    private val memoryProvider: suspend (String) -> String? = { null },
    /** Prior turns of the conversation, used to continue it. */
    private val historyProvider: suspend (Long?) -> List<ChatTurn> = { emptyList() },
    /** Runs automatic memory extraction after a successful task. */
    private val taskMemoryHook: TaskMemoryHook? = null,
    /** JSON snapshot of the generation settings, stored with the conversation. */
    private val engineSettings: suspend () -> String = { "{}" },
    /** Cache and model cleanup after a task, usually on the IO dispatcher. */
    private val taskCleanup: suspend () -> Unit = {},
) {

    @Volatile
    private var activeEngine: LocalAiEngine? = null

    @Volatile
    private var limits: ExecutionLimits = limits

    private val _state = MutableStateFlow(AgentState())
    val state: StateFlow<AgentState> = _state.asStateFlow()

    private val runLock = Mutex()

    @Volatile
    private var activeJob: Job? = null

    val currentLimits: ExecutionLimits get() = limits

    fun updateLimits(newLimits: ExecutionLimits) {
        limits = newLimits
    }

    /** Starts a task in [scope] and returns its job, so the UI can cancel it. */
    fun start(scope: CoroutineScope, request: TaskRequest): Job {
        val job = scope.launch { runTask(request) }
        activeJob = job
        job.invokeOnCompletion { if (activeJob === job) activeJob = null }
        return job
    }

    /** Stops the running task at the next suspension point. */
    fun cancel() {
        runCatching { activeEngine?.cancelGeneration() }
        activeJob?.cancel()
    }

    suspend fun runTask(request: TaskRequest): TaskOutcome {
        if (!runLock.tryLock()) {
            return TaskOutcome.Rejected("A task is already running. Stop it before you start another.")
        }

        var taskId: Long? = null
        try {
            val startedAt = clock()
            val activeTaskId = recorder.startTask(request, limits, startedAt)
            taskId = activeTaskId
            _state.value = AgentState(
                taskId = activeTaskId,
                conversationId = request.conversationId,
                status = TaskStatus.PLANNING,
                instruction = request.instruction,
            )

            val selectedEngine = try {
                engineProvider()
            } catch (error: Exception) {
                return finish(
                    taskId = activeTaskId,
                    status = TaskStatus.FAILED,
                    answer = null,
                    error = "The engine could not start: ${error.message}",
                )
            }
            activeEngine = selectedEngine
            runCatching {
                recorder.noteEngine(
                    conversationId = request.conversationId,
                    engineId = selectedEngine.id,
                    engineName = selectedEngine.displayName,
                    settingsJson = engineSettings(),
                )
            }

            return try {
                withTimeout(limits.taskTimeoutMs) { executeTask(selectedEngine, request, activeTaskId) }
            } catch (timeout: TimeoutCancellationException) {
                val message = "The task timed out after ${limits.taskTimeoutMs} ms."
                _state.update { state ->
                    state.copy(
                        streamingText = "",
                        steps = state.steps.map { step ->
                            if (step.status == StepStatus.RUNNING || step.status == StepStatus.PENDING) {
                                step.copy(status = StepStatus.FAILED, error = message)
                            } else {
                                step
                            }
                        },
                    )
                }
                finish(
                    taskId = activeTaskId,
                    status = TaskStatus.FAILED,
                    answer = null,
                    error = message,
                )
            }
        } catch (cancelled: CancellationException) {
            val id = taskId
            withContext(NonCancellable) {
                if (id != null) {
                    runCatching {
                        recorder.finishTask(id, TaskStatus.CANCELLED, null, "Cancelled by the user.", clock())
                    }
                }
                _state.update { state ->
                    state.copy(
                        status = TaskStatus.CANCELLED,
                        pendingApproval = null,
                        streamingText = "",
                        error = "Cancelled by the user.",
                        steps = state.steps.map { step ->
                            if (step.status == StepStatus.RUNNING || step.status == StepStatus.PENDING) {
                                step.copy(status = StepStatus.CANCELLED)
                            } else {
                                step
                            }
                        },
                    )
                }
            }
            throw cancelled
        } catch (error: Exception) {
            val id = taskId
            return if (id != null) {
                finish(id, TaskStatus.FAILED, null, "The agent stopped with an error: ${error.message}")
            } else {
                TaskOutcome.Rejected(error.message ?: "The task could not start.")
            }
        } finally {
            runLock.unlock()
        }
    }

    private suspend fun executeTask(
        activeEngine: LocalAiEngine,
        request: TaskRequest,
        taskId: Long,
    ): TaskOutcome {
        val activeLimits = limits

        if (activeEngine is ToolCallingEngine) {
            return executeToolCallTask(activeEngine, request, taskId, activeLimits)
        }

        val plan = try {
            activeEngine.plan(
                PlanRequest(
                    instruction = request.instruction,
                    availableTools = registry.names(),
                    stepLimit = activeLimits.maxSteps,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return finish(taskId, TaskStatus.FAILED, null, "Planning failed: ${error.message}")
        }

        if (plan.steps.isEmpty()) {
            return finish(
                taskId,
                TaskStatus.FAILED,
                null,
                plan.notes ?: "The planner produced no steps.",
            )
        }

        val steps = plan.steps.take(activeLimits.maxSteps)
        val notes = buildString {
            plan.notes?.let { append(it) }
            if (plan.steps.size > steps.size) {
                if (isNotEmpty()) append(' ')
                append("Plan was cut to ${activeLimits.maxSteps} steps.")
            }
        }.ifBlank { null }

        var stepStates = steps.mapIndexed { index, step ->
            StepState(
                index = index,
                description = step.description,
                toolName = step.toolName,
                argumentsJson = step.arguments.toString(),
            )
        }

        _state.update {
            it.copy(
                status = TaskStatus.RUNNING_STEP,
                planNotes = notes,
                steps = stepStates,
                currentStepIndex = 0,
            )
        }

        val seenActions = HashSet<String>()

        for ((index, step) in steps.withIndex()) {
            val stepStart = clock()
            _state.update {
                it.copy(status = TaskStatus.RUNNING_STEP, currentStepIndex = index, steps = stepStates)
            }
            recorder.updateTaskStatus(taskId, TaskStatus.RUNNING_STEP, index, null, stepStart)

            val tool = registry.get(step.toolName)
            if (tool == null) {
                val message = "Unknown tool '${step.toolName}'. Registered tools: ${registry.names().joinToString(", ")}"
                stepStates = stepStates.failed(index, message)
                recordStep(taskId, index, step, StepStatus.FAILED, 0, false, null, ToolErrorCode.UNKNOWN_TOOL.name, message, stepStart)
                return finish(taskId, TaskStatus.FAILED, null, message, index)
            }

            val signature = step.toolName + "|" + canonical(step)
            if (!seenActions.add(signature)) {
                stepStates = stepStates.skipped(index, "Duplicate action: this tool was already called with the same arguments.")
                recordStep(
                    taskId, index, step, StepStatus.SKIPPED, 0, false, null,
                    ToolErrorCode.DUPLICATE_ACTION.name,
                    "Duplicate action skipped.",
                    stepStart,
                )
                _state.update { it.copy(steps = stepStates) }
                continue
            }

            var approved = false
            if (tool.approvalRequired(step.arguments)) {
                val pending = PendingApproval(
                    stepIndex = index,
                    toolName = step.toolName,
                    description = step.description,
                    argumentsJson = step.arguments.toString(),
                    reason = "This action can change data or reach other apps, so it needs your approval.",
                )
                _state.update {
                    it.copy(status = TaskStatus.WAITING_APPROVAL, pendingApproval = pending, steps = stepStates)
                }
                recorder.updateTaskStatus(taskId, TaskStatus.WAITING_APPROVAL, index, null, clock())

                val granted = approvalGate.requestApproval(
                    ApprovalRequest(
                        stepIndex = index,
                        toolName = step.toolName,
                        description = step.description,
                        argumentsJson = step.arguments.toString(),
                        reason = pending.reason,
                        risk = tool.risk,
                    ),
                )

                if (!granted) {
                    val message = "You denied approval for '${step.toolName}'. The action did not run."
                    stepStates = stepStates.failed(index, message)
                    recordStep(
                        taskId, index, step, StepStatus.FAILED, 0, false, null,
                        ToolErrorCode.APPROVAL_DENIED.name, message, stepStart,
                    )
                    return finish(taskId, TaskStatus.FAILED, null, message, index)
                }
                approved = true
                _state.update {
                    it.copy(status = TaskStatus.RUNNING_STEP, pendingApproval = null, steps = stepStates)
                }
            }

            var attempt = 0
            var result: ToolResult

            while (true) {
                attempt++
                stepStates = stepStates.running(index, attempt)
                _state.update { it.copy(steps = stepStates, status = TaskStatus.RUNNING_STEP) }

                val callStart = clock()
                result = try {
                    withTimeout(activeLimits.stepTimeoutMs) {
                        registry.invoke(step.toolName, step.arguments, toolContextFactory(taskId))
                    }
                } catch (timeout: TimeoutCancellationException) {
                    ToolResult.failure(
                        ToolErrorCode.TIMEOUT,
                        "Tool '${step.toolName}' timed out after ${activeLimits.stepTimeoutMs} ms.",
                    )
                }
                val callEnd = clock()

                recorder.logToolCall(
                    ToolLogEntry(
                        taskId = taskId,
                        stepIndex = index,
                        toolName = step.toolName,
                        argumentsJson = step.arguments.toString(),
                        outcome = when {
                            result.ok -> ToolOutcome.SUCCESS
                            result.error?.code == ToolErrorCode.PERMISSION_DENIED ||
                                result.error?.code == ToolErrorCode.APPROVAL_DENIED -> ToolOutcome.DENIED
                            else -> ToolOutcome.FAILURE
                        },
                        durationMs = callEnd - callStart,
                        errorCode = result.error?.code?.name,
                        errorMessage = result.error?.message,
                        createdAt = callEnd,
                    ),
                )

                val error = result.error
                val canRetry = !result.ok &&
                    error != null &&
                    error.retryable &&
                    attempt <= activeLimits.maxRetries

                if (canRetry) {
                    delay(RETRY_DELAY_MS * attempt)
                    continue
                }
                break
            }

            val stepEnd = clock()
            if (!result.ok) {
                val error = result.error
                val message = error?.message ?: "The tool failed without a reason."
                stepStates = stepStates.failed(index, message)
                recordStep(
                    taskId, index, step, StepStatus.FAILED, attempt, approved, null,
                    error?.code?.name, message, stepStart, stepEnd,
                )
                return finish(taskId, TaskStatus.FAILED, null, "Step ${index + 1} failed: $message", index)
            }

            stepStates = stepStates.succeeded(index, result.data)
            recordStep(
                taskId, index, step, StepStatus.SUCCEEDED, attempt, approved, result.data,
                null, null, stepStart, stepEnd,
            )
            _state.update { it.copy(steps = stepStates) }
        }

        val verdict = try {
            activeEngine.judge(JudgeRequest(request.instruction, stepStates))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return finish(taskId, TaskStatus.FAILED, null, "The completion check failed: ${error.message}")
        }

        if (!verdict.complete) {
            return finish(
                taskId,
                TaskStatus.FAILED,
                null,
                verdict.reason ?: "The agent could not finish the task.",
            )
        }

        runCatching { taskMemoryHook?.onTaskFinished(request, verdict.answer, taskId) }
        return finish(taskId, TaskStatus.DONE, verdict.answer, null)
    }

    /**
     * Phase 4 loop: the model picks one tool call per step, the orchestrator runs
     * it, and the result goes back to the model. The model stops with a final
     * answer. The step limit and the task timeout still apply.
     */
    private suspend fun executeToolCallTask(
        engine: ToolCallingEngine,
        request: TaskRequest,
        taskId: Long,
        activeLimits: ExecutionLimits,
    ): TaskOutcome {
        val catalog = ToolCatalog(registry.all())
        val history = historyProvider(request.conversationId).toMutableList().also { turns ->
            // The current instruction is already stored as the newest user message.
            val last = turns.lastOrNull()
            if (last != null && last.role == ChatRole.USER &&
                last.content.trim() == request.instruction.trim()
            ) {
                turns.removeAt(turns.lastIndex)
            }
        }
        var stepStates = emptyList<StepState>()
        var screenSummary: String? = null
        val seenActions = HashSet<String>()

        _state.update {
            it.copy(
                status = TaskStatus.RUNNING_STEP,
                planNotes = "Engine: ${engine.displayName}. The model picks one tool call per step.",
                steps = emptyList(),
                streamingText = "",
            )
        }
        recorder.updateTaskStatus(taskId, TaskStatus.RUNNING_STEP, 0, null, clock())

        val streamBuffer = StringBuilder()
        var tokenPieces = 0
        fun emitStreamChunk() {
            if (streamBuffer.isEmpty()) return
            val chunk = streamBuffer.toString()
            streamBuffer.clear()
            tokenPieces = 0
            _state.update { state ->
                val text = state.streamingText + chunk
                state.copy(
                    streamingText = if (text.length > MAX_STREAM_CHARS) text.takeLast(MAX_STREAM_CHARS) else text,
                )
            }
        }

        for (index in 0 until activeLimits.maxSteps) {
            emitStreamChunk()
            _state.update {
                it.copy(status = TaskStatus.RUNNING_STEP, currentStepIndex = index, streamingText = "")
            }

            val decision = try {
                engine.decide(
                    DecisionRequest(
                        instruction = request.instruction,
                        tools = catalog.specs,
                        history = history.toList(),
                        screenSummary = screenSummary,
                        memoryBlock = memoryProvider(request.instruction),
                    ),
                    onToken = { piece ->
                        // Batch tokens: one state update per 8 pieces or per line.
                        streamBuffer.append(piece)
                        tokenPieces++
                        if (tokenPieces >= STREAM_BATCH || piece.contains('\n')) {
                            emitStreamChunk()
                        }
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return finish(taskId, TaskStatus.FAILED, null, "The model failed: ${error.message}")
            }

            when (decision) {
                is ModelDecision.FinalAnswer -> {
                    val answer = decision.text.ifBlank { "Done." }
                    runCatching { taskMemoryHook?.onTaskFinished(request, answer, taskId) }
                    return finish(taskId, TaskStatus.DONE, answer, null)
                }

                is ModelDecision.Failure ->
                    return finish(taskId, TaskStatus.FAILED, null, decision.message)

                is ModelDecision.ToolCall -> {
                    val name = decision.name
                    val step = PlannedStep(
                        description = "Call $name",
                        toolName = name,
                        arguments = decision.arguments,
                    )
                    stepStates = stepStates + StepState(
                        index = index,
                        description = step.description,
                        toolName = name,
                        argumentsJson = decision.arguments.toString(),
                        status = StepStatus.RUNNING,
                    )
                    _state.update { it.copy(steps = stepStates) }

                    val tool = registry.get(name)
                    if (tool == null) {
                        val message = "The model chose an unknown tool '$name'."
                        stepStates = stepStates.failed(index, message)
                        recordStep(
                            taskId, index, step, StepStatus.FAILED, 0, false, null,
                            ToolErrorCode.UNKNOWN_TOOL.name, message, clock(),
                        )
                        return finish(taskId, TaskStatus.FAILED, null, message, index)
                    }

                    val problems = registry.validateArguments(tool, decision.arguments)
                    if (problems.isNotEmpty()) {
                        val message = "Invalid arguments for '$name': ${problems.joinToString("; ")}"
                        stepStates = stepStates.failed(index, message)
                        recordStep(
                            taskId, index, step, StepStatus.FAILED, 0, false, null,
                            ToolErrorCode.INVALID_ARGUMENTS.name, message, clock(),
                        )
                        return finish(taskId, TaskStatus.FAILED, null, message, index)
                    }

                    val signature = name + "|" + canonical(step)
                    if (!seenActions.add(signature)) {
                        stepStates = stepStates.skipped(index, "The same call was already made.")
                        recordStep(
                            taskId, index, step, StepStatus.SKIPPED, 0, false, null,
                            ToolErrorCode.DUPLICATE_ACTION.name, "Repeated call skipped.", clock(),
                        )
                        history += ChatTurn(
                            ChatRole.USER,
                            "Tool '$name' was already called with those arguments. " +
                                "Use a different tool call or finish with final_answer.",
                        )
                        _state.update { it.copy(steps = stepStates) }
                        continue
                    }

                    var approved = false
                    if (tool.approvalRequired(decision.arguments)) {
                        val pending = PendingApproval(
                            stepIndex = index,
                            toolName = name,
                            description = step.description,
                            argumentsJson = decision.arguments.toString(),
                            reason = "This action can change data or reach other apps, so it needs your approval.",
                        )
                        _state.update {
                            it.copy(
                                status = TaskStatus.WAITING_APPROVAL,
                                pendingApproval = pending,
                                steps = stepStates,
                            )
                        }
                        recorder.updateTaskStatus(taskId, TaskStatus.WAITING_APPROVAL, index, null, clock())

                        val granted = approvalGate.requestApproval(
                            ApprovalRequest(
                                stepIndex = index,
                                toolName = name,
                                description = step.description,
                                argumentsJson = decision.arguments.toString(),
                                reason = pending.reason,
                                risk = tool.risk,
                            ),
                        )
                        if (!granted) {
                            val message = "You denied approval for '$name'. The action did not run."
                            stepStates = stepStates.failed(index, message)
                            recordStep(
                                taskId, index, step, StepStatus.FAILED, 0, false, null,
                                ToolErrorCode.APPROVAL_DENIED.name, message, clock(),
                            )
                            return finish(taskId, TaskStatus.FAILED, null, message, index)
                        }
                        approved = true
                        _state.update {
                            it.copy(
                                status = TaskStatus.RUNNING_STEP,
                                pendingApproval = null,
                                steps = stepStates,
                            )
                        }
                    }

                    var attempt = 0
                    var result: ToolResult
                    val stepStart = clock()
                    while (true) {
                        attempt++
                        stepStates = stepStates.running(index, attempt)
                        _state.update { it.copy(steps = stepStates, status = TaskStatus.RUNNING_STEP) }

                        val callStart = clock()
                        result = try {
                            withTimeout(activeLimits.stepTimeoutMs) {
                                registry.invoke(name, decision.arguments, toolContextFactory(taskId))
                            }
                        } catch (timeout: TimeoutCancellationException) {
                            ToolResult.failure(
                                ToolErrorCode.TIMEOUT,
                                "Tool '$name' timed out after ${activeLimits.stepTimeoutMs} ms.",
                            )
                        }
                        val callEnd = clock()

                        recorder.logToolCall(
                            ToolLogEntry(
                                taskId = taskId,
                                stepIndex = index,
                                toolName = name,
                                argumentsJson = decision.arguments.toString(),
                                outcome = when {
                                    result.ok -> ToolOutcome.SUCCESS
                                    result.error?.code == ToolErrorCode.PERMISSION_DENIED ||
                                        result.error?.code == ToolErrorCode.APPROVAL_DENIED -> ToolOutcome.DENIED
                                    else -> ToolOutcome.FAILURE
                                },
                                durationMs = callEnd - callStart,
                                errorCode = result.error?.code?.name,
                                errorMessage = result.error?.message,
                                createdAt = callEnd,
                            ),
                        )

                        val error = result.error
                        val canRetry = !result.ok &&
                            error != null &&
                            error.retryable &&
                            attempt <= activeLimits.maxRetries
                        if (canRetry) {
                            delay(RETRY_DELAY_MS * attempt)
                            continue
                        }
                        break
                    }

                    val stepEnd = clock()
                    if (!result.ok) {
                        val message = result.error?.message ?: "The tool failed without a reason."
                        stepStates = stepStates.failed(index, message)
                        recordStep(
                            taskId, index, step, StepStatus.FAILED, attempt, approved, null,
                            result.error?.code?.name, message, stepStart, stepEnd,
                        )
                        history += ChatTurn(
                            ChatRole.USER,
                            "Tool '$name' failed: $message. Fix the call or finish with final_answer.",
                        )
                    } else {
                        val output = shorten(result.data)
                        stepStates = stepStates.succeeded(index, output)
                        recordStep(
                            taskId, index, step, StepStatus.SUCCEEDED, attempt, approved, result.data,
                            null, null, stepStart, stepEnd,
                        )
                        history += ChatTurn(ChatRole.TOOL, "Tool '$name' returned: $output")
                        if (name == "inspect_screen") {
                            screenSummary = shorten(result.data, MAX_SCREEN_SUMMARY_CHARS)
                        }
                    }
                    _state.update { it.copy(steps = stepStates) }
                }
            }
        }

        return finish(
            taskId,
            TaskStatus.FAILED,
            null,
            "The agent reached the limit of ${activeLimits.maxSteps} steps without a final answer.",
        )
    }

    private fun shorten(text: String?, maxChars: Int = MAX_TOOL_RESULT_CHARS): String {
        val value = text ?: return "no output"
        return if (value.length <= maxChars) value else value.take(maxChars) + "... (shortened)"
    }

    private suspend fun finish(
        taskId: Long,
        status: TaskStatus,
        answer: String?,
        error: String?,
        failedStep: Int? = null,
    ): TaskOutcome {
        val now = clock()
        runCatching { recorder.finishTask(taskId, status, answer, error, now) }
        runCatching { withContext(NonCancellable) { taskCleanup() } }
        _state.update {
            it.copy(
                status = status,
                pendingApproval = null,
                finalAnswer = answer,
                streamingText = "",
                error = error,
                currentStepIndex = if (status.isActive) it.currentStepIndex else -1,
            )
        }
        return when (status) {
            TaskStatus.DONE -> TaskOutcome.Success(taskId, answer.orEmpty())
            TaskStatus.FAILED -> TaskOutcome.Failure(taskId, error ?: "The task failed.", failedStep)
            TaskStatus.CANCELLED -> TaskOutcome.Cancelled(taskId)
            else -> TaskOutcome.Rejected("Unexpected final status $status")
        }
    }

    private suspend fun recordStep(
        taskId: Long,
        index: Int,
        step: PlannedStep,
        status: StepStatus,
        attempts: Int,
        approved: Boolean,
        output: String?,
        errorCode: String?,
        errorMessage: String?,
        startedAt: Long,
        finishedAt: Long = clock(),
    ) {
        recorder.recordStep(
            StepRecord(
                taskId = taskId,
                stepIndex = index,
                description = step.description,
                toolName = step.toolName,
                argumentsJson = step.arguments.toString(),
                status = status,
                attempts = attempts,
                approved = approved,
                outputJson = output,
                errorCode = errorCode,
                errorMessage = errorMessage,
                startedAt = startedAt,
                finishedAt = finishedAt,
            ),
        )
    }

    /** Stable text for a step, used for duplicate detection. */
    private fun canonical(step: PlannedStep): String =
        step.arguments.toString()
            .replace(Regex("\\s+"), "")
            .lowercase()

    private fun List<StepState>.running(index: Int, attempt: Int): List<StepState> =
        toMutableList().also { it[index] = it[index].copy(status = StepStatus.RUNNING, attempts = attempt) }

    private fun List<StepState>.succeeded(index: Int, output: String?): List<StepState> =
        toMutableList().also { it[index] = it[index].copy(status = StepStatus.SUCCEEDED, output = output) }

    private fun List<StepState>.failed(index: Int, message: String): List<StepState> =
        toMutableList().also { it[index] = it[index].copy(status = StepStatus.FAILED, error = message) }

    private fun List<StepState>.skipped(index: Int, message: String): List<StepState> =
        toMutableList().also { it[index] = it[index].copy(status = StepStatus.SKIPPED, error = message) }

    private companion object {
        const val RETRY_DELAY_MS = 50L
        const val MAX_TOOL_RESULT_CHARS = 2_000
        const val MAX_SCREEN_SUMMARY_CHARS = 1_200
        const val STREAM_BATCH = 8
        const val MAX_STREAM_CHARS = 4_000
    }
}
