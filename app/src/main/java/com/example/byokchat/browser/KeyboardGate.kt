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

    @Volatile
    private var agentActionActive: Boolean = false

    @Synchronized
    fun setLocked(value: Boolean): Boolean {
        val wasSuppressed = isSuppressed()
        locked = value
        if (!value) agentActionActive = false
        return value && !wasSuppressed
    }

    @Synchronized
    fun beginAgentAction(): Boolean {
        val wasSuppressed = isSuppressed()
        agentActionActive = true
        return !wasSuppressed
    }

    fun isLocked(): Boolean = locked

    fun isSuppressed(): Boolean = locked || agentActionActive

    @Synchronized
    fun onRealUserTouch(): Boolean {
        if (locked) return false
        agentActionActive = false
        return true
    }

    fun onForwardedTouch(): Boolean = false
}

object EditableHit {
    fun js(fx: Float, fy: Float): String =
        JsAssets.fill(
            "js/editable-hit.js",
            "fx" to (fx).toString(),
            "fy" to (fy).toString(),
        ).trimIndent()
}
