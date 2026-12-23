package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoScreenshotAfterMotionPolicyTest {

    @Test
    fun defaultsAreEnabledTwoSecondsOneRecheck() {
        val settings = BrowserSettings()
        assertTrue(settings.autoScreenshotAfterMotionEnabled)
        assertEquals(2.0, settings.autoScreenshotCheckIntervalSeconds, 0.0)
        assertEquals(1, settings.autoScreenshotRechecks)
        assertEquals(
            5.0,
            AutoScreenshotAfterMotionPolicy.config(settings).timeoutSeconds,
            0.0,
        )
    }

    @Test
    fun quickBatchActionDefaultsOffAndImageSettingsKeepDefaults() {
        // Audit item 5: Quick batch is opt-in (conservative off);
        // moving Image in tool result under Agent efficiency
        // changes no stored value or default.
        val settings = BrowserSettings()
        assertFalse(settings.quickBatchActionEnabled)
        assertTrue(settings.copy(quickBatchActionEnabled = true).quickBatchActionEnabled)
        assertTrue(settings.autoScreenshotAfterMotionEnabled)
        assertEquals(2.0, settings.autoScreenshotCheckIntervalSeconds, 0.0)
        assertEquals(1, settings.autoScreenshotRechecks)
    }

    @Test
    fun intervalNormalizesToHalfSecondStepsWithinRange() {
        assertEquals(
            0.5,
            AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(0.1),
            0.0,
        )
        assertEquals(
            2.5,
            AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(2.3),
            0.0,
        )
        assertEquals(
            5.0,
            AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(9.0),
            0.0,
        )
        assertEquals(
            2.0,
            AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(Double.NaN),
            0.0,
        )
    }

    @Test
    fun timeoutIsIntervalTimesRechecksPlusFinalThree() {
        assertEquals(
            7.0,
            AutoScreenshotAfterMotionPolicy.timeoutSeconds(2.0, 2),
            0.0,
        )
        assertEquals(
            3.0,
            AutoScreenshotAfterMotionPolicy.timeoutSeconds(5.0, 0),
            0.0,
        )
        assertEquals(
            28.0,
            AutoScreenshotAfterMotionPolicy.timeoutSeconds(5.0, 99),
            0.0,
        )
    }
}
