package com.cloak.agent.tools.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.cloak.agent.accessibility.AgentAccessibilityService
import com.cloak.agent.phone.PhoneEnvironment
import com.cloak.agent.phone.ScreenAccessPolicy
import com.cloak.agent.phone.ScreenActionGuard
import com.cloak.agent.phone.ScreenSnapshot
import com.cloak.agent.phone.ScreenTreeBuilder
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.phoneEnvironmentOrNull
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** A live screen session: service, current snapshot and the task key. */
internal class ScreenSession(
    val env: PhoneEnvironment,
    val service: AgentAccessibilityService,
    val snapshot: ScreenSnapshot,
    val taskKey: String,
)

internal sealed interface SessionResult {
    data class Ready(val session: ScreenSession) : SessionResult
    data class Failed(val result: ToolResult) : SessionResult
}

/**
 * Shared checks and helpers for the screen tools. Every tool goes through
 * [open], so the service, the pause switch, the block list and the tree read
 * behave the same everywhere.
 */
internal object ScreenToolSupport {

    fun environment(context: ToolContext): PhoneEnvironment? = context.phoneEnvironmentOrNull()

    fun precondition(): ToolResult = ToolResult.failure(
        ToolErrorCode.PRECONDITION_FAILED,
        "Phone control is not available in this context.",
    )

    suspend fun open(context: ToolContext): SessionResult {
        val env = environment(context) ?: return SessionResult.Failed(precondition())
        val service = env.service()
        if (service == null) {
            return SessionResult.Failed(
                ToolResult.failure(
                    ToolErrorCode.SERVICE_DISABLED,
                    "The accessibility service is off. Turn it on in Permissions > Screen control.",
                ),
            )
        }

        val blocked = runCatching { env.blockedApps.blockedPackages().toSet() }
            .getOrDefault(emptySet())
        val foreground = AgentAccessibilityService.foreground.value?.packageName

        val decision = ScreenAccessPolicy.evaluate(
            serviceConnected = true,
            paused = env.preferences.paused.value,
            foregroundPackage = foreground,
            ownPackage = env.ownPackage,
            blockedPackages = blocked,
        )

        when (decision) {
            ScreenAccessPolicy.Decision.Allowed -> Unit
            ScreenAccessPolicy.Decision.ServiceDisabled -> return SessionResult.Failed(
                ToolResult.failure(
                    ToolErrorCode.SERVICE_DISABLED,
                    "The accessibility service is off.",
                ),
            )
            ScreenAccessPolicy.Decision.Paused -> return SessionResult.Failed(
                ToolResult.failure(
                    ToolErrorCode.PHONE_CONTROL_PAUSED,
                    "Phone control is paused. Turn it back on in the Permissions screen.",
                ),
            )
            ScreenAccessPolicy.Decision.NoForegroundApp -> return SessionResult.Failed(
                ToolResult.failure(
                    ToolErrorCode.TARGET_NOT_FOUND,
                    "No app is in front right now.",
                ),
            )
            is ScreenAccessPolicy.Decision.Blocked -> return SessionResult.Failed(
                ToolResult.failure(
                    ToolErrorCode.APP_BLOCKED,
                    "\"${decision.packageName}\" is on your block list, so the agent cannot control it.",
                ),
            )
        }

        val read = service.reader().read()
            ?: return SessionResult.Failed(
                ToolResult.failure(
                    ToolErrorCode.TARGET_NOT_FOUND,
                    "The active window cannot be read. Some apps hide their content.",
                ),
            )

        return SessionResult.Ready(
            ScreenSession(
                env = env,
                service = service,
                snapshot = read.snapshot,
                taskKey = context.taskId?.toString() ?: "no-task",
            ),
        )
    }

    /** Returns null when the action may run, or the tool result to return. */
    suspend fun guard(
        session: ScreenSession,
        repeatKey: String?,
    ): ToolResult? = when (val decision = session.env.guard.beforeAction(session.taskKey, repeatKey)) {
        ScreenActionGuard.Decision.Allowed -> null
        is ScreenActionGuard.Decision.TooManyActions -> ToolResult.failure(
            ToolErrorCode.LIMIT_EXCEEDED,
            "This task already used ${decision.limit} screen actions. Start a new task to continue.",
        )
        is ScreenActionGuard.Decision.RepeatedClick -> ToolResult.failure(
            ToolErrorCode.DUPLICATE_ACTION,
            "The agent tried to click the same element more than ${decision.limit} times. It stopped to avoid a loop.",
        )
    }

    suspend fun <T> withIndicator(
        env: PhoneEnvironment,
        label: String,
        block: suspend () -> T,
    ): T {
        env.monitor.begin(label)
        return try {
            block()
        } finally {
            env.monitor.end()
        }
    }

    fun string(arguments: JsonObject, key: String): String? =
        (arguments[key] as? JsonPrimitive)?.contentOrNull

    fun int(arguments: JsonObject, key: String): Int? =
        (arguments[key] as? JsonPrimitive)?.intOrNull

    fun bool(arguments: JsonObject, key: String): Boolean? =
        (arguments[key] as? JsonPrimitive)?.booleanOrNull

    /** Writes text into an editable node. */
    fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        }.getOrDefault(false)
    }

    /** The node itself, or the closest clickable parent. */
    fun clickableAncestor(node: AccessibilityNodeInfo, maxHops: Int = 5): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops <= maxHops) {
            if (current.isClickable && current.isEnabled) return current
            current = runCatching { current?.parent }.getOrNull()
            hops++
        }
        return null
    }

    fun click(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)

    fun scroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return runCatching { node.performAction(action) }.getOrDefault(false)
    }

    suspend fun dispatchPath(
        service: AccessibilityService,
        path: Path,
        durationMs: Long,
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val gesture = runCatching {
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
                .build()
        }.getOrNull()

        if (gesture == null) {
            if (continuation.isActive) continuation.resume(false)
            return@suspendCancellableCoroutine
        }

        val dispatched = runCatching {
            service.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
                null,
            )
        }.getOrDefault(false)

        if (!dispatched && continuation.isActive) continuation.resume(false)
    }

    fun readLimits(): ScreenTreeBuilder.Limits = ScreenTreeBuilder.Limits()
}
