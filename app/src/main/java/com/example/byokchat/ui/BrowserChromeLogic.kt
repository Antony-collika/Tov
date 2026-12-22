package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.SitePermissionEntry
import com.example.byokchat.browser.SitePermissionKind
import kotlin.math.abs

/**
 * Pure logic for the browser chrome rework (Duy, 22/12/2026):
 * settings hierarchy, the merged bottom menu, swipe gestures and
 * the three-mode agent status strip. Kept Android-free so every
 * rule is unit-tested; BrowserScreen only renders these decisions.
 */

// ---------------------------------------------------------- settings

/** Every Browser settings screen. ROOT is the grouped list itself. */
enum class BrowserSettingsPage(val title: String) {
    ROOT("Browser settings"),
    SEARCH_ENGINE("Search engine"),
    PRIVACY("Privacy and security"),
    MEDIA("Media"),
    DOWNLOADS("Downloads"),
    HOMEPAGE("Homepage"),
    TABS("Tabs"),
    DISPLAY("Display & accessibility"),
    USER_AGENT("User agent"),
    AGENT_PERMISSIONS("Agent access & permissions"),
    AGENT_USE_SITES("Sites the agent may use"),
    AGENT_FILL_SITES("Sites the agent may fill"),
    AGENT_SEND_SITES("Sites the agent may send or submit on"),
    AGENT_DOWNLOAD_SITES("Sites the agent may download from"),
    AGENT_DOWNLOADS("Agent downloads"),
    SAVED_SCRIPTS("Saved scripts"),
    TYPING("Typing"),
}

/** One titled group on the settings root screen, in display order. */
data class BrowserSettingsGroup(
    val title: String,
    val pages: List<BrowserSettingsPage>,
)

object BrowserSettingsHierarchy {

    /**
     * Basics / Advanced / Agent (Duy, 22/12/2026). There is no
     * Diagnostics group or item: Browser log and Typing log were
     * removed from the app entirely. The agent download folder is
     * one single setting shown in both DOWNLOADS and
     * AGENT_DOWNLOADS; both rows read/write the same stored folder.
     */
    val groups: List<BrowserSettingsGroup> = listOf(
        BrowserSettingsGroup(
            "Basics",
            listOf(
                BrowserSettingsPage.SEARCH_ENGINE,
                BrowserSettingsPage.PRIVACY,
                BrowserSettingsPage.MEDIA,
                BrowserSettingsPage.DOWNLOADS,
            ),
        ),
        BrowserSettingsGroup(
            "Advanced",
            listOf(
                BrowserSettingsPage.HOMEPAGE,
                BrowserSettingsPage.TABS,
                BrowserSettingsPage.DISPLAY,
                BrowserSettingsPage.USER_AGENT,
            ),
        ),
        BrowserSettingsGroup(
            "Agent",
            listOf(
                BrowserSettingsPage.AGENT_PERMISSIONS,
                BrowserSettingsPage.AGENT_DOWNLOADS,
                BrowserSettingsPage.SAVED_SCRIPTS,
                BrowserSettingsPage.TYPING,
            ),
        ),
    )

    /** The four per-list screens under Agent access & permissions. */
    val agentPermissionPages: List<BrowserSettingsPage> = listOf(
        BrowserSettingsPage.AGENT_USE_SITES,
        BrowserSettingsPage.AGENT_FILL_SITES,
        BrowserSettingsPage.AGENT_SEND_SITES,
        BrowserSettingsPage.AGENT_DOWNLOAD_SITES,
    )

    /** Where Back goes from [page]: one level up, ROOT closes. */
    fun parentOf(page: BrowserSettingsPage): BrowserSettingsPage =
        if (page in agentPermissionPages) {
            BrowserSettingsPage.AGENT_PERMISSIONS
        } else {
            BrowserSettingsPage.ROOT
        }
}

/**
 * Site permissions grouped by kind for the Privacy screen, so each
 * saved decision can be revoked on its own (not only Clear all).
 * Kinds keep enum order; entries sort by host, then profile.
 */
fun sitePermissionsByKind(
    entries: List<SitePermissionEntry>,
): List<Pair<SitePermissionKind, List<SitePermissionEntry>>> =
    SitePermissionKind.entries.mapNotNull { kind ->
        val ofKind = entries.filter { it.kind == kind }
            .sortedWith(compareBy({ it.host }, { it.profile }))
        if (ofKind.isEmpty()) null else kind to ofKind
    }

// ------------------------------------------------------ merged menu

object BrowserMenuItems {

    /**
     * The one merged bottom menu (Duy, 22/12/2026): the old top
     * overflow and the old bottom AI-features sheet in a single
     * grid. First row History / Bookmarks / Downloads / New tab,
     * then current-page functions, the two per-site toggles, the
     * AI features, and finally page log / settings / clear data.
     * Back, Forward and Reload are not repeated here: they stay on
     * the bottom bar and the top bar (refresh icon).
     */
    val merged: List<String> = listOf(
        // First row.
        "History", "Bookmarks", "Downloads", "New tab",
        // Current page.
        "New incognito tab", "Bookmark this page", "Share link",
        "Copy link", "Open in other browser", "Find in page",
        "Record script", "Reload",
        // Per-site toggles.
        "Desktop site", "Block ads on this site",
        // AI features.
        "Select elements", "Screenshot to Main",
        "Screenshot part of page", "Brief for Main",
        // Finally.
        "Copy page log", "Export page log", "Browser settings",
        "Clear browsing data",
    )
}

// ---------------------------------------------------------- gestures

enum class BrowserSwipe { LEFT, RIGHT, DOWN, UP }

object BrowserGestures {

    /** A swipe must travel at least this far (dp) to count. */
    const val THRESHOLD_DP = 56f

    /**
     * Classify a drag by its total travel. The dominant axis must
     * win clearly (1.5x), so a mostly-vertical scroll starting on
     * the top bar never flips tabs and a diagonal drift fires
     * nothing. Null = not a swipe (a tap, or too ambiguous).
     */
    fun classify(dxPx: Float, dyPx: Float, thresholdPx: Float): BrowserSwipe? {
        val ax = abs(dxPx)
        val ay = abs(dyPx)
        if (ax < thresholdPx && ay < thresholdPx) return null
        return when {
            ax >= thresholdPx && ax > ay * 1.5f ->
                if (dxPx < 0) BrowserSwipe.LEFT else BrowserSwipe.RIGHT
            ay >= thresholdPx && ay > ax * 1.5f ->
                if (dyPx > 0) BrowserSwipe.DOWN else BrowserSwipe.UP
            else -> null
        }
    }

    /**
     * The tab a top-bar swipe lands on: LEFT = next, RIGHT =
     * previous, clamped at both ends (no wrap-around). Null when
     * there is nowhere to go.
     */
    fun adjacentTabId(
        tabIds: List<String>,
        activeId: String?,
        swipe: BrowserSwipe,
    ): String? {
        val index = tabIds.indexOf(activeId)
        if (index < 0) return null
        val target = when (swipe) {
            BrowserSwipe.LEFT -> index + 1
            BrowserSwipe.RIGHT -> index - 1
            else -> return null
        }
        return tabIds.getOrNull(target)
    }
}

// ------------------------------------------------------ agent status

/** The three agent states the status strip shows (Duy, 22/12/2026). */
enum class AgentStatusMode {
    /** User driving / agent idle: sleeping words, no Stop. */
    SLEEPING,

    /** Agent run active, no web tool yet: playful words + Stop. */
    WORKING,

    /** Agent working with the web: web words + Stop + Take over. */
    WORKING_WEB,

    /** User took over mid-task: pausing + Hand back. */
    PAUSING,
}

object AgentStatus {

    /**
     * Derive the strip mode from run state, not just web state:
     * any active agent run counts, even before its first web tool.
     * [agentRunActive] is Main generating or a sub running;
     * [taskActive] is the browser task (set by the first web tool).
     */
    fun mode(
        agentRunActive: Boolean,
        taskActive: Boolean,
        ownership: BrowserOwnership,
        takeoverActive: Boolean,
    ): AgentStatusMode = when {
        taskActive && takeoverActive &&
            (ownership == BrowserOwnership.UserDriving ||
                ownership == BrowserOwnership.Paused) ->
            AgentStatusMode.PAUSING
        ownership == BrowserOwnership.AgentDriving ||
            ownership == BrowserOwnership.CheckingChanges ->
            AgentStatusMode.WORKING_WEB
        agentRunActive && taskActive -> AgentStatusMode.WORKING_WEB
        agentRunActive -> AgentStatusMode.WORKING
        else -> AgentStatusMode.SLEEPING
    }

    /** Stop shows exactly while the agent is working (web or not). */
    fun stopVisible(mode: AgentStatusMode): Boolean =
        mode == AgentStatusMode.WORKING || mode == AgentStatusMode.WORKING_WEB

    val sleepingWords: List<String> = listOf(
        "I'm sleeping 😴",
        "I'm recharging 🔋",
        "I'm snoozing 💤",
        "I'm napping 🌙",
    )

    /** Playful verb-ing words while the agent works off-web. */
    val workingWords: List<String> = listOf(
        "I'm thinking 🤔",
        "I'm pondering 🧠",
        "I'm cooking 🍳",
        "I'm brewing ☕",
        "I'm tinkering 🔧",
        "I'm puzzling 🧩",
        "I'm scribbling ✏️",
        "I'm juggling 🤹",
        "I'm digging ⛏️",
        "I'm crunching 🔢",
        "I'm daydreaming 💭",
        "I'm plotting 🗺️",
        "I'm humming 🎵",
        "I'm stretching 🙆",
        "I'm warming up 🔥",
        "I'm assembling 🧱",
        "I'm sorting 🗂️",
        "I'm weighing ⚖️",
        "I'm sketching 🎨",
        "I'm polishing ✨",
        "I'm untangling 🧶",
        "I'm counting 🧮",
        "I'm imagining 🌈",
        "I'm focusing 🎯",
    )

    /** Web-flavoured verb-ing words while the agent browses. */
    val webWords: List<String> = listOf(
        "I'm browsing 🌐",
        "I'm surfing 🏄",
        "I'm exploring 🧭",
        "I'm scrolling 📜",
        "I'm clicking 🖱️",
        "I'm reading 📖",
        "I'm searching 🔍",
        "I'm peeking 👀",
        "I'm wandering 🚶",
        "I'm hunting 🏹",
        "I'm scanning 📡",
        "I'm hopping 🐸",
        "I'm diving 🤿",
        "I'm navigating 🗺️",
        "I'm checking ✅",
        "I'm loading ⏳",
        "I'm gathering 🧺",
        "I'm following 👣",
        "I'm opening 🚪",
        "I'm comparing 🔀",
        "I'm zooming 🔎",
        "I'm tapping 👆",
        "I'm typing ⌨️",
        "I'm watching 🎬",
    )

    /** The word for [tick]; ticks advance on a timer in the UI. */
    fun wordAt(mode: AgentStatusMode, tick: Int): String = when (mode) {
        AgentStatusMode.SLEEPING -> sleepingWords.floorMod(tick, sleepingWords.size)
        AgentStatusMode.WORKING -> workingWords.floorMod(tick, workingWords.size)
        AgentStatusMode.WORKING_WEB -> webWords.floorMod(tick, webWords.size)
        AgentStatusMode.PAUSING -> "I'm pausing ⏸️"
    }

    private fun List<String>.floorMod(tick: Int, size: Int): String =
        this[((tick % size) + size) % size]
}
