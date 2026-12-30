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
    fun agentActionAloneNeverSuppressesKeyboard() {
        val gate = AgentKeyboardGate()
        assertFalse(gate.beginAgentAction())
        assertFalse(gate.isSuppressed())
        assertFalse(gate.onRealUserTouch())
        gate.setLocked(true)
        assertTrue(gate.beginAgentAction())
        assertTrue(gate.isSuppressed())
        gate.setLocked(false)
        assertFalse(gate.beginAgentAction())
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun forwardedScrollNeverUnlocksOrRestores() {
        val gate = AgentKeyboardGate()
        gate.setLocked(true)
        assertFalse(gate.onForwardedTouch())
        assertTrue(gate.isLocked())
        assertTrue(gate.isSuppressed())
        assertFalse(gate.onRealUserTouch())
        assertTrue(gate.isSuppressed())
    }

    @Test
    fun realTouchRestoresOnlyOnceAfterSuppression() {
        val gate = AgentKeyboardGate()
        assertFalse(gate.onRealUserTouch())
        assertFalse(gate.onRealUserTouch())
        gate.setLocked(true)
        assertFalse(gate.onRealUserTouch())
        gate.setLocked(false)
        assertFalse(gate.isSuppressed())
        assertTrue(gate.onRealUserTouch())
        assertFalse(gate.onRealUserTouch())
        assertFalse(gate.onRealUserTouch())
    }

    @Test
    fun unlockOpensGateImmediatelyWithoutTouch() {
        val gate = AgentKeyboardGate()
        gate.setLocked(true)
        assertTrue(gate.isSuppressed())
        gate.setLocked(false)
        assertFalse(gate.isLocked())
        assertFalse(gate.isSuppressed())
        assertFalse(gate.beginAgentAction())
    }

    @Test
    fun editableHitCoversRolesShadowDomAndIframe() {
        val js = EditableHit.js(0.5f, 0.5f)
        assertTrue(js.contains("searchbox"))
        assertTrue(js.contains("textbox"))
        assertTrue(js.contains("shadowRoot"))
        assertTrue(js.contains("contentDocument"))
        assertTrue(js.contains("isContentEditable"))
        assertTrue(js.contains("inaccessibleIframe"))
        assertTrue(js.contains("'iframe'"))
    }

    @Test
    fun restoreOnlyForEditableOrInaccessibleIframe() {
        assertTrue(EditableHit.shouldRestore("editable"))
        assertTrue(EditableHit.shouldRestore("iframe"))
        assertFalse(EditableHit.shouldRestore("other"))
        assertFalse(EditableHit.shouldRestore(""))
        assertFalse(EditableHit.shouldRestore("null"))
    }
}
