package com.cloak.agent.data.repository

import com.cloak.agent.data.local.AgentDatabase
import com.cloak.agent.data.local.entity.AgentConfigEntity
import com.cloak.agent.data.local.entity.BlockedAppEntity
import com.cloak.agent.data.local.entity.ConversationEntity
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.data.local.entity.TaskEntity
import com.cloak.agent.data.local.entity.TaskStepEntity
import com.cloak.agent.data.local.entity.ToolExecutionLogEntity
import com.cloak.agent.domain.model.ExecutionLimits
import com.cloak.agent.domain.model.MessageRole
import kotlinx.coroutines.flow.Flow

/** Read and write side of the local memory for the UI. */
class AgentRepository(private val database: AgentDatabase) {

    fun observeConversations(): Flow<List<ConversationEntity>> = database.conversationDao().observeAll()

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        database.messageDao().observeForConversation(conversationId)

    suspend fun messagesFor(conversationId: Long): List<MessageEntity> =
        database.messageDao().forConversation(conversationId)

    suspend fun renameConversation(id: Long, title: String) {
        database.conversationDao().rename(id, title.trim().ifBlank { "Untitled" }, System.currentTimeMillis())
    }

    suspend fun deleteConversation(id: Long) {
        database.conversationDao().delete(id)
    }

    fun observeRecentTasks(limit: Int = 20): Flow<List<TaskEntity>> =
        database.taskDao().observeRecent(limit)

    fun observeFileCount(): Flow<Int> = database.fileIndexDao().observeCount()

    fun observeToolLogs(limit: Int = 20): Flow<List<ToolExecutionLogEntity>> =
        database.toolLogDao().observeRecent(limit)

    fun observeConfig(): Flow<AgentConfigEntity?> = database.agentConfigDao().observe()

    suspend fun config(): AgentConfigEntity? = database.agentConfigDao().get()

    suspend fun taskSteps(taskId: Long): List<TaskStepEntity> = database.taskStepDao().forTask(taskId)

    /** Reuses the most recent conversation, or creates one. */
    suspend fun ensureConversation(title: String, now: Long = System.currentTimeMillis()): Long {
        val latest = database.conversationDao().latest()
        if (latest != null) return latest.id
        return createConversation(title, now)
    }

    suspend fun createConversation(title: String, now: Long = System.currentTimeMillis()): Long =
        database.conversationDao().insert(
            ConversationEntity(title = title, createdAt = now, updatedAt = now),
        )

    suspend fun addMessage(
        conversationId: Long,
        role: MessageRole,
        content: String,
        taskId: Long? = null,
        now: Long = System.currentTimeMillis(),
    ): Long {
        val id = database.messageDao().insert(
            MessageEntity(
                conversationId = conversationId,
                taskId = taskId,
                role = role,
                content = content,
                createdAt = now,
            ),
        )
        database.conversationDao().touch(conversationId, now)
        return id
    }

    /** Creates the single config row with phase 1 defaults when it is missing. */
    suspend fun ensureConfig(
        engineId: String,
        engineDisplayName: String,
        limits: ExecutionLimits,
        now: Long = System.currentTimeMillis(),
    ): AgentConfigEntity {
        database.agentConfigDao().get()?.let { return it }
        val config = AgentConfigEntity(
            modelId = engineId,
            modelDisplayName = engineDisplayName,
            modelPath = null,
            maxSteps = limits.maxSteps,
            maxRetries = limits.maxRetries,
            stepTimeoutMs = limits.stepTimeoutMs,
            offlineOnly = true,
            requireApprovalForSensitive = true,
            memoryEnabled = true,
            temperature = 0.2,
            updatedAt = now,
        )
        database.agentConfigDao().put(config)
        return config
    }

    suspend fun updateConfig(config: AgentConfigEntity) {
        database.agentConfigDao().put(config.copy(updatedAt = System.currentTimeMillis()))
    }

    /** Returns the clamped step limit that is now stored. */
    suspend fun saveMaxSteps(steps: Int): Int {
        val clamped = steps.coerceIn(1, 50)
        val current = database.agentConfigDao().get() ?: return clamped
        database.agentConfigDao().put(
            current.copy(maxSteps = clamped, updatedAt = System.currentTimeMillis()),
        )
        return clamped
    }

    suspend fun unfinishedTask(): TaskEntity? = database.taskDao().findUnfinished()

    /** Saves generation settings, clamped to safe ranges. */
    suspend fun saveGenerationSettings(
        temperature: Double,
        topP: Double,
        contextSize: Int,
        maxOutputTokens: Int,
    ): AgentConfigEntity? {
        val current = database.agentConfigDao().get() ?: return null
        val context = contextSize.coerceIn(512, 16_384)
        val output = maxOutputTokens.coerceIn(64, 4_096).coerceAtMost(context / 2)
        val updated = current.copy(
            temperature = temperature.coerceIn(0.0, 2.0),
            topP = topP.coerceIn(0.1, 1.0),
            contextSize = context,
            maxOutputTokens = output,
            updatedAt = System.currentTimeMillis(),
        )
        database.agentConfigDao().put(updated)
        return updated
    }

    // --- Phone control block list (phase 3) ---

    fun observeBlockedApps(): Flow<List<BlockedAppEntity>> = database.blockedAppDao().observeAll()

    /** Adds one package to the block list. Returns false for an invalid id. */
    suspend fun blockApp(packageName: String, label: String?, now: Long = System.currentTimeMillis()): Boolean {
        val clean = packageName.trim()
        if (!PACKAGE_PATTERN.matches(clean)) return false
        database.blockedAppDao().put(BlockedAppEntity(packageName = clean, label = label, addedAt = now))
        return true
    }

    suspend fun unblockApp(packageName: String) {
        database.blockedAppDao().delete(packageName)
    }

    private companion object {
        val PACKAGE_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    }
}
