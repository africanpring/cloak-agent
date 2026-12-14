package com.cloak.agent.domain.model

/**
 * Who wrote a message. The agent never pretends a tool result is a user message.
 */
enum class MessageRole { USER, ASSISTANT, TOOL, SYSTEM }

/**
 * Task lifecycle. IDLE means no task is running; the other values are the
 * states of the orchestrator state machine named in the spec.
 */
enum class TaskStatus {
    IDLE,
    PLANNING,
    RUNNING_STEP,
    WAITING_APPROVAL,
    DONE,
    FAILED,
    CANCELLED;

    val isActive: Boolean
        get() = this == PLANNING || this == RUNNING_STEP || this == WAITING_APPROVAL
}

/** State of one planned step inside a task. */
enum class StepStatus { PENDING, RUNNING, WAITING_APPROVAL, SUCCEEDED, FAILED, SKIPPED, CANCELLED }

/** Outcome of one tool call, as written to the audit log. */
enum class ToolOutcome { SUCCESS, FAILURE, DENIED, CANCELLED }
