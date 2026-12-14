package com.cloak.agent.tools.screen

import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.cloak.agent.BuildConfig
import com.cloak.agent.accessibility.AgentAccessibilityService
import com.cloak.agent.phone.GestureBounds
import com.cloak.agent.phone.ScreenTargetResolver
import com.cloak.agent.phone.ScreenshotCapturer
import com.cloak.agent.phone.TargetResolution
import com.cloak.agent.tools.RiskLevel
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolPermission
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.objectSchema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * SCREEN tools, phase 3. All six go through ScreenToolSupport.open, so the
 * accessibility service, the pause switch, the block list and the rate limit
 * are checked the same way every time.
 */

class InspectScreenTool : Tool {

    override val name: String = "inspect_screen"

    override val description: String =
        "Read the current screen as a compact element tree. Each element has a stable id, class, text, description, bounds and flags. Includes a short text summary."

    override val inputSchema: JsonObject = objectSchema {
        boolean(
            "includeInvisible",
            "Accepted for compatibility. Invisible elements are always skipped.",
            required = false,
        )
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.ACCESSIBILITY)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
        when (val opened = ScreenToolSupport.open(context)) {
            is SessionResult.Failed -> opened.result
            is SessionResult.Ready -> ToolResult.success(opened.session.snapshot.toJson())
        }
}

class ClickElementTool : Tool {

    override val name: String = "click_element"

    override val description: String =
        "Click one element from inspect_screen. Give its node id, or a text or content description when it is unique. The screen is re-read before the click."

    override val inputSchema: JsonObject = objectSchema {
        string("nodeId", "Stable element id from inspect_screen.", required = false, minLength = 1)
        string("text", "Visible text of the element.", required = false, minLength = 1)
        string("contentDescription", "Accessibility description of the element.", required = false, minLength = 1)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.ACCESSIBILITY)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
        withContext(Dispatchers.Default) {
            when (val opened = ScreenToolSupport.open(context)) {
                is SessionResult.Failed -> opened.result
                is SessionResult.Ready -> {
                    val session = opened.session
                    val resolution = ScreenTargetResolver.resolve(
                        snapshot = session.snapshot,
                        nodeId = ScreenToolSupport.string(arguments, "nodeId"),
                        text = ScreenToolSupport.string(arguments, "text"),
                        contentDescription = ScreenToolSupport.string(arguments, "contentDescription"),
                    )

                    when (resolution) {
                        is TargetResolution.NotFound -> ToolResult.failure(
                            ToolErrorCode.TARGET_NOT_FOUND,
                            resolution.reason,
                        )

                        is TargetResolution.Ambiguous -> ToolResult.failure(
                            ToolErrorCode.AMBIGUOUS_TARGET,
                            "${resolution.matches.size} elements match. Use a node id instead: " +
                                resolution.matches.joinToString(", ") { it.id },
                        )

                        is TargetResolution.Found -> {
                            ScreenToolSupport.guard(session, resolution.node.id)?.let { return@withContext it }
                            ScreenToolSupport.withIndicator(session.env, "click_element") {
                                val fresh = session.service.reader().read()?.nodes?.get(resolution.node.id)
                                    ?: return@withIndicator ToolResult.failure(
                                        ToolErrorCode.TARGET_NOT_FOUND,
                                        "The screen changed before the click. Read the screen again.",
                                    )
                                val target = ScreenToolSupport.clickableAncestor(fresh)
                                    ?: return@withIndicator ToolResult.failure(
                                        ToolErrorCode.TARGET_NOT_FOUND,
                                        "That element is not clickable.",
                                    )
                                if (!ScreenToolSupport.click(target)) {
                                    return@withIndicator ToolResult.failure(
                                        ToolErrorCode.EXECUTION_FAILED,
                                        "Android refused the click.",
                                    )
                                }
                                ToolResult.success(
                                    buildJsonObject {
                                        put("clickedId", resolution.node.id)
                                        put("label", resolution.node.label)
                                        put("package", session.snapshot.packageName)
                                    }.toString(),
                                )
                            }
                        }
                    }
                }
            }
        }
}

class TypeTextTool : Tool {

    override val name: String = "type_text"

    override val description: String =
        "Type text into an editable field. Uses the field with the input focus, or the given node id. Optionally submits with the IME enter action. Typing into another app needs approval."

    override val inputSchema: JsonObject = objectSchema {
        string("text", "Text to type.", maxLength = 2000)
        string("nodeId", "Element id of the field. Defaults to the focused field.", required = false, minLength = 1)
        boolean("submit", "Press the IME enter action after typing.", required = false)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.ACCESSIBILITY)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override suspend fun approvalRequired(arguments: JsonObject): Boolean {
        val foreground = AgentAccessibilityService.foreground.value?.packageName ?: return false
        return foreground != BuildConfig.APPLICATION_ID
    }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
        withContext(Dispatchers.Default) {
            val text = ScreenToolSupport.string(arguments, "text").orEmpty()
            val requestedId = ScreenToolSupport.string(arguments, "nodeId")
            val submit = ScreenToolSupport.bool(arguments, "submit") ?: false

            when (val opened = ScreenToolSupport.open(context)) {
                is SessionResult.Failed -> opened.result
                is SessionResult.Ready -> {
                    val session = opened.session
                    val read = session.service.reader().read()
                    if (read == null) {
                        return@withContext ToolResult.failure(
                            ToolErrorCode.TARGET_NOT_FOUND,
                            "The active window cannot be read.",
                        )
                    }

                    val targetId = requestedId ?: read.snapshot.nodes
                        .firstOrNull { it.editable && it.enabled }?.id
                        ?: return@withContext ToolResult.failure(
                            ToolErrorCode.TARGET_NOT_FOUND,
                            "No editable field is visible. Open the field first, or give a node id.",
                        )

                    val node = read.nodes[targetId]
                        ?: return@withContext ToolResult.failure(
                            ToolErrorCode.TARGET_NOT_FOUND,
                            "The field with id \"$targetId\" is not on the screen any more.",
                        )

                    if (!node.isEditable) {
                        return@withContext ToolResult.failure(
                            ToolErrorCode.TARGET_NOT_FOUND,
                            "That element is not an editable field.",
                        )
                    }

                    ScreenToolSupport.guard(session, null)?.let { return@withContext it }

                    ScreenToolSupport.withIndicator(session.env, "type_text") {
                        val focused = runCatching {
                            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        }.getOrDefault(false)
                        if (!ScreenToolSupport.setText(node, text)) {
                            return@withIndicator ToolResult.failure(
                                ToolErrorCode.EXECUTION_FAILED,
                                "Android refused to set the text.",
                            )
                        }

                        var submitted = false
                        if (submit) {
                            submitted = runCatching {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER
                                    node.performAction(action.id)
                                } else {
                                    false
                                }
                            }.getOrDefault(false)
                        }

                        ToolResult.success(
                            buildJsonObject {
                                put("nodeId", targetId)
                                put("characters", text.length)
                                put("focused", focused)
                                put("submitted", submitted)
                                put("package", read.snapshot.packageName)
                            }.toString(),
                        )
                    }
                }
            }
        }
}

class ScrollScreenTool : Tool {

    override val name: String = "scroll_screen"

    override val description: String =
        "Scroll the screen up, down, left or right. Uses a scrollable element when one exists, otherwise a swipe gesture."

    override val inputSchema: JsonObject = objectSchema {
        string("direction", "Scroll direction.", enumValues = listOf("up", "down", "left", "right"))
        integer("amount", "How many scroll steps.", required = false, minimum = 1, maximum = 10)
        string("nodeId", "Optional scrollable element id.", required = false, minLength = 1)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.ACCESSIBILITY)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
        withContext(Dispatchers.Default) {
            val direction = ScreenToolSupport.string(arguments, "direction").orEmpty().lowercase()
            val amount = (ScreenToolSupport.int(arguments, "amount") ?: 1).coerceIn(1, 10)
            val requestedId = ScreenToolSupport.string(arguments, "nodeId")

            when (val opened = ScreenToolSupport.open(context)) {
                is SessionResult.Failed -> opened.result
                is SessionResult.Ready -> {
                    val session = opened.session
                    ScreenToolSupport.guard(session, null)?.let { return@withContext it }

                    ScreenToolSupport.withIndicator(session.env, "scroll_screen") {
                        val read = session.service.reader().read()
                            ?: return@withIndicator ToolResult.failure(
                                ToolErrorCode.TARGET_NOT_FOUND,
                                "The active window cannot be read.",
                            )
                        val scrollable: AccessibilityNodeInfo? = when {
                            requestedId != null -> read.nodes[requestedId]
                                ?.takeIf { it.isScrollable }
                            else -> read.snapshot.nodes.firstOrNull { it.scrollable && it.enabled }
                                ?.let { read.nodes[it.id] }
                        }

                        val forward = direction == "down" || direction == "right"
                        if (scrollable != null) {
                            var moved = false
                            repeat(amount) {
                                if (ScreenToolSupport.scroll(scrollable, forward)) moved = true
                            }
                            if (moved) {
                                return@withIndicator ToolResult.success(
                                    buildJsonObject {
                                        put("via", "element")
                                        put("direction", direction)
                                        put("steps", amount)
                                        put("package", session.snapshot.packageName)
                                    }.toString(),
                                )
                            }
                        }

                        val metrics = session.env.context.resources.displayMetrics
                        val swipe = GestureBounds.scrollSwipe(
                            direction = direction,
                            width = metrics.widthPixels,
                            height = metrics.heightPixels,
                        )
                        val path = Path().apply {
                            moveTo(swipe.start.x.toFloat(), swipe.start.y.toFloat())
                            lineTo(swipe.end.x.toFloat(), swipe.end.y.toFloat())
                        }
                        val dispatched = ScreenToolSupport.dispatchPath(
                            session.service,
                            path,
                            durationMs = 300L,
                        )
                        if (!dispatched) {
                            return@withIndicator ToolResult.failure(
                                ToolErrorCode.EXECUTION_FAILED,
                                "Android refused the scroll gesture.",
                            )
                        }
                        ToolResult.success(
                            buildJsonObject {
                                put("via", "gesture")
                                put("direction", direction)
                                put("steps", 1)
                                put("package", session.snapshot.packageName)
                            }.toString(),
                        )
                    }
                }
            }
        }
}

class CaptureScreenTool : Tool {

    override val name: String = "capture_screen"

    override val description: String =
        "Take a screenshot of the current screen and save it in the app cache. Needs Android 11 or newer. The image never leaves the phone."

    override val inputSchema: JsonObject = objectSchema {
        boolean("saveToAppStorage", "Keep the image in app cache. Always true in this phase.", required = false)
    }

    // Screenshots come from the accessibility service, so it is the real gate.
    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.ACCESSIBILITY)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val opened = ScreenToolSupport.open(context)
        if (opened is SessionResult.Failed) return opened.result
        val session = (opened as SessionResult.Ready).session

        ScreenToolSupport.guard(session, null)?.let { return it }

        return ScreenToolSupport.withIndicator(session.env, "capture_screen") {
            val captured = withContext(Dispatchers.Default) {
                ScreenshotCapturer.capture(session.service)
            }
            captured.fold(
                onSuccess = { bitmap ->
                    val saved = session.env.screenshots.store(bitmap)
                    bitmap.recycle()
                    if (saved == null) {
                        ToolResult.failure(ToolErrorCode.IO_ERROR, "The screenshot could not be saved.")
                    } else {
                        session.env.screenshots.prune()
                        ToolResult.success(
                            buildJsonObject {
                                put("path", saved.file.absolutePath)
                                put("width", saved.width)
                                put("height", saved.height)
                                put("bytes", saved.bytes)
                                put("package", session.snapshot.packageName)
                                put("note", "Saved in app cache only. Not uploaded.")
                            }.toString(),
                        )
                    }
                },
                onFailure = { error ->
                    val message = error.message ?: "The screenshot failed."
                    val code = if (error is UnsupportedOperationException) {
                        ToolErrorCode.UNSUPPORTED_TYPE
                    } else {
                        ToolErrorCode.EXECUTION_FAILED
                    }
                    ToolResult.failure(code, message)
                },
            )
        }
    }
}

class PerformGestureTool : Tool {

    override val name: String = "perform_gesture"

    override val description: String =
        "Run a tap, long press or swipe at screen coordinates. Coordinates are clamped to the screen. This always needs approval."

    override val inputSchema: JsonObject = objectSchema {
        string("gesture", "Gesture type.", enumValues = listOf("tap", "long_press", "swipe"))
        integer("x", "Start x in pixels.", minimum = 0)
        integer("y", "Start y in pixels.", minimum = 0)
        integer("endX", "End x in pixels for a swipe.", required = false, minimum = 0)
        integer("endY", "End y in pixels for a swipe.", required = false, minimum = 0)
        integer("durationMs", "Gesture duration in milliseconds.", required = false, minimum = 1, maximum = 10000)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.ACCESSIBILITY)

    override val risk: RiskLevel = RiskLevel.MEDIUM

    override val requiresApproval: Boolean = true

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult =
        withContext(Dispatchers.Default) {
            val gesture = ScreenToolSupport.string(arguments, "gesture").orEmpty().lowercase()
            val x = ScreenToolSupport.int(arguments, "x") ?: 0
            val y = ScreenToolSupport.int(arguments, "y") ?: 0
            val endX = ScreenToolSupport.int(arguments, "endX")
            val endY = ScreenToolSupport.int(arguments, "endY")
            val requestedDuration = ScreenToolSupport.int(arguments, "durationMs")

            when (val opened = ScreenToolSupport.open(context)) {
                is SessionResult.Failed -> opened.result
                is SessionResult.Ready -> {
                    val session = opened.session
                    ScreenToolSupport.guard(session, null)?.let { return@withContext it }

                    val metrics = session.env.context.resources.displayMetrics
                    val start = GestureBounds.clamp(x, y, metrics.widthPixels, metrics.heightPixels)

                    val duration = (requestedDuration ?: when (gesture) {
                        "long_press" -> 600
                        "swipe" -> 300
                        else -> 60
                    }).toLong().coerceIn(1L, 10_000L)

                    val path = Path().apply {
                        moveTo(start.x.toFloat(), start.y.toFloat())
                        if (gesture == "swipe") {
                            val end = GestureBounds.clamp(
                                endX ?: start.x,
                                endY ?: start.y,
                                metrics.widthPixels,
                                metrics.heightPixels,
                            )
                            lineTo(end.x.toFloat(), end.y.toFloat())
                        }
                    }

                    ScreenToolSupport.withIndicator(session.env, "perform_gesture") {
                        val dispatched = ScreenToolSupport.dispatchPath(session.service, path, duration)
                        if (!dispatched) {
                            ToolResult.failure(
                                ToolErrorCode.EXECUTION_FAILED,
                                "Android refused the gesture.",
                            )
                        } else {
                            ToolResult.success(
                                buildJsonObject {
                                    put("gesture", gesture)
                                    put("x", start.x)
                                    put("y", start.y)
                                    put("durationMs", duration)
                                }.toString(),
                            )
                        }
                    }
                }
            }
        }
}
