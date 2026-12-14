package com.cloak.agent.agent

import com.cloak.agent.data.local.AgentDatabase
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.data.local.entity.TaskEntity
import com.cloak.agent.data.local.entity.TaskStepEntity
import com.cloak.agent.data.local.entity.ToolExecutionLogEntity
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.MessageRole
import com.cloak.agent.domain.model.StepRecord
import com.cloak.agent.domain.model.TaskRequest
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.domain.model.ToolLogEntry

/**
 * Where the orchestrator writes its history. The Room implementation below is
 * used by the app; tests use an in-memory implementation.
 */
interface ExecutionRecorder {
    suspend fun startTask(request: TaskRequest, limits: ExecutionLimits, now: Long): Long

    suspend fun updateTaskStatus(
        taskId: Long,
        status: TaskStatus,
        stepIndex: Int,
        error: String?,
        now: Long,
    )

    suspend fun recordStep(record: StepRecord)

    suspend fun logToolCall(entry: ToolLogEntry)

    suspend fun appendMessage(
        conversationId: Long?,
        taskId: Long?,
        role: MessageRole,
        content: String,
        toolName: String?,
        now: Long,
    )

    suspend fun finishTask(
        taskId: Long,
        status: TaskStatus,
        answer: String?,
        error: String?,
        now: Long,
    )

    /** Stores which engine and settings this conversation used. */
    suspend fun noteEngine(
        conversationId: Long?,
        engineId: String,
        engineName: String,
        settingsJson: String,
    ) = Unit
}

/** Writes every task, step, tool call and message to Room. */
class RoomExecutionRecorder(private val database: AgentDatabase) : ExecutionRecorder {

    override suspend fun startTask(request: TaskRequest, limits: ExecutionLimits, now: Long): Long =
        database.taskDao().insert(
            TaskEntity(
                conversationId = request.conversationId,
                instruction = request.instruction,
                status = TaskStatus.PLANNING,
                maxSteps = limits.maxSteps,
                createdAt = now,
                updatedAt = now,
            ),
        )

    override suspend fun updateTaskStatus(
        taskId: Long,
        status: TaskStatus,
        stepIndex: Int,
        error: String?,
        now: Long,
    ) {
        database.taskDao().updateStatus(taskId, status.name, stepIndex, error, now)
    }

    override suspend fun recordStep(record: StepRecord) {
        database.taskStepDao().insert(
            TaskStepEntity(
                taskId = record.taskId,
                stepIndex = record.stepIndex,
                description = record.description,
                toolName = record.toolName,
                argumentsJson = record.argumentsJson,
                status = record.status,
                attempts = record.attempts,
                approved = record.approved,
                outputJson = record.outputJson,
                errorCode = record.errorCode,
                errorMessage = record.errorMessage,
                startedAt = record.startedAt,
                finishedAt = record.finishedAt,
            ),
        )
    }

    override suspend fun logToolCall(entry: ToolLogEntry) {
        database.toolLogDao().insert(
            ToolExecutionLogEntity(
                taskId = entry.taskId,
                stepIndex = entry.stepIndex,
                toolName = entry.toolName,
                argumentsJson = entry.argumentsJson,
                outcome = entry.outcome,
                durationMs = entry.durationMs,
                errorCode = entry.errorCode,
                errorMessage = entry.errorMessage,
                createdAt = entry.createdAt,
            ),
        )
    }

    override suspend fun appendMessage(
        conversationId: Long?,
        taskId: Long?,
        role: MessageRole,
        content: String,
        toolName: String?,
        now: Long,
    ) {
        val conversation = conversationId ?: return
        database.messageDao().insert(
            MessageEntity(
                conversationId = conversation,
                taskId = taskId,
                role = role,
                content = content,
                toolName = toolName,
                createdAt = now,
            ),
        )
        database.conversationDao().touch(conversation, now)
    }

    override suspend fun noteEngine(
        conversationId: Long?,
        engineId: String,
        engineName: String,
        settingsJson: String,
    ) {
        if (conversationId != null) {
            database.conversationDao().setEngine(conversationId, engineId, engineName, settingsJson)
        }
    }

    override suspend fun finishTask(
        taskId: Long,
        status: TaskStatus,
        answer: String?,
        error: String?,
        now: Long,
    ) {
        database.taskDao().finish(taskId, status.name, answer, error, now, now)
        if (answer != null) {
            val task = database.taskDao().findById(taskId)
            appendMessage(
                conversationId = task?.conversationId,
                taskId = taskId,
                role = MessageRole.ASSISTANT,
                content = answer,
                toolName = null,
                now = now,
            )
        }
    }
}
