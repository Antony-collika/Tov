package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.SitePermissionEntry
import com.example.byokchat.browser.SitePermissionKind
import kotlin.math.abs

enum class BrowserSettingsPage(val title: String) {
    ROOT("Browser settings"),
    SEARCH_ENGINE("Search engine"),
    PRIVACY("Privacy and security"),
    FILTER_LISTS("Filter lists"),
    USER_FILTERS("User filters"),
    SITES_NORMAL_RULES("Sites using Normal rules"),
    CLEAR_SITE_DATA("Clear site data"),
    SITE_PERMISSIONS("Site permissions"),
    PASSWORDS("Passwords"),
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
    AGENT_UPLOAD_SITES("Sites the agent may upload to"),
    AGENT_FIELD_RULES("Field filling rules"),
    AGENT_SENSITIVE_ACTIONS("Sensitive actions"),
    AGENT_DOWNLOADS("Agent downloads"),
    SAVED_SCRIPTS("Saved scripts"),
    TYPING("Typing"),
    AGENT_EFFICIENCY("Agent efficiency"),
    AGENT_ACTION_CHECKER("Action checker"),
    AGENT_LOG("Agent log"),
}

data class BrowserSettingsGroup(
    val title: String,
    val pages: List<BrowserSettingsPage>,
)

object BrowserSettingsHierarchy {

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
                BrowserSettingsPage.TYPING,
                BrowserSettingsPage.AGENT_EFFICIENCY,
                BrowserSettingsPage.AGENT_LOG,
            ),
        ),
    )

    val agentPermissionPages: List<BrowserSettingsPage> = listOf(
        BrowserSettingsPage.AGENT_USE_SITES,
        BrowserSettingsPage.AGENT_FILL_SITES,
        BrowserSettingsPage.AGENT_SEND_SITES,
        BrowserSettingsPage.AGENT_DOWNLOAD_SITES,
        BrowserSettingsPage.AGENT_UPLOAD_SITES,
        BrowserSettingsPage.AGENT_FIELD_RULES,
        BrowserSettingsPage.AGENT_SENSITIVE_ACTIONS,
        BrowserSettingsPage.SAVED_SCRIPTS,
        BrowserSettingsPage.AGENT_ACTION_CHECKER,
    )

    val privacyPages: List<BrowserSettingsPage> = listOf(
        BrowserSettingsPage.PASSWORDS,
        BrowserSettingsPage.FILTER_LISTS,
        BrowserSettingsPage.SITES_NORMAL_RULES,
        BrowserSettingsPage.CLEAR_SITE_DATA,
        BrowserSettingsPage.SITE_PERMISSIONS,
    )

    fun parentOf(page: BrowserSettingsPage): BrowserSettingsPage = when {
        page in agentPermissionPages ->
            BrowserSettingsPage.AGENT_PERMISSIONS
        page == BrowserSettingsPage.USER_FILTERS ->
            BrowserSettingsPage.FILTER_LISTS
        page in privacyPages -> BrowserSettingsPage.PRIVACY
        else -> BrowserSettingsPage.ROOT
    }
}

fun sitePermissionsByKind(
    entries: List<SitePermissionEntry>,
): List<Pair<SitePermissionKind, List<SitePermissionEntry>>> =
    SitePermissionKind.entries.mapNotNull { kind ->
        val ofKind = entries.filter { it.kind == kind }
            .sortedWith(compareBy({ it.host }, { it.profile }))
        if (ofKind.isEmpty()) null else kind to ofKind
    }

object BrowserMenuSheet {

    const val BOTTOM_BAR_DP = 52

    fun offsetPx(
        progress: Float,
        footprintPx: Int,
        dragYPx: Float = 0f,
        clearancePx: Int = 0,
    ): Int {
        val travel = footprintPx + clearancePx
        val closed = (1f - progress.coerceIn(0f, 1f)) * travel
        return (closed + dragYPx).toInt().coerceAtLeast(0)
    }

    fun interactive(open: Boolean): Boolean = open

    fun shouldCloseOnRelease(
        dragYPx: Float,
        velocityYPxPerSec: Float,
        positionalThresholdPx: Float,
        velocityThresholdPxPerSec: Float,
    ): Boolean =
        dragYPx > positionalThresholdPx ||
            velocityYPxPerSec > velocityThresholdPxPerSec
}

enum class BrowserSwipe { LEFT, RIGHT, DOWN, UP }

object BrowserGestures {

    const val THRESHOLD_DP = 56f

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

enum class AgentStatusMode {
    SLEEPING,

    WORKING,

    WORKING_WEB,

    PAUSING,
}

object AgentStatus {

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

    fun stopVisible(mode: AgentStatusMode): Boolean =
        mode == AgentStatusMode.WORKING || mode == AgentStatusMode.WORKING_WEB

    val sleepingWords: List<String> = listOf(
        "I'm sleeping 😴",
        "I'm recharging 🔋",
        "I'm snoozing 💤",
        "I'm napping 🌙",
    )

    val workingWords: List<String> = listOf(
        "I'm thinking 🤔",
        "I'm pondering 🧠",
        "I'm puzzling 🧩",
        "I'm considering ⚖️",
        "I'm reflecting 🪞",
        "I'm mulling 💭",
        "I'm reasoning 🧮",
        "I'm wondering 🌈",
        "I'm contemplating 🌙",
        "I'm deliberating 🎯",
        "I'm brainstorming 💡",
        "I'm untangling 🧶",
        "I'm imagining ✨",
        "I'm focusing 🔭",
        "I'm weighing ⚖️",
        "I'm connecting 🔗",
        "I'm sorting 🗂️",
        "I'm piecing 🧩",
        "I'm making sense 🧭",
        "I'm thinking it over 🤔",
        "I'm looking at it 👀",
        "I'm taking it in 🌿",
        "I'm getting oriented 🗺️",
        "I'm working it out 🛠️",
    )

    val webWords: List<String> = listOf(
        "I'm browsing 🌐",
        "I'm exploring 🧭",
        "I'm wandering 🚶",
        "I'm looking around 👀",
        "I'm taking it in 🌿",
        "I'm getting oriented 🗺️",
        "I'm thinking 🤔",
        "I'm pondering 🧠",
        "I'm considering ⚖️",
        "I'm reflecting 🪞",
        "I'm mulling 💭",
        "I'm wondering 🌈",
        "I'm connecting 🔗",
        "I'm piecing 🧩",
        "I'm making sense 🧭",
        "I'm weighing ⚖️",
        "I'm sorting 🗂️",
        "I'm focusing 🔭",
        "I'm untangling 🧶",
        "I'm brainstorming 💡",
        "I'm deliberating 🎯",
        "I'm contemplating 🌙",
        "I'm thinking it over 🤔",
        "I'm working it out 🛠️",
    )

    fun wordAt(mode: AgentStatusMode, tick: Int): String = when (mode) {
        AgentStatusMode.SLEEPING -> sleepingWords.first()
        AgentStatusMode.WORKING -> workingWords.floorMod(tick, workingWords.size)
        AgentStatusMode.WORKING_WEB -> webWords.floorMod(tick, webWords.size)
        AgentStatusMode.PAUSING -> "I'm pausing ⏸️"
    }

    const val ROTATION_MS = 4000L

    fun tickAt(nowMs: Long): Int = (nowMs / ROTATION_MS).toInt()

    private fun List<String>.floorMod(tick: Int, size: Int): String =
        this[((tick % size) + size) % size]
}

object PullToReloadPolicy {

    const val THRESHOLD_DP = 72f

    fun enabled(ownership: BrowserOwnership): Boolean =
        ownership != BrowserOwnership.AgentDriving &&
            ownership != BrowserOwnership.CheckingChanges

    fun shouldReload(
        pullDyPx: Float,
        pullDxPx: Float,
        thresholdPx: Float,
        startedAtTop: Boolean,
        pageScrolledDuringPull: Boolean,
        loading: Boolean,
    ): Boolean =
        startedAtTop && !pageScrolledDuringPull && !loading &&
            pullDyPx >= thresholdPx &&
            abs(pullDxPx) < pullDyPx * 0.6f
}
