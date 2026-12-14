package com.cloak.agent.domain.model

import kotlinx.serialization.json.JsonObject

/** One planned action. The model must name a registered tool. */
data class PlannedStep(
    val description: String,
    val toolName: String,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

/** Result of the planning call. */
data class Plan(
    val steps: List<PlannedStep>,
    val notes: String? = null,
)

/** A user instruction turned into a unit of work. */
data class TaskRequest(
    val instruction: String,
    val conversationId: Long? = null,
)

/** Hard limits for one task. All values are enforced by the orchestrator. */
data class ExecutionLimits(
    val maxSteps: Int = 8,
    val maxRetries: Int = 1,
    val stepTimeoutMs: Long = 15_000L,
    val taskTimeoutMs: Long = 120_000L,
) {
    init {
        require(maxSteps in 1..50) { "maxSteps must be in 1..50" }
        require(maxRetries in 0..5) { "maxRetries must be in 0..5" }
        require(stepTimeoutMs > 0) { "stepTimeoutMs must be positive" }
        require(taskTimeoutMs > 0) { "taskTimeoutMs must be positive" }
    }
}

/** One step as the UI sees it. */
data class StepState(
    val index: Int,
    val description: String,
    val toolName: String,
    val argumentsJson: String,
    val status: StepStatus = StepStatus.PENDING,
    val attempts: Int = 0,
    val output: String? = null,
    val error: String? = null,
)

/** Approval request shown to the user before a sensitive action runs. */
data class PendingApproval(
    val stepIndex: Int,
    val toolName: String,
    val description: String,
    val argumentsJson: String,
    val reason: String,
)

/** Everything the UI needs to draw the agent. One immutable snapshot. */
data class AgentState(
    val taskId: Long? = null,
    val conversationId: Long? = null,
    val status: TaskStatus = TaskStatus.IDLE,
    val instruction: String = "",
    val planNotes: String? = null,
    val currentStepIndex: Int = -1,
    val steps: List<StepState> = emptyList(),
    val pendingApproval: PendingApproval? = null,
    val error: String? = null,
    val finalAnswer: String? = null,
    /** Text streamed from the model for the current step. */
    val streamingText: String = "",
) {
    val activeStep: StepState? get() = steps.getOrNull(currentStepIndex)
}

/** Final result of a finished task run. */
sealed interface TaskOutcome {
    data class Success(val taskId: Long, val answer: String) : TaskOutcome
    data class Failure(val taskId: Long, val message: String, val failedStep: Int? = null) : TaskOutcome
    data class Cancelled(val taskId: Long) : TaskOutcome
    data class Rejected(val reason: String) : TaskOutcome
}

/** Persisted row for one step attempt, written by the execution recorder. */
data class StepRecord(
    val taskId: Long,
    val stepIndex: Int,
    val description: String,
    val toolName: String,
    val argumentsJson: String,
    val status: StepStatus,
    val attempts: Int,
    val approved: Boolean,
    val outputJson: String?,
    val errorCode: String?,
    val errorMessage: String?,
    val startedAt: Long,
    val finishedAt: Long,
)

/** Persisted row for the audit log. One tool call, one row. */
data class ToolLogEntry(
    val taskId: Long?,
    val stepIndex: Int?,
    val toolName: String,
    val argumentsJson: String,
    val outcome: ToolOutcome,
    val durationMs: Long,
    val errorCode: String?,
    val errorMessage: String?,
    val createdAt: Long,
)
