package com.example.byokchat.browser

import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.tools.LoginFieldInfo
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.tools.RefMap
import com.example.byokchat.tools.SnapshotLongBlock
import kotlinx.coroutines.CompletableDeferred


const val TAKEOVER_SECONDS = 600

const val CONSOLE_FLUSH_DELAY_MS = 1_000L

const val APPROVAL_TIMEOUT_MS = 10 * 60 * 1000L

const val ACTION_TIMEOUT_MS = 30_000L

const val MAX_UPLOAD_BYTES = 25L * 1024 * 1024

const val MAX_SCRIPT_CONTINUATIONS = 10

const val SETTLE_TIMEOUT_MS = 10_000L
const val SETTLE_QUIET_MS = 600L
const val SETTLE_POLL_MS = 150L

const val SETTLE_LOADED_ACCEPT_MS = 3_000L

const val SETTLE_UNKNOWN_MS = 2_000L

const val SCAN_TIMEOUT_MS = 5_000L

const val STOPPED_MESSAGE: String =
    "The user stopped this browsing task, so page actions are refused for the " +
        "rest of this run. Only the user can reopen the session, or a new task " +
        "can start one. Do not retry; report that the task was stopped and finish."

const val POPUP_WATCH_MS = 60_000L

const val STATE_CAPTURE_MIN_INTERVAL_MS = 5_000L
const val POPUP_WATCH_POLL_MS = 2_000L

const val OVERLAY_HIDE_SETTLE_MS = 90L

data class TakeoverPause(
    val runKey: String?,
    val startedAtMs: Long = System.currentTimeMillis(),
    val manualLogin: Boolean = false,
    val tabId: String? = null,
    val agentName: String? = null,
)

enum class BrowserOwnership {
    AgentDriving,
    UserDriving,
    Paused,
    CheckingChanges,
    Stopped,
}

enum class LoginResolution { Filled, Skipped, Manual }

data class TabInfo(
    val id: String,
    val url: String,
    val title: String,
    val isActive: Boolean,
    val mode: TabMode = TabMode.USER,
    val loading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val error: String? = null,
    val desktopSite: Boolean = false,
    val isAgentActive: Boolean = false,
    val discarded: Boolean = false,
    val openerTabId: String? = null,
    val name: String = title.ifBlank { AddressInput.hostOf(url).ifBlank { "New tab" } },
)

enum class ApprovalPresentation {
    STEP,
    THIS_TURN,
    ONCE,
    PAYMENT,
    DELETION,
    TRANSFER,
    UPLOAD,
    DOWNLOAD,
    FILL,
}

data class SensitiveApprovalRequest(
    val actionLabel: String,
    val detail: String = "",
    val result: CompletableDeferred<ApprovalOutcome> = CompletableDeferred(),
    val host: String? = null,
    val allowLabel: String = "Allow",
    val alwaysAskLabel: String? = null,
    val presentation: ApprovalPresentation =
        ApprovalPresentation.STEP,
    val thisTurnActions: List<SiteAction> = emptyList(),
    @Volatile var alwaysAsk: Boolean = false,
)

data class BrowserWaiting(
    val message: String,
    val conversationId: String?,
    val canStopBrowserTask: Boolean = false,
)

enum class LiveTabTakeawayKind { CLOSE_TAB, CHANGE_MODE }

data class LiveTabTakeawayAsk(
    val tabId: String,
    val kind: LiveTabTakeawayKind,
    val agentName: String,
    val sessionTitle: String?,
    val turnNo: Int,
    val result: CompletableDeferred<Boolean> = CompletableDeferred(),
)

data class PopupBlockedCard(
    val host: String,
    val url: String,
    val mode: TabMode,
    val sourceHost: String = host,
    val at: Long = System.currentTimeMillis(),
    val tabId: String? = null,
    val loading: Boolean = false,
    val waitingForeground: Boolean = false,
    val openerTabId: String? = null,
)

data class BrowserNotice(
    val message: String,
    val at: Long = System.currentTimeMillis(),
    val actionLabel: String? = null,
    val tabId: String? = null,
    val downloadId: String? = null,
    val openUrl: String? = null,
    val openTabId: String? = null,
    val openMode: TabMode? = null,
    val openerTabId: String? = null,
)

data class BrowserSnapshot(
    val url: String,
    val title: String,
    val snapshotText: String,
    val changed: Boolean,
    val error: String?,
    val tabs: List<TabInfo>,
    val stateLine: String = "",
    val note: String? = null,
    val tabId: String? = null,
    val effect: BrowserEffect = if (error == null) BrowserEffect.READ else BrowserEffect.REFUSED,
    val presentation: BrowserPresentation = BrowserPresentation.DETACHED,
    val includeTabs: Boolean = false,
    val longBlocks: List<SnapshotLongBlock> = emptyList(),
    val needsLoginDetails: Boolean = false,
) {
    val ok: Boolean get() = error == null
}

data class ScriptApprovalRequest(
    val explanation: String,
    val verdictClean: Boolean,
    val reason: String?,
    val code: String,
    val detail: String = "",
    val result: CompletableDeferred<ApprovalOutcome> = CompletableDeferred(),
)

data class SiteApprovalRequest(
    val host: String,
    val initialDurationDays: Int =
        SitePermissionProfiles.DEFAULT_DURATION_DAYS,
    val expired: Boolean = false,
    val redirectSourceHost: String? = null,
    val result: CompletableDeferred<SiteModeChoice?> =
        CompletableDeferred(),
)

data class AgentWebOnboardingChoice(
    val durationDays: Int,
)

data class AgentWebOnboardingRequest(
    val initialDurationDays: Int =
        SitePermissionProfiles.DEFAULT_DURATION_DAYS,
    val result: CompletableDeferred<AgentWebOnboardingChoice?> =
        CompletableDeferred(),
)

data class LoginPermissionOfferRequest(
    val host: String,
    val currentProfile: SitePermissionProfile?,
    val result: CompletableDeferred<SiteModeChoice?> =
        CompletableDeferred(),
)

data class HandbackState(
    val urlBefore: String,
    val urlAfter: String,
    val titleBefore: String,
    val titleAfter: String,
    val samePage: Boolean,
    val loginDetected: Boolean,
    val resumedStepIndex: Int,
    val summary: String,
)

fun maskUsername(username: String): String {
    val at = username.indexOf('@')
    return when {
        at > 0 -> username.take(1) + "***@" + username.substring(at + 1)
        username.isNotEmpty() -> username.take(1) + "***"
        else -> "***"
    }
}

internal class TabState(val id: String, var mode: TabMode = TabMode.USER) {
    var ownerConversationId: String? = null
    var url: String = ""
    var title: String = ""
    var loading: Boolean = false
    var progress: Int = 0
    var error: String? = null
    var canGoBack: Boolean = false
    var canGoForward: Boolean = false
    var desktopSite: Boolean = false
    var lastUsedAt: Long = System.currentTimeMillis()
    var pendingRestoreUrl: String? = null
    var discarded: Boolean = false
    var savedState: SavedTabState? = null
    var stateCaptureInFlight: Boolean = false
    var lastStateCaptureAt: Long = 0L
    var cachedEncodedFor: ByteArray? = null
    var cachedEncodedState: String? = null

    fun encodedSavedState(): String? {
        val bytes = savedState?.stateBytes
        if (bytes === cachedEncodedFor) return cachedEncodedState
        cachedEncodedFor = bytes
        cachedEncodedState = TabStateBounds.encodeStateBytes(bytes)
        return cachedEncodedState
    }
    val refMap = RefMap()
    var lastEntries: List<RefEntry> = emptyList()
    var lastLoginFields: List<LoginFieldInfo> = emptyList()
    var lastSnapshotText: String? = null
    var lastDeliveredSnapshotText: String? = null
    var lastActionKey: Pair<String, Int?>? = null
    var noChangeCount: Int = 0
    var failureKey: String? = null
    var failureCount: Int = 0
    var failureCause: String? = null
    var popupOpenedAtMs: Long? = null
    var openerTabId: String? = null
    var popupDestinationNoted: Boolean = false
    var popupAsk: Boolean = false
    var foregroundAfterLoad: Boolean = false
    var layoutReady: Boolean = false
    var renderGoneReloads: Int = 0
    val redirects = RedirectTracker()
    var pendingRedirectLine: String? = null
    var autoRunPage: String? = null
    val autoRunRanIds = mutableSetOf<String>()
    val autoRunSkipLogged = mutableSetOf<String>()
}

internal class BrowserActionError(
    message: String,
    val lockedFieldBlocked: Boolean = false,
) : Exception(message)
