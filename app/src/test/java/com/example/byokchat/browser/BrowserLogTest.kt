package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLogTest {

    @Test
    fun `browser log setting defaults off`() {
        assertFalse(BrowserSettings().browserLog)
    }

    @Test
    fun `buffer is bounded by interactions and chars and clears`() {
        val buffer = BrowserLogBuffer(maxInteractions = 3, maxChars = 40)
        repeat(10) { buffer.add("interaction-$it xxxxxxxxxx") }
        assertTrue(buffer.size() <= 3)
        assertTrue(buffer.text().length <= 40 + 30)
        buffer.clear()
        assertEquals("", buffer.text())
        assertEquals(0, buffer.size())
    }

    @Test
    fun `host only strips path query and fragment`() {
        assertEquals(
            "example.com",
            BrowserLogFormat.hostOnly("https://example.com/login?token=secret#x"),
        )
        assertEquals("-", BrowserLogFormat.hostOnly(""))
    }

    @Test
    fun `element descriptor carries tag type role only`() {
        assertEquals(
            "button[type=submit][role=button]",
            BrowserLogFormat.element("BUTTON", "submit", "button"),
        )
        // Visible content passed by accident is stripped, never kept.
        val leaked = BrowserLogFormat.element("div", "my secret text!", "label with spaces")
        assertFalse(leaked.contains("secret"))
        assertFalse(leaked.contains(" "))
    }

    @Test
    fun `probe script never reads content and never blocks the page`() {
        val script = BrowserLogProbe.INSTALL_JS
        assertFalse(script.contains("innerText"))
        assertFalse(script.contains("textContent"))
        assertFalse(script.contains(".value"))
        assertFalse(script.contains("preventDefault"))
        assertFalse(script.contains("stopPropagation"))
        assertTrue(script.contains("passive: true"))
        // The full event sequence Duy asked to compare is observed.
        for (type in listOf(
            "pointerover", "pointerdown", "pointerup", "pointerleave",
            "touchstart", "touchend", "mousedown", "mouseup", "click",
        )) {
            assertTrue("missing $type", script.contains(type))
        }
        // Viewport metrics expose ad-overflow coordinate drift.
        assertTrue(script.contains("visualViewport"))
        assertTrue(script.contains("innerWidth"))
        assertTrue(script.contains("clientWidth"))
    }

    @Test
    fun `header records who tab and host`() {
        assertEquals(
            "[19:41:00] who=user tab=user host=example.com",
            BrowserLogFormat.header("19:41:00", "user", "user", "example.com"),
        )
        assertEquals(
            "[19:41:05] who=agent tab=ai_collab host=example.com",
            BrowserLogFormat.header("19:41:05", "agent", "ai_collab", "example.com"),
        )
    }
}
