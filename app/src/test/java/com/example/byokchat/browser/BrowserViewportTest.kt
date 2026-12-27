package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserViewportTest {

    @Test
    fun desktopForces980Viewport() {
        val js = BrowserViewport.script(desktopSite = true, forceEnableZoom = false)
        assertTrue(js.contains("width=980"))
        assertTrue(BrowserViewport.needsScript(true, false))
    }

    @Test
    fun forceZoomStripsZoomBan() {
        val js = BrowserViewport.script(desktopSite = false, forceEnableZoom = true)
        assertTrue(js.contains("user-scalable"))
        assertTrue(js.contains("maximum-scale"))
        assertTrue(js.contains("user-scalable=yes"))
        assertTrue(BrowserSettings().forceEnableZoom)
        assertTrue(js.contains("data-tov-viewport"))
        assertTrue(js.contains("m.remove()"))
        assertTrue(js.contains("pinch-zoom"))
    }

    @Test
    fun bothOffRestoresOriginal() {
        assertFalse(BrowserViewport.needsScript(false, false))
        assertTrue(
            BrowserViewport.script(false, false)
                .contains("__tovViewportOriginal"),
        )
    }

    @Test
    fun userTapOpensForegroundAgentStaysBackground() {
        assertTrue(BrowserViewport.popupForeground(userGesture = true, agentGesture = false))
        assertFalse(BrowserViewport.popupForeground(userGesture = true, agentGesture = true))
        assertFalse(BrowserViewport.popupForeground(userGesture = false, agentGesture = false))
    }

    @Test
    fun explicitPopupForegroundsWhenLayoutOrTerminalStateReady() {
        assertTrue(BrowserViewport.popupLayoutReady(
            layoutReady = true, loading = true,
            url = "https://example.com", hasError = false,
        ))
        assertTrue(BrowserViewport.popupLayoutReady(
            layoutReady = false, loading = false,
            url = "https://example.com", hasError = false,
        ))
        assertTrue(BrowserViewport.popupLayoutReady(
            layoutReady = false, loading = false,
            url = "", hasError = true,
        ))
        assertFalse(BrowserViewport.popupLayoutReady(
            layoutReady = false, loading = true,
            url = "https://example.com", hasError = false,
        ))
        assertFalse(BrowserViewport.popupLayoutReady(
            layoutReady = false, loading = false,
            url = "about:blank", hasError = false,
        ))
        assertTrue(BrowserViewport.POPUP_FOREGROUND_WAIT_MS > 0)
    }

    @Test
    fun popupAllowlistCoversWwwBarePairNotSubdomains() {
        val allowed = setOf("fred.example", "www.fred.example")
        assertTrue(PopupAllowlist.matches("fred.example", allowed))
        assertTrue(PopupAllowlist.matches("www.fred.example", allowed))
        assertTrue(PopupAllowlist.matches("FRED.example.", allowed))
        assertFalse(PopupAllowlist.matches("api.fred.example", allowed))
        assertFalse(PopupAllowlist.matches("evil-fred.example", allowed))
        assertFalse(PopupAllowlist.matches("", allowed))
        assertEquals(
            listOf("fred.example"),
            PopupAllowlist.displayHosts(allowed),
        )
    }

    @Test
    fun pageDownloadStreamsWithCredentialsAndDeadline() {
        val js = PageDownload.startJs("__k", "https://example.com/f.csv")
        assertTrue(js.contains("credentials:'include'"))
        assertTrue(js.contains("getReader"))
        assertTrue(js.contains("queue"))
        assertTrue(PageDownload.DEADLINE_MS > PageDownload.FIRST_RESPONSE_MS)
    }

    @Test
    fun pageFetchOnlySameOriginAndPollDrainsAll() {
        assertTrue(PageDownload.sameOrigin(
            "https://fred.example/graph/", "https://fred.example/f.csv"))
        assertFalse(PageDownload.sameOrigin(
            "https://example.com/", "https://cdn.example.net/f.zip"))
        assertTrue(PageDownload.pollJs("__k").contains("splice(0"))
        val push = PageDownload.pushStartJs("tok123", "https://e.com/f")
        assertTrue(push.contains("tovDownload.postMessage"))
        assertTrue(push.contains("credentials:'include'"))
        assertTrue(push.contains("ack"))
        assertTrue(PageDownload.startJs("__k", "https://e.com/f")
            .contains("pending"))
    }

    @Test
    fun userDownloadRoutesPageGeneratedFirstAndFallsBack() {
        assertEquals(
            listOf(
                PageDownload.Route.PAGE,
                PageDownload.Route.SYSTEM_MANAGER,
                PageDownload.Route.HTTP,
            ),
            PageDownload.routeOrder(
                userInitiated = true, pageAvailable = true,
                systemManagerAvailable = true, pageFirst = true,
            ),
        )
        assertEquals(
            listOf(
                PageDownload.Route.SYSTEM_MANAGER,
                PageDownload.Route.PAGE,
                PageDownload.Route.HTTP,
            ),
            PageDownload.routeOrder(
                userInitiated = true, pageAvailable = true,
                systemManagerAvailable = true,
            ),
        )
        assertEquals(
            listOf(PageDownload.Route.HTTP, PageDownload.Route.PAGE),
            PageDownload.routeOrder(
                userInitiated = true, pageAvailable = true,
                systemManagerAvailable = false,
            ),
        )
        assertEquals(
            listOf(
                PageDownload.Route.SYSTEM_MANAGER,
                PageDownload.Route.HTTP,
            ),
            PageDownload.routeOrder(
                userInitiated = true, pageAvailable = false,
                systemManagerAvailable = true,
            ),
        )
        assertEquals(
            listOf(PageDownload.Route.HTTP),
            PageDownload.routeOrder(
                userInitiated = true, pageAvailable = false,
                systemManagerAvailable = false,
            ),
        )
        assertEquals(
            listOf(PageDownload.Route.PAGE, PageDownload.Route.HTTP),
            PageDownload.routeOrder(
                userInitiated = false, pageAvailable = true,
                systemManagerAvailable = true,
            ),
        )
        assertEquals(
            listOf(PageDownload.Route.SYSTEM_MANAGER),
            PageDownload.routeOrder(
                userInitiated = false, pageAvailable = false,
                systemManagerAvailable = true,
            ),
        )
        assertTrue(PageDownload.FIRST_RESPONSE_MS <= 3_000L)
        assertTrue(PageDownload.likelyPageGenerated(
            "attachment; filename=report.csv", 18_000L,
        ))
        assertTrue(PageDownload.likelyPageGenerated(
            "attachment; filename=report.csv", -1L,
        ))
        assertFalse(PageDownload.likelyPageGenerated("", 18_000L))
        assertTrue(PageDownload.likelyPageGenerated(
            "attachment; filename=empty.csv", 0L,
        ))
        assertFalse(PageDownload.likelyPageGenerated(
            "inline; filename=attachment.pdf", 18_000L,
        ))
        assertFalse(PageDownload.likelyPageGenerated(
            "attachment; filename=video.mp4", 100_000_000L,
        ))
        assertFalse(PageDownload.likelyPageGenerated("", -1L))
        assertFalse(PageDownload.standardFirstByteTimedOut(
            1_000L, 8_999L, 0L,
        ))
        assertTrue(PageDownload.standardFirstByteTimedOut(
            1_000L, 9_000L, 0L,
        ))
        assertFalse(PageDownload.standardFirstByteTimedOut(
            1_000L, 30_000L, 1L,
        ))
    }

    @Test
    fun downloadLocationShowsRelativePath() {
        assertTrue(DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS)
            .relativePath == "Download")
        val chosen = DownloadFolder(
            DownloadFolderKind.CHOSEN_FOLDER,
            "content://com.android.externalstorage.documents/tree/" +
                "primary%3ADownload%2FTov",
            "Chosen folder",
        )
        assertTrue(chosen.relativePath == "Download/Tov")
    }

    @Test
    fun downloadPhaseShowsInProgressText() {
        val entry = DownloadEntry(
            id = "1", url = "https://example.com/f.csv", fileName = "f.csv",
            status = DownloadStatus.RUNNING, path = "", createdAt = 0L,
            totalBytes = 3500L, mimeType = "text/csv",
        )
        val progress = DownloadProgress(
            id = "1", downloadedBytes = 0L, totalBytes = 3500L,
            phase = "Waiting for site",
        )
        assertTrue(
            DownloadPresentation.progressText(entry, progress)
                .startsWith("Waiting for site"),
        )
    }
}
