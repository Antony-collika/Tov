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
    fun `transient download failures retry, definitive ones do not`() {
        // The FRED case: HTTP/2 stream reset mid-download.
        assertTrue(
            DownloadRetry.isTransientError(
                java.io.IOException("stream was reset: INTERNAL_ERROR"),
            ),
        )
        assertTrue(
            DownloadRetry.isTransientError(
                java.net.SocketTimeoutException("timeout"),
            ),
        )
        assertTrue(
            DownloadRetry.isTransientError(
                java.io.EOFException("unexpected end of file"),
            ),
        )
        assertFalse(
            DownloadRetry.isTransientError(
                IllegalStateException("The site answered HTTP 404."),
            ),
        )
        assertTrue(DownloadRetry.isTransientHttp(503))
        assertTrue(DownloadRetry.isTransientHttp(429))
        assertFalse(DownloadRetry.isTransientHttp(404))
        assertFalse(DownloadRetry.isTransientHttp(403))
    }

    @Test
    fun `retry backoff grows and caps`() {
        assertEquals(1000L, DownloadRetry.backoffMs(1))
        assertEquals(2000L, DownloadRetry.backoffMs(2))
        assertEquals(4000L, DownloadRetry.backoffMs(3))
        assertEquals(8000L, DownloadRetry.backoffMs(9))
    }

    @Test
    fun `content range parsing`() {
        assertEquals(
            DownloadRetry.ContentRange(100, 199, 500),
            DownloadRetry.parseContentRange("bytes 100-199/500"),
        )
        assertEquals(
            DownloadRetry.ContentRange(100, 199, -1),
            DownloadRetry.parseContentRange("bytes 100-199/*"),
        )
        assertNull(DownloadRetry.parseContentRange("bytes */500"))
        assertNull(DownloadRetry.parseContentRange(null))
        assertNull(DownloadRetry.parseContentRange("garbage"))
    }

    @Test
    fun `resume decisions append restart or complete`() {
        val range = DownloadRetry.ContentRange(100, 499, 500)
        // Server honoured Range exactly where we stopped.
        assertEquals(
            DownloadRetry.ResumeAction.APPEND,
            DownloadRetry.resumeAction(206, 100, range, 500),
        )
        // 206 from the wrong offset cannot be appended safely.
        assertEquals(
            DownloadRetry.ResumeAction.RESTART_NEW_REQUEST,
            DownloadRetry.resumeAction(206, 50, range, 500),
        )
        // Server ignored Range and sent the whole file: use this body.
        assertEquals(
            DownloadRetry.ResumeAction.RESTART_WITH_BODY,
            DownloadRetry.resumeAction(200, 100, null, 500),
        )
        // 416 with the whole file already held means done.
        assertEquals(
            DownloadRetry.ResumeAction.COMPLETE,
            DownloadRetry.resumeAction(416, 500, null, 500),
        )
        assertEquals(
            DownloadRetry.ResumeAction.RESTART_NEW_REQUEST,
            DownloadRetry.resumeAction(416, 100, null, 500),
        )
    }

    @Test
    fun `plain cause never leaks raw stream reset wording`() {
        val cause = DownloadRetry.plainCause(
            java.io.IOException("stream was reset: INTERNAL_ERROR"),
        )
        assertFalse(cause.contains("INTERNAL_ERROR"))
        assertTrue(cause.contains("reset"))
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
