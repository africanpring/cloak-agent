package com.cloak.agent.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.cloak.agent.domain.model.ToolOutcome

/** Small key/value store for user preferences. */
@Entity(tableName = "user_preferences")
data class UserPreferenceEntity(
    @PrimaryKey val key: String,
    val value: String,
    val updatedAt: Long,
)

/** Local audit log. Every tool call writes one row. */
@Entity(
    tableName = "tool_logs",
    indices = [Index("taskId"), Index("createdAt"), Index("toolName")],
)
data class ToolExecutionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long? = null,
    val stepIndex: Int? = null,
    val toolName: String,
    val argumentsJson: String,
    val outcome: ToolOutcome,
    val durationMs: Long,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long,
)

/** Single-row table with the agent configuration. Always id = 1. */
@Entity(tableName = "agent_config")
data class AgentConfigEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val modelId: String,
    val modelDisplayName: String,
    val modelPath: String?,
    val maxSteps: Int,
    val maxRetries: Int,
    val stepTimeoutMs: Long,
    val offlineOnly: Boolean,
    val requireApprovalForSensitive: Boolean,
    val memoryEnabled: Boolean,
    val temperature: Double,
    @ColumnInfo(defaultValue = "0.9")
    val topP: Double = 0.9,
    @ColumnInfo(defaultValue = "4096")
    val contextSize: Int = 4096,
    @ColumnInfo(defaultValue = "512")
    val maxOutputTokens: Int = 512,
    val updatedAt: Long,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
