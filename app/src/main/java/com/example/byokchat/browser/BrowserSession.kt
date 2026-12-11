package com.example.byokchat.browser

import android.content.Context
import android.webkit.WebView
import com.example.byokchat.data.BrowserLogin
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.data.isLookalikeHost
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.tools.RefMap
import com.example.byokchat.tools.ScriptCheckpoint
import com.example.byokchat.tools.SnapshotBuilder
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.UUID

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
 *     [CompletableDeferred] gate and emits a [LoginNeededEvent] for the
 *     UI wave's login sheet.
 *  2. The NEXT tool call that would act on the page ([click], [fill],
 *     [select], [key], [scroll], [navigate], [runScriptApproved])
 *     calls [awaitLoginGateIfNeeded] first and SUSPENDS on the gate.
 *     Read-only calls ([readPage], [find], [getText], [screenshot])
 *     are not gated — observing the page is harmless.
 *  3. The UI resolves the gate via [fillLoginFromVault] (harness fill,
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

/** How long an approval dialog may wait for the user before answering "no" (brief §4/§5.5). */
const val APPROVAL_TIMEOUT_MS = 10 * 60 * 1000L

/** Per-action timeout for page actions and script runs (brief §2/§6: script 30s, load 30s). */
const val ACTION_TIMEOUT_MS = 30_000L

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
data class TabInfo(val id: String, val url: String, val title: String, val isActive: Boolean)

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
) {
    val ok: Boolean get() = error == null
}

/** A script-approval dialog waiting for the user (brief §4). The UI resolves it via [BrowserSession.resolveScriptApproval]. */
data class ScriptApprovalRequest(
    val explanation: String,
    val verdictClean: Boolean,
    val reason: String?,
    val code: String,
    val result: CompletableDeferred<Boolean> = CompletableDeferred(),
)

/** A new-site approval dialog waiting for the user (brief §5 layer 5). The UI resolves it via [BrowserSession.resolveSiteApproval]. */
data class SiteApprovalRequest(
    val host: String,
    val isLookalike: Boolean,
    val result: CompletableDeferred<SiteApproval> = CompletableDeferred(),
)

/** A login pause waiting for the user (brief §5): what the login sheet shows. The password itself is never here — only the masked account name. */
data class LoginNeededEvent(
    val host: String,
    /** e.g. `a***@gmail.com`, null when no account is saved for this host. */
    val maskedUsername: String?,
    val hasVaultLogin: Boolean,
    val isLookalike: Boolean,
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
private class TabState(val id: String) {
    var url: String = ""
    var title: String = ""
    val refMap = RefMap()
    var lastEntries: List<RefEntry> = emptyList()
    var lastSnapshotText: String? = null
    var lastActionKey: Pair<String, Int?>? = null
    var noChangeCount: Int = 0
}

private class BrowserActionError(message: String) : Exception(message)

class BrowserSession(
    private val vault: BrowserVault,
    private val auditLog: BrowserAuditLog,
    private val hostPolicy: BrowserHostPolicy,
    /** One driver per tab, created lazily. The app passes `{ WebViewDriver(context) }`; tests pass a fake. */
    private val driverFactory: () -> BrowserDriver,
    /** Scope for the takeover countdown. Tests pass their own scope and set [autoTickTimer] false. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** When false the countdown only moves via [tickTimerOnce] (tests). True on the device. */
    private val autoTickTimer: Boolean = true,
    /** Approval-dialog timeout (10 minutes on the device; tests pass a short value). */
    private val approvalTimeoutMs: Long = APPROVAL_TIMEOUT_MS,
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
    )

    private var sessionId: String = auditLog.startSession()

    /** The audit log's current session id (one file per browser task); read live — it changes per task. */
    val auditSessionId: String get() = sessionId

    private val _ownership = MutableStateFlow(BrowserOwnership.Paused)
    val ownership: StateFlow<BrowserOwnership> = _ownership.asStateFlow()

    private val _tabs = MutableStateFlow<List<TabInfo>>(emptyList())
    val tabs: StateFlow<List<TabInfo>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    private val _currentSnapshot = MutableStateFlow<BrowserSnapshot?>(null)
    val currentSnapshot: StateFlow<BrowserSnapshot?> = _currentSnapshot.asStateFlow()

    private val _taskBrief = MutableStateFlow<String?>(null)
    val taskBrief: StateFlow<String?> = _taskBrief.asStateFlow()

    private val _stepIndex = MutableStateFlow(0)
    val stepIndex: StateFlow<Int> = _stepIndex.asStateFlow()

    private val _noChangeRepeatCount = MutableStateFlow(0)
    val noChangeRepeatCount: StateFlow<Int> = _noChangeRepeatCount.asStateFlow()

    private val _takeoverSecondsRemaining = MutableStateFlow(TAKEOVER_SECONDS)
    val takeoverSecondsRemaining: StateFlow<Int> = _takeoverSecondsRemaining.asStateFlow()

    private val _takeoverExpired = MutableStateFlow(false)
    val takeoverExpired: StateFlow<Boolean> = _takeoverExpired.asStateFlow()

    private val _loginNeeded = MutableStateFlow<LoginNeededEvent?>(null)
    val loginNeeded: StateFlow<LoginNeededEvent?> = _loginNeeded.asStateFlow()

    private val _pendingScriptApproval = MutableStateFlow<ScriptApprovalRequest?>(null)
    val pendingScriptApproval: StateFlow<ScriptApprovalRequest?> = _pendingScriptApproval.asStateFlow()

    private val _pendingSiteApproval = MutableStateFlow<SiteApprovalRequest?>(null)
    val pendingSiteApproval: StateFlow<SiteApprovalRequest?> = _pendingSiteApproval.asStateFlow()

    private val _selectedTextForAi = MutableStateFlow<String?>(null)
    /**
     * Text the user picked with "Send to AI" in the page's own
     * text-selection toolbar (brief §7). UI-owned: the browser screen
     * consumes it into the same brief popup the element picker uses.
     * No model involvement, no checkpoint, no audit entry.
     */
    val selectedTextForAi: StateFlow<String?> = _selectedTextForAi.asStateFlow()

    private val tabsMap = linkedMapOf<String, TabState>()
    private val drivers = mutableMapOf<String, BrowserDriver>()
    private var activeTabIdInternal: String? = null

    private var stepCounter = 0
    private var pausedStepIndex = 0
    private var pausedUrl = ""
    private var pausedTitle = ""
    private var timerJob: Job? = null
    private val timerLock = Any()

    /** Hosts the user approved for this task only (ApprovedOnce) — cleared per task (brief §5 layer 5). */
    private val onceApprovedHosts = mutableSetOf<String>()

    /** The login gate (see the class doc): null when no login pause is waiting. */
    private var loginGate: CompletableDeferred<LoginResolution>? = null

    /** host|url pairs the user already dealt with on this page — no second gate for the same form. */
    private val loginResolvedKeys = mutableSetOf<String>()

    init {
        val tab = TabState(newTabId())
        tabsMap[tab.id] = tab
        activeTabIdInternal = tab.id
        updateTabsFlow()
    }

    // ---------- Tabs / drivers ----------

    private fun newTabId(): String = UUID.randomUUID().toString().take(8)

    private fun activeTab(): TabState? = activeTabIdInternal?.let { tabsMap[it] }

    private fun driverFor(tab: TabState): BrowserDriver =
        drivers.getOrPut(tab.id) { driverFactory() }.also { driver ->
            // The text-selection toolbar lives on the real WebView: its
            // "Send to AI" taps surface here for the UI to pick up.
            if (driver is WebViewDriver) {
                driver.onSendSelectedText = { text ->
                    if (text.isNotBlank()) _selectedTextForAi.value = text
                }
            }
        }

    private fun updateTabsFlow() {
        _tabs.value = tabsMap.values.map { TabInfo(it.id, it.url, it.title, it.id == activeTabIdInternal) }
        _activeTabId.value = activeTabIdInternal
    }

    /** The active tab's WebView for the UI wave to show with AndroidView, or null before first use / with a non-WebView driver (tests). */
    suspend fun activeWebView(): WebView? {
        val tab = activeTab() ?: return null
        val driver = driverFor(tab)
        return if (driver is WebViewDriver) driver.ensureCreated() else null
    }

    /**
     * UI-only JS evaluation (browser UI wave, brief §7 element picking):
     * runs the UI's own overlay JS in the active tab and returns the
     * unquoted result. No checkpoint, no audit entry, no model
     * involvement — the UI's selection overlay only, never model code.
     * Returns "null" when there is no tab or the run fails.
     */
    suspend fun evaluateForUi(js: String): String {
        val tab = activeTab() ?: return "null"
        return runCatching { unquoteJsResult(driverFor(tab).evaluateJs(js)) }.getOrDefault("null")
    }

    /** Clears [selectedTextForAi] after the UI has opened the brief popup for it. */
    fun consumeSelectedTextForAi() {
        _selectedTextForAi.value = null
    }

    // ---------- Snapshots ----------

    private fun blankSnapshot(): BrowserSnapshot =
        BrowserSnapshot("", "", "", false, null, tabs.value)

    private fun errorSnapshot(error: String, changed: Boolean = false): BrowserSnapshot {
        val tab = activeTab()
        return BrowserSnapshot(tab?.url ?: "", tab?.title ?: "", "", changed, error, tabs.value)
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

    /**
     * Scans the active tab and returns the fresh snapshot. Updates the
     * per-tab ref map, `changed`, and the login detector. Returns null
     * when the page could not be read at all.
     */
    private suspend fun scanEntries(): Triple<String, String, List<RefEntry>>? {
        val tab = activeTab() ?: return null
        val driver = driverFor(tab)
        val page = try {
            driver.scanPage()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        val url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
        val title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
        tab.url = url
        tab.title = title
        val entries = tab.refMap.snapshot(page.elements)
        tab.lastEntries = entries
        return Triple(url, title, entries)
    }

    private suspend fun scanCurrentTab(actionKey: Pair<String, Int?>?): BrowserSnapshot {
        val scanned = scanEntries() ?: return errorSnapshot("Could not read the page.")
        val (url, title, entries) = scanned
        val tab = activeTab() ?: return errorSnapshot("No tab is open.")
        val text = SnapshotBuilder.build(url, title, entries)
        val changed = computeChanged(tab, actionKey, text)
        val snap = BrowserSnapshot(url, title, text, changed, null, tabs.value)
        _currentSnapshot.value = snap
        updateTabsFlow()
        detectLogin(entries, url)
        return snap
    }

    /**
     * Same (action, ref) + identical snapshot text → `changed = false`
     * and the no-change counter grows (brief §6). Any other action, or
     * any text change, resets the counter.
     */
    private fun computeChanged(tab: TabState, actionKey: Pair<String, Int?>?, text: String): Boolean {
        val sameText = tab.lastSnapshotText == text
        val changed = if (actionKey != null) {
            if (tab.lastActionKey == actionKey && sameText) {
                tab.noChangeCount++
                _noChangeRepeatCount.value = tab.noChangeCount
                false
            } else {
                tab.noChangeCount = 0
                _noChangeRepeatCount.value = 0
                !sameText
            }
        } else {
            !sameText
        }
        tab.lastActionKey = actionKey ?: tab.lastActionKey
        tab.lastSnapshotText = text
        return changed
    }

    // ---------- Login detection + gate ----------

    /**
     * Runs on every scan (brief §5 login flow). A password/OTP/payment
     * field on the page:
     * - on a previously-approved host with a saved login, and while the
     *   agent loop is running → harness-only auto-fill (never through
     *   model code), then return without pausing;
     * - otherwise → emit a [LoginNeededEvent] for the login sheet, and
     *   (only while the agent loop is running) create the [loginGate]
     *   that the next acting tool call suspends on.
     * When the login field is gone, a pending gate completes as Skipped
     * — the loop must never wait on a form that no longer exists.
     */
    private suspend fun detectLogin(entries: List<RefEntry>, url: String) {
        val locked = entries.firstOrNull { it.element.isLocked || it.element.isPassword }
        if (locked == null) {
            if (loginGate != null) {
                loginGate?.complete(LoginResolution.Skipped)
                loginGate = null
            }
            if (_loginNeeded.value != null) _loginNeeded.value = null
            return
        }
        val host = hostOf(url)
        if (host.isBlank()) return
        val key = "$host|$url"
        if (key in loginResolvedKeys) return
        val login = vault.getLogin(host)
        val lookalike = isLookalikeHost(host, hostPolicy.approvedHosts())
        val masked = login?.username?.let { maskUsername(it) }
        val agentRunning = _ownership.value == BrowserOwnership.AgentDriving && _taskBrief.value != null
        if (agentRunning && hostPolicy.isApproved(host) && login != null) {
            if (fillLoginHarness(login, entries)) {
                loginResolvedKeys += key
                auditLog.log(sessionId, "vault_fill", mapOf("host" to host, "username" to (masked ?: "***")))
                return
            }
            // Fill failed (form changed under us) — fall through to asking the user.
        }
        if (_loginNeeded.value?.host != host) {
            _loginNeeded.value = LoginNeededEvent(host, masked, login != null, lookalike)
        }
        if (agentRunning && loginGate == null) {
            loginGate = CompletableDeferred()
        }
    }

    /**
     * Harness-only fill of the username + password fields (brief §5
     * vault fill note): plain `evaluateJavascript` assignment through
     * the driver, NEVER through model code. The values are passed only
     * to the driver and never logged. Returns false when the form is
     * not as expected (caller falls back to asking the user).
     */
    private suspend fun fillLoginHarness(login: BrowserLogin, entries: List<RefEntry>): Boolean {
        val tab = activeTab() ?: return false
        val driver = driverFor(tab)
        val passwordEl = entries.firstOrNull {
            it.element.isPassword || (it.element.isLocked && it.element.sensitiveKind == "password")
        } ?: return false
        val usernameEl = entries.firstOrNull { !it.element.isLocked && it.element.role == "textbox" }
        return try {
            if (usernameEl != null) driver.fillField(usernameEl.element.selector, login.username)
            driver.fillField(passwordEl.element.selector, login.password)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** Suspends the calling tool call until the login pause is resolved (see the class doc). */
    private suspend fun awaitLoginGateIfNeeded() {
        val gate = loginGate ?: return
        if (!gate.isCompleted) gate.await()
    }

    private fun completeLoginGate(resolution: LoginResolution, url: String? = null) {
        loginGate?.complete(resolution)
        loginGate = null
        if (url != null) loginResolvedKeys += "${hostOf(url)}|$url"
        _loginNeeded.value = null
    }

    /** Fills the saved login for the host in [loginNeeded] (harness-only) and resumes the loop with a fresh snapshot. */
    suspend fun fillLoginFromVault(): BrowserSnapshot {
        val event = _loginNeeded.value ?: return _currentSnapshot.value ?: blankSnapshot()
        val login = vault.getLogin(event.host)
            ?: return errorSnapshot("No saved login for ${event.host}.")
        val tab = activeTab() ?: return errorSnapshot("No tab is open.")
        if (!fillLoginHarness(login, tab.lastEntries)) {
            return errorSnapshot("Could not fill the sign-in form on this page.")
        }
        auditLog.log(sessionId, "vault_fill", mapOf("host" to event.host, "username" to maskUsername(login.username)))
        completeLoginGate(LoginResolution.Filled, tab.url)
        return scanCurrentTab(null)
    }

    /** Resolves the login pause: Filled (user filled it another way), Manual (user typed it in the page), or Skipped (continue without signing in). */
    suspend fun resolveLogin(resolution: LoginResolution): BrowserSnapshot {
        val url = activeTab()?.url
        completeLoginGate(resolution, url)
        auditLog.log(sessionId, "login_resolved", mapOf("resolution" to resolution.name))
        return scanCurrentTab(null)
    }

    /** Saves a login the user typed (login sheet "save" choice). The password is stored encrypted, never logged. */
    fun saveLogin(host: String, username: String, password: String) {
        vault.saveLogin(host, username, password)
    }

    // ---------- Approvals (suspend-until-UI) ----------

    /**
     * Asks the user to approve a script (brief §4). Suspends until the
     * UI wave answers via [resolveScriptApproval], or 10 minutes pass
     * (then false). A flagged verdict (`verdictClean = false`) is still
     * shown — the dialog shows it blocked with only Skip — so the
     * caller must present the request either way; the Run button is the
     * UI's to disable.
     */
    suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
    ): Boolean {
        _pendingScriptApproval.value?.let { pending ->
            return withTimeoutOrNull(approvalTimeoutMs) { pending.result.await() } ?: false
        }
        val req = ScriptApprovalRequest(explanation, verdictClean, reason, code)
        _pendingScriptApproval.value = req
        auditLog.log(sessionId, "script_approval_requested", mapOf("clean" to verdictClean.toString()))
        val approved = try {
            withTimeoutOrNull(approvalTimeoutMs) { req.result.await() }
        } finally {
            if (_pendingScriptApproval.value == req) _pendingScriptApproval.value = null
        }
        auditLog.log(sessionId, "script_approval_answered", mapOf("approved" to (approved == true).toString()))
        return approved == true
    }

    /** The UI wave's answer to [pendingScriptApproval]: true = Run, false = Skip. No-op when nothing is pending. */
    fun resolveScriptApproval(approved: Boolean) {
        _pendingScriptApproval.value?.result?.complete(approved)
    }

    /**
     * Asks the user to approve AI driving on a new site (brief §5 layer
     * 5). Suspends until the UI answers via [resolveSiteApproval], or
     * 10 minutes pass (then Denied). ApprovedAlways is persisted to the
     * allowlist here; ApprovedOnce is kept for this task only.
     */
    suspend fun requestSiteApproval(host: String): SiteApproval {
        val norm = normalizeBrowserHost(host)
        _pendingSiteApproval.value?.let { pending ->
            if (pending.host == norm) {
                val reused = withTimeoutOrNull(approvalTimeoutMs) { pending.result.await() }
                    ?: SiteApproval.Denied
                applySiteDecision(norm, reused)
                return reused
            }
        }
        val req = SiteApprovalRequest(norm, isLookalikeHost(norm, hostPolicy.approvedHosts()))
        // A pending request for a different host must not leave its waiter hanging: answer it Denied first.
        _pendingSiteApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingSiteApproval.value = req
        val decision = try {
            withTimeoutOrNull(approvalTimeoutMs) { req.result.await() }
        } finally {
            if (_pendingSiteApproval.value == req) _pendingSiteApproval.value = null
        } ?: SiteApproval.Denied
        applySiteDecision(norm, decision)
        auditLog.log(sessionId, "site_approval_answered", mapOf("host" to norm, "decision" to decision.name))
        return decision
    }

    /** Applies a site decision (idempotent, so a reusing caller and the creator cannot double-apply it wrongly). */
    private fun applySiteDecision(host: String, decision: SiteApproval) {
        when (decision) {
            SiteApproval.ApprovedAlways -> hostPolicy.setApproved(host, true)
            SiteApproval.ApprovedOnce -> onceApprovedHosts += host
            SiteApproval.Denied -> Unit
        }
    }

    /** The UI wave's answer to [pendingSiteApproval]. No-op when nothing is pending. */
    fun resolveSiteApproval(decision: SiteApproval) {
        _pendingSiteApproval.value?.result?.complete(decision)
    }

    // ---------- Page actions ----------

    /** Why an acting tool call must refuse right now, or null when the agent may act. */
    private fun agentBlockedReason(): String? = when (_ownership.value) {
        BrowserOwnership.Stopped -> "The browsing task has stopped."
        BrowserOwnership.UserDriving -> "The user is driving the browser right now. Wait until they hand back."
        BrowserOwnership.CheckingChanges -> "Checking what changed on the page — try again in a moment."
        else -> null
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
        block: suspend (TabState) -> Unit,
    ): BrowserSnapshot {
        agentBlockedReason()?.let { return errorSnapshot(it) }
        awaitLoginGateIfNeeded()
        val tab = activeTab() ?: return errorSnapshot("No tab is open.")
        try {
            withTimeout(ACTION_TIMEOUT_MS) { block(tab) }
        } catch (e: TimeoutCancellationException) {
            return errorSnapshot("Timed out after 30 seconds while trying to $action.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return errorSnapshot(e.message ?: "Could not $action.")
        }
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, action, auditDetail())
        return scanCurrentTab(action to ref)
    }

    private fun resolveRef(tab: TabState, ref: Int): RefEntry =
        tab.refMap.resolve(ref)?.let { RefEntry(ref, it) }
            ?: throw BrowserActionError(
                "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
            )

    private fun lockedRefError(): BrowserActionError =
        BrowserActionError(
            "That field is locked (password, one-time code or payment). The agent cannot use it — ask the user to type it.",
        )

    suspend fun navigate(url: String, agentDriven: Boolean = true): BrowserSnapshot {
        val raw = url.trim()
        if (raw.isEmpty()) return errorSnapshot("Give a web address to open.")
        if (_ownership.value == BrowserOwnership.Stopped) {
            // Stop ends the agent's task, not the browser: the user can
            // still browse manually afterwards (ownership becomes
            // UserDriving). The agent itself stays stopped.
            if (agentDriven) return errorSnapshot("The browsing task has stopped.")
            _ownership.value = BrowserOwnership.UserDriving
        }
        if (agentDriven) {
            agentBlockedReason()?.let { return errorSnapshot(it) }
            awaitLoginGateIfNeeded()
        }
        val tab = activeTab() ?: return errorSnapshot("No tab is open.")
        val driver = driverFor(tab)
        if (raw.equals("back", ignoreCase = true)) {
            if (!driverCanGoBack(driver)) return errorSnapshot("Nothing to go back to.")
            return afterHistoryMove(tab, driver, "back")
        }
        if (raw.equals("forward", ignoreCase = true)) {
            if (!driverCanGoForward(driver)) return errorSnapshot("Nothing to go forward to.")
            return afterHistoryMove(tab, driver, "forward")
        }
        val full = if (raw.contains("://")) raw else "https://$raw"
        val uri = try {
            URI(full)
        } catch (e: Exception) {
            return errorSnapshot("That web address does not look valid: $raw")
        }
        if (uri.scheme?.lowercase() != "https") {
            return errorSnapshot("Only secure (https) addresses can be opened.")
        }
        val host = normalizeBrowserHost(uri.host ?: "")
        if (host.isBlank()) return errorSnapshot("That web address does not look valid: $raw")
        if (agentDriven && !hostPolicy.isApproved(host) && host !in onceApprovedHosts) {
            when (requestSiteApproval(host)) {
                SiteApproval.Denied -> return errorSnapshot("The user did not approve browsing $host.")
                SiteApproval.ApprovedAlways, SiteApproval.ApprovedOnce -> Unit
            }
        }
        tab.refMap.reset()
        tab.lastSnapshotText = null
        tab.lastActionKey = null
        tab.noChangeCount = 0
        _noChangeRepeatCount.value = 0
        loginResolvedKeys.clear()
        val result = try {
            withTimeout(ACTION_TIMEOUT_MS) { driver.loadUrl(full) }
        } catch (e: TimeoutCancellationException) {
            LoadResult(full, "", false, "Timed out after 30 seconds while loading $full.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoadResult(full, "", false, "Could not load the page: ${e.message ?: e.javaClass.simpleName}")
        }
        if (!result.ok) {
            return errorSnapshot(result.error ?: "Could not load the page.")
        }
        tab.url = result.url
        tab.title = result.title
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, "navigate", mapOf("url" to urlWithoutQuery(full), "host" to host))
        return scanCurrentTab("navigate" to null)
    }

    private suspend fun driverCanGoBack(driver: BrowserDriver): Boolean =
        runCatching { driver.canGoBack() }.getOrDefault(false)

    private suspend fun driverCanGoForward(driver: BrowserDriver): Boolean =
        runCatching { driver.canGoForward() }.getOrDefault(false)

    private suspend fun afterHistoryMove(tab: TabState, driver: BrowserDriver, action: String): BrowserSnapshot {
        tab.refMap.reset()
        tab.lastSnapshotText = null
        tab.lastActionKey = null
        tab.noChangeCount = 0
        _noChangeRepeatCount.value = 0
        try {
            withTimeout(ACTION_TIMEOUT_MS) {
                if (action == "back") driver.goBack() else driver.goForward()
            }
        } catch (e: TimeoutCancellationException) {
            return errorSnapshot("Timed out after 30 seconds while going $action.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return errorSnapshot("Could not go $action: ${e.message ?: e.javaClass.simpleName}")
        }
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, action, emptyMap())
        return scanCurrentTab("navigate" to null)
    }

    /** Fresh full snapshot of the current page (read-only: never gated by the login pause). */
    suspend fun readPage(): BrowserSnapshot {
        if (_ownership.value == BrowserOwnership.Stopped) {
            return errorSnapshot("The browsing task has stopped.")
        }
        return scanCurrentTab(null)
    }

    /** Elements whose label matches the query (read-only). */
    suspend fun find(query: String): BrowserSnapshot {
        if (_ownership.value == BrowserOwnership.Stopped) {
            return errorSnapshot("The browsing task has stopped.")
        }
        val scanned = scanEntries() ?: return errorSnapshot("Could not read the page.")
        val (url, title, entries) = scanned
        val matches = entries.filter { it.element.label.contains(query, ignoreCase = true) }
        val text = if (matches.isEmpty()) {
            "No matches for \"$query\" on this page."
        } else {
            SnapshotBuilder.build(url, title, matches)
        }
        return BrowserSnapshot(url, title, text, false, null, tabs.value)
    }

    /** Plain text of the whole page, or of one element (read-only, no refs). */
    suspend fun getText(ref: Int?): BrowserSnapshot {
        if (_ownership.value == BrowserOwnership.Stopped) {
            return errorSnapshot("The browsing task has stopped.")
        }
        val tab = activeTab() ?: return errorSnapshot("No tab is open.")
        val driver = driverFor(tab)
        if (ref == null) {
            val text = try {
                driver.getPageText()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return errorSnapshot("Could not read the page text: ${e.message ?: e.javaClass.simpleName}")
            }
            return BrowserSnapshot(tab.url, tab.title, text, false, null, tabs.value)
        }
        val scanned = scanEntries() ?: return errorSnapshot("Could not read the page.")
        val entry = scanned.third.firstOrNull { it.ref == ref }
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
        return BrowserSnapshot(tab.url, tab.title, text, false, null, tabs.value)
    }

    suspend fun click(ref: Int): BrowserSnapshot {
        var label = ""
        return act("click", ref, auditDetail = { mapOf("ref" to ref.toString(), "label" to label) }) { tab ->
            val entry = resolveRef(tab, ref)
            if (entry.element.isLocked) throw lockedRefError()
            label = entry.element.label
            driverFor(tab).clickElement(entry.element.selector)
        }
    }

    /** Fills a field by ref. NEVER a password/OTP/payment field — hard block with a readable error (brief §2/§5). */
    suspend fun fill(ref: Int, text: String): BrowserSnapshot {
        var label = ""
        return act("fill", ref, auditDetail = { mapOf("ref" to ref.toString(), "label" to label) }) { tab ->
            val entry = resolveRef(tab, ref)
            if (entry.element.isLocked) throw lockedRefError()
            label = entry.element.label
            // The filled TEXT is deliberately not in the audit detail (or
            // anywhere else): a field's content is never logged.
            driverFor(tab).fillField(entry.element.selector, text)
        }
    }

    suspend fun select(ref: Int, values: List<String>): BrowserSnapshot {
        var label = ""
        return act("select", ref, auditDetail = { mapOf("ref" to ref.toString(), "label" to label) }) { tab ->
            val entry = resolveRef(tab, ref)
            if (entry.element.isLocked) throw lockedRefError()
            label = entry.element.label
            driverFor(tab).selectOptions(entry.element.selector, values)
        }
    }

    suspend fun scroll(direction: String, amount: Int = 600): BrowserSnapshot {
        val dir = direction.lowercase()
        if (dir !in setOf("up", "down", "left", "right")) {
            return errorSnapshot("Scroll direction must be up, down, left or right.")
        }
        return act("scroll", null, auditDetail = { mapOf("direction" to dir, "amount" to amount.toString()) }) { tab ->
            driverFor(tab).scroll(dir, amount)
        }
    }

    suspend fun key(keys: String): BrowserSnapshot =
        act("key", null, auditDetail = { mapOf("keys" to keys) }) { tab ->
            driverFor(tab).pressKeys(keys)
        }

    /** Waits up to 30 seconds, then returns a fresh snapshot. */
    suspend fun wait(seconds: Int): BrowserSnapshot {
        agentBlockedReason()?.let { return errorSnapshot(it) }
        awaitLoginGateIfNeeded()
        val secs = seconds.coerceIn(0, 30)
        if (secs > 0) delay(secs * 1000L)
        stepCounter++
        _stepIndex.value = stepCounter
        auditLog.log(sessionId, "wait", mapOf("seconds" to secs.toString()))
        return scanCurrentTab("wait" to null)
    }

    /** Page screenshot (PNG bytes), or null when it could not be taken. Read-only. */
    suspend fun screenshot(): ByteArray? {
        if (_ownership.value == BrowserOwnership.Stopped) return null
        val tab = activeTab() ?: return null
        return runCatching { driverFor(tab).screenshot() }.getOrNull()
    }

    suspend fun newTab(url: String? = null): BrowserSnapshot {
        agentBlockedReason()?.let { return errorSnapshot(it) }
        val tab = TabState(newTabId())
        tabsMap[tab.id] = tab
        activeTabIdInternal = tab.id
        updateTabsFlow()
        auditLog.log(sessionId, "new_tab", emptyMap())
        if (url.isNullOrBlank()) return BrowserSnapshot("", "", "", false, null, tabs.value)
        return navigate(url)
    }

    suspend fun listTabs(): BrowserSnapshot {
        if (_ownership.value == BrowserOwnership.Stopped) {
            return errorSnapshot("The browsing task has stopped.")
        }
        return scanCurrentTab(null)
    }

    suspend fun switchTab(id: String): BrowserSnapshot {
        val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
        activeTabIdInternal = tab.id
        updateTabsFlow()
        auditLog.log(sessionId, "switch_tab", mapOf("tab" to id))
        return scanCurrentTab(null)
    }

    suspend fun closeTab(id: String): BrowserSnapshot {
        val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
        val wasActive = id == activeTabIdInternal
        if (wasActive && tabsMap.size == 1) {
            // Last tab: its WebView may be on screen, so it is NEVER
            // destroyed — blank it and reset its tracking instead.
            tab.refMap.reset()
            tab.lastEntries = emptyList()
            tab.lastSnapshotText = null
            tab.lastActionKey = null
            tab.noChangeCount = 0
            _noChangeRepeatCount.value = 0
            runCatching { driverFor(tab).loadBlank() }
            tab.url = ""
            tab.title = ""
            updateTabsFlow()
            return BrowserSnapshot("", "", "", false, null, tabs.value)
        }
        tabsMap.remove(id)
        if (!wasActive) {
            // A background tab's WebView is never displayed — safe to destroy.
            runCatching { drivers.remove(id)?.destroy() }
        }
        if (wasActive) activeTabIdInternal = tabsMap.keys.firstOrNull()
        updateTabsFlow()
        auditLog.log(sessionId, "close_tab", mapOf("tab" to id))
        return scanCurrentTab(null)
    }

    /**
     * Runs approved model script in the page (brief §4). The tools wave
     * owns the gate pipeline (checkpoint → interpreter → approval); this
     * only executes, and re-runs the deterministic checkpoint as
     * defence-in-depth — a blocked script returns a readable error and
     * never executes. Returns the script's result as text (NOT a
     * snapshot; call [readPage] for a fresh snapshot). The code itself
     * is never logged.
     */
    suspend fun runScriptApproved(code: String): String {
        agentBlockedReason()?.let { return "Could not run the script: $it" }
        awaitLoginGateIfNeeded()
        val tab = activeTab() ?: return "Could not run the script: no tab is open."
        val checkpoint = ScriptCheckpoint.check(code, originOf(tab.url))
        if (checkpoint is CheckpointResult.Blocked) {
            auditLog.log(sessionId, "script_blocked", mapOf("reason" to checkpoint.reason))
            return "Blocked: ${checkpoint.reason}"
        }
        val result = try {
            withTimeout(ACTION_TIMEOUT_MS) { driverFor(tab).evaluateJs(code) }
        } catch (e: TimeoutCancellationException) {
            return "Timed out after 30 seconds while running the script."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "Could not run the script: ${e.message ?: e.javaClass.simpleName}"
        }
        auditLog.log(
            sessionId,
            "script_run",
            mapOf("result_chars" to result.length.toString(), "checkpoint" to "allowed"),
        )
        return unquoteJsResult(result)
    }

    suspend fun currentUrl(): String {
        val tab = activeTab() ?: return ""
        return runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
    }

    suspend fun currentTitle(): String {
        val tab = activeTab() ?: return ""
        return runCatching { driverFor(tab).currentTitle() }.getOrDefault(tab.title)
    }

    /**
     * Synchronous cached URL/title, for the tools wave's non-suspend
     * gateway calls ([com.example.byokchat.tools.BrowserSessionGateway.currentUrl]).
     * May be stale until the next scan (e.g. the user tapped a link in
     * the WebView while driving); the next scan refreshes it.
     */
    fun currentUrlNow(): String = activeTab()?.url ?: ""

    fun currentTitleNow(): String = activeTab()?.title ?: ""

    /** Ref entries of the latest snapshot, for ref resolution by the tools wave. Empty before the first snapshot. */
    fun currentRefs(): List<RefEntry> = activeTab()?.lastEntries ?: emptyList()

    // ---------- Task lifecycle / takeover ----------

    /**
     * Starts a task with fresh state (brief §5 layer 6): new audit
     * session, step counter reset, task-only approvals cleared. Unless
     * [keepLogin] is true, tab state is reset to a single blank tab
     * (background tabs' WebViews are destroyed; the active tab's
     * WebView is kept — it may be on screen — and blanked instead).
     */
    suspend fun startTask(taskBrief: String, keepLogin: Boolean = false) {
        loginGate?.complete(LoginResolution.Skipped)
        loginGate = null
        _loginNeeded.value = null
        _pendingScriptApproval.value?.result?.complete(false)
        _pendingScriptApproval.value = null
        _pendingSiteApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingSiteApproval.value = null
        timerJob?.cancel()
        _takeoverExpired.value = false
        stepCounter = 0
        _stepIndex.value = 0
        onceApprovedHosts.clear()
        loginResolvedKeys.clear()
        _noChangeRepeatCount.value = 0
        if (!keepLogin) {
            val active = activeTab()
            for ((id, tab) in tabsMap.toList()) {
                if (tab !== active) {
                    tabsMap.remove(id)
                    runCatching { drivers.remove(id)?.destroy() }
                }
            }
            active?.let { tab ->
                tab.refMap.reset()
                tab.lastEntries = emptyList()
                tab.lastSnapshotText = null
                tab.lastActionKey = null
                tab.noChangeCount = 0
                runCatching { driverFor(tab).loadBlank() }
                tab.url = ""
                tab.title = ""
            }
            if (activeTab() == null) {
                val tab = TabState(newTabId())
                tabsMap[tab.id] = tab
                activeTabIdInternal = tab.id
            }
            updateTabsFlow()
        } else {
            tabsMap.values.forEach { tab ->
                tab.refMap.reset()
                tab.lastEntries = emptyList()
                tab.lastSnapshotText = null
                tab.lastActionKey = null
                tab.noChangeCount = 0
            }
            _noChangeRepeatCount.value = 0
        }
        sessionId = auditLog.startSession()
        _taskBrief.value = taskBrief
        _ownership.value = BrowserOwnership.AgentDriving
        auditLog.log(sessionId, "task_start", mapOf("keep_login" to keepLogin.toString()))
    }

    /** Ends a task normally: the agent goes idle (Paused), task state clears, tabs stay as they are. */
    suspend fun endTask() {
        loginGate?.complete(LoginResolution.Skipped)
        loginGate = null
        _loginNeeded.value = null
        _taskBrief.value = null
        stepCounter = 0
        _stepIndex.value = 0
        onceApprovedHosts.clear()
        loginResolvedKeys.clear()
        _ownership.value = BrowserOwnership.Paused
        auditLog.log(sessionId, "task_end", emptyMap())
    }

    /**
     * The user takes control (brief §7): the agent freezes mid-run —
     * the current step index and URL are recorded so hand-back resumes
     * there — and the 10:00 countdown starts. No-op when already
     * driving or stopped.
     */
    fun takeOver() {
        if (_ownership.value == BrowserOwnership.UserDriving ||
            _ownership.value == BrowserOwnership.Stopped
        ) return
        pausedStepIndex = stepCounter
        pausedUrl = activeTab()?.url ?: ""
        pausedTitle = activeTab()?.title ?: ""
        _takeoverSecondsRemaining.value = TAKEOVER_SECONDS
        _takeoverExpired.value = false
        _ownership.value = BrowserOwnership.UserDriving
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
        val wasDriving = _ownership.value == BrowserOwnership.UserDriving ||
            (_ownership.value == BrowserOwnership.Paused && _takeoverExpired.value)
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
                summary = "The browser was not in user control.",
            )
        }
        timerJob?.cancel()
        _takeoverExpired.value = false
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
        _ownership.value = BrowserOwnership.AgentDriving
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
    fun stop() {
        timerJob?.cancel()
        _pendingScriptApproval.value?.result?.complete(false)
        _pendingScriptApproval.value = null
        _pendingSiteApproval.value?.result?.complete(SiteApproval.Denied)
        _pendingSiteApproval.value = null
        loginGate?.complete(LoginResolution.Skipped)
        loginGate = null
        _loginNeeded.value = null
        _takeoverExpired.value = false
        _taskBrief.value = null
        stepCounter = 0
        _stepIndex.value = 0
        onceApprovedHosts.clear()
        loginResolvedKeys.clear()
        tabsMap.values.forEach { tab ->
            tab.refMap.reset()
            tab.lastEntries = emptyList()
            tab.lastSnapshotText = null
            tab.lastActionKey = null
            tab.noChangeCount = 0
        }
        _noChangeRepeatCount.value = 0
        _ownership.value = BrowserOwnership.Stopped
        auditLog.log(sessionId, "stop", emptyMap())
    }
}
