package com.cloak.agent.memory

import com.cloak.agent.data.local.dao.PreferenceDao
import com.cloak.agent.data.local.dao.TaskDao
import com.cloak.agent.data.local.dao.TaskStepDao
import com.cloak.agent.data.local.dao.ToolExecutionLogDao
import com.cloak.agent.data.local.entity.TaskEntity
import com.cloak.agent.data.local.entity.TaskStepEntity
import com.cloak.agent.data.local.entity.ToolExecutionLogEntity
import com.cloak.agent.data.local.entity.UserPreferenceEntity
import com.cloak.agent.domain.model.StepStatus
import com.cloak.agent.domain.model.TaskStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class FakeTaskDao : TaskDao {
    val tasks = mutableListOf<TaskEntity>()
    private var nextId = 1L
    var stepsByTask: Map<Long, List<TaskStepEntity>> = emptyMap()

    override suspend fun insert(task: TaskEntity): Long {
        val id = nextId++
        tasks += task.copy(id = id)
        return id
    }

    override suspend fun update(task: TaskEntity) {
        tasks.replaceAll { if (it.id == task.id) task else it }
    }

    override suspend fun updateStatus(id: Long, status: String, currentStepIndex: Int, errorMessage: String?, updatedAt: Long) = Unit

    override suspend fun finish(id: Long, status: String, resultSummary: String?, errorMessage: String?, updatedAt: Long, completedAt: Long) {
        tasks.replaceAll {
            if (it.id == id) {
                it.copy(
                    status = TaskStatus.valueOf(status),
                    resultSummary = resultSummary,
                    errorMessage = errorMessage,
                    completedAt = completedAt,
                )
            } else {
                it
            }
        }
    }

    override fun observeRecent(limit: Int): Flow<List<TaskEntity>> = flowOf(tasks.take(limit))

    override fun observeActive(): Flow<List<TaskEntity>> = flowOf(emptyList())

    override suspend fun findById(id: Long): TaskEntity? = tasks.firstOrNull { it.id == id }

    override suspend fun findUnfinished(): TaskEntity? = null

    override suspend fun delete(id: Long) = Unit

    override suspend fun history(from: Long?, to: Long?, status: String?, tool: String?, limit: Int, offset: Int): List<TaskEntity> =
        tasks
            .filter { from == null || it.createdAt >= from }
            .filter { to == null || it.createdAt <= to }
            .filter { status == null || it.status.name == status }
            .filter { tool == null || stepsByTask[it.id].orEmpty().any { step -> step.toolName == tool } }
            .sortedByDescending { it.createdAt }
            .drop(offset)
            .take(limit)
}

class FakeStepDao : TaskStepDao {
    val steps = mutableListOf<TaskStepEntity>()

    override suspend fun insert(step: TaskStepEntity): Long {
        steps += step
        return step.id
    }

    override fun observeForTask(taskId: Long): Flow<List<TaskStepEntity>> = flowOf(forTaskSync(taskId))

    override suspend fun forTask(taskId: Long): List<TaskStepEntity> = forTaskSync(taskId)

    private fun forTaskSync(taskId: Long) = steps.filter { it.taskId == taskId }.sortedBy { it.stepIndex }

    override suspend fun successCount(taskId: Long): Int =
        steps.count { it.taskId == taskId && it.status == StepStatus.SUCCEEDED }
}

class FakeLogDao : ToolExecutionLogDao {
    val logs = mutableListOf<ToolExecutionLogEntity>()
    override suspend fun insert(log: ToolExecutionLogEntity): Long {
        logs += log
        return logs.size.toLong()
    }

    override fun observeRecent(limit: Int): Flow<List<ToolExecutionLogEntity>> = flowOf(emptyList())
    override suspend fun forTask(taskId: Long): List<ToolExecutionLogEntity> = emptyList()
    override suspend fun countForTask(taskId: Long): Int = 0
    override suspend fun deleteOlderThan(before: Long) = Unit
}

class FakePreferenceDao : PreferenceDao {
    val values = mutableMapOf<String, String>()

    override suspend fun put(preference: UserPreferenceEntity) {
        values[preference.key] = preference.value
    }

    override suspend fun get(key: String): UserPreferenceEntity? =
        values[key]?.let { UserPreferenceEntity(key, it, 0L) }

    override fun observeAll(): Flow<List<UserPreferenceEntity>> = flowOf(emptyList())

    override suspend fun delete(key: String) {
        values.remove(key)
    }
}
