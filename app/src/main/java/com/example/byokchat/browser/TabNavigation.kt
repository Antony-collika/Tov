package com.example.byokchat.browser

/**
 * Tab navigation rules (Duy, 24/12/2026): a tab opened from
 * another tab remembers its opener. System Back walks the
 * tab's own history first; at the start of history a child
 * tab closes and returns to its opener, while a root tab
 * leaves the browser for Chat with the tab left untouched.
 * The bottom-bar Back button is different: history only.
 * Agent back never uses these rules.
 */

enum class SystemBackAction {
    /** Step back inside the viewed tab's own history. */
    HISTORY_BACK,

    /** No history left: close the child tab, show its opener. */
    CLOSE_TO_OPENER,

    /** Root tab, no history: go to Chat, tab stays as it is. */
    GO_TO_CHAT,

    /** The agent is driving the web; Back must not interfere. */
    BLOCKED_AGENT_DRIVING,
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

    /** Bottom-bar Back: history only, dimmed at the start. */
    fun bottomBackEnabled(canGoBack: Boolean): Boolean = canGoBack
}

object OpenerPolicy {
    /**
     * The opener id worth keeping: a different tab that still
     * exists. Dangling ids (opener closed, blank opener dropped
     * on restore, incognito opener never persisted) become
     * null, which makes the tab a root tab.
     */
    fun validOpener(
        openerTabId: String?,
        selfTabId: String,
        existingTabIds: Set<String>,
    ): String? = openerTabId?.takeIf {
        it.isNotBlank() && it != selfTabId && it in existingTabIds
    }
}

object TabGridPolicy {
    /**
     * Which tab becomes viewed after [closedId] closes, when
     * the close happens from the tab grid (the grid itself
     * stays open): the preferred tab (the opener on a
     * Back-close) when it survives, else the next tab, else
     * the previous, else the first remaining. Null when no
     * tab remains (the caller creates a fresh root tab).
     */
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

    /** "Search your tabs": title, host or URL contains the query. */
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
