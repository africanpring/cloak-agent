package com.cloak.agent.tools

import kotlinx.serialization.json.JsonObject

/**
 * A registered tool whose engine is not built yet.
 *
 * This is deliberately a working class, not a TODO: it has a real name,
 * description and schema, the registry can validate its arguments and check its
 * permissions, and it always answers with a clear NOT_IMPLEMENTED result. When
 * phase 2/3 lands, the subclass swaps the base for a real implementation; the
 * registry, planner and logs do not change.
 */
abstract class PhaseOneTool(
    final override val name: String,
    final override val description: String,
    final override val inputSchema: JsonObject,
    final override val requiredPermissions: Set<ToolPermission> = emptySet(),
    final override val risk: RiskLevel = RiskLevel.LOW,
) : Tool {

    /** Phase in which this tool becomes real, per the master spec. */
    protected abstract val plannedPhase: Int

    /** What must be in place before this tool can work. */
    protected abstract val requirement: String

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
        ToolResult.failure(
            ToolErrorCode.NOT_IMPLEMENTED,
            "'$name' is registered but not implemented in phase 1. " +
                "It needs phase $plannedPhase: $requirement No action was taken on the device.",
        )
}
