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
    fun consoleBatcherWritesInBatchesNotPerLine() {
        val batcher = PageConsoleBatcher(maxBatch = 3)
        assertEquals(null, batcher.add(mapOf("message" to "a")))
        assertEquals(null, batcher.add(mapOf("message" to "b")))
        assertEquals(2, batcher.pendingCount())
        val full = batcher.add(mapOf("message" to "c"))
        assertEquals(listOf("a", "b", "c"), full?.map { it["message"] })
        assertEquals(0, batcher.pendingCount())
        // Timer/export drain returns the trickle, then nothing.
        batcher.add(mapOf("message" to "d"))
        assertEquals(listOf("d"), batcher.drain().map { it["message"] })
        assertTrue(batcher.drain().isEmpty())
    }

    @Test
    fun sharedLogTimeFormatsHms() {
        val text = SharedLogTime.of(java.util.Date(0L))
        assertTrue(text.matches(Regex("\\d{2}:\\d{2}:\\d{2}")))
        assertTrue(SharedLogTime.now().matches(Regex("\\d{2}:\\d{2}:\\d{2}")))
    }
}
