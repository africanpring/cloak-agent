package com.cloak.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import com.cloak.agent.phone.AccessibilityScreenReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user currently sees in front of them. */
data class ForegroundScreen(
    val packageName: String,
    val windowTitle: String?,
    val since: Long,
)

/**
 * The only component that can see and act on other apps.
 *
 * It is declared in the manifest with BIND_ACCESSIBILITY_SERVICE and must be
 * turned on by the user in Android settings. When it is off, [current] returns
 * null and every screen tool answers SERVICE_DISABLED.
 *
 * All observations go through [AccessibilityScreenReader]; this class only
 * keeps the live reference and the foreground state.
 */
class AgentAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_CLICKED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 100
        }
        _connected.value = true
        refreshForeground(null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> refreshForeground(event.packageName)
            else -> Unit
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        _connected.value = false
        _foreground.value = null
        super.onDestroy()
    }

    fun reader(): AccessibilityScreenReader = AccessibilityScreenReader(this)

    private fun refreshForeground(packageName: CharSequence?) {
        val root = runCatching { rootInActiveWindow }.getOrNull()
        val resolved = packageName?.toString()?.takeIf { it.isNotBlank() }
            ?: root?.packageName?.toString()
            ?: return
        val title = runCatching { root?.window?.title?.toString() }.getOrNull()
        val previous = _foreground.value
        _foreground.value = ForegroundScreen(
            packageName = resolved,
            windowTitle = title,
            since = if (previous?.packageName == resolved) previous.since else System.currentTimeMillis(),
        )
    }

    companion object {
        @Volatile
        private var instance: AgentAccessibilityService? = null

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        private val _foreground = MutableStateFlow<ForegroundScreen?>(null)
        val foreground: StateFlow<ForegroundScreen?> = _foreground.asStateFlow()

        fun current(): AgentAccessibilityService? = instance

        fun isConnected(): Boolean = instance != null
    }
}
