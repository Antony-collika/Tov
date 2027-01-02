package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentWebSessionPolicyTest {
    @Test
    fun liveSessionLocksOnlyExactViewedAgentTab() {
        assertTrue(
            AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                taskActive = true,
                ownership = BrowserOwnership.AgentDriving,
                viewedTabId = "agent",
                agentTabId = "agent",
            ),
        )
        assertTrue(
            AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                taskActive = true,
                ownership = BrowserOwnership.CheckingChanges,
                viewedTabId = "agent",
                agentTabId = "agent",
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                taskActive = true,
                ownership = BrowserOwnership.AgentDriving,
                viewedTabId = "normal",
                agentTabId = "agent",
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                taskActive = true,
                ownership = BrowserOwnership.AgentDriving,
                viewedTabId = "other-ai",
                agentTabId = "agent",
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                taskActive = true,
                ownership = BrowserOwnership.AgentDriving,
                viewedTabId = "agent",
                agentTabId = null,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                taskActive = true,
                ownership = BrowserOwnership.AgentDriving,
                viewedTabId = null,
                agentTabId = "agent",
            ),
        )
    }

    @Test
    fun noLiveTaskUnlocksDespiteStaleOwnership() {
        for (ownership in listOf(
            BrowserOwnership.AgentDriving,
            BrowserOwnership.CheckingChanges,
        )) {
            assertFalse(
                AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                    taskActive = false,
                    ownership = ownership,
                    viewedTabId = "agent",
                    agentTabId = "agent",
                ),
            )
        }
    }

    @Test
    fun userTouchRequestsAndroidFocusOnlyOutsideAgentSession() {
        assertTrue(
            AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
                agentTouchActive = false,
                touchLocked = false,
                actionDown = true,
                shown = true,
                hasAndroidFocus = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
                agentTouchActive = false,
                touchLocked = true,
                actionDown = true,
                shown = true,
                hasAndroidFocus = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
                agentTouchActive = true,
                touchLocked = false,
                actionDown = true,
                shown = true,
                hasAndroidFocus = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
                agentTouchActive = false,
                touchLocked = false,
                actionDown = false,
                shown = true,
                hasAndroidFocus = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
                agentTouchActive = false,
                touchLocked = false,
                actionDown = true,
                shown = false,
                hasAndroidFocus = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
                agentTouchActive = false,
                touchLocked = false,
                actionDown = true,
                shown = true,
                hasAndroidFocus = true,
            ),
        )
    }

    @Test
    fun keyboardFocusAllowedOnlyWhenUnlockedAndNotParked() {
        assertTrue(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = false,
                parkedForPlayback = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = true,
                parkedForPlayback = false,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = false,
                parkedForPlayback = true,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = true,
                parkedForPlayback = true,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = false,
                parkedForPlayback = false,
                previewHosted = true,
            ),
        )
        assertTrue(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = false,
                parkedForPlayback = false,
                previewHosted = true,
                previewInteractive = true,
            ),
        )
        assertFalse(
            AgentWebSessionPolicy.shouldAllowKeyboardFocus(
                touchLocked = true,
                parkedForPlayback = false,
                previewHosted = true,
                previewInteractive = true,
            ),
        )
    }

    @Test
    fun agentTabUnlocksWhenPausedStoppedOrUserDriving() {
        for (ownership in listOf(
            BrowserOwnership.Paused,
            BrowserOwnership.Stopped,
            BrowserOwnership.UserDriving,
        )) {
            assertFalse(
                AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                    taskActive = true,
                    ownership = ownership,
                    viewedTabId = "agent",
                    agentTabId = "agent",
                ),
            )
        }
    }
}
