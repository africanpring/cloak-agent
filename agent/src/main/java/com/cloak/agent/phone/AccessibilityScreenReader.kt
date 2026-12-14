package com.cloak.agent.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Turns the live accessibility window into a [ScreenSnapshot].
 *
 * The node map lets a tool act on exactly the element it resolved from the
 * snapshot: read the tree, resolve an id, then use the node from the same pass.
 * If the screen changed in between, the id is missing and the tool reports
 * TARGET_NOT_FOUND instead of clicking the wrong thing.
 */
class AccessibilityScreenReader(private val service: AccessibilityService) {

    data class ReadResult(
        val snapshot: ScreenSnapshot,
        val nodes: Map<String, AccessibilityNodeInfo>,
    )

    fun read(limits: ScreenTreeBuilder.Limits = ScreenTreeBuilder.Limits()): ReadResult? {
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return null
        val packageName = root.packageName?.toString()?.takeIf { it.isNotBlank() }
            ?: service.packageName
        val windowTitle = runCatching { root.window?.title?.toString() }.getOrNull()
        val collected = HashMap<String, AccessibilityNodeInfo>()

        val snapshot = ScreenTreeBuilder.build(
            root = NodeSource(root),
            packageName = packageName,
            windowTitle = windowTitle,
            capturedAt = System.currentTimeMillis(),
            onNode = { node, source ->
                if (source is NodeSource) collected[node.id] = source.node
            },
        )
        return ReadResult(snapshot, collected)
    }

    fun snapshot(): ScreenSnapshot? = read()?.snapshot

    fun nodeById(id: String): AccessibilityNodeInfo? = read()?.nodes?.get(id)

    private class NodeSource(val node: AccessibilityNodeInfo) : ScreenNodeSource {

        override val viewIdResourceName: String? get() = node.viewIdResourceName

        override val className: String? get() = node.className?.toString()

        override val text: String? get() = node.text?.toString()

        override val contentDescription: String? get() = node.contentDescription?.toString()

        override val bounds: RectI
            get() {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                return RectI(rect.left, rect.top, rect.right, rect.bottom)
            }

        override val clickable: Boolean get() = node.isClickable

        override val editable: Boolean get() = node.isEditable

        override val scrollable: Boolean get() = node.isScrollable

        override val checked: Boolean get() = node.isChecked

        override val enabled: Boolean get() = node.isEnabled

        override val visible: Boolean get() = node.isVisibleToUser

        override val importantForAccessibility: Boolean get() = node.isImportantForAccessibility

        override val childCount: Int get() = node.childCount

        override fun child(index: Int): ScreenNodeSource? =
            runCatching { node.getChild(index) }.getOrNull()?.let { NodeSource(it) }
    }
}
