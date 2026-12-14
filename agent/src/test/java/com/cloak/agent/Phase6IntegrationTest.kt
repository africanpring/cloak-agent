package com.cloak.agent

import com.cloak.agent.agent.AgentOrchestrator
import com.cloak.agent.agent.ApprovalGate
import com.cloak.agent.agent.EngineLoadResult
import com.cloak.agent.agent.JudgeRequest
import com.cloak.agent.agent.LocalAiEngine
import com.cloak.agent.agent.PlanRequest
import com.cloak.agent.agent.Verdict
import com.cloak.agent.ai.ChatTurn
import com.cloak.agent.ai.DecisionRequest
import com.cloak.agent.ai.HeuristicTokenCounter
import com.cloak.agent.ai.ModelDecision
import com.cloak.agent.ai.ToolCallingEngine
import com.cloak.agent.ai.ToolSpec
import com.cloak.agent.ai.llama.LlamaBridgeApi
import com.cloak.agent.ai.llama.LlamaCppEngine
import com.cloak.agent.ai.llama.LlamaSettings
import com.cloak.agent.ai.llama.TokenSink
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.Plan
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskOutcome
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.memory.MemoryRepository
import com.cloak.agent.memory.MemorySaveResult
import com.cloak.agent.memory.FakeLogDao
import com.cloak.agent.memory.FakeMemoryDao
import com.cloak.agent.memory.FakePreferenceDao
import com.cloak.agent.memory.FakeStepDao
import com.cloak.agent.memory.FakeTaskDao
import com.cloak.agent.phone.ScreenActionGuard
import com.cloak.agent.testutil.BlockingTool
import com.cloak.agent.testutil.EchoTool
import com.cloak.agent.testutil.FlakyTool
import com.cloak.agent.testutil.InMemoryRecorder
import com.cloak.agent.testutil.SensitiveTool
import com.cloak.agent.tools.PermissionGate
import com.cloak.agent.tools.RiskLevel
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolRegistry
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.objectSchema
import java.io.File
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6 integration tests. All use in-memory fakes, never MockK and never a
 * real Android Room database (Room cannot run on the JVM here).
 */
class Phase6IntegrationTest {

    private val recorder = InMemoryRecorder()

    private class ScriptedToolEngine(
        private val decisions: MutableList<ModelDecision>,
    ) : ToolCallingEngine {
        override val id: String = "scripted"
        override val displayName: String = "Scripted engine"
        val requests = mutableListOf<DecisionRequest>()

        override fun isReady(): Boolean = true
        override suspend fun load(): EngineLoadResult = EngineLoadResult.Loaded(id)
        override suspend fun unload() = Unit
        override suspend fun plan(request: PlanRequest): Plan = Plan(emptyList())
        override suspend fun judge(request: JudgeRequest): Verdict = Verdict(false, "", "unused")

        override suspend fun decide(request: DecisionRequest, onToken: (String) -> Unit): ModelDecision {
            requests += request
            return decisions.removeFirstOrNull()
                ?: ModelDecision.Failure("No more scripted decisions.", "TEST")
        }
    }

    private fun registryWith(vararg tools: Tool): ToolRegistry {
        val registry = ToolRegistry(PermissionGate.ALLOW_ALL)
        tools.forEach { registry.register(it) }
        return registry
    }

    private fun orchestrator(
        engine: LocalAiEngine,
        registry: ToolRegistry,
        limits: ExecutionLimits = ExecutionLimits(maxSteps = 6, maxRetries = 1, stepTimeoutMs = 1_000, taskTimeoutMs = 5_000),
        approvalGate: ApprovalGate = ApprovalGate.DENY_ALL,
        historyProvider: suspend (Long?) -> List<ChatTurn> = { emptyList() },
        memoryProvider: suspend (String) -> String? = { null },
        cleanup: suspend () -> Unit = {},
    ) = AgentOrchestrator(
        engine = engine,
        registry = registry,
        recorder = recorder,
        approvalGate = approvalGate,
        limits = limits,
        engineProvider = { engine },
        historyProvider = historyProvider,
        memoryProvider = memoryProvider,
        taskCleanup = cleanup,
    )

    private fun echoCall(text: String) = ModelDecision.ToolCall(
        name = "echo",
        arguments = buildJsonObject { put("text", text) },
    )

    @Test
    fun fullLoopTwoToolsThenFinalAnswer() = runTest {
        val calls = mutableListOf<String>()
        val registry = registryWith(EchoTool(calls = calls))
        val engine = ScriptedToolEngine(
            mutableListOf(
                echoCall("first"),
                echoCall("second"),
                ModelDecision.FinalAnswer("All done."),
            ),
        )
        var cleaned = false

        val outcome = orchestrator(engine, registry, cleanup = { cleaned = true })
            .runTask(TaskRequest("do two things"))

        assertTrue(outcome is TaskOutcome.Success)
        assertEquals(listOf("first", "second"), calls)
        assertEquals(2, recorder.steps.size)
        assertTrue(recorder.steps.all { it.status == StepStatus.SUCCEEDED })
        assertEquals(2, recorder.logs.size)
        assertEquals(TaskStatus.DONE, recorder.finalStatus)
        assertEquals("All done.", recorder.finalAnswer)
        assertTrue(cleaned)
    }

    @Test
    fun cancelledTaskLeavesNoRunningStep() = runTest {
        val registry = registryWith(BlockingTool())
        val engine = ScriptedToolEngine(
            mutableListOf(ModelDecision.ToolCall("block", buildJsonObject { })),
        )
        val subject = orchestrator(
            engine,
            registry,
            limits = ExecutionLimits(maxSteps = 2, stepTimeoutMs = 60_000, taskTimeoutMs = 120_000),
        )

        val job = launch { subject.runTask(TaskRequest("block forever")) }
        runCurrent()
        job.cancelAndJoin()
        advanceUntilIdle()

        assertEquals(TaskStatus.CANCELLED, subject.state.value.status)
        assertTrue(subject.state.value.steps.none { it.status == StepStatus.RUNNING })
        assertTrue(recorder.steps.none { it.status == StepStatus.RUNNING })
    }

    @Test
    fun approvalThatNeverArrivesTimesOut() = runTest {
        val registry = registryWith(SensitiveTool())
        val engine = ScriptedToolEngine(
            mutableListOf(ModelDecision.ToolCall("sensitive", buildJsonObject { })),
        )
        val subject = orchestrator(
            engine = engine,
            registry = registry,
            limits = ExecutionLimits(maxSteps = 3, stepTimeoutMs = 1_000, taskTimeoutMs = 100),
            approvalGate = { delay(10_000); true },
        )

        val outcome = subject.runTask(TaskRequest("delete it"))

        assertTrue("outcome=$outcome", outcome is TaskOutcome.Failure)
        assertTrue((outcome as TaskOutcome.Failure).message.contains("timed out", ignoreCase = true))
        assertTrue(subject.state.value.steps.none { it.status == StepStatus.RUNNING })
    }

    @Test
    fun aThrowingToolBecomesAFailedStepNotACrash() = runTest {
        val throwing = object : Tool {
            override val name: String = "boom"
            override val description: String = "Throws."
            override val inputSchema: JsonObject = objectSchema { }
            override val risk: RiskLevel = RiskLevel.LOW

            override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
                throw IllegalStateException("disk on fire")
        }
        val registry = registryWith(throwing)
        val engine = ScriptedToolEngine(
            mutableListOf(
                ModelDecision.ToolCall("boom", buildJsonObject { }),
                ModelDecision.FinalAnswer("The tool failed."),
            ),
        )
        val subject = orchestrator(
            engine,
            registry,
            limits = ExecutionLimits(maxSteps = 2, maxRetries = 0, stepTimeoutMs = 1_000, taskTimeoutMs = 5_000),
        )

        val outcome = subject.runTask(TaskRequest("break it"))

        assertTrue("outcome=$outcome", outcome is TaskOutcome.Success)
        val step = recorder.steps.first()
        assertEquals(StepStatus.FAILED, step.status)
        assertEquals("EXECUTION_FAILED", step.errorCode)
        assertTrue(step.errorMessage!!.contains("disk on fire"))
    }

    @Test
    fun retryThenGiveUpRecordsEveryAttempt() = runTest {
        val flaky = FlakyTool(failuresBeforeSuccess = 10, retryable = true)
        val registry = registryWith(flaky)
        val engine = ScriptedToolEngine(
            mutableListOf(ModelDecision.ToolCall("flaky", buildJsonObject { })),
        )
        val subject = orchestrator(
            engine,
            registry,
            limits = ExecutionLimits(maxSteps = 2, maxRetries = 2, stepTimeoutMs = 1_000, taskTimeoutMs = 5_000),
        )

        val outcome = subject.runTask(TaskRequest("try hard"))

        assertTrue(outcome is TaskOutcome.Failure)
        assertEquals(3, flaky.attempts)
        assertEquals(StepStatus.FAILED, recorder.steps.first().status)
        assertEquals(3, recorder.steps.first().attempts)
        assertEquals("EXECUTION_FAILED", recorder.steps.first().errorCode)
    }

    @Test
    fun duplicateClickGuardHoldsAcrossTwoSteps() = runTest {
        val guard = ScreenActionGuard(maxRepeatedClicksOnNode = 1)
        val taskId = "task-1"

        val first = guard.beforeAction(taskId, "node-42")
        val second = guard.beforeAction(taskId, "node-42")

        assertEquals(ScreenActionGuard.Decision.Allowed, first)
        assertTrue(second is ScreenActionGuard.Decision.RepeatedClick)
    }

    @Test
    fun memorySaveSearchThenInject() = runTest {
        val dao = FakeMemoryDao()
        val repository = MemoryRepository(
            dao = dao,
            taskDao = FakeTaskDao(),
            stepDao = FakeStepDao(),
            logDao = FakeLogDao(),
            preferences = FakePreferenceDao(),
            clock = { 5_000L },
        )

        val saved = repository.save("My sister's birthday is 5 May")
        assertTrue(saved is MemorySaveResult.Saved)

        val hits = repository.search("sister birthday")
        assertEquals(1, hits.size)
        assertEquals(1, dao.rows.single().useCount)

        val block = repository.promptBlock(
            request = "When is my sister's birthday?",
            counter = HeuristicTokenCounter,
        )
        assertNotNull(block)
        assertTrue(block!!.contains("5 May"))
    }

    @Test
    fun conversationContinueTrimsOldTurnsInsideTheContext() = runBlocking {
        val model = File.createTempFile("model", ".gguf").apply {
            writeBytes(ByteArray(2048))
            deleteOnExit()
        }
        val history = (0 until 30).map { index ->
            ChatTurn(
                role = if (index % 2 == 0) com.cloak.agent.ai.ChatRole.USER else com.cloak.agent.ai.ChatRole.ASSISTANT,
                content = "turn-${index.toString().padStart(2, '0')} " + "x".repeat(80),
            )
        }
        val bridge = object : LlamaBridgeApi {
            var prompt = ""
            override val isAvailable: Boolean = true
            override fun loadModel(path: String, contextSize: Int, threads: Int): Long = 1L
            override fun freeModel(handle: Long) = Unit
            override fun tokenCount(handle: Long, text: String): Int = (text.length / 4) + 1
            override fun generate(handle: Long, prompt: String, maxTokens: Int, temperature: Float, topP: Float, sink: TokenSink): String {
                this.prompt = prompt
                return """{"final_answer":"ok"}"""
            }

            override fun stop(handle: Long) = Unit
        }
        val engine = LlamaCppEngine(
            settingsProvider = {
                LlamaSettings(
                    modelPath = model.absolutePath,
                    contextSize = 900,
                    maxOutputTokens = 256,
                )
            },
            bridge = bridge,
        )

        val decision = engine.decide(
            DecisionRequest(
                instruction = "current question",
                tools = listOf(
                    ToolSpec("echo", "Echo.", objectSchema { string("text", "Text.") }),
                ),
                history = history,
            ),
        )

        assertTrue("decision=$decision", decision is ModelDecision.FinalAnswer)
        assertTrue(bridge.prompt.contains("current question"))
        assertTrue(bridge.prompt.contains("turn-29"))
        assertFalse(bridge.prompt.contains("turn-00"))
        assertTrue(bridge.prompt.contains("Registered tools"))
    }
}
