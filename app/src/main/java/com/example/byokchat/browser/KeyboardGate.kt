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
    private var restorePending: Boolean = false

    @Synchronized
    fun setLocked(value: Boolean): Boolean {
        if (value == locked) return false
        locked = value
        if (value) restorePending = true
        return value
    }

    fun beginAgentAction(): Boolean = locked

    fun isLocked(): Boolean = locked

    fun isSuppressed(): Boolean = locked

    @Synchronized
    fun onRealUserTouch(): Boolean {
        if (locked || !restorePending) return false
        restorePending = false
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

    fun shouldRestore(result: String): Boolean =
        result == "editable" || result == "iframe"
}
