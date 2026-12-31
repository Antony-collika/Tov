package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticPagePolicyTest {
    @Test
    fun defaultsKeepCurrentPageMechanisms() {
        val effective = DiagnosticPagePolicy.effective(BrowserSettings())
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
    fun cleanPageTurnsEverySuspectedMechanismOff() {
        val effective = DiagnosticPagePolicy.effective(
            BrowserSettings(diagnosticCleanPage = true),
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
    fun bridgesOffAlsoStopsCosmeticNoticeHiding() {
        val effective = DiagnosticPagePolicy.effective(
            BrowserSettings(diagnosticPageScriptsAndBridges = false),
        )
        assertTrue(effective.adBlock)
        assertFalse(effective.hideNotices)
        assertFalse(effective.passwordScriptBridge)
        assertFalse(effective.mediaPlaybackTracking)
        assertFalse(effective.mediaAutoplayControl)
        assertFalse(effective.downloadBridge)
        assertFalse(effective.cosmeticScriptBridge)
        assertFalse(effective.privacyScript)
        assertFalse(effective.autoRunReportBridge)
    }

    @Test
    fun overflowDetailsCanBeTestedSeparately() {
        val layoutOff = DiagnosticPagePolicy.effective(
            BrowserSettings(diagnosticOverflowLayoutFix = false),
        )
        assertFalse(layoutOff.overflowLayoutFix)
        assertTrue(layoutOff.overflowWatchers)

        val watchersOff = DiagnosticPagePolicy.effective(
            BrowserSettings(diagnosticOverflowWatchers = false),
        )
        assertTrue(watchersOff.overflowLayoutFix)
        assertFalse(watchersOff.overflowWatchers)

        val masterOff = DiagnosticPagePolicy.effective(
            BrowserSettings(diagnosticOverflowGuard = false),
        )
        assertFalse(masterOff.overflowLayoutFix)
        assertFalse(masterOff.overflowWatchers)
    }

    @Test
    fun scriptDetailsCanBeTestedSeparately() {
        val effective = DiagnosticPagePolicy.effective(
            BrowserSettings(
                diagnosticMediaPlaybackTracking = false,
                diagnosticCosmeticScriptBridge = false,
            ),
        )
        assertTrue(effective.passwordScriptBridge)
        assertFalse(effective.mediaPlaybackTracking)
        assertTrue(effective.mediaAutoplayControl)
        assertTrue(effective.downloadBridge)
        assertFalse(effective.cosmeticScriptBridge)
        assertFalse(effective.hideNotices)
        assertTrue(effective.privacyScript)
        assertTrue(effective.autoRunReportBridge)
    }
}
