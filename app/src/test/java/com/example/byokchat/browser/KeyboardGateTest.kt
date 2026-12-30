package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardGateTest {
    @Test
    fun onlyAgentTabLocksWhileAgentDrivingOrChecking() {
        assertTrue(
            KeyboardLockPolicy.isLocked(
                BrowserOwnership.AgentDriving, "agent", "agent",
            ),
        )
        assertTrue(
            KeyboardLockPolicy.isLocked(
                BrowserOwnership.CheckingChanges, "agent", "agent",
            ),
        )
        assertFalse(
            KeyboardLockPolicy.isLocked(
                BrowserOwnership.AgentDriving, "normal", "agent",
            ),
        )
        assertFalse(
            KeyboardLockPolicy.isLocked(
                BrowserOwnership.AgentDriving, "other-ai", "agent",
            ),
        )
        assertFalse(
            KeyboardLockPolicy.isLocked(
                BrowserOwnership.AgentDriving, "agent", null,
            ),
        )
    }

    @Test
    fun agentTabUnlocksWhenAgentRestsOrUserDrives() {
        for (ownership in listOf(
            BrowserOwnership.Paused,
            BrowserOwnership.Stopped,
            BrowserOwnership.UserDriving,
        )) {
            assertFalse(
                KeyboardLockPolicy.isLocked(ownership, "agent", "agent"),
            )
        }
    }

    @Test
    fun hideKeyboardOnlyOnLockTransition() {
        val gate = AgentKeyboardGate()
        assertFalse(gate.isSuppressed())
        assertTrue(gate.setLocked(true))
        assertTrue(gate.isSuppressed())
        assertFalse(gate.setLocked(true))
        assertFalse(gate.setLocked(false))
        assertFalse(gate.isSuppressed())
        assertTrue(gate.setLocked(true))
    }

    @Test
    fun suppressionIsExactlyTheAgentDrivingLock() {
        val gate = AgentKeyboardGate()
        assertFalse(gate.isSuppressed())
        gate.setLocked(true)
        assertTrue(gate.isSuppressed())
        gate.setLocked(false)
        assertFalse(gate.isSuppressed())
        gate.setLocked(false)
        assertFalse(gate.isSuppressed())
    }
}
