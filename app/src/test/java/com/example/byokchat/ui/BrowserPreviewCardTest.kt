package com.example.byokchat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserPreviewCardTest {

    @Test
    fun turnStaysActiveWhileSubAgentBrowsesAfterMainEnds() {
        assertTrue(
            browserPreviewTurnActive(
                generating = false,
                subAgentsRunning = true,
                browserTaskActive = true,
            ),
        )
        assertTrue(
            browserPreviewTurnActive(
                generating = false,
                subAgentsRunning = false,
                browserTaskActive = true,
            ),
        )
        assertTrue(
            browserPreviewTurnActive(
                generating = true,
                subAgentsRunning = false,
                browserTaskActive = false,
            ),
        )
    }

    @Test
    fun turnEndsOnlyWhenMainSubAndBrowserTaskAllEnd() {
        assertFalse(
            browserPreviewTurnActive(
                generating = false,
                subAgentsRunning = false,
                browserTaskActive = false,
            ),
        )
    }

    @Test
    fun workingPreviewIsLiveNotSnapshot() {
        assertEquals("LIVE", browserPreviewStatusLabel(BrowserPreviewStatus.WORKING))
        assertEquals("DONE", browserPreviewStatusLabel(BrowserPreviewStatus.DONE))
        assertEquals(
            "Stopped",
            browserPreviewStatusLabel(BrowserPreviewStatus.STOPPED),
        )
    }

    @Test
    fun stopRequestEndsStoppedNotDone() {
        assertEquals(
            BrowserPreviewStatus.STOPPED,
            browserPreviewFinalStatus(stopRequested = true),
        )
        assertEquals(
            BrowserPreviewStatus.DONE,
            browserPreviewFinalStatus(stopRequested = false),
        )
    }
}
