package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserGlobeIconTest {
    @Test
    fun idleWhenNoTask() {
        assertEquals(
            BrowserGlobeState.IDLE,
            browserGlobeState(false, BrowserOwnership.Paused, false, null, 10_000),
        )
    }

    @Test
    fun browsingOnlyWhileAgentDrives() {
        assertEquals(
            BrowserGlobeState.BROWSING,
            browserGlobeState(true, BrowserOwnership.AgentDriving, false, null, 10_000),
        )
        assertEquals(
            BrowserGlobeState.IDLE,
            browserGlobeState(true, BrowserOwnership.UserDriving, false, null, 10_000),
        )
    }

    @Test
    fun waitingWinsOverBrowsing() {
        assertEquals(
            BrowserGlobeState.WAITING,
            browserGlobeState(true, BrowserOwnership.AgentDriving, true, null, 10_000),
        )
    }

    @Test
    fun doneOnlyBrieflyAfterNormalFinish() {
        assertEquals(
            BrowserGlobeState.DONE,
            browserGlobeState(false, BrowserOwnership.Paused, false, 9_000, 10_000),
        )
        assertEquals(
            BrowserGlobeState.IDLE,
            browserGlobeState(false, BrowserOwnership.Paused, false, 1_000, 10_000),
        )
    }
}
