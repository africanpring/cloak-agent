package com.cloak.agent.agent

import com.cloak.agent.domain.model.TaskRequest

/**
 * Called once after a task succeeds. The implementation extracts candidate
 * memories and saves only the high-confidence ones without asking.
 */
fun interface TaskMemoryHook {
    suspend fun onTaskFinished(request: TaskRequest, answer: String, taskId: Long)
}
