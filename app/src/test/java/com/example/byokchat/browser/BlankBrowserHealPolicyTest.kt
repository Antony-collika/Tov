package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlankBrowserHealPolicyTest {

    @Test
    fun confirmedPaintNeedsNoHeal() {
        assertEquals(
            BlankBrowserHealPolicy.Step.CONFIRMED,
            BlankBrowserHealPolicy.nextStep(
                confirmed = true, repaintTried = false, reattachTried = false,
            ),
        )
    }

    @Test
    fun droppedPaintRepaintsThenReattachesThenGivesUp() {
        assertEquals(
            BlankBrowserHealPolicy.Step.REPAINT,
            BlankBrowserHealPolicy.nextStep(
                confirmed = false, repaintTried = false, reattachTried = false,
            ),
        )
        assertEquals(
            BlankBrowserHealPolicy.Step.REATTACH,
            BlankBrowserHealPolicy.nextStep(
                confirmed = false, repaintTried = true, reattachTried = false,
            ),
        )
        assertEquals(
            BlankBrowserHealPolicy.Step.GIVE_UP,
            BlankBrowserHealPolicy.nextStep(
                confirmed = false, repaintTried = true, reattachTried = true,
            ),
        )
    }

    @Test
    fun incidentKeyIgnoresSizeAndKeysOnTabResumeAttach() {
        val key = BlankBrowserHealPolicy.incidentKey("tab-a", 2, 3)
        assertEquals(
            key,
            BlankBrowserHealPolicy.incidentKey("tab-a", 2, 3),
        )
        assertFalse(
            key == BlankBrowserHealPolicy.incidentKey("tab-b", 2, 3),
        )
        assertFalse(
            key == BlankBrowserHealPolicy.incidentKey("tab-a", 3, 3),
        )
        assertFalse(
            key == BlankBrowserHealPolicy.incidentKey("tab-a", 2, 4),
        )
    }

    @Test
    fun checkOnlyWhenBrowserSettledAndViewOnScreen() {
        assertTrue(
            BlankBrowserHealPolicy.shouldCheck(
                browserResumed = true, attached = true, shown = true,
                widthPx = 1080, heightPx = 2000, virtualHosted = false,
            ),
        )
        assertFalse(
            BlankBrowserHealPolicy.shouldCheck(
                browserResumed = false, attached = true, shown = true,
                widthPx = 1080, heightPx = 2000, virtualHosted = false,
            ),
        )
        assertFalse(
            BlankBrowserHealPolicy.shouldCheck(
                browserResumed = true, attached = true, shown = true,
                widthPx = 1080, heightPx = 2000, virtualHosted = true,
            ),
        )
        assertFalse(
            BlankBrowserHealPolicy.shouldCheck(
                browserResumed = true, attached = true, shown = true,
                widthPx = 1080, heightPx = 0, virtualHosted = false,
            ),
        )
        assertFalse(
            BlankBrowserHealPolicy.shouldCheck(
                browserResumed = true, attached = false, shown = false,
                widthPx = 1080, heightPx = 2000, virtualHosted = false,
            ),
        )
    }
}
