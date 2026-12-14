package com.cloak.agent.phone

import com.cloak.agent.testutil.FakeNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTreeBuilderTest {

    private fun build(
        root: ScreenNodeSource,
        limits: ScreenTreeBuilder.Limits = ScreenTreeBuilder.Limits(),
    ): ScreenSnapshot = ScreenTreeBuilder.build(
        root = root,
        packageName = "com.example.app",
        windowTitle = "Example",
        capturedAt = 1_000L,
        limits = limits,
    )

    @Test
    fun readsTextButtonsAndFields() {
        val snapshot = build(
            FakeNode.root(
                FakeNode.text("Hello", id = "title"),
                FakeNode.button("Open", id = "open"),
                FakeNode.field(id = "search"),
            ),
        )

        assertEquals("com.example.app", snapshot.packageName)
        assertEquals(4, snapshot.nodes.size) // root + three children
        assertTrue(snapshot.clickableNodes().isNotEmpty())
        assertTrue(snapshot.nodes.any { it.text == "Hello" })
        assertTrue(snapshot.nodes.any { it.clickable && it.text == "Open" })
        assertTrue(snapshot.nodes.any { it.editable })
    }

    @Test
    fun nodeIdsAreStableBetweenTwoReads() {
        val first = build(FakeNode.root(FakeNode.button("Open", id = "open"), FakeNode.field()))
        val second = build(FakeNode.root(FakeNode.button("Open", id = "open"), FakeNode.field()))

        assertEquals(first.nodes.map { it.id }, second.nodes.map { it.id })
    }

    @Test
    fun nodeIdChangesWhenBoundsChange() {
        val a = build(FakeNode.root(FakeNode.button("Open", id = "open", bounds = RectI(0, 0, 200, 100))))
        val b = build(FakeNode.root(FakeNode.button("Open", id = "open", bounds = RectI(0, 0, 200, 120))))

        assertNotEquals(a.nodes[1].id, b.nodes[1].id)
    }

    @Test
    fun invisibleSubtreeIsSkipped() {
        val snapshot = build(
            FakeNode.root(
                FakeNode.text("Visible", id = "visible"),
                FakeNode(text = "Hidden", viewIdResourceName = "hidden", visible = false),
            ),
        )

        assertTrue(snapshot.nodes.any { it.text == "Visible" })
        assertFalse(snapshot.nodes.any { it.text == "Hidden" })
    }

    @Test
    fun nonImportantContainerKeepsItsImportantChild() {
        val snapshot = build(
            FakeNode.root(
                FakeNode(
                    className = "android.widget.LinearLayout",
                    importantForAccessibility = false,
                    children = listOf(FakeNode.button("Save", id = "save")),
                ),
            ),
        )

        assertFalse(snapshot.nodes.any { it.className == "android.widget.LinearLayout" })
        assertTrue(snapshot.nodes.any { it.text == "Save" })
    }

    @Test
    fun nodeCapStopsTheWalkAndFlagsTruncation() {
        val children = (1..20).map { FakeNode.button("Button $it", id = "b$it") }
        val snapshot = build(
            FakeNode.root(*children.toTypedArray()),
            limits = ScreenTreeBuilder.Limits(maxNodes = 5),
        )

        assertEquals(5, snapshot.nodes.size)
        assertTrue(snapshot.truncated)
    }

    @Test
    fun depthCapStopsDeepChains() {
        var node: ScreenNodeSource = FakeNode.button("Deep", id = "deep")
        repeat(5) { node = FakeNode(viewIdResourceName = "layer$it", children = listOf(node)) }

        val snapshot = build(node, limits = ScreenTreeBuilder.Limits(maxDepth = 2))

        assertEquals(3, snapshot.nodes.size)
        assertTrue(snapshot.truncated)
    }

    @Test
    fun parentIndexPointsToIncludedParent() {
        val snapshot = build(
            FakeNode.root(FakeNode.button("Open", id = "open")),
        )

        val root = snapshot.nodes.first { it.parentIndex == null }
        val button = snapshot.nodes.first { it.text == "Open" }
        assertEquals(root.index, button.parentIndex)
    }

    @Test
    fun summaryAndJsonStayCompact() {
        val snapshot = build(FakeNode.root(FakeNode.button("Open", id = "open")))
        val summary = snapshot.summary()
        val json = snapshot.toJson()

        assertTrue(summary.contains("com.example.app"))
        assertTrue(summary.contains("clickable"))
        assertTrue(json.contains("\"package\":\"com.example.app\""))
        assertTrue(json.contains("\"nodes\""))
        assertFalse(json.contains("null,null"))
    }
}
