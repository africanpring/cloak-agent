package com.cloak.agent.ai.llama

import com.cloak.agent.ai.ChatRole
import com.cloak.agent.ai.ChatTurn
import com.cloak.agent.ai.DecisionRequest
import com.cloak.agent.ai.EngineSelector
import com.cloak.agent.ai.HeuristicTokenCounter
import com.cloak.agent.ai.ModelDecision
import com.cloak.agent.ai.ParsedReply
import com.cloak.agent.ai.PromptAssembler
import com.cloak.agent.ai.PromptParts
import com.cloak.agent.ai.SystemPrompt
import com.cloak.agent.ai.TokenCounter
import com.cloak.agent.ai.ToolCallParser
import com.cloak.agent.ai.ToolCallingEngine
import com.cloak.agent.ai.ToolValidation
import com.cloak.agent.ai.ToolCatalog
import com.cloak.agent.agent.EngineLoadResult
import com.cloak.agent.agent.JudgeRequest
import com.cloak.agent.agent.PlanRequest
import com.cloak.agent.agent.Verdict
import com.cloak.agent.domain.model.Plan
import com.cloak.agent.tools.SchemaValidator
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Settings the engine reads before each decision. */
data class LlamaSettings(
    val modelPath: String?,
    val contextSize: Int = 4096,
    val maxOutputTokens: Int = 512,
    val temperature: Double = 0.2,
    val topP: Double = 0.9,
    val threads: Int = 4,
    val generationTimeoutMs: Long = 120_000L,
)

/**
 * A real llama.cpp engine behind [com.cloak.agent.agent.LocalAiEngine].
 *
 * It never returns canned text. If the native library, the model file or the
 * generation fails, it returns a typed failure and the task stops with a clear
 * message.
 *
 * One repair round is allowed: if the reply is not valid JSON, names an unknown
 * tool, or gives arguments that break the tool schema, the engine re-prompts
 * once with the exact problem. A second failure ends the step.
 */
class LlamaCppEngine(
    private val settingsProvider: suspend () -> LlamaSettings,
    private val bridge: LlamaBridgeApi = LlamaNative,
) : ToolCallingEngine {

    override val id: String = EngineSelector.LLAMA_ID
    override val displayName: String = "llama.cpp (on-device model)"

    @Volatile
    private var handle: Long = 0L

    @Volatile
    private var loadedPath: String? = null

    @Volatile
    private var cancelled: Boolean = false

    override fun isReady(): Boolean = handle != 0L

    override fun cancelGeneration() {
        cancelled = true
        val active = handle
        if (active != 0L) runCatching { bridge.stop(active) }
    }

    override suspend fun load(): EngineLoadResult {
        if (!bridge.isAvailable) {
            return EngineLoadResult.Failed(
                "The llama.cpp native library is not in this build. " +
                    "Rebuild with -PwithLlama=true after the fetchLlamaCpp task, " +
                    "then install the app again.",
            )
        }
        val settings = settingsProvider()
        val path = settings.modelPath
            ?: return EngineLoadResult.Failed(
                "No model file is selected. Import a .gguf file in Settings first.",
            )
        val file = File(path)
        if (!file.isFile) {
            return EngineLoadResult.Failed("The model file is missing at $path.")
        }

        unload()
        val loaded = runCatching {
            bridge.loadModel(path, settings.contextSize, settings.threads)
        }.getOrElse { error ->
            return EngineLoadResult.Failed(
                "llama.cpp could not load the model: ${error.message ?: error::class.simpleName}",
            )
        }
        if (loaded == 0L) {
            return EngineLoadResult.Failed(
                "llama.cpp rejected the model file. It may be corrupt or need more RAM.",
            )
        }
        handle = loaded
        loadedPath = path
        cancelled = false
        val estimate = (file.length() * 13) / 10
        return EngineLoadResult.Loaded(engineId = id, memoryEstimateBytes = estimate)
    }

    override suspend fun unload() {
        val active = handle
        handle = 0L
        loadedPath = null
        if (active != 0L) runCatching { bridge.freeModel(active) }
    }

    override suspend fun plan(request: PlanRequest): Plan = Plan(
        steps = emptyList(),
        notes = "The llama.cpp engine runs the tool-call loop; it does not use the old planner.",
    )

    override suspend fun judge(request: JudgeRequest): Verdict = Verdict(
        complete = false,
        answer = "",
        reason = "The llama.cpp engine decides through tool calls, not through judge().",
    )

    override suspend fun decide(request: DecisionRequest, onToken: (String) -> Unit): ModelDecision {
        if (!bridge.isAvailable) {
            return ModelDecision.Failure(
                "The native llama.cpp library is missing from this build.",
                "NATIVE_UNAVAILABLE",
            )
        }

        val settings = settingsProvider()
        if (handle == 0L || loadedPath != settings.modelPath) {
            when (val load = load()) {
                is EngineLoadResult.Failed -> return ModelDecision.Failure(load.reason, "MODEL_LOAD_FAILED")
                is EngineLoadResult.Loaded -> Unit
            }
        }

        if (settings.contextSize <= settings.maxOutputTokens + 256) {
            return ModelDecision.Failure(
                "The context window (${settings.contextSize}) is too small for ${settings.maxOutputTokens} " +
                    "output tokens. Raise it in Settings.",
                "BAD_SETTINGS",
            )
        }

        val counter = nativeCounter()
        val assembler = PromptAssembler(counter)
        val prompt = assembler.assemble(
            parts = PromptParts(
                systemRules = SystemPrompt.RULES,
                toolCatalog = catalogBlock(request),
                instruction = request.instruction,
                screen = request.screenSummary,
                history = request.history,
                memory = request.memoryBlock,
            ),
            contextSize = settings.contextSize,
            maxOutputTokens = settings.maxOutputTokens,
        )

        if (prompt.overBudget) {
            return ModelDecision.Failure(
                "The instruction and the tool schemas do not fit in ${settings.contextSize} tokens. " +
                    "Raise the context size in Settings.",
                "CONTEXT_TOO_SMALL",
            )
        }

        var text = generate(
            settings,
            renderPrompt(prompt.system, prompt.turns, prompt.screen, prompt.memory),
            onToken,
        )
            ?: return cancelledDecision()

        var reply = ToolCallParser.parse(text)
        var problem = problemWith(reply, request)
        if (problem != null) {
            // One repair round with the exact error.
            val repairPrompt = renderRepair(
                prompt.system,
                prompt.turns,
                prompt.screen,
                prompt.memory,
                text,
                problem,
            )
            text = generate(settings, repairPrompt, onToken) ?: return cancelledDecision()
            reply = ToolCallParser.parse(text)
            problem = problemWith(reply, request)
            if (problem != null) {
                return ModelDecision.Failure(
                    "The model did not return a usable tool call after one repair: $problem",
                    "BAD_TOOL_CALL",
                )
            }
        }

        return when (reply) {
            is ParsedReply.FinalAnswer -> ModelDecision.FinalAnswer(reply.text.trim())
            is ParsedReply.ToolCall -> ModelDecision.ToolCall(
                name = reply.name,
                arguments = reply.arguments,
                text = null,
            )

            is ParsedReply.Invalid -> ModelDecision.Failure(
                "The model reply could not be parsed: ${reply.reason}",
                "BAD_TOOL_CALL",
            )
        }
    }

    private suspend fun generate(
        settings: LlamaSettings,
        prompt: String,
        onToken: (String) -> Unit,
    ): String? {
        val active = handle
        if (active == 0L) return null
        cancelled = false
        return try {
            withTimeout(settings.generationTimeoutMs) {
                withContext(Dispatchers.IO) {
                    bridge.generate(
                        handle = active,
                        prompt = prompt,
                        maxTokens = settings.maxOutputTokens,
                        temperature = settings.temperature.toFloat(),
                        topP = settings.topP.toFloat(),
                        sink = TokenSink { piece ->
                            if (cancelled) {
                                false
                            } else {
                                onToken(piece)
                                true
                            }
                        },
                    )
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            runCatching { bridge.stop(active) }
            null
        } catch (cancelledError: CancellationException) {
            runCatching { bridge.stop(active) }
            throw cancelledError
        } catch (error: Exception) {
            null
        }
    }

    private fun cancelledDecision(): ModelDecision =
        ModelDecision.Failure("Generation stopped before the model finished.", "CANCELLED")

    private fun problemWith(reply: ParsedReply, request: DecisionRequest): String? = when (reply) {
        is ParsedReply.Invalid -> reply.reason
        is ParsedReply.FinalAnswer -> if (reply.text.isBlank()) "The final answer is empty." else null
        is ParsedReply.ToolCall -> when (val validation = validate(request, reply.name, reply.arguments)) {
            ToolValidation.Ok -> null
            is ToolValidation.UnknownTool -> ToolCatalog.describeError(reply.name, validation)
            is ToolValidation.BadArguments -> ToolCatalog.describeError(reply.name, validation)
        }
    }

    private fun validate(request: DecisionRequest, name: String, arguments: kotlinx.serialization.json.JsonObject): ToolValidation {
        val spec = request.tools.firstOrNull { it.name == name }
            ?: return ToolValidation.UnknownTool(name)
        val errors = SchemaValidator.validate(spec.schema, arguments)
        return if (errors.isEmpty()) ToolValidation.Ok else ToolValidation.BadArguments(errors)
    }

    private fun catalogBlock(request: DecisionRequest): String = buildString {
        appendLine("Registered tools (name | description | arguments schema):")
        request.tools.forEach { spec ->
            append("- ")
            append(spec.name)
            append(" | ")
            append(spec.description)
            append(" | ")
            appendLine(spec.schema.toString())
        }
    }

    private fun nativeCounter(): TokenCounter {
        val active = handle
        if (active == 0L) return HeuristicTokenCounter
        return TokenCounter { text ->
            runCatching { bridge.tokenCount(active, text) }.getOrElse { HeuristicTokenCounter.count(text) }
                .coerceAtLeast(1)
        }
    }

    /** Plain ChatML-style prompt. Works with most instruct GGUFs. */
    fun renderPrompt(
        system: String,
        turns: List<ChatTurn>,
        screen: String?,
        memory: String? = null,
    ): String = buildString {
        append("<|im_start|>system\n")
        append(system)
        append("<|im_end|>\n")
        memory?.let {
            append("<|im_start|>user\n")
            append(it)
            append("<|im_end|>\n")
        }
        turns.forEach { turn ->
            append("<|im_start|>")
            append(
                when (turn.role) {
                    ChatRole.USER -> "user"
                    ChatRole.ASSISTANT -> "assistant"
                    ChatRole.TOOL -> "user"
                },
            )
            append('\n')
            append(turn.content)
            append("<|im_end|>\n")
        }
        screen?.let {
            append("<|im_start|>user\nCurrent screen summary:\n")
            append(it)
            append("<|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
    }

    private fun renderRepair(
        system: String,
        turns: List<ChatTurn>,
        screen: String?,
        memory: String?,
        badReply: String,
        problem: String,
    ): String = buildString {
        append(renderPrompt(system, turns, screen, memory))
        append(badReply.take(2000))
        append("<|im_end|>\n<|im_start|>user\n")
        append(SystemPrompt.repair(problem))
        append("<|im_end|>\n<|im_start|>assistant\n")
    }

    /** True when the engine has a loaded model. */
    val isModelLoaded: Boolean get() = handle != 0L
}
