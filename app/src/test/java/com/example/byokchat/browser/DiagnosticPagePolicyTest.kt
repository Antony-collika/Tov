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
        assertTrue(effective.overflowGuard)
        assertTrue(effective.autoRunScripts)
        assertTrue(effective.pageScriptsAndBridges)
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
        assertFalse(effective.overflowGuard)
        assertFalse(effective.autoRunScripts)
        assertFalse(effective.pageScriptsAndBridges)
    }

    @Test
    fun bridgesOffAlsoStopsCosmeticNoticeHiding() {
        val effective = DiagnosticPagePolicy.effective(
            BrowserSettings(diagnosticPageScriptsAndBridges = false),
        )
        assertTrue(effective.adBlock)
        assertFalse(effective.hideNotices)
        assertFalse(effective.pageScriptsAndBridges)
    }
}
