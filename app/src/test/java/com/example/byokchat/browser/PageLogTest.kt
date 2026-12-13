package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLogTest {

    @Test
    fun ringBufferKeepsOnlyNewestLines() {
        val buffer = PageLogBuffer(capacity = 3)
        repeat(5) { i -> buffer.add("09:00:0$i", "example.com", "LOG", "line $i") }
        assertEquals(3, buffer.size())
        val text = buffer.text()
        assertFalse(text.contains("line 0"))
        assertFalse(text.contains("line 1"))
        assertTrue(text.contains("line 2"))
        assertTrue(text.contains("line 4"))
        // Oldest kept line first.
        assertTrue(text.indexOf("line 2") < text.indexOf("line 4"))
    }

    @Test
    fun lineFormatCarriesTimeHostAndLevel() {
        val line = PageLogBuffer.format("09:45:59", "example.com", "error", "boom")
        assertEquals("09:45:59 [example.com] ERROR boom", line)
        // Blank host/level still produce a readable line.
        assertEquals("09:45:59 [-] LOG hi", PageLogBuffer.format("09:45:59", "", "", "hi"))
    }

    @Test
    fun longMessagesAreTruncated() {
        val long = "x".repeat(PageLogBuffer.MAX_MESSAGE_CHARS + 500)
        val cut = PageLogBuffer.truncate(long)
        assertTrue(cut.length < long.length)
        assertTrue(cut.endsWith("…[truncated]"))
        assertEquals("short", PageLogBuffer.truncate("short"))
    }

    @Test
    fun sourceUrlsLoseQueryAndFragment() {
        assertEquals(
            "https://example.com/app.js",
            PageLogBuffer.cleanSource("https://example.com/app.js?token=secret#frag"),
        )
        assertEquals("", PageLogBuffer.cleanSource(""))
    }

    @Test
    fun probeIsGenericGuardedAndNeverReadsFieldValues() {
        val script = PageProbe.SCRIPT
        // Reports through the console path with the agreed prefix.
        assertTrue(script.contains("[tov-probe]"))
        // Install-once guard and error listeners.
        assertTrue(script.contains("__tovProbeInstalled"))
        assertTrue(script.contains("unhandledrejection"))
        // Round-two diagnostics: environment, clipping/stacking state,
        // and which element is actually on top at the panel centre.
        assertTrue(script.contains("'env ua="))
        assertTrue(script.contains("navigator.userAgent"))
        assertTrue(script.contains("window.innerWidth"))
        assertTrue(script.contains("window.visualViewport"))
        assertTrue(script.contains("window.devicePixelRatio"))
        assertTrue(script.contains("html-height="))
        assertTrue(script.contains("body-height="))
        assertTrue(script.contains("overflowX"))
        assertTrue(script.contains("overflowY"))
        assertTrue(script.contains("zIndex"))
        assertTrue(script.contains("backgroundColor"))
        assertTrue(script.contains("maxHeight"))
        assertTrue(script.contains("document.elementFromPoint"))
        assertTrue(script.contains("'top at '"))
        // B31 trial: viewport-unit measurements, element removed after.
        assertTrue(script.contains("measureViewportUnits"))
        assertTrue(script.contains("'vh', 'dvh', 'svh', 'lvh'"))
        assertTrue(script.contains("visualHeight="))
        assertTrue(script.contains("removeChild(el)"))
        // Never reads what the user typed, no network, no site hardcode.
        assertFalse(script.contains(".value"))
        assertFalse(script.contains("fetch("))
        assertFalse(script.contains("XMLHttpRequest"))
        assertFalse(script.lowercase().contains("nguonc"))
    }
}
