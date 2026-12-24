package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.PrivacyMode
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
    FILTER_LISTS("Filter lists"),
    USER_FILTERS("User filters"),
    SITES_NORMAL_RULES("Sites using Normal rules"),
    CLEAR_SITE_DATA("Clear site data"),
    SITE_PERMISSIONS("Site permissions"),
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
    AGENT_EFFICIENCY("Agent efficiency"),
    AGENT_ACTION_CHECKER("Action checker"),
    AGENT_LOG("Agent log"),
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
                BrowserSettingsPage.AGENT_EFFICIENCY,
                BrowserSettingsPage.AGENT_ACTION_CHECKER,
                BrowserSettingsPage.AGENT_LOG,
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

    /** Sub-screens under Privacy and security. */
    val privacyPages: List<BrowserSettingsPage> = listOf(
        BrowserSettingsPage.FILTER_LISTS,
        BrowserSettingsPage.SITES_NORMAL_RULES,
        BrowserSettingsPage.CLEAR_SITE_DATA,
        BrowserSettingsPage.SITE_PERMISSIONS,
    )

    /** Where Back goes from [page]: one level up, ROOT closes. */
    fun parentOf(page: BrowserSettingsPage): BrowserSettingsPage = when {
        page in agentPermissionPages ->
            BrowserSettingsPage.AGENT_PERMISSIONS
        page == BrowserSettingsPage.USER_FILTERS ->
            BrowserSettingsPage.FILTER_LISTS
        page in privacyPages -> BrowserSettingsPage.PRIVACY
        else -> BrowserSettingsPage.ROOT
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

    /** One titled group in the merged bottom menu, in display order. */
    data class Group(val title: String, val items: List<String>)

    /**
     * The one merged bottom menu (Duy, 22/12/2026), presented exactly
     * as the approved mockup, in English: frequently used first, then
     * this page, the two per-site toggle cards, AI features, and
     * finally other. The sheet is composed only when opened.
     */
    val groups: List<Group> = listOf(
        Group(
            "FREQUENTLY USED",
            listOf("History", "Bookmarks", "Downloads", "New tab"),
        ),
        // Two rows of four (Duy, 24/12/2026): Add to
        // shortcuts sits right after Bookmark page and pushes
        // the rest along; Open in other browser is gone.
        Group(
            "THIS PAGE",
            listOf(
                "Bookmark page", "Add to shortcuts", "Reload",
                "New incognito tab", "Find in page", "Share link",
                "Copy link", "Record script",
            ),
        ),
        Group(
            "FOR THIS SITE",
            listOf("Desktop site", "Block ads on this site"),
        ),
        Group(
            "AI FEATURES",
            listOf(
                "Select elements", "Screenshot to Main",
                "Screenshot part of the page", "Brief for Main",
            ),
        ),
        Group(
            "OTHER",
            listOf(
                "Copy page log", "Export page log", "Browser settings",
                "Clear browsing data",
            ),
        ),
    )

    val merged: List<String> = groups.flatMap { it.items }

    /**
     * FOR THIS SITE rows: the two toggle cards, plus the Strict
     * exception row under them — only while Strict is on for the
     * whole browser, because in Normal mode the switch would
     * promise a difference that does not exist.
     */
    fun forThisSiteItems(mode: PrivacyMode): List<String> =
        if (mode == PrivacyMode.STRICT) {
            listOf(
                "Desktop site", "Block ads on this site",
                "Strict for this site",
            )
        } else {
            listOf("Desktop site", "Block ads on this site")
        }
}

/**
 * Geometry of the merged-menu sheet, composed only when opened.
 *
 * Its measured footprint includes the bottom-bar height and the
 * navigation-bar inset it sits above when open, so the close slide
 * must travel that whole footprint (plus a small shadow clearance):
 * travelling only the sheet content height leaves its top strip
 * over the bottom bar while it slides away, hiding it.
 */
object BrowserMenuSheet {

    /** Height of the browser bottom bar the open sheet sits above. */
    const val BOTTOM_BAR_DP = 52

    /** Downward offset for [progress] (1 = open, 0 = closed). */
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

    /** The sheet only takes touches while it is open. */
    fun interactive(open: Boolean): Boolean = open

    /**
     * Whether releasing a downward drag dismisses the sheet:
     * dragged past the positional threshold, or flung downward
     * faster than the velocity threshold (px/s) even over a
     * short distance — the standard bottom-sheet rule, so a
     * quick swipe-down closes instead of snapping back.
     */
    fun shouldCloseOnRelease(
        dragYPx: Float,
        velocityYPxPerSec: Float,
        positionalThresholdPx: Float,
        velocityThresholdPxPerSec: Float,
    ): Boolean =
        dragYPx > positionalThresholdPx ||
            velocityYPxPerSec > velocityThresholdPxPerSec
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

    /**
     * Generic phrases while the agent thinks/works off-web, before
     * any tool round or after it has finished completely. Contextual
     * only: they describe thinking, never a concrete action (no
     * cooking/clicking/typing) the agent may not be doing.
     */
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

    /**
     * Generic phrases while the agent is in the browser but not in
     * a tool round. Contextual only: being on the web, thinking —
     * never a concrete page action (clicking/scrolling/typing/
     * zooming/reading) that only a real tool call may claim.
     */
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

    /**
     * Non-tool phrase for [tick]. Only thinking phrases rotate,
     * every [ROTATION_MS], and only outside a tool round: sleeping
     * is one fixed phrase per idle stretch (owned by
     * AgentActivityStatus), and a tool phrase is held across the
     * whole round instead of anything from here.
     */
    fun wordAt(mode: AgentStatusMode, tick: Int): String = when (mode) {
        AgentStatusMode.SLEEPING -> sleepingWords.first()
        AgentStatusMode.WORKING -> workingWords.floorMod(tick, workingWords.size)
        AgentStatusMode.WORKING_WEB -> webWords.floorMod(tick, webWords.size)
        AgentStatusMode.PAUSING -> "I'm pausing ⏸️"
    }

    /** Generic phrases rotate every 4 seconds (Duy, 22/12/2026). */
    const val ROTATION_MS = 4000L

    /** Shared rotation bucket, so chat and browser agree on the word. */
    fun tickAt(nowMs: Long): Int = (nowMs / ROTATION_MS).toInt()

    private fun List<String>.floorMod(tick: Int, size: Int): String =
        this[((tick % size) + size) % size]
}

// --------------------------------------------------- pull to reload

/**
 * Pull-to-reload in the web area (Duy, 24/12/2026). Locked
 * only while the AI is actually browsing (driving the web,
 * including the hand-back check); a With AI tab while the AI
 * rests, and the page while the user has taken over, both
 * pull normally. Swiping down from the top bar is a
 * different gesture on a different surface (tab grid) and
 * never reaches this policy.
 */
object PullToReloadPolicy {

    /** Pull distance (dp) that arms a reload on release. */
    const val THRESHOLD_DP = 72f

    fun enabled(ownership: BrowserOwnership): Boolean =
        ownership != BrowserOwnership.AgentDriving &&
            ownership != BrowserOwnership.CheckingChanges

    /**
     * Whether releasing the pull reloads: armed distance,
     * started at the very top of the page, the page never
     * scrolled during the pull, mostly vertical, and not
     * already loading.
     */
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
