package com.example.byokchat.browser

object AgentWebSessionPolicy {
    fun isAgentUsingWebOnTab(
        taskActive: Boolean,
        ownership: BrowserOwnership,
        tabId: String?,
        agentTabId: String?,
    ): Boolean =
        taskActive &&
            tabId != null &&
            tabId == agentTabId &&
            (
                ownership == BrowserOwnership.AgentDriving ||
                    ownership == BrowserOwnership.CheckingChanges
                )

    fun isAgentUsingWebOnViewedTab(
        taskActive: Boolean,
        ownership: BrowserOwnership,
        viewedTabId: String?,
        agentTabId: String?,
    ): Boolean = isAgentUsingWebOnTab(
        taskActive = taskActive,
        ownership = ownership,
        tabId = viewedTabId,
        agentTabId = agentTabId,
    )
}
