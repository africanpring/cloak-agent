package com.cloak.agent.ai

import com.cloak.agent.agent.LocalAiEngine
import kotlinx.serialization.json.JsonObject

/** One step decision from a tool-calling model. */
sealed interface ModelDecision {
    data class ToolCall(
        val name: String,
        val arguments: JsonObject,
        val text: String? = null,
    ) : ModelDecision

    data class FinalAnswer(val text: String) : ModelDecision

    /** A clear failure. The orchestrator never treats this as an answer. */
    data class Failure(val message: String, val code: String) : ModelDecision
}

/** Everything the model needs for one decision. */
data class DecisionRequest(
    val instruction: String,
    val tools: List<ToolSpec>,
    val history: List<ChatTurn> = emptyList(),
    val screenSummary: String? = null,
    /** Pinned and matching memories, already bounded by the memory budget. */
    val memoryBlock: String? = null,
    val contextSize: Int = 4096,
    val maxOutputTokens: Int = 512,
    val temperature: Double = 0.2,
    val topP: Double = 0.9,
)

/**
 * An engine that can run the step loop itself: one tool call or one final
 * answer per decision, with the tool results fed back in.
 */
interface ToolCallingEngine : LocalAiEngine {
    suspend fun decide(request: DecisionRequest, onToken: (String) -> Unit = {}): ModelDecision
}
