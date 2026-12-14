package com.cloak.agent.phone

import android.content.Context
import com.cloak.agent.accessibility.AgentAccessibilityService
import com.cloak.agent.data.local.dao.BlockedAppDao

/**
 * Everything the screen and app tools need, in one place. The dependency
 * container creates it once and hands it to tools through AndroidToolContext.
 */
class PhoneEnvironment(
    val context: Context,
    val ownPackage: String,
    val monitor: PhoneControlMonitor,
    val guard: ScreenActionGuard,
    val preferences: PhoneControlPreferences,
    val blockedApps: BlockedAppDao,
    val apps: AppManager,
    val sharing: ShareService,
    val screenshots: ScreenshotStore,
) {
    fun service(): AgentAccessibilityService? = AgentAccessibilityService.current()
}
