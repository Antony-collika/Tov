package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsTest {

    @Test
    fun `safe file name strips path and illegal characters`() {
        assertEquals("report.pdf", DownloadNames.safeFileName("../report.pdf", ""))
        assertEquals("c.txt", DownloadNames.safeFileName("a/b\\c.txt", ""))
        assertEquals("a_b_c_.txt", DownloadNames.safeFileName("a:b*c?.txt", ""))
        assertEquals("download", DownloadNames.safeFileName("...", ""))
        assertEquals("download", DownloadNames.safeFileName("", ""))
    }

    @Test
    fun `safe file name adds extension from mime type`() {
        assertEquals("drawing.svg", DownloadNames.safeFileName("drawing", "image/svg+xml"))
        assertEquals("photo.png", DownloadNames.safeFileName("photo", "image/png; charset=binary"))
        assertEquals("keep.txt", DownloadNames.safeFileName("keep.txt", "image/png"))
    }

    @Test
    fun `unique name never overwrites`() {
        assertEquals("a.txt", DownloadNames.uniqueName("a.txt", emptySet()))
        assertEquals("a (1).txt", DownloadNames.uniqueName("a.txt", setOf("a.txt")))
        assertEquals(
            "a (2).txt",
            DownloadNames.uniqueName("a.txt", setOf("a.txt", "a (1).txt")),
        )
        assertEquals("README (1)", DownloadNames.uniqueName("README", setOf("README")))
    }

    @Test
    fun `content disposition file names`() {
        assertEquals(
            "report.pdf",
            DownloadNames.fromContentDisposition("attachment; filename=\"report.pdf\""),
        )
        assertEquals(
            "báo cáo.pdf",
            DownloadNames.fromContentDisposition(
                "attachment; filename*=UTF-8''b%C3%A1o%20c%C3%A1o.pdf",
            ),
        )
        assertNull(DownloadNames.fromContentDisposition("attachment"))
        assertNull(DownloadNames.fromContentDisposition(""))
    }

    @Test
    fun `data url decoding base64 and percent encoded`() {
        val (bytes, mime) = DownloadNames.decodeDataUrl(
            "data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=",
        )!!
        assertEquals("image/svg+xml", mime)
        assertEquals("<svg></svg>", String(bytes, Charsets.UTF_8))

        val (textBytes, textMime) = DownloadNames.decodeDataUrl(
            "data:text/plain,hello%20world",
        )!!
        assertEquals("text/plain", textMime)
        assertEquals("hello world", String(textBytes, Charsets.UTF_8))

        assertNull(DownloadNames.decodeDataUrl("https://example.com/a.txt"))
        assertNull(DownloadNames.decodeDataUrl("data:text/plain"))
    }

    @Test
    fun `text like detection for agent reading`() {
        assertTrue(DownloadNames.isTextLike("image/svg+xml", "drawing"))
        assertTrue(DownloadNames.isTextLike("", "notes.md"))
        assertTrue(DownloadNames.isTextLike("text/csv; charset=utf-8", "data"))
        assertFalse(DownloadNames.isTextLike("image/png", "photo.png"))
        assertFalse(DownloadNames.isTextLike("application/zip", "a.zip"))
    }
}
