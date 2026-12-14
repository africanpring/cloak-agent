package com.cloak.agent.phone

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenActionGuardTest {

    private var now = 0L
    private val waits = mutableListOf<Long>()

    private fun guard(
        minIntervalMs: Long = 350,
        maxActions: Int = 5,
        maxClicks: Int = 2,
    ) = ScreenActionGuard(
        minActionIntervalMs = minIntervalMs,
        maxActionsPerTask = maxActions,
        maxRepeatedClicksOnNode = maxClicks,
        clock = { now },
        sleeper = { millis ->
            waits += millis
            now += millis
        },
    )

    @Test
    fun firstActionIsAllowed() = runTest {
        val decision = guard().beforeAction("task")
        assertEquals(ScreenActionGuard.Decision.Allowed, decision)
        assertTrue(waits.isEmpty())
    }

    @Test
    fun actionsCloserThanTheMinimumGapWait() = runTest {
        val subject = guard(minIntervalMs = 350)

        subject.beforeAction("task")
        now += 100
        subject.beforeAction("task")

        assertEquals(listOf(250L), waits)
    }

    @Test
    fun repeatedClicksOnTheSameNodeAreStopped() = runTest {
        val subject = guard(maxClicks = 2)

        assertEquals(ScreenActionGuard.Decision.Allowed, subject.beforeAction("task", "node-1"))
        assertEquals(ScreenActionGuard.Decision.Allowed, subject.beforeAction("task", "node-1"))
        val third = subject.beforeAction("task", "node-1")

        assertTrue(third is ScreenActionGuard.Decision.RepeatedClick)
        assertEquals("node-1", (third as ScreenActionGuard.Decision.RepeatedClick).nodeId)
    }

    @Test
    fun differentNodesDoNotCountAsDuplicates() = runTest {
        val subject = guard(maxClicks = 2)

        subject.beforeAction("task", "node-1")
        subject.beforeAction("task", "node-2")
        subject.beforeAction("task", "node-3")

        assertEquals(3, subject.actionsInTask("task"))
    }

    @Test
    fun duplicateCountingIsPerTask() = runTest {
        val subject = guard(maxClicks = 1)

        subject.beforeAction("task-a", "node-1")
        assertEquals(ScreenActionGuard.Decision.Allowed, subject.beforeAction("task-b", "node-1"))
    }

    @Test
    fun taskActionCapIsEnforced() = runTest {
        val subject = guard(maxActions = 3)

        repeat(3) { subject.beforeAction("task") }
        val fourth = subject.beforeAction("task")

        assertTrue(fourth is ScreenActionGuard.Decision.TooManyActions)
        assertEquals(3, (fourth as ScreenActionGuard.Decision.TooManyActions).limit)
    }

    @Test
    fun resetTaskClearsLimits() = runTest {
        val subject = guard(maxActions = 1)

        subject.beforeAction("task", "node-1")
        assertTrue(subject.beforeAction("task", "node-1") is ScreenActionGuard.Decision.TooManyActions)

        subject.resetTask("task")
        assertEquals(ScreenActionGuard.Decision.Allowed, subject.beforeAction("task", "node-1"))
    }
}
