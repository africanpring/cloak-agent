package com.cloak.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.cloak.agent.data.local.entity.AgentConfigEntity
import com.cloak.agent.data.local.entity.ToolExecutionLogEntity
import com.cloak.agent.data.local.entity.UserPreferenceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PreferenceDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(preference: UserPreferenceEntity)

    @Query("SELECT * FROM user_preferences WHERE key = :key")
    suspend fun get(key: String): UserPreferenceEntity?

    @Query("SELECT * FROM user_preferences ORDER BY key ASC")
    fun observeAll(): Flow<List<UserPreferenceEntity>>

    @Query("DELETE FROM user_preferences WHERE key = :key")
    suspend fun delete(key: String)
}

@Dao
interface ToolExecutionLogDao {

    @Insert
    suspend fun insert(log: ToolExecutionLogEntity): Long

    @Query("SELECT * FROM tool_logs ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ToolExecutionLogEntity>>

    @Query("SELECT * FROM tool_logs WHERE taskId = :taskId ORDER BY createdAt ASC")
    suspend fun forTask(taskId: Long): List<ToolExecutionLogEntity>

    @Query("SELECT COUNT(*) FROM tool_logs WHERE taskId = :taskId")
    suspend fun countForTask(taskId: Long): Int

    @Query("DELETE FROM tool_logs WHERE createdAt < :before")
    suspend fun deleteOlderThan(before: Long)
}

@Dao
interface AgentConfigDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(config: AgentConfigEntity)

    @Query("SELECT * FROM agent_config WHERE id = 1")
    suspend fun get(): AgentConfigEntity?

    @Query("SELECT * FROM agent_config WHERE id = 1")
    fun observe(): Flow<AgentConfigEntity?>
}
