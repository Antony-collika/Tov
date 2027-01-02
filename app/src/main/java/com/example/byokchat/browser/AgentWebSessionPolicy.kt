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

    fun shouldRequestUserKeyboardFocus(
        agentTouchActive: Boolean,
        touchLocked: Boolean,
        actionDown: Boolean,
        shown: Boolean,
        hasAndroidFocus: Boolean,
    ): Boolean =
        !agentTouchActive && !touchLocked && actionDown && shown &&
            !hasAndroidFocus

    fun shouldAllowKeyboardFocus(
        touchLocked: Boolean,
        parkedForPlayback: Boolean,
        previewHosted: Boolean = false,
        previewInteractive: Boolean = false,
    ): Boolean = !touchLocked && !parkedForPlayback &&
        (!previewHosted || previewInteractive)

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
