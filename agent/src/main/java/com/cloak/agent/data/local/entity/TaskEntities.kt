package com.cloak.agent.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskStatus

@Entity(
    tableName = "tasks",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("conversationId"), Index("status"), Index("createdAt")],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long? = null,
    val instruction: String,
    val status: TaskStatus,
    val maxSteps: Int,
    val currentStepIndex: Int = -1,
    val resultSummary: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long? = null,
)

@Entity(
    tableName = "task_steps",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId"), Index(value = ["taskId", "stepIndex"], unique = true)],
)
data class TaskStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val stepIndex: Int,
    val description: String,
    val toolName: String,
    val argumentsJson: String,
    val status: StepStatus,
    val attempts: Int,
    val approved: Boolean,
    val outputJson: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val startedAt: Long,
    val finishedAt: Long? = null,
)
