package com.cloak.agent.phone

import com.cloak.agent.testutil.FakeNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTargetResolverTest {

    private val snapshot = ScreenTreeBuilder.build(
        root = FakeNode.root(
            FakeNode.button("Open", id = "open"),
            FakeNode.button("Cancel", id = "cancel"),
            FakeNode.text("Continue", id = "continue"),
            FakeNode(text = "Continue", viewIdResourceName = "continue2", bounds = RectI(0, 200, 100, 250)),
            FakeNode(className = "android.widget.ImageButton", contentDescription = "Search", clickable = true),
        ),
        packageName = "com.example.app",
        windowTitle = null,
        capturedAt = 0L,
    )

    private fun idFor(viewId: String): String =
        snapshot.nodes.first { it.viewIdResourceName == viewId }.id

    @Test
    fun resolvesByNodeId() {
        val result = ScreenTargetResolver.resolve(snapshot, idFor("open"), null, null)
        assertTrue(result is TargetResolution.Found)
        assertEquals("Open", (result as TargetResolution.Found).node.text)
    }

    @Test
    fun resolvesByUniqueText() {
        val result = ScreenTargetResolver.resolve(snapshot, null, "Cancel", null)
        assertTrue(result is TargetResolution.Found)
        assertEquals("cancel", (result as TargetResolution.Found).node.viewIdResourceName)
    }

    @Test
    fun resolvesByContentDescription() {
        val result = ScreenTargetResolver.resolve(snapshot, null, null, "Search")
        assertTrue(result is TargetResolution.Found)
        assertEquals("Search", (result as TargetResolution.Found).node.contentDescription)
    }

    @Test
    fun ambiguousTextIsReported() {
        val result = ScreenTargetResolver.resolve(snapshot, null, "Continue", null)
        assertTrue(result is TargetResolution.Ambiguous)
        assertEquals(2, (result as TargetResolution.Ambiguous).matches.size)
    }

    @Test
    fun missingNodeIsReported() {
        val result = ScreenTargetResolver.resolve(snapshot, "nope", null, null)
        assertTrue(result is TargetResolution.NotFound)
        assertTrue((result as TargetResolution.NotFound).reason.contains("nope"))
    }

    @Test
    fun missingTextIsReported() {
        val result = ScreenTargetResolver.resolve(snapshot, null, "Delete", null)
        assertTrue(result is TargetResolution.NotFound)
    }

    @Test
    fun emptyArgumentsAreRejected() {
        val result = ScreenTargetResolver.resolve(snapshot, null, "", "  ")
        assertTrue(result is TargetResolution.NotFound)
    }

    @Test
    fun nodeIdWinsOverText() {
        val result = ScreenTargetResolver.resolve(snapshot, idFor("open"), "Cancel", null)
        assertTrue(result is TargetResolution.Found)
        assertEquals("open", (result as TargetResolution.Found).node.viewIdResourceName)
    }
}
