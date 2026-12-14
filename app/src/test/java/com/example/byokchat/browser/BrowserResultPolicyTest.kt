package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserResultPolicyTest {
    @Test
    fun unchangedSnapshotIsShortAndSaysDoNotRepeat() {
        val page = "Page: Example\n- button \"Play\" [ref=1]"
        val delivery = SnapshotDelta.deliver(page, page)
        assertFalse(delivery.changed)
        assertTrue(delivery.delta)
        assertTrue(delivery.text.contains("No change"))
        assertFalse(delivery.text.contains("[ref=1]"))
    }

    @Test
    fun smallChangeReturnsOnlyDeltaLines() {
        val before = (1..20).joinToString("\n") { "- item $it [ref=$it]" }
        val after = before + "\n- link \"Vietsub #1\" [ref=79]"
        val delivery = SnapshotDelta.deliver(before, after)
        assertTrue(delivery.changed)
        assertTrue(delivery.delta)
        assertTrue(delivery.text.contains("+ - link \"Vietsub #1\" [ref=79]"))
        assertFalse(delivery.text.contains("item 1 [ref=1]"))
    }

    @Test
    fun largeChangeReturnsFullSnapshot() {
        val before = (1..20).joinToString("\n") { "old $it" }
        val after = (1..20).joinToString("\n") { "new $it" }
        val delivery = SnapshotDelta.deliver(before, after)
        assertFalse(delivery.delta)
        assertEquals(after, delivery.text)
    }

    @Test
    fun circuitBreakerRefusesThirdIdenticalAttempt() {
        assertFalse(BrowserCircuitBreaker.shouldRefuse(1))
        assertTrue(BrowserCircuitBreaker.shouldRefuse(2))
        assertTrue(
            BrowserCircuitBreaker.refusal("click ref=79", "no effect")
                .contains("Do not retry it unchanged"),
        )
    }

    @Test
    fun screenshotPolicyRejectsBlankBlackAndPartialFrames() {
        assertTrue(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(1.0, 0.0, 0.0, 1, 1.0),
            )!!.contains("blank white"),
        )
        assertTrue(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(0.0, 0.99, 0.0, 2, 0.0),
            )!!.contains("black"),
        )
        assertTrue(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(0.5, 0.0, 0.0, 40, 0.5),
            )!!.contains("blank band"),
        )
        assertNull(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(0.4, 0.05, 0.0, 80, 0.1),
            ),
        )
    }

    @Test
    fun handbackOnlyWhileTaskAliveAfterTakeover() {
        assertTrue(
            HandbackPolicy.visible(
                TabMode.AI_COLLAB, BrowserOwnership.UserDriving,
                taskActive = true, takeoverActive = true, takeoverExpired = false,
            ),
        )
        assertFalse(
            HandbackPolicy.visible(
                TabMode.AI_COLLAB, BrowserOwnership.UserDriving,
                taskActive = false, takeoverActive = true, takeoverExpired = false,
            ),
        )
        assertFalse(
            HandbackPolicy.visible(
                TabMode.USER, BrowserOwnership.UserDriving,
                taskActive = true, takeoverActive = true, takeoverExpired = false,
            ),
        )
    }
}
