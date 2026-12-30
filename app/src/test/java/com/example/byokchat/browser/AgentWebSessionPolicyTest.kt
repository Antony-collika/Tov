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
