package com.cloak.agent.phone

import kotlinx.coroutines.delay

/**
 * Stops the agent from hammering the screen.
 *
 * - a minimum gap between screen actions in one task,
 * - a cap on screen actions per task,
 * - a cap on identical clicks on the same node in one task.
 *
 * Pure apart from an injected sleeper, so the rules are unit tested with a fake
 * clock.
 */
class ScreenActionGuard(
    private val minActionIntervalMs: Long = 350,
    private val maxActionsPerTask: Int = 60,
    private val maxRepeatedClicksOnNode: Int = 3,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {

    sealed interface Decision {
        data object Allowed : Decision
        data class TooManyActions(val limit: Int) : Decision
        data class RepeatedClick(val nodeId: String, val limit: Int) : Decision
    }

    private val lastActionAt = HashMap<String, Long>()
    private val actionCounts = HashMap<String, Int>()
    private val clickCounts = HashMap<String, Int>()

    /**
     * Call once before a screen action. It waits when the action comes too soon
     * and counts the action when it is allowed.
     *
     * [repeatKey] is used for click loops (normally the node id).
     */
    suspend fun beforeAction(taskKey: String, repeatKey: String? = null): Decision {
        val actions = actionCounts.getOrDefault(taskKey, 0)
        if (actions >= maxActionsPerTask) return Decision.TooManyActions(maxActionsPerTask)

        val clickKey = repeatKey?.let { "${taskKey}|$it" }
        val clicks = clickKey?.let { clickCounts.getOrDefault(it, 0) } ?: 0
        if (clickKey != null && clicks >= maxRepeatedClicksOnNode) {
            return Decision.RepeatedClick(repeatKey, maxRepeatedClicksOnNode)
        }

        val last = lastActionAt.getOrDefault(taskKey, Long.MIN_VALUE)
        if (last != Long.MIN_VALUE) {
            val elapsed = clock() - last
            val wait = minActionIntervalMs - elapsed
            if (wait > 0) sleeper(wait)
        }

        lastActionAt[taskKey] = clock()
        actionCounts[taskKey] = actions + 1
        if (clickKey != null) clickCounts[clickKey] = clicks + 1
        return Decision.Allowed
    }

    fun actionsInTask(taskKey: String): Int = actionCounts.getOrDefault(taskKey, 0)

    fun resetTask(taskKey: String) {
        actionCounts.remove(taskKey)
        lastActionAt.remove(taskKey)
        clickCounts.keys.removeAll { it.startsWith("$taskKey|") }
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 350L
        const val DEFAULT_MAX_ACTIONS_PER_TASK = 60
        const val DEFAULT_MAX_REPEATED_CLICKS = 3
    }
}
