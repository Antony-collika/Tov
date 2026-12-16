package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserBackgroundMediaTest {

    private fun media(
        tabId: String,
        playing: Boolean,
        incognito: Boolean = false,
    ) = PageMedia(
        tabId = tabId,
        playing = playing,
        title = "Song $tabId",
        artist = "Artist",
        positionSec = 10.0,
        durationSec = 200.0,
        hasMetadata = true,
        incognito = incognito,
        host = "example.com",
    )

    @Test
    fun playingTabRunsServiceAndHoldsWakeLock() {
        val d = decideBackgroundMedia(
            enabled = true,
            probed = listOf(media("a", playing = true)),
            currentTabId = null,
            dismissedTabId = null,
        )
        assertEquals("a", d.target?.tabId)
        assertTrue(d.runService)
        assertTrue(d.holdWakeLock)
    }

    @Test
    fun pausedCurrentTargetKeepsServiceWithoutWakeLock() {
        // The notification Play button must still be able to resume.
        val d = decideBackgroundMedia(
            enabled = true,
            probed = listOf(media("a", playing = false)),
            currentTabId = "a",
            dismissedTabId = null,
        )
        assertEquals("a", d.target?.tabId)
        assertTrue(d.runService)
        assertFalse(d.holdWakeLock)
    }

    @Test
    fun dismissedPausedTargetStopsEverything() {
        val d = decideBackgroundMedia(
            enabled = true,
            probed = listOf(media("a", playing = false)),
            currentTabId = "a",
            dismissedTabId = "a",
        )
        assertNull(d.target)
        assertFalse(d.runService)
        assertFalse(d.holdWakeLock)
    }

    @Test
    fun settingOffStopsEverythingEvenWhilePlaying() {
        val d = decideBackgroundMedia(
            enabled = false,
            probed = listOf(media("a", playing = true)),
            currentTabId = "a",
            dismissedTabId = null,
        )
        assertNull(d.target)
        assertFalse(d.runService)
        assertFalse(d.holdWakeLock)
    }

    @Test
    fun controlDoesNotHopBetweenTwoPlayingTabs() {
        val d = decideBackgroundMedia(
            enabled = true,
            probed = listOf(media("b", playing = true), media("a", playing = true)),
            currentTabId = "a",
            dismissedTabId = null,
        )
        assertEquals("a", d.target?.tabId)
    }

    @Test
    fun noMediaNoService() {
        val d = decideBackgroundMedia(
            enabled = true,
            probed = emptyList(),
            currentTabId = "a",
            dismissedTabId = null,
        )
        assertNull(d.target)
        assertFalse(d.runService)
        assertFalse(d.holdWakeLock)
    }

    @Test
    fun incognitoNotificationShowsOnlyAppName() {
        val state = BackgroundMediaState(
            tabId = "a",
            playing = true,
            title = "Secret video title",
            artist = "Secret artist",
            positionSec = 0.0,
            durationSec = null,
            showSkipButtons = false,
            incognito = true,
        )
        val (title, text) = notificationText(state, "Tov")
        assertEquals("Tov", title)
        assertFalse(text.contains("Secret"))
    }

    @Test
    fun probeParsesPlayingMedia() {
        val parsed = parsePageMediaProbe(
            json = """{"playing":true,"title":"Lofi radio","artist":"Chill","position":42.5,"duration":null,"hasMetadata":true}""",
            tabId = "t1",
            incognito = false,
            host = "youtube.com",
        )
        assertEquals("t1", parsed?.tabId)
        assertTrue(parsed?.playing == true)
        assertEquals("Lofi radio", parsed?.title)
        assertEquals(42.5, parsed?.positionSec ?: 0.0, 0.001)
        assertNull(parsed?.durationSec)
        assertTrue(parsed?.hasMetadata == true)
    }

    @Test
    fun probeNullAndGarbageMeanNoMedia() {
        assertNull(parsePageMediaProbe("null", "t1", false, "example.com"))
        assertNull(parsePageMediaProbe("", "t1", false, "example.com"))
        assertNull(parsePageMediaProbe("not json", "t1", false, "example.com"))
    }

    @Test
    fun fakeVisibilityJsIsFlagControlled() {
        assertTrue(fakeVisibilityJs(on = true).contains("})(true)"))
        assertTrue(fakeVisibilityJs(on = false).contains("})(false)"))
        assertTrue(fakeVisibilityJs(on = true).contains("visibilityState"))
    }

    // ---------- Engine-level keep-visible + play() rejection (Duy, 12/12/2026) ----------

    @Test
    fun windowVisibilityKeptVisibleOnlyWhileBackgroundPlaybackActive() {
        // View.VISIBLE=0, INVISIBLE=4, GONE=8 (compile-time constants).
        assertEquals(0, windowVisibilityToForward(keepVisible = true, visibility = 8))
        assertEquals(0, windowVisibilityToForward(keepVisible = true, visibility = 4))
        assertEquals(0, windowVisibilityToForward(keepVisible = true, visibility = 0))
        assertEquals(8, windowVisibilityToForward(keepVisible = false, visibility = 8))
        assertEquals(4, windowVisibilityToForward(keepVisible = false, visibility = 4))
    }

    @Test
    fun detachForwardedOnlyWhenNotKeepingPlaybackAlive() {
        assertFalse(shouldForwardDetach(keepVisible = true))
        assertTrue(shouldForwardDetach(keepVisible = false))
    }

    @Test
    fun playingTabParksInWindowInsteadOfDetaching() {
        // Detach alone pauses video (surface destroyed), so a playing
        // tab leaving Browser parks invisibly in the window. A paused
        // tab detaches normally; a virtual-hosted tab is left alone.
        assertTrue(shouldParkForPlayback(keepVisible = true, virtualHosted = false))
        assertFalse(shouldParkForPlayback(keepVisible = false, virtualHosted = false))
        assertFalse(shouldParkForPlayback(keepVisible = true, virtualHosted = true))
    }

    @Test
    fun mediaSignalScriptReportsPlayingAndStoppedOncePerDocument() {
        assertTrue(MEDIA_SIGNAL_JS.contains("__tovMediaSignal"))
        assertTrue(MEDIA_SIGNAL_JS.contains("addEventListener('playing'"))
        assertTrue(MEDIA_SIGNAL_JS.contains("addEventListener('pause'"))
        assertTrue(MEDIA_SIGNAL_JS.contains("addEventListener('ended'"))
        assertTrue(MEDIA_SIGNAL_JS.contains("postMessage"))
        // Enum only: no page data crosses the bridge.
        assertFalse(MEDIA_SIGNAL_JS.contains("document.title"))
        assertFalse(MEDIA_SIGNAL_JS.contains("location"))
    }

    @Test
    fun playControlCapturesPromiseRejection() {
        val js = mediaControlJs(MediaControl.PLAY)
        assertTrue(js.contains("el.play()"))
        assertTrue(js.contains("p.catch"))
        assertTrue(js.contains("__tovBgPlayError"))
        assertTrue(MEDIA_PROBE_JS.contains("playError"))
    }

    @Test
    fun probeParsesPlayErrorAndNotificationSurfacesIt() {
        val parsed = parsePageMediaProbe(
            json = """{"playing":false,"title":"Lofi radio","artist":"Chill","position":5,"duration":null,"hasMetadata":true,"playError":"NotAllowedError"}""",
            tabId = "t1",
            incognito = false,
            host = "youtube.com",
        )
        assertEquals("NotAllowedError", parsed?.playError)
        val state = BackgroundMediaState(
            tabId = "t1",
            playing = false,
            title = "Lofi radio",
            artist = "Chill",
            positionSec = 5.0,
            durationSec = null,
            showSkipButtons = true,
            incognito = false,
            playError = parsed?.playError,
        )
        val (_, text) = notificationText(state, "Tov")
        assertTrue(text.contains("Could not resume playback"))
        assertTrue(text.contains("NotAllowedError"))
    }
}
