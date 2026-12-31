package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserKeyboardViewportTest {
    @Test
    fun modernWebViewKeepsLayoutHeightAndUsesVisualViewport() {
        assertTrue(BrowserKeyboardViewport.supportsVisualViewportIme("144.0.7559.59"))
        assertEquals(
            0,
            BrowserKeyboardViewport.excessPaddingPx(900, 150, "144.0.7559.59"),
        )
    }

    @Test
    fun olderWebViewKeepsPaddingFallback() {
        assertFalse(BrowserKeyboardViewport.supportsVisualViewportIme("143.0.7499.34"))
        assertEquals(
            750,
            BrowserKeyboardViewport.excessPaddingPx(900, 150, "143.0.7499.34"),
        )
        assertEquals(
            750,
            BrowserKeyboardViewport.excessPaddingPx(900, 150, null),
        )
    }
}
