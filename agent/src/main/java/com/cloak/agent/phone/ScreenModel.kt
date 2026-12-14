package com.cloak.agent.phone

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/** Integer rectangle, so the screen model does not need Android graphics. */
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Int get() = width * height
    val centerX: Int get() = left + width / 2
    val centerY: Int get() = top + height / 2

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

    fun isEmpty(): Boolean = width <= 0 || height <= 0

    companion object {
        val EMPTY = RectI(0, 0, 0, 0)
    }
}

/**
 * One element of the visible screen, in a compact form. This is what a model
 * sees later, so it stays small and deterministic.
 *
 * [id] is a stable hash of view id, bounds, class and sibling index, so the same
 * element keeps the same id across two reads of the same screen.
 */
data class ScreenNode(
    val index: Int,
    val parentIndex: Int?,
    val id: String,
    val className: String,
    val text: String?,
    val contentDescription: String?,
    val viewIdResourceName: String?,
    val bounds: RectI,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val depth: Int,
) {
    val label: String
        get() = text?.takeIf { it.isNotBlank() }
            ?: contentDescription?.takeIf { it.isNotBlank() }
            ?: viewIdResourceName?.substringAfterLast('/')
            ?: className.substringAfterLast('.')
}

/** A snapshot of one window. Immutable and serializable. */
data class ScreenSnapshot(
    val packageName: String,
    val windowTitle: String?,
    val capturedAt: Long,
    val nodes: List<ScreenNode>,
    val truncated: Boolean,
) {
    fun findById(id: String): ScreenNode? = nodes.firstOrNull { it.id == id }

    fun findByText(query: String): List<ScreenNode> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return nodes.filter {
            it.text.equals(needle, ignoreCase = true) ||
                it.contentDescription.equals(needle, ignoreCase = true)
        }
    }

    fun clickableNodes(): List<ScreenNode> = nodes.filter { it.clickable && it.enabled }

    /** Short text for logs and for the model. */
    fun summary(maxElements: Int = 8): String {
        val clickable = nodes.count { it.clickable }
        val editable = nodes.count { it.editable }
        val scrollable = nodes.count { it.scrollable }
        val labels = clickableNodes().take(maxElements).joinToString(", ") { node ->
            node.label.take(40)
        }
        return buildString {
            append("Screen of $packageName")
            windowTitle?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
            append(": ${nodes.size} elements, $clickable clickable, $editable editable, $scrollable scrollable")
            if (truncated) append(", tree truncated")
            if (labels.isNotBlank()) append(". Buttons: $labels")
        }
    }

    /** Compact JSON. Null fields are written as null, numbers stay small. */
    fun toJson(): String = buildJsonObject {
        put("package", packageName)
        put("window", windowTitle)
        put("capturedAt", capturedAt)
        put("truncated", truncated)
        put("summary", summary())
        put(
            "nodes",
            buildJsonArray {
                nodes.forEach { node ->
                    add(
                        buildJsonObject {
                            put("i", node.index)
                            put("p", node.parentIndex ?: -1)
                            put("id", node.id)
                            put("cls", node.className)
                            put("txt", node.text)
                            put("desc", node.contentDescription)
                            put("vid", node.viewIdResourceName)
                            put(
                                "b",
                                buildJsonArray {
                                    add(kotlinx.serialization.json.JsonPrimitive(node.bounds.left))
                                    add(kotlinx.serialization.json.JsonPrimitive(node.bounds.top))
                                    add(kotlinx.serialization.json.JsonPrimitive(node.bounds.right))
                                    add(kotlinx.serialization.json.JsonPrimitive(node.bounds.bottom))
                                },
                            )
                            put("c", node.clickable)
                            put("e", node.editable)
                            put("s", node.scrollable)
                            put("k", node.checked)
                            put("en", node.enabled)
                        },
                    )
                }
            },
        )
    }.toString()
}

/**
 * The reader side of the tree. The Android adapter implements it with
 * AccessibilityNodeInfo; tests implement it with plain objects.
 */
interface ScreenNodeSource {
    val viewIdResourceName: String?
    val className: String?
    val text: String?
    val contentDescription: String?
    val bounds: RectI
    val clickable: Boolean
    val editable: Boolean
    val scrollable: Boolean
    val checked: Boolean
    val enabled: Boolean
    val visible: Boolean
    val importantForAccessibility: Boolean
    val childCount: Int

    fun child(index: Int): ScreenNodeSource?
}

/** Stable ids. Pure, so the id stays the same in tests and on the phone. */
object ScreenNodeIds {

    fun id(
        viewIdResourceName: String?,
        className: String?,
        bounds: RectI,
        index: Int,
    ): String {
        val raw = "${viewIdResourceName.orEmpty()}|${className.orEmpty()}|" +
            "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}|$index"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { byte -> "%02x".format(byte) }
    }
}

/**
 * Builds the capped tree. Rules:
 * - an invisible node hides its whole subtree,
 * - a node is written only when it is important and has something useful
 *   (text, description, click, edit, scroll or a view id),
 * - children are always visited, so a non-important container does not hide
 *   its important children,
 * - node cap and depth cap stop the walk and set `truncated`.
 */
object ScreenTreeBuilder {

    data class Limits(
        val maxNodes: Int = 600,
        val maxDepth: Int = 25,
    )

    fun build(
        root: ScreenNodeSource,
        packageName: String,
        windowTitle: String?,
        capturedAt: Long,
        limits: Limits = Limits(),
        onNode: ((ScreenNode, ScreenNodeSource) -> Unit)? = null,
    ): ScreenSnapshot {
        val out = ArrayList<ScreenNode>(128)
        var truncated = false

        fun useful(node: ScreenNodeSource): Boolean =
            node.importantForAccessibility && (
                !node.text.isNullOrBlank() ||
                    !node.contentDescription.isNullOrBlank() ||
                    node.clickable ||
                    node.editable ||
                    node.scrollable ||
                    !node.viewIdResourceName.isNullOrBlank()
                )

        fun visit(node: ScreenNodeSource, parentIndex: Int?, depth: Int) {
            if (out.size >= limits.maxNodes) {
                truncated = true
                return
            }
            if (!node.visible || depth > limits.maxDepth) {
                truncated = truncated || depth > limits.maxDepth
                return
            }

            val ownBounds = node.bounds
            var currentIndex = parentIndex
            if (useful(node) && !ownBounds.isEmpty()) {
                val index = out.size
                out += ScreenNode(
                    index = index,
                    parentIndex = parentIndex,
                    id = ScreenNodeIds.id(node.viewIdResourceName, node.className, ownBounds, index),
                    className = node.className ?: "unknown",
                    text = node.text?.takeIf { it.isNotBlank() },
                    contentDescription = node.contentDescription?.takeIf { it.isNotBlank() },
                    viewIdResourceName = node.viewIdResourceName?.takeIf { it.isNotBlank() },
                    bounds = ownBounds,
                    clickable = node.clickable,
                    editable = node.editable,
                    scrollable = node.scrollable,
                    checked = node.checked,
                    enabled = node.enabled,
                    depth = depth,
                )
                currentIndex = index
                onNode?.invoke(out[index], node)
            }

            if (depth == limits.maxDepth) {
                if (node.childCount > 0) truncated = true
                return
            }

            for (childIndex in 0 until node.childCount) {
                if (out.size >= limits.maxNodes) {
                    truncated = true
                    return
                }
                val child = node.child(childIndex) ?: continue
                visit(child, currentIndex, depth + 1)
            }
        }

        visit(root, null, 0)
        return ScreenSnapshot(
            packageName = packageName,
            windowTitle = windowTitle,
            capturedAt = capturedAt,
            nodes = out,
            truncated = truncated,
        )
    }
}

/** Result of resolving a click target against a fresh snapshot. */
sealed interface TargetResolution {
    data class Found(val node: ScreenNode) : TargetResolution
    data class Ambiguous(val matches: List<ScreenNode>) : TargetResolution
    data class NotFound(val reason: String) : TargetResolution
}

object ScreenTargetResolver {

    /**
     * Resolution order: node id wins. Otherwise exact text or description
     * match. Several matches with different bounds are ambiguous, so the caller
     * must ask for a node id instead of guessing.
     */
    fun resolve(
        snapshot: ScreenSnapshot,
        nodeId: String?,
        text: String?,
        contentDescription: String?,
    ): TargetResolution {
        val id = nodeId?.trim().orEmpty()
        if (id.isNotEmpty()) {
            val node = snapshot.findById(id)
                ?: return TargetResolution.NotFound("No element with id \"$id\" on the current screen.")
            return TargetResolution.Found(node)
        }

        val label = text?.trim().takeUnless { it.isNullOrEmpty() }
            ?: contentDescription?.trim().takeUnless { it.isNullOrEmpty() }
            ?: return TargetResolution.NotFound("Give a node id, a text, or a content description.")

        val matches = snapshot.nodes.filter { node ->
            node.text.equals(label, ignoreCase = true) ||
                node.contentDescription.equals(label, ignoreCase = true)
        }.distinctBy { it.id }

        return when {
            matches.isEmpty() -> TargetResolution.NotFound("No element matches \"$label\".")
            matches.size == 1 -> TargetResolution.Found(matches.first())
            else -> TargetResolution.Ambiguous(matches)
        }
    }
}
