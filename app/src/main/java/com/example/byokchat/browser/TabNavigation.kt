package com.example.byokchat.browser

enum class SystemBackAction {
    HISTORY_BACK,

    CLOSE_TO_OPENER,

    GO_TO_CHAT,

    BLOCKED_AGENT_DRIVING,

    KEPT_LIVE_TAB,
}

object SystemBackPolicy {
    fun decide(
        canGoBack: Boolean,
        openerExists: Boolean,
        agentDrivingWeb: Boolean,
    ): SystemBackAction = when {
        agentDrivingWeb -> SystemBackAction.BLOCKED_AGENT_DRIVING
        canGoBack -> SystemBackAction.HISTORY_BACK
        openerExists -> SystemBackAction.CLOSE_TO_OPENER
        else -> SystemBackAction.GO_TO_CHAT
    }

    fun bottomBackEnabled(canGoBack: Boolean): Boolean = canGoBack
}

object OpenerPolicy {
    fun validOpener(
        openerTabId: String?,
        selfTabId: String,
        existingTabIds: Set<String>,
    ): String? = openerTabId?.takeIf {
        it.isNotBlank() && it != selfTabId && it in existingTabIds
    }
}

object TabGridPolicy {
    fun viewedAfterClose(
        tabIdsInOrder: List<String>,
        closedId: String,
        preferredId: String? = null,
    ): String? {
        val remaining = tabIdsInOrder.filter { it != closedId }
        if (remaining.isEmpty()) return null
        if (preferredId != null && preferredId in remaining) {
            return preferredId
        }
        val index = tabIdsInOrder.indexOf(closedId)
        return tabIdsInOrder.getOrNull(index + 1)
            ?.takeIf { it in remaining }
            ?: tabIdsInOrder.getOrNull(index - 1)
                ?.takeIf { it in remaining }
            ?: remaining.first()
    }

    fun filterTabs(tabs: List<TabInfo>, query: String): List<TabInfo> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return tabs
        return tabs.filter { tab ->
            q in tab.name.lowercase() ||
                q in tab.title.lowercase() ||
                q in tab.url.lowercase() ||
                q in AddressInput.hostOf(tab.url)
        }
    }
}
