package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageConveniencePolicyTest {
    @Test
    fun defaultsKeepCurrentPageMechanisms() {
        val effective = PageConveniencePolicy.effective(BrowserSettings(), 1000)
        assertTrue(effective.adBlock)
        assertTrue(effective.hideNotices)
        assertTrue(effective.forceEnableZoom)
        assertTrue(effective.youtubeAdBlock)
        assertTrue(effective.overflowLayoutFix)
        assertTrue(effective.overflowWatchers)
        assertTrue(effective.autoRunScripts)
        assertTrue(effective.passwordScriptBridge)
        assertTrue(effective.mediaPlaybackTracking)
        assertTrue(effective.mediaAutoplayControl)
        assertTrue(effective.downloadBridge)
        assertTrue(effective.cosmeticScriptBridge)
        assertTrue(effective.privacyScript)
        assertTrue(effective.autoRunReportBridge)
    }

    @Test
    fun troublePauseTurnsEveryGroupOffIncludingAds() {
        val effective = PageConveniencePolicy.effective(
            BrowserSettings(troublePauseUntilMs = 2000), 1000,
        )
        assertFalse(effective.adBlock)
        assertFalse(effective.hideNotices)
        assertFalse(effective.forceEnableZoom)
        assertFalse(effective.youtubeAdBlock)
        assertFalse(effective.overflowLayoutFix)
        assertFalse(effective.overflowWatchers)
        assertFalse(effective.autoRunScripts)
        assertFalse(effective.passwordScriptBridge)
        assertFalse(effective.mediaPlaybackTracking)
        assertFalse(effective.mediaAutoplayControl)
        assertFalse(effective.downloadBridge)
        assertFalse(effective.cosmeticScriptBridge)
        assertFalse(effective.privacyScript)
        assertFalse(effective.autoRunReportBridge)
    }

    @Test
    fun expiryRestoresPreviousChoices() {
        val settings = BrowserSettings(
            adBlock = false,
            forceEnableZoom = false,
            troublePauseUntilMs = 2000,
        )
        val effective = PageConveniencePolicy.effective(settings, 2000)
        assertFalse(effective.adBlock)
        assertFalse(effective.hideNotices)
        assertFalse(effective.forceEnableZoom)
        assertTrue(effective.overflowLayoutFix)
        assertTrue(effective.cosmeticScriptBridge)
    }

    @Test
    fun untilTurnedBackOnStaysPaused() {
        assertTrue(
            PageConveniencePolicy.paused(
                BrowserSettings(
                    troublePauseUntilMs =
                        PageConveniencePolicy.UNTIL_TURNED_BACK_ON,
                ),
                Long.MAX_VALUE - 1,
            ),
        )
    }
}
