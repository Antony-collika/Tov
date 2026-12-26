package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class DownloadsTest {

    @Test
    fun `only the driving agent tab downloads as agent`() {
        fun owner(
            tabMode: TabMode = TabMode.AI_COLLAB,
            tabId: String = "agent-tab",
            agentTabId: String? = "agent-tab",
            ownership: BrowserOwnership = BrowserOwnership.AgentDriving,
            userGesture: Boolean = false,
        ) = DownloadOwnership.owner(
            tabMode, tabId, agentTabId, ownership, userGesture,
        )
        assertEquals(DownloadOwner.AGENT, owner())
        assertEquals(
            DownloadOwner.AGENT,
            owner(ownership = BrowserOwnership.CheckingChanges),
        )
        assertEquals(
            DownloadOwner.USER,
            owner(ownership = BrowserOwnership.UserDriving),
        )
        assertEquals(
            DownloadOwner.USER,
            owner(ownership = BrowserOwnership.Paused),
        )
        assertEquals(
            DownloadOwner.USER,
            owner(ownership = BrowserOwnership.Stopped),
        )
        assertEquals(DownloadOwner.USER, owner(userGesture = true))
        assertEquals(DownloadOwner.USER, owner(tabId = "other-ai-tab"))
        assertEquals(DownloadOwner.USER, owner(agentTabId = null))
        assertEquals(DownloadOwner.USER, owner(tabMode = TabMode.USER))
        assertEquals(DownloadOwner.USER, owner(tabMode = TabMode.INCOGNITO))
    }

    @Test
    fun `chosen device Download folder normalizes to device downloads`() {
        val tree = "content://com.android.externalstorage.documents/tree/"
        val root = DownloadFolder(
            DownloadFolderKind.CHOSEN_FOLDER,
            tree + "primary%3ADownload",
            "Download",
        )
        assertEquals(
            DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS),
            DownloadFolders.normalized(root),
        )
        assertEquals("Download", DownloadFolders.normalized(root).relativePath)
        val subfolder = DownloadFolder(
            DownloadFolderKind.CHOSEN_FOLDER,
            tree + "primary%3ADownload%2FTov",
            "Tov",
        )
        assertEquals(subfolder, DownloadFolders.normalized(subfolder))
        assertEquals("Download/Tov", subfolder.relativePath)
        val elsewhere = DownloadFolder(
            DownloadFolderKind.CHOSEN_FOLDER,
            tree + "primary%3ADocuments%2FReports",
            "Reports",
        )
        assertEquals(elsewhere, DownloadFolders.normalized(elsewhere))
        assertEquals("Documents/Reports", elsewhere.relativePath)
    }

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
        assertEquals(
            DownloadRetry.ResumeAction.APPEND,
            DownloadRetry.resumeAction(206, 100, range, 500),
        )
        assertEquals(
            DownloadRetry.ResumeAction.RESTART_NEW_REQUEST,
            DownloadRetry.resumeAction(206, 50, range, 500),
        )
        assertEquals(
            DownloadRetry.ResumeAction.RESTART_WITH_BODY,
            DownloadRetry.resumeAction(200, 100, null, 500),
        )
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

    @Test
    fun `download client waits 15s connect and 60s read, http1 shares the pool`() {
        val shared = DownloadHttpPolicy.sharedClient()
        assertEquals(15_000, shared.connectTimeoutMillis)
        assertEquals(60_000, shared.readTimeoutMillis)
        assertTrue(shared.followRedirects)
        assertTrue(shared.followSslRedirects)
        val http1 = DownloadHttpPolicy.http1Client(shared)
        assertEquals(listOf(Protocol.HTTP_1_1), http1.protocols)
        assertSame(shared.connectionPool, http1.connectionPool)
        assertEquals(60_000, http1.readTimeoutMillis)
    }

    @Test
    fun `accept and accept-language headers look like a browser`() {
        assertEquals("text/csv,*/*;q=0.8", DownloadHttpPolicy.acceptHeader("text/csv"))
        assertEquals(
            "application/pdf,*/*;q=0.8",
            DownloadHttpPolicy.acceptHeader("application/pdf; charset=binary"),
        )
        assertEquals("*/*", DownloadHttpPolicy.acceptHeader(""))
        assertEquals("*/*", DownloadHttpPolicy.acceptHeader("application/octet-stream"))
        assertEquals("*/*", DownloadHttpPolicy.acceptHeader("text/csv\r\nX-Evil: 1"))

        assertEquals(
            "vi-VN,vi;q=0.9,en;q=0.8",
            DownloadHttpPolicy.acceptLanguageHeader("vi-VN"),
        )
        assertEquals("en-US,en;q=0.9", DownloadHttpPolicy.acceptLanguageHeader("en-US"))
        assertEquals("en;q=0.8", DownloadHttpPolicy.acceptLanguageHeader(""))
        assertEquals(
            "en;q=0.8",
            DownloadHttpPolicy.acceptLanguageHeader("vi\r\nX-Evil: 1"),
        )
    }

    @Test
    fun `referer is full same-origin, origin cross-origin, none on downgrade`() {
        assertEquals(
            "https://fred.stlouisfed.org/series/USEPUINDXD?x=1",
            DownloadHttpPolicy.refererFor(
                "https://fred.stlouisfed.org/series/USEPUINDXD?x=1#chart",
                "https://fred.stlouisfed.org/graph/fredgraph.csv?id=USEPUINDXD",
            ),
        )
        assertEquals(
            "https://example.com/page",
            DownloadHttpPolicy.refererFor(
                "https://user:secret@example.com/page",
                "https://example.com/file.zip",
            ),
        )
        assertEquals(
            "https://example.com:443/page",
            DownloadHttpPolicy.refererFor(
                "https://example.com:443/page",
                "https://example.com/file.zip",
            ),
        )
        assertEquals(
            "https://example.com/",
            DownloadHttpPolicy.refererFor(
                "https://example.com/private/page?token=abc",
                "https://cdn.other.net/file.zip",
            ),
        )
        assertNull(
            DownloadHttpPolicy.refererFor(
                "https://example.com/page",
                "http://example.com/file.zip",
            ),
        )
        assertNull(DownloadHttpPolicy.refererFor("about:blank", "https://example.com/f"))
        assertNull(DownloadHttpPolicy.refererFor("", "https://example.com/f"))
    }

    @Test
    fun `retry-after delta and date are honoured and capped`() {
        val now = 1_700_000_000_000L
        assertEquals(5_000L, DownloadRetry.retryAfterMs("5", now))
        assertEquals(0L, DownloadRetry.retryAfterMs("0", now))
        assertEquals(
            DownloadRetry.MAX_RETRY_AFTER_MS,
            DownloadRetry.retryAfterMs("3600", now),
        )
        assertNull(DownloadRetry.retryAfterMs(null, now))
        assertNull(DownloadRetry.retryAfterMs("soon", now))
        assertNull(DownloadRetry.retryAfterMs("-5", now))
        assertEquals(
            30_000L,
            DownloadRetry.retryAfterMs("Tue, 14 Nov 2023 22:13:50 GMT", now),
        )
        assertEquals(
            0L,
            DownloadRetry.retryAfterMs("Tue, 14 Nov 2023 22:12:50 GMT", now),
        )
        assertEquals(1_000L, DownloadRetry.waitMs(1, null))
        assertEquals(30_000L, DownloadRetry.waitMs(1, 30_000L))
        assertEquals(4_000L, DownloadRetry.waitMs(3, 500L))
    }

    @Test
    fun `diagnostic detail carries timing status and host only`() {
        val detail = DownloadHttpPolicy.diagnosticDetail(
            attempt = 2,
            hosts = listOf(
                "https://user:secret@fred.stlouisfed.org:443/graph?token=abc",
                "cdn.example.net",
                "cdn.example.net",
            ),
            status = 503,
            protocol = "http/2",
            elapsedMs = 12_345L,
            bytesWritten = 31_000L,
            outcome = "retry",
            errorType = "TransientDownloadHttpException",
        )
        assertEquals("cdn.example.net", detail["host"])
        assertEquals("fred.stlouisfed.org>cdn.example.net", detail["hosts"])
        assertEquals("503", detail["status"])
        assertEquals("12345", detail["elapsedMs"])
        val joined = detail.entries.joinToString(" ") { "${it.key}=${it.value}" }
        assertFalse(joined.contains("secret"))
        assertFalse(joined.contains("token"))
        assertFalse(joined.contains("graph"))
        assertFalse(joined.contains("cookie", ignoreCase = true))
    }

    private class FakeChain(private val req: Request) : Interceptor.Chain {
        var forwarded: Request? = null
        override fun request(): Request = req
        override fun proceed(request: Request): Response {
            forwarded = request
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Set-Cookie", "session=planted; Path=/")
                .body("".toResponseBody(null))
                .build()
        }
        override fun call(): Call = error("not used")
        override fun connection(): Connection? = null
        override fun connectTimeoutMillis(): Int = 0
        override fun withConnectTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        override fun readTimeoutMillis(): Int = 0
        override fun withReadTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        override fun writeTimeoutMillis(): Int = 0
        override fun withWriteTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
    }

    @Test
    fun `hop interceptor replaces cookie and referer for each host`() {
        val stored = mutableListOf<Pair<String, List<String>>>()
        val hosts = mutableListOf<String>()
        val interceptor = DownloadHopHeadersInterceptor(
            pageUrl = "https://example.com/private/page?token=abc",
            cookieProvider = { url ->
                when {
                    url.startsWith("https://example.com/") -> "site=one"
                    url.startsWith("https://cdn.other.net/") -> "cdn=two"
                    else -> null
                }
            },
            storeCookies = { url, headers -> stored += url to headers },
            onHost = { hosts += it },
        )
        val hop = Request.Builder()
            .url("https://cdn.other.net/file.zip?sig=xyz")
            .header("Cookie", "site=one")
            .header("Referer", "https://example.com/private/page?token=abc")
            .build()
        val chain = FakeChain(hop)
        interceptor.intercept(chain)
        val forwarded = chain.forwarded!!
        assertEquals("cdn=two", forwarded.header("Cookie"))
        assertEquals("https://example.com/", forwarded.header("Referer"))
        assertEquals(listOf("cdn.other.net"), hosts)
        assertEquals(1, stored.size)
        assertEquals("https://cdn.other.net/file.zip?sig=xyz", stored[0].first)
        assertEquals(listOf("session=planted; Path=/"), stored[0].second)

        val bare = Request.Builder()
            .url("https://elsewhere.example/file.zip")
            .header("Cookie", "cdn=two")
            .build()
        val bareChain = FakeChain(bare)
        interceptor.intercept(bareChain)
        assertNull(bareChain.forwarded!!.header("Cookie"))
    }

    private fun entry(
        status: DownloadStatus,
        url: String = "https://fred.stlouisfed.org/graph/fredgraph.csv?id=X",
        total: Long = 31_744L,
        downloaded: Long = 0L,
        path: String = "",
    ) = DownloadEntry(
        id = "d1",
        url = url,
        fileName = "USEPUINDXD.csv",
        status = status,
        path = path,
        createdAt = 0L,
        totalBytes = total,
        downloadedBytes = downloaded,
        mimeType = "text/csv",
    )

    @Test
    fun `row meta shows source host and size`() {
        assertEquals(
            "fred.stlouisfed.org · 31 KB",
            DownloadPresentation.metaText(entry(DownloadStatus.DONE, downloaded = 31_744L)),
        )
        assertEquals(
            "31 KB",
            DownloadPresentation.metaText(entry(DownloadStatus.DONE, url = "")),
        )
        assertEquals("", DownloadPresentation.hostOf("blob:https://example.com/abc"))
        assertEquals("example.com", DownloadPresentation.hostOf("https://EXAMPLE.com/f"))
    }

    @Test
    fun `size percent and eta text are plain and rounded`() {
        assertEquals("0 B", DownloadPresentation.sizeText(0L))
        assertEquals("512 B", DownloadPresentation.sizeText(512L))
        assertEquals("1 KB", DownloadPresentation.sizeText(1024L))
        assertEquals("1.5 KB", DownloadPresentation.sizeText(1536L))
        assertEquals("2.9 MB", DownloadPresentation.sizeText(3_041_745L))
        assertEquals("1 MB", DownloadPresentation.sizeText(1_048_575L))
        assertEquals("", DownloadPresentation.sizeText(-1L))

        assertEquals(42, DownloadPresentation.percent(42L, 100L))
        assertEquals(100, DownloadPresentation.percent(150L, 100L))
        assertNull(DownloadPresentation.percent(10L, -1L))

        assertEquals("5s", DownloadPresentation.etaText(5L))
        assertEquals("2m", DownloadPresentation.etaText(120L))
        assertEquals("2m 10s", DownloadPresentation.etaText(130L))
        assertEquals("1h 5m", DownloadPresentation.etaText(3900L))
    }

    @Test
    fun `progress line carries percent size speed and time left`() {
        val running = entry(DownloadStatus.RUNNING, total = 2_971_520L)
        val progress = DownloadProgress(
            id = "d1",
            downloadedBytes = 1_258_291L,
            totalBytes = 2_971_520L,
            bytesPerSecond = 348_160L,
            etaSeconds = 5L,
        )
        assertEquals(
            "42% · 1.2 MB of 2.8 MB · 340 KB/s · 5s left",
            DownloadPresentation.progressText(running, progress),
        )
        val unknown = entry(DownloadStatus.RUNNING, total = -1L, downloaded = 2048L)
        assertEquals(
            "2 KB so far",
            DownloadPresentation.progressText(unknown, null),
        )
    }

    @Test
    fun `retry only for failed or cancelled http downloads`() {
        assertTrue(DownloadPresentation.canRetry(entry(DownloadStatus.FAILED)))
        assertTrue(DownloadPresentation.canRetry(entry(DownloadStatus.CANCELLED)))
        assertFalse(DownloadPresentation.canRetry(entry(DownloadStatus.RUNNING)))
        assertFalse(DownloadPresentation.canRetry(entry(DownloadStatus.DONE)))
        assertFalse(
            DownloadPresentation.canRetry(
                entry(DownloadStatus.FAILED, url = "blob:https://example.com/abc"),
            ),
        )
        assertFalse(
            DownloadPresentation.canRetry(entry(DownloadStatus.FAILED, url = "")),
        )
        assertTrue(
            DownloadPresentation.canOpen(
                entry(DownloadStatus.DONE, path = "content://downloads/1"),
            ),
        )
        assertFalse(DownloadPresentation.canOpen(entry(DownloadStatus.DONE)))
        assertEquals("Cancelled", DownloadPresentation.statusText(entry(DownloadStatus.CANCELLED)))
    }

    @Test
    fun `speed tracker smooths rate and estimates time left`() {
        val tracker = DownloadSpeedTracker()
        val first = tracker.sample("d1", 0L, 10_000L, nowMs = 0L)
        assertEquals(0L, first.bytesPerSecond)
        assertNull(first.etaSeconds)
        val second = tracker.sample("d1", 1000L, 10_000L, nowMs = 1000L)
        assertEquals(1000L, second.bytesPerSecond)
        assertEquals(9L, second.etaSeconds)
        val third = tracker.sample("d1", 3000L, 10_000L, nowMs = 2000L)
        assertTrue(third.bytesPerSecond in 1001L..1999L)
        val restarted = tracker.sample("d1", 100L, 10_000L, nowMs = 3000L)
        assertEquals(0L, restarted.bytesPerSecond)
        val unknownTotal = tracker.sample("d1", 1100L, -1L, nowMs = 4000L)
        assertTrue(unknownTotal.bytesPerSecond > 0L)
        assertNull(unknownTotal.etaSeconds)
    }
}
