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

    @Test
    fun windowVisibilityKeptVisibleOnlyWhileBackgroundPlaybackActive() {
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
        assertTrue(shouldParkForPlayback(keepVisible = true, virtualHosted = false))
        assertFalse(shouldParkForPlayback(keepVisible = false, virtualHosted = false))
        assertFalse(shouldParkForPlayback(keepVisible = true, virtualHosted = true))
        assertFalse(
            shouldParkForPlayback(
                keepVisible = true,
                virtualHosted = false,
                previewHosted = true,
            ),
        )
    }

    @Test
    fun mediaSignalScriptReportsPlayingAndStoppedOncePerDocument() {
        assertTrue(MEDIA_SIGNAL_JS.contains("__tovMediaSignal"))
        assertTrue(MEDIA_SIGNAL_JS.contains("addEventListener('playing'"))
        assertTrue(MEDIA_SIGNAL_JS.contains("addEventListener('pause'"))
        assertTrue(MEDIA_SIGNAL_JS.contains("addEventListener('ended'"))
        assertTrue(MEDIA_SIGNAL_JS.contains("postMessage"))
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

    @Test
    fun eventFlowDecisionsFollowSignalsWithoutPolling() {
        val known = mutableMapOf<String, PageMedia>()
        var current: String? = null
        fun reconcile(dismissed: String? = null): BackgroundMediaDecision {
            val d = decideBackgroundMedia(true, known.values.toList(), current, dismissed)
            current = d.target?.tabId
            return d
        }
        known["a"] = media("a", playing = true)
        assertEquals("a", reconcile().target?.tabId)
        assertTrue(reconcile().holdWakeLock)
        known["b"] = media("b", playing = true)
        assertEquals("a", reconcile().target?.tabId)
        known["a"] = media("a", playing = false)
        val afterPause = reconcile()
        assertEquals("b", afterPause.target?.tabId)
        assertTrue(afterPause.holdWakeLock)
        known["b"] = media("b", playing = false)
        val paused = reconcile()
        assertEquals("b", paused.target?.tabId)
        assertTrue(paused.runService)
        assertFalse(paused.holdWakeLock)
        known.remove("b")
        known.remove("a")
        val gone = reconcile()
        assertNull(gone.target)
        assertFalse(gone.runService)
        known["a"] = media("a", playing = false)
        current = "a"
        assertNull(reconcile(dismissed = "a").target)
        known["a"] = media("a", playing = true)
        assertEquals("a", reconcile(dismissed = null).target?.tabId)
    }

    @Test
    fun mediaSignalScriptIsEventOnly() {
        assertTrue(MEDIA_SIGNAL_JS.contains("loadedmetadata"))
        assertTrue(MEDIA_SIGNAL_JS.contains("emptied"))
        assertFalse(MEDIA_SIGNAL_JS.contains("setInterval"))
        assertFalse(MEDIA_PROBE_JS.contains("setInterval"))
    }
}
