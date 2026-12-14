package com.cloak.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.cloak.agent.data.local.entity.TaskEntity
import com.cloak.agent.data.local.entity.TaskStepEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {

    @Insert
    suspend fun insert(task: TaskEntity): Long

    @Update
    suspend fun update(task: TaskEntity)

    @Query(
        "UPDATE tasks SET status = :status, currentStepIndex = :currentStepIndex, " +
            "errorMessage = :errorMessage, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun updateStatus(
        id: Long,
        status: String,
        currentStepIndex: Int,
        errorMessage: String?,
        updatedAt: Long,
    )

    @Query(
        "UPDATE tasks SET status = :status, resultSummary = :resultSummary, errorMessage = :errorMessage, " +
            "updatedAt = :updatedAt, completedAt = :completedAt WHERE id = :id",
    )
    suspend fun finish(
        id: Long,
        status: String,
        resultSummary: String?,
        errorMessage: String?,
        updatedAt: Long,
        completedAt: Long,
    )

    @Query("SELECT * FROM tasks ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE status IN ('PLANNING', 'RUNNING_STEP', 'WAITING_APPROVAL') ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun findById(id: Long): TaskEntity?

    @Query("SELECT * FROM tasks WHERE status IN ('PLANNING', 'RUNNING_STEP', 'WAITING_APPROVAL') LIMIT 1")
    suspend fun findUnfinished(): TaskEntity?

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        "SELECT * FROM tasks WHERE (:from IS NULL OR createdAt >= :from) " +
            "AND (:to IS NULL OR createdAt <= :to) " +
            "AND (:status IS NULL OR status = :status) " +
            "AND (:tool IS NULL OR id IN (SELECT taskId FROM task_steps WHERE toolName = :tool)) " +
            "ORDER BY createdAt DESC LIMIT :limit OFFSET :offset",
    )
    suspend fun history(
        from: Long?,
        to: Long?,
        status: String?,
        tool: String?,
        limit: Int,
        offset: Int,
    ): List<TaskEntity>
}

@Dao
interface TaskStepDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(step: TaskStepEntity): Long

    @Query("SELECT * FROM task_steps WHERE taskId = :taskId ORDER BY stepIndex ASC")
    fun observeForTask(taskId: Long): Flow<List<TaskStepEntity>>

    @Query("SELECT * FROM task_steps WHERE taskId = :taskId ORDER BY stepIndex ASC")
    suspend fun forTask(taskId: Long): List<TaskStepEntity>

    @Query("SELECT COUNT(*) FROM task_steps WHERE taskId = :taskId AND status = 'SUCCEEDED'")
    suspend fun successCount(taskId: Long): Int
}
