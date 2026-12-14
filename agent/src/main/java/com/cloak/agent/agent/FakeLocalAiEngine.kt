package com.cloak.agent.agent

import com.cloak.agent.domain.model.Plan
import com.cloak.agent.domain.model.PlannedStep
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * Deterministic stand-in for the real model.
 *
 * It is not a language model. It maps a small set of words to the device tools
 * that phase 1 implements, so the full loop (plan, validate, run, judge, log)
 * can be built and tested before phase 4 brings llama.cpp in.
 *
 * [planner] can be replaced in tests to script any plan.
 */
class FakeLocalAiEngine(
    private val planner: suspend (PlanRequest) -> Plan = { request -> keywordPlan(request) },
) : LocalAiEngine {

    override val id: String = "fake-echo-v1"
    override val displayName: String = "Fake echo engine (phase 1, no model)"

    @Volatile
    private var ready: Boolean = true

    override fun isReady(): Boolean = ready

    override suspend fun load(): EngineLoadResult {
        ready = true
        return EngineLoadResult.Loaded(engineId = id, memoryEstimateBytes = 0L)
    }

    override suspend fun unload() {
        ready = false
    }

    override suspend fun plan(request: PlanRequest): Plan = planner(request)

    override suspend fun judge(request: JudgeRequest): Verdict {
        val failed = request.steps.firstOrNull { it.status != com.cloak.agent.domain.model.StepStatus.SUCCEEDED && it.status != com.cloak.agent.domain.model.StepStatus.SKIPPED }
        if (failed != null) {
            return Verdict(
                complete = false,
                answer = "I could not finish the task. Step ${failed.index + 1} failed: ${failed.error ?: "unknown error"}",
                reason = "step_failed",
            )
        }
        val summary = request.steps.joinToString(separator = "\n") { step ->
            "${step.index + 1}. ${step.description} -> ${step.output ?: "no output"}"
        }
        return Verdict(
            complete = true,
            answer = if (summary.isBlank()) "No steps were needed." else "Finished:\n$summary",
        )
    }

    companion object {

        /** Plans one read-only device call based on keywords in the instruction. */
        fun keywordPlan(request: PlanRequest): Plan {
            val text = request.instruction.lowercase()
            val tool = when {
                "battery" in text || "charge" in text -> "get_battery_status"
                "storage" in text || "space" in text || "disk" in text -> "get_storage_status"
                "network" in text || "wifi" in text || "online" in text -> "get_network_status"
                else -> "get_device_information"
            }
            val step = PlannedStep(
                description = "Read ${tool.removePrefix("get_").replace('_', ' ')}",
                toolName = tool,
                arguments = JsonObject(emptyMap()),
            )
            if (tool !in request.availableTools) {
                return Plan(steps = emptyList(), notes = "The fake engine wanted '$tool' but it is not registered.")
            }
            return Plan(
                steps = listOf(step),
                notes = "Fake engine: no model is loaded in phase 1, so this plan uses one read-only device tool.",
            )
        }

        /** Helper for tests and for scripted plans that need simple arguments. */
        fun argumentsOf(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject {
            pairs.forEach { (key, value) -> put(key, kotlinx.serialization.json.JsonPrimitive(value)) }
        }
    }
}
