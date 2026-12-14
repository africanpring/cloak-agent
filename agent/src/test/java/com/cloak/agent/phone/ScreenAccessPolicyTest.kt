package com.cloak.agent.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenAccessPolicyTest {

    private fun evaluate(
        connected: Boolean = true,
        paused: Boolean = false,
        foreground: String? = "com.example.app",
        blocked: Set<String> = emptySet(),
    ) = ScreenAccessPolicy.evaluate(
        serviceConnected = connected,
        paused = paused,
        foregroundPackage = foreground,
        ownPackage = "com.cloak.agent",
        blockedPackages = blocked,
    )

    @Test
    fun allowsWhenEverythingIsOn() {
        assertEquals(ScreenAccessPolicy.Decision.Allowed, evaluate())
    }

    @Test
    fun refusesWhenTheServiceIsOff() {
        assertEquals(ScreenAccessPolicy.Decision.ServiceDisabled, evaluate(connected = false))
    }

    @Test
    fun refusesWhenPaused() {
        assertEquals(ScreenAccessPolicy.Decision.Paused, evaluate(paused = true))
    }

    @Test
    fun refusesWhenNoAppIsInFront() {
        assertEquals(ScreenAccessPolicy.Decision.NoForegroundApp, evaluate(foreground = null))
        assertEquals(ScreenAccessPolicy.Decision.NoForegroundApp, evaluate(foreground = "  "))
    }

    @Test
    fun refusesBlockedApps() {
        val decision = evaluate(foreground = "com.example.bank", blocked = setOf("com.example.bank"))
        assertTrue(decision is ScreenAccessPolicy.Decision.Blocked)
        assertEquals("com.example.bank", (decision as ScreenAccessPolicy.Decision.Blocked).packageName)
    }

    @Test
    fun blockingIsExactPackageOnly() {
        assertEquals(
            ScreenAccessPolicy.Decision.Allowed,
            evaluate(foreground = "com.example.bank2", blocked = setOf("com.example.bank")),
        )
    }

    @Test
    fun pauseWinsOverAllowedForeground() {
        assertEquals(ScreenAccessPolicy.Decision.Paused, evaluate(paused = true, foreground = "com.example.app"))
    }
}
