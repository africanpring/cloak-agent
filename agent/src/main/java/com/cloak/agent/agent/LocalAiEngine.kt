package com.cloak.agent.agent

import com.cloak.agent.domain.model.Plan
import com.cloak.agent.domain.model.StepState

/**
 * The model side of the agent, kept separate from tool execution.
 *
 * Phase 1 has one implementation: [FakeLocalAiEngine]. Phase 4 adds a
 * llama.cpp backed implementation without changing the orchestrator.
 */
interface LocalAiEngine {
    /** Stable id, stored in agent_config. */
    val id: String

    /** Human-readable name for the Settings screen. */
    val displayName: String

    /** True when the engine can answer calls. */
    fun isReady(): Boolean

    /** Load the model. Must not download anything without approval. */
    suspend fun load(): EngineLoadResult

    /** Free model memory. */
    suspend fun unload()

    /** Turn an instruction into a plan. Must only name registered tools. */
    suspend fun plan(request: PlanRequest): Plan

    /** Decide whether the task is finished and write the answer. */
    suspend fun judge(request: JudgeRequest): Verdict

    /** Stops a running generation as soon as the engine can. */
    fun cancelGeneration() {}
}

sealed interface EngineLoadResult {
    data class Loaded(val engineId: String, val memoryEstimateBytes: Long? = null) : EngineLoadResult
    data class Failed(val reason: String) : EngineLoadResult
}

data class PlanRequest(
    val instruction: String,
    val availableTools: List<String>,
    val stepLimit: Int,
    val conversationContext: String? = null,
)

data class JudgeRequest(
    val instruction: String,
    val steps: List<StepState>,
)

data class Verdict(
    val complete: Boolean,
    val answer: String,
    val reason: String? = null,
)
