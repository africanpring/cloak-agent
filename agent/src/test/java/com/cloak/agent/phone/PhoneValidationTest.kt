package com.cloak.agent.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneValidationTest {

    @Test
    fun clampsPointsIntoTheScreen() {
        val size = 1080 to 1920

        assertEquals(GestureBounds.Point(0, 0), GestureBounds.clamp(-50, -50, size.first, size.second))
        assertEquals(
            GestureBounds.Point(1079, 1919),
            GestureBounds.clamp(5000, 5000, size.first, size.second),
        )
        assertEquals(GestureBounds.Point(540, 960), GestureBounds.clamp(540, 960, size.first, size.second))
    }

    @Test
    fun clampsToZeroForAnEmptyScreen() {
        assertEquals(GestureBounds.Point(0, 0), GestureBounds.clamp(10, 10, 0, 0))
        assertEquals(GestureBounds.Point(0, 0), GestureBounds.clamp(10, 10, -5, -5))
    }

    @Test
    fun clampsBothEndsOfASwipe() {
        val swipe = GestureBounds.clampSwipe(-10, 2000, 2000, -10, 1080, 1920)

        assertEquals(GestureBounds.Point(0, 1919), swipe.start)
        assertEquals(GestureBounds.Point(1079, 0), swipe.end)
    }

    @Test
    fun scrollSwipesStayInsideTheScreen() {
        listOf("up", "down", "left", "right").forEach { direction ->
            val swipe = GestureBounds.scrollSwipe(direction, 1080, 1920)
            assertTrue(swipe.start.x in 0..1079)
            assertTrue(swipe.start.y in 0..1919)
            assertTrue(swipe.end.x in 0..1079)
            assertTrue(swipe.end.y in 0..1919)
        }
    }

    @Test
    fun scrollDownMovesFingerUpwardsContent() {
        val swipe = GestureBounds.scrollSwipe("down", 1080, 1920)
        assertTrue(swipe.start.y < swipe.end.y)
    }

    @Test
    fun acceptsHttpAndHttpsLinks() {
        assertEquals("https://example.com/page", UrlValidator.validate("https://example.com/page"))
        assertEquals("http://example.com", UrlValidator.validate("http://example.com"))
        assertEquals("https://www.example.co.uk/a?b=c", UrlValidator.validate("https://www.example.co.uk/a?b=c"))
    }

    @Test
    fun rejectsOtherSchemesAndBadLinks() {
        assertNull(UrlValidator.validate("javascript:alert(1)"))
        assertNull(UrlValidator.validate("file:///etc/passwd"))
        assertNull(UrlValidator.validate("content://com.example/x"))
        assertNull(UrlValidator.validate("https://"))
        assertNull(UrlValidator.validate("https://example .com"))
        assertNull(UrlValidator.validate(""))
        assertNull(UrlValidator.validate("not a url"))
    }

    @Test
    fun rejectsVeryLongLinks() {
        assertNull(UrlValidator.validate("https://example.com/" + "a".repeat(3000)))
    }
}
