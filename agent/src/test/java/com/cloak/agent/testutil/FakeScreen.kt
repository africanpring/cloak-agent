package com.cloak.agent.testutil

import com.cloak.agent.phone.RectI
import com.cloak.agent.phone.ScreenNodeSource

/** Plain accessibility node for JVM tests. No Android needed. */
class FakeNode(
    override val className: String? = "android.widget.TextView",
    override val viewIdResourceName: String? = null,
    override val text: String? = null,
    override val contentDescription: String? = null,
    override val bounds: RectI = RectI(0, 0, 100, 100),
    override val clickable: Boolean = false,
    override val editable: Boolean = false,
    override val scrollable: Boolean = false,
    override val checked: Boolean = false,
    override val enabled: Boolean = true,
    override val visible: Boolean = true,
    override val importantForAccessibility: Boolean = true,
    private val children: List<ScreenNodeSource> = emptyList(),
) : ScreenNodeSource {

    override val childCount: Int get() = children.size

    override fun child(index: Int): ScreenNodeSource? = children.getOrNull(index)

    fun withChildren(vararg nodes: ScreenNodeSource): FakeNode = FakeNode(
        className = className,
        viewIdResourceName = viewIdResourceName,
        text = text,
        contentDescription = contentDescription,
        bounds = bounds,
        clickable = clickable,
        editable = editable,
        scrollable = scrollable,
        checked = checked,
        enabled = enabled,
        visible = visible,
        importantForAccessibility = importantForAccessibility,
        children = nodes.toList(),
    )

    companion object {
        fun text(value: String, id: String? = null, bounds: RectI = RectI(0, 0, 100, 50)) =
            FakeNode(
                text = value,
                viewIdResourceName = id,
                className = "android.widget.TextView",
                bounds = bounds,
            )

        fun button(label: String, id: String? = null, bounds: RectI = RectI(0, 0, 200, 100)) =
            FakeNode(
                text = label,
                viewIdResourceName = id,
                className = "android.widget.Button",
                bounds = bounds,
                clickable = true,
            )

        fun field(id: String = "edit", bounds: RectI = RectI(0, 100, 500, 160)) =
            FakeNode(
                viewIdResourceName = id,
                className = "android.widget.EditText",
                bounds = bounds,
                editable = true,
                clickable = true,
            )

        fun root(vararg children: ScreenNodeSource) = FakeNode(
            className = "android.widget.FrameLayout",
            viewIdResourceName = "root",
            bounds = RectI(0, 0, 1080, 2000),
            children = children.toList(),
        )
    }
}
