package com.example.byokchat.browser

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.example.byokchat.data.BrowserLogin
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.data.isLookalikeHost
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.tools.BelowFoldMerger
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.FindMatcher
import com.example.byokchat.tools.LoginFieldInfo
import com.example.byokchat.tools.FreshRef
import com.example.byokchat.tools.MediaStatusLine
import com.example.byokchat.tools.SnapshotReadiness
import com.example.byokchat.tools.PageStateInfo
import com.example.byokchat.tools.PageStateProbe
import com.example.byokchat.tools.OverlayDetector
import com.example.byokchat.tools.StateLine
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.tools.RefMap
import com.example.byokchat.tools.ScriptCheckpoint
import com.example.byokchat.tools.SnapshotBuilder
import com.example.byokchat.tools.SnapshotLongBlock
import com.example.byokchat.tools.WorkspaceFs
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Browser session — the harness for the web-session MVP (wave 2, brief
 * §5/§6/§7/§8, 11/12/2026). Owned as a singleton by [AppContainer];
 * tools call into it, the UI observes its [StateFlow]s.
 *
 * Threading: tool calls arrive on IO; the WebView lives on Main. This
 * class never touches the WebView directly — all page work goes through
 * [BrowserDriver], and the real driver ([WebViewDriver]) does its own
 * `withContext(Dispatchers.Main)` switch. That keeps this class
 * unit-testable with a fake driver (no Android Main dispatcher needed).
 *
 * ── Login pause — how the WHOLE agent loop pauses (brief §5) ──
 * Tools run inside the normal agent loop, so there is no "loop object"
 * to pause. Instead the session owns a [loginGate]:
 *  1. Every scan that finds a password/OTP/payment field calls
 *     [detectLogin]. When the agent loop is running (ownership ==
 *     AgentDriving and a task is active) it creates a
 *     [CompletableDeferred] gate and attaches it to the tab's
 *     password box.
 *  2. The NEXT tool call that would act on the page ([click], [fill],
 *     [select], [key], [scroll], [navigate], [runScriptApproved])
 *     calls [awaitLoginGateIfNeeded] first and SUSPENDS on the gate.
 *     Read-only calls ([readPage], [find], [getText], [screenshot])
 *     are not gated — observing the page is harmless.
 *  3. The UI resolves the gate via [fillPasswordBox] (harness fill,
 *     values never leave this class) or [resolveLogin] (user typed
 *     manually / skipped). The gate completes, the suspended tool call
 *     resumes, and the session re-scans for a fresh snapshot.
 *  4. The gate also completes (as Skipped) when the page stops showing
 *     a login field, when a new task starts, or when [stop] is called —
 *     so a suspended tool call can never wait forever.
 * A login the user already dealt with on this exact page is remembered
 * in [loginResolvedKeys] (host + URL), so the re-scan right after
 * resolving does not immediately re-create the gate.
 *
 * ── Approvals — the same suspend-until-UI pattern (brief §4/§5.5) ──
 * [requestScriptApproval] and [requestSiteApproval] publish a request
 * object on a [StateFlow], then suspend on its [CompletableDeferred]
 * until the UI wave resolves it ([resolveScriptApproval] /
 * [resolveSiteApproval]). Both time out after [approvalTimeoutMs]
 * (default 10 minutes) and answer "no" — the loop never hangs on an
 * unanswered dialog. If a request for the same thing is already
 * pending, the new caller waits on the existing one instead of
 * stacking a second dialog.
 *
 * ── Takeover (brief §7) ──
 * [takeOver] freezes the agent: ownership → UserDriving, the current
 * step index + URL are recorded, and a 10:00 countdown starts. On
 * expiry the state goes to Paused with [takeoverExpired] set — it does
 * NOT auto-resume. [handBack] re-observes (fresh snapshot + URL) and
 * returns a [HandbackState] comparison, then resumes the agent from
 * the recorded step — never from step 1. [stop] terminates the task.
 *
 * ── Same-(action, ref)-with-no-change (brief §6) ──
 * After every action the fresh snapshot text is compared with the
 * previous one for the same (action, ref). Identical text → the
 * snapshot's [BrowserSnapshot.changed] is false and
 * [noChangeRepeatCount] grows; the tools wave reads that to stop and
 * ask the user instead of looping forever.
 *
 * ── What never leaves this class ──
 * Password/OTP/payment VALUES: the snapshot never contains them
 * (distiller only reports `valuePresent`), the audit log never records
 * them ([BrowserAuditLog] redacts secret keys and this class never
 * passes a value as a log detail), and script code is never logged —
 * only its length / checkpoint outcome.
 */

/** How long the user may drive before the session times out (brief §7). */
const val TAKEOVER_SECONDS = 600

/** Trickle flush for batched page-console audit writes. */
const val CONSOLE_FLUSH_DELAY_MS = 1_000L

/** How long an approval dialog may wait for the user before answering "no" (brief §4/§5.5). */
const val APPROVAL_TIMEOUT_MS = 10 * 60 * 1000L

/** Per-action timeout for page actions and script runs (brief §2/§6: script 30s, load 30s). */
const val ACTION_TIMEOUT_MS = 30_000L

/** Largest playground file the agent may upload in one web_upload. */
const val MAX_UPLOAD_BYTES = 25L * 1024 * 1024

/** Page-load continuations one saved script run may take (loop guard). */
const val MAX_SCRIPT_CONTINUATIONS = 10

/**
 * Settle wait (Duy, 12/12/2026): after a navigating action the app
 * waits until the page has loaded and the DOM has been quiet for
 * [SETTLE_QUIET_MS], up to this cap, before returning the result.
 * Past the cap the result still returns, with the state line saying
 * the page is still loading — never an acknowledgement then silence.
 */
const val SETTLE_TIMEOUT_MS = 10_000L
const val SETTLE_QUIET_MS = 600L
const val SETTLE_POLL_MS = 150L

/**
 * A loaded page whose DOM never goes quiet (ads, timers, live
 * counters) is accepted as settled after this long: the load is
 * done, the remaining mutations are background noise, and making
 * every click wait the full cap would be worse than returning.
 */
const val SETTLE_LOADED_ACCEPT_MS = 3_000L

/** A04: probe unreadable this long = return still-loading, never "settled". */
const val SETTLE_UNKNOWN_MS = 2_000L

/** A04: one page scan may take at most this long before the result
 *  says the page did not answer, with that cause. */
const val SCAN_TIMEOUT_MS = 5_000L

/**
 * Blocked-after-Stop error (12/12/2026): cause, who can reopen, and
 * what the model should do — never a bare "has stopped" it can only
 * retry against.
 */
const val STOPPED_MESSAGE: String =
    "The user stopped this browsing task, so page actions are refused for the " +
        "rest of this run. Only the user can reopen the session, or a new task " +
        "can start one. Do not retry; report that the task was stopped and finish."

/** How long a popup background tab is watched for an ad redirect chain. */
const val POPUP_WATCH_MS = 60_000L

/** Throttle for persisting a live tab's history state after loads. */
const val STATE_CAPTURE_MIN_INTERVAL_MS = 5_000L
const val POPUP_WATCH_POLL_MS = 2_000L

/** Beat for Compose to drop page overlays from the frame before PixelCopy. */
const val OVERLAY_HIDE_SETTLE_MS = 90L

/** Who is driving the browser right now. Single-driver exclusivity (brief §7). */
enum class BrowserOwnership {
    /** The agent loop is driving. */
    AgentDriving,
    /** The user took over; the agent is fully paused. */
    UserDriving,
    /** Idle / timed out / task ended — no task is driving, but the agent may start one. */
    Paused,
    /** Hand-back in progress: re-observing before the agent resumes. */
    CheckingChanges,
    /** Task terminated; page actions refuse until a new task starts. */
    Stopped,
}

/** The user's answer to a new-site approval (brief §5 layer 5). */
enum class SiteApproval { ApprovedOnce, ApprovedAlways, Denied }

/** How the login pause was resolved by the user. */
enum class LoginResolution { Filled, Skipped, Manual }

/** One tab, as the UI and the model see it. */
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
    /** True for the tab the AI is working in, independent of the viewed tab. */
    val isAgentActive: Boolean = false,
    /**
     * WebView released to bound memory; metadata kept and the
     * page restores on switch/agent use. Never the viewed tab.
     */
    val discarded: Boolean = false,
    /** Tab that opened this one; null for a root tab. */
    val openerTabId: String? = null,
    /** Friendly display name: title, else host, else "New tab". Never a machine id. */
    val name: String = title.ifBlank { AddressInput.hostOf(url).ifBlank { "New tab" } },
)

/** A sensitive-action approval waiting for the user (pay/order/send/delete...). */
data class SensitiveApprovalRequest(
    val actionLabel: String,
    /** Content behind the action for the box; never logged. */
    val detail: String = "",
    val result: CompletableDeferred<ApprovalOutcome> = CompletableDeferred(),
    /** Ordinary-field fill on this host: the dialog may offer Always allow. */
    val fillHost: String? = null,
    val sendHost: String? = null,
    val uploadHost: String? = null,
    val fillForm: Boolean = false,
    val alwaysAskLabel: String? = null,
    @Volatile var approvedAlways: Boolean = false,
    @Volatile var includeSubdomains: Boolean = false,
    @Volatile var alwaysAsk: Boolean = false,
)

/** The agent is paused waiting for the user (login / approval / page dialog). Shown in chat too, not only in Browser. */
data class BrowserWaiting(
    val message: String,
    val conversationId: String?,
)

/** Soul-style download sheet for the user's own downloads:
 * editable name, folder defaulting to the chosen folder or
 * Downloads, then a "Download started" toast. */
data class DownloadPromptChoice(val fileName: String, val folder: DownloadFolder)
data class DownloadPromptRequest(
    val fileName: String,
    val totalBytes: Long,
    val defaultFolder: DownloadFolder,
    val result: CompletableDeferred<DownloadPromptChoice?> = CompletableDeferred(),
    /** Risk warning shown in the sheet before Download, or null. */
    val warning: String? = null,
)

/** Risk confirmation for a retry from the downloads list. */
data class DownloadWarningAsk(
    val fileName: String,
    val warning: String,
    val result: CompletableDeferred<Boolean> = CompletableDeferred(),
)

/**
 * Popup ask card (Soul-style): the new page loads in a
 * background tab, + brings it to the foreground once it has a
 * layout, x ignores it and closes that tab. [tabId] is null
 * only for a non-gesture pop-up the engine blocked before any
 * URL was known.
 */
data class PopupBlockedCard(
    val host: String,
    val url: String,
    val mode: TabMode,
    /** Site that opened the pop-up; the always-allow exception
     *  belongs to this site, not to the destination [host]. */
    val sourceHost: String = host,
    val at: Long = System.currentTimeMillis(),
    val tabId: String? = null,
    val loading: Boolean = false,
    val waitingForeground: Boolean = false,
    /** Tab the pop-up came from; the opened tab returns there on Back. */
    val openerTabId: String? = null,
)

/** First-download folder ask (Duy, 13/12/2026): shown in Browser,
 *  bannered in chat; the download waits for the user's choice. */
data class DownloadFolderAsk(
    val fileName: String,
    /** Whose folder is being chosen (user's and agent's are separate). */
    val owner: DownloadOwner = DownloadOwner.USER,
    val result: CompletableDeferred<DownloadFolder?> = CompletableDeferred(),
)

/**
 * Bottom snackbar notice for the UI (download, background tab, ...).
 * The top safezone belongs to agent speech only; notices never
 * compete with it. [actionLabel] carries one real action: open
 * the background tab, view downloads, or open the finished file.
 */
data class BrowserNotice(
    val message: String,
    val at: Long = System.currentTimeMillis(),
    val actionLabel: String? = null,
    val tabId: String? = null,
    val downloadId: String? = null,
    /**
     * Tab-under block: Open loads this URL — in [openTabId] when
     * the source tab was held, else in a new tab of [openMode];
     * a non-web URL goes to the external-link ask box instead.
     */
    val openUrl: String? = null,
    val openTabId: String? = null,
    val openMode: TabMode? = null,
    /** Source tab of a blocked pop-up opened from the notice. */
    val openerTabId: String? = null,
)

/**
 * What comes back after every browser action (brief §3): a fresh FULL
 * pruned snapshot, plus `ok` / `url` / `title` / `error` / `changed`,
 * and the full tab inventory when tabs change.
 */
data class BrowserSnapshot(
    val url: String,
    val title: String,
    val snapshotText: String,
    val changed: Boolean,
    val error: String?,
    val tabs: List<TabInfo>,
    /**
     * Real state line for the model (loaded/still loading, tab on
     * screen, element counts, empty-snapshot reason). Empty only
     * for UI-only snapshots that never reach the model.
     */
    val stateLine: String = "",
    /** What the action actually did (e.g. click navigation), when worth saying. */
    val note: String? = null,
    /** Tab this snapshot was read from; the gateway refuses non-AI tabs. */
    val tabId: String? = null,
    val effect: BrowserEffect = if (error == null) BrowserEffect.READ else BrowserEffect.REFUSED,
    val presentation: BrowserPresentation = BrowserPresentation.DETACHED,
    /** Only tab-listing/switching results carry the tab inventory to the model. */
    val includeTabs: Boolean = false,
    /**
     * Long blocks behind snapshot excerpts (audit item 4): the
     * snapshot text carries placeholders; the tool layer holds
     * these copies behind markers for the agent.
     */
    val longBlocks: List<SnapshotLongBlock> = emptyList(),
) {
    val ok: Boolean get() = error == null
}

/** A script-approval dialog waiting for the user (brief §4). The UI resolves it via [BrowserSession.resolveScriptApproval]. */
data class ScriptApprovalRequest(
    val explanation: String,
    val verdictClean: Boolean,
    val reason: String?,
    val code: String,
    val result: CompletableDeferred<ApprovalOutcome> = CompletableDeferred(),
)

/** A new-site approval dialog waiting for the user (brief §5 layer 5). The UI resolves it via [BrowserSession.resolveSiteApproval]. */
data class SiteApprovalRequest(
    val host: String,
    val isLookalike: Boolean,
    val result: CompletableDeferred<SiteApproval> = CompletableDeferred(),
    /** User also opted this site + subdomains into Always allow. */
    @Volatile var includeSubdomains: Boolean = false,
)

/** An agent-download approval waiting for the user (Duy, 16/12/2026). */
data class DownloadApprovalRequest(
    val fileName: String,
    val host: String,
    val mimeType: String,
    val contentLength: Long,
    val tabName: String,
    val result: CompletableDeferred<SiteApproval> = CompletableDeferred(),
    @Volatile var includeSubdomains: Boolean = false,
    /** Risk warning; when set, the user is asked even if a grant covers the site. */
    val warning: String? = null,
)

/** What hand-back found (brief §7): the page before takeover vs now, in plain language. */
data class HandbackState(
    val urlBefore: String,
    val urlAfter: String,
    val titleBefore: String,
    val titleAfter: String,
    val samePage: Boolean,
    val loginDetected: Boolean,
    /** The step the agent resumes from — the step it was on when the user took over, never step 1. */
    val resumedStepIndex: Int,
    val summary: String,
)

/** The allowlist behind the site gate (brief §5 layer 5). Implemented by [SettingsBrowserHostPolicy] in the app; faked in tests. */
interface BrowserHostPolicy {
    fun isApproved(host: String): Boolean
    fun setApproved(host: String, approved: Boolean)
    fun approvedHosts(): Set<String>
}

/** [BrowserHostPolicy] backed by [SettingsRepository]'s approved-host allowlist. */
class SettingsBrowserHostPolicy(private val settings: SettingsRepository) : BrowserHostPolicy {
    override fun isApproved(host: String): Boolean = settings.isBrowserHostApproved(host)
    override fun setApproved(host: String, approved: Boolean) = settings.setBrowserHostApproved(host, approved)
    override fun approvedHosts(): Set<String> = settings.approvedBrowserHosts.value
}

/** Mask an account name for display: `alice@gmail.com` → `a***@gmail.com` (brief §5 login flow). Never the password. */
fun maskUsername(username: String): String {
    val at = username.indexOf('@')
    return when {
        at > 0 -> username.take(1) + "***@" + username.substring(at + 1)
        username.isNotEmpty() -> username.take(1) + "***"
        else -> "***"
    }
}

/** Per-tab tracking: refs, last snapshot (for `changed`), and the no-change counter. */
private class TabState(val id: String, var mode: TabMode = TabMode.USER) {
    /** Chat that owns this AI-collab tab (continuity across turns); null = unclaimed. */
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
    /** Restored tab not loaded yet (lazy restore); load on first activation. */
    var pendingRestoreUrl: String? = null
    /** WebView destroyed to bound memory; restore on switch/agent use. */
    var discarded: Boolean = false
    /**
     * Bounded saved state for restore. Incognito state lives
     * here in memory only and is never persisted; normal-tab
     * state bytes (never form values) also persist in the store.
     */
    var savedState: SavedTabState? = null
    /** A state capture for persistence is already in flight. */
    var stateCaptureInFlight: Boolean = false
    /** Base64 cache keyed by state-bytes identity (persist is frequent). */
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
    /** Sign-in fields from the last scan, hidden ones included. */
    var lastLoginFields: List<LoginFieldInfo> = emptyList()
    var lastSnapshotText: String? = null
    var lastDeliveredSnapshotText: String? = null
    var lastActionKey: Pair<String, Int?>? = null
    var noChangeCount: Int = 0
    var failureKey: String? = null
    var failureCount: Int = 0
    /** Real cause of the counted failures, for the breaker refusal. */
    var failureCause: String? = null
    /** When a popup opened this tab by itself; null for user/agent-opened tabs. */
    var popupOpenedAtMs: Long? = null
    /** Tab that opened this popup (window.opener); closing returns there. */
    var openerTabId: String? = null
    /** First destination already noted on the opener's tab-under gate. */
    var popupDestinationNoted: Boolean = false
    /** Soul-style ask: loaded in background, card offers foreground. */
    var popupAsk: Boolean = false
    /** User pressed + : foreground as soon as layout is ready. */
    var foregroundAfterLoad: Boolean = false
    /** Page has a layout worth showing (progress/finish reached). */
    var layoutReady: Boolean = false
    /** Renderer-crash auto-reloads since last successful finish (crash-loop guard). */
    var renderGoneReloads: Int = 0
    /** Redirect chain of the current action / this tab's lifetime (popup tabs). */
    val redirects = RedirectTracker()
    /** Suspected ad-chain line waiting for the next snapshot's state line. */
    var pendingRedirectLine: String? = null
    /** Page (URL without #fragment) auto-run last fired for; SPA moves compare against it. */
    var autoRunPage: String? = null
    /** Auto-run dedupe for the current page: script ids already fired. */
    val autoRunRanIds = mutableSetOf<String>()
    /** Skip audit dedupe: "scriptId|host|reason" already logged for this host. */
    val autoRunSkipLogged = mutableSetOf<String>()
}

private class BrowserActionError(message: String) : Exception(message)

class BrowserSession(
    private val vault: BrowserVault,
    private val auditLog: BrowserAuditLog,
    private val hostPolicy: BrowserHostPolicy,
    /** One driver per tab, created lazily. The app passes `{ WebViewDriver(context) }`; tests pass a fake. */
    private val driverFactory: () -> BrowserDriver,
    /** Persistent browser data (tabs/history/bookmarks/...); null in unit tests. */
    val store: BrowserStore? = null,
    /** Saved-script store when it is not [store] itself (unit tests). */
    private val userScriptStore: UserScriptStore? = null,
    /** Creates a driver bound to an incognito profile name (null = normal profile). */
    private val profileDriverFactory: ((String?) -> BrowserDriver)? = null,
    private val appContext: Context? = null,
    /** AI playground access for agent uploads; null in unit tests. */
    private val playgroundFs: WorkspaceFs? = null,
    /** Scope for the takeover countdown. Tests pass their own scope and set [autoTickTimer] false. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** When false the countdown only moves via [tickTimerOnce] (tests). True on the device. */
    private val autoTickTimer: Boolean = true,
    /** Approval-dialog timeout (10 minutes on the device; tests pass a short value). */
    private val approvalTimeoutMs: Long = APPROVAL_TIMEOUT_MS,
    /** Settle-wait cap after navigating actions (tests pass a short value). */
    private val settleTimeoutMs: Long = SETTLE_TIMEOUT_MS,
    private val settleQuietMs: Long = SETTLE_QUIET_MS,
    private val settlePollMs: Long = SETTLE_POLL_MS,
    private val settleLoadedAcceptMs: Long = SETTLE_LOADED_ACCEPT_MS,
    /** How long an unreadable probe may stay unknown before the
     *  result returns as still-loading (A04: unknown is not settled). */
    private val settleUnknownMs: Long = SETTLE_UNKNOWN_MS,
) {
    /**
     * App-facing constructor used by [AppContainer]:
     * `BrowserSession(context, settings, vault, auditLog)`.
     */
    constructor(
        context: Context,
        settings: SettingsRepository,
        vault: BrowserVault,
        auditLog: BrowserAuditLog,
    ) : this(
        vault = vault,
        auditLog = auditLog,
        hostPolicy = SettingsBrowserHostPolicy(settings),
        driverFactory = { WebViewDriver(context.applicationContext) },
        store = BrowserStore(context.applicationContext),
        profileDriverFactory = { profile -> WebViewDriver(context.applicationContext, profile) },
        appContext = context.applicationContext,
        playgroundFs = WorkspaceFs(context.applicationContext, settings),
    )

    private var sessionId: String = auditLog.startSession()

    /** The audit log's current session id (one file per browser task); read live — it changes per task. */
    val auditSessionId: String get() = sessionId

    /** Agent log entries for Browser settings, newest first. */
    fun agentLogEntries(limit: Int = 200) = auditLog.readRecent(limit)

    /** Agent log size on disk, for Browser settings. */
    fun agentLogBytes(): Long = auditLog.totalBytes()

    /** Clear the agent log (Browser settings > Agent > Agent log). */
    fun clearAgentLog() = auditLog.clearAll()

    /**
     * Short diagnostic line each time the blank-browser self-heal
     * acts (repaint retry, re-attach, unresolved), so the real
     * trigger can be read from the agent log after the fact
     * instead of guessed (Duy, 24/12/2026). No URL, no page text.
     */
    fun logBlankBrowserHeal(action: String, trigger: String) {
        auditLog.log(
            sessionId, "blank_browser_heal",
            mapOf("action" to action, "trigger" to trigger),
        )
    }

    private val _ownership = MutableStateFlow(BrowserOwnership.UserDriving)
    val ownership: StateFlow<BrowserOwnership> = _ownership.asStateFlow()

    private val _tabs = MutableStateFlow<List<TabInfo>>(emptyList())
    val tabs: StateFlow<List<TabInfo>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    /** Tab the user is looking at in Browser. Kept separate from the AI's tab. */
    val viewedTabId: StateFlow<String?> = _activeTabId.asStateFlow()
    private val _agentTabId = MutableStateFlow<String?>(null)
    val agentTabId: StateFlow<String?> = _agentTabId.asStateFlow()
    private val _agentTapIndicator = MutableStateFlow<AgentTapIndicator?>(null)
    val agentTapIndicator: StateFlow<AgentTapIndicator?> = _agentTapIndicator.asStateFlow()
    private val _pageOverlaysHiddenForScreenshot = MutableStateFlow(false)
    /**
     * True only while a PixelCopy capture of the visible tab is in
     * flight. PixelCopy copies the real composited frame, so app
     * overlays drawn over the page (agent narration, touch ripple,
     * address suggestions, loading line) would be baked into the
     * screenshot and cover the page (Duy, 17/12/2026 — he has the
     * agent narrate every tool call, so the narration card is up
     * almost whenever a screenshot is taken). The UI hides those
     * overlays while this is true and shows them again after;
     * their state is untouched. Virtual-screen capture of a hidden
     * tab never sets it.
     */
    val pageOverlaysHiddenForScreenshot: StateFlow<Boolean> =
        _pageOverlaysHiddenForScreenshot.asStateFlow()
    private var agentTapSeq = 0L
    private val _taskActive = MutableStateFlow(false)
    val taskActive: StateFlow<Boolean> = _taskActive.asStateFlow()
    /** When the last browser task finished normally; drives the topbar globe check. */
    private val _lastTaskFinishedAt = MutableStateFlow<Long?>(null)
    val lastTaskFinishedAt: StateFlow<Long?> = _lastTaskFinishedAt.asStateFlow()
    private val _takeoverActiveFlow = MutableStateFlow(false)
    val takeoverActiveFlow: StateFlow<Boolean> = _takeoverActiveFlow.asStateFlow()

    private val _webViewGeneration = MutableStateFlow(0)
    /**
     * Bumped whenever the active tab's WebView is destroyed and
     * recreated under the same tab id (incognito on/off, renderer
     * crash) — B05: the UI keyed only on activeTabId kept showing
     * the destroyed WebView (freeze / blank page).
     */
    val webViewGeneration: StateFlow<Int> = _webViewGeneration.asStateFlow()

    private val _taskBrief = MutableStateFlow<String?>(null)
    val taskBrief: StateFlow<String?> = _taskBrief.asStateFlow()

    private val _stepIndex = MutableStateFlow(0)
    val stepIndex: StateFlow<Int> = _stepIndex.asStateFlow()

    /**
     * Quick batch action (audit item 5): while a quick web_batch
     * runs, each step performs its action (approvals and cheap
     * checks included) but defers the after-action settle, page
     * check and snapshot; [settleAfterQuickBatch] runs that once
     * for the whole batch. The baseline/watch/starting address
     * let the final snapshot still report what the batch caused
     * (events, navigation, media) instead of losing it. Only one
     * agent drives at a time (operation mutex), so plain vars.
     */
    private class QuickBatchContext(
        val baseline: ActionEventBaseline,
        val clipboardWatch: ClipboardWatch,
        val urlBefore: String,
    )

    private var quickBatchActive = false
    private var quickBatchContext: QuickBatchContext? = null

    /**
     * Normal batch: the last step's snapshot is delivered in
     * full, not as a delta against a snapshot the model only saw
     * compacted. Set around that step, consumed by the scan.
     */
    private var forceFullNextSnapshot = false

    private val _noChangeRepeatCount = MutableStateFlow(0)
    val noChangeRepeatCount: StateFlow<Int> = _noChangeRepeatCount.asStateFlow()

    private val _takeoverSecondsRemaining = MutableStateFlow(TAKEOVER_SECONDS)
    val takeoverSecondsRemaining: StateFlow<Int> = _takeoverSecondsRemaining.asStateFlow()

    private val _takeoverExpired = MutableStateFlow(false)
    val takeoverExpired: StateFlow<Boolean> = _takeoverExpired.asStateFlow()

    private val passwordController = PasswordBoxController(vault) {
        browserSettings()
    }
    val passwordBoxes: StateFlow<Map<String, PasswordBox>> =
        passwordController.boxesFlow

    private val _pendingScriptApproval = MutableStateFlow<ScriptApprovalRequest?>(null)
    val pendingScriptApproval: StateFlow<ScriptApprovalRequest?> = _pendingScriptApproval.asStateFlow()

    private val _pendingSiteApproval = MutableStateFlow<SiteApprovalRequest?>(null)
    val pendingSiteApproval: StateFlow<SiteApprovalRequest?> = _pendingSiteApproval.asStateFlow()

    private val _pendingSensitiveApproval = MutableStateFlow<SensitiveApprovalRequest?>(null)
    val pendingSensitiveApproval: StateFlow<SensitiveApprovalRequest?> = _pendingSensitiveApproval.asStateFlow()
    @Volatile private var uploadOnceApproved: Pair<String, String>? = null

    private val _pendingUserScriptApproval = MutableStateFlow<UserScriptApprovalRequest?>(null)
    val pendingUserScriptApproval: StateFlow<UserScriptApprovalRequest?> =
        _pendingUserScriptApproval.asStateFlow()

    /**
     * Motion recording in progress (Duy, 17/12/2026 evening): the
     * recorder records movement only — one gesture with its hand
     * profile. Intent scripts are written as code, never recorded.
     * Null when not recording; stopping hands the snapshot to the
     * review sheet and nothing is saved until the user saves it.
     */
    private val _motionRecording = MutableStateFlow<MotionRecording?>(null)
    val motionRecording: StateFlow<MotionRecording?> = _motionRecording.asStateFlow()

    /** Popups to report once in the next tool result (Duy, 12/12/2026). */
    private val popupEvents = PopupEventQueue()

    /**
     * Page console lines (13/12/2026): ring buffer behind
     * "Copy/Export page log" in the browser menu. Always recorded
     * (bounded, batched audit writes); the Browser/Typing log
     * diagnostics that used to gate it were removed entirely
     * (Duy, 22/12/2026).
     */
    private val pageLog = PageLogBuffer()

    /** Cached: media signals must not parse settings JSON. */
    @Volatile
    private var backgroundPlaybackEnabled: Boolean =
        store?.settings()?.backgroundPlayback ?: true

    /** Audit-file writes for console lines, batched (never per line). */
    private val consoleBatcher = PageConsoleBatcher()
    private val consoleFlushLock = Any()
    private var consoleFlushJob: Job? = null

    /** Whole page-log buffer as plain text, for the copy action. */
    fun pageLogText(): String {
        flushConsoleBatch()
        return pageLog.text()
    }

    /** Write any queued console audit entries in one IO burst. */
    private fun flushConsoleBatch() {
        val batch = consoleBatcher.drain()
        if (batch.isEmpty()) return
        val id = sessionId
        scope.launch(Dispatchers.IO) {
            batch.forEach { auditLog.log(id, "console", it) }
        }
    }

    /** One delayed flush for a trickle of lines; coalesced. */
    private fun scheduleConsoleFlush() {
        synchronized(consoleFlushLock) {
            if (consoleFlushJob?.isActive == true) return
            consoleFlushJob = scope.launch {
                delay(CONSOLE_FLUSH_DELAY_MS)
                flushConsoleBatch()
            }
        }
    }

    private fun onPageConsole(
        tab: TabState,
        level: String,
        message: String,
        source: String,
        line: Int,
    ) {
        val host = AddressInput.hostOf(tab.url).ifBlank { AddressInput.hostOf(source) }
        pageLog.add(SharedLogTime.now(), host, level, message)
        val detail = mapOf(
            "host" to host,
            "level" to level.uppercase(),
            "message" to PageLogBuffer.truncate(message),
            "source" to PageLogBuffer.cleanSource(source),
            "line" to line.toString(),
        )
        // Batched file IO off the console callback (Main): a full
        // batch writes at once, a trickle flushes on the timer.
        val full = consoleBatcher.add(detail)
        if (full != null) {
            val id = sessionId
            scope.launch(Dispatchers.IO) {
                full.forEach { auditLog.log(id, "console", it) }
            }
        } else {
            scheduleConsoleFlush()
        }
    }

    private val _notice = MutableStateFlow<BrowserNotice?>(null)
    val notice: StateFlow<BrowserNotice?> = _notice.asStateFlow()

    private val _externalLink = MutableStateFlow<String?>(null)
    /**
     * tel:/mailto:/geo:/intent: link the page tried to open; UI
     * asks/opens, then clears. Queued: a second intent never
     * overwrites the box already waiting, duplicates dedupe.
     */
    val externalLink: StateFlow<String?> = _externalLink.asStateFlow()
    private val externalLinkQueue = ExternalLinkQueue()

    /** One tab-under gate per source tab (see TabUnderGate). */
    private val tabUnderGates = ConcurrentHashMap<String, TabUnderGate>()

    /** Gate settings cache: attempts arrive per navigation, iframe included. */
    @Volatile
    private var cachedGateSettings: BrowserSettings? = null

    private fun gateSettings(): BrowserSettings =
        cachedGateSettings ?: browserSettings().also {
            cachedGateSettings = it
        }

    private val _permissionAsk = MutableStateFlow<PermissionAsk?>(null)
    val permissionAsk: StateFlow<PermissionAsk?> = _permissionAsk.asStateFlow()
    private val _geolocationAsk = MutableStateFlow<GeolocationAsk?>(null)
    val geolocationAsk: StateFlow<GeolocationAsk?> = _geolocationAsk.asStateFlow()
    private val _fileChooserAsk = MutableStateFlow<FileChooserAsk?>(null)
    val fileChooserAsk: StateFlow<FileChooserAsk?> = _fileChooserAsk.asStateFlow()
    private val _jsDialogAsk = MutableStateFlow<JsDialogAsk?>(null)
    val jsDialogAsk: StateFlow<JsDialogAsk?> = _jsDialogAsk.asStateFlow()
    private val _pendingDownloadApproval = MutableStateFlow<DownloadApprovalRequest?>(null)
    val pendingDownloadApproval: StateFlow<DownloadApprovalRequest?> =
        _pendingDownloadApproval.asStateFlow()
    private val _downloadFolderAsk = MutableStateFlow<DownloadFolderAsk?>(null)
    val downloadFolderAsk: StateFlow<DownloadFolderAsk?> = _downloadFolderAsk.asStateFlow()
    private val _downloadPrompt = MutableStateFlow<DownloadPromptRequest?>(null)
    val downloadPrompt: StateFlow<DownloadPromptRequest?> = _downloadPrompt.asStateFlow()
    private val _downloadWarningAsk = MutableStateFlow<DownloadWarningAsk?>(null)
    val downloadWarningAsk: StateFlow<DownloadWarningAsk?> =
        _downloadWarningAsk.asStateFlow()

    fun resolveDownloadWarning(approved: Boolean) {
        val ask = _downloadWarningAsk.value ?: return
        _downloadWarningAsk.value = null
        ask.result.complete(approved)
    }

    private val _safeBrowsingAsk = MutableStateFlow<SafeBrowsingAsk?>(null)
    val safeBrowsingAsk: StateFlow<SafeBrowsingAsk?> =
        _safeBrowsingAsk.asStateFlow()

    /** UI answer to a Safe Browsing warning. */
    fun resolveSafeBrowsingAsk(proceed: Boolean) {
        val ask = _safeBrowsingAsk.value ?: return
        safeBrowsingQueue.remove(ask)
        publishDialogHeads()
        if (proceed) ask.proceed() else ask.backToSafety()
    }

    /** Sites that keep Normal rules while Strict mode is on. */
    fun strictWhitelistHosts(): List<String> =
        (store?.strictWhitelistHosts() ?: emptySet()).sorted()

    fun setStrictWhitelistHost(host: String, enabled: Boolean) {
        store?.setStrictWhitelistHost(host, enabled)
        drivers.values.filterIsInstance<WebViewDriver>()
            .forEach { it.applyPrivacySettings() }
    }

    /** Host of the tab the user is looking at, for settings actions. */
    fun currentSiteHost(): String =
        AddressInput.hostOf(viewedTab()?.url ?: "")

    /**
     * Every host the browser already knows: history, bookmarks,
     * the current site, site permissions, pop-up grants and
     * Normal-rules sites. Quick-search lists pick from these;
     * nothing is typed by hand.
     */
    fun knownHosts(): List<String> {
        val hosts = linkedSetOf<String>()
        fun add(host: String) {
            val bare = HostFamily.bare(host)
            if (bare.isNotBlank()) hosts += bare
        }
        store?.history().orEmpty().forEach {
            add(AddressInput.hostOf(it.url))
        }
        store?.bookmarks().orEmpty().forEach {
            add(AddressInput.hostOf(it.url))
        }
        add(currentSiteHost())
        store?.sitePermissions().orEmpty().forEach { add(it.host) }
        popupAllowSites().forEach { add(it) }
        strictWhitelistHosts().forEach { add(it) }
        return hosts.toList()
    }

    /**
     * Sites for Clear site data, with measured cookie and
     * site-data sizes merged in. WebStorage reports usage per
     * origin asynchronously, so the result arrives by callback;
     * cookie size is the stored cookie text for the site.
     */
    fun siteDataSites(onResult: (List<SiteDataSite>) -> Unit) {
        val base = SiteDataPolicy.sites(
            history = store?.history().orEmpty(),
            extraHosts = knownHosts(),
            currentHost = currentSiteHost(),
        )
        val cookieBytes = HashMap<String, Long>()
        runCatching {
            val cm = CookieManager.getInstance()
            for (site in base) {
                var bytes = 0L
                for (variant in HostFamily.variants(site.host)) {
                    for (scheme in listOf("https", "http")) {
                        cm.getCookie("$scheme://$variant")?.let {
                            bytes += it.toByteArray(Charsets.UTF_8).size
                        }
                    }
                }
                if (bytes > 0) cookieBytes[site.host] = bytes
            }
        }
        val withCookies = base.map {
            it.copy(cookiesBytes = cookieBytes[it.host] ?: 0L)
        }
        runCatching {
            WebStorage.getInstance().getOrigins { origins ->
                val usage = HashMap<String, Long>()
                origins?.forEach { (origin, value) ->
                    val host = HostFamily.bare(
                        AddressInput.hostOf(origin.toString()),
                    )
                    val used = (value as? WebStorage.Origin)
                        ?.usage?.coerceAtLeast(0L) ?: 0L
                    if (host.isNotBlank() && used > 0) {
                        usage[host] = (usage[host] ?: 0L) + used
                    }
                }
                onResult(
                    withCookies.map {
                        it.copy(siteDataBytes = usage[it.host] ?: 0L)
                    }.sortedWith(
                        compareByDescending<SiteDataSite> { it.totalBytes }
                            .thenBy { it.host },
                    ),
                )
            }
        }.onFailure { onResult(withCookies) }
    }

    /**
     * Size of the shared WebView cache. Android keeps one cache
     * for all sites, so cached files clear for every site at
     * once; the UI says so instead of pretending otherwise.
     * Call off the main thread.
     */
    fun sharedCacheBytes(): Long {
        val dir = appContext?.cacheDir ?: return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    /** Start the filter-list catalogue (download checks included). */
    fun ensureFilterListsReady() {
        appContext?.let { AdBlockManager.init(it) }
        if (browserSettings().adBlock) {
            AdBlockManager.ensureUpdating()
        }
    }
    private val downloadPromptMutex = Mutex()
    private val _popupBlockedCard = MutableStateFlow<PopupBlockedCard?>(null)
    val popupBlockedCard: StateFlow<PopupBlockedCard?> = _popupBlockedCard.asStateFlow()

    /** Watchers for explicit + / Always allow foreground requests. */
    private val popupForegroundJobs = ConcurrentHashMap<String, Job>()

    /** Incognito pop-up exceptions live in memory only and are
     *  never persisted or shown in settings. */
    private val incognitoPopupAllowHosts = mutableSetOf<String>()

    private fun popupAllowedHostsFor(mode: TabMode): Set<String> =
        if (mode == TabMode.INCOGNITO) incognitoPopupAllowHosts.toSet()
        else store?.popupAllowHosts() ?: emptySet()

    fun isPopupAllowed(host: String, mode: TabMode): Boolean =
        PopupAllowlist.matches(host, popupAllowedHostsFor(mode))

    /** Persisted always-allow pop-up sites, one row per site. */
    fun popupAllowSites(): List<String> =
        PopupAllowlist.displayHosts(store?.popupAllowHosts() ?: emptySet())

    /** Pop-up grants with expiry, one row per site (www/bare merged). */
    fun popupAllowGrantEntries(): List<TimedGrant> {
        val st = store ?: return emptyList()
        val byBare = st.grantEntries(GrantKind.POPUP, st.popupAllowHosts())
            .groupBy { HostFamily.bare(it.host) }
        return byBare.map { (bare, entries) ->
            TimedGrant(bare, entries.maxOf { it.grantedAt })
        }.sortedBy { it.host }
    }

    fun revokePopupAllow(host: String) {
        store?.setPopupAllowHost(host, false)
    }

    /**
     * Card gear: always allow pop-ups from the source site
     * (Chrome/Firefox per-site exception), then open this one
     * the same way the + button would. Incognito keeps the
     * exception in memory for this session only.
     */
    fun alwaysAllowPopupsFromCard() {
        val card = _popupBlockedCard.value ?: return
        val source = card.sourceHost.ifBlank { card.host }
        if (source.isNotBlank()) {
            if (card.mode == TabMode.INCOGNITO) {
                incognitoPopupAllowHosts.addAll(HostFamily.variants(source))
            } else {
                store?.setPopupAllowHost(source, true)
            }
        }
        if (card.tabId == null && card.url.isBlank()) {
            // Blocked before any URL was known: nothing to open
            // now; the exception covers the next pop-up.
            _popupBlockedCard.value = null
            _notice.value = BrowserNotice(
                "Pop-ups from ${source.ifBlank { "this site" }} will always be allowed.",
            )
            return
        }
        openPopupCard()
    }

    /** Card x: ignore the pop-up; its background tab closes too. */
    fun ignorePopupCard() {
        val card = _popupBlockedCard.value ?: return
        _popupBlockedCard.value = null
        val tabId = card.tabId ?: return
        popupForegroundJobs.remove(tabId)?.cancel()
        tabsMap[tabId]?.let {
            it.popupAsk = false
            it.foregroundAfterLoad = false
        }
        scope.launch { closeTabInternal(tabId, agentDriven = false) }
    }

    /**
     * Card +: open in the foreground — but only once the page
     * has a layout, so the user never lands on a blank tab that
     * then jumps. Until then the card stays, showing loading,
     * and the current tab stays in front (Soul-style).
     */
    fun openPopupCard() {
        val card = _popupBlockedCard.value ?: return
        val tabId = card.tabId
        if (tabId == null) {
            // Blocked before any URL was known: only a real URL
            // can open; never a blank tab.
            if (card.url.isBlank()) return
            _popupBlockedCard.value = null
            scope.launch { openUserTab(card.mode, card.url, card.openerTabId) }
            return
        }
        val tab = tabsMap[tabId] ?: run {
            _popupBlockedCard.value = null
            return
        }
        if (!requestPopupForeground(tab)) {
            _popupBlockedCard.value = card.copy(
                loading = true, waitingForeground = true,
            )
        }
    }

    private fun popupReady(tab: TabState): Boolean =
        BrowserViewport.popupLayoutReady(
            layoutReady = tab.layoutReady,
            loading = tab.loading,
            url = tab.url,
            hasError = tab.error != null,
        )

    /**
     * Explicit foreground request (+, gear Always allow, or a
     * user-tapped link from an always-allowed site). Returns
     * true when the tab was foregrounded immediately. Otherwise
     * a watcher owns the request until layout is ready; it does
     * not depend on the ask card still existing (always-allowed
     * pop-ups have no card) or on one more driver event arriving
     * (a detached background WebView can stall progress), and
     * after a bounded wait the user's explicit choice wins.
     */
    private fun requestPopupForeground(tab: TabState): Boolean {
        tab.popupAsk = true
        tab.foregroundAfterLoad = true
        if (popupReady(tab)) {
            foregroundPopupTab(tab)
            return true
        }
        if (popupForegroundJobs[tab.id]?.isActive == true) return false
        popupForegroundJobs[tab.id] = scope.launch {
            runCatching { driverFor(tab).ensureViewport() }
            if (tab.pendingRestoreUrl != null) {
                runCatching { ensureTabLive(tab, agentDriven = false) }
            }
            val deadline = System.currentTimeMillis() +
                BrowserViewport.POPUP_FOREGROUND_WAIT_MS
            while (tabsMap[tab.id] === tab && tab.foregroundAfterLoad) {
                if (tab.url.isBlank()) {
                    runCatching { drivers[tab.id]?.currentUrl() }
                        .getOrNull()?.takeIf { it.isNotBlank() }
                        ?.let { tab.url = it }
                }
                if (popupReady(tab) ||
                    System.currentTimeMillis() >= deadline
                ) {
                    foregroundPopupTab(tab)
                    break
                }
                delay(100L)
            }
            popupForegroundJobs.remove(tab.id)
        }
        return false
    }

    /** Bring an ask-card tab in front and retire the card. */
    private fun foregroundPopupTab(tab: TabState) {
        popupForegroundJobs.remove(tab.id)
        tab.popupAsk = false
        tab.foregroundAfterLoad = false
        tab.popupOpenedAtMs = null
        if (_popupBlockedCard.value?.tabId == tab.id) {
            _popupBlockedCard.value = null
        }
        scope.launch { activateTab(tab, agentDriven = false) }
        _webViewGeneration.value++
    }

    /** Keep the ask card truthful as its background tab loads. */
    private fun refreshPopupCard(tab: TabState) {
        // Foreground first, card second: always-allowed pop-ups
        // have no card, and returning early here stranded them
        // in the background forever.
        if (tab.foregroundAfterLoad && popupReady(tab)) {
            foregroundPopupTab(tab)
            return
        }
        val card = _popupBlockedCard.value ?: return
        if (card.tabId != tab.id) return
        _popupBlockedCard.value = card.copy(
            host = AddressInput.hostOf(tab.url).ifBlank { card.host },
            url = tab.url.ifBlank { card.url },
            loading = tab.loading,
        )
    }
    fun resolveDownloadPrompt(choice: DownloadPromptChoice?) {
        val req = _downloadPrompt.value ?: return
        if (choice != null) store?.setDownloadFolder(choice.folder, DownloadOwner.USER)
        _downloadPrompt.value = null
        req.result.complete(choice)
    }
    private val downloadAskMutex = Mutex()
    /**
     * One HTTP client (and connection pool) for every download and
     * every retry attempt; the HTTP/1.1 fallback is derived from
     * it and shares the pool. Built lazily so unit tests that never
     * download never touch OkHttp.
     */
    private val downloadHttpClient: OkHttpClient by lazy {
        DownloadHttpPolicy.sharedClient()
    }
    private val downloadHttp1Client: OkHttpClient by lazy {
        DownloadHttpPolicy.http1Client(downloadHttpClient)
    }
    /** Download outcomes to report once in the next agent snapshot. */
    private val downloadLines = ArrayDeque<String>()

    /**
     * The Downloads list as the UI sees it, newest first, updated
     * live as downloads progress and finish. The store persists the
     * same records; this flow is what makes the sheet truthful
     * without reopening it.
     */
    private val _downloads = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val downloads: StateFlow<List<DownloadEntry>> = _downloads.asStateFlow()

    /** Live speed/ETA per running download id; never persisted. */
    private val _downloadProgress =
        MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, DownloadProgress>> =
        _downloadProgress.asStateFlow()

    /** Running download jobs and their in-flight HTTP calls, for Cancel. */
    private val downloadJobs = ConcurrentHashMap<String, Job>()

    /** Download id -> source tab id (in memory only; discard protection). */
    private val downloadTabIds = ConcurrentHashMap<String, String>()

    /** Download id -> cookie profile (incognito wipe waits for these). */
    private val downloadCookieProfiles =
        ConcurrentHashMap<String, DownloadCookieProfile>()

    /** Serializes discard passes so two triggers cannot race a restore. */
    private val discardMutex = Mutex()
    private val downloadCalls = ConcurrentHashMap<String, Call>()
    private val _waitingForUser = MutableStateFlow<BrowserWaiting?>(null)
    /** Non-null while the agent waits for the user; the chat screen shows this as a banner. */
    val waitingForUser: StateFlow<BrowserWaiting?> = _waitingForUser.asStateFlow()
    private val _loginManualTyping = MutableStateFlow(false)
    /** User chose "I'll type it myself": gate stays shut until they tap Done. */
    val loginManualTyping: StateFlow<Boolean> = _loginManualTyping.asStateFlow()
    private val _fullscreenView = MutableStateFlow<android.view.View?>(null)
    private var fullscreenTabId: String? = null
    val fullscreenView: StateFlow<android.view.View?> = _fullscreenView.asStateFlow()
    private var fullscreenExit: (() -> Unit)? = null
    private val _findResult = MutableStateFlow<Pair<Int, Int>?>(null)
    val findResult: StateFlow<Pair<Int, Int>?> = _findResult.asStateFlow()

    private val _selectedTextForAi = MutableStateFlow<String?>(null)
    /**
     * Text the user picked with "Send to AI" in the page's own
     * text-selection toolbar (brief §7). UI-owned: the browser screen
     * consumes it into the same brief popup the element picker uses.
     * No model involvement, no checkpoint, no audit entry.
     */
    val selectedTextForAi: StateFlow<String?> = _selectedTextForAi.asStateFlow()

    private val tabsMap = linkedMapOf<String, TabState>()
    private var incognitoProfileName: String? = null
    private val closedTabs = ArrayDeque<PersistedTab>()
    val incognitoSupported: Boolean get() = IncognitoProfiles.supported()
    private val drivers = mutableMapOf<String, BrowserDriver>()

    // Page dialogs / permission asks queue FIFO (audit A20): a second
    // ask never overwrites the first, and the head auto-answers "no"
    // after approvalTimeoutMs so a page can never hang the agent.
    private val jsDialogQueue = ArrayDeque<JsDialogAsk>()
    private val permissionQueue = ArrayDeque<PermissionAsk>()
    private val geolocationQueue = ArrayDeque<GeolocationAsk>()
    private val safeBrowsingQueue = ArrayDeque<SafeBrowsingAsk>()
    private val fileChooserQueue = ArrayDeque<FileChooserAsk>()
    private var dialogTimeoutJob: Job? = null
    private var viewedTabIdInternal: String? = null
    private var agentTabIdInternal: String? = null

    private var stepCounter = 0

    /**
     * Run identity of the agent run that last called a web tool, and
     * the run the user pressed Stop on (12/12/2026). Stop ends THAT
     * run; a later run (new Main turn / new delegation) restarts the
     * session instead of inheriting a dead Stopped state.
     */
    private var lastAgentRunKey: String? = null
    private var stoppedForRunKey: String? = null

    /** Chat the current/last agent run belongs to (waiting-banner routing only;
     *  tab ownership is by origin, not by chat — batch 3). */
    private var currentConversationId: String? = null
    /** One-shot explanation for the next agent result: run-start glance,
     *  a tab switch away from the user's private tab, a created AI tab. */
    private var agentTabNotice: String? = null
    /** User took over and has not handed back: agent stays paused even across runs. */
    private var takeoverActive = false
    /** A22: one browser task owner (conversation/run) + serialized operations. */
    private var browserOwnerKey: String? = null
    private var browserOwnerRunKey: String? = null
    val operationMutex = Mutex()
    /** Bumped when a task starts/ends so queued approvals for a dead task never publish. */
    @Volatile private var taskGeneration = 0
    /** One approval dialog at a time; later requests queue with their own content. */
    private val approvalMutex = Mutex()

    /**
     * Browser Stop pressed (12/12/2026): the app stops the agent run
     * that was driving (runKey "sub:<agentId>:<uuid>" or
     * "main:<turnId>"), so the agent does not burn rounds eating
     * blocked errors. Set by the app container; null in tests.
     */
    var onUserStopBrowser: ((String?) -> Unit)? = null

    /**
     * The agent's page action has just been executed — navigation
     * load issued, reload/history move started, tap/fill/scroll
     * dispatched — while the tool still waits for the page to settle
     * and snapshot (17/12/2026). Wired to the narration gate so the
     * current round's pop shows at execution, not after the settle.
     * Never signalled on the screenshot/read paths: there the pop
     * stays down until the tool finishes, so a capture cannot
     * contain it. Receives the driving run's conversation id.
     */
    var onAgentActionExecuted: ((String?) -> Unit)? = null

    private fun signalActionExecuted() {
        runCatching { onAgentActionExecuted?.invoke(currentConversationId) }
    }

    private var pausedStepIndex = 0
    private var pausedUrl = ""
    private var pausedTitle = ""
    private var timerJob: Job? = null
    private val timerLock = Any()

    /** Hosts the user approved for this task only (ApprovedOnce) — cleared per task (brief §5 layer 5). */
    private val onceApprovedHosts = mutableSetOf<String>()

    /** The login gate (see the class doc): null when no login pause is waiting. */
    private var loginGate: CompletableDeferred<LoginResolution>? = null

    /**
     * host|path|formKind already dealt with IN THIS app session only.
     * Never persisted: skipping a login once must not silently
     * suppress the pause forever (audit A06).
     */
    private val loginResolvedKeys: MutableSet<String> = mutableSetOf()

    init {
        // The pop-up and redirect log was removed completely
        // (24/12/2026); delete any copy an older version wrote.
        // Tab-under blocking itself stays.
        runCatching {
            appContext?.filesDir?.let {
                File(it, "popup_redirect_log").deleteRecursively()
            }
        }
        // Address-bar guessing needs the full IANA TLD list (B07).
        appContext?.let { TldList.load(it) }
        // Old builds persisted login skips forever; purge them so the
        // pause is never silently suppressed across restarts (A06).
        store?.clearLoginSkipKeys()
        // A download still marked RUNNING at startup was interrupted
        // by the process ending; say so instead of "Downloading…"
        // forever (B03).
        store?.downloads()
            ?.filter { it.status == DownloadStatus.RUNNING }
            ?.forEach { stale ->
                upsertDownloadRecord(
                    stale.copy(
                        status = DownloadStatus.FAILED,
                        error = "Interrupted when the app closed. Download it again.",
                    ),
                )
            }
        _downloads.value = store?.downloads().orEmpty()
        // Clean up incognito profiles orphaned by a previous process.
        store?.orphanIncognitoProfiles()?.forEach { name ->
            if (IncognitoProfiles.deleteProfile(name)) store.removeOrphanIncognitoProfile(name)
        }
        val restored = if (store?.settings()?.restoreTabs != false) {
            store?.loadSessionTabs().orEmpty().filter { it.mode != TabMode.INCOGNITO }
        } else emptyList()
        if (restored.isEmpty()) {
            val tab = TabState(newTabId())
            tabsMap[tab.id] = tab
            viewedTabIdInternal = tab.id
        } else {
            restored.sortedBy { it.order }.forEach { p ->
                val tab = TabState(p.id, p.mode)
                tab.url = p.url
                tab.title = p.title
                tab.desktopSite = p.desktopSite
                tab.ownerConversationId = p.ownerConversationId
                tab.openerTabId = p.openerTabId
                tab.lastUsedAt = p.lastUsedAt
                tab.pendingRestoreUrl = p.url.takeIf { it.isNotBlank() && it != "about:blank" }
                val stateBytes = TabStateBounds.decodeStateBytes(p.stateBase64)
                if (stateBytes != null || p.scrollX != 0 || p.scrollY != 0) {
                    tab.savedState = SavedTabState(
                        stateBytes, p.scrollX, p.scrollY, formJson = null, url = p.url,
                    )
                }
                tabsMap[tab.id] = tab
            }
            // Opener survives restart only when the opener tab
            // itself was restored; a dangling id makes a root tab.
            tabsMap.values.forEach { tab ->
                tab.openerTabId = OpenerPolicy.validOpener(
                    tab.openerTabId, tab.id, tabsMap.keys.toSet(),
                )
            }
            viewedTabIdInternal = restored.firstOrNull { it.isActive }?.id ?: tabsMap.keys.first()
            agentTabIdInternal = tabsMap.values
                .filter { it.mode == TabMode.AI_COLLAB }
                .maxByOrNull { it.lastUsedAt }?.id
        }
        updateTabsFlow()
        // Keyboard state gate follows ownership (Duy, 22/12/2026):
        // agent driving suppresses the IME for the whole state,
        // Take over / user driving releases it.
        scope.launch {
            _ownership.collect { syncKeyboardGate() }
        }
        // One waiting signal for chat + browser: login, approvals and
        // page dialogs all mean "the agent needs the user" (A07).
        scope.launch {
            combine(
                combine(
                    passwordController.boxesFlow, _pendingScriptApproval,
                    _pendingSiteApproval,
                    _pendingSensitiveApproval, _jsDialogAsk,
                ) { login, script, site, sensitive, js ->
                    listOf(login, script, site, sensitive, js)
                },
                combine(
                    _downloadFolderAsk, _pendingDownloadApproval, _pendingUserScriptApproval,
                ) { a, b, c -> Triple(a, b, c) },
                combine(
                    _permissionAsk, _geolocationAsk, _fileChooserAsk, _externalLink,
                ) { a, b, c, d -> listOf(a, b, c, d) },
            ) { parts, downloadPair, promptParts ->
                val downloadAsk = downloadPair.first
                val downloadApproval = downloadPair.second
                val userScriptApproval = downloadPair.third
                val login = (parts[0] as Map<*, *>).values
                    .filterIsInstance<PasswordBox>()
                    .firstOrNull { it.agentWaiting }
                val script = parts[1] as ScriptApprovalRequest?
                val site = parts[2] as SiteApprovalRequest?
                val sensitive = parts[3] as SensitiveApprovalRequest?
                val js = parts[4] as JsDialogAsk?
                val permission = promptParts[0] as PermissionAsk?
                val geolocation = promptParts[1] as GeolocationAsk?
                val fileChooser = promptParts[2] as FileChooserAsk?
                val external = promptParts[3] as String?
                when {
                    downloadAsk != null -> BrowserWaiting(
                        "A download is waiting for you to choose where to save " +
                            "\"${downloadAsk.fileName}\".",
                        currentConversationId,
                    )
                    downloadApproval != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to download " +
                            "\"${downloadApproval.fileName}\" from ${downloadApproval.host}.",
                        currentConversationId,
                    )
                    login != null -> BrowserWaiting(
                        "The web agent is waiting for you to sign in to ${login.host}.",
                        currentConversationId,
                    )
                    userScriptApproval != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to save the script " +
                            "\"${userScriptApproval.draft.name}\".",
                        currentConversationId,
                    )
                    script != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to run a script.",
                        currentConversationId,
                    )
                    site != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to open ${site.host}.",
                        currentConversationId,
                    )
                    sensitive != null -> BrowserWaiting(
                        "The web agent is waiting for your approval: ${sensitive.actionLabel}",
                        currentConversationId,
                    )
                    js != null -> BrowserWaiting(
                        "A page dialog is waiting for your answer.",
                        currentConversationId,
                    )
                    permission != null -> BrowserWaiting(
                        "A site is waiting for your permission answer.",
                        currentConversationId,
                    )
                    geolocation != null -> BrowserWaiting(
                        "A site is waiting for your location permission answer.",
                        currentConversationId,
                    )
                    fileChooser != null -> BrowserWaiting(
                        "The page is waiting for you to choose a file.",
                        currentConversationId,
                    )
                    external != null -> BrowserWaiting(
                        "A link is waiting for your answer before opening another app.",
                        currentConversationId,
                    )
                    else -> null
                }
            }.collect { _waitingForUser.value = it }
        }
    }

    fun browserSettings(): BrowserSettings = store?.settings() ?: BrowserSettings()

    fun autoScreenshotAfterMotionConfig(): AutoScreenshotAfterMotionConfig =
        AutoScreenshotAfterMotionPolicy.config(browserSettings())

    /**
     * One page-quiet check for the verification screenshot: loaded,
     * real viewport, DOM quiet for the usual settle window. An
     * unreadable probe is not quiet — unknown never counts as settled.
     */
    suspend fun verificationPageQuiet(): Boolean {
        val tab = agentTab() ?: return false
        val state = probePageState(tab) ?: return false
        return SnapshotReadiness.settled(
            state.loaded, state.quietMs, settleQuietMs,
            state.viewportWidth, state.viewportHeight,
        )
    }

    fun quickBatchActionEnabled(): Boolean =
        browserSettings().quickBatchActionEnabled

    /** AI action checker switch (Browser settings > Agent). */
    fun actionCheckerEnabled(): Boolean =
        browserSettings().actionCheckerEnabled

    /**
     * True when [host] already has a send/submit grant (expiry
     * applied by the store). The gray-action checker reads this
     * so its "ordinary" verdict never grants rights on a new
     * site; the user is asked there instead.
     */
    fun hasSendGrant(host: String): Boolean {
        val norm = normalizeBrowserHost(host)
        return norm.isNotBlank() && HostFamily.matches(
            norm,
            store?.sendGrantHosts() ?: emptySet(),
            store?.sendGrantSubdomainRoots() ?: emptySet(),
        )
    }

    fun hasFillGrant(host: String): Boolean {
        val norm = normalizeBrowserHost(host)
        return norm.isNotBlank() && HostFamily.matches(
            norm,
            store?.fillGrantHosts() ?: emptySet(),
            store?.fillGrantSubdomainRoots() ?: emptySet(),
        )
    }

    fun fieldFillingRules(): List<FieldFillingRule> =
        store?.fieldFillingRules() ?: emptyList()

    fun saveFieldFillingRule(rule: FieldFillingRule) {
        store?.saveFieldFillingRule(rule)
    }

    fun deleteFieldFillingRule(id: String) {
        store?.deleteFieldFillingRule(id)
    }

    suspend fun focusedField(): FieldIdentity? {
        val tab = agentTab() ?: return null
        return runCatching { driverFor(tab).focusedField() }.getOrNull()
    }

    /**
     * Start deferring after-action work for one quick web_batch.
     * Captures the event baseline on the current AI tab when one
     * exists; a batch that first creates/opens its tab simply has
     * no baseline, and the final snapshot reports the page as it
     * stands (popup/download lines still drain there).
     */
    suspend fun beginQuickBatch() {
        if (quickBatchActive) return
        val tab = agentTab()
        // Capture first, flip the flag last: a failed or
        // cancelled baseline probe must not leave the session
        // deferring after-action work for later ordinary tools.
        val context = if (tab == null) {
            null
        } else {
            QuickBatchContext(
                baseline = captureActionBaseline(tab),
                clipboardWatch = ClipboardWatch(appContext),
                urlBefore = runCatching { driverFor(tab).currentUrl() }
                    .getOrDefault(tab.url),
            )
        }
        quickBatchContext = context
        quickBatchActive = true
    }

    /** Drop quick-batch state without a snapshot (cancellation). */
    fun cancelQuickBatch() {
        quickBatchContext?.clipboardWatch?.stop()
        quickBatchContext = null
        quickBatchActive = false
    }

    /**
     * The one after-action for a whole quick batch: settle once,
     * check the final page — including a delayed move to a site
     * the user has not approved, which asks exactly as a normal
     * action's after-action would — then return the full final
     * snapshot. Popup, download, overlay, media and permission
     * lines accumulated during the batch drain into this
     * snapshot, so deferring never silently loses them.
     */
    suspend fun settleAfterQuickBatch(): BrowserSnapshot {
        val context = quickBatchContext
        quickBatchContext = null
        quickBatchActive = false
        try {
            awaitAgentDriving()?.let { return errorSnapshot(it) }
            ensureAgentTask(createTabIfMissing = false)
            val tab = agentTab() ?: return noAiTabSnapshot()
            val settle = settleForRead(tab)
            val urlAfter = runCatching { driverFor(tab).currentUrl() }
                .getOrDefault(tab.url)
            val hostAfter = hostOf(urlAfter)
            // Ask only for a move to a new host, exactly as a
            // normal action's after-action does; staying on the
            // starting host never re-asks. No baseline means the
            // tab/page was opened during the batch, whose target
            // was already approved, so an unapproved final host
            // there is a redirect that still needs its own ask.
            val hostBefore = context?.let { hostOf(it.urlBefore) }
            if (hostAfter.isNotBlank() && hostAfter != hostBefore &&
                !isHostApproved(hostAfter)
            ) {
                when (requestSiteApproval(hostAfter)) {
                    SiteApproval.Denied -> {
                        runCatching { driverFor(tab).goBack() }
                        return errorSnapshot(
                            "The batch was delivered and led to " +
                                "$hostAfter. " + siteDeniedMessage(hostAfter),
                        )
                    }
                    else -> Unit
                }
            }
            val navigated = context == null ||
                (urlAfter.isNotBlank() && urlAfter != context.urlBefore)
            val mediaNote = if (navigated) {
                runCatching { driverFor(tab).autoPlayGatedMedia() }
                    .getOrNull()
            } else {
                null
            }
            val actionEvents = if (context == null) {
                emptyList()
            } else {
                ActionEventDiff.diff(
                    context.baseline,
                    captureActionBaseline(tab),
                    clipboardListenerFired = context.clipboardWatch.fired,
                )
            }
            val note = listOfNotNull(
                if (context != null && navigated) {
                    "navigated: ${context.urlBefore} -> $urlAfter"
                } else {
                    null
                },
                mediaNote,
            ).joinToString("\n").ifBlank { null }
            return scanCurrentTab(
                "batch" to null,
                settle = settle,
                note = note,
                forceFull = true,
                actionEvents = actionEvents,
                deliveredAction = true,
            )
        } finally {
            context?.clipboardWatch?.stop()
        }
    }

    /**
     * Run the last step of a normal batch with its snapshot
     * forced full (see [forceFullNextSnapshot]). The flag is
     * always cleared afterwards, even when the step reads text
     * or fails before any scan.
     */
    suspend fun <T> withFullFinalBatchSnapshot(
        block: suspend () -> T,
    ): T {
        forceFullNextSnapshot = true
        try {
            return block()
        } finally {
            forceFullNextSnapshot = false
        }
    }

    /**
     * Fresh targeted check of one ref during a quick batch (see
     * the gateway contract). The snapshot entry's selector is
     * probed as the page is now; label/type/locked come from
     * that probe, everything else from the snapshot entry. Null
     * outside a quick batch or when the driver cannot probe.
     */
    suspend fun freshRef(ref: Int): FreshRef? {
        if (!quickBatchActive) return null
        val tab = agentTab() ?: return FreshRef(exists = false, entry = null)
        val entry = currentRefs().firstOrNull { it.ref == ref }
            ?: return FreshRef(exists = false, entry = null)
        val probe = driverFor(tab).probeRefElement(entry.element.selector)
            ?: return null
        if (!probe.exists) return FreshRef(exists = false, entry = null)
        return FreshRef(
            exists = true,
            entry = entry.copy(
                element = entry.element.copy(
                    label = probe.label.ifBlank { entry.element.label },
                    type = probe.type.ifBlank { entry.element.type },
                    isPassword = probe.sensitiveKind == "password",
                    isLocked = probe.locked,
                    sensitiveKind = probe.sensitiveKind,
                    placeholder = probe.identity.placeholder
                        .ifBlank { entry.element.placeholder },
                    fieldName = probe.identity.name
                        .ifBlank { entry.element.fieldName },
                    fieldId = probe.identity.id
                        .ifBlank { entry.element.fieldId },
                    ariaLabel = probe.identity.ariaLabel
                        .ifBlank { entry.element.ariaLabel },
                    autocomplete = probe.identity.autocomplete
                        .ifBlank { entry.element.autocomplete },
                ),
            ),
        )
    }

    /**
     * Lightweight delivered-step snapshot for a quick batch: the
     * action happened and its cheap checks passed, but no settle
     * or page snapshot was taken — that is the batch-end
     * after-action's job, and the state line says so plainly.
     */
    private suspend fun quickDeliveredSnapshot(
        tab: TabState,
        url: String,
        title: String,
        note: String?,
        effect: BrowserEffect,
        changed: Boolean = false,
    ): BrowserSnapshot = BrowserSnapshot(
        url = url,
        title = title,
        snapshotText = "",
        changed = changed,
        error = null,
        tabs = tabs.value,
        stateLine = "state: quick batch action delivered; page settle " +
            "and snapshot deferred to the end of the batch",
        note = note,
        tabId = tab.id,
        effect = effect,
        // Real presentation, probed cheaply — never a guessed
        // "detached" for a tab the user may be looking at.
        presentation = runCatching { driverFor(tab).presentation() }
            .getOrDefault(BrowserPresentation.DETACHED),
    )

    /** Where saved scripts live: the injected store, else the browser store. */
    private val scriptStore: UserScriptStore? get() = userScriptStore ?: store

    // ---------- Auto-run saved scripts ----------
    // A script the user switched on for auto-run fires by itself
    // on matching page loads (see AutoRunScripts): early ones as
    // document-start registrations on each tab's driver, after-
    // load ones from the Finished event, and both again when an
    // in-page (SPA) navigation lands on a new page. No AI round,
    // no approval dialog — enabling auto-run in Saved scripts
    // was the approval. Incognito tabs never auto-run.

    /** Token the in-page wrapper reports with; the page cannot read it. */
    private val autoRunToken: String by lazy { UUID.randomUUID().toString() }

    private val autoRunCheckpoint: (String, String) -> String? = { code, origin ->
        (ScriptCheckpoint.check(code, origin) as? CheckpointResult.Blocked)?.reason
    }

    /** Registration cache: driverFor re-asserts on every hand-out. */
    @Volatile
    private var autoRunCacheKey: String? = null

    @Volatile
    private var autoRunCache: List<AutoRunScripts.EarlyRegistration> = emptyList()

    /**
     * Early document-start registrations for a tab of [mode].
     * Incognito gets none. A script whose checkpoint verdict
     * blocks an origin variant simply has no registration for
     * that variant; the store UI names the cause.
     */
    internal fun earlyAutoRunRegistrations(
        mode: TabMode,
    ): List<AutoRunScripts.EarlyRegistration> {
        if (mode == TabMode.INCOGNITO) return emptyList()
        val scripts = scriptStore?.list().orEmpty()
            .filter {
                it.autoRun && it.enabled &&
                    ScriptApproval.state(it, System.currentTimeMillis()) ==
                    ScriptApprovalState.CURRENT &&
                    it.autoRunTiming == AutoRunTiming.EARLY &&
                    AutoRunScripts.blocker(it) == null
            }
        if (scripts.isEmpty()) return emptyList()
        val scopeLevel = browserSettings().scriptScope
        val allowlist = adBlockAllowlist()
        val key = buildString {
            append(scopeLevel.name).append('|')
            append(allowlist.sorted().joinToString(",")).append('|')
            scripts.forEach { script ->
                append(script.id).append(':')
                    .append(script.code.hashCode()).append(':')
                    .append(script.sites.joinToString(",")).append(':')
                    .append(script.allSites).append(';')
            }
        }
        if (key == autoRunCacheKey) return autoRunCache
        val registrations = scripts.flatMap { script ->
            val js = AutoRunScripts.runJs(
                script = script,
                adBlockAllowlist = allowlist,
                scopeLevel = scopeLevel,
                token = autoRunToken,
                trigger = "load",
                reportStarted = true,
            )
            AutoRunScripts.originVariants(script)
                .filter { (_, origin) ->
                    autoRunCheckpoint(
                        AutoRunScripts.wrappedCode(script), origin,
                    ) == null
                }
                .map { (originRules, _) ->
                    AutoRunScripts.EarlyRegistration(script.id, js, originRules)
                }
        }
        autoRunCacheKey = key
        autoRunCache = registrations
        return registrations
    }

    /**
     * Re-assert auto-run registrations on every live driver
     * after the store, the script-scope setting or the ad-block
     * allowlist changed. With [stopCurrentRuns], runs already
     * living on open pages whose script is no longer auto-run
     * eligible (switched off, disabled, deleted, edited into a
     * blocked shape, or the scope level changed) have their
     * timers and observers stopped at once, not at next load.
     */
    fun refreshAutoRunScripts(stopCurrentRuns: Boolean = false) {
        drivers.values.filterIsInstance<WebViewDriver>()
            .forEach { it.applyAutoRunScripts() }
        if (!stopCurrentRuns) return
        val scripts = scriptStore?.list().orEmpty()
        val eligible = scripts.filter {
            it.autoRun && it.enabled && AutoRunScripts.blocker(it) == null
        }.associateBy { it.id }
        val allowlist = adBlockAllowlist()
        for (tab in tabsMap.values) {
            if (tab.mode == TabMode.INCOGNITO) continue
            val page = tab.autoRunPage ?: continue
            val driver = drivers[tab.id] ?: continue
            val host = AddressInput.hostOf(tab.url)
            // Every script id that ever ran here is in autoRunRanIds;
            // stop the ones no longer eligible on this page. Ids are
            // also swept for scripts deleted from the store entirely,
            // and for all-sites runs on a site just exempted from
            // ad blocking.
            val toStop = tab.autoRunRanIds.filter { scriptId ->
                val script = eligible[scriptId]
                script == null ||
                    (script.allSites && AdBlock.isAllowlisted(host, allowlist))
            }
            if (toStop.isEmpty()) continue
            scope.launch {
                toStop.forEach { scriptId ->
                    runCatching {
                        driver.evaluateJs(
                            ScriptLifetime.stopGuardJs("autorun-$scriptId|$page"),
                            3_000,
                        )
                    }
                }
            }
        }
    }

    /** Stop every auto-run run living on open pages (script scope changed). */
    private fun stopAllAutoRunRuns() {
        for (tab in tabsMap.values) {
            if (tab.mode == TabMode.INCOGNITO) continue
            val page = tab.autoRunPage ?: continue
            val driver = drivers[tab.id] ?: continue
            val ids = tab.autoRunRanIds.toList()
            if (ids.isEmpty()) continue
            scope.launch {
                ids.forEach { scriptId ->
                    runCatching {
                        driver.evaluateJs(
                            ScriptLifetime.stopGuardJs("autorun-$scriptId|$page"),
                            3_000,
                        )
                    }
                }
            }
        }
    }

    private fun auditAutoRun(
        action: String,
        script: UserScript,
        host: String,
        trigger: String,
        extra: Map<String, String> = emptyMap(),
    ) {
        auditLog.log(
            sessionId, action,
            mapOf(
                "name" to script.name,
                "host" to host,
                "timing" to script.autoRunTiming.name.lowercase(),
                "trigger" to trigger,
            ) + extra,
        )
    }

    /**
     * Log why a matching auto-run script will not fire on this
     * load (allowlist, Cloudflare, protected site, checkpoint),
     * once per script/host/reason until the host changes — a
     * redirect chain must not spam the audit log.
     */
    private fun logAutoRunSkips(
        tab: TabState,
        url: String,
        timing: AutoRunTiming?,
        trigger: String,
    ) {
        if (tab.mode == TabMode.INCOGNITO) return
        val host = AddressInput.hostOf(url)
        val decisions = AutoRunScripts.decisions(
            scripts = scriptStore?.list().orEmpty(),
            url = url,
            timing = timing,
            adBlockAllowlist = adBlockAllowlist(),
            check = autoRunCheckpoint,
        )
        for (decision in decisions) {
            if (decision.run) continue
            val reason = decision.skipReason ?: continue
            val key = "${decision.script.id}|$host|$reason"
            if (!tab.autoRunSkipLogged.add(key)) continue
            auditAutoRun(
                "auto_run.skipped", decision.script, host, trigger,
                mapOf("reason" to reason),
            )
        }
    }

    /**
     * Fire matching auto-run scripts on [tab] for [url] by direct
     * evaluation: after-load timing on Finished, both timings on
     * an in-page navigation to a new page. Early timing on a
     * full load is the document-start registration's job, never
     * this. The wrapper re-checks every fence in the page; the
     * return word says whether it started.
     */
    private fun fireAutoRunScripts(
        tab: TabState,
        url: String,
        timing: AutoRunTiming?,
        trigger: String,
    ) {
        if (tab.mode == TabMode.INCOGNITO) return
        val decisions = AutoRunScripts.decisions(
            scripts = scriptStore?.list().orEmpty(),
            url = url,
            timing = timing,
            adBlockAllowlist = adBlockAllowlist(),
            check = autoRunCheckpoint,
        )
        if (decisions.isEmpty()) return
        val host = AddressInput.hostOf(url)
        val driver = drivers[tab.id] ?: return
        for (decision in decisions) {
            val script = decision.script
            if (!decision.run) {
                val reason = decision.skipReason ?: continue
                val key = "${script.id}|$host|$reason"
                if (tab.autoRunSkipLogged.add(key)) {
                    auditAutoRun(
                        "auto_run.skipped", script, host, trigger,
                        mapOf("reason" to reason),
                    )
                }
                continue
            }
            if (!tab.autoRunRanIds.add(script.id)) continue
            val js = AutoRunScripts.runJs(
                script = script,
                adBlockAllowlist = adBlockAllowlist(),
                scopeLevel = browserSettings().scriptScope,
                token = autoRunToken,
                trigger = trigger,
                reportStarted = false,
            )
            scope.launch {
                val result = runCatching {
                    unquoteJsResult(driver.evaluateJs(js, 5_000))
                }.getOrElse { e ->
                    "error:${e.message ?: e.javaClass.simpleName}"
                }
                when {
                    result == "started" -> auditAutoRun(
                        "auto_run.started", script, host, trigger,
                    )
                    result.startsWith("skipped:") -> {
                        // The in-page fence saw what the Kotlin
                        // side could not (a Cloudflare form that
                        // appeared, a frame): record the cause.
                        val reason = result.removePrefix("skipped:")
                        if (reason != "already-ran") {
                            auditAutoRun(
                                "auto_run.skipped", script, host, trigger,
                                mapOf("reason" to reason),
                            )
                        }
                    }
                    else -> auditAutoRun(
                        "auto_run.error", script, host, trigger,
                        mapOf(
                            "error" to result.removePrefix("error:").take(200),
                        ),
                    )
                }
            }
        }
    }

    /**
     * One outcome report from an auto-run wrapper. Validated
     * before it reaches the audit log: token, script still
     * auto-run enabled, origin inside the script's scope, and
     * the all-sites fences. A page guessing the bridge name
     * cannot forge an entry.
     */
    private fun revokeScriptApproval(scriptId: String?, reason: String) {
        if (scriptId.isNullOrBlank()) return
        val script = scriptStore?.list()?.firstOrNull { it.id == scriptId }
            ?: return
        scriptStore?.upsert(ScriptApproval.revokedCopy(script))
        refreshAutoRunScripts(stopCurrentRuns = true)
        auditLog.log(
            sessionId, "script_approval_revoked",
            mapOf("name" to script.name, "reason" to reason),
        )
    }

    private suspend fun lockedSnapshot(driver: BrowserDriver): String? =
        runCatching {
            unquoteJsResult(driver.evaluateJs(LockedFieldGuard.snapshotJs(), 3_000))
        }.getOrNull()

    private suspend fun finishLockedGuard(
        driver: BrowserDriver,
        before: String?,
        savedScriptId: String?,
    ): String? {
        if (before == null) return null
        val changed = runCatching {
            unquoteJsResult(
                driver.evaluateJs(LockedFieldGuard.clearChangedJs(before), 3_000),
            ).toIntOrNull() ?: 0
        }.getOrDefault(0)
        if (changed <= 0) return null
        revokeScriptApproval(savedScriptId, "locked field changed")
        _notice.value = BrowserNotice(
            "A script changed a locked field. The field was cleared" +
                if (savedScriptId.isNullOrBlank()) {
                    "."
                } else {
                    " and the script approval was revoked."
                },
        )
        auditLog.log(
            sessionId, "script_locked_field_changed",
            mapOf("fields" to changed.toString()),
        )
        return "Warning: the script changed $changed locked field(s). " +
            "The field was cleared" +
            if (savedScriptId.isNullOrBlank()) {
                "."
            } else {
                " and the script approval was revoked."
            }
    }

    private fun onAutoRunReport(tab: TabState, json: String, originHost: String) {
        if (tab.mode == TabMode.INCOGNITO) return
        val report = AutoRunScripts.parseReport(json) ?: return
        if (report.token != autoRunToken) return
        val script = scriptStore?.list()
            ?.firstOrNull { it.id == report.scriptId } ?: return
        if (report.outcome != "locked_changed" &&
            (!script.autoRun || !script.enabled)
        ) return
        if (originHost.isBlank()) return
        if (!UserScripts.matchesScope(script, "https://$originHost/")) return
        if (script.allSites) {
            if (AdBlock.isAllowlisted(originHost, adBlockAllowlist())) return
            if (AdBlock.isNeverBlock(originHost)) return
        }
        if (CloudflareChallenge.isChallengeHost(originHost)) return
        if (report.outcome == "started") {
            tab.autoRunRanIds += script.id
        }
        if (report.outcome == "locked_changed") {
            revokeScriptApproval(script.id, "locked field changed")
            _notice.value = BrowserNotice(
                "A script changed a locked field. The field was cleared " +
                    "and the script approval was revoked.",
            )
        }
        auditAutoRun(
            "auto_run.${report.outcome}", script, originHost,
            report.trigger.ifBlank { "load" },
            if (report.error.isNotBlank()) {
                mapOf("error" to report.error)
            } else {
                emptyMap()
            },
        )
    }

    /**
     * Background playback controller (screen off / multitasking).
     * Null in unit tests (no app context). Event-based: a tab's
     * media signal probes only that tab; never touches ownership.
     */
    val backgroundMedia: BrowserBackgroundMedia? by lazy {
        appContext?.let { ctx ->
        BrowserBackgroundMedia(
            context = ctx,
            isEnabled = { backgroundPlaybackEnabled },
            probeTab = { tabId -> probePageMedia(tabId) },
            probeAllTabs = { probeAllPageMedia() },
            controlTab = { tabId, control, seekSec -> controlPageMedia(tabId, control, seekSec) },
            setFakeVisibility = { tabId, on ->
                // JS fake visibility tells the PAGE it is on screen;
                // window keep-visible stops Chromium itself pausing
                // the media when the window goes GONE / the view is
                // detached. Both follow the playing target only.
                drivers[tabId]?.setBackgroundPlaybackKeepVisible(on)
                drivers[tabId]?.evaluateJs(fakeVisibilityJs(on))
                Unit
            },
        )
        }
    }

    /** Probe ONE tab for started media (its media signal / control). */
    private suspend fun probePageMedia(tabId: String): PageMedia? {
        val tab = tabsMap[tabId] ?: return null
        val driver = drivers[tabId] ?: return null
        val raw = runCatching { driver.evaluateJs(MEDIA_PROBE_JS) }.getOrNull()
            ?: return null
        return parsePageMediaProbe(
            json = unquoteJsResult(raw),
            tabId = tab.id,
            incognito = tab.mode == TabMode.INCOGNITO,
            host = AddressInput.hostOf(tab.url),
        )
    }

    /**
     * Probe every loaded tab once. Only for the setting being
     * switched on while media may already be playing — the
     * steady state is per-tab signals, never a periodic sweep.
     */
    private suspend fun probeAllPageMedia(): List<PageMedia> =
        tabsMap.keys.mapNotNull { probePageMedia(it) }

    /**
     * Page media just started/stopped (or metadata arrived). On
     * start, arm keep-visible synchronously — before any
     * Browser->chat detach can reach Chromium — then let the
     * controller probe this tab and reconcile (fake visibility,
     * service, wake lock). On stop, only reconcile: the decision
     * path disarms, so seek/track changes do not flicker.
     */
    private fun onMediaPlaybackSignal(tab: TabState, playing: Boolean) {
        if (!backgroundPlaybackEnabled) return
        if (playing) drivers[tab.id]?.setBackgroundPlaybackKeepVisible(true)
        backgroundMedia?.onPlaybackSignal(tab.id, playing)
        if (!playing) scheduleDiscardPass()
    }

    /** Notification / lock-screen control into the page. */
    private suspend fun controlPageMedia(tabId: String, control: MediaControl, seekSec: Double?) {
        val driver = drivers[tabId] ?: return
        if (control == MediaControl.PAUSE || control == MediaControl.STOP) {
            driver.noteExplicitUserMediaPause()
        }
        when (control) {
            MediaControl.NEXT ->
                driver.dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
            MediaControl.PREVIOUS ->
                driver.dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            else -> driver.evaluateJs(mediaControlJs(control, seekSec))
        }
    }

    fun saveBrowserSettings(settings: BrowserSettings) {
        val backgroundWasEnabled = browserSettings().backgroundPlayback
        val scriptScopeWas = browserSettings().scriptScope
        store?.saveSettings(settings)
        passwordController.settingsChanged(settings)
        cachedGateSettings = settings
        backgroundPlaybackEnabled = settings.backgroundPlayback
        if (!settings.backgroundPlayback) {
            backgroundMedia?.stopAll()
        } else if (!backgroundWasEnabled) {
            // Switched on while media may already be playing:
            // signals were ignored while off, so reconcile once.
            backgroundMedia?.refreshAll()
        }
        drivers.entries.forEach { (tabId, driver) ->
            val mode = tabsMap[tabId]?.mode ?: TabMode.USER
            driver.setMediaAutoplayPolicy(
                mediaAutoplayPolicy(mode, settings.videoAutoplay),
            )
        }
        drivers.values.filterIsInstance<WebViewDriver>().forEach { d ->
            d.userAgentChoice = settings.userAgent
            d.textZoom = settings.textZoom
            d.forceEnableZoom = settings.forceEnableZoom
            d.blockThirdPartyCookies = settings.blockThirdPartyCookies
            d.privacyMode = settings.privacyMode
            d.passwordOfferEnabled = settings.offerToSavePasswords
            d.passwordAutofillEnabled = settings.passwordAutofill
            d.applyPasswordCapture()
            d.blockPopups = settings.blockPopups
            d.youtubeAdBlock = settings.youtubeAdBlock
            d.adBlockEnabled = settings.adBlock
            d.hideNotices = AdBlockingPolicy.effectiveHideNotices(
                settings.adBlock, settings.hideNotices,
            )
            d.typingSimulationEnabled = settings.typingSimulationEnabled
            d.autoTypingGapSpeedMultiplier = settings.autoTypingGapSpeedMultiplier
            d.autoTypingHesitationSpeedMultiplier =
                settings.autoTypingHesitationSpeedMultiplier
            d.applyDisplaySettings()
            d.applyYouTubeAdBlock()
            d.applyAdBlock()
            d.applyPrivacySettings()
        }
        // Script-scope level is baked into auto-run registrations;
        // a change re-registers for the next load and stops runs
        // living under the old level on open pages.
        refreshAutoRunScripts()
        if (settings.scriptScope != scriptScopeWas) stopAllAutoRunRuns()
    }

    private fun persistSession() {
        val st = store ?: return
        st.saveSessionTabs(
            tabsMap.values.mapIndexed { index, tab ->
                PersistedTab(
                    id = tab.id, url = tab.url, title = tab.title, mode = tab.mode,
                    order = index, lastUsedAt = tab.lastUsedAt,
                    desktopSite = tab.desktopSite, isActive = tab.id == viewedTabIdInternal,
                    ownerConversationId = tab.ownerConversationId,
                    // State bytes persist for normal tabs only;
                    // incognito state and form values never do.
                    stateBase64 = if (tab.mode == TabMode.INCOGNITO) null
                        else tab.encodedSavedState(),
                    scrollX = if (tab.mode == TabMode.INCOGNITO) 0
                        else tab.savedState?.scrollX ?: 0,
                    scrollY = if (tab.mode == TabMode.INCOGNITO) 0
                        else tab.savedState?.scrollY ?: 0,
                    openerTabId = tab.openerTabId,
                )
            },
        )
    }

    // ---------- Tabs / drivers ----------

    private fun newTabId(): String = UUID.randomUUID().toString().take(8)

    private fun viewedTab(): TabState? = viewedTabIdInternal?.let { tabsMap[it] }

    private fun driverFor(tab: TabState): BrowserDriver =
        drivers.getOrPut(tab.id) {
            val profile = if (tab.mode == TabMode.INCOGNITO) incognitoProfile() else null
            profileDriverFactory?.invoke(profile) ?: driverFactory()
        }.also { driver ->
            // C1: the media rule follows the tab mode and is set on
            // every driver hand-out, which always happens before a
            // load (navigate/reload/restore all go through here).
            driver.setMediaAutoplayPolicy(
                mediaAutoplayPolicy(tab.mode, browserSettings().videoAutoplay),
            )
            driver.setAgentDriving(
                _ownership.value == BrowserOwnership.AgentDriving ||
                    _ownership.value == BrowserOwnership.CheckingChanges,
            )
            if (driver is WebViewDriver) {
                val settings = browserSettings()
                driver.desktopSite = tab.desktopSite || settings.desktopDefault
                driver.userAgentChoice = settings.userAgent
                driver.textZoom = settings.textZoom
                driver.forceEnableZoom = settings.forceEnableZoom
                driver.blockThirdPartyCookies = settings.blockThirdPartyCookies
                driver.privacyMode = settings.privacyMode
                driver.passwordOfferEnabled =
                    settings.offerToSavePasswords
                driver.passwordAutofillEnabled = settings.passwordAutofill
                driver.onPasswordMessage = { json, token, scheme, host, port ->
                    onPasswordPageMessage(tab, json, token, scheme, host, port)
                }
                driver.applyPasswordCapture()
                driver.strictWhitelistProvider = {
                    store?.strictWhitelistHosts() ?: emptySet()
                }
                driver.blockPopups = settings.blockPopups
                driver.youtubeAdBlock = settings.youtubeAdBlock
                driver.adBlockEnabled = settings.adBlock
                driver.hideNotices = AdBlockingPolicy.effectiveHideNotices(
                    settings.adBlock, settings.hideNotices,
                )
                driver.typingSimulationEnabled = settings.typingSimulationEnabled
                driver.autoTypingGapSpeedMultiplier = settings.autoTypingGapSpeedMultiplier
                driver.autoTypingHesitationSpeedMultiplier =
                    settings.autoTypingHesitationSpeedMultiplier
                driver.onAgentTap = { x, y ->
                    _agentTapIndicator.value =
                        AgentTapIndicator(tab.id, x, y, ++agentTapSeq, System.currentTimeMillis())
                }
                driver.adBlockAllowlistProvider = { adBlockAllowlist() }
                driver.popupAllowlistProvider = { popupAllowedHostsFor(tab.mode) }
                driver.onCreatePopupTab = { userGesture, agentGesture ->
                    createPopupTab(tab, userGesture, agentGesture)
                }
                // Redirect gate (chunk 3): hold a main-frame GET
                // navigation to an unapproved host in an AI tab
                // while the agent drives, ask, then load.
                driver.redirectGate = { url -> shouldHoldRedirect(tab, url) }
                driver.onRedirectHeld = { url -> onRedirectHeld(tab, url) }
                // Tab-under gate: one tap, one outside action.
                driver.tabUnderHandler = { attempt ->
                    onTabUnderAttempt(tab, attempt)
                }
                driver.onSendSelectedText = { text ->
                    if (text.isNotBlank()) _selectedTextForAi.value = text
                }
                driver.onEvent = { event -> onDriverEvent(tab.id, event) }
                driver.onPermissionAsk = { ask -> onPermissionAsk(tab, ask) }
                driver.onGeolocationAsk = { ask -> onGeolocationAsk(tab, ask) }
                driver.onSafeBrowsingAsk = { ask ->
                    ask.tabId = tab.id
                    safeBrowsingQueue.addLast(ask)
                    publishDialogHeads()
                }
                driver.onFileChooserAsk = { ask ->
                    ask.tabId = tab.id
                    if (tab.mode == TabMode.AI_COLLAB) {
                        // Agent uploads come only from its playground
                        // (Duy, 20/12/2026): never the system picker.
                        ask.result(null)
                        appendNotice(
                            "The page asked for a file. Upload with web_upload " +
                                "using a path inside your playground; files outside " +
                                "the playground cannot be uploaded.",
                        )
                    } else {
                        enqueueFileChooserAsk(ask)
                    }
                }
                driver.onJsDialogAsk = { ask -> ask.tabId = tab.id; enqueueJsDialogAsk(ask) }
                driver.onConsoleMessage = { level, message, source, line ->
                    onPageConsole(tab, level, message, source, line)
                }
                driver.onMediaPlaybackSignal = { playing ->
                    onMediaPlaybackSignal(tab, playing)
                }
                // Auto-run follows the tab mode: incognito tabs
                // get no registrations, and a mode change is
                // re-asserted here before the next load.
                driver.autoRunProvider = { earlyAutoRunRegistrations(tab.mode) }
                driver.onAutoRunReport = { json, originHost ->
                    onAutoRunReport(tab, json, originHost)
                }
                driver.applyAutoRunScripts()
            }
        }


    // ---------- Tab discard / restore (bounded live WebViews) ----------
    // Only TabDiscardPolicy.MAX_LIVE_WEBVIEWS tabs keep a live
    // WebView. Least-recently-used inactive tabs are discarded:
    // bounded state saved (history bytes, scroll, ordinary form
    // values), WebView destroyed, metadata kept. Switching to a
    // discarded tab or the agent using it restores it
    // transparently. Protected tabs (viewed, agent task, media
    // playing, recording, pending ask, download/upload, virtual
    // screen, fullscreen, loading, popup watch) are never
    // discarded, even if protection alone exceeds the limit.
    // Incognito tabs discard like others but restore inside the
    // same incognito profile; their state is memory-only, and
    // the profile is wiped only when no incognito tab remains
    // (wipeIncognitoIfUnused, unchanged).

    /** Why [tab] must not be discarded now, or null when it may be. */
    private fun tabProtectReason(tab: TabState): TabProtectReason? {
        val driver = drivers[tab.id]
        return when {
            tab.id == viewedTabIdInternal -> TabProtectReason.VIEWED
            tab.id == fullscreenTabId -> TabProtectReason.FULLSCREEN
            _motionRecording.value?.tabId == tab.id -> TabProtectReason.RECORDING
            driver?.mediaKeepAlive == true ||
                backgroundMedia?.playingTabIds()?.contains(tab.id) == true ->
                TabProtectReason.MEDIA_PLAYING
            tab.id == agentTabIdInternal && (
                _taskBrief.value != null ||
                    _ownership.value == BrowserOwnership.AgentDriving ||
                    _ownership.value == BrowserOwnership.CheckingChanges ||
                    passwordController.hasBoxOrPending(tab.id) ||
                    _pendingScriptApproval.value != null ||
                    _pendingSiteApproval.value != null ||
                    _pendingSensitiveApproval.value != null ||
                    _pendingUserScriptApproval.value != null ||
                    _pendingDownloadApproval.value != null
                ) -> TabProtectReason.AGENT_TASK
            passwordController.hasBoxOrPending(tab.id) ||
                jsDialogQueue.any { it.tabId == tab.id } ||
                permissionQueue.any { it.tabId == tab.id } ||
                geolocationQueue.any { it.tabId == tab.id } ||
                fileChooserQueue.any { it.tabId == tab.id } ->
                TabProtectReason.PENDING_ASK
            downloadTabIds.values.contains(tab.id) -> TabProtectReason.TRANSFER
            driver?.virtualHostedNow == true -> TabProtectReason.VIRTUAL_SCREEN
            tab.loading -> TabProtectReason.LOADING
            tab.popupOpenedAtMs != null -> TabProtectReason.POPUP_WATCH
            else -> null
        }
    }

    /** Run one discard pass soon (tab opened/switched/closed, task ended…). */
    private fun scheduleDiscardPass() {
        scope.launch {
            discardMutex.withLock { discardTabsOverLimit() }
        }
    }

    private suspend fun discardTabsOverLimit() {
        val candidates = tabsMap.values.map { tab ->
            TabDiscardCandidate(
                id = tab.id,
                lastUsedAt = tab.lastUsedAt,
                hasLiveWebView = !tab.discarded &&
                    drivers[tab.id]?.hasLiveWebView == true,
                protectReason = tabProtectReason(tab),
            )
        }
        for (id in TabDiscardPolicy.selectToDiscard(candidates)) {
            val tab = tabsMap[id] ?: continue
            // Re-check at the moment of discarding: a tab may
            // have become viewed/playing/asked since selection.
            if (tabProtectReason(tab) != null) continue
            discardTab(tab)
        }
    }

    /** Save bounded state and destroy [tab]'s WebView, keeping metadata. */
    private suspend fun discardTab(tab: TabState) {
        val driver = drivers[tab.id] ?: return
        val saved = runCatching { driver.saveTabState(includeForm = true) }
            .getOrNull()
        if (saved != null) {
            val previous = tab.savedState
            tab.savedState = if (saved.stateBytes == null &&
                previous?.stateBytes != null && previous.url == saved.url
            ) {
                // A failed/oversized re-save must not lose the
                // history state already kept for this page.
                SavedTabState(
                    previous.stateBytes, saved.scrollX, saved.scrollY,
                    saved.formJson, saved.url,
                )
            } else {
                saved
            }
        }
        drivers.remove(tab.id)
        backgroundMedia?.onTabClosed(tab.id)
        runCatching { driver.destroy() }
        tab.discarded = true
        tab.loading = false
        tab.refMap.reset()
        tab.lastEntries = emptyList()
        tab.lastSnapshotText = null
        tab.lastDeliveredSnapshotText = null
        auditLog.log(
            sessionId, "tab_discarded",
            mapOf(
                "mode" to tab.mode.name,
                "host" to AddressInput.hostOf(tab.url),
                "stateBytes" to (tab.savedState?.stateBytes?.size ?: 0).toString(),
            ),
        )
        updateTabsFlow()
        persistSession()
    }

    /**
     * The tab's driver, restoring the page first when the tab
     * was discarded or not yet loaded after process restart.
     * Restore is one fresh document load (saved history when
     * usable, else the current URL with scroll/form reapplied):
     * auto-run scripts fire once for that load, exactly as on
     * reload — restore never fires them a second time, and a
     * failed history restore falls back to one URL load with
     * the specific cause reported, never a double load.
     * Callers must not nest this (discardMutex is not reentrant).
     */
    private suspend fun ensureTabLive(
        tab: TabState,
        agentDriven: Boolean,
        timeoutMs: Long = ACTION_TIMEOUT_MS,
    ): BrowserDriver {
        if (!tab.discarded && tab.pendingRestoreUrl == null) return driverFor(tab)
        return discardMutex.withLock {
            // Another caller may have restored it while we waited.
            if (!tab.discarded && tab.pendingRestoreUrl == null) {
                return@withLock driverFor(tab)
            }
            val wasDiscarded = tab.discarded
            val url = tab.pendingRestoreUrl ?: tab.url
            val state = tab.savedState
            tab.discarded = false
            tab.pendingRestoreUrl = null
            val driver = driverFor(tab)
            if (url.isBlank() || url == "about:blank") {
                updateTabsFlow()
                return@withLock driver
            }
            tab.loading = true
            updateTabsFlow()
            var fallbackCause: String? = null
            val stateUsable = state != null && state.hasStateBytes &&
                (state.url.isBlank() ||
                    AddressInput.hostOf(state.url) == AddressInput.hostOf(url))
            if (stateUsable) {
                val outcome = withTimeoutOrNull(timeoutMs) {
                    runCatching { driver.restoreTabState(state!!) }
                        .getOrElse {
                            TabRestoreOutcome(
                                false,
                                it.message ?: it.javaClass.simpleName,
                            )
                        }
                }
                if (outcome?.restored == true) {
                    tab.url = runCatching { driver.currentUrl() }
                        .getOrDefault(tab.url)
                    tab.title = runCatching { driver.currentTitle() }
                        .getOrDefault(tab.title)
                    tab.loading = false
                    tab.savedState = tab.savedState?.withoutForm()
                    auditLog.log(
                        sessionId, "tab_restored",
                        mapOf(
                            "mode" to tab.mode.name,
                            "host" to AddressInput.hostOf(tab.url),
                            "discarded" to wasDiscarded.toString(),
                        ),
                    )
                    updateTabsFlow()
                    persistSession()
                    return@withLock driver
                }
                fallbackCause = outcome?.cause
                    ?: "the saved history state did not finish restoring in time"
            } else if (state != null && state.hasStateBytes) {
                fallbackCause = "the saved history state belonged to a different site"
            }
            // Fresh load of the current URL, scroll/form reapplied
            // on finish. One load only.
            if (state != null) driver.applyRestoredScrollAndForm(state)
            val loaded = withTimeoutOrNull(timeoutMs) {
                runCatching { driver.loadUrl(url) }.getOrNull()
            }
            tab.loading = loaded == null
            tab.savedState = tab.savedState?.withoutForm()
            tab.url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
            tab.title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
            if (fallbackCause != null) {
                auditLog.log(
                    sessionId, "tab_restore_fallback",
                    mapOf(
                        "mode" to tab.mode.name,
                        "host" to AddressInput.hostOf(url),
                        "cause" to fallbackCause,
                    ),
                )
                val message = "The tab's saved history could not be restored " +
                    "($fallbackCause), so the page was loaded fresh."
                if (agentDriven) appendNotice(message)
                else _notice.value = BrowserNotice(message)
            }
            updateTabsFlow()
            persistSession()
            driver
        }
    }

    /**
     * Keep a normal tab's bounded history state in the store so
     * back/forward survives process restart, refreshed after
     * page loads (throttled) and on switch-away. Incognito
     * state is never persisted; form values never are either.
     */
    private fun captureStateForPersistence(tab: TabState, force: Boolean = false) {
        if (tab.mode == TabMode.INCOGNITO || tab.discarded) return
        if (!tab.url.startsWith("http://") && !tab.url.startsWith("https://")) return
        val driver = drivers[tab.id] ?: return
        if (!driver.hasLiveWebView || tab.stateCaptureInFlight) return
        val now = System.currentTimeMillis()
        if (!force && now - tab.lastStateCaptureAt < STATE_CAPTURE_MIN_INTERVAL_MS) {
            return
        }
        tab.stateCaptureInFlight = true
        tab.lastStateCaptureAt = now
        val urlAtCapture = tab.url
        scope.launch {
            try {
                val saved = runCatching { driver.saveTabState(includeForm = false) }
                    .getOrNull() ?: return@launch
                // The tab may have navigated/closed/discarded
                // while saving; stale state must not overwrite.
                if (tabsMap[tab.id] !== tab || tab.discarded) return@launch
                if (AddressInput.hostOf(tab.url) != AddressInput.hostOf(urlAtCapture)) {
                    return@launch
                }
                val previous = tab.savedState
                tab.savedState = SavedTabState(
                    stateBytes = saved.stateBytes ?: previous?.stateBytes
                        ?.takeIf { previous.url == saved.url },
                    scrollX = saved.scrollX,
                    scrollY = saved.scrollY,
                    // Form values are discard-time, in-memory only;
                    // a persistence refresh keeps them untouched.
                    formJson = previous?.formJson?.takeIf { previous.url == saved.url },
                    url = saved.url,
                )
                persistSession()
            } finally {
                tab.stateCaptureInFlight = false
            }
        }
    }

    private fun incognitoProfile(): String =
        incognitoProfileName ?: ("tov_incognito_" + UUID.randomUUID().toString().take(12)).also {
            incognitoProfileName = it
            store?.addOrphanIncognitoProfile(it)
        }

    /** Wipe the incognito profile once no incognito tab remains. Fresh name next session: old cookies are never reused. */
    private fun wipeIncognitoIfUnused() {
        if (tabsMap.values.any { it.mode == TabMode.INCOGNITO }) return
        // A download from a just-closed incognito tab still
        // needs the profile's cookies; wipe waits for it and
        // runs again when that download ends.
        if (downloadCookieProfiles.values.contains(DownloadCookieProfile.INCOGNITO)) {
            return
        }
        val name = incognitoProfileName ?: return
        incognitoProfileName = null
        if (IncognitoProfiles.deleteProfile(name)) {
            store?.removeOrphanIncognitoProfile(name)
        }
        // If deletion was refused (profile still loaded), the orphan
        // record stays and next app start retries; the name is never reused.
    }

    private fun profileKey(tab: TabState): String =
        if (tab.mode == TabMode.INCOGNITO) "incognito" else "normal"

    private fun onPermissionAsk(tab: TabState, ask: PermissionAsk) {
        ask.tabId = tab.id
        ask.incognito = tab.mode == TabMode.INCOGNITO
        val host = AddressInput.hostOf(ask.origin)
        // Incognito camera/microphone is allow-once only: a
        // stored decision never applies and none is saved.
        val remembered = ask.resources.associateWith { resource ->
            val kind = resourceKind(resource)
            val stored = kind?.let {
                store?.sitePermission(host, it, profileKey(tab))
            }
            if (kind == SitePermissionKind.CAMERA ||
                kind == SitePermissionKind.MICROPHONE
            ) {
                IncognitoPermissionPolicy.rememberedDecision(
                    ask.incognito, stored,
                )
            } else {
                stored
            }
        }
        when (PermissionAskPolicy.decide(ask.resources, remembered)) {
            PermissionAskPolicy.Decision.GRANT_ALL -> {
                // DRM-only asks land here without a dialog (Chrome
                // grants protected-media-id as part of playback).
                // Remember it per site so it stays visible and
                // revocable; never store an incognito host.
                if (tab.mode != TabMode.INCOGNITO && host.isNotBlank() &&
                    PermissionAskPolicy.RESOURCE_PROTECTED_MEDIA_ID in ask.resources &&
                    // Only stamp a new or expired grant; re-stamping
                    // every playback would renew it forever.
                    store?.sitePermission(
                        host, SitePermissionKind.PROTECTED_MEDIA,
                        profileKey(tab),
                    ) == null
                ) {
                    store?.setSitePermission(
                        SitePermissionEntry(
                            host, SitePermissionKind.PROTECTED_MEDIA,
                            allowed = true, profile = profileKey(tab),
                            grantedAt = System.currentTimeMillis(),
                        ),
                    )
                }
                ask.grant(ask.resources)
            }
            PermissionAskPolicy.Decision.GRANT_PROTECTED_ONLY ->
                ask.grant(
                    ask.resources.filter {
                        it == PermissionAskPolicy.RESOURCE_PROTECTED_MEDIA_ID
                    },
                )
            PermissionAskPolicy.Decision.DENY -> ask.deny()
            PermissionAskPolicy.Decision.ASK -> enqueuePermissionAsk(ask)
        }
    }

    private fun resourceKind(resource: String): SitePermissionKind? = when (resource) {
        android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> SitePermissionKind.CAMERA
        android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> SitePermissionKind.MICROPHONE
        android.webkit.PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
            SitePermissionKind.PROTECTED_MEDIA
        else -> null
    }

    fun resolvePermissionAsk(remember: Boolean, allowed: Boolean, expected: PermissionAsk? = null) {
        val ask = _permissionAsk.value ?: return
        // A late system-permission answer for a timed-out ask must
        // never grant the next queued ask.
        if (expected != null && expected != ask) return
        permissionQueue.remove(ask)
        publishDialogHeads()
        // The decision belongs to the tab that asked, never to
        // whichever tab happens to be on screen now.
        val tab = ask.tabId?.let { tabsMap[it] }
        if (tab != null &&
            IncognitoPermissionPolicy.shouldRemember(
                tab.mode == TabMode.INCOGNITO, remember,
            )
        ) {
            val host = AddressInput.hostOf(ask.origin)
            ask.resources.mapNotNull { resourceKind(it) }.forEach { kind ->
                store?.setSitePermission(
                    SitePermissionEntry(
                        host, kind, allowed, profileKey(tab),
                        grantedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
        if (allowed) ask.grant(ask.resources) else ask.deny()
    }

    private fun onGeolocationAsk(tab: TabState, ask: GeolocationAsk) {
        ask.tabId = tab.id
        ask.incognito = tab.mode == TabMode.INCOGNITO
        val host = AddressInput.hostOf(ask.origin)
        // Incognito location is allow-once only.
        val remembered = IncognitoPermissionPolicy.rememberedDecision(
            ask.incognito,
            store?.sitePermission(host, SitePermissionKind.LOCATION, profileKey(tab)),
        )
        when (remembered) {
            true -> ask.answer(true)
            false -> ask.answer(false)
            null -> enqueueGeolocationAsk(ask)
        }
    }

    fun resolveGeolocationAsk(remember: Boolean, allowed: Boolean, expected: GeolocationAsk? = null) {
        val ask = _geolocationAsk.value ?: return
        if (expected != null && expected != ask) return
        geolocationQueue.remove(ask)
        publishDialogHeads()
        // The decision belongs to the tab that asked.
        val tab = ask.tabId?.let { tabsMap[it] }
        if (tab != null &&
            IncognitoPermissionPolicy.shouldRemember(
                tab.mode == TabMode.INCOGNITO, remember,
            )
        ) {
            store?.setSitePermission(
                SitePermissionEntry(
                    AddressInput.hostOf(ask.origin),
                    SitePermissionKind.LOCATION, allowed, profileKey(tab),
                    grantedAt = System.currentTimeMillis(),
                ),
            )
        }
        ask.answer(allowed)
    }

    fun resolveFileChooser(uris: Array<android.net.Uri>?, expected: FileChooserAsk? = null) {
        val ask = _fileChooserAsk.value ?: return
        if (expected != null && expected != ask) return
        fileChooserQueue.remove(ask)
        publishDialogHeads()
        ask.result.invoke(uris)
    }

    fun resolveJsDialog(confirmed: Boolean, value: String? = null) {
        val ask = _jsDialogAsk.value ?: return
        jsDialogQueue.remove(ask)
        publishDialogHeads()
        if (confirmed) ask.confirm(value) else ask.cancel()
    }

    internal fun enqueueJsDialogAsk(ask: JsDialogAsk) {
        jsDialogQueue.addLast(ask)
        publishDialogHeads()
    }

    private fun enqueuePermissionAsk(ask: PermissionAsk) {
        permissionQueue.addLast(ask)
        publishDialogHeads()
    }

    private fun enqueueGeolocationAsk(ask: GeolocationAsk) {
        geolocationQueue.addLast(ask)
        publishDialogHeads()
    }

    private fun enqueueFileChooserAsk(ask: FileChooserAsk) {
        fileChooserQueue.addLast(ask)
        publishDialogHeads()
    }

    /**
     * Publishes each queue's head to its flow and (re)arms one timeout
     * for the oldest waiting head: after [approvalTimeoutMs] it is
     * answered "no" (dialog cancelled, permission denied, no file),
     * so nothing waits forever while the user is in chat (A07/A20).
     */
    private fun publishDialogHeads() {
        _jsDialogAsk.value = jsDialogQueue.firstOrNull()
        _permissionAsk.value = permissionQueue.firstOrNull()
        _geolocationAsk.value = geolocationQueue.firstOrNull()
        _fileChooserAsk.value = fileChooserQueue.firstOrNull()
        _safeBrowsingAsk.value = safeBrowsingQueue.firstOrNull()
        dialogTimeoutJob?.cancel()
        val js = jsDialogQueue.firstOrNull()
        val perm = permissionQueue.firstOrNull()
        val geo = geolocationQueue.firstOrNull()
        val file = fileChooserQueue.firstOrNull()
        val safe = safeBrowsingQueue.firstOrNull()
        if (js == null && perm == null && geo == null && file == null &&
            safe == null
        ) return
        dialogTimeoutJob = scope.launch {
            delay(approvalTimeoutMs)
            when {
                js != null && jsDialogQueue.firstOrNull() == js -> {
                    jsDialogQueue.remove(js)
                    publishDialogHeads()
                    js.cancel()
                    _notice.value = BrowserNotice("A page dialog timed out and was dismissed.")
                }
                perm != null && permissionQueue.firstOrNull() == perm -> {
                    permissionQueue.remove(perm)
                    publishDialogHeads()
                    perm.deny()
                }
                geo != null && geolocationQueue.firstOrNull() == geo -> {
                    geolocationQueue.remove(geo)
                    publishDialogHeads()
                    geo.answer(false)
                }
                file != null && fileChooserQueue.firstOrNull() == file -> {
                    fileChooserQueue.remove(file)
                    publishDialogHeads()
                    file.result.invoke(null)
                }
                safe != null && safeBrowsingQueue.firstOrNull() == safe -> {
                    safeBrowsingQueue.remove(safe)
                    publishDialogHeads()
                    safe.backToSafety()
                }
            }
        }
    }

    fun exitFullscreen() {
        fullscreenExit?.invoke()
        fullscreenExit = null
        _fullscreenView.value = null
        fullscreenTabId = null
    }

    fun clearNotice() { _notice.value = null }

    /** Answer the waiting external-link box; the next queued link shows. */
    fun clearExternalLink() {
        _externalLink.value = synchronized(externalLinkQueue) {
            externalLinkQueue.popHead()
        }
    }

    /**
     * Queue an external link for the ask box. A link already
     * waiting is deduped and a second intent never overwrites
     * the box on screen.
     */
    fun enqueueExternalLink(url: String) {
        synchronized(externalLinkQueue) {
            if (externalLinkQueue.enqueue(url)) {
                _externalLink.value = externalLinkQueue.head
            }
        }
    }

    /**
     * Notice Open for a tab-under block: load the held URL in
     * its source tab, open a blocked pop-up in a new tab of the
     * source mode, or send a blocked app link to the ask box.
     * This is the user's explicit choice, so it bypasses the
     * gate (loadUrl never passes shouldOverrideUrlLoading).
     */
    fun openNotice(notice: BrowserNotice) {
        val url = notice.openUrl ?: return
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            enqueueExternalLink(url)
            return
        }
        val tab = notice.openTabId?.let { tabsMap[it] }
        scope.launch {
            if (tab != null && tab.id in tabsMap) {
                runCatching { driverFor(tab).loadUrl(url) }
            } else {
                openUserTab(notice.openMode ?: TabMode.USER, url, notice.openerTabId)
            }
        }
    }

    internal fun onDriverEvent(tabId: String, event: DriverEvent) {
        val tab = tabsMap[tabId] ?: return
        when (event) {
            is DriverEvent.Started -> {
                passwordController.onNavigationStarted(tabId, event.url)
                // Full navigation: the old document's media is gone.
                backgroundMedia?.onTabNavigated(tabId)
                tab.loading = true; tab.progress = 0; tab.error = null
                tab.layoutReady = false
                if (event.url.isNotBlank()) {
                    tab.redirects.record(event.url)
                    tab.url = event.url
                    // New document: early auto-run registrations
                    // fire inside it; here we only record why a
                    // matching early script will not fire (the
                    // wrapper itself stays silent on a skip).
                    tab.autoRunRanIds.clear()
                    tab.autoRunPage = null
                    val host = AddressInput.hostOf(event.url)
                    tab.autoRunSkipLogged.removeAll {
                        it.split('|').getOrNull(1) != host
                    }
                    logAutoRunSkips(
                        tab, event.url, AutoRunTiming.EARLY, "load",
                    )
                    // Tab-under: the pop-up's first destination
                    // is now known; note it on the opener's gate
                    // so a source move to the same family is the
                    // return leg and a different family stays held.
                    val openerId = tab.openerTabId
                    if (openerId != null && !tab.popupDestinationNoted &&
                        (event.url.startsWith("http://") ||
                            event.url.startsWith("https://"))
                    ) {
                        tab.popupDestinationNoted = true
                        tabUnderGates[openerId]
                            ?.notePopupDestination(host)
                    }
                }
            }
            is DriverEvent.Finished -> {
                tab.loading = false; tab.progress = 100
                tab.layoutReady = true
                tab.renderGoneReloads = 0
                if (event.url.isNotBlank()) {
                    tab.url = event.url
                }
                if (event.title.isNotBlank()) tab.title = event.title
                recordHistory(tab)
                passwordController.onPageFinished(tabId, event.url)
                refreshNavState(tab)
                captureStateForPersistence(tab)
                scheduleDiscardPass()
                if (event.url.isNotBlank()) {
                    val page = ScriptLifetime.pageOf(event.url)
                    if (tab.autoRunPage != null && tab.autoRunPage != page) {
                        tab.autoRunRanIds.clear()
                    }
                    tab.autoRunPage = page
                    fireAutoRunScripts(
                        tab, event.url, AutoRunTiming.AFTER_LOAD, "load",
                    )
                }
            }
            is DriverEvent.HistoryChanged -> {
                if (event.url.isNotBlank() && event.url != tab.url) {
                    tab.redirects.record(event.url)
                    tab.url = event.url
                    recordHistory(tab)
                    refreshNavState(tab)
                    // In-page (SPA) navigation to a new page is a
                    // page load for auto-run: the old run stops
                    // under Current page, and matching scripts
                    // fire again on the new page. Anchor jumps
                    // (same page) and history updates during a
                    // full load never re-fire.
                    val page = ScriptLifetime.pageOf(event.url)
                    if (!tab.loading && tab.autoRunPage != null &&
                        page != tab.autoRunPage
                    ) {
                        tab.autoRunPage = page
                        tab.autoRunRanIds.clear()
                        fireAutoRunScripts(tab, event.url, null, "page-change")
                    }
                }
            }
            is DriverEvent.TitleChanged -> if (event.title.isNotBlank()) tab.title = event.title
            is DriverEvent.Progress -> {
                tab.progress = event.percent
                tab.loading = event.percent in 1..99
                // Layout worth showing: most of the page is in.
                // Waiting for 100% would strand SPA/long-poll
                // pages behind the card.
                if (event.percent >= 80) tab.layoutReady = true
            }
            is DriverEvent.PageError -> {
                passwordController.onPageFinished(tabId, event.url)
                tab.loading = false; tab.error = event.message
                tab.layoutReady = true
                if (event.url.isNotBlank()) tab.url = event.url
                if (event.detail.isNotBlank()) {
                    auditLog.log(
                        sessionId, "page_error",
                        mapOf("host" to AddressInput.hostOf(event.url), "detail" to event.detail),
                    )
                }
            }
            is DriverEvent.ErrorSearch -> {
                // Search button on Tov's error page: search the host
                // with the user's engine, in this same tab.
                val query = AddressInput.hostOf(event.failedUrl)
                    .ifBlank { event.failedUrl }
                if (query.isNotBlank()) {
                    scope.launch {
                        runCatching {
                            navigate(
                                browserSettings().searchEngine.searchUrl(query),
                                agentDriven = false,
                            )
                        }
                    }
                }
            }
            is DriverEvent.HttpError -> {
                tab.error = "The site answered with an error (${event.statusCode})."
            }
            is DriverEvent.SslErrorEvent -> {
                tab.loading = false; tab.error = event.message
                tab.layoutReady = true
                if (event.url.isNotBlank()) tab.url = event.url
            }
            DriverEvent.RenderGone -> {
                backgroundMedia?.onTabClosed(tabId)
                tab.loading = false
                tab.error = "The page stopped unexpectedly. Reload to try again."
                drivers.remove(tabId)
                // B05: keep the address reloadable in a fresh driver
                // (once; a page that crashes the renderer repeatedly
                // must not loop), and tell the UI its WebView is gone.
                if (tab.renderGoneReloads < 1 &&
                    (tab.url.startsWith("http://") || tab.url.startsWith("https://"))
                ) {
                    tab.renderGoneReloads++
                    tab.pendingRestoreUrl = tab.url
                }
                _webViewGeneration.value++
                if (_motionRecording.value?.tabId == tabId) {
                    onMotionNotice(
                        tabId,
                        "The page stopped, so recording cannot continue. " +
                            "Tap Stop to review the gesture recorded so far.",
                    )
                }
            }
            is DriverEvent.Popup -> {
                if (event.url.isNotBlank()) {
                    // Fallback path only (real popups get their tab
                    // synchronously in createPopupTab). A popup
                    // inherits its SOURCE tab's mode (A17).
                    val foreground = BrowserViewport.popupForeground(event.userGesture, event.agentGesture)
                    val alwaysAllowed = !event.agentGesture &&
                        isPopupAllowed(AddressInput.hostOf(tab.url), tab.mode)
                    val newTabId = createBackgroundTab(
                        tab.mode, event.url, tab.ownerConversationId,
                        watchPopup = !alwaysAllowed && !foreground,
                        openerTabId = tab.id,
                    )
                    if (alwaysAllowed && event.userGesture) {
                        // Always-allow site + the user's own tap:
                        // no ask card; foreground once laid out.
                        tabsMap[newTabId]?.let { newTab ->
                            newTab.loading = true
                            scope.launch {
                                runCatching {
                                    ensureTabLive(newTab, agentDriven = false)
                                }
                            }
                            requestPopupForeground(newTab)
                        }
                    } else if (foreground) {
                        // Soul-style: load in the background and
                        // ask; + foregrounds it once laid out,
                        // never a blank tab jumping in front.
                        tabsMap[newTabId]?.let { newTab ->
                            newTab.popupAsk = true
                            newTab.loading = true
                            _popupBlockedCard.value = PopupBlockedCard(
                                host = AddressInput.hostOf(event.url)
                                    .ifBlank { AddressInput.hostOf(tab.url) },
                                url = event.url,
                                mode = tab.mode,
                                sourceHost = AddressInput.hostOf(tab.url),
                                tabId = newTab.id,
                                loading = true,
                                openerTabId = tab.id,
                            )
                            scope.launch {
                                runCatching {
                                    ensureTabLive(newTab, agentDriven = false)
                                }
                            }
                        }
                    } else {
                        popupEvents.enqueue(
                            PopupEvent(opened = true, url = event.url, tabId = newTabId),
                        )
                        _notice.value = BrowserNotice("A new tab opened in the background.", actionLabel = "Open", tabId = newTabId)
                    }
                }
            }
            DriverEvent.CloseWindow -> {
                // Login popup called window.close(): close this tab
                // and return to the page that opened it.
                val openerId = tab.openerTabId
                scope.launch {
                    closeTabInternal(tabId, agentDriven = false)
                    val opener = openerId?.let { tabsMap[it] }
                    if (opener != null && viewedTabIdInternal != opener.id) {
                        activateTab(opener, agentDriven = false)
                    }
                    _webViewGeneration.value++
                }
            }
            is DriverEvent.PopupBlocked -> {
                popupEvents.enqueue(PopupEvent(opened = false, url = event.url))
                if (!isPopupAllowed(AddressInput.hostOf(tab.url), tab.mode)) {
                    _popupBlockedCard.value = PopupBlockedCard(
                        host = AddressInput.hostOf(event.url)
                            .ifBlank { AddressInput.hostOf(tab.url) },
                        url = event.url,
                        mode = tab.mode,
                        sourceHost = AddressInput.hostOf(tab.url),
                        openerTabId = tab.id,
                    )
                }
            }
            is DriverEvent.PopupTabUnderBlocked -> {
                // Second pop-up from one tap, stopped before
                // loading; its captured destination can still be
                // opened from the notice.
                popupEvents.enqueue(
                    PopupEvent(opened = false, url = event.url),
                )
                val host = AddressInput.hostOf(event.url)
                _notice.value = BrowserNotice(
                    message = if (host.isNotBlank()) {
                        "Blocked a pop-up to $host opened by the same tap."
                    } else {
                        "Blocked a pop-up opened by the same tap."
                    },
                    actionLabel = if (event.url.startsWith("http")) {
                        "Open"
                    } else {
                        null
                    },
                    openUrl = event.url.takeIf { it.startsWith("http") },
                    openMode = tab.mode,
                    openerTabId = tab.id,
                )
            }
            is DriverEvent.InsecurePage -> {
                _notice.value = BrowserNotice(
                    "This page loaded over HTTP, not HTTPS. " +
                        "Strict mode could not upgrade it.",
                )
            }
            is DriverEvent.Download -> startDownload(tab, event)
            is DriverEvent.ExternalLink -> enqueueExternalLink(event.url)
            is DriverEvent.FindResult -> _findResult.value = event.activeMatch to event.totalMatches
            is DriverEvent.Fullscreen -> {
                _fullscreenView.value = event.view
                fullscreenTabId = tabId
                fullscreenExit = event.exit
            }
            DriverEvent.ExitFullscreen -> {
                _fullscreenView.value = null
                fullscreenTabId = null
                fullscreenExit = null
            }
        }
        if (tab.popupAsk) refreshPopupCard(tab)
        updateTabsFlow()
        persistSession()
    }

    private fun recordHistory(tab: TabState) {
        if (tab.mode == TabMode.INCOGNITO) return
        val url = tab.url
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        store?.addHistory(url, tab.title)
    }

    private fun refreshNavState(tab: TabState) {
        val driver = drivers[tab.id] ?: return
        scope.launch {
            tab.canGoBack = runCatching { driver.canGoBack() }.getOrDefault(tab.canGoBack)
            tab.canGoForward = runCatching { driver.canGoForward() }.getOrDefault(tab.canGoForward)
            updateTabsFlow()
        }
    }

    /** One owner's download folder, or null before the first choice. */
    fun downloadFolder(owner: DownloadOwner = DownloadOwner.USER): DownloadFolder? =
        store?.downloadFolder(owner)

    /** Save a folder choice from settings / Downloads / the first ask. */
    fun setDownloadFolder(folder: DownloadFolder, owner: DownloadOwner = DownloadOwner.USER) {
        store?.setDownloadFolder(folder, owner)
    }

    /** Persist a download record and publish it to the Downloads list. */
    private fun upsertDownloadRecord(entry: DownloadEntry) {
        store?.upsertDownload(entry)
        _downloads.update { BrowserStore.upsertDownloadEntry(it, entry) }
    }

    /**
     * Cancel a running download (Downloads list). The HTTP call is
     * cancelled too, so a slow site cannot keep the download alive
     * until the read timeout; the partial file is discarded and
     * the record ends CANCELLED, ready to Retry. There is no
     * pause: no partial is kept for a later resume.
     */
    fun cancelDownload(id: String): Boolean {
        val entry = _downloads.value.firstOrNull { it.id == id }
            ?: store?.downloads()?.firstOrNull { it.id == id }
            ?: return false
        if (entry.status != DownloadStatus.RUNNING) return false
        val job = downloadJobs[id] ?: return false
        downloadCalls[id]?.cancel()
        job.cancel()
        return true
    }

    /**
     * Retry a failed/cancelled download from the Downloads list,
     * in place (same record, back to RUNNING). The user tapping
     * Retry is the approval — no agent approval is asked again.
     * Only http(s) records can retry; see
     * [DownloadPresentation.canRetry].
     */
    fun retryDownload(id: String): Boolean {
        val entry = _downloads.value.firstOrNull { it.id == id }
            ?: store?.downloads()?.firstOrNull { it.id == id }
            ?: return false
        if (!DownloadPresentation.canRetry(entry)) return false
        if (downloadJobs[id]?.isActive == true) return false
        // A risky file warns again before the retry downloads.
        val warning = DownloadWarning.warningText(
            entry.url, entry.fileName, entry.mimeType,
        )
        if (warning != null) {
            if (_downloadWarningAsk.value != null) return false
            scope.launch {
                val ask = DownloadWarningAsk(entry.fileName, warning)
                _downloadWarningAsk.value = ask
                val approved = try {
                    withTimeoutOrNull(approvalTimeoutMs) { ask.result.await() }
                        ?: false
                } finally {
                    if (_downloadWarningAsk.value === ask) {
                        _downloadWarningAsk.value = null
                    }
                }
                if (approved) retryDownloadNow(entry)
            }
            return true
        }
        return retryDownloadNow(entry)
    }

    private fun retryDownloadNow(entry: DownloadEntry): Boolean {
        if (downloadJobs[entry.id]?.isActive == true) return false
        val reset = entry.copy(
            status = DownloadStatus.RUNNING,
            path = "",
            createdAt = System.currentTimeMillis(),
            downloadedBytes = 0L,
            error = "",
        )
        upsertDownloadRecord(reset)
        val userAgent = appContext?.let {
            runCatching { WebSettings.getDefaultUserAgent(it) }.getOrNull()
        }.orEmpty()
        launchDownload(
            tab = null,
            event = DriverEvent.Download(
                url = entry.url,
                userAgent = userAgent,
                contentDisposition = "",
                mimeType = entry.mimeType,
                contentLength = entry.totalBytes,
            ),
            entry = reset,
        )
        return true
    }

    /**
     * Remove one finished record from the list. The file itself
     * stays where it was saved. Running downloads refuse — Cancel
     * first, so a progress update cannot resurrect the record.
     */
    fun removeDownloadRecord(id: String): Boolean {
        if (downloadJobs[id]?.isActive == true) return false
        store?.removeDownload(id)
        _downloads.update { list -> list.filterNot { it.id == id } }
        _downloadProgress.update { it - id }
        return true
    }

    /** Clear every finished record; running downloads and files stay. */
    fun clearFinishedDownloads() {
        store?.clearFinishedDownloads()
        _downloads.update { BrowserStore.downloadsAfterClearFinished(it) }
        val runningIds = _downloads.value.map { it.id }.toSet()
        _downloadProgress.update { progress ->
            progress.filterKeys { it in runningIds }
        }
    }

    /** UI answer to the first-download ask; null = cancelled (nothing remembered). */
    fun resolveDownloadFolderAsk(folder: DownloadFolder?) {
        val ask = _downloadFolderAsk.value ?: return
        if (folder != null) store?.setDownloadFolder(folder, ask.owner)
        _downloadFolderAsk.value = null
        ask.result.complete(folder)
    }

    private suspend fun ensureDownloadFolder(
        fileName: String,
        owner: DownloadOwner,
    ): DownloadFolder? {
        store?.downloadFolder(owner)?.let { return it }
        return downloadAskMutex.withLock {
            // Another download may have asked and been answered first.
            store?.downloadFolder(owner)?.let { return@withLock it }
            val ask = DownloadFolderAsk(fileName, owner)
            _downloadFolderAsk.value = ask
            try {
                ask.result.await()
            } finally {
                if (_downloadFolderAsk.value === ask) _downloadFolderAsk.value = null
            }
        }
    }

    /**
     * Long-press Download link/image: the user's own gesture, so
     * it always takes the user download flow (download sheet,
     * user's folder) — even on a With AI tab the user is holding
     * by hand. It never goes through the agent download approval
     * or into the agent's folder.
     */
    fun downloadFromLongPress(url: String) {
        val tab = viewedTab() ?: return
        if (url.isBlank()) return
        val userAgent = appContext?.let {
            runCatching { WebSettings.getDefaultUserAgent(it) }.getOrNull()
        }.orEmpty()
        startDownload(
            tab,
            DriverEvent.Download(url, userAgent, "", "", -1L),
            userGesture = true,
        )
    }

    private fun startDownload(tab: TabState, event: DriverEvent.Download, userGesture: Boolean = false) {
        val guessed = DownloadNames.fromContentDisposition(event.contentDisposition)
            ?: URLUtil.guessFileName(event.url, event.contentDisposition, event.mimeType)
        val fileName = DownloadNames.safeFileName(guessed, event.mimeType)
        // Executable / HTML / SVG / HTTP downloads warn before
        // anything is fetched, for the user and the agent alike.
        val warning = DownloadWarning.warningText(
            event.url, fileName, event.mimeType, pageUrl = tab.url,
        )
        if (tab.mode == TabMode.AI_COLLAB && !userGesture) {
            // Agent downloads ask first (Duy, 16/12/2026), like site
            // access: once / always / always incl. subdomains / deny.
            // User downloads never ask.
            scope.launch {
                if (requestDownloadApproval(tab, event, fileName, warning)) {
                    beginDownload(tab, event, fileName)
                } else {
                    val host = downloadHost(tab, event)
                    val cause = "The user did not approve downloading \"$fileName\" " +
                        "from $host, so the file was not downloaded. " +
                        "Do not retry this download; ask the user, or continue without it."
                    synchronized(downloadLines) {
                        downloadLines.addLast("download: refused file=\"$fileName\" cause=\"$cause\"")
                    }
                    _notice.value = BrowserNotice("Download not approved: $fileName")
                }
            }
            return
        }
        scope.launch {
            downloadPromptMutex.withLock {
                val req = DownloadPromptRequest(
                    fileName = fileName,
                    totalBytes = event.contentLength,
                    defaultFolder = store?.downloadFolder(DownloadOwner.USER)
                        ?: DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS),
                    warning = warning,
                )
                _downloadPrompt.value = req
                val choice = try {
                    req.result.await()
                } finally {
                    if (_downloadPrompt.value === req) _downloadPrompt.value = null
                }
                if (choice != null) {
                    beginDownload(
                        tab, event,
                        DownloadNames.safeFileName(choice.fileName, event.mimeType),
                        choice.folder,
                        ownerOverride = if (userGesture) DownloadOwner.USER else null,
                    )
                }
            }
        }
    }

    private fun downloadHost(tab: TabState, event: DriverEvent.Download): String {
        val fromUrl = runCatching { java.net.URI(event.url).host }.getOrNull()
        val raw = fromUrl?.takeIf { it.isNotBlank() }
            ?: AddressInput.hostOf(tab.url)
        return normalizeBrowserHost(raw).ifBlank { "this page" }
    }

    /** True when a remembered grant covers it or the user approves now. */
    private suspend fun requestDownloadApproval(
        tab: TabState,
        event: DriverEvent.Download,
        fileName: String,
        warning: String? = null,
    ): Boolean {
        val host = downloadHost(tab, event)
        // A warning always asks the user, even when a remembered
        // grant covers this site.
        if (warning == null && DownloadApprovalPolicy.isCovered(
                host,
                store?.downloadGrantHosts() ?: emptySet(),
                store?.downloadGrantSubdomainRoots() ?: emptySet(),
            )
        ) return true
        val generation = taskGeneration
        val deadline = System.currentTimeMillis() + approvalTimeoutMs
        var includeSubdomains = false
        val decision = withTimeoutOrNull(approvalTimeoutMs) {
            approvalMutex.withLock {
                if (generation != taskGeneration) return@withLock SiteApproval.Denied
                val req = DownloadApprovalRequest(
                    fileName = fileName,
                    host = host,
                    mimeType = event.mimeType,
                    contentLength = event.contentLength,
                    tabName = tab.title.ifBlank { host },
                    warning = warning,
                )
                _pendingDownloadApproval.value = req
                auditLog.log(
                    sessionId, "download_approval_requested",
                    mapOf("host" to host, "file" to fileName),
                )
                try {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                    awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                        ?: SiteApproval.Denied
                } finally {
                    includeSubdomains = req.includeSubdomains
                    if (_pendingDownloadApproval.value == req) {
                        _pendingDownloadApproval.value = null
                    }
                }
            }
        } ?: SiteApproval.Denied
        if (decision == SiteApproval.ApprovedAlways) {
            store?.setDownloadGrantHost(host, true)
            if (includeSubdomains) store?.setDownloadGrantSubdomains(host, true)
        }
        auditLog.log(
            sessionId, "download_approval_answered",
            mapOf(
                "host" to host, "decision" to decision.name,
                "subdomains" to includeSubdomains.toString(),
            ),
        )
        return decision != SiteApproval.Denied
    }

    fun resolveDownloadApproval(decision: SiteApproval, includeSubdomains: Boolean = false) {
        _pendingDownloadApproval.value?.let { req ->
            req.includeSubdomains = includeSubdomains
            req.result.complete(decision)
        }
    }

    /** Remembered download grants for Browser settings (exact hosts, subdomain roots). */
    fun downloadGrants(): Pair<Set<String>, Set<String>> =
        (store?.downloadGrantHosts() ?: emptySet()) to
            (store?.downloadGrantSubdomainRoots() ?: emptySet())

    fun revokeDownloadGrant(host: String) {
        store?.setDownloadGrantHost(host, false)
        store?.setDownloadGrantSubdomains(host, false)
    }

    /** Download grants with expiry, one row per site. */
    fun downloadGrantEntries(): List<TimedGrant> =
        mergedGrantEntries(GrantKind.DOWNLOAD, downloadGrants().first)

    /** Fill grants with expiry, one row per site. */
    fun fillGrantEntries(): List<TimedGrant> =
        mergedGrantEntries(GrantKind.FILL, fillGrants().first)

    /** Send grants with expiry, one row per site. */
    fun sendGrantEntries(): List<TimedGrant> =
        mergedGrantEntries(GrantKind.SEND, sendGrants().first)

    /** Agent-use grants with expiry, one row per site. */
    fun agentUseGrantEntries(): List<TimedGrant> =
        mergedGrantEntries(GrantKind.AGENT_USE, approvedHosts())

    private fun mergedGrantEntries(
        kind: GrantKind,
        hosts: Set<String>,
    ): List<TimedGrant> {
        val st = store ?: return hosts.sorted().map { TimedGrant(it, 0L) }
        // Entries are keyed by stored host (www + bare pair);
        // settings shows one row per site with the newest stamp.
        val stored = when (kind) {
            GrantKind.AGENT_USE -> hostPolicy.approvedHosts()
            GrantKind.FILL -> st.fillGrantHosts()
            GrantKind.SEND -> st.sendGrantHosts()
            GrantKind.DOWNLOAD -> st.downloadGrantHosts()
            GrantKind.UPLOAD -> st.uploadGrantHosts()
            else -> hosts
        }
        return st.grantEntries(kind, stored)
            .groupBy { HostFamily.bare(it.host) }
            .map { (bare, entries) ->
                TimedGrant(bare, entries.maxOf { it.grantedAt })
            }
            .sortedBy { it.host }
    }

    /** Sites where ordinary-field fill is always allowed (hosts to subdomain roots). */
    fun fillGrants(): Pair<Set<String>, Set<String>> =
        (store?.fillGrantHosts() ?: emptySet()) to
            (store?.fillGrantSubdomainRoots() ?: emptySet())

    fun revokeFillGrant(host: String) {
        store?.setFillGrantHost(host, false)
        store?.setFillGrantSubdomains(host, false)
    }

    /** Sites where sending/submitting is always allowed (hosts to subdomain roots). */
    fun sendGrants(): Pair<Set<String>, Set<String>> =
        (store?.sendGrantHosts() ?: emptySet()) to
            (store?.sendGrantSubdomainRoots() ?: emptySet())

    fun revokeSendGrant(host: String) {
        store?.setSendGrantHost(host, false)
        store?.setSendGrantSubdomains(host, false)
    }

    fun uploadGrants(): Pair<Set<String>, Set<String>> =
        (store?.uploadGrantHosts() ?: emptySet()) to
            (store?.uploadGrantSubdomainRoots() ?: emptySet())

    fun revokeUploadGrant(host: String) {
        store?.setUploadGrantHost(host, false)
        store?.setUploadGrantSubdomains(host, false)
    }

    fun uploadGrantEntries(): List<TimedGrant> =
        mergedGrantEntries(GrantKind.UPLOAD, uploadGrants().first)

    private fun beginDownload(tab: TabState, event: DriverEvent.Download, fileName: String, chosenFolder: DownloadFolder? = null, ownerOverride: DownloadOwner? = null) {
        val entry = DownloadEntry(
            id = UUID.randomUUID().toString().take(8),
            // Incognito downloads keep no source URL in the list.
            url = if (tab.mode == TabMode.INCOGNITO) "" else event.url,
            fileName = fileName,
            status = DownloadStatus.RUNNING, path = "",
            createdAt = System.currentTimeMillis(),
            totalBytes = event.contentLength,
            mimeType = event.mimeType,
            owner = ownerOverride
                ?: if (tab.mode == TabMode.AI_COLLAB) DownloadOwner.AGENT
                else DownloadOwner.USER,
        )
        upsertDownloadRecord(entry)
        // No "Downloading" notice yet: approval and the first
        // folder choice may still be waiting. runDownload posts
        // it when bytes are really about to move.
        launchDownload(tab, event, entry, chosenFolder)
    }

    /**
     * Run one download as a tracked job: registered so the
     * Downloads list can Cancel it, and its live progress entry is
     * cleaned up however it ends. [tab] is null for a Retry from
     * the list, which has no page (http only, no Referer).
     */
    private fun launchDownload(
        tab: TabState?,
        event: DriverEvent.Download,
        entry: DownloadEntry,
        chosenFolder: DownloadFolder? = null,
    ) {
        _downloadProgress.update {
            it + (entry.id to DownloadProgress(entry.id, 0L, entry.totalBytes))
        }
        if (tab != null) downloadTabIds[entry.id] = tab.id
        downloadCookieProfiles[entry.id] = DownloadCookiePolicy.profileFor(tab?.mode)
        val job = scope.launch(Dispatchers.IO) { runDownload(tab, event, entry, chosenFolder) }
        downloadJobs[entry.id] = job
        job.invokeOnCompletion {
            // Only clean up if a Retry has not already replaced
            // this job with a newer run of the same record.
            val wasCurrent = downloadJobs.remove(entry.id, job)
            if (wasCurrent || downloadJobs[entry.id] == null) {
                downloadCalls.remove(entry.id)
                downloadTabIds.remove(entry.id)
                downloadCookieProfiles.remove(entry.id)
                _downloadProgress.update { it - entry.id }
                wipeIncognitoIfUnused()
                scheduleDiscardPass()
            }
        }
    }

    private suspend fun runDownload(
        tab: TabState?,
        event: DriverEvent.Download,
        entry: DownloadEntry,
        chosenFolder: DownloadFolder? = null,
    ) {
        var target: DownloadTarget? = null
        try {
            val ctx = appContext
                ?: throw IllegalStateException("Downloads are not available in this session.")
            // First download for this owner asks where to save;
            // the agent waits, never chooses its own folder.
            val folder = chosenFolder ?: ensureDownloadFolder(entry.fileName, entry.owner)
                ?: throw IllegalStateException(
                    "Download cancelled: no save folder was chosen. " +
                        "The next download will ask again.",
                )
            // "Download started" is posted only once a transport
            // really has the file moving (headers / first byte /
            // system transfer running), never while it is still
            // connecting or waiting for the site to answer.
            var startedNoticePosted = false
            fun postDownloadStarted() {
                if (startedNoticePosted) return
                startedNoticePosted = true
                _notice.value = BrowserNotice(
                    if (tab?.mode == TabMode.INCOGNITO) {
                        "Download started. The file stays on this device after incognito ends."
                    } else "Download started",
                    actionLabel = "View downloads", downloadId = entry.id,
                )
            }
            setDownloadPhase(entry, "Connecting")
            var fileName = entry.fileName
            var mime = event.mimeType
            var total = event.contentLength
            // Each branch creates its target (http only once response
            // headers name the file) and returns target to bytes.
            val writeBytes: suspend () -> Pair<DownloadTarget, Long>
            when {
                event.url.startsWith("data:", ignoreCase = true) -> {
                    val (bytes, dataMime) = DownloadNames.decodeDataUrl(event.url)
                        ?: throw IllegalStateException(
                            "The page gave a data: file that could not be read.",
                        )
                    if (mime.isBlank()) mime = dataMime
                    fileName = DownloadNames.safeFileName(fileName, mime)
                    total = bytes.size.toLong()
                    writeBytes = {
                        postDownloadStarted()
                        val t = DownloadWriter.create(ctx, folder, fileName, mime)
                            .also { target = it }
                        t.output.use { it.write(bytes) }
                        t to bytes.size.toLong()
                    }
                }
                event.url.startsWith("blob:", ignoreCase = true) -> {
                    // Page-generated file (e.g. an image converter's
                    // SVG/PNG export): only the page can read its own
                    // blob. It is streamed out in bounded chunks and
                    // written as they arrive, so a large blob never
                    // sits whole in memory as a data URL or byte
                    // array. evaluateJavascript does not await
                    // promises: start each read, stash the result on
                    // window, then poll with a real deadline.
                    val blobTab = tab ?: throw IllegalStateException(
                        "The page-generated file can only be downloaded " +
                            "while its page is open. Download it again from the page.",
                    )
                    if (blobTab.discarded) throw IllegalStateException(
                        "The page that generated this file was discarded to " +
                            "save memory, so the file no longer exists. " +
                            "Open the tab and download it again from the page.",
                    )
                    val driver = drivers[blobTab.id] ?: throw IllegalStateException(
                        "The page that generated this file is no longer open. " +
                            "Download it again from the page.",
                    )
                    val key = "__tovBlob_" + entry.id
                    val chunkKey = key + "_chunk"
                    suspend fun cleanupBlob() {
                        runCatching {
                            driver.evaluateJs(
                                "(function(){delete window[${jsString(key)}];" +
                                    "delete window[${jsString(key + "_blob")}];" +
                                    "delete window[${jsString(chunkKey)}];return ''})()",
                                5_000,
                            )
                        }
                    }
                    val startScript = "(function(){window[${jsString(key)}]=" +
                        "{state:'loading',size:-1,type:'',error:''};" +
                        "fetch(${jsString(event.url)}).then(function(r){return r.blob()})" +
                        ".then(function(b){window[${jsString(key + "_blob")}]=b;" +
                        "window[${jsString(key)}]={state:'ready',size:b.size," +
                        "type:b.type||'',error:''};})" +
                        ".catch(function(e){window[${jsString(key)}]=" +
                        "{state:'error',size:-1,type:''," +
                        "error:String(e&&e.message||e||'read failed')};});" +
                        "return 'started'})()"
                    driver.evaluateJs(startScript, 10_000)
                    var blobSize = -1L
                    var blobMime = ""
                    var blobError: String? = null
                    val metaDeadline = System.currentTimeMillis() + 60_000
                    while (System.currentTimeMillis() < metaDeadline) {
                        delay(200)
                        val raw = unquoteJsResult(
                            driver.evaluateJs(
                                "(function(){return JSON.stringify(" +
                                    "window[${jsString(key)}]||{state:'missing'})})()",
                                10_000,
                            ),
                        )
                        val meta = runCatching {
                            kotlinx.serialization.json.Json.parseToJsonElement(raw)
                                as? kotlinx.serialization.json.JsonObject
                        }.getOrNull() ?: continue
                        fun metaText(field: String): String =
                            (meta[field] as? kotlinx.serialization.json.JsonPrimitive)
                                ?.content ?: ""
                        when (metaText("state")) {
                            "ready" -> {
                                blobSize = metaText("size").toLongOrNull() ?: -1L
                                blobMime = metaText("type")
                                break
                            }
                            "error" -> {
                                blobError = metaText("error")
                                    .ifBlank { "the page could not read its own file" }
                                break
                            }
                        }
                    }
                    if (blobSize < 0L) {
                        cleanupBlob()
                        throw IllegalStateException(
                            "The page-generated file could not be read from the page" +
                                (blobError?.let { ": $it" } ?: " in time") +
                                ". Try the download again while the page is open.",
                        )
                    }
                    if (mime.isBlank()) mime = blobMime
                    fileName = DownloadNames.safeFileName(fileName, mime)
                    total = blobSize
                    val downloadJob =
                        kotlinx.coroutines.currentCoroutineContext()[Job]
                    writeBytes = {
                        postDownloadStarted()
                        val t = DownloadWriter.create(ctx, folder, fileName, mime)
                            .also { target = it }
                        val speed = DownloadSpeedTracker()
                        var lastProgressEmitMs = 0L
                        var written = 0L
                        try {
                            t.output.use { out ->
                                while (true) {
                                    if (downloadJob?.isCancelled == true) {
                                        throw CancellationException(
                                            "Download cancelled.",
                                        )
                                    }
                                    val range = BlobDownloadChunks.chunkRange(
                                        written, blobSize,
                                    ) ?: break
                                    val (offset, end) = range
                                    val chunkScript = "(function(){" +
                                        "window[${jsString(chunkKey)}]='';" +
                                        "var b=window[${jsString(key + "_blob")}];" +
                                        "if(!b){window[${jsString(chunkKey)}]=" +
                                        "'error:the page no longer holds the file';" +
                                        "return 'started';}" +
                                        "b.slice($offset,$end).arrayBuffer()" +
                                        ".then(function(buf){var bytes=new Uint8Array(buf);" +
                                        "var bin='';var step=32768;" +
                                        "for(var i=0;i<bytes.length;i+=step){" +
                                        "bin+=String.fromCharCode.apply(null," +
                                        "bytes.subarray(i,Math.min(i+step,bytes.length)));}" +
                                        "window[${jsString(chunkKey)}]=btoa(bin);})" +
                                        ".catch(function(e){window[${jsString(chunkKey)}]=" +
                                        "'error:'+String(e&&e.message||e||'read failed');});" +
                                        "return 'started'})()"
                                    driver.evaluateJs(chunkScript, 10_000)
                                    var chunkText = ""
                                    val chunkDeadline =
                                        System.currentTimeMillis() + 60_000
                                    while (System.currentTimeMillis() < chunkDeadline) {
                                        if (downloadJob?.isCancelled == true) {
                                            throw CancellationException(
                                                "Download cancelled.",
                                            )
                                        }
                                        delay(100)
                                        val value = unquoteJsResult(
                                            driver.evaluateJs(
                                                "(function(){return window[" +
                                                    "${jsString(chunkKey)}]||''})()",
                                                10_000,
                                            ),
                                        )
                                        if (value.isNotEmpty()) {
                                            chunkText = value
                                            break
                                        }
                                    }
                                    if (chunkText.startsWith("error:")) {
                                        throw IllegalStateException(
                                            "The page-generated file could not be " +
                                                "read from the page: " +
                                                chunkText.removePrefix("error:") +
                                                ". Try the download again while " +
                                                "the page is open.",
                                        )
                                    }
                                    val bytes = BlobDownloadChunks.decodeChunk(chunkText)
                                        ?: throw IllegalStateException(
                                            "A part of the page-generated file " +
                                                "arrived unreadable at byte $offset. " +
                                                "Try the download again while " +
                                                "the page is open.",
                                        )
                                    if (bytes.size.toLong() != end - offset) {
                                        throw IllegalStateException(
                                            "A part of the page-generated file " +
                                                "arrived incomplete at byte $offset " +
                                                "(${bytes.size} of ${end - offset} " +
                                                "bytes). Try the download again " +
                                                "while the page is open.",
                                        )
                                    }
                                    try {
                                        out.write(bytes)
                                    } catch (e: java.io.IOException) {
                                        throw IllegalStateException(
                                            "Could not write the file to " +
                                                "\"${folder.label}\": " +
                                                (e.message ?: "storage error"),
                                        )
                                    }
                                    written += bytes.size
                                    val nowMs = System.currentTimeMillis()
                                    if (nowMs - lastProgressEmitMs >= 400L ||
                                        BlobDownloadChunks.isComplete(written, blobSize)
                                    ) {
                                        lastProgressEmitMs = nowMs
                                        val sample = speed.sample(
                                            entry.id, written, blobSize, nowMs,
                                        )
                                        _downloadProgress.update {
                                            it + (entry.id to sample)
                                        }
                                        upsertDownloadRecord(
                                            entry.copy(
                                                fileName = t.displayName,
                                                path = t.location,
                                                totalBytes = blobSize,
                                                downloadedBytes = written,
                                                mimeType = mime,
                                            ),
                                        )
                                    }
                                }
                            }
                        } finally {
                            cleanupBlob()
                        }
                        if (!BlobDownloadChunks.isComplete(written, blobSize)) {
                            throw IllegalStateException(
                                "The page-generated file arrived incomplete " +
                                    "($written of $blobSize bytes). Try the " +
                                    "download again while the page is open.",
                            )
                        }
                        t to written
                    }
                }
                event.url.startsWith("http://", true) ||
                    event.url.startsWith("https://", true) -> {
                    val downloadJob =
                        kotlinx.coroutines.currentCoroutineContext()[Job]
                    val speed = DownloadSpeedTracker()
                    var lastProgressEmitMs = 0L
                    // Cookies belong to the source tab's profile:
                    // an incognito download sends the incognito
                    // profile's cookies and stores response
                    // cookies back there — never the normal
                    // profile's, in either direction.
                    val cookieProfile = DownloadCookiePolicy.profileFor(tab?.mode)
                    val cookieDriver = tab?.let { drivers[it.id] }
                    val deadlineMs = System.currentTimeMillis() + PageDownload.DEADLINE_MS
                    var currentPhase = "Connecting"
                    fun phase(phase: String) {
                        currentPhase = phase
                        setDownloadPhase(entry, phase, total = total)
                    }
                    writeBytes = {
                        val pageDriver = tab?.takeIf {
                                !it.discarded &&
                                    PageDownload.sameOrigin(it.url, event.url)
                            }?.let { drivers[it.id] }
                        // Standard Android path availability: system
                        // DownloadManager owns the transfer for a
                        // public Downloads destination outside
                        // incognito. It cannot write a SAF chosen
                        // folder and it persists request headers,
                        // so chosen-folder / incognito downloads
                        // use direct HTTP with the page cookies.
                        val systemManagerAvailable =
                            folder.kind == DownloadFolderKind.DEVICE_DOWNLOADS &&
                                tab?.mode != TabMode.INCOGNITO &&
                                android.os.Build.VERSION.SDK_INT >=
                                    android.os.Build.VERSION_CODES.Q
                        // The user's own download goes the standard
                        // route first (the route that starts at
                        // once, like Chrome); the page fetch is
                        // only a fallback when that route fails
                        // before any byte arrives. The agent's
                        // download keeps the page fetch first.
                        val routes = PageDownload.routeOrder(
                            userInitiated = entry.owner == DownloadOwner.USER,
                            pageAvailable = pageDriver != null,
                            systemManagerAvailable = systemManagerAvailable,
                        )
                        var routeWritten = 0L
                        var headersAtMs: Long? = null
                        var routeStartedMs = System.currentTimeMillis()
                        fun progress(writtenNow: Long, totalNow: Long) {
                            routeWritten = maxOf(routeWritten, writtenNow)
                            if (writtenNow > 0) postDownloadStarted()
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastProgressEmitMs >= 400L) {
                                lastProgressEmitMs = nowMs
                                val sample = speed.sample(
                                    entry.id, writtenNow, totalNow, nowMs,
                                ).copy(phase = currentPhase)
                                _downloadProgress.update {
                                    it + (entry.id to sample)
                                }
                            }
                        }
                        fun routePhase(newPhase: String) {
                            phase(newPhase)
                            if (newPhase == "Downloading") {
                                postDownloadStarted()
                                if (headersAtMs == null) {
                                    headersAtMs = System.currentTimeMillis()
                                    auditLog.log(
                                        sessionId, "download_headers",
                                        mapOf(
                                            "elapsedMs" to
                                                (headersAtMs!! - routeStartedMs)
                                                    .toString(),
                                        ),
                                    )
                                }
                            }
                        }
                        var result: Pair<DownloadTarget, Long>? = null
                        var lastError: Exception? = null
                        for ((index, route) in routes.withIndex()) {
                            routeWritten = 0L
                            headersAtMs = null
                            routeStartedMs = System.currentTimeMillis()
                            fileName = entry.fileName
                            mime = event.mimeType
                            total = event.contentLength
                            phase("Connecting")
                            auditLog.log(
                                sessionId, "download_transport",
                                mapOf(
                                    "route" to route.name,
                                    "owner" to entry.owner.name,
                                    "attempt" to (index + 1).toString(),
                                ),
                            )
                            try {
                                result = when (route) {
                                    PageDownload.Route.PAGE -> downloadInPage(
                                        pageDriver!!, event, entry, ctx, folder,
                                        deadlineMs = deadlineMs,
                                        isCancelled = {
                                            downloadJob?.isCancelled == true
                                        },
                                        onProgress = { w, t -> progress(w, t) },
                                        onPhase = { routePhase(it) },
                                        onHeaders = { name, m, tot ->
                                            fileName = name; mime = m; total = tot
                                        },
                                        onTarget = { target = it },
                                    )
                                    PageDownload.Route.SYSTEM_MANAGER ->
                                        downloadWithSystemManager(
                                            event, entry, ctx,
                                            pageUrl = tab?.url ?: "",
                                            cookieHeader = cookieDriver
                                                ?.downloadCookieHeader(event.url)
                                                ?: runCatching {
                                                    CookieManager.getInstance()
                                                        .getCookie(event.url)
                                                }.getOrNull(),
                                            deadlineMs = deadlineMs,
                                            isCancelled = {
                                                downloadJob?.isCancelled == true
                                            },
                                            onProgress = { w, t -> progress(w, t) },
                                            onPhase = { routePhase(it) },
                                            onHeaders = { name, m, tot ->
                                                fileName = name; mime = m; total = tot
                                            },
                                            onTarget = { target = it },
                                        )
                                    PageDownload.Route.HTTP ->
                                        downloadHttpFallback(
                                            event, entry, ctx, folder, tab,
                                            cookieProfile, cookieDriver,
                                            deadlineMs, downloadJob,
                                            onProgress = { w, t -> progress(w, t) },
                                            onPhase = { routePhase(it) },
                                        ) { name, m, tot ->
                                            fileName = name; mime = m; total = tot
                                        }.also { target = it.first }
                                }
                                break
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                lastError = e
                                // Fall back only before any byte
                                // arrived: after bytes, repeating
                                // the download on another transport
                                // would duplicate or corrupt it, so
                                // the real cause is reported.
                                val canFallback =
                                    index < routes.lastIndex && routeWritten == 0L
                                auditLog.log(
                                    sessionId, "download_transport_failed",
                                    mapOf(
                                        "route" to route.name,
                                        "bytes" to routeWritten.toString(),
                                        "errorType" to e.javaClass.simpleName,
                                        "fallback" to canFallback.toString(),
                                    ),
                                )
                                if (!canFallback) throw e
                                target?.let {
                                    runCatching { it.output.close() }
                                    it.abort()
                                }
                                target = null
                                _downloadProgress.update {
                                    it + (entry.id to DownloadProgress(
                                        entry.id, 0L, event.contentLength,
                                        phase = "Connecting",
                                    ))
                                }
                            }
                        }
                        result ?: throw lastError ?: IllegalStateException(
                            "The download could not be started.",
                        )
                    }
                }
                else -> throw IllegalStateException(
                    "This kind of link cannot be downloaded: " +
                        event.url.substringBefore(':') + ":",
                )
            }
            val (doneTarget, written) = writeBytes()
            doneTarget.finish()
            val done = entry.copy(
                fileName = doneTarget.displayName,
                status = DownloadStatus.DONE,
                path = doneTarget.location,
                totalBytes = if (total > 0) total else written,
                downloadedBytes = written,
                mimeType = mime,
                error = "",
            )
            upsertDownloadRecord(done)
            _notice.value = BrowserNotice(
                "Downloaded ${done.fileName} to ${folder.label}.",
                actionLabel = "Open", downloadId = done.id,
            )
            if (done.owner == DownloadOwner.AGENT) synchronized(downloadLines) {
                downloadLines.addLast(
                    "download: done id=${done.id} file=\"${done.fileName}\" " +
                        "bytes=$written folder=\"${folder.label}\" " +
                        "(read it with web_read_download)",
                )
            }
            auditLog.log(
                sessionId, "download_done",
                mapOf("file" to done.fileName, "bytes" to written.toString()),
            )
        } catch (e: CancellationException) {
            target?.abort()
            // The user's Cancel: end the record as CANCELLED (not
            // stuck on RUNNING), keeping how far it got. The
            // partial file is already discarded.
            val latest = _downloads.value.firstOrNull { it.id == entry.id } ?: entry
            upsertDownloadRecord(
                latest.copy(
                    status = DownloadStatus.CANCELLED,
                    path = "",
                    error = "Cancelled by you.",
                ),
            )
            _notice.value = BrowserNotice("Download cancelled: ${latest.fileName}", actionLabel = "View downloads", downloadId = latest.id)
            if (entry.owner == DownloadOwner.AGENT) synchronized(downloadLines) {
                downloadLines.addLast(
                    "download: cancelled id=${entry.id} " +
                        "file=\"${latest.fileName}\" cause=\"The user cancelled " +
                        "this download. Do not restart it; ask the user, or " +
                        "continue without it.\"",
                )
            }
            auditLog.log(
                sessionId, "download_cancelled",
                mapOf("file" to latest.fileName),
            )
            throw e
        } catch (e: Exception) {
            target?.abort()
            val cause = e.message ?: e.javaClass.simpleName
            val latest = _downloads.value.firstOrNull { it.id == entry.id } ?: entry
            upsertDownloadRecord(
                latest.copy(
                    status = DownloadStatus.FAILED,
                    path = "",
                    error = cause,
                ),
            )
            _notice.value = BrowserNotice("Download failed: $cause", actionLabel = "View downloads", downloadId = latest.id)
            if (entry.owner == DownloadOwner.AGENT) synchronized(downloadLines) {
                downloadLines.addLast(
                    "download: failed id=${entry.id} file=\"${entry.fileName}\" cause=\"$cause\"",
                )
            }
            auditLog.log(
                sessionId, "download_failed",
                mapOf("file" to entry.fileName, "cause" to cause),
            )
        }
    }

    /** Publish the human phase of a running download. */
    private fun setDownloadPhase(
        entry: DownloadEntry,
        phase: String,
        written: Long = 0L,
        total: Long = entry.totalBytes,
    ) {
        _downloadProgress.update { current ->
            val existing = current[entry.id]
            current + (entry.id to DownloadProgress(
                id = entry.id,
                downloadedBytes = maxOf(written, existing?.downloadedBytes ?: 0L),
                totalBytes = if (total > 0) total else existing?.totalBytes ?: total,
                bytesPerSecond = existing?.bytesPerSecond ?: 0L,
                etaSeconds = existing?.etaSeconds,
                phase = phase,
            ))
        }
    }

    /** Fallback transport when the page itself cannot fetch the file. */
    private fun downloadHttpFallback(
        event: DriverEvent.Download,
        entry: DownloadEntry,
        ctx: Context,
        folder: DownloadFolder,
        tab: TabState?,
        cookieProfile: DownloadCookieProfile,
        cookieDriver: BrowserDriver?,
        deadlineMs: Long,
        downloadJob: Job?,
        onProgress: (written: Long, total: Long) -> Unit = { _, _ -> },
        onPhase: (String) -> Unit = {},
        onHeaders: (String, String, Long) -> Unit,
    ): Pair<DownloadTarget, Long> {
        var currentPhase = "Connecting"
        return downloadHttp(
            event, entry, ctx, folder,
            pageUrl = tab?.url ?: "",
            cookieProvider = { url ->
                when (cookieProfile) {
                    DownloadCookieProfile.INCOGNITO ->
                        cookieDriver?.downloadCookieHeader(url)
                    DownloadCookieProfile.NORMAL ->
                        cookieDriver?.downloadCookieHeader(url)
                            ?: runCatching {
                                CookieManager.getInstance().getCookie(url)
                            }.getOrNull()
                }
            },
            storeCookies = { url, setCookies ->
                when (cookieProfile) {
                    DownloadCookieProfile.INCOGNITO ->
                        cookieDriver?.storeDownloadCookies(url, setCookies)
                    DownloadCookieProfile.NORMAL ->
                        if (cookieDriver != null) {
                            cookieDriver.storeDownloadCookies(url, setCookies)
                        } else {
                            setCookies.forEach { header ->
                                runCatching {
                                    CookieManager.getInstance().setCookie(url, header)
                                }
                            }
                        }
                }
            },
            isCancelled = { downloadJob?.isCancelled == true },
            onProgress = { writtenNow, totalNow ->
                onProgress(writtenNow, totalNow)
            },
            deadlineMs = deadlineMs,
            onPhase = { phase ->
                currentPhase = phase
                setDownloadPhase(entry, phase, total = entry.totalBytes)
                onPhase(phase)
            },
            onHeaders = onHeaders,
        )
    }

    /** The page could not fetch the file at all; caller falls back. */
    private class PageDownloadUnavailable(message: String) : Exception(message)


    /** One pushed page-download bridge message plus its ack path. */
    private class PageDownloadMessage(
        val json: kotlinx.serialization.json.JsonObject,
        val reply: (String) -> Unit,
    )

    private val pageDownloadRoutes =
        ConcurrentHashMap<String, kotlinx.coroutines.channels.Channel<PageDownloadMessage>>()

    /**
     * Primary same-origin transport over Android's recommended
     * addWebMessageListener bridge: the page fetches with its
     * own cookies/connection and pushes blocks, acked one by
     * one. No polling round-trip, no queue to drain.
     */
    private suspend fun downloadInPagePush(
        driver: BrowserDriver,
        event: DriverEvent.Download,
        entry: DownloadEntry,
        ctx: Context,
        folder: DownloadFolder,
        deadlineMs: Long,
        isCancelled: () -> Boolean,
        onProgress: (written: Long, total: Long) -> Unit,
        onPhase: (String) -> Unit,
        onHeaders: (String, String, Long) -> Unit,
        onTarget: (DownloadTarget) -> Unit,
    ): Pair<DownloadTarget, Long> {
        val token = UUID.randomUUID().toString().replace("-", "")
        val channel =
            kotlinx.coroutines.channels.Channel<PageDownloadMessage>(16)
        pageDownloadRoutes[token] = channel
        driver.setPageDownloadHandler { data, reply ->
            val json = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(data)
                    as? kotlinx.serialization.json.JsonObject
            }.getOrNull() ?: return@setPageDownloadHandler
            val msgToken = (json["token"] as?
                kotlinx.serialization.json.JsonPrimitive)?.content
            val route = msgToken?.let { pageDownloadRoutes[it] }
                ?: return@setPageDownloadHandler
            route.trySend(PageDownloadMessage(json, reply))
        }
        var target: DownloadTarget? = null
        var written = 0L
        var total = event.contentLength
        var mime = event.mimeType
        var headersSeen = false
        try {
            onPhase("Connecting")
            val started = unquoteJsResult(
                driver.evaluateJs(PageDownload.pushStartJs(token, event.url), 10_000),
            )
            if (started == "no-bridge") {
                throw PageDownloadUnavailable(
                    "The page download bridge is not available.",
                )
            }
            onPhase("Waiting for site")
            val startedMs = System.currentTimeMillis()
            var lastChunkMs = startedMs
            while (true) {
                if (isCancelled()) {
                    runCatching {
                        driver.evaluateJs(PageDownload.pushCancelJs(token), 5_000)
                    }
                    throw CancellationException("Download cancelled.")
                }
                val now = System.currentTimeMillis()
                val waitMs = minOf(
                    deadlineMs - now,
                    if (!headersSeen) {
                        startedMs + PageDownload.FIRST_RESPONSE_MS - now
                    } else {
                        lastChunkMs + PageDownload.INACTIVITY_MS - now
                    },
                )
                if (waitMs <= 0) {
                    runCatching {
                        driver.evaluateJs(PageDownload.pushCancelJs(token), 5_000)
                    }
                    if (!headersSeen) {
                        throw PageDownloadUnavailable(
                            "The page did not answer the download in time.",
                        )
                    }
                    throw IllegalStateException(
                        if (now > deadlineMs) {
                            "The download took too long and was stopped. " +
                                "Check the connection and try again."
                        } else {
                            "The site stopped sending the file " +
                                "($written bytes received). Try the download again."
                        },
                    )
                }
                val message = withTimeoutOrNull(waitMs) { channel.receive() }
                    ?: continue
                val json = message.json
                fun text(field: String): String =
                    (json[field] as? kotlinx.serialization.json.JsonPrimitive)
                        ?.content ?: ""
                when (text("kind")) {
                    "headers" -> {
                        headersSeen = true
                        lastChunkMs = System.currentTimeMillis()
                        val headerTotal = text("total").toLongOrNull() ?: -1L
                        if (headerTotal > 0) total = headerTotal
                        if (text("type").isNotBlank()) mime = text("type")
                        val fromHeader = DownloadNames
                            .fromContentDisposition(text("disposition"))
                        val fileName = DownloadNames.safeFileName(
                            fromHeader ?: entry.fileName, mime,
                        )
                        onHeaders(fileName, mime, total)
                        target = DownloadWriter.create(ctx, folder, fileName, mime)
                            .also(onTarget)
                        onPhase("Downloading")
                    }
                    "chunk" -> {
                        val bytes = runCatching {
                            java.util.Base64.getDecoder().decode(text("chunk"))
                        }.getOrNull() ?: throw IllegalStateException(
                            "A part of the file arrived unreadable at byte " +
                                "$written. Try the download again.",
                        )
                        val out = target?.output
                            ?: throw PageDownloadUnavailable(
                                "The page sent the file before its headers.",
                            )
                        try {
                            out.write(bytes)
                        } catch (e: java.io.IOException) {
                            throw IllegalStateException(
                                "Could not write the file to " +
                                    "\"${folder.label}\": " +
                                    (e.message ?: "storage error"),
                            )
                        }
                        written += bytes.size
                        lastChunkMs = System.currentTimeMillis()
                        onProgress(written, total)
                        message.reply("ack:$token:${text("seq")}")
                    }
                    "done" -> {
                        val doneTarget = target
                            ?: throw PageDownloadUnavailable(
                                "The page finished without sending the file.",
                            )
                        if (total > 0 && written < total) {
                            throw IllegalStateException(
                                "The file arrived incomplete " +
                                    "($written of $total bytes). " +
                                    "Try the download again.",
                            )
                        }
                        runCatching { doneTarget.output.close() }
                        return doneTarget to written
                    }
                    "error" -> {
                        val cause = text("error")
                            .ifBlank { "the page could not fetch the file" }
                        if (written == 0L && target == null) {
                            throw PageDownloadUnavailable(cause)
                        }
                        throw IllegalStateException(
                            "The download failed after $written bytes: $cause",
                        )
                    }
                }
            }
        } catch (e: Exception) {
            if (e !is PageDownloadUnavailable) {
                target?.let { runCatching { it.output.close() }; it.abort() }
            }
            throw e
        } finally {
            pageDownloadRoutes.remove(token)
            channel.close()
            if (pageDownloadRoutes.isEmpty()) {
                driver.setPageDownloadHandler(null)
            }
            runCatching {
                driver.evaluateJs(PageDownload.pushCancelJs(token), 5_000)
            }
        }
    }

    /**
     * Standard Android transport: the system DownloadManager
     * service owns the HTTP download (background, retries,
     * connectivity changes, system notification). Used where
     * Android supports it safely: a public Downloads
     * destination outside incognito. It cannot write a SAF
     * chosen folder (destination must be a file URI in
     * app-owned or top-level Downloads storage) and it persists
     * request headers, so incognito/chosen-folder downloads
     * keep the streaming writer instead of leaking cookies
     * into the system download database.
     */
    private suspend fun downloadWithSystemManager(
        event: DriverEvent.Download,
        entry: DownloadEntry,
        ctx: Context,
        pageUrl: String,
        cookieHeader: String?,
        deadlineMs: Long,
        isCancelled: () -> Boolean,
        onProgress: (written: Long, total: Long) -> Unit,
        onPhase: (String) -> Unit,
        onHeaders: (String, String, Long) -> Unit,
        onTarget: (DownloadTarget) -> Unit,
    ): Pair<DownloadTarget, Long> {
        val manager = ctx.getSystemService(Context.DOWNLOAD_SERVICE)
            as? android.app.DownloadManager
            ?: throw IllegalStateException(
                "The system download service is not available on this device.",
            )
        val fileName = DownloadNames.uniqueName(
            entry.fileName,
            DownloadWriter.existingDeviceDownloadNames(ctx),
        )
        var mime = event.mimeType
        var total = event.contentLength
        onHeaders(fileName, mime, total)
        val request = android.app.DownloadManager.Request(Uri.parse(event.url))
            .setTitle(fileName)
            .setMimeType(mime.ifBlank { null })
            .setNotificationVisibility(
                android.app.DownloadManager.Request
                    .VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
            .setDestinationInExternalPublicDir(
                android.os.Environment.DIRECTORY_DOWNLOADS, fileName,
            )
        if (event.userAgent.isNotBlank()) {
            request.addRequestHeader("User-Agent", event.userAgent)
        }
        cookieHeader?.takeIf { it.isNotBlank() }?.let {
            request.addRequestHeader("Cookie", it)
        }
        DownloadHttpPolicy.refererFor(pageUrl, event.url)?.let {
            request.addRequestHeader("Referer", it)
        }
        onPhase("Connecting")
        val systemId = manager.enqueue(request)
        val target = DownloadTarget(
            displayName = fileName,
            location = "",
            output = java.io.ByteArrayOutputStream(),
            onFinish = {},
            onAbort = { runCatching { manager.remove(systemId) } },
        )
        onTarget(target)
        try {
            while (true) {
                if (isCancelled()) {
                    runCatching { manager.remove(systemId) }
                    throw CancellationException("Download cancelled.")
                }
                if (System.currentTimeMillis() > deadlineMs) {
                    runCatching { manager.remove(systemId) }
                    throw IllegalStateException(
                        "The download took too long and was stopped. " +
                            "Check the connection and try again.",
                    )
                }
                val query = android.app.DownloadManager.Query()
                    .setFilterById(systemId)
                var status = -1
                var reason = 0
                var downloaded = 0L
                var localUri = ""
                manager.query(query)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        fun col(name: String): Int =
                            cursor.getColumnIndex(name)
                        status = col(android.app.DownloadManager.COLUMN_STATUS)
                            .takeIf { it >= 0 }?.let { cursor.getInt(it) } ?: -1
                        reason = col(android.app.DownloadManager.COLUMN_REASON)
                            .takeIf { it >= 0 }?.let { cursor.getInt(it) } ?: 0
                        downloaded = col(
                            android.app.DownloadManager
                                .COLUMN_BYTES_DOWNLOADED_SO_FAR,
                        ).takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: 0L
                        val totalCol = col(
                            android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES,
                        )
                        if (totalCol >= 0 && cursor.getLong(totalCol) > 0) {
                            total = cursor.getLong(totalCol)
                        }
                        val uriCol = col(
                            android.app.DownloadManager.COLUMN_LOCAL_URI,
                        )
                        if (uriCol >= 0) {
                            localUri = cursor.getString(uriCol) ?: ""
                        }
                        val typeCol = col(
                            android.app.DownloadManager.COLUMN_MEDIA_TYPE,
                        )
                        if (typeCol >= 0) {
                            cursor.getString(typeCol)
                                ?.takeIf { it.isNotBlank() }?.let { mime = it }
                        }
                    }
                }
                when (status) {
                    android.app.DownloadManager.STATUS_SUCCESSFUL -> {
                        onHeaders(fileName, mime, total)
                        onProgress(downloaded, total)
                        val done = DownloadTarget(
                            displayName = fileName,
                            location = localUri,
                            output = java.io.ByteArrayOutputStream(),
                            onFinish = {},
                            onAbort = {},
                        )
                        onTarget(done)
                        return done to downloaded
                    }
                    android.app.DownloadManager.STATUS_FAILED -> {
                        onProgress(downloaded, total)
                        throw IllegalStateException(
                            if (reason in 400..599) {
                                "The site answered HTTP $reason for the download."
                            } else {
                                "The system download failed (reason $reason). " +
                                    "Check the connection and try again."
                            },
                        )
                    }
                    android.app.DownloadManager.STATUS_PAUSED ->
                        onPhase("Waiting for site")
                    android.app.DownloadManager.STATUS_RUNNING -> {
                        onPhase("Downloading")
                        onProgress(downloaded, total)
                    }
                    else -> onPhase("Connecting")
                }
                delay(400)
            }
        } catch (e: CancellationException) {
            runCatching { manager.remove(systemId) }
            throw e
        }
    }

    /**
     * Primary transport: fetch in the page context and stream the
     * chunks to the target as they arrive. Throws
     * [PageDownloadUnavailable] only when nothing was written yet,
     * so the caller can fall back to the HTTP client cleanly; a
     * failure after bytes arrived is reported as itself.
     */
    private suspend fun downloadInPage(
        driver: BrowserDriver,
        event: DriverEvent.Download,
        entry: DownloadEntry,
        ctx: Context,
        folder: DownloadFolder,
        deadlineMs: Long,
        isCancelled: () -> Boolean,
        onProgress: (written: Long, total: Long) -> Unit,
        onPhase: (String) -> Unit,
        onHeaders: (String, String, Long) -> Unit,
        onTarget: (DownloadTarget) -> Unit,
    ): Pair<DownloadTarget, Long> {
        if (driver.pageDownloadBridgeSupported) {
            return downloadInPagePush(
                driver, event, entry, ctx, folder, deadlineMs,
                isCancelled, onProgress, onPhase, onHeaders, onTarget,
            )
        }
        val key = "__tovDownload_" + entry.id
        var target: DownloadTarget? = null
        var written = 0L
        var total = event.contentLength
        var mime = event.mimeType
        try {
            onPhase("Connecting")
            driver.evaluateJs(PageDownload.startJs(key, event.url), 10_000)
            onPhase("Waiting for site")
            val startedMs = System.currentTimeMillis()
            var lastChunkMs = startedMs
            var headersSeen = false
            while (true) {
                if (isCancelled()) {
                    runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                    throw CancellationException("Download cancelled.")
                }
                val now = System.currentTimeMillis()
                if (now > deadlineMs) {
                    runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                    throw IllegalStateException(
                        "The download took too long and was stopped. " +
                            "Check the connection and try again.",
                    )
                }
                if (!headersSeen && now - startedMs > PageDownload.FIRST_RESPONSE_MS) {
                    runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                    throw PageDownloadUnavailable(
                        "The page did not answer the download in time.",
                    )
                }
                if (headersSeen && now - lastChunkMs > PageDownload.INACTIVITY_MS) {
                    runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                    throw IllegalStateException(
                        "The site stopped sending the file " +
                            "($written bytes received). Try the download again.",
                    )
                }
                delay(30)
                val raw = unquoteJsResult(
                    runCatching { driver.evaluateJs(PageDownload.pollJs(key), 10_000) }
                        .getOrElse { e ->
                            if (written == 0L && target == null) {
                                throw PageDownloadUnavailable(
                                    e.message ?: "The page could not fetch the file.",
                                )
                            }
                            throw e
                        },
                )
                val meta = runCatching {
                    kotlinx.serialization.json.Json.parseToJsonElement(raw)
                        as? kotlinx.serialization.json.JsonObject
                }.getOrNull() ?: continue
                fun text(field: String): String =
                    (meta[field] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
                fun bool(field: String): Boolean =
                    (meta[field] as? kotlinx.serialization.json.JsonPrimitive)
                        ?.content?.toBooleanStrictOrNull() ?: false
                when (text("state")) {
                    "missing" -> if (written == 0L && target == null) {
                        throw PageDownloadUnavailable("The page is no longer open.")
                    } else {
                        throw IllegalStateException(
                            "The page closed while the file was downloading " +
                                "($written bytes received). Try the download again.",
                        )
                    }
                    "error" -> {
                        val cause = text("error").ifBlank { "the page could not fetch the file" }
                        if (written == 0L && target == null) {
                            throw PageDownloadUnavailable(cause)
                        }
                        throw IllegalStateException(
                            "The download failed after $written bytes: $cause",
                        )
                    }
                    "downloading" -> if (!headersSeen) {
                        headersSeen = true
                        lastChunkMs = System.currentTimeMillis()
                        val headerTotal = text("total").toLongOrNull() ?: -1L
                        if (headerTotal > 0) total = headerTotal
                        val headerType = text("type")
                        if (headerType.isNotBlank()) mime = headerType
                        val fromHeader = DownloadNames.fromContentDisposition(
                            text("disposition"),
                        )
                        val fileName = DownloadNames.safeFileName(
                            fromHeader ?: entry.fileName, mime,
                        )
                        onHeaders(fileName, mime, total)
                        target = DownloadWriter.create(ctx, folder, fileName, mime)
                            .also(onTarget)
                        onPhase("Downloading")
                    }
                }
                val chunk = text("chunk")
                if (chunk.isNotEmpty()) {
                    val bytes = runCatching {
                        java.util.Base64.getDecoder().decode(chunk)
                    }.getOrNull() ?: throw IllegalStateException(
                        "A part of the file arrived unreadable at byte $written. " +
                            "Try the download again.",
                    )
                    val out = target?.output ?: throw PageDownloadUnavailable(
                        "The page sent the file before its headers were read.",
                    )
                    try {
                        out.write(bytes)
                    } catch (e: java.io.IOException) {
                        throw IllegalStateException(
                            "Could not write the file to \"${folder.label}\": " +
                                (e.message ?: "storage error"),
                        )
                    }
                    written += bytes.size
                    lastChunkMs = System.currentTimeMillis()
                    onProgress(written, total)
                }
                if (bool("done") && chunk.isEmpty()) {
                    val doneTarget = target ?: throw PageDownloadUnavailable(
                        "The page finished without sending the file.",
                    )
                    if (total > 0 && written < total) {
                        throw IllegalStateException(
                            "The file arrived incomplete ($written of $total bytes). " +
                                "Try the download again.",
                        )
                    }
                    runCatching { doneTarget.output.close() }
                    return doneTarget to written
                }
            }
        } catch (e: Exception) {
            if (e !is PageDownloadUnavailable) {
                target?.let { runCatching { it.output.close() }; it.abort() }
            }
            throw e
        } finally {
            runCatching { driver.evaluateJs(PageDownload.cleanupJs(key), 5_000) }
        }
    }

    /**
     * HTTP download with resilience (Android guidance: the app
     * owns the download and must ensure retries on network
     * loss). Transient failures — stream reset, dropped
     * connection, timeout, 5xx — retry with backoff (honouring
     * `Retry-After`); a partial file resumes via Range when the
     * server honours it and restarts cleanly when it does not;
     * the last attempt falls back to HTTP/1.1 in case HTTP/2
     * streams keep resetting. All attempts share one client and
     * connection pool ([downloadHttpClient]); the HTTP/1.1 client
     * is derived from it, so it shares the pool too.
     *
     * The request presents like the browser's (FRED audit,
     * 16/12/2026): 15s connect / 60s read timeouts for slowly
     * generated files, Accept / Accept-Language from the device,
     * `Accept-Encoding: identity` so Range offsets and totals are
     * exact, and Cookie/Referer re-scoped on every redirect hop by
     * [DownloadHopHeadersInterceptor] instead of riding along to
     * whatever host a redirect lands on.
     */
    private fun downloadHttp(
        event: DriverEvent.Download,
        entry: DownloadEntry,
        ctx: Context,
        folder: DownloadFolder,
        pageUrl: String,
        cookieProvider: (String) -> String?,
        storeCookies: (String, List<String>) -> Unit,
        isCancelled: () -> Boolean = { false },
        onProgress: (written: Long, total: Long) -> Unit = { _, _ -> },
        deadlineMs: Long = System.currentTimeMillis() + PageDownload.DEADLINE_MS,
        onPhase: (String) -> Unit = {},
        onHeaders: (String, String, Long) -> Unit,
    ): Pair<DownloadTarget, Long> {
        var target: DownloadTarget? = null
        var written = 0L
        var total = -1L
        var mime = event.mimeType
        var fileName = entry.fileName
        var validator: String? = null // ETag / Last-Modified for If-Range
        var lastFailure: String? = null
        var restarts = 0

        fun discardPartial() {
            target?.let { runCatching { it.output.close() }; it.abort() }
            target = null
            written = 0L
        }

        /** Sleep that still notices cancellation (Retry-After can be long). */
        fun sleepCancellable(ms: Long) {
            var remaining = ms
            while (remaining > 0) {
                if (isCancelled()) throw CancellationException("Download cancelled.")
                val chunk = minOf(remaining, 250L)
                try {
                    Thread.sleep(chunk)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    if (isCancelled()) throw CancellationException("Download cancelled.")
                    throw e
                }
                remaining -= chunk
            }
        }

        try {
            var attempt = 0
            while (attempt < DownloadRetry.MAX_ATTEMPTS) {
                if (isCancelled()) throw CancellationException("Download cancelled.")
                if (System.currentTimeMillis() > deadlineMs) {
                    throw IllegalStateException(
                        "The download took too long and was stopped. " +
                            "Check the connection and try again.",
                    )
                }
                attempt++
                onPhase(
                    if (attempt == 1) "Connecting"
                    else "Retrying $attempt of ${DownloadRetry.MAX_ATTEMPTS}",
                )
                val lastAttempt = attempt == DownloadRetry.MAX_ATTEMPTS
                // Diagnostic record for this attempt: timing, status
                // and host only — never path/query/cookie/token.
                val attemptStartedNs = System.nanoTime()
                val attemptHosts = mutableListOf<String>()
                var attemptStatus: Int? = null
                var attemptProtocol: String? = null
                var attemptLogged = false
                fun logAttempt(outcome: String, errorType: String? = null) {
                    if (attemptLogged) return
                    attemptLogged = true
                    auditLog.log(
                        sessionId, "download_http_attempt",
                        DownloadHttpPolicy.diagnosticDetail(
                            attempt = attempt,
                            hosts = attemptHosts.ifEmpty {
                                listOf(
                                    runCatching { URI(event.url).host }
                                        .getOrNull() ?: "",
                                )
                            },
                            status = attemptStatus,
                            protocol = attemptProtocol,
                            elapsedMs =
                                (System.nanoTime() - attemptStartedNs) / 1_000_000L,
                            bytesWritten = written,
                            outcome = outcome,
                            errorType = errorType,
                        ),
                    )
                }
                try {
                    val builder = Request.Builder().url(event.url)
                    if (event.userAgent.isNotBlank()) {
                        builder.header("User-Agent", event.userAgent)
                    }
                    builder.header("Accept", DownloadHttpPolicy.acceptHeader(event.mimeType))
                    builder.header(
                        "Accept-Language",
                        DownloadHttpPolicy.acceptLanguageHeader(
                            java.util.Locale.getDefault().toLanguageTag(),
                        ),
                    )
                    // No compression: Range resume and the known total
                    // must describe the bytes actually written.
                    builder.header("Accept-Encoding", "identity")
                    // Cookie and Referer are NOT set here: the hop
                    // interceptor sets them fresh for each request
                    // URL, so they never leak across a redirect.
                    if (written > 0) {
                        builder.header("Range", "bytes=$written-")
                        validator?.let { builder.header("If-Range", it) }
                    }
                    val baseClient =
                        if (lastAttempt) downloadHttp1Client else downloadHttpClient
                    val remainingMs = (deadlineMs - System.currentTimeMillis())
                        .coerceAtLeast(1L)
                    val client = baseClient.newBuilder()
                        .callTimeout(remainingMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                        .addNetworkInterceptor(
                            DownloadHopHeadersInterceptor(
                                pageUrl = pageUrl,
                                // Per-hop cookies from the source
                                // tab's own profile (incognito
                                // downloads included); response
                                // cookies return to that profile,
                                // so a redirect's session cookie is
                                // honoured on the next hop without
                                // ever crossing profiles.
                                cookieProvider = cookieProvider,
                                storeCookies = storeCookies,
                                onHost = { host -> attemptHosts += host },
                            ),
                        )
                        .build()
                    val call = client.newCall(builder.build())
                    downloadCalls[entry.id] = call
                    onPhase("Waiting for site")
                    try {
                    call.execute().use { response ->
                        attemptStatus = response.code
                        attemptProtocol = response.protocol.toString()
                        if (DownloadRetry.isTransientHttp(response.code)) {
                            throw TransientDownloadHttpException(
                                response.code,
                                DownloadRetry.retryAfterMs(
                                    response.header("Retry-After"),
                                    System.currentTimeMillis(),
                                ),
                            )
                        }
                        if (!response.isSuccessful && response.code != 416) {
                            throw IllegalStateException(
                                "The site answered HTTP ${response.code} " +
                                    "for the download.",
                            )
                        }
                        val range = DownloadRetry.parseContentRange(
                            response.header("Content-Range"),
                        )
                        when (DownloadRetry.resumeAction(
                            response.code, written, range, total,
                        )) {
                            DownloadRetry.ResumeAction.COMPLETE -> {
                                val done = target
                                    ?: throw IllegalStateException(
                                        "The download could not be completed.",
                                    )
                                runCatching { done.output.close() }
                                logAttempt("complete")
                                return done to written
                            }
                            DownloadRetry.ResumeAction.RESTART_NEW_REQUEST -> {
                                if (++restarts > DownloadRetry.MAX_ATTEMPTS) {
                                    throw IllegalStateException(
                                        "The site would not resume or " +
                                            "restart the download cleanly.",
                                    )
                                }
                                discardPartial()
                                logAttempt("restart")
                                attempt-- // restart does not burn a retry
                                return@use
                            }
                            DownloadRetry.ResumeAction.RESTART_WITH_BODY ->
                                if (written > 0) discardPartial()
                            DownloadRetry.ResumeAction.APPEND -> Unit
                        }
                        val body = response.body ?: throw IllegalStateException(
                            "The site sent an empty download response.",
                        )
                        mime = body.contentType()?.toString() ?: event.mimeType
                        val fromHeader = DownloadNames.fromContentDisposition(
                            response.header("Content-Disposition") ?: "",
                        )
                        fileName = DownloadNames.safeFileName(
                            fromHeader ?: entry.fileName, mime,
                        )
                        total = when {
                            range != null && range.total > 0 -> range.total
                            body.contentLength() > 0 ->
                                written + body.contentLength()
                            else -> total
                        }
                        validator = response.header("ETag")
                            ?: response.header("Last-Modified") ?: validator
                        onHeaders(fileName, mime, total)
                        onPhase("Downloading")
                        val out = (target ?: DownloadWriter.create(
                            ctx, folder, fileName, mime,
                        ).also { target = it }).output
                        var lastReport = written
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (isCancelled()) {
                                    throw CancellationException(
                                        "Download cancelled.",
                                    )
                                }
                                val read = input.read(buffer)
                                if (read < 0) break
                                try {
                                    out.write(buffer, 0, read)
                                } catch (e: java.io.IOException) {
                                    throw IllegalStateException(
                                        "Could not write the file to " +
                                            "\"${folder.label}\": " +
                                            (e.message ?: "storage error"),
                                    )
                                }
                                written += read
                                onProgress(written, total)
                                if (written - lastReport >= 256 * 1024) {
                                    lastReport = written
                                    target?.let { t ->
                                        upsertDownloadRecord(
                                            entry.copy(
                                                fileName = t.displayName,
                                                path = t.location,
                                                totalBytes = total,
                                                downloadedBytes = written,
                                                mimeType = mime,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    } finally {
                        downloadCalls.remove(entry.id, call)
                    }
                    if (target == null) continue // clean restart requested
                    if (total > 0 && written < total) {
                        throw java.io.EOFException(
                            "unexpected end of file: $written of $total bytes",
                        )
                    }
                    val done = target!!
                    runCatching { done.output.close() }
                    logAttempt("ok")
                    return done to written
                } catch (e: CancellationException) {
                    logAttempt("cancelled", e.javaClass.simpleName)
                    throw e
                } catch (e: IllegalStateException) {
                    logAttempt("failed", e.javaClass.simpleName)
                    throw e // definitive answer (HTTP 4xx, storage, ...)
                } catch (e: java.io.IOException) {
                    if (isCancelled()) {
                        // Call.cancel() surfaces as an IOException;
                        // the user's cancel is the real cause.
                        logAttempt("cancelled", e.javaClass.simpleName)
                        throw CancellationException("Download cancelled.")
                    }
                    val retryable = e is TransientDownloadHttpException ||
                        DownloadRetry.isTransientError(e)
                    if (!retryable) {
                        logAttempt("failed", e.javaClass.simpleName)
                        throw e
                    }
                    lastFailure = DownloadRetry.plainCause(e)
                    if (lastAttempt) {
                        logAttempt("failed", e.javaClass.simpleName)
                        break
                    }
                    logAttempt("retry", e.javaClass.simpleName)
                    onPhase(
                        "Retrying ${attempt + 1} of ${DownloadRetry.MAX_ATTEMPTS}",
                    )
                    sleepCancellable(
                        minOf(
                            DownloadRetry.waitMs(
                                attempt,
                                (e as? TransientDownloadHttpException)?.retryAfterMs,
                            ),
                            (deadlineMs - System.currentTimeMillis())
                                .coerceAtLeast(0L),
                        ),
                    )
                }
            }
            throw IllegalStateException(
                "The download kept failing after " +
                    "${DownloadRetry.MAX_ATTEMPTS} attempts" +
                    (lastFailure?.let { ": $it" } ?: "") +
                    ". Check the connection and try again.",
            )
        } catch (e: Exception) {
            // Never leave a partial/pending file behind on failure
            // or cancellation; the caller only sees the target on
            // success.
            discardPartial()
            throw e
        }
    }

    /**
     * Read a finished download back for the agent (web_read_download):
     * text-like files return their text for the tool layer to page
     * (audit item 4); anything else reports name/size/type and
     * where it lives.
     */
    suspend fun readDownload(id: String): String {
        auditLog.log(sessionId, "read_download", mapOf("download" to id))
        val entry = store?.downloads()?.firstOrNull { it.id == id }
            ?: return "ok=false effect=refused error=\"No download with id $id. " +
                "Downloads report their id when they finish.\""
        if (entry.owner != DownloadOwner.AGENT) {
            return "ok=false effect=refused error=\"Download $id is the user's own " +
                "download, not an agent download, so its content is not readable here.\""
        }
        return when (entry.status) {
            DownloadStatus.RUNNING ->
                "Download ${entry.id} (\"${entry.fileName}\") is still running: " +
                    "${entry.downloadedBytes} bytes so far. Wait, then read it again."
            DownloadStatus.FAILED ->
                "Download ${entry.id} (\"${entry.fileName}\") failed: ${entry.error}"
            DownloadStatus.CANCELLED ->
                "Download ${entry.id} (\"${entry.fileName}\") was cancelled by " +
                    "the user, so there is no file. Do not restart it; ask " +
                    "the user, or continue without it."
            DownloadStatus.DONE -> {
                val ctx = appContext
                    ?: return "Downloads are not available in this session."
                if (!DownloadNames.isTextLike(entry.mimeType, entry.fileName)) {
                    return "Downloaded file \"${entry.fileName}\" (${entry.downloadedBytes} bytes, " +
                        "${entry.mimeType.ifBlank { "unknown type" }}) is saved at ${entry.path}. " +
                        "It is not a text file, so its content is not shown here."
                }
                val cap = 2_000_000
                var readBytes = 0
                val text = try {
                    val stream = if (entry.path.startsWith("content://")) {
                        ctx.contentResolver.openInputStream(Uri.parse(entry.path))
                    } else {
                        java.io.File(entry.path).takeIf { it.exists() }?.inputStream()
                    } ?: return "The downloaded file \"${entry.fileName}\" could not be opened " +
                        "at ${entry.path}; it may have been moved or deleted."
                    stream.use { input ->
                        val buffer = ByteArray(cap + 1)
                        var filled = 0
                        while (filled < buffer.size) {
                            val read = input.read(buffer, filled, buffer.size - filled)
                            if (read < 0) break
                            filled += read
                        }
                        readBytes = filled
                        String(buffer, 0, filled, Charsets.UTF_8)
                    }
                } catch (e: Exception) {
                    return "Could not read \"${entry.fileName}\": " +
                        (e.message ?: e.javaClass.simpleName)
                }
                if (readBytes > cap) {
                    text.take(cap) +
                        "\n[The downloaded file is larger than the app holds " +
                        "(${entry.downloadedBytes} bytes); only the first $cap " +
                        "bytes were read and the rest was not held. " +
                        "The full file is at ${entry.path}.]"
                } else {
                    text
                }
            }
        }
    }

    private fun TabState.toInfo(): TabInfo = TabInfo(
        id = id, url = url, title = title, isActive = id == viewedTabIdInternal,
        mode = mode, loading = loading, progress = progress,
        canGoBack = canGoBack, canGoForward = canGoForward, error = error,
        desktopSite = desktopSite,
        isAgentActive = id == agentTabIdInternal,
        discarded = discarded,
        openerTabId = openerTabId,
    )

    private fun updateTabsFlow() {
        _tabs.value = tabsMap.values.map { it.toInfo() }
        _activeTabId.value = viewedTabIdInternal
        _agentTabId.value = agentTabIdInternal
        _taskActive.value = _taskBrief.value != null
        _takeoverActiveFlow.value = takeoverActive
    }

    private fun setAgentTab(tab: TabState?) {
        agentTabIdInternal = tab?.takeIf { isAgentVisible(it) }?.id
        tab?.lastUsedAt = System.currentTimeMillis()
        updateTabsFlow()
    }

    /**
     * A NEW tab the agent just opened becomes the viewed tab too
     * (Duy, 16/12/2026): he wants to see what the AI opened. This
     * is only for creation — continuing on an existing AI tab or
     * the agent switching between its tabs never yanks the viewed
     * tab away from wherever Duy left it. When he is in Chat the
     * tab simply becomes current for when he opens Browser.
     */
    private fun showNewAgentTab(tab: TabState) {
        setAgentTab(tab)
        viewedTabIdInternal = tab.id
        tab.lastUsedAt = System.currentTimeMillis()
        _webViewGeneration.value++
        updateTabsFlow()
    }

    /**
     * Tabs the agent may see (origin rule, Duy 13/12/2026): every
     * AI-collab tab, whichever chat opened it — an AI-opened tab
     * stays the AI's until the user actively turns AI mode off, and
     * a later task from another chat continues on it. User/incognito
     * tabs never leak, not even as a count.
     */
    fun agentTabs(): List<TabInfo> =
        tabsMap.values.filter { isAgentVisible(it) }.map { it.toInfo() }

    private fun isAgentVisible(tab: TabState): Boolean =
        tab.mode == TabMode.AI_COLLAB

    /** The AI tab the agent operates on, or null. Never a user/incognito tab. */
    private fun agentTab(): TabState? =
        agentTabIdInternal?.let { tabsMap[it] }?.takeIf { isAgentVisible(it) }
            ?: tabsMap.values.filter { isAgentVisible(it) }
                .maxByOrNull { it.lastUsedAt }
                ?.also { agentTabIdInternal = it.id }

    /** Compact glance of the AI tabs (title/domain only, no content). */
    fun browserGlance(): String = com.example.byokchat.tools.BrowserGlance.render(
        agentTabs().map { Triple(it.id, it.url, it.title) },
        agentTab()?.id,
    )

    private fun appendNotice(text: String) {
        agentTabNotice = listOfNotNull(agentTabNotice, text).joinToString("\n")
    }

    private fun consumeNotice(): String? = agentTabNotice.also { agentTabNotice = null }

    /**
     * Explicit boundary result for read-type tools when there is no
     * AI tab to read: the user's own tab is private and was NOT read,
     * and no blank AI tab was silently created instead.
     */
    private fun noAiTabSnapshot(): BrowserSnapshot {
        val active = viewedTab()
        val error = when {
            active != null && active.mode == TabMode.INCOGNITO ->
                "No AI tab is open, and the tab on screen is incognito, so it was not read. " +
                    "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab."
            active != null && active.mode == TabMode.USER ->
                "No AI tab is open, and the tab on screen is the user's own private tab, " +
                    "so it was not read. Next step: web_url (action 'current_tab' or 'new_tab') to open an " +
                    "AI tab, or ask the user to enable With AI on their tab."
            else ->
                "No AI tab is open, so there is no page to read. Next step: " +
                    "web_url (action 'current_tab' or 'new_tab') to open an AI tab."
        }
        return errorSnapshot(error)
    }

    /** True while the viewed tab's WebView is in the virtual Presentation. */
    fun isViewedWebViewVirtualHosted(): Boolean {
        val tab = viewedTab() ?: return false
        return drivers[tab.id]?.virtualHostedNow == true
    }

    /**
     * Browser foreground reclaim: BrowserScreen needs the WebView on
     * the real window, so any virtual screen still holding it (for
     * any reason) is released first. One WebView, one home.
     */
    fun reclaimViewedWebView() {
        val tab = viewedTab() ?: return
        runCatching { drivers[tab.id]?.releaseVirtualScreen() }
        // Browser is showing the tab again: prepare reclaim from
        // behind Chat without detaching it first (the detached
        // gap hitched playing media); AndroidView's factory
        // removes + re-adds in the same frame.
        runCatching { (drivers[tab.id] as? WebViewDriver)?.prepareReclaimFromPark() }
    }

    /**
     * The Browser screen is releasing [view] (leaving for Chat, or
     * the viewed tab changed). If its media is playing, park the
     * WebView invisibly in the activity window so playback continues;
     * otherwise let the normal detach happen.
     */
    fun parkWebViewForPlayback(view: android.webkit.WebView) {
        val driver = drivers.values.filterIsInstance<WebViewDriver>()
            .firstOrNull { it.webViewOrNull() === view } ?: return
        runCatching { driver.parkForPlayback(view, fromRelease = true) }
    }

    /** The active tab's WebView for the UI wave to show with AndroidView, or null before first use / with a non-WebView driver (tests). */
    suspend fun activeWebView(): WebView? {
        val tab = viewedTab() ?: return null
        reclaimViewedWebView()
        val driver = driverFor(tab)
        val wv = if (driver is WebViewDriver) driver.ensureCreated() else null
        if (tab.discarded || tab.pendingRestoreUrl != null) {
            // Viewed tab restoring (process restart): hand the
            // WebView to the UI now, load its saved state/URL
            // into it without blocking composition.
            scope.launch {
                runCatching { ensureTabLive(tab, agentDriven = false) }
            }
        }
        return wv
    }

    /**
     * UI-only JS evaluation (browser UI wave, brief §7 element picking):
     * runs the UI's own overlay JS in the active tab and returns the
     * unquoted result. No checkpoint, no audit entry, no model
     * involvement — the UI's selection overlay only, never model code.
     * Returns "null" when there is no tab or the run fails.
     */
    suspend fun evaluateForUi(js: String): String {
        val tab = viewedTab() ?: return "null"
        return runCatching { unquoteJsResult(driverFor(tab).evaluateJs(js)) }.getOrDefault("null")
    }

    // ---------- Motion recorder ----------

    /**
     * Start recording one hand movement on the viewed tab. Refusals
     * name the cause in place: no page, incognito (a private visit
     * must not land in the store), or the agent driving.
     */
    fun startMotionRecording(): String? {
        if (_motionRecording.value != null) {
            return "Already recording. Do the gesture, then tap Stop."
        }
        val tab = viewedTab()
            ?: return "Open a web page first, then tap Record script."
        if (tab.mode == TabMode.INCOGNITO) {
            return "Recording is not available in an incognito tab, " +
                "so a private visit never lands in Saved scripts. " +
                "Open the page in a normal tab to record it."
        }
        if (_ownership.value == BrowserOwnership.AgentDriving) {
            return "The agent is driving this tab, so your touches are " +
                "locked out. Take over first, then record."
        }
        val url = tab.url
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return "Open a web page first, then tap Record script."
        }
        val driver = driverFor(tab) as? WebViewDriver
            ?: return "Recording is not available in this browser session."
        _motionRecording.value = MotionRecording(
            tabId = tab.id,
            startUrl = url,
            startedAtMs = System.currentTimeMillis(),
        )
        driver.motionCapture = { samples -> onMotionGesture(tab.id, samples) }
        return null
    }

    /** Stop recording; the review sheet decides save or discard. */
    fun stopMotionRecording(): MotionRecording? {
        val recording = _motionRecording.value ?: return null
        _motionRecording.value = null
        (drivers[recording.tabId] as? WebViewDriver)?.motionCapture = null
        return recording
    }

    private fun onMotionGesture(tabId: String, samples: List<RawTouchSample>) {
        // Whole manipulation (Duy, 20/12/2026): segments accumulate
        // with their gaps until Stop, instead of each gesture
        // replacing the last. Replay is fixed; only start is a parameter.
        _motionRecording.update { current ->
            if (current == null || current.tabId != tabId) return@update current
            val firstMs = current.firstSampleMs ?: samples.firstOrNull()?.timeMs
                ?: return@update current
            val offset = (samples.first().timeMs - firstMs).coerceAtLeast(0)
            val profile = if (current.profile == null) {
                MotionScripts.fromSamples(samples)
            } else {
                MotionScripts.appendSegment(current.profile, samples, offset)
            } ?: return@update current
            val segments = profile.effectiveSegments().size
            current.copy(
                profile = profile,
                firstSampleMs = firstMs,
                notice = "Recorded $segments touch segment(s), " +
                    "${profile.durationMs} ms so far. Keep going, or tap Stop to save.",
                noticeSeq = current.noticeSeq + 1,
            )
        }
    }

    private fun onMotionNotice(tabId: String, notice: String) {
        _motionRecording.update { current ->
            if (current == null || current.tabId != tabId) current
            else current.copy(notice = notice, noticeSeq = current.noticeSeq + 1)
        }
    }

    /**
     * Why a script/motion run must stop now under the user's
     * script-scope setting (or Stop), or null while it may run.
     */
    private fun scriptLifetimeViolation(
        level: ScriptScopeLevel,
        tabId: String,
        startUrl: String,
    ): String? {
        if (_ownership.value == BrowserOwnership.Stopped || stopGuardActive()) {
            return "the user stopped the agent"
        }
        val tab = tabsMap[tabId]
        return ScriptLifetime.violation(level, startUrl, tab != null, tab?.url ?: "")
    }

    /**
     * Replay one recorded motion on the AI tab as real finger
     * touches. Returns a plain result line; refusals name the cause.
     */
    suspend fun runMotion(
        script: UserScript,
        values: kotlinx.serialization.json.JsonObject,
        lifetimeLevel: ScriptScopeLevel? = null,
        lifetimeStartUrl: String? = null,
    ): String {
        awaitAgentDriving()?.let { return "Could not run the motion: $it" }
        ensureAgentTask(createTabIfMissing = false)
        if (!awaitLoginGateIfNeeded()) return "Could not run the motion: ${loginTimeoutMessage()}"
        val tab = agentTab()
            ?: return "Could not run the motion: no AI tab is open. " +
                "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab."
        val (profile, decodeError) = MotionScripts.decode(script.code)
        if (profile == null) return "Motion \"${script.name}\" cannot run: $decodeError"
        val (plan, planError) = MotionScripts.plan(profile, values)
        if (plan == null) return "Motion \"${script.name}\" was not run: $planError"
        ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
        signalActionExecuted()
        val lockedBefore = lockedSnapshot(driverFor(tab))
        val scopeLevel = lifetimeLevel ?: browserSettings().scriptScope
        val startUrl = lifetimeStartUrl ?: tab.url
        return try {
            // Lifetime scope: leaving the page (Current page), closing
            // the tab, or Stop ends the replay promptly, mid-gesture.
            val stoppedCause = coroutineScope {
                val replay = async { driverFor(tab).replayMotion(plan) }
                var cause: String? = null
                while (!replay.isCompleted) {
                    cause = scriptLifetimeViolation(scopeLevel, tab.id, startUrl)
                    if (cause != null) {
                        replay.cancel()
                        break
                    }
                    delay(50)
                }
                if (cause == null) replay.await()
                cause
            }
            val lockedWarning = finishLockedGuard(
                driverFor(tab), lockedBefore, script.id,
            )
            if (stoppedCause != null) {
                return "Motion \"${script.name}\" stopped: $stoppedCause." +
                    (lockedWarning?.let { "\n$it" } ?: "")
            }
            val settle = settleForRead(tab)
            auditLog.log(sessionId, "motion_run", mapOf("name" to script.name, "gesture" to plan.gesture))
            "Motion \"${script.name}\" (${plan.gesture}) done." +
                (if (settle != null && !settle.settled) {
                    "\n[readiness: ${settle.reason}; page may still be changing]"
                } else "") +
                (lockedWarning?.let { "\n$it" } ?: "")
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                finishLockedGuard(driverFor(tab), lockedBefore, script.id)
            }
            throw e
        } catch (e: Exception) {
            val lockedWarning = finishLockedGuard(
                driverFor(tab), lockedBefore, script.id,
            )
            "Motion \"${script.name}\" failed: ${e.message ?: e.javaClass.simpleName}" +
                (lockedWarning?.let { "\n$it" } ?: "")
        }
    }

    /** Clears [selectedTextForAi] after the UI has opened the brief popup for it. */
    fun consumeSelectedTextForAi() {
        _selectedTextForAi.value = null
    }

    // ---------- Snapshots ----------

    private fun blankSnapshot(): BrowserSnapshot =
        BrowserSnapshot("", "", "", false, null, tabs.value)

    private fun errorSnapshot(error: String, changed: Boolean = false): BrowserSnapshot {
        // Agent-side truth only (12/12/2026): never borrow the user's
        // tab to describe the agent's situation. When no AI tab is
        // active the state line says so, instead of reporting the
        // user tab as "loaded" next to an empty AI tab list.
        val tab = agentTab()
        val stateLine = if (tab != null) {
            StateLine.build(
                loaded = !tab.loading,
                presentation = null,
                inViewCount = 0,
                belowTotal = 0,
            ) + if (_ownership.value == BrowserOwnership.Stopped || stopGuardActive()) {
                " \u00b7 browsing task stopped"
            } else {
                ""
            }
        } else {
            val aiTabs = tabsMap.values.count { it.mode == TabMode.AI_COLLAB }
            buildString {
                append(
                    if (aiTabs == 0) "state: no AI tab open · presentation: not shared"
                    else "state: AI tab not selected ($aiTabs AI tab(s) open) · presentation: not shared",
                )
                when {
                    _ownership.value == BrowserOwnership.Stopped || stopGuardActive() ->
                        append(" · browsing task stopped")
                    _ownership.value == BrowserOwnership.UserDriving ->
                        append(" · user is driving")
                    else -> Unit
                }
            }
        }
        return BrowserSnapshot(
            tab?.url ?: "", tab?.title ?: "", "", changed, error, tabs.value,
            stateLine = stateLine, note = consumeNotice(), tabId = tab?.id,
            effect = BrowserEffect.REFUSED,
            presentation = if (tab == null) BrowserPresentation.NOT_SHARED
            else BrowserPresentation.DETACHED,
        )
    }

    private fun hostOf(url: String): String = try {
        normalizeBrowserHost(URI(url).host ?: "")
    } catch (e: Exception) {
        ""
    }

    private fun originOf(url: String): String = try {
        val uri = URI(url)
        val port = if (uri.port == -1) "" else ":${uri.port}"
        "${uri.scheme?.lowercase()}://${uri.host?.lowercase()}$port"
    } catch (e: Exception) {
        ""
    }

    /** The URL without query/fragment — the only form of a URL that ever reaches the audit log. */
    private fun urlWithoutQuery(url: String): String = url.substringBefore('?').substringBefore('#')

    /** Same page ignoring a trailing slash, for the hand-back comparison. */
    private fun sameUrl(a: String, b: String): Boolean =
        a.trimEnd('/') == b.trimEnd('/')

    /** One scan: in-view entries, compact below entries, and the page's own state. */
    private class ScanResult(
        val url: String,
        val title: String,
        val entries: List<RefEntry>,
        val belowEntries: List<RefEntry>,
        val belowTotal: Int,
        val pageState: PageStateInfo?,
        val overlayCoverage: Double = 0.0,
        val overlayVideo: Boolean = false,
        val mediaLine: String? = null,
        /** Fullscreen / permission-pending lines, when they apply. */
        val extraStateLines: List<String> = emptyList(),
        val presentation: BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT,
        val textBlocksCapped: Boolean = false,
        val loginFields: List<LoginFieldInfo> = emptyList(),
    ) {
        val allEntries: List<RefEntry> get() = entries + belowEntries
    }

    /** Outcome of a settle wait: settled, or gave up after [waitedMs] still loading. */
    private class SettleOutcome(
        val settled: Boolean,
        val waitedMs: Long,
        val pageState: PageStateInfo?,
        /** Loaded but the DOM never went quiet (ads/timers): accepted
         *  after the accept window, and the state line says so. */
        val stillUpdating: Boolean = false,
        val reason: String = if (settled) "settled" else "still loading",
    )

    /**
     * Scans the active tab: in-view elements in detail plus compact
     * merged items below the viewport (one ref per card, semantic
     * label). Updates the per-tab ref map. Returns null when the
     * page could not be read at all.
     */
    private suspend fun scanEntries(): ScanResult? {
        // Hard privacy guard (A13): the agent scan only ever reads an
        // AI-collab tab of this chat. If the active tab is the user's
        // own, there is nothing to scan — never fall through to it.
        val tab = agentTab() ?: return null
        // A discarded agent tab restores before any scan; when
        // already live this is a plain driver hand-out.
        val driver = ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
        // Agent tab driven from chat has no window: give it a real
        // viewport before scanning, or the scan sees nothing.
        runCatching { driver.ensureViewport() }
        val presentation = runCatching { driver.presentation() }
            .getOrDefault(BrowserPresentation.DETACHED)
        val page = try {
            withTimeoutOrNull(SCAN_TIMEOUT_MS) { driver.scanPage() }
                ?: throw BrowserActionError(
                    "The page did not answer within ${SCAN_TIMEOUT_MS / 1000} seconds " +
                        "when read (it may be busy or still loading). " +
                        "Wait a moment and read the page again.",
                )
        } catch (e: BrowserActionError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BrowserActionError(
                "Could not read the page: ${e.message ?: e.javaClass.simpleName}",
            )
        }
        val url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
        val title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
        tab.url = url
        tab.title = title
        val (belowItems, belowTotal) = BelowFoldMerger.mergeWithTotal(page.below)
        val all = tab.refMap.snapshot(page.elements + belowItems)
        tab.lastEntries = all
        tab.lastLoginFields = page.loginFields
        val pageState = PageStateInfo(
            readyState = page.readyState,
            quietMs = 0,
            viewportWidth = page.viewportWidth,
            viewportHeight = page.viewportHeight,
        ).takeIf { page.readyState.isNotBlank() || page.viewportWidth > 0 || page.viewportHeight > 0 }
        return ScanResult(
            url = url,
            title = title,
            entries = all.filter { !it.element.compact },
            belowEntries = all.filter { it.element.compact },
            belowTotal = belowTotal,
            pageState = pageState,
            overlayCoverage = page.overlayCoverage,
            overlayVideo = page.overlayVideo,
            mediaLine = MediaStatusLine.line(page),
            extraStateLines = buildList {
                if (page.fullscreen ||
                    (_fullscreenView.value != null && fullscreenTabId == tab.id)
                ) {
                    add("fullscreen: the page is in fullscreen")
                }
                _permissionAsk.value?.takeIf { it.tabId == tab.id }?.let { ask ->
                    val kinds = ask.resources.mapNotNull { resourceKind(it) }
                        .map { it.name.lowercase().replace('_', ' ') }
                        .distinct()
                    add(
                        "permission: ${kinds.joinToString(", ").ifBlank { "site" }} " +
                            "request from ${AddressInput.hostOf(ask.origin)} is waiting " +
                            "for the user; do not retry until they answer",
                    )
                }
                _geolocationAsk.value?.takeIf { it.tabId == tab.id }?.let { ask ->
                    add(
                        "permission: location request from " +
                            "${AddressInput.hostOf(ask.origin)} is waiting for the user; " +
                            "do not retry until they answer",
                    )
                }
            },
            presentation = presentation,
            textBlocksCapped = page.textBlocksCapped,
            loginFields = page.loginFields,
        )
    }

    /** Probes the page state within [budgetMs]; null = unknown (A04:
     *  unknown is never treated as settled by the caller). */
    private suspend fun probePageState(
        tab: TabState,
        budgetMs: Long = SETTLE_UNKNOWN_MS,
    ): PageStateInfo? = try {
        runCatching { driverFor(tab).ensureViewport() }
        val raw = withTimeoutOrNull(budgetMs.coerceAtLeast(1)) {
            driverFor(tab).evaluateJs(PageStateProbe.PROBE_JS)
        } ?: return null
        PageStateProbe.parse(raw)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /**
     * Waits until the page has loaded and been quiet since the
     * action, up to [settleTimeoutMs] (or the remaining budget when
     * [deadlineMs] is given). A04 fixes: quiet is measured from
     * [actionStartMs], not from whenever the page last mutated
     * before the action; an unreadable probe is UNKNOWN, never
     * settled — it gets [settleUnknownMs] to recover, then the
     * result returns as still-loading; every poll is time-bounded
     * so the cap actually holds. Past the cap the outcome says
     * still-loading and the caller returns the result with that
     * state — never an acknowledgement then silence.
     */
    private fun settleReason(state: PageStateInfo?): String = when {
        state == null -> "page state could not be read"
        !state.loaded -> "still loading (readyState=${state.readyState})"
        !state.hasViewport -> "loaded but viewport has no size"
        else -> "loaded but DOM did not go quiet"
    }

    private suspend fun awaitSettled(
        tab: TabState,
        deadlineMs: Long? = null,
        actionStartMs: Long = System.currentTimeMillis(),
    ): SettleOutcome {
        val start = System.currentTimeMillis()
        val deadline = deadlineMs ?: (start + settleTimeoutMs)
        var lastState: PageStateInfo? = null
        var unknownSince: Long? = null
        while (true) {
            val now = System.currentTimeMillis()
            val remaining = deadline - now
            if (remaining <= 0) {
                return SettleOutcome(false, now - start, lastState, reason = settleReason(lastState))
            }
            val state = probePageState(
                tab,
                budgetMs = minOf(SETTLE_UNKNOWN_MS, remaining),
            )
            val after = System.currentTimeMillis()
            val waited = after - start
            if (state == null) {
                val since = unknownSince ?: after.also { unknownSince = it }
                if (after - since >= settleUnknownMs || after >= deadline) {
                    return SettleOutcome(false, waited, lastState, reason = "page state could not be read")
                }
                delay(minOf(settlePollMs, (deadline - after).coerceAtLeast(1)))
                continue
            }
            unknownSince = null
            lastState = state
            val quietSinceAction = after - actionStartMs >= settleQuietMs
            if (quietSinceAction && SnapshotReadiness.settled(
                    state.loaded, state.quietMs, settleQuietMs,
                    state.viewportWidth, state.viewportHeight,
                )
            ) {
                return SettleOutcome(true, waited, state, reason = "loaded and DOM quiet")
            }
            if (quietSinceAction && SnapshotReadiness.loadedAcceptable(
                    state.loaded, waited, settleLoadedAcceptMs,
                    state.viewportWidth, state.viewportHeight,
                )
            ) {
                return SettleOutcome(true, waited, state, stillUpdating = true, reason = "loaded but DOM still updating")
            }
            if (after >= deadline) {
                return SettleOutcome(false, waited, state, reason = settleReason(state))
            }
            delay(minOf(settlePollMs, (deadline - after).coerceAtLeast(1)))
        }
    }

    /**
     * The one settle gate for read-type tools (batch 3): a restored
     * tab loads its pending page first, a loading page is waited on
     * up to the same cap as action tools, an already-quiet page
     * returns at once. The outcome is handed to the snapshot so a
     * timeout states still-loading with its cause instead of an
     * empty ok=true.
     */
    private suspend fun settleForRead(tab: TabState): SettleOutcome? {
        if (tab.url.isBlank() || tab.url == "about:blank") {
            if (tab.pendingRestoreUrl == null) return null
        }
        if (tab.discarded || tab.pendingRestoreUrl != null) {
            ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
            if (tab.loading) {
                val outcome = SettleOutcome(
                    false, settleTimeoutMs, probePageState(tab),
                    reason = "restored page did not finish loading",
                )
                handleUnsettled(tab, outcome)
                return outcome
            }
        }
        val deadline = System.currentTimeMillis() + settleTimeoutMs
        // Quiet is measured by the probe itself for reads, so the
        // action clock starts already satisfied: a settled page
        // returns immediately, a mutating one waits for quiet.
        val outcome = awaitSettled(
            tab,
            deadlineMs = deadline,
            actionStartMs = System.currentTimeMillis() - settleQuietMs,
        )
        handleUnsettled(tab, outcome)
        tab.loading = !outcome.settled && outcome.pageState?.loaded != true
        updateTabsFlow()
        return outcome
    }

    private suspend fun scanCurrentTab(
        actionKey: Pair<String, Int?>?,
        settle: SettleOutcome? = null,
        note: String? = null,
        forceFull: Boolean = false,
        effectHint: BrowserEffect? = null,
        actionEvents: List<BrowserActionEvent> = emptyList(),
        /** True only from act(): the action was already delivered. */
        deliveredAction: Boolean = false,
    ): BrowserSnapshot {
        val tabBefore = agentTab() ?: return noAiTabSnapshot()
        val previousUrl = tabBefore.url
        val previousDelivered = tabBefore.lastDeliveredSnapshotText
        val scanned = try {
            scanEntries()
        } catch (e: BrowserActionError) {
            val cause = e.message ?: "Could not read the page."
            // Delivered action, unreadable aftermath (Duy,
            // 20/12/2026): the action already happened, so this
            // is not a refused action. Report delivery plus the
            // read cause; repeating the action could double it.
            if (deliveredAction && actionKey != null) {
                return BrowserSnapshot(
                    tabBefore.url, tabBefore.title, "", changed = false,
                    error = null, tabs = tabs.value,
                    note = listOfNotNull(
                        note,
                        "${actionKey.first.replace('_', ' ')} delivered; " +
                            "the page state could not be read afterwards: $cause " +
                            "Do not repeat the action; read the page to check its state.",
                    ).joinToString("\n"),
                    tabId = tabBefore.id,
                    effect = BrowserEffect.DELIVERED,
                )
            }
            return errorSnapshot(cause)
        } ?: return noAiTabSnapshot()
        val tab = agentTab() ?: return noAiTabSnapshot()
        val (fullText, longBlocks) = SnapshotBuilder.buildWithBlocks(
            scanned.url, scanned.title, scanned.entries,
            belowEntries = scanned.belowEntries, belowTotal = scanned.belowTotal,
            textBlocksCapped = scanned.textBlocksCapped,
        )
        val delivery = SnapshotDelta.deliver(
            previousDelivered, fullText,
            forceFull || forceFullNextSnapshot,
        )
        forceFullNextSnapshot = false
        val changed = delivery.changed
        computeChanged(tab, actionKey, fullText)
        tab.lastDeliveredSnapshotText = fullText
        val pageState = scanned.pageState ?: settle?.pageState
        val loaded = pageState?.loaded ?: !tab.loading
        val presentation = scanned.presentation
        val navigated = scanned.url.isNotBlank() && previousUrl.isNotBlank() &&
            scanned.url != previousUrl
        // Say what was actually observed — navigated, an event,
        // page changed, or delivered with the page unchanged
        // (neutral, never an error; Duy, 20/12/2026).
        val effect = effectHint ?: when {
            actionKey == null -> BrowserEffect.READ
            navigated -> BrowserEffect.NAVIGATED
            actionEvents.isNotEmpty() -> BrowserEffect.EVENT
            changed -> BrowserEffect.PAGE_CHANGED
            actionKey != null -> BrowserEffect.DELIVERED
            else -> BrowserEffect.READ
        }
        val effectiveNote = listOfNotNull(
            consumeNotice(),
            note,
            if (actionKey != null) {
                ActionEventDiff.renderEffect(
                    action = actionKey.first.replace('_', ' '),
                    events = actionEvents,
                    pageChanged = changed,
                    navigated = navigated,
                )
            } else null,
        ).joinToString("\n").ifBlank { null }
        if (pageState != null && SnapshotReadiness.notReady(
                pageState.viewportWidth, pageState.viewportHeight, scanned.entries.size,
            )
        ) {
            return BrowserSnapshot(
                scanned.url, scanned.title, delivery.text, changed,
                // After a delivered action, an unreadable viewport
                // is not the action failing (Duy, 20/12/2026).
                if (deliveredAction) null else SnapshotReadiness.NOT_READY_ERROR,
                tabs.value,
                stateLine = buildString {
                    append(
                        "state: not ready · presentation: ${presentation.label} " +
                            "(viewport has no size) · 0 elements in view · " +
                            "${scanned.belowTotal} more below",
                    )
                    scanned.mediaLine?.let { append("\n").append(it) }
                    scanned.extraStateLines.forEach { append("\n").append(it) }
                    popupEvents.drainLines().forEach { append("\n").append(it) }
                },
                note = if (deliveredAction) {
                    listOfNotNull(
                        effectiveNote,
                        "The page state could not be read afterwards: " +
                            "${SnapshotReadiness.NOT_READY_ERROR} " +
                            "Do not repeat the action; read the page to check its state.",
                    ).joinToString("\n")
                } else effectiveNote,
                tabId = tab.id,
                effect = if (deliveredAction) BrowserEffect.DELIVERED
                    else BrowserEffect.REFUSED,
                presentation = presentation,
                longBlocks = longBlocks,
            )
        }
        val stateLine = buildString {
            append(
                StateLine.build(
                    loaded = loaded,
                    stillLoadingWaitedSec = if (settle != null && !settle.settled) {
                        (settle.waitedMs / 1000).toInt().coerceAtLeast(1)
                    } else null,
                    presentation = presentation.label,
                    inViewCount = scanned.entries.size,
                    belowTotal = scanned.belowTotal,
                ),
            )
            if (settle != null) {
                append(" · readiness: ${settle.reason}")
                if (!settle.settled) {
                    append("; snapshot may be incomplete, do not treat it as final")
                }
            }
            if (scanned.url.isBlank() || scanned.url == "about:blank") {
                append(
                    "\nThis AI tab is blank: no page is open in it yet. " +
                        "Next step: web_url action 'current_tab' to open a page; do not probe further.",
                )
            }
            scanned.mediaLine?.let { append("\n").append(it) }
            scanned.extraStateLines.forEach { append("\n").append(it) }
            StateLine.emptyReason(loaded, presentation.label, scanned.entries.size, scanned.belowTotal)
                ?.let { append("\n").append(it) }
            OverlayDetector.line(scanned.overlayCoverage, scanned.overlayVideo)
                ?.let { append("\n").append(it) }
            tab.pendingRedirectLine?.let {
                append("\n").append(it)
                tab.pendingRedirectLine = null
            }
            popupEvents.drainLines().forEach { append("\n").append(it) }
            synchronized(downloadLines) {
                while (downloadLines.isNotEmpty()) {
                    append("\n").append(downloadLines.removeFirst())
                }
            }
        }
        val snap = BrowserSnapshot(
            scanned.url, scanned.title, delivery.text, changed, null, tabs.value,
            stateLine = stateLine, note = effectiveNote, tabId = tab.id,
            effect = effect, presentation = presentation,
            longBlocks = longBlocks,
        )
        updateTabsFlow()
        detectLogin(tab, scanned.allEntries, scanned.url, scanned.loginFields)
        return snap
    }

    private fun computeChanged(tab: TabState, actionKey: Pair<String, Int?>?, text: String): Boolean {
        val sameText = tab.lastSnapshotText == text
        if (actionKey != null && tab.lastActionKey == actionKey && sameText) {
            tab.noChangeCount++
            _noChangeRepeatCount.value = tab.noChangeCount
        } else {
            tab.noChangeCount = 0
            _noChangeRepeatCount.value = 0
        }
        tab.lastActionKey = actionKey ?: tab.lastActionKey
        tab.lastSnapshotText = text
        return !sameText
    }

    private fun recordFailure(tab: TabState, key: String, cause: String) {
        if (tab.failureKey == key) tab.failureCount++ else {
            tab.failureKey = key
            tab.failureCount = 1
        }
        tab.failureCause = cause
    }

    private fun clearFailure(tab: TabState, key: String) {
        if (tab.failureKey == key) {
            tab.failureKey = null
            tab.failureCount = 0
            tab.failureCause = null
        }
    }

    internal fun onPasswordPageMessage(
        tabId: String,
        raw: String,
        token: String,
        scheme: String,
        host: String,
        port: Int,
    ) {
        val tab = tabsMap[tabId] ?: return
        if (!scheme.equals("https", ignoreCase = true)) return
        val cleanHost = host.trim().lowercase().trimEnd('.')
        if (cleanHost.isBlank()) return
        val originHost = if (port == -1 || port == 443) {
            cleanHost
        } else {
            "$cleanHost:$port"
        }
        val message = PasswordPageMessages.parse(raw, token) ?: return
        if (AutofillPolicy.httpsOriginHost(message.url) != originHost) return
        when (message) {
            is PasswordPageMessage.Form -> passwordController.onFormState(
                PasswordFormState(
                    tabId = tabId,
                    host = originHost,
                    url = message.url,
                    documentId = message.documentId,
                    fields = message.fields,
                    hasPasswordForm = message.hasPasswordForm,
                    hasError = message.hasError,
                    focusedSelector = message.focusedSelector,
                ),
                incognito = tab.mode == TabMode.INCOGNITO,
            )
            is PasswordPageMessage.Submit -> passwordController.onCandidate(
                PasswordCandidate(
                    tabId = tabId,
                    host = originHost,
                    username = message.username,
                    password = message.password,
                    formKind = message.formKind,
                    url = message.url,
                    documentId = message.documentId,
                    incognito = tab.mode == TabMode.INCOGNITO,
                ),
            )
        }
    }

    private fun onPasswordPageMessage(
        tab: TabState,
        raw: String,
        token: String,
        scheme: String,
        host: String,
        port: Int,
    ) {
        onPasswordPageMessage(tab.id, raw, token, scheme, host, port)
    }

    private suspend fun detectLogin(
        tab: TabState,
        entries: List<RefEntry>,
        url: String,
        loginFields: List<LoginFieldInfo> = emptyList(),
    ) {
        val locked = entries.firstOrNull {
            it.element.isLocked || it.element.isPassword
        }
        if (locked == null) {
            if (loginGate != null) {
                loginGate?.complete(LoginResolution.Skipped)
                loginGate = null
                passwordController.agentStopped()
                passwordController.removeLoginBox(tab.id)
            }
            return
        }
        val host = hostOf(url)
        if (host.isBlank()) return
        val formKind = locked.element.sensitiveKind ?: "password"
        val key = loginResolvedKey(url, formKind)
        if (key in loginResolvedKeys) return
        val originHost = AutofillPolicy.httpsOriginHost(url)
        val accounts = originHost?.let { vault.getLogins(it) }
            ?: vault.getLogins(host)
        val fields = autofillFields(entries, loginFields)
        val decision = accounts.firstOrNull()?.let {
            AutofillPolicy.decide(url, it.host, fields)
        }
        val warning = when (decision) {
            is AutofillPolicy.Decision.Ask -> decision.reason
            AutofillPolicy.Decision.NoForm ->
                "No sign-in password field was found on this page, " +
                    "so the saved login was not filled."
            else -> null
        }
        val agentRunning = _ownership.value == BrowserOwnership.AgentDriving &&
            _taskBrief.value != null
        if (agentRunning && isHostApproved(host) && accounts.size == 1 &&
            browserSettings().passwordAutofill &&
            decision is AutofillPolicy.Decision.Fill
        ) {
            val login = accounts.single()
            if (fillLoginHarness(tab, login, decision)) {
                passwordController.removeBox(tab.id)
                loginResolvedKeys += key
                auditLog.log(
                    sessionId, "vault_fill",
                    mapOf(
                        "host" to (originHost ?: host),
                        "username" to maskUsername(login.username),
                    ),
                )
                return
            }
        }
        if (!agentRunning) return
        passwordController.showLoginBox(
            tabId = tab.id,
            host = originHost ?: host,
            usernames = accounts.map { it.username },
            warning = warning,
            lookalike = isLookalikeHost(host, hostPolicy.approvedHosts()),
            incognito = tab.mode == TabMode.INCOGNITO,
        )
        if (loginGate == null) {
            loginGate = CompletableDeferred()
        }
    }

    private fun autofillFields(
        entries: List<RefEntry>,
        loginFields: List<LoginFieldInfo>,
    ): List<AutofillFieldInfo> =
        if (loginFields.isNotEmpty()) {
            loginFields.map {
                AutofillFieldInfo(
                    selector = it.selector, type = it.type,
                    autocomplete = it.autocomplete, label = it.label,
                    hidden = it.hidden, formKey = it.formKey, order = it.order,
                )
            }
        } else {
            entries.mapIndexedNotNull { index, entry ->
                val el = entry.element
                when {
                    el.isPassword || el.sensitiveKind == "password" ->
                        AutofillFieldInfo(el.selector, "password", order = index)
                    el.type == "email" ->
                        AutofillFieldInfo(el.selector, "email", order = index)
                    else -> null
                }
            }
        }

    private suspend fun fillLoginHarness(
        tab: TabState,
        login: BrowserLogin,
        decision: AutofillPolicy.Decision.Fill,
    ): Boolean {
        val driver = driverFor(tab)
        return try {
            if (decision.usernameSelector != null) {
                driver.fillSavedLoginField(
                    decision.usernameSelector, login.username,
                )
            }
            driver.fillSavedLoginField(decision.passwordSelector, login.password)
            passwordController.noteHarnessFill(
                tab.id, login.host, login.username, login.password,
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun awaitLoginGateIfNeeded(): Boolean {
        val gate = loginGate ?: return true
        if (gate.isCompleted) return true
        val done = awaitingUser {
            withTimeoutOrNull(approvalTimeoutMs) { gate.await() }
        }
        if (done == null) {
            if (loginGate == gate) loginGate = null
            passwordController.agentStopped()
            _loginManualTyping.value = false
            auditLog.log(sessionId, "login_gate_timeout", emptyMap())
            return false
        }
        return true
    }

    private fun loginTimeoutMessage(): String =
        "The agent waited ${approvalTimeoutMs / 60000} minutes for the sign-in to be " +
            "finished and stopped waiting, so this step was not done. Ask the user to " +
            "sign in, then try again."

    private fun completeLoginGate(
        resolution: LoginResolution,
        url: String? = null,
        tabId: String? = agentTab()?.id,
    ) {
        loginGate?.complete(resolution)
        loginGate = null
        _loginManualTyping.value = false
        if (url != null) {
            val kind = agentTab()?.lastEntries
                ?.firstOrNull { it.element.isLocked || it.element.isPassword }
                ?.element?.sensitiveKind ?: "password"
            loginResolvedKeys += loginResolvedKey(url, kind)
        }
        if (tabId != null) passwordController.removeBox(tabId)
    }

    private fun loginResolvedKey(url: String, kind: String): String {
        val path = try {
            URI(url).path?.ifBlank { "/" } ?: "/"
        } catch (e: Exception) {
            "/"
        }
        return "${hostOf(url)}|$path|$kind"
    }

    fun beginManualLogin() {
        if (passwordController.agentWaitingBox() == null) return
        _loginManualTyping.value = true
        takeoverActive = true
        _ownership.value = BrowserOwnership.UserDriving
        auditLog.log(sessionId, "login_manual_typing", emptyMap())
    }

    suspend fun fillPasswordBox(tabId: String, username: String): String? {
        val box = passwordController.box(tabId)
            ?: return "This password box is no longer open."
        val tab = tabsMap[tabId] ?: return "This tab is no longer open."
        if (!browserSettings().passwordAutofill) {
            return "Autofill is off in Privacy and security."
        }
        val login = vault.getLogin(box.host, username)
            ?: return "No saved login for ${box.host}."
        if (AutofillPolicy.httpsOriginHost(tab.url) != box.host) {
            return "This page is not on the exact HTTPS origin " +
                "the login was saved for, so it was not filled."
        }
        val fields = passwordController.formFields(tabId).ifEmpty {
            autofillFields(tab.lastEntries, tab.lastLoginFields)
        }
        val decision = AutofillPolicy.decide(tab.url, login.host, fields)
        when (decision) {
            is AutofillPolicy.Decision.Ask -> return decision.reason
            AutofillPolicy.Decision.NoForm ->
                return "No sign-in password field was found on this page, " +
                    "so the saved login was not filled."
            is AutofillPolicy.Decision.Fill -> {
                if (!fillLoginHarness(tab, login, decision)) {
                    return "Could not fill the sign-in form on this page."
                }
            }
        }
        auditLog.log(
            sessionId, "vault_fill",
            mapOf(
                "host" to box.host,
                "username" to maskUsername(login.username),
            ),
        )
        if (box.agentWaiting) {
            completeLoginGate(LoginResolution.Filled, tab.url, tabId)
            if (_ownership.value == BrowserOwnership.UserDriving &&
                _taskBrief.value != null
            ) {
                takeoverActive = false
                _ownership.value = BrowserOwnership.AgentDriving
            }
            if (agentTab()?.id == tabId) scanCurrentTab(null)
        } else {
            passwordController.removeBox(tabId)
        }
        return null
    }

    fun savePasswordBox(tabId: String, chosenUsername: String?) {
        val box = passwordController.box(tabId) ?: return
        val candidate = passwordController.consumeSaveCandidate(
            tabId, chosenUsername,
        ) ?: return
        vault.saveLogin(candidate.host, candidate.username, candidate.password)
        auditLog.log(
            sessionId, "vault_save",
            mapOf(
                "host" to candidate.host,
                "username" to maskUsername(candidate.username),
            ),
        )
        if (box.agentWaiting) {
            completeLoginGate(LoginResolution.Manual, tabsMap[tabId]?.url, tabId)
            restoreAgentDrivingAfterBox()
        }
    }

    fun neverSavePasswordBox(tabId: String) {
        val box = passwordController.box(tabId) ?: return
        passwordController.neverSave(tabId)
        if (box.agentWaiting) {
            completeLoginGate(LoginResolution.Manual, tabsMap[tabId]?.url, tabId)
            restoreAgentDrivingAfterBox()
        }
    }

    fun dismissPasswordBox(tabId: String) {
        val box = passwordController.box(tabId) ?: return
        if (box.agentWaiting) {
            passwordController.removeBox(tabId)
            completeLoginGate(LoginResolution.Manual, tabsMap[tabId]?.url, tabId)
            restoreAgentDrivingAfterBox()
        } else {
            passwordController.dismissBox(tabId)
        }
    }

    private fun restoreAgentDrivingAfterBox() {
        if (_ownership.value == BrowserOwnership.UserDriving &&
            _taskBrief.value != null
        ) {
            takeoverActive = false
            _ownership.value = BrowserOwnership.AgentDriving
        }
    }

    suspend fun resolveLogin(resolution: LoginResolution): BrowserSnapshot {
        val tab = agentTab()
        completeLoginGate(resolution, tab?.url, tab?.id)
        auditLog.log(
            sessionId, "login_resolved",
            mapOf("resolution" to resolution.name),
        )
        restoreAgentDrivingAfterBox()
        return scanCurrentTab(null)
    }

    // ---------- Approvals (suspend-until-UI) ----------

    /**
     * Asks the user to approve a script (brief §4). Suspends until the
     * UI wave answers via [resolveScriptApproval], or 10 minutes pass
     * (then TimedOut, never a pretend denial). A flagged verdict
     * (`verdictClean = false`) is still
     * shown — the dialog shows it blocked with only Skip — so the
     * caller must present the request either way; the Run button is the
     * UI's to disable.
     */
    suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
    ): ApprovalOutcome {
        // A08: every request queues for its OWN dialog with its own
        // code/explanation. A different script waiting behind this
        // one never inherits this answer.
        val generation = taskGeneration
        val deadline = System.currentTimeMillis() + approvalTimeoutMs
        val outcome = withTimeoutOrNull(approvalTimeoutMs) {
            approvalMutex.withLock {
                if (generation != taskGeneration) return@withLock ApprovalOutcome.Cancelled
                val req = ScriptApprovalRequest(explanation, verdictClean, reason, code)
                _pendingScriptApproval.value = req
                auditLog.log(sessionId, "script_approval_requested", mapOf("clean" to verdictClean.toString()))
                try {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                    awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                } finally {
                    if (_pendingScriptApproval.value == req) _pendingScriptApproval.value = null
                }
            }
        }
        val answered = outcome ?: ApprovalOutcome.TimedOut(approvalTimeoutMs)
        auditLog.log(sessionId, "script_approval_answered", mapOf("approved" to answered.isApproved.toString()))
        return answered
    }

    /**
     * The UI wave's answer to [pendingScriptApproval]: true = Run,
     * false = Skip, with the optional denial reason. No-op when
     * nothing is pending.
     */
    fun resolveScriptApproval(approved: Boolean, denialReason: String? = null) {
        _pendingScriptApproval.value?.result?.complete(
            if (approved) ApprovalOutcome.Approved
            else ApprovalOutcome.Denied(denialReason),
        )
    }

    /**
     * Tab-under gate for one source tab, called synchronously
     * from the driver. One real tap buys one outside action
     * (pop-up, this tab moving to another host family, or an
     * app link); the second is stopped before loading with a
     * short notice and Open. With the switch off the old
     * behaviour runs. Agent attempts keep their own
     * ledger and never raise a user card.
     */
    private fun onTabUnderAttempt(
        tab: TabState,
        rawAttempt: TabUnderAttempt,
    ): TabUnderResult {
        val settings = gateSettings()
        val alwaysAllowed = rawAttempt.popupAlwaysAllowed ||
            isPopupAllowed(rawAttempt.sourceHost, tab.mode)
        // An agent action can land after its touch dispatch ends,
        // so the driver may report no agent touch. While the
        // agent drives an AI tab and no real user touch is
        // recent, the attempt belongs to the agent's ledger —
        // it must not spend the user's right or raise their card.
        val agentDriving =
            _ownership.value == BrowserOwnership.AgentDriving ||
                _ownership.value == BrowserOwnership.CheckingChanges
        val recentUserTouch = rawAttempt.gestureAtMs?.let {
            rawAttempt.nowMs - it <= TabUnderPolicy.WINDOW_MS
        } == true
        val origin = if (tab.mode == TabMode.AI_COLLAB &&
            agentDriving && !recentUserTouch
        ) {
            GestureOrigin.AGENT
        } else {
            rawAttempt.origin
        }
        val attempt = rawAttempt.copy(
            popupAlwaysAllowed = alwaysAllowed,
            origin = origin,
        )
        val enriched = attempt
        val gate = tabUnderGates.getOrPut(tab.id) { TabUnderGate() }
        val result = synchronized(gate) {
            gate.evaluate(enriched, settings.blockTabUnderRedirects)
        }
        if (result.decision != TabUnderDecision.BLOCK) return result
        when {
            attempt.origin == GestureOrigin.AGENT -> {
                // No user card for the agent; the agent hears why.
                appendNotice(
                    "An external link (${TabUnderPolicy.schemeOf(attempt.targetUrl)}:) " +
                        "was not opened. External apps are never opened " +
                        "from an agent action.",
                )
            }
            attempt.kind == TabUnderActionKind.MAIN_NAVIGATION -> {
                val host = attempt.targetHost.ifBlank { "another site" }
                _notice.value = BrowserNotice(
                    message = "Blocked a redirect to $host. " +
                        "This tab stayed on the page you were on.",
                    actionLabel = "Open",
                    openUrl = attempt.targetUrl,
                    openTabId = tab.id,
                    openMode = tab.mode,
                )
            }
            attempt.kind == TabUnderActionKind.EXTERNAL &&
                result.reason != "blocked-scheme" -> {
                val scheme = TabUnderPolicy.schemeOf(attempt.targetUrl)
                _notice.value = BrowserNotice(
                    message = if (result.reason == "auto-external") {
                        "Blocked a link that tried to open another " +
                            "app ($scheme:) by itself."
                    } else {
                        "Blocked opening another app ($scheme:) " +
                            "from the same tap."
                    },
                    actionLabel = "Open",
                    openUrl = attempt.targetUrl,
                    openMode = tab.mode,
                )
            }
            // Pop-up blocks report through PopupTabUnderBlocked
            // once the destination is captured; the old pop-up
            // card covers popup-blocked-no-gesture.
            else -> Unit
        }
        return result
    }

    /** Hosts with a held redirect ask already in flight. */
    private val heldRedirectHosts = mutableSetOf<String>()

    /**
     * Redirect gate decision for one main-frame GET navigation
     * (chunk 3), called synchronously from the driver. Only an
     * AI tab while the agent drives can be held; a user tab, and
     * the user driving an AI tab themselves, never ask here.
     * See [RedirectGate] for the platform limit (server-side
     * redirects and POST cannot be held before loading; the
     * after-action site check still asks before agent use).
     */
    private fun shouldHoldRedirect(tab: TabState, url: String): Boolean =
        RedirectGate.decide(
            aiTab = tab.mode == TabMode.AI_COLLAB,
            agentDriving = _ownership.value == BrowserOwnership.AgentDriving ||
                _ownership.value == BrowserOwnership.CheckingChanges,
            currentHost = hostOf(tab.url),
            targetUrl = url,
            approvedHosts = approvedHosts(),
            subdomainOptIns = subdomainOptIns(),
            onceApprovedHosts = onceApprovedHosts.toSet(),
        ) == RedirectGate.Decision.ASK

    /**
     * A navigation was held before loading: ask the user with
     * the ordinary site-approval box, load it only on approval.
     * Denial leaves the current page standing and says so; the
     * agent's after-action check reports the page as it is.
     */
    private fun onRedirectHeld(tab: TabState, url: String) {
        val host = hostOf(url)
        if (host.isBlank()) return
        synchronized(heldRedirectHosts) {
            if (!heldRedirectHosts.add(host)) return
        }
        auditLog.log(
            sessionId, "redirect_held",
            mapOf("host" to host, "from" to hostOf(tab.url)),
        )
        scope.launch {
            try {
                when (requestSiteApproval(host)) {
                    SiteApproval.Denied -> {
                        auditLog.log(
                            sessionId, "redirect_denied",
                            mapOf("host" to host),
                        )
                        appendNotice(
                            "Redirect to $host was not approved, " +
                                "so it was not loaded.",
                        )
                    }
                    else -> {
                        auditLog.log(
                            sessionId, "redirect_approved",
                            mapOf("host" to host),
                        )
                        if (tab.id in tabsMap) {
                            runCatching { driverFor(tab).loadUrl(url) }
                        }
                    }
                }
            } finally {
                synchronized(heldRedirectHosts) {
                    heldRedirectHosts.remove(host)
                }
            }
        }
    }

    /**
     * Asks the user to approve AI driving on a new site (brief §5 layer
     * 5). Suspends until the UI answers via [resolveSiteApproval], or
     * 10 minutes pass (then Denied). ApprovedAlways is persisted to the
     * allowlist here; ApprovedOnce is kept for this task only.
     */
    suspend fun requestSiteApproval(host: String): SiteApproval {
        val norm = normalizeBrowserHost(host)
        // A08: queued like every approval — a second host gets its
        // own dialog, never this host's answer, and never cancels it.
        val generation = taskGeneration
        val deadline = System.currentTimeMillis() + approvalTimeoutMs
        var includeSubdomains = false
        val decision = withTimeoutOrNull(approvalTimeoutMs) {
            approvalMutex.withLock {
                if (generation != taskGeneration) return@withLock SiteApproval.Denied
                val req = SiteApprovalRequest(norm, isLookalikeHost(norm, hostPolicy.approvedHosts()))
                _pendingSiteApproval.value = req
                try {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                    awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                        ?: SiteApproval.Denied
                } finally {
                    includeSubdomains = req.includeSubdomains
                    if (_pendingSiteApproval.value == req) _pendingSiteApproval.value = null
                }
            }
        } ?: SiteApproval.Denied
        applySiteDecision(norm, decision, includeSubdomains)
        auditLog.log(sessionId, "site_approval_answered", mapOf("host" to norm, "decision" to decision.name))
        return decision
    }

    /** Approved = exact host, www/bare pair, explicit subdomain opt-in, or approved once this task. */
    fun isHostApproved(host: String): Boolean {
        val h = normalizeBrowserHost(host)
        if (h in onceApprovedHosts) return true
        return HostFamily.matches(h, approvedHosts(), store?.subdomainOptIns() ?: emptySet())
    }

    /**
     * Always-allow sites still inside their 90 days. Expired
     * sites are not approved and are asked about again; with no
     * store (unit tests) there is no expiry record to apply.
     */
    fun approvedHosts(): Set<String> {
        val all = hostPolicy.approvedHosts()
        val st = store ?: return all
        return st.activeGrantHosts(GrantKind.AGENT_USE, all)
    }
    fun subdomainOptIns(): Set<String> = store?.subdomainOptIns() ?: emptySet()

    /**
     * Sites where the user turned ad blocking off. Cached because
     * the request filter reads it on a background thread per
     * request; the store is only touched when it changes.
     */
    @Volatile
    private var adBlockAllowlistCache: Set<String>? = null

    fun adBlockAllowlist(): Set<String> =
        adBlockAllowlistCache ?: (store?.adBlockAllowlist() ?: emptySet())
            .also { adBlockAllowlistCache = it }

    fun isAdBlockAllowlisted(host: String): Boolean =
        AdBlock.isAllowlisted(host, adBlockAllowlist())

    /** Escape hatch for a page ad blocking breaks. Applies at once. */
    fun setAdBlockAllowlisted(host: String, allowlisted: Boolean) {
        store?.setAdBlockAllowlisted(host, allowlisted)
        adBlockAllowlistCache = store?.adBlockAllowlist() ?: emptySet()
        drivers.values.filterIsInstance<WebViewDriver>().forEach {
            it.applyAdBlock()
            it.applyYouTubeAdBlock()
        }
        // The allowlist is baked into auto-run wrappers; refresh
        // registrations and stop all-sites runs on a site the
        // user just exempted.
        refreshAutoRunScripts(stopCurrentRuns = true)
    }

    /** Ad/tracker requests blocked on the active tab's current page. */
    fun blockedCountOnActivePage(): Int {
        val tab = viewedTab() ?: return 0
        return (drivers[tab.id] as? WebViewDriver)?.blockedCountOnPage() ?: 0
    }

    data class HostImportResult(val imported: List<String>, val invalid: List<String>)

    /** Paste a whitelist: one site per line; "*." also allows subdomains. Invalid lines are reported. */
    fun importApprovedHosts(text: String): HostImportResult {
        val parsed = HostListText.parse(text)
        parsed.hosts.forEach { host ->
            HostFamily.variants(host).forEach { hostPolicy.setApproved(it, true) }
            store?.recordGrant(GrantKind.AGENT_USE, HostFamily.variants(host))
        }
        parsed.subdomainRoots.forEach { store?.setSubdomainOptIn(it, true) }
        auditLog.log(
            sessionId, "allowlist_import",
            mapOf("imported" to parsed.hosts.size.toString(), "invalid" to parsed.invalid.size.toString()),
        )
        return HostImportResult(parsed.hosts, parsed.invalid)
    }

    /** Current allowlist as plain text, for backup or editing elsewhere. */
    fun exportApprovedHosts(): String =
        HostListText.format(hostPolicy.approvedHosts(), store?.subdomainOptIns() ?: emptySet())

    fun revokeHostApproval(host: String) {
        HostFamily.variants(host).forEach { hostPolicy.setApproved(it, false) }
        store?.removeGrant(GrantKind.AGENT_USE, HostFamily.variants(host))
        store?.setSubdomainOptIn(host, false)
        onceApprovedHosts.remove(normalizeBrowserHost(host))
    }

    /** Applies a site decision (idempotent). Always allow covers the www + bare pair. */
    private fun applySiteDecision(host: String, decision: SiteApproval, includeSubdomains: Boolean = false) {
        when (decision) {
            SiteApproval.ApprovedAlways -> {
                HostFamily.variants(host).forEach { hostPolicy.setApproved(it, true) }
                // Approving again renews the 90 days.
                store?.recordGrant(GrantKind.AGENT_USE, HostFamily.variants(host))
                if (includeSubdomains) store?.setSubdomainOptIn(host, true)
            }
            SiteApproval.ApprovedOnce -> onceApprovedHosts += host
            SiteApproval.Denied -> Unit
        }
    }

    /** The UI wave's answer to [pendingSiteApproval]. No-op when nothing is pending. */
    fun resolveSiteApproval(decision: SiteApproval, includeSubdomains: Boolean = false) {
        _pendingSiteApproval.value?.let { req ->
            req.includeSubdomains = includeSubdomains
            req.result.complete(decision)
        }
    }

    suspend fun requestSensitiveApproval(
        actionLabel: String,
        detail: String = "",
    ): ApprovalOutcome =
        requestApproval(actionLabel, fillHost = null, detail = detail)

    suspend fun requestFillApproval(
        host: String,
        actionLabel: String,
        detail: String = "",
        items: List<FillApprovalItem> = emptyList(),
        formApproval: Boolean = false,
    ): ApprovalOutcome {
        val norm = normalizeBrowserHost(host)
        val rules = fieldFillingRules()
        val granted = hasFillGrant(norm)
        val results = items.map {
            FieldFillingRules.decide(it.identity, rules, granted)
        }
        results.firstOrNull { it.decision == FillGateDecision.LOCKED }?.let {
            return ApprovalOutcome.SystemDenied(
                "That field is locked, so it cannot be filled.",
            )
        }
        results.firstOrNull { it.decision == FillGateDecision.NEVER }?.let {
            return ApprovalOutcome.SystemDenied(
                "Your field filling rule says never fill " +
                    "\"${it.rule?.label ?: "this field"}\".",
            )
        }
        if (items.isNotEmpty() &&
            results.all { it.decision == FillGateDecision.ALLOW }
        ) {
            return ApprovalOutcome.Approved
        }
        val alwaysAskLabel = items.zip(results)
            .firstOrNull { it.second.decision == FillGateDecision.ASK }
            ?.first?.identity?.displayLabel
        return requestApproval(
            actionLabel,
            fillHost = norm.ifBlank { null },
            detail = detail,
            fillForm = formApproval,
            alwaysAskLabel = alwaysAskLabel,
        )
    }

    suspend fun requestSendApproval(
        host: String,
        actionLabel: String,
        detail: String = "",
    ): ApprovalOutcome {
        val norm = normalizeBrowserHost(host)
        if (norm.isNotBlank() && HostFamily.matches(
                norm,
                store?.sendGrantHosts() ?: emptySet(),
                store?.sendGrantSubdomainRoots() ?: emptySet(),
            )
        ) {
            return ApprovalOutcome.Approved
        }
        return requestApproval(
            actionLabel,
            fillHost = null,
            sendHost = norm.ifBlank { null },
            detail = detail,
        )
    }

    suspend fun requestUploadApproval(
        host: String,
        fileName: String,
    ): ApprovalOutcome {
        val norm = normalizeBrowserHost(host)
        if (norm.isNotBlank() && HostFamily.matches(
                norm,
                store?.uploadGrantHosts() ?: emptySet(),
                store?.uploadGrantSubdomainRoots() ?: emptySet(),
            )
        ) {
            uploadOnceApproved = norm to fileName
            return ApprovalOutcome.Approved
        }
        val outcome = requestApproval(
            "Upload \"$fileName\" to ${norm.ifBlank { "this site" }}",
            fillHost = null,
            uploadHost = norm.ifBlank { null },
            detail = "Site: ${norm.ifBlank { "this site" }}\n" +
                "File: $fileName\n" +
                "Only this playground file is uploaded.",
        )
        if (outcome.isApproved) uploadOnceApproved = norm to fileName
        return outcome
    }

    private suspend fun requestApproval(
        actionLabel: String,
        fillHost: String?,
        sendHost: String? = null,
        uploadHost: String? = null,
        detail: String = "",
        fillForm: Boolean = false,
        alwaysAskLabel: String? = null,
    ): ApprovalOutcome {
        val generation = taskGeneration
        val deadline = System.currentTimeMillis() + approvalTimeoutMs
        var approvedAlways = false
        var includeSubdomains = false
        var alwaysAsk = false
        val outcome = withTimeoutOrNull(approvalTimeoutMs) {
            approvalMutex.withLock {
                if (generation != taskGeneration) return@withLock ApprovalOutcome.Cancelled
                val req = SensitiveApprovalRequest(
                    actionLabel, detail = detail,
                    fillHost = fillHost, sendHost = sendHost,
                    uploadHost = uploadHost, fillForm = fillForm,
                    alwaysAskLabel = alwaysAskLabel,
                )
                _pendingSensitiveApproval.value = req
                auditLog.log(sessionId, "sensitive_approval_requested", mapOf("label" to actionLabel))
                try {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                    awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                } finally {
                    approvedAlways = req.approvedAlways
                    includeSubdomains = req.includeSubdomains
                    alwaysAsk = req.alwaysAsk
                    if (_pendingSensitiveApproval.value == req) _pendingSensitiveApproval.value = null
                }
            }
        }
        if (outcome?.isApproved == true && approvedAlways && fillHost != null) {
            store?.setFillGrantHost(fillHost, true)
            if (includeSubdomains) store?.setFillGrantSubdomains(fillHost, true)
            auditLog.log(
                sessionId, "fill_grant_saved",
                mapOf("host" to fillHost, "subdomains" to includeSubdomains.toString()),
            )
        }
        if (outcome?.isApproved == true && approvedAlways && sendHost != null) {
            store?.setSendGrantHost(sendHost, true)
            if (includeSubdomains) store?.setSendGrantSubdomains(sendHost, true)
            auditLog.log(
                sessionId, "send_grant_saved",
                mapOf("host" to sendHost, "subdomains" to includeSubdomains.toString()),
            )
        }
        if (outcome?.isApproved == true && approvedAlways && uploadHost != null) {
            store?.setUploadGrantHost(uploadHost, true)
            if (includeSubdomains) store?.setUploadGrantSubdomains(uploadHost, true)
            auditLog.log(
                sessionId, "upload_grant_saved",
                mapOf("host" to uploadHost, "subdomains" to includeSubdomains.toString()),
            )
        }
        if (alwaysAsk && alwaysAskLabel != null) {
            store?.saveFieldFillingRule(
                FieldFillingRule(
                    id = UUID.randomUUID().toString(),
                    label = alwaysAskLabel,
                    action = FieldRuleAction.ASK_EVERY_TIME,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            auditLog.log(
                sessionId, "field_rule_saved",
                mapOf("label" to alwaysAskLabel),
            )
        }
        val answered = outcome ?: ApprovalOutcome.TimedOut(approvalTimeoutMs)
        auditLog.log(sessionId, "sensitive_approval_answered", mapOf("approved" to answered.isApproved.toString()))
        return answered
    }

    fun resolveSensitiveApproval(
        approved: Boolean,
        approvedAlways: Boolean = false,
        includeSubdomains: Boolean = false,
        denialReason: String? = null,
        alwaysAsk: Boolean = false,
    ) {
        _pendingSensitiveApproval.value?.let { req ->
            req.approvedAlways = approved && approvedAlways
            req.includeSubdomains = includeSubdomains
            req.alwaysAsk = alwaysAsk
            req.result.complete(
                if (approved) ApprovalOutcome.Approved
                else ApprovalOutcome.Denied(denialReason),
            )
        }
    }

    /**
     * Asks the user to approve saving a user script (16/12/2026): the
     * dialog shows the name, the AI-written description, the declared
     * parameters and the proposed site scope (editable there); the code
     * stays behind technical details. Queued on the same approval mutex
     * as every other browser approval, so it works from Chat and from
     * Browser and never inherits another request's answer. Returns the
     * approved scope, or null when the user rejected it or time ran out.
     * The code itself is never logged.
     */
    suspend fun requestUserScriptApproval(
        draft: UserScriptDraft,
        explanation: String = "",
        verdictClean: Boolean = true,
    ): UserScriptApprovalOutcome {
        val generation = taskGeneration
        val deadline = System.currentTimeMillis() + approvalTimeoutMs
        val outcome = withTimeoutOrNull(approvalTimeoutMs) {
            approvalMutex.withLock {
                if (generation != taskGeneration) return@withLock UserScriptApprovalOutcome.Cancelled
                val req = UserScriptApprovalRequest(draft, explanation = explanation, verdictClean = verdictClean)
                _pendingUserScriptApproval.value = req
                auditLog.log(
                    sessionId, "user_script_approval_requested",
                    mapOf("name" to draft.name),
                )
                try {
                    val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                    awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                } finally {
                    if (_pendingUserScriptApproval.value == req) {
                        _pendingUserScriptApproval.value = null
                    }
                }
            }
        }
        val answered = outcome ?: UserScriptApprovalOutcome.TimedOut(approvalTimeoutMs)
        auditLog.log(
            sessionId, "user_script_approval_answered",
            mapOf(
                "name" to draft.name,
                "approved" to (answered is UserScriptApprovalOutcome.Approved).toString(),
            ),
        )
        return answered
    }

    /**
     * The UI's answer to [pendingUserScriptApproval]: approved
     * scope, or null = don't save, with the optional denial reason.
     */
    fun resolveUserScriptApproval(
        decision: UserScriptApprovalDecision?,
        denialReason: String? = null,
    ) {
        _pendingUserScriptApproval.value?.result?.complete(
            if (decision != null) UserScriptApprovalOutcome.Approved(decision)
            else UserScriptApprovalOutcome.Denied(denialReason),
        )
    }

    // ---------- Page actions ----------

    private fun siteDeniedMessage(host: String): String =
        "The user did not approve browsing $host, so the page was not opened. " +
            "Do not retry this site; ask the user, or continue on an approved site."

    /** The run the user pressed Stop on may not retry; a new run clears this. */
    private fun stopGuardActive(): Boolean =
        stoppedForRunKey != null &&
            (stoppedForRunKey!!.isEmpty() || stoppedForRunKey == lastAgentRunKey)

    /** Push the ownership state into every driver's keyboard gate. */
    private fun syncKeyboardGate() {
        val agentDriving = _ownership.value == BrowserOwnership.AgentDriving ||
            _ownership.value == BrowserOwnership.CheckingChanges
        drivers.values.forEach { it.setAgentDriving(agentDriving) }
    }

    /**
     * Take over suspends the agent (Duy, 22/12/2026): a web tool
     * that arrives while the user drives WAITS here until Hand
     * back, instead of returning a fake tool error for the model
     * to interpret. Returns null when the agent may act, or the
     * real reason it must not (Stop, task ended, wait timed out).
     * The wait is [awaitingUser], so it does not eat the tool
     * round's model-time budget, like approval/login waits.
     */
    private suspend fun awaitAgentDriving(): String? {
        var waited = false
        while (true) {
            when {
                _ownership.value == BrowserOwnership.Stopped || stopGuardActive() ->
                    return STOPPED_MESSAGE
                _ownership.value == BrowserOwnership.CheckingChanges -> {
                    waited = true
                    awaitingUser {
                        withTimeoutOrNull(approvalTimeoutMs) {
                            _ownership.first {
                                it != BrowserOwnership.CheckingChanges
                            }
                        }
                    } ?: return "The browser was handed back but checking " +
                        "what changed did not finish, so this step was not done."
                }
                _ownership.value == BrowserOwnership.UserDriving &&
                    (_taskBrief.value != null || takeoverActive) -> {
                    waited = true
                    val generation = taskGeneration
                    val next = awaitingUser {
                        withTimeoutOrNull(approvalTimeoutMs) {
                            _ownership.first {
                                it != BrowserOwnership.UserDriving
                            }
                        }
                    } ?: return "The agent waited ${approvalTimeoutMs / 60000} " +
                        "minutes while you were driving and stopped waiting, " +
                        "so this step was not done. Hand back or ask again."
                    if (generation != taskGeneration || _taskBrief.value == null) {
                        return STOPPED_MESSAGE
                    }
                    if (next == BrowserOwnership.Paused && takeoverActive &&
                        _takeoverExpired.value
                    ) {
                        // Countdown expired: still suspended, Hand
                        // back can still resume explicitly.
                        val after = awaitingUser {
                            withTimeoutOrNull(approvalTimeoutMs) {
                                _ownership.first {
                                    it != BrowserOwnership.Paused
                                }
                            }
                        } ?: return "The takeover timed out and the agent " +
                            "stopped waiting, so this step was not done. " +
                            "Hand back or ask again."
                        if (generation != taskGeneration ||
                            _taskBrief.value == null
                        ) {
                            return STOPPED_MESSAGE
                        }
                        if (after == BrowserOwnership.Stopped) {
                            return STOPPED_MESSAGE
                        }
                    }
                }
                waited && _taskBrief.value == null -> return STOPPED_MESSAGE
                else -> return null
            }
        }
    }

    /**
     * First web tool call of an agent run (12/12/2026). Records the
     * run identity; when the session is Stopped from an EARLIER run,
     * a new run restarts it — Stop ends the run it was pressed on,
     * it must not lock every later task. The same run retrying after
     * Stop stays blocked (see [STOPPED_MESSAGE]).
     */
    suspend fun beginAgentRun(runKey: String?, conversationId: String? = null): String? {
        val ownerKey = conversationId?.let { "conversation:$it" } ?: runKey
        if (browserOwnerKey != null && ownerKey != null &&
            browserOwnerKey != ownerKey && _taskBrief.value != null
        ) {
            return "Another agent task is already driving this browser session, so this " +
                "web action was not run. Do not retry in a loop; wait for that task to finish, " +
                "or report that the browser is busy."
        }
        val previousRunKey = lastAgentRunKey
        if (runKey != null) lastAgentRunKey = runKey
        if (conversationId != null) currentConversationId = conversationId
        if (ownerKey != null) {
            browserOwnerKey = ownerKey
            browserOwnerRunKey = runKey
        }
        val isNewRun = runKey != null && runKey != previousRunKey
        if (isNewRun && runKey != stoppedForRunKey) {
            val wasStopped = _ownership.value == BrowserOwnership.Stopped
            stoppedForRunKey = null
            // A new Main turn is the user's explicit command: it takes
            // driving rights back even after a takeover. A delegated
            // sub-agent run is not a user command and stays paused.
            if (runKey.startsWith("main:") && takeoverActive) {
                takeoverActive = false
                timerJob?.cancel()
                _takeoverExpired.value = false
                _ownership.value = BrowserOwnership.AgentDriving
                updateTabsFlow()
            }
            if (wasStopped) startTask("Browsing task")
        }
        return null
    }

    /** UI "Reopen session" after Stop: back to idle, user driving. */
    fun reopenAfterStop() {
        if (_ownership.value != BrowserOwnership.Stopped) return
        stoppedForRunKey = null
        _taskBrief.value = null
        _ownership.value = BrowserOwnership.Paused
        auditLog.log(sessionId, "reopen_after_stop", emptyMap())
    }

    /**
     * First agent action of a task wires the lifecycle the MVP never
     * connected: task brief set, ownership AgentDriving, and the agent
     * works in an AI-collab tab — never hijacking a user/incognito tab.
     */
    private fun ensureAgentTask(createTabIfMissing: Boolean = true) {
        if (_ownership.value == BrowserOwnership.UserDriving && takeoverActive &&
            _taskBrief.value != null
        ) return
        val startingTask = _taskBrief.value == null
        if (startingTask) {
            _taskBrief.value = "Browsing task"
            sessionId = auditLog.startSession()
            auditLog.log(sessionId, "task_start", mapOf("implicit" to "true"))
            appendNotice(browserGlance())
            // A brief sent from an AI tab targets that viewed AI tab.
            viewedTab()?.takeIf { isAgentVisible(it) }?.let { setAgentTab(it) }
        }
        if (_ownership.value != BrowserOwnership.AgentDriving) {
            _ownership.value = BrowserOwnership.AgentDriving
        }
        val existing = agentTab()
        if (existing != null) {
            setAgentTab(existing)
            if (startingTask && viewedTab()?.mode != TabMode.AI_COLLAB) {
                appendNotice(
                    "Continuing on the AI tab in the background; the tab on screen " +
                        "was not read or switched.",
                )
            }
            updateTabsFlow()
            return
        }
        if (createTabIfMissing) {
            val tab = TabState(newTabId(), TabMode.AI_COLLAB)
            tab.ownerConversationId = currentConversationId
            tabsMap[tab.id] = tab
            showNewAgentTab(tab)
            appendNotice(
                "A new AI tab was created for this task and shown on screen.",
            )
            updateTabsFlow()
            persistSession()
        }
    }

    /**
     * Runs one page action with the shared guards: ownership check,
     * login-gate wait, per-action timeout, step counting, audit log,
     * then a fresh snapshot. Failures become readable error snapshots,
     * never crashes — except cancellation, which always propagates.
     */
    private suspend fun act(
        action: String,
        ref: Int?,
        auditDetail: () -> Map<String, String> = { emptyMap() },
        /** Report whether the action navigated (click: URL before/after, or no navigation). */
        reportNavigation: Boolean = false,
        /** Full meaningful parameters, for the circuit-breaker key. */
        actionParams: String = "",
        /** Echo of what was acted on, read after the block (target label / final value / scroll position). */
        targetNote: () -> String? = { null },
        block: suspend (TabState) -> Unit,
    ): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
        // Stop / takeover during the login wait must not unlock the
        // action (A14): re-check who drives before touching the page.
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        val tab = agentTab()
            ?: return noAiTabSnapshot()
        ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
        val failureKey = "$action:${ref ?: ""}:$actionParams:${tab.url}"
        if (tab.failureKey == failureKey &&
            BrowserCircuitBreaker.shouldRefuse(tab.failureCount)
        ) {
            return errorSnapshot(
                BrowserCircuitBreaker.refusal(
                    if (ref != null) "$action ref=$ref" else action,
                    tab.failureCause ?: "the action could not be delivered",
                ),
            )
        }
        if (quickBatchActive && ref != null) {
            // Cheap fresh check before dispatch: with snapshots
            // deferred, the ref entry may be stale — the element
            // may have left the page or become a locked field
            // since the snapshot the model is working from.
            val fresh = freshRef(ref)
            if (fresh != null && !fresh.exists) {
                return errorSnapshot(
                    "ref $ref is stale or not found on the current " +
                        "page. Re-read the page to get fresh references.",
                )
            }
            if (fresh?.entry?.element?.isLocked == true) {
                return errorSnapshot(
                    "That field is locked (password, one-time code " +
                        "or payment). The agent cannot use it — ask " +
                        "the user to type it.",
                )
            }
        }
        tab.redirects.reset()
        tab.redirects.record(tab.url)
        val eventBaseline = captureActionBaseline(tab)
        val clipboardWatch = ClipboardWatch(appContext)
        val hostBefore = hostOf(tab.url)
        val urlBefore = runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
        val actionStartMs = System.currentTimeMillis()
        // Kept screenshot survives actions/turns until a new
        // screenshot replaces it (Duy, 20/12/2026): one per session.
        // The action is about to be dispatched; narration shows now,
        // not after the settle + snapshot below.
        signalActionExecuted()
        try {
            withTimeout(ACTION_TIMEOUT_MS) { block(tab) }
        } catch (e: TimeoutCancellationException) {
            clipboardWatch.stop()
            recordFailure(tab, failureKey, "it timed out after 30 seconds")
            return errorSnapshot("Timed out after 30 seconds while trying to $action.")
        } catch (e: CancellationException) {
            clipboardWatch.stop()
            throw e
        } catch (e: Exception) {
            clipboardWatch.stop()
            recordFailure(
                tab, failureKey,
                e.message ?: "it failed with ${e.javaClass.simpleName}",
            )
            return errorSnapshot(e.message ?: "Could not $action.")
        }
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, action, auditDetail())
        if (quickBatchActive) {
            // Quick batch action (audit item 5): the action and
            // its cheap checks are done — the element existed
            // (resolveRef / driver probe), a fill's final value
            // was read back into targetNote, a select's options
            // were accepted. What is deferred is only the
            // after-action: settle, page check and snapshot run
            // once in settleAfterQuickBatch. A move to a new host
            // still asks now, exactly as below; a delayed redirect
            // is caught by the batch-end check.
            val urlNow = runCatching { driverFor(tab).currentUrl() }
                .getOrDefault(tab.url)
            val hostNow = hostOf(urlNow)
            if (hostNow.isNotBlank() && hostNow != hostBefore &&
                !isHostApproved(hostNow)
            ) {
                when (requestSiteApproval(hostNow)) {
                    SiteApproval.Denied -> {
                        clipboardWatch.stop()
                        runCatching { driverFor(tab).goBack() }
                        return errorSnapshot(
                            "The $action was delivered and led to " +
                                "$hostNow. " + siteDeniedMessage(hostNow),
                        )
                    }
                    else -> Unit
                }
            }
            clipboardWatch.stop()
            clearFailure(tab, failureKey)
            val navigatedNow = reportNavigation &&
                urlNow.isNotBlank() && urlNow != urlBefore
            val quickNote = listOfNotNull(
                runCatching { targetNote() }.getOrNull(),
                if (navigatedNow) {
                    "navigated: $urlBefore -> $urlNow"
                } else {
                    null
                },
            ).joinToString("\n").ifBlank { null }
            return quickDeliveredSnapshot(
                tab = tab,
                url = urlNow,
                title = runCatching { driverFor(tab).currentTitle() }
                    .getOrDefault(tab.title),
                note = quickNote,
                effect = if (navigatedNow) {
                    BrowserEffect.NAVIGATED
                } else {
                    BrowserEffect.DELIVERED
                },
                changed = navigatedNow,
            )
        }
        // A04: EVERY action waits for load + quiet since the action
        // before returning — fill/select/Enter/scroll included, even
        // when the page reacts late or never changes the URL. The
        // result is the resulting state, not a receipt.
        val settleOutcome = awaitSettled(tab, actionStartMs = actionStartMs)
        handleUnsettled(tab, settleOutcome)
        // A delayed redirect to a new host needs approval too — check
        // the final URL after settling, not only the instant one.
        val urlAfterAction = runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
        val hostAfter = hostOf(urlAfterAction)
        if (hostAfter.isNotBlank() && hostAfter != hostBefore && !isHostApproved(hostAfter)) {
            when (requestSiteApproval(hostAfter)) {
                SiteApproval.Denied -> {
                    runCatching { driverFor(tab).goBack() }
                    return errorSnapshot(
                        "The $action was delivered and led to $hostAfter. " +
                            siteDeniedMessage(hostAfter),
                    )
                }
                else -> Unit
            }
        }
        val navigated = reportNavigation &&
            urlAfterAction.isNotBlank() && urlAfterAction != urlBefore
        val mediaNote = if (navigated) {
            runCatching { driverFor(tab).autoPlayGatedMedia() }.getOrNull()
        } else null
        val note = listOfNotNull(
            runCatching { targetNote() }.getOrNull(),
            if (navigated) "navigated: $urlBefore -> $urlAfterAction" else null,
            mediaNote,
        ).joinToString("\n").ifBlank { null }
        val eventAfter = captureActionBaseline(tab)
        val actionEvents = ActionEventDiff.diff(
            eventBaseline, eventAfter,
            clipboardListenerFired = clipboardWatch.fired,
        )
        clipboardWatch.stop()
        val snapshot = scanCurrentTab(
            action to ref, settle = settleOutcome, note = note,
            actionEvents = actionEvents, deliveredAction = true,
        )
        // Delivered-but-unobservable is not a failure (Copy writes
        // the clipboard without changing the page). Only real
        // errors feed the circuit breaker; repeated-failure
        // guidance lives in the tool description, not hard code.
        if (snapshot.ok) clearFailure(tab, failureKey)
        return snapshot
    }


    /**
     * Baseline for action-scoped effect attribution. Sampled right
     * before the agent action and again after its settle window;
     * only differences inside that window are reported, so changes
     * not caused by the agent are never attributed to it.
     */
    private suspend fun captureActionBaseline(tab: TabState): ActionEventBaseline {
        val probe = runCatching { driverFor(tab).actionProbe() }.getOrDefault(ActionProbe())
        return ActionEventBaseline(
            clipboardToken = clipboardToken(),
            mediaPlaying = probe.mediaPlaying,
            mediaState = probe.mediaState,
            mediaMuted = probe.mediaMuted,
            fullscreen = probe.fullscreen ?:
                (_fullscreenView.value != null && fullscreenTabId == tab.id),
            permissionPending = _permissionAsk.value?.tabId == tab.id ||
                _geolocationAsk.value?.tabId == tab.id,
            downloads = store?.downloads()?.associate { it.id to it.status.name } ?: emptyMap(),
            tabIds = tabsMap.keys.toSet(),
            dialogOpen = _jsDialogAsk.value != null,
            fileChooserOpen = _fileChooserAsk.value != null,
            focusedLabel = probe.focusedLabel,
            chosenFileCount = probe.chosenFileCount,
            scrollX = probe.scrollX,
            scrollY = probe.scrollY,
        )
    }

    /** Opaque clipboard fingerprint for change detection; content never leaves this function. */
    private fun clipboardToken(): String? {
        val ctx = appContext ?: return null
        return runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return null
            val text = clip.getItemAt(0)?.coerceToText(ctx)?.toString() ?: return null
            MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    /** Watches for a clipboard change during one agent action only. */
    private class ClipboardWatch(context: Context?) {
        @Volatile var fired: Boolean = false
            private set
        private val manager: ClipboardManager? = context?.let {
            runCatching {
                it.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            }.getOrNull()
        }
        private val listener = ClipboardManager.OnPrimaryClipChangedListener { fired = true }

        init {
            runCatching { manager?.addPrimaryClipChangedListener(listener) }
        }

        fun stop() {
            runCatching { manager?.removePrimaryClipChangedListener(listener) }
        }
    }

    private fun resolveRef(tab: TabState, ref: Int): RefEntry =
        tab.refMap.resolve(ref)?.let { RefEntry(ref, it) }
            ?: throw BrowserActionError(
                "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
            )

    private fun identityOf(
        element: com.example.byokchat.tools.DistilledElement,
    ): FieldIdentity = FieldIdentity(
        label = element.label,
        placeholder = element.placeholder,
        name = element.fieldName,
        id = element.fieldId,
        autocomplete = element.autocomplete,
        ariaLabel = element.ariaLabel,
        type = element.type,
        lockedKind = element.sensitiveKind,
        formKey = element.formKey,
        selector = element.selector,
    )

    private fun neverFillError(
        element: com.example.byokchat.tools.DistilledElement,
    ): BrowserActionError? {
        val result = FieldFillingRules.decide(
            identityOf(element), fieldFillingRules(), siteGranted = true,
        )
        return if (result.decision == FillGateDecision.NEVER) {
            BrowserActionError(
                "Your field filling rule says never fill " +
                    "\"${result.rule?.label ?: element.label}\".",
            )
        } else {
            null
        }
    }

    private fun lockedRefError(): BrowserActionError =
        BrowserActionError(
            "That field is locked (password, one-time code or payment). The agent cannot use it — ask the user to type it.",
        )

    suspend fun navigate(url: String, agentDriven: Boolean = true): BrowserSnapshot {
        val raw = url.trim()
        if (raw.isEmpty()) return errorSnapshot("Give a web address to open.")
        if (_ownership.value == BrowserOwnership.Stopped) {
            if (agentDriven) return errorSnapshot(STOPPED_MESSAGE)
            _ownership.value = BrowserOwnership.UserDriving
        }
        if (agentDriven) {
            awaitAgentDriving()?.let { return errorSnapshot(it) }
            ensureAgentTask()
            if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
            awaitAgentDriving()?.let { return errorSnapshot(it) }
        }
        val tab = if (agentDriven) {
            agentTab()
                ?: return noAiTabSnapshot()
        } else {
            viewedTab() ?: return errorSnapshot("No tab is open.")
        }
        if (raw.equals("back", ignoreCase = true)) return back(agentDriven)
        if (raw.equals("forward", ignoreCase = true)) return forward(agentDriven)
        val full = when {
            raw.contains("://") || raw.startsWith("about:") -> raw
            agentDriven -> "https://$raw"
            else -> AddressInput.resolve(raw, browserSettings().searchEngine)
                ?: return errorSnapshot("Give a web address to open.")
        }
        val uri = try {
            URI(full)
        } catch (e: Exception) {
            return errorSnapshot("That web address does not look valid: $raw")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme !in setOf("https", "http", "about")) {
            return errorSnapshot("Only web addresses (http or https) can be opened here.")
        }
        val host = normalizeBrowserHost(uri.host ?: "")
        if (scheme != "about" && host.isBlank()) {
            return errorSnapshot("That web address does not look valid: $raw")
        }
        if (agentDriven && host.isNotBlank() && !isHostApproved(host)) {
            when (requestSiteApproval(host)) {
                SiteApproval.Denied -> return errorSnapshot(siteDeniedMessage(host))
                else -> Unit
            }
        }
        // A discarded tab restores its history first, so the new
        // page pushes onto the real back stack instead of
        // replacing it. Approval above already decided this
        // navigation may happen.
        val driver = ensureTabLive(
            tab, agentDriven = agentDriven,
            timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
        )
        val previousUrl = tab.url
        tab.redirects.reset()
        tab.redirects.record(previousUrl)
        tab.refMap.reset()
        tab.lastSnapshotText = null
        tab.lastDeliveredSnapshotText = null
        tab.lastActionKey = null
        tab.noChangeCount = 0
        _noChangeRepeatCount.value = 0
        tab.pendingRestoreUrl = null
        tab.loading = true
        tab.error = null
        updateTabsFlow()
        // Agent path: load + settle share one cap. Past the cap the
        // result returns with a still-loading state line instead of
        // blocking for the full load timeout (Duy, 12/12/2026).
        val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
        var stillLoading = false
        val result = try {
            if (agentDriven) {
                // Load issued = navigate executed: narration shows
                // now, not after load + settle + snapshot.
                signalActionExecuted()
                withTimeoutOrNull(settleTimeoutMs) { driver.loadUrl(full) }
                    ?: run {
                        stillLoading = true
                        LoadResult(
                            runCatching { driver.currentUrl() }.getOrDefault(full),
                            runCatching { driver.currentTitle() }.getOrDefault(""),
                            true, null,
                        )
                    }
            } else {
                withTimeout(ACTION_TIMEOUT_MS) { driver.loadUrl(full) }
            }
        } catch (e: TimeoutCancellationException) {
            LoadResult(full, "", false, "Timed out after 30 seconds while loading $full.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoadResult(full, "", false, "Could not load the page: ${e.message ?: e.javaClass.simpleName}")
        }
        tab.loading = stillLoading
        // This load may have created or restored a live WebView
        // (openTab schedules its discard pass before navigating,
        // when the new tab has no driver yet, so that pass cannot
        // see it). Re-check the live limit now that the driver
        // exists, or opening tabs one by one stays one over.
        scheduleDiscardPass()
        if (!result.ok) {
            tab.loading = false
            tab.error = result.error
            if (result.url.isNotBlank()) tab.url = result.url
            updateTabsFlow()
            persistSession()
            return errorSnapshot(result.error ?: "Could not load the page.")
        }
        tab.url = result.url.ifBlank { full }
        tab.title = result.title
        // Redirect to a different host needs its own approval (agent only).
        val finalHost = hostOf(tab.url)
        if (agentDriven && finalHost.isNotBlank() && finalHost != host && !isHostApproved(finalHost)) {
            when (requestSiteApproval(finalHost)) {
                SiteApproval.Denied -> {
                    runCatching {
                        if (previousUrl.isNotBlank()) driver.loadUrl(previousUrl) else driver.loadBlank()
                    }
                    return errorSnapshot(siteDeniedMessage(finalHost))
                }
                else -> Unit
            }
        }
        recordHistory(tab)
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, "navigate", mapOf("url" to urlWithoutQuery(full), "host" to host))
        updateTabsFlow()
        persistSession()
        if (!agentDriven) {
            return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
        }
        if (quickBatchActive) {
            // The load was awaited (that is the action); the
            // DOM-quiet settle and snapshot are the deferred
            // after-action. Refs from before the navigation are
            // already reset, so a later ref step fails with its
            // specific stale-ref cause instead of acting blind.
            return quickDeliveredSnapshot(
                tab = tab,
                url = tab.url,
                title = tab.title,
                note = if (stillLoading) {
                    "Navigation is still loading; the page is " +
                        "checked once at the end of the batch."
                } else {
                    null
                },
                effect = BrowserEffect.NAVIGATED,
                changed = true,
            )
        }
        val settle = if (stillLoading) {
            SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
        } else {
            awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
        }
        handleUnsettled(tab, settle)
        tab.loading = !settle.settled && settle.pageState?.loaded != true
        updateTabsFlow()
        val mediaNote = runCatching { driver.autoPlayGatedMedia() }.getOrNull()
        return scanCurrentTab(
            "navigate" to null, settle = settle, forceFull = true,
            effectHint = BrowserEffect.NAVIGATED, note = mediaNote,
        )
    }

    suspend fun back(agentDriven: Boolean = true): BrowserSnapshot {
        if (agentDriven) {
            awaitAgentDriving()?.let { return errorSnapshot(it) }
            ensureAgentTask(createTabIfMissing = false)
        }
        val tab = (if (agentDriven) agentTab() else viewedTab())
            ?: return if (agentDriven) noAiTabSnapshot() else errorSnapshot("No tab is open.")
        val driver = ensureTabLive(
            tab, agentDriven = agentDriven,
            timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
        )
        if (!driverCanGoBack(driver)) {
            // No history is a normal state, not an error
            // (Duy, 20/12/2026): page unchanged.
            return if (agentDriven && quickBatchActive) {
                quickDeliveredSnapshot(
                    tab = tab, url = tab.url, title = tab.title,
                    note = "No earlier page in history; the page " +
                        "is unchanged.",
                    effect = BrowserEffect.DELIVERED,
                )
            } else if (agentDriven) {
                scanCurrentTab(
                    null,
                    note = "No earlier page in history; the page is unchanged.",
                    effectHint = BrowserEffect.DELIVERED,
                )
            } else {
                BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value, tabId = tab.id)
            }
        }
        return afterHistoryMove(tab, driver, "back", agentDriven)
    }

    suspend fun forward(agentDriven: Boolean = true): BrowserSnapshot {
        if (agentDriven) {
            awaitAgentDriving()?.let { return errorSnapshot(it) }
            ensureAgentTask(createTabIfMissing = false)
        }
        val tab = (if (agentDriven) agentTab() else viewedTab())
            ?: return if (agentDriven) noAiTabSnapshot() else errorSnapshot("No tab is open.")
        val driver = ensureTabLive(
            tab, agentDriven = agentDriven,
            timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
        )
        if (!driverCanGoForward(driver)) {
            return if (agentDriven && quickBatchActive) {
                quickDeliveredSnapshot(
                    tab = tab, url = tab.url, title = tab.title,
                    note = "No later page in history; the page " +
                        "is unchanged.",
                    effect = BrowserEffect.DELIVERED,
                )
            } else if (agentDriven) {
                scanCurrentTab(
                    null,
                    note = "No later page in history; the page is unchanged.",
                    effectHint = BrowserEffect.DELIVERED,
                )
            } else {
                BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value, tabId = tab.id)
            }
        }
        return afterHistoryMove(tab, driver, "forward", agentDriven)
    }

    suspend fun reload(agentDriven: Boolean = true): BrowserSnapshot {
        if (agentDriven) {
            awaitAgentDriving()?.let { return errorSnapshot(it) }
            ensureAgentTask(createTabIfMissing = false)
        }
        val tab = (if (agentDriven) agentTab() else viewedTab())
            ?: return if (agentDriven) noAiTabSnapshot() else errorSnapshot("No tab is open.")
        val wasDiscardedOrPending = tab.discarded || tab.pendingRestoreUrl != null
        val driver = ensureTabLive(
            tab, agentDriven = agentDriven,
            timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
        )
        tab.redirects.reset()
        tab.redirects.record(tab.url)
        tab.loading = true
        tab.error = null
        updateTabsFlow()
        val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
        var stillLoading = false
        val ok = try {
            if (wasDiscardedOrPending) {
                // ensureTabLive already loaded the page fresh;
                // reloading again would load it twice.
                signalActionExecuted()
                !tab.loading
            } else if (agentDriven) {
                signalActionExecuted()
                withTimeoutOrNull(settleTimeoutMs) {
                    driver.reloadPage()
                } ?: run { stillLoading = true; true }
            } else {
                withTimeout(ACTION_TIMEOUT_MS) {
                    driver.reloadPage()
                }
            }
        } catch (e: TimeoutCancellationException) {
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        tab.loading = stillLoading
        tab.url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
        tab.title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
        updateTabsFlow()
        persistSession()
        if (!ok) return errorSnapshot(
            "Could not reload the page: the reload did not complete. " +
                "Next step: read the page to check its state, or navigate again.",
        )
        if (!agentDriven) {
            return BrowserSnapshot(tab.url, tab.title, "", false, tab.error, tabs.value)
        }
        if (quickBatchActive) {
            return quickDeliveredSnapshot(
                tab = tab, url = tab.url, title = tab.title,
                note = if (stillLoading) {
                    "Reload is still loading; the page is checked " +
                        "once at the end of the batch."
                } else {
                    "Page reloaded."
                },
                effect = BrowserEffect.PAGE_CHANGED,
                changed = true,
            )
        }
        val settle = if (stillLoading) {
            SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
        } else {
            awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
        }
        handleUnsettled(tab, settle)
        tab.loading = !settle.settled && settle.pageState?.loaded != true
        updateTabsFlow()
        tab.lastDeliveredSnapshotText = null
        val mediaNote = runCatching { driver.autoPlayGatedMedia() }.getOrNull()
        return scanCurrentTab(
            "navigate" to null, settle = settle, forceFull = true,
            effectHint = BrowserEffect.PAGE_CHANGED,
            note = listOfNotNull(
                if (stillLoading) "Reload is still loading; snapshot may be incomplete." else "Page reloaded.",
                mediaNote,
            ).joinToString("\n"),
        )
    }

    suspend fun stopLoading(agentDriven: Boolean = true): BrowserSnapshot {
        if (agentDriven) {
            awaitAgentDriving()?.let { return errorSnapshot(it) }
            // A14: the agent stops only its own AI tab's load and
            // never learns the user tab's address/title from here.
            val tab = agentTab()
                ?: return errorSnapshot(
                    "No AI tab is open, so there is no agent page load to stop. " +
                        "The user's own tabs are never touched.",
                )
            val wasLoading = tab.loading
            runCatching { driverFor(tab).stopLoading() }
            tab.loading = false
            updateTabsFlow()
            if (quickBatchActive) {
                return quickDeliveredSnapshot(
                    tab = tab, url = tab.url, title = tab.title,
                    note = if (wasLoading) {
                        "Loading was stopped; the page may be incomplete."
                    } else {
                        "The AI tab was not loading; the page is unchanged."
                    },
                    effect = if (wasLoading) {
                        BrowserEffect.PAGE_CHANGED
                    } else {
                        BrowserEffect.DELIVERED
                    },
                    changed = wasLoading,
                )
            }
            return scanCurrentTab(
                null,
                note = if (wasLoading) {
                    "Loading was stopped; the page may be incomplete. " +
                        "Next step: web_navigation action 'reload' to load it fully, or work with what is shown."
                } else {
                    "The AI tab was not loading; the page is unchanged."
                },
                effectHint = if (wasLoading) BrowserEffect.PAGE_CHANGED else BrowserEffect.DELIVERED,
            )
        }
        val tab = viewedTab() ?: return errorSnapshot("No tab is open.")
        runCatching { driverFor(tab).stopLoading() }
        tab.loading = false
        updateTabsFlow()
        return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value, tabId = tab.id)
    }

    suspend fun findInPage(query: String) {
        val tab = viewedTab() ?: return
        if (query.isBlank()) {
            _findResult.value = null
            runCatching { driverFor(tab).clearFind() }
            return
        }
        runCatching { driverFor(tab).findInPage(query) }
    }

    suspend fun findNext(forward: Boolean) {
        val tab = viewedTab() ?: return
        runCatching { driverFor(tab).findNext(forward) }
    }

    suspend fun clearFind() {
        _findResult.value = null
        val tab = viewedTab() ?: return
        runCatching { driverFor(tab).clearFind() }
    }

    private suspend fun driverCanGoBack(driver: BrowserDriver): Boolean =
        runCatching { driver.canGoBack() }.getOrDefault(false)

    private suspend fun driverCanGoForward(driver: BrowserDriver): Boolean =
        runCatching { driver.canGoForward() }.getOrDefault(false)

    private suspend fun afterHistoryMove(tab: TabState, driver: BrowserDriver, action: String, agentDriven: Boolean = true): BrowserSnapshot {
        tab.redirects.reset()
        tab.redirects.record(tab.url)
        tab.refMap.reset()
        tab.lastSnapshotText = null
        tab.lastDeliveredSnapshotText = null
        tab.lastActionKey = null
        tab.noChangeCount = 0
        _noChangeRepeatCount.value = 0
        val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
        var stillLoading = false
        var moved = true
        try {
            if (agentDriven) {
                signalActionExecuted()
                moved = withTimeoutOrNull(settleTimeoutMs) {
                    if (action == "back") driver.goBack() else driver.goForward()
                } ?: run { stillLoading = true; true }
            } else {
                moved = withTimeout(ACTION_TIMEOUT_MS) {
                    if (action == "back") driver.goBack() else driver.goForward()
                }
            }
        } catch (e: TimeoutCancellationException) {
            return errorSnapshot("Timed out after 30 seconds while going $action.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return errorSnapshot("Could not go $action: ${e.message ?: e.javaClass.simpleName}")
        }
        tab.url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
        tab.title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
        tab.loading = stillLoading
        if (!moved) return errorSnapshot(
            "Could not go $action: browser history did not move. " +
                "Next step: read the page or navigate directly.",
        )
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, action, emptyMap())
        updateTabsFlow()
        persistSession()
        if (!agentDriven) {
            return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
        }
        if (quickBatchActive) {
            return quickDeliveredSnapshot(
                tab = tab, url = tab.url, title = tab.title,
                note = if (stillLoading) {
                    "History move is still loading; the page is " +
                        "checked once at the end of the batch."
                } else {
                    null
                },
                effect = BrowserEffect.NAVIGATED,
                changed = true,
            )
        }
        val settle = if (stillLoading) {
            SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
        } else {
            awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
        }
        handleUnsettled(tab, settle)
        tab.loading = !settle.settled && settle.pageState?.loaded != true
        updateTabsFlow()
        val mediaNote = runCatching { driver.autoPlayGatedMedia() }.getOrNull()
        return scanCurrentTab(
            "navigate" to null, settle = settle, forceFull = true,
            effectHint = BrowserEffect.NAVIGATED, note = mediaNote,
        )
    }

    /** Agent-log line for a read/capture: action and host, never content. */
    private fun auditRead(event: String, url: String, extra: Map<String, String> = emptyMap()) {
        auditLog.log(
            sessionId, event,
            mapOf("host" to hostOf(url), "url" to urlWithoutQuery(url)) + extra,
        )
    }

    /** Fresh snapshot of the current page (read-only: never gated by the login pause). */
    suspend fun readPage(): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab() ?: return noAiTabSnapshot()
        // Quick batch: a read step still really scans (that is
        // its action, and it refreshes refs for later steps);
        // only the settle wait is deferred to the batch end.
        val settle = if (quickBatchActive) null else settleForRead(tab)
        auditRead("read_page", tab.url)
        return scanCurrentTab(null, settle = settle)
    }

    /** Elements whose label matches the query (read-only). */
    suspend fun find(query: String): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab() ?: return noAiTabSnapshot()
        val settle = if (quickBatchActive) null else settleForRead(tab)
        val scanned = try {
            scanEntries()
        } catch (e: BrowserActionError) {
            return errorSnapshot(e.message ?: "Could not read the page.")
        } ?: return noAiTabSnapshot()
        val matches = FindMatcher.matches(scanned.allEntries, query)
        val matchInView = matches.filter { !it.element.compact }
        val matchBelow = matches.filter { it.element.compact }
        // No matches is a normal read result, never a failure
        // for the circuit breaker (Duy, 20/12/2026).
        val (text, findBlocks) = if (matches.isEmpty()) {
            ("No matches for \"$query\" in element labels, nearby text, field values or links on this page. " +
                "Do not repeat the same find unchanged; read the page text or try different words.") to
                emptyList()
        } else {
            SnapshotBuilder.buildWithBlocks(
                scanned.url, scanned.title, matchInView,
                belowEntries = matchBelow, belowTotal = matchBelow.size,
                textBlocksCapped = scanned.textBlocksCapped,
            )
        }
        val pageState = scanned.pageState
        val stateLine = buildString {
            append(
                StateLine.build(
                    loaded = pageState?.loaded ?: !tab.loading,
                    stillLoadingWaitedSec = if (settle != null && !settle.settled) {
                        (settle.waitedMs / 1000).toInt().coerceAtLeast(1)
                    } else null,
                    presentation = scanned.presentation.label,
                    inViewCount = scanned.entries.size,
                    belowTotal = scanned.belowTotal,
                ),
            )
            if (settle != null) append(" · readiness: ${settle.reason}")
            scanned.mediaLine?.let { append("\n").append(it) }
            scanned.extraStateLines.forEach { append("\n").append(it) }
            OverlayDetector.line(scanned.overlayCoverage, scanned.overlayVideo)
                ?.let { append("\n").append(it) }
            popupEvents.drainLines().forEach { append("\n").append(it) }
        }
        val actionable = matches.count { FindMatcher.isActionable(it.element) }
        auditRead(
            "find", scanned.url,
            mapOf("matches" to matches.size.toString()),
        )
        return BrowserSnapshot(
            scanned.url, scanned.title, text, false, null, tabs.value,
            stateLine = stateLine,
            note = listOfNotNull(
                consumeNotice(),
                if (matches.isNotEmpty()) {
                    "${matches.size} match(es): $actionable actionable, " +
                        "${matches.size - actionable} text/context only."
                } else null,
            ).joinToString("\n").ifBlank { null },
            tabId = tab.id,
            effect = BrowserEffect.READ,
            presentation = scanned.presentation,
            longBlocks = findBlocks,
        )
    }

    /** Plain text of the whole page, or of one element (read-only, no refs). */
    suspend fun getText(ref: Int?): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab()
            ?: return noAiTabSnapshot()
        val settle = if (quickBatchActive) null else settleForRead(tab)
        val driver = driverFor(tab)
        if (ref == null) {
            val text = try {
                driver.getPageText()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return errorSnapshot("Could not read the page text: ${e.message ?: e.javaClass.simpleName}")
            }
            val note = listOfNotNull(
                consumeNotice(),
                when {
                    text.isBlank() &&
                        ((settle != null && !settle.settled) || tab.loading) ->
                        "The page is still loading and has no readable text yet. " +
                            "Next step: wait, then read again."
                    text.isBlank() && (tab.url.isBlank() || tab.url == "about:blank") ->
                        "This AI tab is blank: no page is open in it yet. " +
                            "Next step: web_url action 'current_tab' to open a page."
                    text.isBlank() ->
                        "The page loaded but has no readable text."
                    else -> null
                },
            ).joinToString("\n").ifBlank { null }
            val presentation = runCatching { driver.presentation() }
                .getOrDefault(BrowserPresentation.DETACHED)
            auditRead(
                "get_text", tab.url,
                mapOf("characters" to text.length.toString()),
            )
            return BrowserSnapshot(
                tab.url, tab.title, text.ifBlank { "(no readable text)" },
                false, null, tabs.value,
                stateLine = buildString {
                    append(
                        StateLine.build(
                            loaded = settle?.pageState?.loaded ?: !tab.loading,
                            stillLoadingWaitedSec = if (settle != null && !settle.settled) {
                                (settle.waitedMs / 1000).toInt().coerceAtLeast(1)
                            } else null,
                            presentation = presentation.label,
                            inViewCount = 0, belowTotal = 0,
                        ),
                    )
                    if (settle != null) append(" · readiness: ${settle.reason}")
                },
                note = note, tabId = tab.id,
                effect = BrowserEffect.READ, presentation = presentation,
            )
        }
        val scanned = try {
            scanEntries()
        } catch (e: BrowserActionError) {
            return errorSnapshot(e.message ?: "Could not read the page.")
        } ?: return noAiTabSnapshot()
        val entry = scanned.allEntries.firstOrNull { it.ref == ref }
            ?: return errorSnapshot(
                "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
            )
        if (entry.element.isLocked) return errorSnapshot("That field is locked — its content is never shown.")
        val text = try {
            driver.getElementText(entry.element.selector)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return errorSnapshot("Could not read that element: ${e.message ?: e.javaClass.simpleName}")
        }
        auditRead(
            "get_text", tab.url,
            mapOf(
                "ref" to ref.toString(),
                "characters" to text.length.toString(),
            ),
        )
        return BrowserSnapshot(
            tab.url, tab.title, text.ifBlank { "(that element has no readable text)" },
            false, null, tabs.value, tabId = tab.id,
            stateLine = "state: element text · presentation: ${scanned.presentation.label}",
            note = consumeNotice(),
            effect = BrowserEffect.READ, presentation = scanned.presentation,
        )
    }

    suspend fun click(ref: Int): BrowserSnapshot {
        var label = ""
        return act(
            "click", ref,
            auditDetail = { mapOf("ref" to ref.toString(), "label" to label) },
            actionParams = "ref=$ref",
            reportNavigation = true,
            targetNote = {
                if (label.isBlank()) "tapped ref $ref."
                else "tapped ref $ref \"${label.take(120)}\"."
            },
        ) { tab ->
            val entry = resolveRef(tab, ref)
            if (entry.element.isLocked) throw lockedRefError()
            if (entry.element.type.lowercase() in
                setOf("checkbox", "radio", "range", "select", "date")
            ) {
                neverFillError(entry.element)?.let { throw it }
            }
            label = entry.element.label
            driverFor(tab).clickElement(entry.element.selector)
        }
    }

    /**
     * C4: real tap at a relative viewport point (0..1000, the
     * screenshot scale) — the visual fallback when an element has
     * no ref or a ref click does not land. Goes through [act], so
     * ownership, the login gate, audit and the fresh snapshot all
     * apply exactly like a ref click; the tap itself is dispatched
     * straight to the WebView as a finger touch, visible or
     * hidden, and never triggers take-over or needs the tab on screen.
     */
    suspend fun clickPoint(x: Int, y: Int, target: String? = null): BrowserSnapshot {
        if (!isValidRelativePoint(x, y)) {
            return errorSnapshot(
                "Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height.",
            )
        }
        return act(
            "click_point", null,
            auditDetail = { mapOf("x" to x.toString(), "y" to y.toString()) },
            actionParams = "x=$x,y=$y",
            reportNavigation = true,
            targetNote = {
                if (target.isNullOrBlank()) "tapped the page point."
                else "tapped $target."
            },
        ) { tab ->
            driverFor(tab).tapRelativePoint(x, y)
        }
    }

    /**
     * C4: what a relative-point tap would hit, for the tool layer's
     * sensitive-action checkpoint. Works offscreen; throws with
     * the cause when the page cannot be checked.
     */
    suspend fun tapTargetAt(x: Int, y: Int): TapTarget {
        awaitAgentDriving()?.let { throw IllegalStateException(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab()
            ?: throw IllegalStateException(
                "No AI tab is open, so there is no page to tap. " +
                    "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab.",
            )
        return driverFor(tab).tapTargetAt(x, y)
    }

    /** Fills a field by ref. NEVER a password/OTP/payment field — hard block with a readable error (brief §2/§5). */
    suspend fun fill(ref: Int, text: String): BrowserSnapshot {
        var label = ""
        var finalValue: String? = null
        var sensitive = false
        return act(
            "fill", ref,
            auditDetail = { mapOf("ref" to ref.toString(), "label" to label) },
            actionParams = "ref=$ref,textHash=" + MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }.take(16),
            targetNote = {
                val field = if (label.isBlank()) "ref $ref" else "ref $ref \"${label.take(120)}\""
                when {
                    sensitive -> "typed into $field; final value masked (sensitive field)."
                    finalValue == null ->
                        "typed into $field; the field's final value could not be read back."
                    finalValue == text -> "typed into $field; field now shows \"${finalValue!!.take(120)}\"."
                    else -> "typed into $field; field now shows \"${finalValue!!.take(120)}\" " +
                        "(the page changed what was typed)."
                }
            },
        ) { tab ->
            val entry = resolveRef(tab, ref)
            if (entry.element.isLocked) throw lockedRefError()
            neverFillError(entry.element)?.let { throw it }
            label = entry.element.label
            sensitive = entry.element.isLocked
            // The filled TEXT is deliberately not in the audit detail:
            // a field's content is never logged. The result note
            // confirms the final value to the model that typed it,
            // masked when the field is sensitive.
            finalValue = driverFor(tab).fillField(entry.element.selector, text)
        }
    }

    suspend fun select(ref: Int, values: List<String>): BrowserSnapshot {
        var label = ""
        return act(
            "select", ref,
            auditDetail = { mapOf("ref" to ref.toString(), "label" to label) },
            actionParams = "ref=$ref,values=${values.joinToString(",")}",
        ) { tab ->
            val entry = resolveRef(tab, ref)
            if (entry.element.isLocked) throw lockedRefError()
            neverFillError(entry.element)?.let { throw it }
            label = entry.element.label
            driverFor(tab).selectOptions(entry.element.selector, values)
        }
    }

    /**
     * Agent upload (Duy, 20/12/2026): only a file inside the
     * agent's playground, set on the page's file input. Paths
     * outside the granted playground folders are refused by
     * [WorkspaceFs.requireFile]; the system file picker is never
     * opened for an AI tab.
     */
    suspend fun uploadFromPlayground(path: String): BrowserSnapshot {
        val uploadHost = hostOf(agentTab()?.url.orEmpty())
        val uploadName = path.substringAfterLast('/').ifBlank { path }
        if (uploadHost.isNotBlank() &&
            uploadOnceApproved != uploadHost to uploadName
        ) {
            val outcome = requestUploadApproval(uploadHost, uploadName)
            outcome.resultText()?.let { return errorSnapshot(it) }
        }
        uploadOnceApproved = null
        var fileName = ""
        return act(
            "upload", null,
            auditDetail = { mapOf("path" to path, "file" to fileName) },
            actionParams = "path=$path",
            targetNote = { "uploaded \"$fileName\" from the playground." },
        ) { tab ->
            val fs = playgroundFs ?: throw IllegalStateException(
                "Uploads are not available in this browser session.",
            )
            val ctx = appContext ?: throw IllegalStateException(
                "Uploads are not available in this browser session.",
            )
            val doc = try {
                fs.requireFile(path)
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Could not upload '$path': ${e.message ?: "not found in the playground"} " +
                        "Give a path inside a granted playground folder.",
                )
            }
            fileName = doc.name?.takeIf { it.isNotBlank() }
                ?: path.substringAfterLast('/')
            val size = doc.length()
            if (size > MAX_UPLOAD_BYTES) {
                throw IllegalStateException(
                    "Could not upload \"$fileName\": it is ${size / (1024 * 1024)} MB, " +
                        "over the ${MAX_UPLOAD_BYTES / (1024 * 1024)} MB upload limit.",
                )
            }
            val bytes = ctx.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                ?: throw IllegalStateException(
                    "Could not upload \"$fileName\": the playground file could not be opened.",
                )
            if (bytes.size > MAX_UPLOAD_BYTES) {
                throw IllegalStateException(
                    "Could not upload \"$fileName\": it is over the " +
                        "${MAX_UPLOAD_BYTES / (1024 * 1024)} MB upload limit.",
                )
            }
            val mime = doc.type ?: "application/octet-stream"
            val base64 = java.util.Base64.getEncoder().encodeToString(bytes)
            val script = "(function(){var input=document.querySelector('input[type=file]');" +
                "if(!input) return 'no-input';" +
                "var bin=atob(${jsString(base64)});var arr=new Uint8Array(bin.length);" +
                "for(var i=0;i<bin.length;i++) arr[i]=bin.charCodeAt(i);" +
                "var file=new File([arr],${jsString(fileName)},{type:${jsString(mime)}});" +
                "var dt=new DataTransfer();dt.items.add(file);input.files=dt.files;" +
                "input.dispatchEvent(new Event('input',{bubbles:true}));" +
                "input.dispatchEvent(new Event('change',{bubbles:true}));" +
                "return 'ok:'+input.files.length;})()"
            val result = unquoteJsResult(driverFor(tab).evaluateJs(script, 30_000))
            when {
                result == "no-input" -> throw IllegalStateException(
                    "Could not upload \"$fileName\": this page has no file input. " +
                        "Open the page's upload control first, then upload.",
                )
                result.startsWith("ok:") -> Unit
                else -> throw IllegalStateException(
                    "Could not upload \"$fileName\": the page did not accept the file.",
                )
            }
        }
    }

    suspend fun scroll(direction: String, amount: Int = 0): BrowserSnapshot {
        val dir = direction.lowercase()
        if (dir !in setOf("up", "down")) {
            return errorSnapshot("Scroll direction must be up or down.")
        }
        var position: ScrollPosition? = null
        return act(
            "scroll", null,
            auditDetail = { mapOf("direction" to dir, "amount" to amount.toString()) },
            actionParams = "direction=$dir,amount=$amount",
            targetNote = { position?.render(dir) },
        ) { tab ->
            position = driverFor(tab).scroll(dir, amount)
        }
    }

    /** Scroll to an absolute page y; the driver computes direction and distance. */
    suspend fun scrollToY(targetY: Int): BrowserSnapshot {
        if (targetY < 0) {
            return errorSnapshot("Scroll target_y cannot be negative.")
        }
        var position: ScrollPosition? = null
        return act(
            "scroll", null,
            auditDetail = { mapOf("target_y" to targetY.toString()) },
            actionParams = "target_y=$targetY",
            targetNote = { position?.render("down") },
        ) { tab ->
            position = driverFor(tab).scrollToY(targetY)
        }
    }

    suspend fun key(keys: String): BrowserSnapshot =
        act(
            "key", null, auditDetail = { mapOf("keys" to keys) },
            actionParams = "keys=$keys",
        ) { tab ->
            driverFor(tab).pressKeys(keys)
        }

    /** Waits up to 30 seconds, then returns a fresh snapshot. */
    suspend fun wait(seconds: Int): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab() ?: return noAiTabSnapshot()
        if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        val secs = seconds.coerceIn(0, 30)
        if (secs > 0) delay(secs * 1000L)
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, "wait", mapOf("seconds" to secs.toString()))
        if (quickBatchActive) {
            return quickDeliveredSnapshot(
                tab = tab, url = tab.url, title = tab.title,
                note = listOfNotNull(
                    "Waited $secs second(s).",
                    if (secs != seconds) {
                        "Wait was clamped to $secs second(s) (allowed 0-30)."
                    } else {
                        null
                    },
                ).joinToString(" "),
                effect = BrowserEffect.READ,
            )
        }
        val settle = settleForRead(tab)
        return scanCurrentTab(
            "wait" to null, settle = settle,
            note = if (secs != seconds) "Wait was clamped to $secs second(s) (allowed 0-30)." else null,
            effectHint = BrowserEffect.READ,
        )
    }

    /**
     * The USER's own screenshot (B01): captures exactly the tab the
     * user is looking at — user, incognito or AI tab alike — without
     * starting an agent task, switching tabs, locking touch or
     * changing who drives. Sensitive fields are masked by the
     * driver exactly as on the agent path. Throws with the real
     * cause when no image could be taken.
     */
    suspend fun screenshotForUser(): ByteArray {
        val tab = viewedTab()
            ?: throw IllegalStateException("No tab is open, so there is no page to screenshot.")
        if (tab.url.isBlank() || tab.url == "about:blank") {
            throw IllegalStateException("This tab is blank, so there is nothing to screenshot yet. Open a page first.")
        }
        val driver = ensureTabLive(tab, agentDriven = false)
        return withPageOverlaysHidden { driver.screenshotChecked().bytes }
    }

    /**
     * Hides app overlays over the page for one visible-tab capture
     * and restores them after, on success, failure and cancel
     * alike. Waits a beat after hiding so Compose has removed the
     * overlays from the composited frame before PixelCopy reads it
     * (same settle the capture-region rectangle already used).
     */
    private suspend fun <T> withPageOverlaysHidden(block: suspend () -> T): T {
        if (_pageOverlaysHiddenForScreenshot.value) return block()
        _pageOverlaysHiddenForScreenshot.value = true
        try {
            delay(OVERLAY_HIDE_SETTLE_MS)
            return block()
        } finally {
            _pageOverlaysHiddenForScreenshot.value = false
        }
    }

    /**
     * The USER's own page text for "Brief for Main" (B01): reads the
     * tab on screen directly, never through the agent path, so it
     * cannot jump tabs or lock touch. Throws with the real cause.
     */
    suspend fun pageTextForUser(): String {
        val tab = viewedTab()
            ?: throw IllegalStateException("No tab is open, so there is no page text to send.")
        return try {
            ensureTabLive(tab, agentDriven = false).getPageText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not read this page's text: ${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    /**
     * Agent page image. The app chooses the capture from tab
     * visibility, never the AI: visible AI tab -> PixelCopy of the
     * real composited frame; hidden AI tab -> half-size virtual
     * screen rendering the real page. No wireframe and no
     * WebView-redraw fallback in this evaluation PR: failure is a
     * specific-cause error. The user's own Screenshot to Main
     * keeps its existing path.
     */
    suspend fun screenshotForAgent(): DriverScreenshot {
        awaitAgentDriving()?.let { throw IllegalStateException(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab()
            ?: throw IllegalStateException(
                "No AI tab is open, so there is no page to screenshot; the user's own " +
                    "tab was not captured. Next step: web_url (action 'current_tab' or 'new_tab') to " +
                    "open an AI tab, or ask the user to enable With AI on their tab.",
            )
        if ((tab.url.isBlank() || tab.url == "about:blank") && tab.pendingRestoreUrl == null) {
            throw IllegalStateException(
                "This AI tab is blank: no page is open in it yet, so there is nothing " +
                    "to screenshot. Next step: web_url action 'current_tab' to open a page.",
            )
        }
        val settle = settleForRead(tab)
        val presentation = runCatching { driverFor(tab).presentation() }
            .getOrDefault(BrowserPresentation.DETACHED)
        // App chooses by visibility, never the AI. Visible tab:
        // PixelCopy, failure is an honest error. Hidden tab:
        // virtual screen. No wireframe, no redraw fallback.
        val shot = if (presentation == BrowserPresentation.FULL) {
            val captured = withPageOverlaysHidden {
                driverFor(tab).screenshotChecked(allowRedraw = false, drawGrid = true)
            }
            if (captured.captureMethod != "pixelcopy") {
                throw IllegalStateException(
                    "PixelCopy did not capture the visible AI tab (capture returned ${captured.captureMethod}).",
                )
            }
            captured
        } else {
            driverFor(tab).screenshotVirtual()
        }
        auditRead(
            "screenshot", tab.url,
            mapOf("masked_fields" to shot.maskedFieldCount.toString()),
        )
        // Exactly one kept image per session: the new screenshot
        // replaces any kept original on other tabs too.
        drivers.forEach { (id, driver) ->
            if (id != tab.id) runCatching { driver.discardKeptScreenshot() }
        }
        return shot.copy(
            stateLine = buildString {
                append("capture: ${shot.captureMethod}")
                append(" · presentation: ${presentation.label}")
                append(" · attempts: ${shot.attempts}")
                append(" · visual wait: ${shot.waitedMs}ms")
                if (settle != null) {
                    append(" · readiness: ${settle.reason}")
                    if (!settle.settled) append("; image may be incomplete")
                }
                // Specific cause, only when it applies: viewport
                // images still loading after the bounded retakes,
                // or the page sitting scrolled sideways.
                ScreenshotImageReadiness.incompleteCause(
                    shot.loadingImageCount, shot.imageRetakes,
                )?.let { append(" · $it") }
                if (shot.horizontalScrollCss > 0) {
                    append(
                        " · page is scrolled sideways by " +
                            "${shot.horizontalScrollCss} CSS px",
                    )
                }
            },
        )
    }

    /**
     * Full-page overview for the agent (Duy, 23/12/2026): same AI
     * tab rule as [screenshotForAgent] — the user's own and
     * incognito tabs are never captured. The kept viewport
     * screenshot and zoom are untouched; this is its own result.
     */
    suspend fun screenshotFullPageForAgent(): DriverFullPageScreenshot {
        awaitAgentDriving()?.let { throw IllegalStateException(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab()
            ?: throw IllegalStateException(
                "No AI tab is open, so there is no page to screenshot; the user's own " +
                    "tab was not captured. Next step: web_url (action 'current_tab' or 'new_tab') to " +
                    "open an AI tab, or ask the user to enable With AI on their tab.",
            )
        if ((tab.url.isBlank() || tab.url == "about:blank") && tab.pendingRestoreUrl == null) {
            throw IllegalStateException(
                "This AI tab is blank: no page is open in it yet, so there is nothing " +
                    "to screenshot. Next step: web_url action 'current_tab' to open a page.",
            )
        }
        settleForRead(tab)
        val presentation = runCatching { driverFor(tab).presentation() }
            .getOrDefault(BrowserPresentation.DETACHED)
        val shot = if (presentation == BrowserPresentation.FULL) {
            withPageOverlaysHidden { driverFor(tab).screenshotFullPage() }
        } else {
            driverFor(tab).screenshotFullPage()
        }
        auditRead(
            "screenshot_full_page", tab.url,
            mapOf(
                "images" to shot.images.size.toString(),
                "masked_fields" to shot.maskedFieldCount.toString(),
            ),
        )
        return shot
    }

    suspend fun zoomForAgent(col: Int, row: Int): DriverScreenshot = zoomForAgentRegion(col, row, col, row)

    suspend fun zoomForAgentRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
        awaitAgentDriving()?.let { throw IllegalStateException(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab() ?: throw IllegalStateException(
            "No AI tab is open, so there is no page to zoom. Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab.",
        )
        if (tab.discarded) {
            throw IllegalStateException(
                "The kept screenshot was released when this tab's page was " +
                    "discarded to save memory. Call web_screenshot again, then zoom.",
            )
        }
        // Crop of the kept screenshot only — no recapture, so no
        // overlay hiding and no virtual screen here.
        auditRead("zoom", tab.url)
        return driverFor(tab).screenshotZoomRegion(col0, row0, col1, row1)
    }

    suspend fun dragPoint(
        fromX: Int, fromY: Int, toX: Int, toY: Int, target: String? = null,
    ): BrowserSnapshot =
        act(
            "drag_point", null,
            auditDetail = { mapOf("from" to "$fromX,$fromY", "to" to "$toX,$toY") },
            actionParams = "from=$fromX,$fromY,to=$toX,$toY",
            reportNavigation = true,
            targetNote = {
                if (target.isNullOrBlank()) "dragged on the page." else "dragged $target."
            },
        ) { tab -> driverFor(tab).dragRelativePoint(fromX, fromY, toX, toY) }

    suspend fun swipePoint(
        x: Int, y: Int, direction: String, target: String? = null,
    ): BrowserSnapshot =
        act(
            "swipe_point", null,
            auditDetail = { mapOf("from" to "$x,$y", "direction" to direction) },
            actionParams = "from=$x,$y,direction=$direction",
            reportNavigation = true,
            targetNote = {
                if (target.isNullOrBlank()) "swiped $direction on the page."
                else "swiped $direction from $target."
            },
        ) { tab -> driverFor(tab).swipeRelativePoint(x, y, direction) }

    /** Agent opens a tab: always AI-collab. */
    suspend fun newTab(url: String? = null): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        return openTab(mode = TabMode.AI_COLLAB, url = url, agentDriven = true, activate = true)
    }

    /** User opens a tab: fast, no questions, default user-only normal. */
    suspend fun openUserTab(
        mode: TabMode = TabMode.USER,
        url: String? = null,
        openerTabId: String? = null,
    ): BrowserSnapshot {
        if (mode == TabMode.INCOGNITO && !incognitoSupported) {
            return errorSnapshot(
                "Incognito is not available on this device's WebView, so it is not offered rather than faked.",
            )
        }
        return openTab(
            mode = mode, url = url, agentDriven = false,
            activate = true, openerTabId = openerTabId,
        )
    }

    /**
     * B02: create a popup's real tab synchronously (called from
     * onCreateWindow on Main) and return its WebView for the
     * transport. Same mode/owner/profile as the source tab, so
     * window.opener and login-popup return flows work. A new-tab
     * link the user tapped opens in the foreground; agent popups
     * and non-gesture popups stay in the background and are
     * reported to the agent (popup: line) instead of stealing focus.
     */
    private fun createPopupTab(source: TabState, userGesture: Boolean, agentGesture: Boolean): WebView? {
        val tab = TabState(newTabId(), source.mode)
        tab.ownerConversationId = source.ownerConversationId
        tab.desktopSite = source.desktopSite
        tab.openerTabId = source.id
        tab.loading = true
        tab.popupOpenedAtMs = System.currentTimeMillis()
        tabsMap[tab.id] = tab
        val foreground = BrowserViewport.popupForeground(userGesture, agentGesture)
        val alwaysAllowed = !agentGesture &&
            isPopupAllowed(AddressInput.hostOf(source.url), source.mode)
        if (alwaysAllowed && userGesture) {
            // Always-allow site + the user's own tap: no ask
            // card; the tab foregrounds once it has a layout,
            // so there is still no blank-tab jump.
            requestPopupForeground(tab)
        } else if (foreground) {
            // Soul-style: the page loads in this background tab
            // while the current tab stays in front; the card
            // asks, + foregrounds it once it has a layout, x
            // closes it. No blank-tab jump.
            tab.popupAsk = true
            _popupBlockedCard.value = PopupBlockedCard(
                host = AddressInput.hostOf(source.url),
                url = "",
                mode = source.mode,
                sourceHost = AddressInput.hostOf(source.url),
                tabId = tab.id,
                loading = true,
                openerTabId = source.id,
            )
        } else {
            popupEvents.enqueue(
                PopupEvent(opened = true, url = "", tabId = tab.id),
            )
            _notice.value = BrowserNotice("A new tab opened in the background.", actionLabel = "Open", tabId = tab.id)
            // An always-allowed site's pop-up is the user's
            // standing choice; the redirect watcher must not
            // close it behind their back.
            if (!alwaysAllowed) watchPopupTab(tab.id)
        }
        updateTabsFlow()
        persistSession()
        scheduleDiscardPass()
        auditLog.log(sessionId, "new_tab", mapOf("mode" to tab.mode.name, "popup" to "true"))
        return driverFor(tab).popupWebView()
    }

    /**
     * A background tab for a popup, created synchronously so its
     * tab_id can be reported in the next tool result. Loads lazily
     * when first shown; never steals focus.
     */
    private fun createBackgroundTab(
        mode: TabMode,
        url: String,
        ownerConversationId: String? = null,
        watchPopup: Boolean = true,
        openerTabId: String? = null,
    ): String {
        val tab = TabState(newTabId(), mode)
        tab.ownerConversationId = ownerConversationId
        tab.openerTabId = OpenerPolicy.validOpener(
            openerTabId, tab.id, tabsMap.keys.toSet(),
        )
        tab.desktopSite = browserSettings().desktopDefault
        tab.url = url
        tab.pendingRestoreUrl = url
        tab.popupOpenedAtMs = System.currentTimeMillis()
        tab.redirects.record(url)
        tabsMap[tab.id] = tab
        updateTabsFlow()
        persistSession()
        auditLog.log(sessionId, "new_tab", mapOf("mode" to mode.name))
        if (watchPopup) watchPopupTab(tab.id)
        return tab.id
    }

    /**
     * Case 1 (Duy, 12/12/2026): a popup background tab that keeps
     * redirecting across domains without settling is closed and
     * reported in the next tool result. Watching stops when the
     * tab is gone, settled, or opened by the user/agent — a tab
     * being looked at is never closed by this rule.
     */
    private fun watchPopupTab(tabId: String) {
        scope.launch {
            val deadline = System.currentTimeMillis() + POPUP_WATCH_MS
            while (System.currentTimeMillis() < deadline) {
                delay(POPUP_WATCH_POLL_MS)
                val tab = tabsMap[tabId] ?: return@launch
                val openedAt = tab.popupOpenedAtMs ?: return@launch
                if (tabId == viewedTabIdInternal || tabId == agentTabIdInternal) return@launch
                val close = RedirectVerdict.shouldClosePopupTab(
                    isPopupTab = true,
                    isActiveTab = false,
                    openedAtMs = openedAt,
                    nowMs = System.currentTimeMillis(),
                    loading = tab.loading,
                    tracker = tab.redirects,
                )
                if (close) {
                    val lastUrl = tab.url
                    closeTabInternal(tabId, agentDriven = false)
                    popupEvents.enqueue(
                        PopupEvent(opened = false, url = lastUrl, closedRedirecting = true),
                    )
                    _notice.value =
                        BrowserNotice("Closed a background tab that kept redirecting.")
                    return@launch
                }
            }
        }
    }

    /**
     * Case 2 (Duy, 12/12/2026): the driven tab is never auto-closed.
     * Unsettled at the cap after jumping several unfamiliar domains
     * means stop loading so the page stands still, and leave a
     * report line for the snapshot's state line.
     */
    private suspend fun handleUnsettled(tab: TabState, settle: SettleOutcome) {
        val report = RedirectVerdict.mainTabReport(tab.redirects, settle.settled)
            ?: return
        runCatching { drivers[tab.id]?.stopLoading() }
        tab.loading = false
        tab.pendingRedirectLine = report
    }

    suspend fun openTab(
        mode: TabMode,
        url: String?,
        agentDriven: Boolean,
        activate: Boolean,
        openerTabId: String? = null,
        ownerConversationId: String? = null,
    ): BrowserSnapshot {
        val tab = TabState(newTabId(), mode)
        tab.openerTabId = OpenerPolicy.validOpener(
            openerTabId, tab.id, tabsMap.keys.toSet(),
        )
        if (ownerConversationId != null) {
            tab.ownerConversationId = ownerConversationId
        }
        if (mode == TabMode.AI_COLLAB && agentDriven) {
            tab.ownerConversationId = currentConversationId
        }
        tab.desktopSite = browserSettings().desktopDefault
        tabsMap[tab.id] = tab
        if (activate) {
            if (agentDriven) showNewAgentTab(tab) else viewedTabIdInternal = tab.id
            tab.lastUsedAt = System.currentTimeMillis()
        }
        updateTabsFlow()
        persistSession()
        scheduleDiscardPass()
        auditLog.log(sessionId, "new_tab", mapOf("mode" to mode.name))
        if (url.isNullOrBlank()) {
            val home = if (!agentDriven) browserSettings().homePage else ""
            if (home.isBlank()) {
                if (!agentDriven) return BrowserSnapshot("", "", "", false, null, tabs.value)
                return BrowserSnapshot(
                    "", "", "Blank AI tab.", false, null, tabs.value,
                    stateLine = "state: blank AI tab, no page open yet · presentation: offscreen layout",
                    note = listOfNotNull(
                        consumeNotice(),
                        "A new blank AI tab was created. Next step: web_url action 'current_tab' to open a page.",
                    ).joinToString("\n"),
                    tabId = tab.id,
                )
            }
            return navigate(home, agentDriven = false)
        }
        if (agentDriven) appendNotice("A new AI tab was created for this task.")
        if (!activate) {
            // Background tab (popup/ad): load lazily when first shown,
            // never steal focus from the user or the agent's tab.
            tab.url = url
            tab.pendingRestoreUrl = url
            updateTabsFlow()
            persistSession()
            return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
        }
        return navigate(url, agentDriven = agentDriven)
    }

    suspend fun listTabs(): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        val active = agentTab()
        return BrowserSnapshot(
            active?.url ?: "", active?.title ?: "", "", false, null, tabs.value,
            stateLine = if (agentTabs().isEmpty()) "state: no AI tab open"
            else "state: ${agentTabs().size} AI tab(s) open",
            note = consumeNotice(),
            tabId = active?.id,
            includeTabs = true,
        )
    }

    suspend fun switchTab(id: String): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        // Agent path: AI-collab tabs only.
        val tab = tabsMap[id] ?: return errorSnapshot(
            "No AI tab with id $id. Call web_tab action 'list' to see the AI tabs and their ids.",
        )
        if (!isAgentVisible(tab)) {
            return errorSnapshot(
                "That tab is not shared with the AI (it is the user's own tab). " +
                    "Use web_tab action 'list' to see the AI tabs you can switch to.",
            )
        }
        ensureAgentTask(createTabIfMissing = false)
        return activateTab(tab, agentDriven = true)
    }

    suspend fun switchTabByUser(id: String): BrowserSnapshot {
        val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
        return activateTab(tab, agentDriven = false)
    }

    private suspend fun activateTab(tab: TabState, agentDriven: Boolean): BrowserSnapshot {
        // Chosen by the user/agent now: the popup auto-close rule
        // no longer applies to this tab, ever.
        tab.popupOpenedAtMs = null
        tab.redirects.reset()
        // The tab being left keeps its history state in the
        // store, so a process restart restores it too.
        val leaving = if (agentDriven) agentTab() else viewedTab()
        if (leaving != null && leaving.id != tab.id) {
            captureStateForPersistence(leaving, force = true)
        }
        if (agentDriven) setAgentTab(tab) else viewedTabIdInternal = tab.id
        tab.lastUsedAt = System.currentTimeMillis()
        updateTabsFlow()
        persistSession()
        auditLog.log(sessionId, "switch_tab", mapOf("tab" to tab.id))
        val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
        var stillLoading = false
        if (tab.discarded || tab.pendingRestoreUrl != null) {
            // Transparent restore on switch: saved history when
            // usable, else the URL with scroll/form reapplied.
            ensureTabLive(
                tab, agentDriven = agentDriven,
                timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
            )
            stillLoading = tab.loading
            recordHistory(tab)
            updateTabsFlow()
            persistSession()
        }
        scheduleDiscardPass()
        if (!agentDriven) {
            return BrowserSnapshot(tab.url, tab.title, "", false, tab.error, tabs.value)
        }
        val settle = if (stillLoading) {
            SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
        } else {
            awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
        }
        handleUnsettled(tab, settle)
        tab.loading = !settle.settled && settle.pageState?.loaded != true
        updateTabsFlow()
        return scanCurrentTab(null, settle = settle)
    }

    /** Agent closes a tab: AI-collab only. */
    suspend fun closeTab(id: String): BrowserSnapshot {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        val tab = tabsMap[id] ?: return errorSnapshot(
            "No AI tab with id $id. Call web_tab action 'list' to see the AI tabs and their ids.",
        )
        if (!isAgentVisible(tab)) {
            return errorSnapshot(
                "That tab is not shared with the AI (it is the user's own tab), so it " +
                    "cannot be closed. Use web_tab action 'list' to see the AI tabs.",
            )
        }
        return closeTabInternal(id, agentDriven = true)
    }

    suspend fun closeTabByUser(id: String): BrowserSnapshot = closeTabInternal(id, agentDriven = false)

    private suspend fun closeTabInternal(
        id: String,
        agentDriven: Boolean,
        preferredNextId: String? = null,
    ): BrowserSnapshot {
        val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
        // Recently closed, for Undo / reopen. Incognito tabs
        // never enter the list (privacy rule); a blank tab has
        // nothing to reopen.
        if (tab.mode != TabMode.INCOGNITO && tab.url.isNotBlank()) {
            closedTabs.addLast(
                PersistedTab(
                    tab.id, tab.url, tab.title, tab.mode, 0,
                    tab.lastUsedAt, tab.desktopSite,
                    ownerConversationId = tab.ownerConversationId,
                    openerTabId = tab.openerTabId,
                ),
            )
            while (closedTabs.size > 10) closedTabs.removeFirst()
        }
        val wasActive = id == viewedTabIdInternal
        val ids = tabsMap.keys.toList()
        tabsMap.remove(id)
        passwordController.removeTab(id)
        tabUnderGates.remove(id)
        backgroundMedia?.onTabClosed(id)
        runCatching { drivers.remove(id)?.destroy() }
        if (tabsMap.isEmpty()) {
            val fresh = TabState(newTabId())
            tabsMap[fresh.id] = fresh
            viewedTabIdInternal = fresh.id
        } else if (wasActive) {
            // Opener first on a Back-close, else the neighbour
            // tab, predictable: next, else previous.
            viewedTabIdInternal = TabGridPolicy.viewedAfterClose(
                ids, id, preferredNextId,
            ) ?: tabsMap.keys.first()
        }
        if (agentTabIdInternal == id) {
            agentTabIdInternal = tabsMap.values.filter { isAgentVisible(it) }
                .maxByOrNull { it.lastUsedAt }?.id
        }
        tab.savedState = null
        wipeIncognitoIfUnused()
        updateTabsFlow()
        persistSession()
        scheduleDiscardPass()
        auditLog.log(sessionId, "close_tab", mapOf("tab" to id))
        if (agentDriven) {
            // A13: after closing, the agent may only land on another
            // AI tab of this chat. If none remains, say so — never
            // scan the neighbouring user/incognito tab that became
            // active on screen.
            if (agentTabIdInternal == id) agentTabIdInternal = null
            val nextAi = tabsMap.values.filter { isAgentVisible(it) }
                .maxByOrNull { it.lastUsedAt }
                ?: return BrowserSnapshot(
                    "", "", "", true, null, tabs.value,
                    stateLine = "state: no AI tab open · presentation: not shared",
                    note = "Closed the last AI tab. No AI tab is open now; " +
                        "open a new tab or navigate to continue. The user's own tabs are never read.",
                    includeTabs = true,
                )
            setAgentTab(nextAi)
            if (nextAi.pendingRestoreUrl != null) return activateTab(nextAi, agentDriven = true)
            val settle = settleForRead(nextAi)
            return scanCurrentTab(null, settle = settle)
        }
        val active = viewedTab()
        if (active != null && active.pendingRestoreUrl != null) {
            return activateTab(active, agentDriven)
        }
        return BrowserSnapshot(
            active?.url ?: "", active?.title ?: "", "", false, null, tabs.value,
            tabId = active?.id,
        )
    }

    fun hasClosedTab(): Boolean = closedTabs.isNotEmpty()

    /** Most recently closed tab, for the Undo label. */
    fun lastClosedTab(): PersistedTab? = closedTabs.lastOrNull()

    /**
     * Reopen the most recently closed tab. From the tab grid
     * Undo passes activate=false so the grid stays put and
     * the card simply comes back; the user taps it to open.
     */
    suspend fun reopenClosedTab(activate: Boolean = true): BrowserSnapshot {
        val closed = closedTabs.removeLastOrNull()
            ?: return errorSnapshot("No recently closed tab.")
        return openTab(
            mode = closed.mode, url = closed.url, agentDriven = false,
            activate = activate, openerTabId = closed.openerTabId,
            ownerConversationId = closed.ownerConversationId,
        )
    }

    /**
     * System Back on the viewed tab (Duy, 24/12/2026): history
     * first; a child tab at the start of its history closes
     * back to its opener (and joins the recently-closed list);
     * a root tab reports GO_TO_CHAT and stays untouched. While
     * the agent drives the web, Back is blocked. Agent back
     * ([back] with agentDriven) is unchanged.
     */
    suspend fun systemBack(): SystemBackAction {
        val agentDrivingWeb =
            _ownership.value == BrowserOwnership.AgentDriving ||
                _ownership.value == BrowserOwnership.CheckingChanges
        val tab = viewedTab()
            ?: return if (agentDrivingWeb) {
                SystemBackAction.BLOCKED_AGENT_DRIVING
            } else {
                SystemBackAction.GO_TO_CHAT
            }
        val driver = drivers[tab.id]
        val canGoBack = if (driver != null) {
            driverCanGoBack(driver)
        } else {
            tab.canGoBack
        }
        val opener = tab.openerTabId?.let { tabsMap[it] }
            ?.takeIf { it.id != tab.id }
        return when (
            SystemBackPolicy.decide(canGoBack, opener != null, agentDrivingWeb)
        ) {
            SystemBackAction.HISTORY_BACK -> {
                back(agentDriven = false)
                SystemBackAction.HISTORY_BACK
            }
            SystemBackAction.CLOSE_TO_OPENER -> {
                closeTabInternal(
                    tab.id, agentDriven = false,
                    preferredNextId = opener?.id,
                )
                // The opener may be discarded/pending: load it
                // the same way a tab switch would.
                val next = viewedTab()
                if (next != null &&
                    (next.discarded || next.pendingRestoreUrl != null)
                ) {
                    activateTab(next, agentDriven = false)
                }
                _webViewGeneration.value++
                SystemBackAction.CLOSE_TO_OPENER
            }
            SystemBackAction.GO_TO_CHAT -> SystemBackAction.GO_TO_CHAT
            SystemBackAction.BLOCKED_AGENT_DRIVING ->
                SystemBackAction.BLOCKED_AGENT_DRIVING
        }
    }

    /** Favicon of any live tab, for the tab grid. Null = letter icon. */
    fun tabFavicon(id: String): android.graphics.Bitmap? =
        (drivers[id] as? WebViewDriver)?.favicon

    /**
     * Save the viewed tab's favicon for its host so shortcut
     * and tab icons survive without a fetch. Normal tabs
     * only — an incognito icon is never written to disk.
     */
    fun captureViewedFavicon() {
        val tab = viewedTab() ?: return
        if (tab.mode == TabMode.INCOGNITO) return
        val host = AddressInput.hostOf(tab.url)
        if (host.isBlank()) return
        val icon = (drivers[tab.id] as? WebViewDriver)?.favicon ?: return
        val scaled = if (icon.width > 64 || icon.height > 64) {
            runCatching {
                android.graphics.Bitmap.createScaledBitmap(icon, 64, 64, true)
            }.getOrNull() ?: icon
        } else {
            icon
        }
        val out = java.io.ByteArrayOutputStream()
        val ok = runCatching {
            scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }.getOrDefault(false)
        if (!ok || out.size() == 0) return
        store?.saveFavicon(
            host,
            android.util.Base64.encodeToString(
                out.toByteArray(), android.util.Base64.NO_WRAP,
            ),
        )
    }

    /**
     * Change a tab's mode (1–2 taps in the UI). USER <-> AI_COLLAB is
     * instant (same data profile, login kept). Entering/leaving
     * INCOGNITO swaps the data profile: the WebView is recreated and
     * the page reloads; login/form/scroll may not carry over.
     */
    suspend fun setTabMode(id: String, mode: TabMode): BrowserSnapshot {
        val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
        if (tab.mode == mode) return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
        if (mode == TabMode.INCOGNITO && !incognitoSupported) {
            return errorSnapshot(
                "Incognito is not available on this device's WebView, so it is not offered rather than faked.",
            )
        }
        val profileChanges = (tab.mode == TabMode.INCOGNITO) != (mode == TabMode.INCOGNITO)
        tab.mode = mode
        if (mode != TabMode.AI_COLLAB) {
            tab.ownerConversationId = null
            if (agentTabIdInternal == id) {
                agentTabIdInternal = tabsMap.values.filter { isAgentVisible(it) }
                    .maxByOrNull { it.lastUsedAt }?.id
            }
        } else if (agentTabIdInternal == null) {
            agentTabIdInternal = id
        }
        // C1: a mode change applies the matching media rule at once,
        // before the next load (the profile-change reload below and
        // every later navigate go through driverFor, which re-applies).
        drivers[id]?.setMediaAutoplayPolicy(
            mediaAutoplayPolicy(mode, browserSettings().videoAutoplay),
        )
        if (profileChanges) {
            val url = tab.url
            // Saved state belongs to the old profile; it must
            // never restore into the other one.
            tab.savedState = null
            tab.discarded = false
            backgroundMedia?.onTabClosed(id)
            runCatching { drivers.remove(id)?.destroy() }
            // Same tab id, new WebView in the other profile: the UI
            // must re-fetch it or it keeps the destroyed one (B05).
            _webViewGeneration.value++
            tab.refMap.reset()
            tab.lastEntries = emptyList()
            tab.lastSnapshotText = null
            tab.lastDeliveredSnapshotText = null
            wipeIncognitoIfUnused()
            updateTabsFlow()
            persistSession()
            if (id == viewedTabIdInternal && url.isNotBlank() && url != "about:blank") {
                return navigate(url, agentDriven = false)
            }
            tab.pendingRestoreUrl = url.takeIf { it.isNotBlank() }
        }
        updateTabsFlow()
        persistSession()
        auditLog.log(sessionId, "tab_mode", mapOf("tab" to id, "mode" to mode.name))
        return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
    }

    suspend fun setDesktopSite(id: String, enabled: Boolean): BrowserSnapshot {
        val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
        tab.desktopSite = enabled
        (drivers[id] as? WebViewDriver)?.let { driver ->
            driver.desktopSite = enabled
            driver.applyDisplaySettings()
        }
        persistSession()
        updateTabsFlow()
        return reload(agentDriven = false)
    }

    /** Clear browsing data by kind. Cookies/storage clear for real at the WebView layer. */
    fun clearBrowsingData(
        history: Boolean,
        cookiesAndSiteData: Boolean,
        cache: Boolean,
        sitePermissions: Boolean,
        downloadsList: Boolean,
    ) {
        if (history) {
            store?.clearHistory(0)
            // Saved history state is history too: dropping it
            // stops a discarded tab restoring cleared pages.
            tabsMap.values.forEach { it.savedState = null }
            // Live WebViews keep their own Back stack; clear it
            // too, or Back would walk into cleared pages.
            drivers.values.filterIsInstance<WebViewDriver>()
                .forEach { it.clearHistory() }
            persistSession()
        }
        if (downloadsList) {
            store?.clearDownloadsList()
            _downloads.value = emptyList()
            _downloadProgress.value = emptyMap()
        }
        if (sitePermissions) store?.clearSitePermissions()
        if (cookiesAndSiteData) {
            runCatching {
                // Both profiles: incognito cookies/storage must
                // not survive a clear just because they live in
                // the incognito profile.
                IncognitoProfiles.clearProfileData(null)
                incognitoProfileName?.let { IncognitoProfiles.clearProfileData(it) }
                appContext?.let { WebViewDatabase.getInstance(it).clearFormData() }
            }
            store?.clearLoginSkipKeys()
            store?.clearFavicons()
            loginResolvedKeys.clear()
        }
        if (cache) {
            drivers.values.filterIsInstance<WebViewDriver>().forEach { driver ->
                runCatching { driver.webViewOrNull()?.clearCache(true) }
            }
            appContext?.let { ctx ->
                runCatching { ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
            }
        }
        auditLog.log(sessionId, "clear_browsing_data", emptyMap())
    }

    /**
     * Clear exactly the ticked categories for [hosts]. Cookies
     * and site data are per site; cached files are the shared
     * WebView cache and clear for all sites (Android has no
     * per-site cache); history removes those sites' entries.
     * Site permissions are not touched here — they live on the
     * Site permissions screen.
     */
    fun clearSiteData(
        hosts: Collection<String>,
        categories: Set<ClearCategory>,
    ) {
        val bareHosts = hosts.map { HostFamily.bare(it) }
            .filter { it.isNotBlank() }.distinct()
        if (bareHosts.isEmpty() || categories.isEmpty()) return
        if (ClearCategory.COOKIES in categories ||
            ClearCategory.SITE_DATA in categories
        ) {
            runCatching {
                val cm = CookieManager.getInstance()
                for (host in bareHosts) {
                    for (variant in HostFamily.variants(host)) {
                        for (scheme in listOf("https", "http")) {
                            if (ClearCategory.COOKIES in categories) {
                                cm.getCookie("$scheme://$variant")
                                    ?.split(";")?.forEach { cookie ->
                                        val name = cookie
                                            .substringBefore('=').trim()
                                        if (name.isNotBlank()) {
                                            cm.setCookie(
                                                "$scheme://$variant",
                                                "$name=; Max-Age=0; Path=/",
                                            )
                                        }
                                    }
                            }
                            if (ClearCategory.SITE_DATA in categories) {
                                WebStorage.getInstance()
                                    .deleteOrigin("$scheme://$variant")
                            }
                        }
                    }
                }
                if (ClearCategory.COOKIES in categories) cm.flush()
            }
        }
        if (ClearCategory.CACHED_FILES in categories) {
            drivers.values.filterIsInstance<WebViewDriver>()
                .forEach { driver ->
                    runCatching {
                        driver.webViewOrNull()?.clearCache(true)
                    }
                }
            appContext?.let { ctx ->
                runCatching {
                    ctx.cacheDir.listFiles()
                        ?.forEach { it.deleteRecursively() }
                }
            }
        }
        if (ClearCategory.HISTORY in categories) {
            store?.deleteHistoryForHosts(bareHosts)
        }
        if (ClearCategory.COOKIES in categories ||
            ClearCategory.SITE_DATA in categories
        ) {
            store?.deleteFaviconsForHosts(bareHosts)
        }
        auditLog.log(
            sessionId, "clear_site_data",
            mapOf(
                "hosts" to bareHosts.size.toString(),
                "categories" to categories.joinToString(",") { it.name },
            ),
        )
    }

    /**
     * Runs approved model script in the page (brief §4). The tools wave
     * owns the gate pipeline (checkpoint → interpreter → approval); this
     * only executes, and re-runs the deterministic checkpoint as
     * defence-in-depth — a blocked script returns a readable error and
     * never executes. Returns the script's result as text (NOT a
     * snapshot; call [readPage] for a fresh snapshot). The code itself
     * is never logged.
     *
     * Async scripts (saved scripts, recorded ones with per-step
     * bounded waits) run through the [AsyncScriptRun] harness: the
     * outcome slot is polled under one overall deadline, a thrown
     * error returns with its specific cause, and a full page load
     * that destroys the slot is not a silent end — a saved script
     * continues from its next step on the new page when that page is
     * inside the approved scope ([continuationSites] /
     * [continuationAllSites], passed by the run-saved-script tool;
     * ad-hoc code continues only on the same site family), the
     * checkpoint is re-run against the new origin first, and every
     * stop names the step reached and why it stopped.
     */
    /**
     * One intent-script motion step, if queued: look the motion up
     * in the store, check enabled + scope against the current page,
     * replay it, resolve/reject the page promise with the cause.
     */
    private suspend fun serviceMotionQueue(
        tab: TabState,
        driver: BrowserDriver,
        scopeLevel: ScriptScopeLevel,
        scopeStartUrl: String,
    ) {
        val raw = runCatching {
            unquoteJsResult(driver.evaluateJs(MotionBridge.POLL_JS, 3_000))
        }.getOrDefault("")
        val request = MotionBridge.parseRequest(raw) ?: return
        val scriptStore = this.scriptStore
        val script = scriptStore?.find(request.name)
        val lifetimeCause = scriptLifetimeViolation(scopeLevel, tab.id, scopeStartUrl)
        val (ok, message) = when {
            lifetimeCause != null -> false to
                "Motion \"${request.name}\" was not run: $lifetimeCause."
            scriptStore == null -> false to "Saved scripts are not available in this session."
            script == null -> false to
                "There is no saved motion named \"${request.name}\"."
            script.kind != MotionScripts.KIND_MOTION -> false to
                "\"${script.name}\" is an intent script, not a motion. " +
                "Call a motion-tagged entry from motion()."
            !script.enabled -> false to
                "Motion \"${script.name}\" is disabled, so it was not run."
            ScriptApproval.state(script, System.currentTimeMillis()) !=
                ScriptApprovalState.CURRENT -> false to
                "Motion \"${script.name}\" was not run: " +
                ScriptApproval.statusLabel(
                    ScriptApproval.state(
                        script, System.currentTimeMillis(),
                    ),
                ).lowercase() + "."
            !UserScripts.matchesScope(script, tab.url) -> false to
                "Motion \"${script.name}\" is outside its approved scope " +
                "(${script.scopeSummary()}) on this page."
            else -> {
                val params = runCatching {
                    kotlinx.serialization.json.Json.parseToJsonElement(request.paramsJson)
                        as? kotlinx.serialization.json.JsonObject
                }.getOrNull() ?: kotlinx.serialization.json.JsonObject(emptyMap())
                when (val check = UserScripts.validateParams(script, params)) {
                    is UserScripts.ParamCheck.Error -> false to check.cause
                    is UserScripts.ParamCheck.Ok -> {
                        val result = runMotion(
                            script, check.values, scopeLevel, scopeStartUrl,
                        )
                        (!result.contains("failed") && !result.contains("Could not")) to result
                    }
                }
            }
        }
        runCatching { driver.evaluateJs(MotionBridge.resolveJs(ok, message), 3_000) }
    }

    suspend fun runScriptApproved(
        code: String,
        continuationSites: List<String> = emptyList(),
        continuationAllSites: Boolean = false,
        continuationIncludeSubdomains: Boolean = false,
        savedScriptId: String? = null,
    ): String {
        awaitAgentDriving()?.let { return "Could not run the script: $it" }
        ensureAgentTask(createTabIfMissing = false)
        if (!awaitLoginGateIfNeeded()) return "Could not run the script: ${loginTimeoutMessage()}"
        awaitAgentDriving()?.let { return "Could not run the script: $it" }
        val tab = agentTab()
            ?: return "Could not run the script: no AI tab is open. " +
                "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab."
        val checkpoint = ScriptCheckpoint.check(code, originOf(tab.url))
        if (checkpoint is CheckpointResult.Blocked) {
            auditLog.log(sessionId, "script_blocked", mapOf("reason" to checkpoint.reason))
            return "Blocked: ${checkpoint.reason}"
        }
        // Script about to run in the page: narration shows now, not
        // after the settle below.
        ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
        signalActionExecuted()
        val driver = driverFor(tab)
        val lockedBefore = lockedSnapshot(driver)
        val deadlineMs = System.currentTimeMillis() + ACTION_TIMEOUT_MS
        // Lifetime scope ceiling (user setting): Current page stops
        // on leaving this page, Current tab only on tab close.
        // Per-script site scope still decides where it may run.
        val scopeLevel = browserSettings().scriptScope
        val scopeStartUrl = tab.url
        val guardRunId = UUID.randomUUID().toString()
        var segmentStartUrl = tab.url
        var continuations = 0
        var resumeAt = 0
        var lastProgress: AsyncScriptRun.Progress? = null
        var guardStopped = false
        suspend fun stopGuard() {
            if (guardStopped) return
            guardStopped = true
            // Tab closed: its document and timers are already gone;
            // evaluating would resurrect a WebView for a dead tab.
            if (tab.id !in tabsMap) return
            runCatching {
                driver.evaluateJs(ScriptLifetime.stopGuardJs(guardRunId), 3_000)
            }
        }

        fun progressNote(): String = lastProgress?.let {
            " (it was on step ${it.step} of ${it.total}: ${it.label})"
        } ?: ""
        fun timeoutText(): String =
            "Timed out after ${ACTION_TIMEOUT_MS / 1000} seconds while " +
                "running the script${progressNote()}."

        val text: String = try {
            var outcome: String? = null
            while (outcome == null) {
                val remaining = deadlineMs - System.currentTimeMillis()
                if (remaining <= 0) {
                    outcome = timeoutText()
                    break
                }
                val runId = UUID.randomUUID().toString()
                if (continuations > 0) {
                    runCatching {
                        driver.evaluateJs(
                            AsyncScriptRun.startAtJs(resumeAt, runId), 3_000,
                        )
                    }
                }
                // Guard first, so timers the script creates are
                // registered to this run from the first line.
                runCatching {
                    driver.evaluateJs(
                        ScriptLifetime.installGuardJs(
                            scopeLevel, segmentStartUrl, guardRunId,
                        ),
                        3_000,
                    )
                }
                val started = driver.evaluateJs(
                    AsyncScriptRun.harnessJs(code, runId), remaining,
                )
                if (unquoteJsResult(started) != "started") {
                    // Not an expression (statement code): evaluate it
                    // directly, exactly as before the harness existed.
                    // A parse failure ran nothing, so this cannot
                    // double-run side effects. Continuation segments
                    // are always the same recorded expression, so a
                    // failure there is a specific stop, not a retry.
                    outcome = if (continuations == 0) {
                        unquoteJsResult(driver.evaluateJs(code, remaining))
                    } else {
                        "Saved script stopped${progressNote()}: it could " +
                            "not continue on ${SavedScriptRun.shortUrl(tab.url)}."
                    }
                    break
                }
                var missingPolls = 0
                var segmentDone = false
                while (!segmentDone && outcome == null) {
                    if (System.currentTimeMillis() >= deadlineMs) {
                        outcome = timeoutText()
                        break
                    }
                    delay(150)
                    serviceMotionQueue(tab, driver, scopeLevel, scopeStartUrl)
                    val poll = runCatching {
                        AsyncScriptRun.parsePoll(
                            unquoteJsResult(
                                driver.evaluateJs(AsyncScriptRun.pollJs(runId), 3_000),
                            ),
                        )
                    }.getOrDefault(AsyncScriptRun.Poll.Missing)
                    when (poll) {
                        is AsyncScriptRun.Poll.Running -> {
                            poll.progress?.let { lastProgress = it }
                            missingPolls = 0
                            val cause = scriptLifetimeViolation(
                                scopeLevel, tab.id, scopeStartUrl,
                            )
                            if (cause != null) {
                                stopGuard()
                                outcome = "Script stopped${progressNote()}: $cause."
                            }
                        }
                        is AsyncScriptRun.Poll.Done -> {
                            poll.progress?.let { lastProgress = it }
                            outcome = poll.value
                        }
                        is AsyncScriptRun.Poll.Failed -> {
                            poll.progress?.let { lastProgress = it }
                            stopGuard()
                            outcome = "The script failed: " +
                                poll.error.ifBlank { "unknown error in the page" }
                        }
                        AsyncScriptRun.Poll.Missing -> {
                            val cause = scriptLifetimeViolation(
                                scopeLevel, tab.id, scopeStartUrl,
                            )
                            val finishedAll = lastProgress?.let {
                                it.total > 0 && it.step >= it.total
                            } == true
                            if (cause != null && !finishedAll) {
                                stopGuard()
                                outcome = "Script stopped${progressNote()}: $cause."
                                break
                            }
                            missingPolls++
                            val navigated = tab.url != segmentStartUrl || tab.loading
                            if (!navigated && missingPolls < 10) {
                                // The navigation event may lag the slot
                                // loss by a beat; give it ~1.5s.
                                continue
                            }
                            // The document was replaced: wait (bounded
                            // by the same deadline) for the load to
                            // finish, then decide from the last step
                            // the script reported.
                            while (tab.loading &&
                                System.currentTimeMillis() < deadlineMs
                            ) {
                                delay(150)
                            }
                            if (System.currentTimeMillis() >= deadlineMs) {
                                outcome = timeoutText()
                                break
                            }
                            val progress = lastProgress
                            val newUrl = tab.url
                            when {
                                progress != null && progress.total > 0 &&
                                    progress.step >= progress.total -> {
                                    outcome = "Saved script finished all " +
                                        "${progress.total} step(s); the last " +
                                        "step opened " +
                                        "${SavedScriptRun.shortUrl(newUrl)}."
                                }
                                progress == null -> {
                                    outcome = "The script opened " +
                                        "${SavedScriptRun.shortUrl(newUrl)} " +
                                        "and the page load ended it, so its " +
                                        "result is unknown. Read the page " +
                                        "to see where it landed."
                                }
                                continuations >= MAX_SCRIPT_CONTINUATIONS -> {
                                    outcome = "Saved script stopped" +
                                        "${progressNote()}: it already " +
                                        "continued after " +
                                        "$MAX_SCRIPT_CONTINUATIONS page " +
                                        "loads, so the remaining steps " +
                                        "were not run."
                                }
                                !SavedScriptRun.canContinueAfterLoad(
                                    newUrl, segmentStartUrl,
                                    continuationSites, continuationAllSites,
                                    continuationIncludeSubdomains,
                                ) -> {
                                    outcome = "Saved script stopped" +
                                        "${progressNote()}: the page moved " +
                                        "to ${AddressInput.hostOf(newUrl)}, " +
                                        "outside the script's approved " +
                                        "scope, so the remaining steps " +
                                        "were not run."
                                }
                                else -> {
                                    val recheck = ScriptCheckpoint.check(
                                        code, originOf(newUrl),
                                    )
                                    if (recheck is CheckpointResult.Blocked) {
                                        outcome = "Saved script stopped" +
                                            "${progressNote()}: ${recheck.reason}"
                                    } else {
                                        continuations++
                                        resumeAt = progress.resumeAt
                                        segmentStartUrl = newUrl
                                        segmentDone = true
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (outcome == null || outcome == timeoutText()) stopGuard()
            outcome ?: timeoutText()
        } catch (e: TimeoutCancellationException) {
            val lockedWarning = withContext(NonCancellable) {
                stopGuard()
                finishLockedGuard(driver, lockedBefore, savedScriptId)
            }
            return timeoutText() + (lockedWarning?.let { "\n$it" } ?: "")
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                stopGuard()
                finishLockedGuard(driver, lockedBefore, savedScriptId)
            }
            throw e
        } catch (e: Exception) {
            stopGuard()
            val lockedWarning =
                finishLockedGuard(driver, lockedBefore, savedScriptId)
            return "Could not run the script: ${e.message ?: e.javaClass.simpleName}" +
                (lockedWarning?.let { "\n$it" } ?: "")
        }
        // The script may have triggered loading; settle before the
        // fresh snapshot the tool layer reads next.
        val settle = settleForRead(tab)
        auditLog.log(
            sessionId,
            "script_run",
            mapOf("result_chars" to text.length.toString(), "checkpoint" to "allowed"),
        )
        val lockedWarning = finishLockedGuard(driver, lockedBefore, savedScriptId)
        val base = if (settle != null && !settle.settled) {
            text + "\n[readiness: ${settle.reason}; page may still be changing]"
        } else text
        return base + (lockedWarning?.let { "\n$it" } ?: "")
    }

    suspend fun currentUrl(): String {
        val tab = agentTab() ?: return ""
        // Discarded/pending tabs answer from metadata; reading
        // the address must not resurrect a WebView.
        if (tab.discarded || tab.pendingRestoreUrl != null) return tab.url
        return runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
    }

    suspend fun currentTitle(): String {
        val tab = agentTab() ?: return ""
        if (tab.discarded || tab.pendingRestoreUrl != null) return tab.title
        return runCatching { driverFor(tab).currentTitle() }.getOrDefault(tab.title)
    }

    /**
     * Synchronous cached URL/title, for the tools wave's non-suspend
     * gateway calls ([com.example.byokchat.tools.BrowserSessionGateway.currentUrl]).
     * May be stale until the next scan (e.g. the user tapped a link in
     * the WebView while driving); the next scan refreshes it.
     */
    fun currentUrlNow(): String = agentTab()?.url ?: ""

    fun currentTitleNow(): String = agentTab()?.title ?: ""

    /** Ref entries of the latest agent snapshot. Empty when no AI tab of this chat is open. */
    fun currentRefs(): List<RefEntry> = agentTab()?.lastEntries ?: emptyList()

    /**
     * Resolve elements the user picked on the viewed tab to scan
     * refs (Duy, 21/12/2026), for Send elements. Only a viewed
     * AI-collab tab is scanned — the user's own or incognito tab is
     * never read for this; its picked identity still sends, with
     * refs unresolved. A fresh scan runs first so refs match the
     * page as picked.
     */
    suspend fun resolvePickedRefs(picked: List<PickedElement>): Map<String, Int> {
        val viewed = viewedTab() ?: return emptyMap()
        if (viewed.mode != TabMode.AI_COLLAB || agentTab()?.id != viewed.id) {
            return emptyMap()
        }
        val scanned = runCatching { scanEntries() }.getOrNull() ?: return emptyMap()
        return picked.mapNotNull { el ->
            ElementPickerText.resolveRef(el, scanned.allEntries)?.let { el.id to it }
        }.toMap()
    }

    // ---------- Task lifecycle / takeover ----------

    /**
     * Starts a task. The user's tabs are NEVER reset: the agent works
     * in an AI-collab tab (existing or newly opened) and user/incognito
     * tabs stay untouched and invisible; login state always survives.
     */
    suspend fun startTask(taskBrief: String) {
        // During a live takeover, only Hand back or a new explicit
        // user message (new Main run, handled in beginAgentRun)
        // returns driving rights to the agent.
        if (_ownership.value == BrowserOwnership.UserDriving && takeoverActive &&
            _taskBrief.value != null
        ) return
        takeoverActive = false
        taskGeneration++
        loginGate?.complete(LoginResolution.Skipped)
        loginGate = null
        passwordController.agentStopped()
        _loginManualTyping.value = false
        _pendingScriptApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
        _pendingScriptApproval.value = null
        _pendingSiteApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingSiteApproval.value = null
        _pendingSensitiveApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
        _pendingSensitiveApproval.value = null
        _pendingDownloadApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingDownloadApproval.value = null
        _pendingUserScriptApproval.value?.result?.complete(UserScriptApprovalOutcome.Cancelled)
        _pendingUserScriptApproval.value = null
        timerJob?.cancel()
        _takeoverExpired.value = false
        stepCounter = 0
        _stepIndex.value = 0
        onceApprovedHosts.clear()
        _noChangeRepeatCount.value = 0
        tabsMap.values.filter { it.mode == TabMode.AI_COLLAB }.forEach { tab ->
            tab.refMap.reset()
            tab.lastEntries = emptyList()
            tab.lastSnapshotText = null
            tab.lastDeliveredSnapshotText = null
            tab.lastActionKey = null
            tab.noChangeCount = 0
            tab.failureKey = null
            tab.failureCount = 0
        }
        sessionId = auditLog.startSession()
        _taskBrief.value = taskBrief
        _ownership.value = BrowserOwnership.AgentDriving
        appendNotice(browserGlance())
        ensureAgentTask()
        updateTabsFlow()
    }

    /**
     * THE run-end event (Duy, 12/12/2026): the runner reports every
     * run end here — normal, user stop, cap, timeout, error — and
     * the browser task closes: ownership Paused, brief cleared,
     * pending approvals refused, AI tabs handed to the user. A run
     * that never drove the browser (different runKey) changes
     * nothing. Media is never stopped by run end: stopping the
     * agent is not a request for silence.
     */
    fun endAgentRun(runKey: String?, kind: AgentRunEnd) {
        // A different run ending must not close another agent's task.
        if (runKey != null && browserOwnerRunKey != null && runKey != browserOwnerRunKey &&
            _taskBrief.value != null
        ) return
        if (runKey != null && lastAgentRunKey != null && runKey != lastAgentRunKey &&
            browserOwnerRunKey == null
        ) return
        if (_taskBrief.value == null && _ownership.value != BrowserOwnership.AgentDriving &&
            _ownership.value != BrowserOwnership.Stopped
        ) {
            // Nothing of this run's to close.
            if (runKey == lastAgentRunKey) lastAgentRunKey = null
            return
        }
        closeBrowserTask(kind)
    }

    private fun closeBrowserTask(kind: AgentRunEnd) {
        // Only a normal finish earns the brief green check; stop,
        // cap, timeout and error go straight back to idle.
        _lastTaskFinishedAt.value =
            if (kind == AgentRunEnd.NORMAL) System.currentTimeMillis() else null
        taskGeneration++
        loginGate?.complete(LoginResolution.Skipped)
        loginGate = null
        passwordController.agentStopped()
        _loginManualTyping.value = false
        _pendingScriptApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
        _pendingScriptApproval.value = null
        _pendingSiteApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingSiteApproval.value = null
        _pendingSensitiveApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
        _pendingSensitiveApproval.value = null
        _pendingDownloadApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingDownloadApproval.value = null
        _pendingUserScriptApproval.value?.result?.complete(UserScriptApprovalOutcome.Cancelled)
        _pendingUserScriptApproval.value = null
        // Agent stopped for any reason: takeover ends with the task.
        // There is no Hand back when nobody is working; the next
        // explicit user message gives driving rights to the agent.
        timerJob?.cancel()
        _takeoverExpired.value = false
        takeoverActive = false
        browserOwnerKey = null
        browserOwnerRunKey = null
        _taskBrief.value = null
        stepCounter = 0
        _stepIndex.value = 0
        onceApprovedHosts.clear()
        // Continuity (Duy, 13/12/2026): the chat KEEPS its AI tabs
        // across turns — same page next turn, not a fresh blank tab.
        // A tab closes only when the user closes it (or switches it
        // back to a user tab by hand). Refs are dropped so the next
        // turn re-reads the page instead of trusting stale refs.
        // Kept screenshot is NOT dropped at task end (Duy,
        // 20/12/2026): exactly one last image per session, replaced
        // only by a new screenshot, so zoom works next turn.
        drivers.values.forEach {
            runCatching { it.releaseVirtualScreen() }
        }
        val aiTabs = tabsMap.values.filter { it.mode == TabMode.AI_COLLAB }
        aiTabs.forEach { tab ->
            tab.refMap.reset()
            tab.lastEntries = emptyList()
        }
        if (aiTabs.isNotEmpty()) {
            updateTabsFlow()
            persistSession()
        }
        _ownership.value = BrowserOwnership.Paused
        updateTabsFlow()
        // Media is never paused here: stopping the agent ends the
        // task only (Duy, 16/12/2026). Playback keeps its own
        // intent — explicit user media pause, background service
        // and park state are untouched by run end.
        auditLog.log(sessionId, "task_end", mapOf("kind" to kind.name))
        agentTab()?.let { captureStateForPersistence(it, force = true) }
        scheduleDiscardPass()
    }

    /**
     * The user takes control (brief §7): the agent freezes mid-run —
     * the current step index and URL are recorded so hand-back resumes
     * there — and the 10:00 countdown starts. No-op when already
     * driving or stopped.
     */
    fun takeOver() {
        if (_taskBrief.value == null || _ownership.value == BrowserOwnership.UserDriving ||
            _ownership.value == BrowserOwnership.Stopped
        ) return
        pausedStepIndex = stepCounter
        pausedUrl = agentTab()?.url ?: ""
        pausedTitle = agentTab()?.title ?: ""
        takeoverActive = true
        _takeoverSecondsRemaining.value = TAKEOVER_SECONDS
        _takeoverExpired.value = false
        _ownership.value = BrowserOwnership.UserDriving
        updateTabsFlow()
        auditLog.log(sessionId, "takeover", mapOf("step" to pausedStepIndex.toString()))
        timerJob?.cancel()
        if (autoTickTimer) {
            timerJob = scope.launch {
                while (true) {
                    delay(1000)
                    tickTimerOnce()
                    if (_ownership.value != BrowserOwnership.UserDriving) break
                }
            }
        }
    }

    /**
     * One second of the takeover countdown. Called by the ticker job;
     * tests call it directly ([autoTickTimer] false). On expiry the
     * state goes to Paused with [takeoverExpired] set — the agent does
     * NOT auto-resume into a stale page (brief §7).
     */
    fun tickTimerOnce() {
        synchronized(timerLock) {
            if (_ownership.value != BrowserOwnership.UserDriving) return
            val remaining = (_takeoverSecondsRemaining.value - 1).coerceAtLeast(0)
            _takeoverSecondsRemaining.value = remaining
            if (remaining <= 0) {
                timerJob?.cancel()
                _takeoverExpired.value = true
                _ownership.value = BrowserOwnership.Paused
                auditLog.log(sessionId, "takeover_timed_out", emptyMap())
            }
        }
    }

    /**
     * The user hands back (brief §7): re-observe with a fresh snapshot
     * + URL, compare with the page at takeover, then resume the agent
     * from [HandbackState.resumedStepIndex] — never from step 1.
     * Handing back after a takeover timeout also resumes (the timeout
     * only blocks AUTO-resume; an explicit hand-back is the user
     * choosing to resume).
     */
    suspend fun handBack(): HandbackState {
        val beforeUrl = pausedUrl
        val beforeTitle = pausedTitle
        val wasDriving = _taskBrief.value != null && takeoverActive &&
            (_ownership.value == BrowserOwnership.UserDriving ||
                (_ownership.value == BrowserOwnership.Paused && _takeoverExpired.value))
        if (!wasDriving) {
            val snap = runCatching { scanCurrentTab(null) }.getOrNull()
            return HandbackState(
                urlBefore = beforeUrl,
                urlAfter = snap?.url ?: "",
                titleBefore = beforeTitle,
                titleAfter = snap?.title ?: "",
                samePage = sameUrl(snap?.url ?: "", beforeUrl),
                loginDetected = snap?.snapshotText?.contains("[locked]") == true,
                resumedStepIndex = stepCounter,
                summary = "No live agent task is waiting, so there is nothing to hand back.",
            )
        }
        timerJob?.cancel()
        _takeoverExpired.value = false
        takeoverActive = false
        // Resume on the agent tab without switching the viewed tab.
        agentTab()?.let { setAgentTab(it) }
        _ownership.value = BrowserOwnership.CheckingChanges
        val snap = scanCurrentTab(null)
        val same = sameUrl(snap.url, beforeUrl)
        val loginDetected = snap.snapshotText.contains("[locked]")
        val summary = buildString {
            if (same) {
                append("Same page as before")
                if (beforeTitle.isNotBlank()) append(" (\"$beforeTitle\")")
                append(".")
            } else {
                append("The page changed from ${beforeUrl.ifBlank { "(blank)" }} to ${snap.url.ifBlank { "(blank)" }}.")
            }
            if (loginDetected) append(" A sign-in form is showing.")
        }
        // Handing back while a task runs resumes the agent;
        // handing back after the run already ended returns to idle
        // (Paused) instead of AgentDriving with no task — that
        // would touch-lock the page with nobody working.
        _ownership.value = BrowserOwnership.AgentDriving
        updateTabsFlow()
        auditLog.log(sessionId, "handback", mapOf("same_page" to same.toString(), "step" to pausedStepIndex.toString()))
        return HandbackState(
            urlBefore = beforeUrl,
            urlAfter = snap.url,
            titleBefore = beforeTitle,
            titleAfter = snap.title,
            samePage = same,
            loginDetected = loginDetected,
            resumedStepIndex = pausedStepIndex,
            summary = summary.toString(),
        )
    }

    /** Terminates the task (brief §7: Stop ≠ Take over): unblocks any waiting approval/login, clears per-task state, keeps the page visible. */
    /**
     * Stop in the browser screen: ends this run's browser task
     * (Paused, brief cleared, approvals refused, media untouched),
     * tells the runner to stop the driving agent run, and blocks
     * only THIS run from retrying — later tasks start clean.
     */
    fun stop() {
        takeoverActive = false
        val runKey = lastAgentRunKey
        stoppedForRunKey = runKey ?: ""
        closeBrowserTask(AgentRunEnd.USER_STOP)
        _noChangeRepeatCount.value = 0
        tabsMap.values.forEach { tab ->
            tab.lastSnapshotText = null
            tab.lastDeliveredSnapshotText = null
            tab.lastActionKey = null
            tab.noChangeCount = 0
            tab.failureKey = null
            tab.failureCount = 0
        }
        auditLog.log(sessionId, "task_stopped", emptyMap())
        onUserStopBrowser?.invoke(runKey)
    }
}
