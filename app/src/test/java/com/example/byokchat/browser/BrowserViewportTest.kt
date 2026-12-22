package com.example.byokchat.browser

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
    fun pageDownloadStreamsWithCredentialsAndDeadline() {
        val js = PageDownload.startJs("__k", "https://example.com/f.csv")
        assertTrue(js.contains("credentials:'include'"))
        assertTrue(js.contains("getReader"))
        assertTrue(js.contains("queue"))
        assertTrue(PageDownload.DEADLINE_MS > PageDownload.FIRST_RESPONSE_MS)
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
