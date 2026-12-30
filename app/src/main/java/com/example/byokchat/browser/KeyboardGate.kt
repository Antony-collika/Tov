package com.example.byokchat.browser

object KeyboardLockPolicy {
    fun isLocked(
        ownership: BrowserOwnership,
        tabId: String,
        agentTabId: String?,
    ): Boolean =
        tabId == agentTabId && (
            ownership == BrowserOwnership.AgentDriving ||
                ownership == BrowserOwnership.CheckingChanges
            )
}

class AgentKeyboardGate {
    @Volatile
    private var locked: Boolean = false

    @Synchronized
    fun setLocked(value: Boolean): Boolean {
        val transition = value && !locked
        locked = value
        return transition
    }

    fun isLocked(): Boolean = locked

    fun isSuppressed(): Boolean = locked
}
