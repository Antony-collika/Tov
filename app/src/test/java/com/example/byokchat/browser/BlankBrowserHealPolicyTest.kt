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
    fun incidentKeyIgnoresSizeAndKeysOnTabResume() {
        val key = BlankBrowserHealPolicy.incidentKey("tab-a", 2)
        assertEquals(
            key,
            BlankBrowserHealPolicy.incidentKey("tab-a", 2),
        )
        assertFalse(
            key == BlankBrowserHealPolicy.incidentKey("tab-b", 2),
        )
        assertFalse(
            key == BlankBrowserHealPolicy.incidentKey("tab-a", 3),
        )
    }

    @Test
    fun healReattachAttachDoesNotResetBudgetAndGivesUp() {
        val tracker = BlankBrowserHealTracker()
        var attachSeq = 1
        var reattaches = 0
        var step: BlankBrowserHealPolicy.Step
        do {
            tracker.onCheck("tab-a", 0, attachSeq)
            step = BlankBrowserHealPolicy.nextStep(
                confirmed = false,
                repaintTried = true,
                reattachTried = tracker.reattachTried,
            )
            if (step == BlankBrowserHealPolicy.Step.REATTACH) {
                reattaches++
                tracker.onHealReattach(attachSeq)
                attachSeq++
            }
        } while (
            step == BlankBrowserHealPolicy.Step.REATTACH &&
            reattaches < 10
        )
        assertEquals(BlankBrowserHealPolicy.Step.GIVE_UP, step)
        assertEquals(1, reattaches)
    }

    @Test
    fun healReattachDoubleAttachStillKeepsBudget() {
        val tracker = BlankBrowserHealTracker()
        tracker.onCheck("tab-a", 0, 1)
        tracker.onHealReattach(1)
        tracker.onCheck("tab-a", 0, 3)
        assertTrue(tracker.reattachTried)
    }

    @Test
    fun realAttachTabChangeAndResumeResetBudget() {
        val tracker = BlankBrowserHealTracker()
        tracker.onCheck("tab-a", 0, 1)
        tracker.onHealReattach(1)
        tracker.onCheck("tab-a", 0, 2)
        assertTrue(tracker.reattachTried)
        tracker.onCheck("tab-a", 0, 3)
        assertFalse(tracker.reattachTried)
        assertEquals(
            BlankBrowserHealPolicy.Step.REATTACH,
            BlankBrowserHealPolicy.nextStep(
                confirmed = false,
                repaintTried = true,
                reattachTried = tracker.reattachTried,
            ),
        )
        tracker.onHealReattach(3)
        tracker.onCheck("tab-b", 0, 4)
        assertFalse(tracker.reattachTried)
        tracker.onHealReattach(4)
        tracker.onCheck("tab-b", 1, 5)
        assertFalse(tracker.reattachTried)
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
