package com.example.byokchat.tools

import com.example.byokchat.ai.AiEvent
import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiRequest
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.ai.Role
import com.example.byokchat.browser.ActionClass
import com.example.byokchat.browser.ActionContext
import com.example.byokchat.browser.AutoScreenshotAfterMotionConfig
import com.example.byokchat.browser.CheckerDecision
import com.example.byokchat.browser.GrayActionChecker
import com.example.byokchat.browser.GrayActionClassifier
import com.example.byokchat.browser.WebConventionTable
import com.example.byokchat.browser.AutoScreenshotAfterMotionPolicy
import com.example.byokchat.browser.FieldFillingRule
import com.example.byokchat.browser.FieldFillingRules
import com.example.byokchat.browser.FieldIdentity
import com.example.byokchat.browser.FillApprovalItem
import com.example.byokchat.browser.FillGateDecision
import com.example.byokchat.browser.FormFillApproval
import com.example.byokchat.browser.KeyGate
import com.example.byokchat.browser.ScriptApproval
import com.example.byokchat.browser.InMemoryUserScriptStore
import com.example.byokchat.browser.CellGrid
import com.example.byokchat.browser.TapTarget
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptApprovalOutcome
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScriptParam
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.browser.isValidRelativePoint
import com.example.byokchat.chat.DEFAULT_TIMEOUT_MS
import com.example.byokchat.chat.ResolvedRef
import com.example.byokchat.chat.ScriptCheckInput
import com.example.byokchat.chat.interpret
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.ProviderType
import com.example.byokchat.data.SettingsRepository
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI

/**
 * Web browsing tools (11/12/2026, web-session MVP, brief §2/§4/§5).
 *
 * The tools are the model's only way to drive a page: the app scans the
 * page, assigns refs, the model acts on one ref at a time, and every
 * action returns a fresh pruned snapshot. Descriptions are written from
 * the model's perspective only — no harness internals, no tool names in
 * user-facing text.
 *
 * The real WebView session lives in the harness wave (package
 * com.example.byokchat.browser, BrowserSession — not written yet at the
 * time this file was made). These tools therefore talk to the session
 * through [BrowserSessionGateway], the minimal contract below; the
 * harness wave must implement it (adapting its BrowserSession) — see
 * the report for the exact wiring AppContainer must do.
 *
 * Safety (brief §5): password/OTP/payment field values NEVER reach the
 * model — locked fields appear in snapshots only as `[locked]` entries
 * (WebEngine), web.fill refuses them, and the script gate (§4) runs
 * before any model-written code executes.
 */

/** One page state, as the harness produces it after each action. */
data class Snapshot(
    /** The action behind this snapshot succeeded. */
    val ok: Boolean,
    val url: String,
    val title: String,
    /** Short readable error when [ok] is false; null otherwise. */
    val error: String? = null,
    /** The page changed because of the action (navigation, DOM change). */
    val changed: Boolean = false,
    /** Snapshot text from SnapshotBuilder (pruned elements + page text). */
    val text: String = "",
    /** Full tabs inventory when tabs changed; null otherwise. */
    val tabs: List<TabInfo>? = null,
    /** Real state line (loaded/still loading, tab visible, counts, empty reason). */
    val stateLine: String = "",
    /** What the action actually did (e.g. click navigation), when worth saying. */
    val note: String? = null,
    val effect: String = "read",
    val presentation: String = "detached",
    /** Long blocks behind snapshot excerpts (audit item 4). */
    val longBlocks: List<SnapshotLongBlock> = emptyList(),
)

/**
 * One viewport screenshot for the model (C2): PNG bytes with
 * sensitive fields already masked by the harness, the viewport size
 * in CSS pixels, and how many fields were masked.
 */
data class ScreenshotCapture(
    val bytes: ByteArray,
    val viewportCssWidth: Int,
    val viewportCssHeight: Int,
    val maskedFieldCount: Int,
    val presentation: String = "detached",
    val attempts: Int = 1,
    val waitedMs: Long = 0,
    val stateLine: String = "",
    val captureMethod: String = "redraw",
    val snapshotText: String = "",
    /** Visible cross-origin frames whose fields could not be checked. */
    val uninspectableFrameCount: Int = 0,
)

/**
 * Full-page overview capture: composited images in order, each at
 * most 1568x1568 px with numbered tiles, plus the tile y ranges.
 */
data class FullPageScreenshotCapture(
    val images: List<ByteArray>,
    val pageHeightCss: Int,
    /** Tile number to page y range, CSS px, in reading order. */
    val tiles: List<Triple<Int, Int, Int>>,
    val capturedToYCss: Int,
    val limitReached: Boolean,
    val originalYCss: Int,
    val finalYCss: Int,
    val maskedFieldCount: Int,
    /** Visible cross-origin frames whose fields could not be checked. */
    val uninspectableFrameCount: Int = 0,
)

/** Fresh quick-batch check of one ref; see [BrowserSessionGateway.freshRef]. */
data class FreshRef(val exists: Boolean, val entry: RefEntry?)

/** One open tab, as the harness reports it. */
data class TabInfo(val id: String, val url: String, val title: String, val isActive: Boolean = false)

/**
 * Minimal contract the web tools need from the browser harness session.
 * Implemented by the harness wave's BrowserSessionGatewayAdapter
 * (browser package): every action returns a fresh [Snapshot]; refs are
 * the integers the session assigned in the latest snapshot (see
 * RefMap). The state reads ([currentUrl], [currentTitle],
 * [currentRefs]) are plain funs on purpose — the adapter serves them
 * from the session's cached values, so they may be stale until the
 * next scan (e.g. the user tapped a link while driving).
 *
 * Adapter mapping (harness wave, 11/12/2026):
 * - BrowserSnapshot(url, title, snapshotText, changed, error, tabs)
 *   → [Snapshot](ok = error == null, text = snapshotText); its TabInfo
 *   has an extra isActive flag the tools drop.
 * - getText(ref) → snapshotText on success, the error string when !ok
 *   (its error snapshots carry an empty snapshotText).
 * - newTab(url) → the active tab of the returned snapshot's tabs;
 *   listTabs() → the returned snapshot's tabs.
 * - scroll(direction, amount) → amount ?: one screen.
 * - requestScriptApproval(...) matches the session's signature exactly.
 *
 * Extra operation beyond the brief's list: [currentRefs] — web.fill's
 * hard block (§2) and web.script's ref resolution (§4 step 3) both need
 * to resolve a ref to its element before acting, and only the session
 * holds the RefMap.
 */
interface BrowserSessionGateway {
    /**
     * First web tool call of an agent run (12/12/2026): [runKey]
     * identifies the run (sub delegation, or Main turn). A session
     * stopped during an earlier run restarts for a new run; the
     * same run retrying after Stop stays blocked. Default no-op
     * for test fakes.
     */
    suspend fun beginAgentRun(runKey: String?, conversationId: String? = null): String? = null

    /** Serializes web operations so two agents cannot drive at once. */
    suspend fun <T> withBrowserOperation(block: suspend () -> T): T = block()

    suspend fun navigate(url: String): Snapshot

    // History / loading controls. Default implementations return an
    // error snapshot (and approval defaults to false, fail-closed) so
    // existing test fakes keep compiling without overriding them; the
    // real adapter delegates to the session.
    suspend fun back(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Going back is not available in this browser session.",
    )

    suspend fun forward(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Going forward is not available in this browser session.",
    )

    suspend fun reload(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Reloading is not available in this browser session.",
    )

    suspend fun stopLoading(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Stopping the page load is not available in this browser session.",
    )

    /**
     * User approval for a sensitive action (payment, delete, send, …)
     * detected by the checkpoint in web.click / web.select / web.key.
     * Approved only when the user approved [actionLabel]; denial carries the optional reason, timeout/cancellation are their own outcomes.
     */
    suspend fun requestSensitiveApproval(
        actionLabel: String,
        detail: String = "",
    ): ApprovalOutcome =
        ApprovalOutcome.SystemDenied("Approval is not available in this browser session.")

    suspend fun requestFillApproval(
        host: String,
        actionLabel: String,
        detail: String = "",
        items: List<FillApprovalItem> = emptyList(),
        formApproval: Boolean = false,
    ): ApprovalOutcome =
        ApprovalOutcome.SystemDenied("Approval is not available in this browser session.")

    suspend fun requestUploadApproval(
        host: String,
        fileName: String,
    ): ApprovalOutcome =
        ApprovalOutcome.SystemDenied("Approval is not available in this browser session.")

    fun fieldFillingRules(): List<FieldFillingRule> = emptyList()

    fun hasFillGrant(host: String): Boolean = false

    suspend fun focusedField(): FieldIdentity? = null

    /**
     * Send/submit permission for [host]: first time per site asks
     * Allow once / Always allow / Don't allow. Truly sensitive
     * actions use [requestSensitiveApproval] and ask every time.
     */
    suspend fun requestSendApproval(
        host: String,
        actionLabel: String,
        detail: String = "",
    ): ApprovalOutcome =
        ApprovalOutcome.SystemDenied("Approval is not available in this browser session.")

    /**
     * True when [host] already has a send/submit grant. The gray
     * action checker never grants rights: its "ordinary" verdict
     * on a site without this grant still asks the user. Default
     * false (no grant) so test fakes ask, as before.
     */
    fun hasSendGrant(host: String): Boolean = false

    /**
     * AI action checker switch (Browser settings > Agent >
     * Action checker, default on). Off: gray actions ask the
     * user directly. Default on for test fakes; with no checker
     * model wired they still ask (fail-closed).
     */
    fun actionCheckerEnabled(): Boolean = true

    suspend fun readPage(): Snapshot
    suspend fun find(query: String): Snapshot
    suspend fun getText(ref: Int?): String

    /** Read a finished download by the id its completion line reported. */
    suspend fun readDownload(id: String): String =
        "Reading downloads is not available in this browser session."
    suspend fun click(ref: Int): Snapshot

    /**
     * C4: real tap at a relative viewport point (0..1000 across
     * width/height, the screenshot scale). Default refuses with the
     * cause so test fakes keep compiling.
     */
    suspend fun clickPoint(x: Int, y: Int, target: String? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real tap is not available in this browser session.",
    )

    /** C4: what a relative-point tap would hit (label + locked), for the sensitive checkpoint. */
    suspend fun tapTargetAt(x: Int, y: Int): TapTarget = TapTarget("", false)
    suspend fun fill(ref: Int, text: String): Snapshot
    /** Upload a playground file to the page's file input. */
    suspend fun upload(path: String): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Uploads are not available in this browser session.",
    )
    suspend fun select(ref: Int, values: List<String>): Snapshot
    suspend fun scroll(direction: String, amount: Int?): Snapshot

    /** Scroll to an absolute page y; the app computes direction and distance. */
    suspend fun scrollToY(targetY: Int): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Scrolling to a target y is not available in this browser session.",
    )
    suspend fun key(keys: String): Snapshot
    suspend fun wait(seconds: Int): Snapshot

    /**
     * Verification-screenshot settings. Default off for test fakes;
     * the real adapter reads Browser settings.
     */
    fun autoScreenshotAfterMotionConfig(): AutoScreenshotAfterMotionConfig =
        AutoScreenshotAfterMotionConfig(enabled = false, checkIntervalSeconds = 2.0, rechecks = 1)

    /** True when the page is loaded and its DOM has gone quiet. */
    suspend fun verificationPageQuiet(): Boolean = true

    /**
     * Quick batch action (Browser settings → Agent → Agent
     * efficiency, audit item 5). Default off for test fakes; the
     * real adapter reads Browser settings.
     */
    fun quickBatchActionEnabled(): Boolean = false

    /**
     * Start a quick batch: following batch steps run their action
     * (with approvals and cheap checks) but defer the after-action
     * settle, page check and snapshot until
     * [settleAfterQuickBatch]. Default no-op for test fakes that
     * do not model deferral.
     */
    suspend fun beginQuickBatch() {}

    /**
     * The one after-action for a whole quick batch: settle, check
     * the final page (including a delayed move to an unapproved
     * site) and return its full snapshot, with popup / download /
     * overlay lines that accumulated during the batch.
     */
    suspend fun settleAfterQuickBatch(): Snapshot = readPage()

    /** Drop quick-batch state without a snapshot (cancellation). */
    fun cancelQuickBatch() {}

    /**
     * Run [block] (the last step of a normal batch) so its page
     * snapshot is delivered in full, not as a delta against the
     * previous snapshot the model only saw compacted. Default
     * just runs the block for test fakes.
     */
    suspend fun <T> withFullFinalBatchSnapshot(block: suspend () -> T): T =
        block()

    /**
     * Fresh targeted check of one ref during a quick batch,
     * where the snapshot entry may be stale because after-action
     * snapshots are deferred. Null = no fresh information (not a
     * quick batch, or the driver cannot probe); the snapshot
     * entry then decides, as before. A non-null result with
     * exists=false means the element has left the page.
     */
    suspend fun freshRef(ref: Int): FreshRef? = null

    /**
     * C2: capture the visible viewport for the model. Throws with a
     * plain-language cause when no image could be taken — never a
     * silent null the model cannot act on.
     */
    suspend fun screenshot(): ScreenshotCapture

    /** Full-page overview; default refuses for test fakes. */
    suspend fun screenshotFullPage(): FullPageScreenshotCapture =
        throw IllegalStateException(
            "A full-page screenshot is not available in this browser session.",
        )

    suspend fun zoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): ScreenshotCapture =
        throw IllegalStateException("Zoom is not available in this browser session.")
    suspend fun dragPoint(fromX: Int, fromY: Int, toX: Int, toY: Int, target: String? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real drag is not available in this browser session.",
    )
    suspend fun swipePoint(x: Int, y: Int, direction: String, target: String? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real swipe is not available in this browser session.",
    )
    suspend fun newTab(url: String?): Snapshot
    suspend fun listTabs(): Snapshot
    suspend fun switchTab(id: String): Snapshot
    suspend fun closeTab(id: String): Snapshot
    /**
     * Run approved code. [continuationSites]/[continuationAllSites]
     * carry a saved script's approved scope so a recorded script may
     * continue after a full page load only inside that scope.
     */
    suspend fun runScriptApproved(
        code: String,
        continuationSites: List<String> = emptyList(),
        continuationAllSites: Boolean = false,
        continuationIncludeSubdomains: Boolean = false,
        savedScriptId: String? = null,
    ): String
    /** Replay a recorded motion entry. Default refuses for test fakes. */
    suspend fun runMotion(
        script: com.example.byokchat.browser.UserScript,
        values: kotlinx.serialization.json.JsonObject,
    ): String = "Motion replay is not available in this browser session."
    fun currentUrl(): String
    fun currentTitle(): String
    /** Ref entries of the latest snapshot (ref + element), for ref resolution. Empty before the first snapshot. */
    fun currentRefs(): List<RefEntry>

    /**
     * The audit log's current session id (one file per browser task).
     * Script events are logged under this id so they land in the same
     * file as the session's own events.
     */
    fun auditSessionId(): String

    /**
     * User approval for a script (brief §4 step 5): the UI wave shows
     * the dialog — plain-language [explanation] + interpreter verdict
     * ([verdictClean], [reason]) with Run / Skip; raw [code] stays
     * behind "See technical details". Approved only when the user
     * pressed Run; Skip is a denial with an optional reason.
     */
    suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
    ): ApprovalOutcome

    /**
     * User approval for saving a user script (16/12/2026): the dialog
     * shows the draft's name, description, declared parameters and
     * proposed scope (editable); code stays behind technical details.
     * Returns the approved scope, or the denial/timeout outcome.
     * Default denies (fail-closed) so test fakes keep compiling.
     */
    suspend fun requestUserScriptApproval(
        draft: UserScriptDraft,
        explanation: String = "",
        verdictClean: Boolean = true,
    ): UserScriptApprovalOutcome =
        UserScriptApprovalOutcome.Denied("Approval is not available in this browser session.")
}

/**
 * The one-shot model call the script interpreter needs (wave-1
 * [interpret] takes it as a lambda). Build one with
 * [WebTools.interpreterDeps] — it follows the naming-request seam
 * (ChatEngine.launchNamingRequest): current model/provider (BYOK),
 * no tools, maxOutputTokens 1024, 30s timeout.
 */
fun interface ScriptInterpreterDeps {
    suspend fun callModel(systemPrompt: String, userContent: String): String
}

/**
 * The gray-action checker wiring (chunk 3): the same configured
 * model call as the script interpreter (naming-model seam: a
 * cheap/fast model when configured, else the current model),
 * plus the agent log. Null in unit tests that do not model it;
 * a gray action then asks the user, never runs unchecked.
 */
class ActionCheckerDeps(
    val interpreter: ScriptInterpreterDeps,
    val audit: BrowserAuditLog,
    val auditSessionId: () -> String,
)

/** Everything ToolRegistry needs to offer the web.* tools; null = no web tools. */
class BrowserDeps(
    val session: BrowserSessionGateway,
    val interpreter: ScriptInterpreterDeps,
    val vault: BrowserVault,
    val audit: BrowserAuditLog,
    /** Saved user scripts; null = an empty in-memory store (tests). */
    val userScripts: UserScriptStore? = null,
)

object WebTools {

    /** Id of the default web agent seeded by SubAgentStore (brief §8). */
    const val WEB_AGENT_ID = "web-agent"

    /** All web.* UIDs, in the order they are offered (also the web agent's tool list). */
    val WEB_TOOL_UIDS: List<String> = listOf(
        "web.url", "web.navigation",
        "web.read_page", "web.find", "web.get_text", "web.read_download",
        "web.click", "web.fill", "web.upload", "web.select", "web.scroll", "web.key",
        "web.wait", "web.screenshot", "web.screenshot_full_page", "web.zoom", "web.drag", "web.swipe", "web.tab", "web.script",
        "web.create_script", "web.run_script", "web.batch",
    )

    /**
     * Code-level snapshot facts every model needs, instructions or
     * not (12/12/2026): two tiers, state line, overlay line. Use-case
     * guidance stays in user-configured instructions.
     */
    const val SNAPSHOT_GUIDE: String =
        "The result is a snapshot in two tiers: elements in view in detail, then compact " +
            "one-line items below the viewport under a \"Below\" heading \u2014 those are " +
            "clickable by their reference number too, up to 30 items, with a \"+N more below\" " +
            "line when more remain. A \"state:\" line reports whether the page loaded or is " +
            "still loading and how many elements were found; an empty snapshot says why. " +
            "An \"overlay:\" line means a full-screen overlay covers the page: take a " +
            "screenshot and judge by its content \u2014 close only ads or notices, leave " +
            "navigation menus and login or payment dialogs alone, never accept consent. When the page has a player, a \"media:\" " +
            "line right under the state line reports playing, paused, loading, not initialized, " +
            "unavailable or error with the cause. Not initialized means a lazy player has " +
            "no source connected yet and usually needs its play control triggered; it is " +
            "not proof the stream is broken. A media task is done only when that line says " +
            "playing, and the line also says muted or the volume. A \"fullscreen:\" line means " +
            "the page is in fullscreen; a \"permission:\" line means a site permission request " +
            "is waiting for the user — do not retry until they answer. " +
            "A long element is shown as a labelled excerpt with its full length, so it cannot " +
            "crowd out the other elements: read it in full with web_get_text by its ref, or " +
            "through the marker in its line for the app's stored copy. Elements beyond the " +
            "snapshot budget are counted in an omitted line, never silently dropped. " +
            UntrustedContent.PAGE_AS_DATA_RULE

    /**
     * Cell pointing on the 15x27 grid (Duy, 21/12/2026): only the
     * cell containing the target object's centre, then a self-check.
     */
    const val CELL_GUIDE: String =
        "Step 1: locate the target object's centre point. " +
            "Step 2: select the grid cell containing that point. " +
            "Step 3: before calling the tool, check once more that the " +
            "object's centre really belongs to the selected cell."

    const val VERIFICATION_SCREENSHOT_LINE: String =
        "When the previous result included an image, the result may " +
            "already include a verification screenshot; use it to confirm the " +
            "outcome instead of calling web_screenshot again."

    const val SCROLL_GUIDE: String =
        "Choose exactly one of three: direction \"down\" for content below or \"up\" for " +
            "content above, with optional amount in pixels (empty = one screen); or " +
            "target_y, the absolute page y to scroll to, with no direction or amount — " +
            "the app computes the direction and distance from the current y. Scrolling " +
            "is not exact: accept a small error, about max(5% of the distance, 40px), " +
            "and do not call drag or scroll again just to adjust it unless completeness " +
            "truly requires it, for example content cut at an important point or a " +
            "target not yet fully visible."

    const val FULL_PAGE_SCREENSHOT_GUIDE: String =
        "Screenshot the whole page as numbered tiles composited into overview images. " +
            "This is expensive: it sends many images and uses many tokens, and it takes " +
            "a full pass down the page. It is a last resort to understand page content " +
            "when web_read_page and web_screenshot are not enough — call it only when " +
            "the page is mostly images, canvas, an infographic or a comic, or has no " +
            "readable text. Tiles are numbered in reading order and each tile names its " +
            "page y range; small text in the tiles is not readable, and tile positions " +
            "cannot be clicked. To act on something in a tile, scroll with web_scroll " +
            "target_y set to that tile's y, then call web_screenshot for detail and " +
            "click coordinates. " + UntrustedContent.IMAGE_RULE

    const val POPUP_LINE: String =
        "If the page opens a popup, the result includes a \"popup:\" line with the new " +
            "tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it."

    /** Timeout for one web.script run in the page (brief §2: 30s starting default). */
    const val SCRIPT_TIMEOUT_MS = 30_000L

    /** Task text sent to the interpreter when the real brief is not wired in yet (see taskProvider in [build]). */
    const val DEFAULT_SCRIPT_TASK = "Complete the browsing task."

    /**
     * Builds the interpreter's model call from the naming-request seam:
     * effective naming model (falls back to the current model), AiRequest
     * with tools=emptyList(), maxOutputTokens=1024, 30s timeout. A
     * missing model/provider, a blank key, a bad base URL, or a timeout
     * throws a plain exception — [interpret] turns it into an
     * unverified verdict (fail-closed), never a silent pass.
     */
    fun interpreterDeps(
        settings: SettingsRepository,
        requestLog: RequestLog?,
    ): ScriptInterpreterDeps = ScriptInterpreterDeps { system, user ->
        val naming = settings.effectiveNamingModel()
            ?: throw IllegalStateException("No model is selected for the script check.")
        val cfg = settings.provider(naming.first)
            ?: throw IllegalStateException("Provider \"${naming.first}\" was not found.")
        if (cfg.apiKey.isBlank() && cfg.type != ProviderType.CUSTOM) {
            throw IllegalStateException("API key is blank for provider \"${cfg.name}\".")
        }
        if (!cfg.effectiveBaseUrl().startsWith("http")) {
            throw IllegalStateException("Base URL \"${cfg.effectiveBaseUrl()}\" is not http(s).")
        }
        val request = AiRequest(
            model = naming.second,
            system = system,
            messages = listOf(AiMessage(Role.USER, user)),
            tools = emptyList(),
            maxOutputTokens = 1024,
            metadata = MetadataParams(
                effort = settings.metadata.value.effort,
            ),
            logKind = "script-check",
        )
        val text = StringBuilder()
        try {
            withTimeout(DEFAULT_TIMEOUT_MS) {
                ProviderFactory.create(cfg, requestLog).stream(request).collect { ev ->
                    if (ev is AiEvent.Text) text.append(ev.delta)
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("The script check timed out after 30 seconds.")
        }
        text.toString()
    }

    /**
     * All web.* tools. [vault] is not used by any tool today — vault
     * fill happens in the harness only (brief §5: never via model
     * code), and the login pause/auto-fill flow belongs to the harness
     * + UI waves; the vault is passed here so the wiring stays in one
     * place when a tool needs it. [taskProvider] supplies the task/brief
     * text for the script interpreter; the default is generic until
     * AppContainer wires the real brief through it (the session keeps
     * it in its taskBrief flow).
     *
     * Site approval lives in the session, not here: [BrowserSession]
     * suspends on the approval dialog when the agent navigates to an
     * unapproved host, so there is no tool-level allowlist gate — the
     * message-only gate could never complete the approval. Script
     * events are logged under the session's live audit id
     * ([BrowserSessionGateway.auditSessionId]) so they land in the same
     * file as the session's own events.
     */
    fun build(
        session: BrowserSessionGateway,
        interpreter: ScriptInterpreterDeps,
        vault: BrowserVault,
        audit: BrowserAuditLog,
        taskProvider: () -> String = { DEFAULT_SCRIPT_TASK },
        userScripts: UserScriptStore = InMemoryUserScriptStore(),
    ): List<Tool> {
        // Live provider, not a captured id: the session starts a new
        // audit file per task, so the id must be read at event time.
        val auditSessionId: () -> String = { session.auditSessionId() }
        // Gray-action checker (chunk 3): same configured model
        // call as the script interpreter, verdicts to the log.
        val actionChecker = ActionCheckerDeps(interpreter, audit, auditSessionId)
        // Verification screenshot (Duy, 22/12/2026): a motion tool
        // gets one when the previous result in the same run sent an
        // image. Screenshot/zoom are only the first link; a motion
        // result carrying its verification image keeps the chain
        // alive for the next motion, so the model need not spend a
        // round asking for confirmation it was going to ask for.
        val verificationChain = VerificationScreenshotChain()
        fun webTool(
            uid: String,
            risk: Risk,
            description: String,
            schema: JsonObject,
            run: suspend (ToolEnv, JsonObject) -> String,
            // API name: uid with dots -> underscores. Providers reject
            // dotted function names (OpenAI 400: name must match
            // ^[a-zA-Z0-9_-]+$, found 11/12/2026 when the web agent's
            // first turn failed). The uid stays dotted — it is the
            // internal identity; only the name the model sees changes.
            // Dispatch maps name -> uid through the registry, so send
            // and dispatch stay in sync.
        ) = Tool(
            uid, ToolGroup.WEB, risk, uid.replace('.', '_'), description, schema,
            needsWorkspace = false,
            run = { env, args ->
                // New run, fresh session (12/12/2026): a Stopped
                // session from an earlier run restarts here, on the
                // first web tool call of this run.
                val runKey = currentRunKey()
                    ?: currentTurnId()?.let { "main:$it" }
                    ?: currentConversationId()
                    ?: "default"
                val verificationEligible =
                    verificationChain.isEligible(runKey, uid, args)
                val attachedImagesBefore = currentToolAttachedImageCount()
                try {
                    session.withBrowserOperation {
                        val blocked = session.beginAgentRun(
                            currentRunKey() ?: currentTurnId()?.let { "main:$it" },
                            currentConversationId(),
                        )
                        val result = if (blocked != null) {
                            webError(blocked)
                        } else {
                            run(env, args)
                        }
                        // Inside the operation lock: the wait and the
                        // capture belong to this motion, so no other
                        // agent action can slip in between and make
                        // the verification image show something else.
                        val finalResult = if (verificationEligible) {
                            appendVerificationScreenshot(
                                session = session,
                                result = result,
                                saveImage = { bytes ->
                                    com.example.byokchat.ai.ImageStore.importBytes(env.app, bytes)
                                },
                                attach = { path -> attachToolImage(path) },
                            )
                        } else {
                            result
                        }
                        // Record what this result actually sent, after
                        // any verification image was attached: that is
                        // the whole condition for the next motion.
                        verificationChain.recordResult(
                            runKey,
                            sentImage = currentToolAttachedImageCount() >
                                attachedImagesBefore,
                        )
                        finalResult
                    }
                } catch (e: IllegalStateException) {
                    verificationChain.recordResult(runKey, sentImage = false)
                    webError(e.message ?: "The browser is busy with another agent task.")
                } catch (e: Exception) {
                    // The registry turns this into an error result
                    // with no image, so the chain ends here.
                    verificationChain.recordResult(runKey, sentImage = false)
                    throw e
                }
            },
        )

        val members = listOf(
            webTool(
                "web.navigate", Risk.READ,
                "Open a web page by URL in the current tab. " +
                    "the browsing session opens automatically on your first web tool call. " +
                    "Use a full https:// URL; a URL without a scheme is treated as https://. " +
                    SNAPSHOT_GUIDE + " " + POPUP_LINE,
                schema { str("url", "The page to open, e.g. https://example.com", required = true) },
            ) { _, a -> executeNavigate(session, a.reqStr("url")) },
            webTool(
                "web.back", Risk.READ,
                "Go back to the previous page in this tab. Returns the page as a list of elements with reference numbers. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema {},
            ) { _, _ -> renderSnapshotForModel(session.back()) },
            webTool(
                "web.forward", Risk.READ,
                "Go forward to the next page in this tab, after going back. Returns the page as a list of elements with reference numbers. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema {},
            ) { _, _ -> renderSnapshotForModel(session.forward()) },
            webTool(
                "web.reload", Risk.READ,
                "Reload the current page. Returns the page as a list of elements with reference numbers. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema {},
            ) { _, _ -> renderSnapshotForModel(session.reload()) },
            webTool(
                "web.stop", Risk.READ,
                "Stop loading the current page. Returns the page as it is now, with reference numbers.",
                schema {},
            ) { _, _ -> renderSnapshotForModel(session.stopLoading()) },
            webTool(
                "web.read_page", Risk.READ,
                "Read the current AI tab's page and return its elements with reference numbers. " +
                    "The result states plainly when the tab is blank, still loading, or when no " +
                    "AI tab is open (the user's own tab is never read). " +
                    "Every action already returns a fresh snapshot, so use that instead of re-reading; " +
                    "call this only when the last snapshot was empty, a reference is stale, or you " +
                    "suspect the page had not finished drawing. " + SNAPSHOT_GUIDE,
                schema {},
            ) { _, _ -> renderSnapshotForModel(session.readPage()) },
            webTool(
                "web.find", Risk.READ,
                "Find elements on the current page matching a word or phrase, and return them with reference numbers. " +
                    UntrustedContent.TOOL_RULE,
                schema { str("query", "Word or phrase to look for, e.g. a button label or heading", required = true) },
            ) { _, a -> renderSnapshotForModel(session.find(a.reqStr("query"))) },
            webTool(
                "web.get_text", Risk.READ,
                "Read the plain text of the whole page, or of one element when a reference is given. " +
                    "This is the content tool: long text is sent about 20,000 characters at a time, " +
                    "the app holds the full text, and a partial result gives a marker and offset to " +
                    "read on with this same tool. A marker from a snapshot line reads that element's " +
                    "stored copy. " + UntrustedContent.TOOL_RULE,
                schema {
                    int("ref", "Reference number of the element to read. Leave empty to read the whole page.")
                    str("marker", "Marker from a partial result or a snapshot line, to read the held copy.")
                    int("offset", "With marker, the character offset the partial result named.")
                },
            ) { _, a -> executeGetText(session, a.int("ref"), a.str("marker"), a.int("offset") ?: 0) },
            webTool(
                "web.read_download", Risk.READ,
                "Read a file that finished downloading in the browser. When a download " +
                    "finishes, the snapshot includes a \"download: done\" line with its id; " +
                    "give that id here. Text files return their text, about 20,000 characters " +
                    "at a time with a marker to read on; other files report " +
                    "their name, size, type and where they are saved. " +
                    UntrustedContent.TOOL_RULE,
                schema {
                    str("download_id", "Id from the download completion line")
                    str("marker", "Marker from a partial result, to read the held remainder.")
                    int("offset", "With marker, the character offset the partial result named.")
                },
            ) { _, a -> executeReadDownload(session, a.str("download_id"), a.str("marker"), a.int("offset") ?: 0) },
            webTool(
                "web.click", Risk.READ,
                "Click by ref when the element is in the snapshot. " +
                    "To touch something you can see, first locate the target object's centre point, " +
                    "select the grid cell containing that point, then give that cell, " +
                    "for example {\"cell\":\"E11\"}. " + CELL_GUIDE + " " +
                    "If you have not seen the target, call web_screenshot first; never guess a cell. " +
                    "A delivered click whose page did not change is a normal result, not a failure. " +
                    "If clicking truly fails about twice, stop repeating clicks and use web_script to investigate; script approval still applies. " +
                    VERIFICATION_SCREENSHOT_LINE + " " + POPUP_LINE,
                schema {
                    int("ref", "Reference number of the element to click. Use this when the element is in the snapshot.")
                    str("cell", "Cell containing the target object's centre, for example E11. Give instead of ref.")
                },
            ) { _, a -> executeClick(session, a.int("ref"), cell = a.str("cell"), checker = actionChecker) },
            webTool(
                // READ/AUTO on purpose (12/12/2026): typing into an
                // ordinary field (search included) is not submitting.
                // Locked fields hard-block in executeFill; ordinary
                // fields ask once per site with Always allow
                // (20/12/2026); the submit action keeps its own
                // sensitive checkpoint.
                "web.fill", Risk.READ,
                "Type text into a field by its reference number. Never use it on a password, one-time-code or payment field — those are locked. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema {
                    int("ref", "Reference number of the field to fill", required = true)
                    str("text", "Text to type into the field", required = true)
                },
            ) { _, a ->
                executeFill(
                    session,
                    a.int("ref") ?: throw ToolException("Missing parameter 'ref'."),
                    a.reqStr("text"),
                )
            },
            webTool(
                "web.upload", Risk.WRITE,
                "Upload a file from your playground to the page's file input. " +
                    "Give a path inside a granted playground folder, for example " +
                    "\"folder_01/report.pdf\". Only playground files can be uploaded; " +
                    "files elsewhere on the device cannot. Open the page's upload " +
                    "control first if the file input is not on the page yet.",
                schema {
                    str("path", "Playground path of the file to upload", required = true)
                },
            ) { _, a -> executeUpload(session, a.reqStr("path")) },
            webTool(
                "web.select", Risk.READ,
                "Choose one or more options in a dropdown by its reference number. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema {
                    int("ref", "Reference number of the dropdown", required = true)
                    strArray("values", "Option values to choose", required = true)
                },
            ) { _, a ->
                executeSelect(
                    session,
                    a.int("ref") ?: throw ToolException("Missing parameter 'ref'."),
                    a.strList("values") ?: throw ToolException("Missing parameter 'values'."),
                    actionChecker,
                )
            },
            webTool(
                "web.scroll", Risk.READ,
                "Scroll to see more of the page. " + SCROLL_GUIDE + " " +
                    VERIFICATION_SCREENSHOT_LINE + " If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema {
                    str("direction", "Which way to scroll: down for content below, up for content above. Give instead of target_y.", enum = listOf("up", "down"))
                    int("amount", "With direction: how far to scroll, in pixels. Leave empty for one screen.")
                    int("target_y", "Absolute page y to scroll to. Give instead of direction and amount.")
                },
            ) { _, a ->
                executeScroll(session, a.str("direction"), a.int("amount"), a.int("target_y"))
            },
            webTool(
                "web.key", Risk.READ,
                "Press keys, for example Enter or Tab. Enter sends: it submits the focused form or clicks the composer's Send button, never just adds a new line; if no Send button exists it errors and leaves the text unchanged. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_tab action \"switch\" to go there or web_tab action \"close\" to close it.",
                schema { str("keys", "Keys to press, e.g. Enter, Tab, Escape", required = true) },
            ) { _, a -> executeKey(session, a.reqStr("keys"), actionChecker) },
            webTool(
                "web.wait", Risk.READ,
                "Wait a number of seconds for the page to load or change.",
                schema { int("seconds", "Seconds to wait", required = true) },
            ) { _, a -> renderSnapshotForModel(session.wait(a.int("seconds") ?: throw ToolException("Missing parameter 'seconds'."))) },
            webTool(
                "web.screenshot", Risk.READ,
                "Screenshot the page. " + UntrustedContent.IMAGE_RULE,
                schema {},
            ) { env, _ ->
                executeScreenshot(
                    session,
                    saveImage = { bytes -> com.example.byokchat.ai.ImageStore.importBytes(env.app, bytes) },
                    attach = { path -> attachToolImage(path) },
                )
            },
            webTool(
                "web.screenshot_full_page", Risk.READ,
                FULL_PAGE_SCREENSHOT_GUIDE,
                schema {},
            ) { env, _ ->
                executeScreenshotFullPage(
                    session,
                    saveImage = { bytes -> com.example.byokchat.ai.ImageStore.importBytes(env.app, bytes) },
                    attach = { path -> attachToolImage(path) },
                )
            },
            webTool(
                "web.zoom", Risk.READ,
                "Zoom into one cell or an area from the latest screenshot when you need to see a very small target clearly. " + UntrustedContent.IMAGE_RULE + " Pass a cell like A4, or an area like D3:H7 (start and end cells, any size). The region is enlarged with only its own main-grid labels (D3:H7 shows columns D-H and rows 3-7); there is no sub-grid, so afterwards name a plain main cell. Screenshot first if you have not seen the page yet. " + CELL_GUIDE,
                schema { str("cell", "Cell or area to zoom into, for example A4 or A1:F5", required = true) },
            ) { env, a ->
                executeZoom(
                    session, a.reqStr("cell"),
                    saveImage = { bytes -> com.example.byokchat.ai.ImageStore.importBytes(env.app, bytes) },
                    attach = { path -> attachToolImage(path) },
                )
            },
            webTool(
                "web.drag", Risk.READ,
                "Drag from one point to another when you need to move something you can see. " +
                    "For from, select the cell containing the centre of the object or handle. " +
                    "For to, select the cell containing the intended drop point. " +
                    "For example from A4 to D4. " + CELL_GUIDE + " " +
                    VERIFICATION_SCREENSHOT_LINE,
                schema {
                    str("from", "Cell containing the centre of the object or handle to drag, for example A4", required = true)
                    str("to", "Cell containing the intended drop point, for example D4", required = true)
                },
            ) { _, a -> executeDrag(session, a.reqStr("from"), a.reqStr("to"), actionChecker) },
            webTool(
                "web.swipe", Risk.READ,
                "Swipe from a point in a direction when you need to flick content aside, " +
                    "for example swipe from C10 left for the next card. Select the cell " +
                    "containing the intended swipe start point, plus the direction. " + CELL_GUIDE + " " +
                    VERIFICATION_SCREENSHOT_LINE,
                schema {
                    str("from", "Cell containing the intended swipe start point, for example C10", required = true)
                    str("direction", "Which way to swipe", required = true, enum = listOf("up", "down", "left", "right"))
                },
            ) { _, a -> executeSwipe(session, a.reqStr("from"), a.reqStr("direction"), actionChecker) },
            webTool(
                "web.new_tab", Risk.READ,
                "Open a new AI tab, optionally with a URL. Returns the new tab's page snapshot.",
                schema { str("url", "Page to open in the new tab. Leave empty for a blank tab.") },
            ) { _, a ->
                // The action's own snapshot is the result (12/12/2026):
                // its error must reach the model, never be replaced by
                // a later readPage error.
                executeNewTab(session, a.str("url"))
            },
            webTool(
                "web.list_tabs", Risk.READ,
                "Glance over the AI tabs shared with you: title, domain, which is active, " +
                    "which is blank. No page content. Tabs the user opened themselves are " +
                    "private and never listed here, not even as a count.",
                schema {},
            ) { _, _ -> executeListTabs(session) },
            webTool(
                "web.switch_tab", Risk.READ,
                "Switch to another AI tab by its id. Returns that tab's page snapshot.",
                schema { str("tab_id", "Id of the AI tab to switch to", required = true) },
            ) { _, a -> executeSwitchTab(session, a.reqStr("tab_id")) },
            webTool(
                "web.close_tab", Risk.DELETE,
                "Close an AI tab by its id. Returns the snapshot of the tab that becomes active.",
                schema { str("tab_id", "Id of the AI tab to close", required = true) },
            ) { _, a -> executeCloseTab(session, a.reqStr("tab_id")) },
            // Risk.READ on purpose: the specialized script approval
            // (interpreter verdict + plain-language dialog, §4) is the
            // one approval for a script. Risk.WRITE would also trigger
            // the generic tool ASK box first — two approvals for the
            // same action. The gate in executeScript still runs before
            // any code executes; nothing runs without the user.
            webTool(
                "web.script", Risk.READ,
                "Run a short JavaScript snippet on the current page. The script is checked first and the user is asked before it runs. Use it to investigate page structure and event paths when refs and coordinate clicks cannot explain or reach the target. Do not add scope or lifetime limits to the code: the app enforces the user's script scope setting (current page or current tab) and stops the script, loops included, when it leaves that scope. " + UntrustedContent.TOOL_RULE,
                schema {
                    str("code", "JavaScript code to run on the current page")
                    str("marker", "Marker from a partial script output, to read the held remainder without running code again.")
                    int("offset", "With marker, the character offset the partial result named.")
                },
            ) { _, a ->
                val marker = a.str("marker")?.trim()?.takeIf { it.isNotEmpty() }
                if (marker != null) {
                    try {
                        LongContent.continuePage(marker, a.int("offset") ?: 0)
                    } catch (e: ToolException) {
                        webError(e.message ?: "Unknown marker.")
                    }
                } else {
                    val code = a.str("code")?.takeIf { it.isNotBlank() }
                        ?: return@webTool webError(
                            "Missing parameter 'code' (or give a marker from a partial script output).",
                        )
                    executeScript(session, interpreter, audit, auditSessionId, taskProvider(), code)
                }
            }.let { tool ->
                // The ASK dialog must not dump raw code at the user: the
                // code stays behind "See technical details" in the script
                // approval dialog (brief §4).
                Tool(
                    tool.uid, tool.group, tool.risk, tool.defaultName, tool.defaultDescription,
                    tool.schema, needsWorkspace = false,
                    previewFn = { _, _ -> "Run a script on the current page. It is checked first, then you decide whether it runs." },
                    run = tool.run,
                )
            },
            // Risk.READ on purpose, like web.script: the specialized
            // approval dialog (name, description, parameters, editable
            // scope) is the one approval for saving; a generic ASK box
            // first would ask twice and dump raw code.
            webTool(
                "web.create_script", Risk.READ,
                "Save a repeatable site-specific multi-step action as a script. It is " +
                    "checked first (static rules and an AI check), then the user approves " +
                    "it once, so later runs need no approval. Use it only when the user " +
                    "asks to save the action or the same steps will clearly repeat; for a " +
                    "one-off action use the normal web tools, and for new ad-hoc code use " +
                    "web_script.",
                createScriptSchema(),
            ) { _, a ->
                executeCreateScript(session, userScripts, audit, auditSessionId, a, interpreter, taskProvider())
            }.let { tool ->
                Tool(
                    tool.uid, tool.group, tool.risk, tool.defaultName, tool.defaultDescription,
                    tool.schema, needsWorkspace = false,
                    previewFn = { _, a ->
                        "Save the script \"${a.str("name") ?: ""}\" after your approval."
                    },
                    run = tool.run,
                )
            },
            // Risk.READ/AUTO on purpose: an enabled saved script inside
            // its approved scope runs with no re-approval — that is the
            // point of approving it once at creation.
            webTool(
                "web.run_script", Risk.READ,
                "Run a saved entry the user already approved. The catalog is split by tag: " +
                    "intent entries are sequenced multi-step work — use them when the job has " +
                    "steps in an order. Motion entries are recorded human movements (swipe, " +
                    "drag, tap, hold, pinch, sequences) — use them when the job needs a real " +
                    "hand movement that clicking and scrolling cannot do. A recording is " +
                    "fixed and replays exactly; pass only cell, the start " +
                    "coordinate. If no saved entry fits, use the normal web " +
                    "tools; new ad-hoc code still goes through web_script and its approval. " +
                    "The app enforces the user's script scope setting (current page or " +
                    "current tab) for every entry and stops it when it leaves that scope. " + UntrustedContent.TOOL_RULE,
                runScriptSchema(userScripts),
            ) { _, a ->
                executeRunScript(session, userScripts, audit, auditSessionId, a)
            }.let { tool ->
                Tool(
                    tool.uid, tool.group, tool.risk, tool.defaultName, tool.defaultDescription,
                    tool.schema, needsWorkspace = false,
                    previewFn = { _, a ->
                        "Run the saved script \"${a.str("script") ?: ""}\"."
                    },
                    // The catalog of saved scripts is rebuilt on every
                    // send, so a script saved or edited a moment ago is
                    // offered with its current parameters and scope.
                    schemaProvider = { runScriptSchema(userScripts) },
                    run = tool.run,
                )
            },
            webTool(
                // READ/AUTO like the steps it sequences: every step
                // keeps its own checkpoint (fill permission,
                // sensitive click/Enter), so batching never widens
                // what one call may do — it only saves tool rounds.
                "web.batch", Risk.READ,
                "Run several page actions in order in one call, for example " +
                    "click three buttons, or fill a field then press Enter. " +
                    "Give 1 to 12 actions; the app runs them one by one in " +
                    "the order given, never at the same time, and stops at " +
                    "the first step that fails, naming its cause. Step names " +
                    "are this tool's own action names, not tool names: " +
                    "navigate(url), " +
                    "back, forward, reload, stop, read_page, find(query), " +
                    "get_text(ref), click(ref or cell), fill(ref, text), " +
                    "select(ref, values), scroll(direction, amount), key(keys), " +
                    "wait(seconds), drag(from, to), " +
                    "swipe(from, direction). " + CELL_GUIDE + " " +
                    "Intermediate step results are compacted summaries, " +
                    "not full snapshots: each step line keeps its outcome, " +
                    "note and state lines (including popup, download and " +
                    "overlay lines when present), labels any excerpt, and " +
                    "gives a marker to read the full held step result " +
                    "through web_get_text where one is held. A get_text " +
                    "step likewise shows a labelled excerpt with a marker " +
                    "for its full text. Only the final page is shown in " +
                    "full (when the last step is get_text, its full text " +
                    "result is shown instead). If Quick batch action is " +
                    "on in Browser settings, the actions run back to back " +
                    "and the page is settled and checked once after the " +
                    "last action; approval prompts and quick checks (the " +
                    "element exists, filled text landed) still run at " +
                    "each step, and a failure names its step. Use " +
                    "separate calls when you need to inspect the page " +
                    "between actions, and for screenshot, zoom, upload, " +
                    "tabs, scripts. " + UntrustedContent.TOOL_RULE,
                batchSchema(),
            ) { _, a -> executeBatch(session, a, actionChecker) },
        )
        fun member(uid: String) = members.first { it.uid == uid }
        val grouped = listOf(
            groupedTool(
                uid = "web.url",
                example = "{\"action\":\"current_tab\",\"url\":\"https://example.com\"}",
                group = ToolGroup.WEB,
                name = "web_url",
                description = "Open a web page by URL in the browser — the real page, with login, JavaScript, elements and actions (web_search/fetch_url only read quick public content outside the browser). Pick exactly one action: " +
                    "current_tab opens the page in the current AI tab, replacing what is there (needs url); " +
                    "new_tab opens a new AI tab so the current page stays open (url optional; leave it empty for a blank tab). " +
                    "Start here when no page is open yet; the browsing session opens automatically on your first web tool call. " +
                    "Use a full https:// URL; a URL without a scheme is treated as https://. " +
                    "Returns the page as a list of elements with reference numbers. " +
                    SNAPSHOT_GUIDE + " " + POPUP_LINE,
                schema = schema {
                    str("action", "Which action to run: current_tab or new_tab.", required = true,
                        enum = listOf("current_tab", "new_tab"))
                    str("url", "The page to open, e.g. https://example.com. Required for current_tab; optional for new_tab (empty = blank tab).")
                },
                needsWorkspace = false,
                actions = listOf(
                    member("web.navigate").asAction("current_tab", listOf("url")),
                    member("web.new_tab").asAction("new_tab", emptyList(), setOf("url")),
                ),
                errorResult = ::webError,
            ),
            groupedTool(
                uid = "web.navigation",
                example = "{\"action\":\"back\"}",
                group = ToolGroup.WEB,
                name = "web_navigation",
                description = "Move within the current tab's history and loading state. " +
                    "Pick exactly one action, with no other parameters: " +
                    "back goes to the previous page; forward goes to the next page after going back; " +
                    "reload reloads the current page; stop stops loading and returns the page as it is now. " +
                    "Every action returns the page as a list of elements with reference numbers. " +
                    "To open a different address, use web_url instead. " + POPUP_LINE,
                schema = schema {
                    str("action", "Which action to run: back, forward, reload or stop.", required = true,
                        enum = listOf("back", "forward", "reload", "stop"))
                },
                needsWorkspace = false,
                actions = listOf(
                    member("web.back").asAction("back", emptyList(), emptySet()),
                    member("web.forward").asAction("forward", emptyList(), emptySet()),
                    member("web.reload").asAction("reload", emptyList(), emptySet()),
                    member("web.stop").asAction("stop", emptyList(), emptySet()),
                ),
                errorResult = ::webError,
            ),
        )
        val middle = members.filter {
            it.uid !in setOf(
                "web.navigate", "web.new_tab", "web.back", "web.forward",
                "web.reload", "web.stop", "web.list_tabs", "web.switch_tab",
                "web.close_tab",
            )
        }
        val webTab = groupedTool(
            uid = "web.tab",
            example = "{\"action\":\"list\"}",
            group = ToolGroup.WEB,
            name = "web_tab",
            description = "Work with the AI tabs shared with you. Pick exactly one action: " +
                "list glances over the AI tabs — title, domain, which is active, which is blank, no page content " +
                "(tabs the user opened themselves are private and never listed, not even as a count); " +
                "switch goes to another AI tab (needs tab_id, from the list action) and returns its page snapshot; " +
                "close closes an AI tab (needs tab_id; the user must always confirm) and returns the snapshot of the tab that becomes active. " +
                "To open a page in a new tab, use web_url action \"new_tab\" instead.",
            schema = schema {
                str("action", "Which action to run: list, switch or close.", required = true,
                    enum = listOf("list", "switch", "close"))
                str("tab_id", "switch/close: id of the AI tab, from the list action.")
            },
            needsWorkspace = false,
            actions = listOf(
                member("web.list_tabs").asAction("list", emptyList(), emptySet()),
                member("web.switch_tab").asAction("switch", listOf("tab_id")),
                member("web.close_tab").asAction("close", listOf("tab_id")),
            ),
            errorResult = ::webError,
        )
        // Offer order: web_url, web_navigation, the page tools, web_tab
        // where the tab tools sat, then scripts and batch.
        val scriptAt = middle.indexOfFirst { it.uid == "web.script" }
        return grouped + middle.take(scriptAt) + webTab + middle.drop(scriptAt)
    }

    // ---------- Tab actions: own snapshot, own error (12/12/2026) ----------

    internal suspend fun executeNewTab(session: BrowserSessionGateway, url: String?): String =
        renderSnapshotForModel(session.newTab(url?.trim()?.takeIf { it.isNotEmpty() }))

    internal suspend fun executeListTabs(session: BrowserSessionGateway): String {
        val snap = session.listTabs()
        if (!snap.ok) return renderSnapshotForModel(snap)
        val tabs = snap.tabs ?: emptyList()
        val header = buildString {
            append("ok=true effect=read presentation=${snap.presentation} url=${snap.url.take(300)} title=\"${snap.title.take(200)}\" changed=false")
            if (!snap.note.isNullOrBlank()) append("\n").append(snap.note)
            if (snap.stateLine.isNotBlank()) append("\n").append(snap.stateLine)
        }
        return header + "\n" + LongContent.page(
            label = "AI tab list (${tabs.size} tabs)",
            text = renderTabs(tabs),
            continuation = ContinuationCall("web_tab", "\"action\":\"list\","),
            noScopeNote = "Call web_tab action 'list' again.",
            untrusted = UntrustedKind.WEB,
        )
    }

    internal suspend fun executeSwitchTab(session: BrowserSessionGateway, id: String): String =
        renderSnapshotForModel(session.switchTab(id))

    internal suspend fun executeCloseTab(session: BrowserSessionGateway, id: String): String =
        renderSnapshotForModel(session.closeTab(id))

    // ---------- Result shapes ----------

    /**
     * Brief §3 header + the real state line + snapshot text.
     * ok/changed alone are just an acknowledgement; the note (what
     * the action did) and state line (loaded/still loading, tab on
     * screen, element counts, empty-snapshot reason) say what the
     * situation actually is (Duy, 12/12/2026).
     */
    internal fun renderSnapshot(snapshot: Snapshot, tabs: List<TabInfo>? = null): String {
        val effectiveTabs = tabs ?: snapshot.tabs
        return buildString {
            val effectiveOk = snapshot.ok && snapshot.effect != "refused"
            append("ok=$effectiveOk")
            append(" effect=${snapshot.effect}")
            append(" presentation=${snapshot.presentation}")
            append(" url=${snapshot.url.take(300)}")
            if (snapshot.url.length > 300) {
                append(" [address cut for length: ${snapshot.url.length} characters in full]")
            }
            // Title and address are page-controlled: keep them on
            // the header line, quotes and tag-like text escaped.
            append(
                " title=\"" + UntrustedContent.escape(
                    snapshot.title.take(200)
                        .replace("\\", "\\\\").replace("\"", "'")
                        .replace("\n", " ").replace("\r", " "),
                ) + "\"",
            )
            if (snapshot.title.length > 200) {
                append(" [title cut for length: ${snapshot.title.length} characters in full]")
            }
            if (snapshot.error != null) append(" error=\"${snapshot.error}\"")
            append(" changed=${snapshot.changed}")
            if (!snapshot.note.isNullOrBlank()) append("\n").append(snapshot.note)
            if (snapshot.stateLine.isNotBlank()) append("\n").append(snapshot.stateLine)
            append("\n")
            // The snapshot body (elements, page text, tab titles)
            // is page content: wrapped as untrusted data. The
            // header, note and state lines above are app text.
            val body = buildString {
                append(
                    LONG_BLOCK_PLACEHOLDER.replace(snapshot.text) {
                        "[stored copy held by the app; read it through the marker " +
                            "in the model-facing snapshot]"
                    },
                )
                if (effectiveTabs != null) {
                    if (isNotEmpty()) append("\n")
                    append(renderTabs(effectiveTabs))
                }
            }
            append(
                if (body.isBlank()) body
                else UntrustedContent.wrap(UntrustedKind.WEB, body),
            )
        }
    }

    /**
     * Model-facing snapshot: long-block placeholders become real
     * markers (audit item 4). The held copy is scoped to this
     * conversation and agent; a placeholder whose block is missing
     * (a removed delta line) or cannot be held says so plainly
     * instead of leaking the placeholder token.
     */
    internal suspend fun renderSnapshotForModel(
        snapshot: Snapshot,
        tabs: List<TabInfo>? = null,
    ): String {
        var text = snapshot.text
        for (block in snapshot.longBlocks) {
            if (block.placeholder !in text) continue
            val entry = LongContent.hold(
                label = block.label,
                text = block.text,
                continuation = ContinuationCall("web_get_text"),
                totalChars = block.totalChars,
                notHeldNote = block.notHeldNote,
                untrusted = UntrustedKind.WEB,
            )
            val replacement = if (entry != null) {
                "[stored copy: " + entry.continuation.render(entry.marker, 0) +
                    " to read it in full (${block.totalChars} characters)]"
            } else {
                "[the stored copy could not be held (no conversation scope); " +
                    "read the page text with web_get_text]"
            }
            text = text.replace(block.placeholder, replacement)
        }
        text = LONG_BLOCK_PLACEHOLDER.replace(text) {
            "[stored copy no longer available; read the page text with web_get_text]"
        }
        return renderSnapshot(snapshot.copy(text = text), tabs)
    }

    private val LONG_BLOCK_PLACEHOLDER = Regex("⟦long-block:[^⟧]*⟧")

    internal fun renderTabs(tabs: List<TabInfo>): String =
        BrowserGlance.render(
            tabs.map { Triple(it.id, it.url, it.title) },
            tabs.firstOrNull { it.isActive }?.id,
        )

    /**
     * Structured web error (Duy, 20/12/2026): every web-tool
     * failure starts ok=false so the repeated-error blocker and
     * the work display see it as an error. Plain-prose errors
     * used to read as successes and the agent looped.
     */
    internal fun webError(message: String): String =
        "ok=false effect=refused error=\"" +
            message.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ") + "\""

    /** Brief §2: stale ref → readable error, never a crash. */
    internal fun staleRefMessage(ref: Int): String = webError(
        "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
    )

    internal fun lockedLabel(kind: String): String = when (kind) {
        "otp" -> "One-time code"
        "payment" -> "Payment"
        "identity" -> "Identity document"
        else -> "Password"
    }

    /** Masking note for a capture caption, limit stated plainly. */
    internal fun maskingNote(masked: Int, uninspectableFrames: Int): String =
        buildString {
            if (masked > 0) {
                append(" $masked sensitive field(s) were covered before capture.")
            }
            if (uninspectableFrames > 0) {
                append(
                    " $uninspectableFrames embedded frame(s) from another " +
                        "site could not be checked for sensitive fields, " +
                        "so a sensitive field inside one would not be covered.",
                )
            }
        }

    internal fun lockedDescription(kind: String): String = when (kind) {
        "otp" -> "Locked one-time-code field"
        "payment" -> "Locked payment field"
        "identity" -> "Locked identity-document field"
        else -> "Locked password field"
    }

    internal fun describeElement(el: DistilledElement): String =
        el.label.takeIf { it.isNotEmpty() } ?: el.role

    // ---------- web.navigate ----------

    /**
     * https only (scheme-less → https://); other schemes refused with a
     * readable error. Site approval is NOT checked here — the session
     * suspends on the approval dialog for an unapproved host (brief
     * §5.5: approve once / approve for this task / never), which a
     * tool-level message gate could never complete.
     */
    internal suspend fun executeNavigate(
        session: BrowserSessionGateway,
        rawUrl: String?,
    ): String {
        val url = normalizeNavigateUrl(rawUrl)
            ?: return webError("Give a valid https:// URL to open.")
        try {
            URI(url).host?.lowercase()
        } catch (e: Exception) {
            null
        } ?: return webError("Could not read a host from '$url'.")
        return renderSnapshotForModel(session.navigate(url))
    }

    /**
     * Scheme-less → https://; http:// and every other scheme refused
     * (null). A bare "scheme:" with no "//" (javascript:, mailto:,
     * data:) is refused too; host:port ("example.com:8080") is NOT a
     * scheme — the part before ":" contains a dot. "localhost:8080"
     * looks like a scheme and is refused; the model can retry with an
     * explicit https:// URL.
     */
    internal fun normalizeNavigateUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("//")) return "https:$trimmed"
        val schemeWithSlashes = Regex("""^([A-Za-z][A-Za-z0-9+.-]*)://""").find(trimmed)
        if (schemeWithSlashes != null) {
            if (!schemeWithSlashes.groupValues[1].equals("https", ignoreCase = true)) return null
            return trimmed
        }
        val bareScheme = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):""").find(trimmed)
        if (bareScheme != null && '.' !in bareScheme.groupValues[1]) return null
        if (trimmed.contains("://")) return null
        return "https://$trimmed"
    }

    // ---------- web.get_text / web.fill ----------

    /**
     * Content tool (audit item 4): the full text is held and sent
     * about 20,000 characters at a time. A marker reads the held
     * copy (from a partial result or a snapshot long block) and
     * says it is the stored copy; a ref or no ref reads the live
     * page. Errors keep their ok=false shape and are never paged.
     */
    internal suspend fun executeGetText(
        session: BrowserSessionGateway,
        ref: Int?,
        marker: String? = null,
        offset: Int = 0,
    ): String {
        val cleanMarker = marker?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanMarker != null) {
            return try {
                LongContent.continuePage(cleanMarker, offset)
            } catch (e: ToolException) {
                webError(e.message ?: "Unknown marker.")
            }
        }
        if (ref != null) {
            session.currentRefs().firstOrNull { it.ref == ref } ?: return staleRefMessage(ref)
        }
        val text = session.getText(ref)
        if (text.startsWith("ok=false") || ApprovalText.classificationOf(text) != null) {
            return text
        }
        val label = if (ref != null) "text of element ref $ref" else "page text"
        val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
        return "$label: ${text.length} characters, $lines lines.\n" + LongContent.page(
            label = label,
            text = text,
            continuation = ContinuationCall("web_get_text"),
            noScopeNote = "Read one element by ref, or scroll and read again.",
            untrusted = UntrustedKind.WEB,
        )
    }

    /** Downloaded text, paged like any long content (audit item 4). */
    internal suspend fun executeReadDownload(
        session: BrowserSessionGateway,
        downloadId: String?,
        marker: String? = null,
        offset: Int = 0,
    ): String {
        val cleanMarker = marker?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanMarker != null) {
            return try {
                LongContent.continuePage(cleanMarker, offset)
            } catch (e: ToolException) {
                webError(e.message ?: "Unknown marker.")
            }
        }
        val id = downloadId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return webError(
                "Missing parameter 'download_id' (or give a marker from a partial result).",
            )
        val text = session.readDownload(id)
        if (text.startsWith("ok=false") || ApprovalText.classificationOf(text) != null) {
            return text
        }
        // Status reports are short and complete as they are.
        if (text.startsWith("Download ") || text.startsWith("Downloaded file ") ||
            text.startsWith("Downloads are not available") ||
            text.startsWith("The downloaded file ") || text.startsWith("Could not read ")
        ) {
            return text
        }
        val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
        return "Downloaded text: ${text.length} characters, $lines lines.\n" + LongContent.page(
            label = "downloaded file text",
            text = text,
            continuation = ContinuationCall("web_read_download"),
            noScopeNote = "Read the download again; it does not change.",
            untrusted = UntrustedKind.DOWNLOAD,
        )
    }

    internal fun identityOf(element: DistilledElement): FieldIdentity =
        FieldIdentity(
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

    private fun hostOf(session: BrowserSessionGateway): String =
        runCatching { URI(session.currentUrl()).host?.lowercase() }
            .getOrNull().orEmpty()

    internal suspend fun fillGate(
        session: BrowserSessionGateway,
        items: List<FillApprovalItem>,
        formApproval: Boolean = false,
        preApproved: List<FormFillApproval> = emptyList(),
    ): String? {
        if (items.isEmpty()) return null
        val host = hostOf(session)
        val rules = session.fieldFillingRules()
        val granted = session.hasFillGrant(host)
        val results = items.map {
            FieldFillingRules.decide(it.identity, rules, granted)
        }
        items.zip(results).firstOrNull {
            it.second.decision == FillGateDecision.LOCKED
        }?.let { (item, _) ->
            return webError(
                "That field is locked " +
                    "(${lockedLabel(item.identity.lockedKind ?: "password")}). " +
                    "Password, one-time-code, payment and identity fields " +
                    "cannot be filled.",
            )
        }
        results.firstOrNull { it.decision == FillGateDecision.NEVER }
            ?.let {
                return ApprovalText.systemDenied(
                    "Your field filling rule says never fill " +
                        "\"${it.rule?.label ?: "this field"}\".",
                )
            }
        if (preApproved.any { approval ->
                items.all { approval.covers(host, it) }
            }
        ) {
            return null
        }
        if (results.all { it.decision == FillGateDecision.ALLOW }) {
            return null
        }
        val actionLabel = if (formApproval || items.size > 1) {
            "Fill this form on ${host.ifBlank { "this site" }}"
        } else {
            "Fill field \"${items.single().identity.displayLabel}\" " +
                "on ${host.ifBlank { "this site" }}"
        }
        val detail = if (items.size > 1) {
            ApprovalContent.formFillDetail(host, items)
        } else {
            ApprovalContent.fillDetail(
                host, items.single().identity.displayLabel,
                items.single().value,
            )
        }
        return session.requestFillApproval(
            host, actionLabel, detail, items,
            formApproval = formApproval || items.size > 1,
        ).resultText()
    }

    internal suspend fun executeFill(
        session: BrowserSessionGateway,
        ref: Int,
        text: String,
        preApproved: List<FormFillApproval> = emptyList(),
    ): String {
        val fresh = session.freshRef(ref)
        if (fresh != null && !fresh.exists) return staleRefMessage(ref)
        val entry = fresh?.entry
            ?: session.currentRefs().firstOrNull { it.ref == ref }
            ?: return staleRefMessage(ref)
        fillGate(
            session,
            listOf(FillApprovalItem(identityOf(entry.element), text)),
            preApproved = preApproved,
        )?.let { return it }
        return renderSnapshotForModel(session.fill(ref, text))
    }

    internal suspend fun executeUpload(
        session: BrowserSessionGateway,
        path: String,
    ): String {
        val host = hostOf(session)
        val fileName = path.substringAfterLast('/').ifBlank { path }
        session.requestUploadApproval(host, fileName)
            .resultText()?.let { return it }
        return renderSnapshotForModel(session.upload(path))
    }

    // ---------- Sensitive-action checkpoint (click / select / Enter) ----------

    /** Host + path of the current page, no query (may carry tokens). */
    private fun pageHostAndPath(session: BrowserSessionGateway): Pair<String, String> {
        val uri = runCatching { URI(session.currentUrl()) }.getOrNull()
        return (uri?.host?.lowercase().orEmpty()) to (uri?.path.orEmpty())
    }

    /**
     * Secret-free action context from one snapshot element: label,
     * role/type, autocomplete, form destination, money nearby, and
     * the field kinds sharing its form. Field values never enter.
     */
    private fun actionContext(
        session: BrowserSessionGateway,
        action: String,
        entry: RefEntry?,
        labelOverride: String? = null,
    ): ActionContext {
        val (host, path) = pageHostAndPath(session)
        val el = entry?.element
        val refs = session.currentRefs()
        val sameForm = if (el != null && el.formKey.isNotBlank()) {
            refs.map { it.element }
                .filter { it.formKey == el.formKey }
        } else {
            emptyList()
        }
        val kinds = sameForm.map { field ->
            field.sensitiveKind ?: WebConventionTable.fieldKind(
                field.type, field.autocomplete, field.label,
            )
        }.toSet()
        return ActionContext(
            host = host,
            action = action,
            label = labelOverride ?: el?.label.orEmpty(),
            role = el?.role.orEmpty(),
            type = el?.type.orEmpty(),
            autocomplete = el?.autocomplete.orEmpty(),
            formAction = el?.formAction.orEmpty(),
            pagePath = path,
            nearbyAmount = el?.nearbyAmount.orEmpty().ifBlank {
                WebConventionTable.amountIn(el?.context.orEmpty()).orEmpty()
            },
            sameFormFieldKinds = kinds,
            inForm = el?.formKey?.isNotBlank() == true,
        )
    }

    private fun tapActionContext(
        session: BrowserSessionGateway,
        action: String,
        target: TapTarget,
    ): ActionContext {
        val (host, path) = pageHostAndPath(session)
        return ActionContext(
            host = host,
            action = action,
            label = target.label,
            role = target.role,
            type = target.type,
            autocomplete = target.autocomplete,
            formAction = target.formAction,
            pagePath = path,
            nearbyAmount = target.nearbyAmount,
            sameFormFieldKinds = target.sameFormFieldKinds,
            inForm = target.inForm,
        )
    }

    /**
     * Checkpoint shared by web.click and web.select: resolve the
     * ref against the latest snapshot, classify the action with
     * the convention table, and apply the group rule (ordinary
     * runs inside granted rights, sensitive asks, gray goes to
     * the AI checker). Returns the refusal text when the action
     * must not run, null when it may proceed. An unknown ref is
     * left for the session, which reports it as before.
     */
    private suspend fun sensitiveCheckpoint(
        session: BrowserSessionGateway,
        ref: Int,
        extraLine: String? = null,
        action: String = "click",
        checker: ActionCheckerDeps? = null,
    ): String? {
        val fresh = session.freshRef(ref)
        if (fresh != null && !fresh.exists) return staleRefMessage(ref)
        val entry = fresh?.entry
            ?: session.currentRefs().firstOrNull { it.ref == ref } ?: return null
        val label = entry.element.label
        // A blank label can still be sensitive on a payment page
        // ("Continue"-style submit); show the role rather than "".
        val actionLabel = label.ifBlank { describeElement(entry.element) }
        return approvalCheckpoint(
            session,
            actionContext(session, action, entry),
            actionLabel,
            extraLine,
            checker,
        )
    }

    /**
     * The group rule (chunk 3):
     * - ORDINARY runs; SEND_SUBMIT runs inside the per-site send
     *   grant and asks when there is none (a new site always
     *   asks the user, never the checker instead).
     * - SENSITIVE asks every time; a send grant never covers it.
     * - GRAY goes to the AI checker when its switch is on. The
     *   checker never grants rights: "ordinary" still needs the
     *   send grant for a send-like control, "ask" and any
     *   error/timeout/unclear answer ask the user, "block" is a
     *   system denial. Switch off: gray asks the user directly.
     * Every checker verdict is written to the agent log.
     */
    private suspend fun approvalCheckpoint(
        session: BrowserSessionGateway,
        ctx: ActionContext,
        actionLabel: String,
        extraLine: String? = null,
        checker: ActionCheckerDeps? = null,
        // Drag/swipe only start on a control; they do not click
        // it, so a gray start point runs without the checker.
        // A sensitive or send label at the start still asks.
        grayAsks: Boolean = true,
    ): String? {
        val classification = GrayActionClassifier.classify(ctx)
        val host = ctx.host
        fun detail(): String = ApprovalContent.actionDetail(
            host, actionLabel, session.currentRefs(), extraLine,
        )
        return when (classification.kind) {
            ActionClass.ORDINARY -> null
            ActionClass.SENSITIVE ->
                session.requestSensitiveApproval(actionLabel, detail())
                    .resultText()
            ActionClass.SEND_SUBMIT ->
                session.requestSendApproval(host, actionLabel, detail())
                    .resultText()
            ActionClass.GRAY -> {
                if (!grayAsks) return null
                if (!session.actionCheckerEnabled() || checker == null) {
                    // Switch off (or no checker wired): gray asks
                    // the user directly, with the reason shown.
                    val why = if (checker == null) {
                        "This control could not be classified " +
                            "(${classification.reason}), so it needs " +
                            "your approval."
                    } else {
                        "This control could not be classified " +
                            "(${classification.reason}) and the action " +
                            "checker is off, so it needs your approval."
                    }
                    return session.requestSensitiveApproval(
                        actionLabel, detail() + "\n" + why,
                    ).resultText()
                }
                val verdict = GrayActionChecker.check(
                    ctx, classification, checker.interpreter::callModel,
                )
                checker.audit.log(
                    checker.auditSessionId(), "action_checker",
                    mapOf(
                        "host" to host,
                        "label" to ctx.label.take(120),
                        "action" to ctx.action,
                        "gray_reason" to classification.reason,
                        "decision" to verdict.decision.name.lowercase(),
                        "reason" to verdict.reason,
                    ),
                )
                when (verdict.decision) {
                    CheckerDecision.BLOCK ->
                        ApprovalText.systemDenied(verdict.reason)
                    CheckerDecision.ASK -> session.requestSensitiveApproval(
                        actionLabel,
                        detail() + "\nThe action checker could not " +
                            "classify this control as ordinary: " +
                            verdict.reason,
                    ).resultText()
                    CheckerDecision.ORDINARY -> {
                        // Ordinary, but rights are not the
                        // checker's to grant: a send-like control
                        // on a site with no send grant still asks.
                        val sendLike = ctx.type.lowercase() == "submit" ||
                            ctx.action == "enter" ||
                            (ctx.inForm && ctx.role.lowercase() == "button")
                        if (sendLike && !session.hasSendGrant(host)) {
                            session.requestSendApproval(
                                host, actionLabel, detail(),
                            ).resultText()
                        } else {
                            null
                        }
                    }
                }
            }
        }
    }

    /**
     * C4: one click tool, two ways to point. [ref] is the default
     * (structured click on a snapshot element); [x]/[y] is the
     * visual fallback — a real tap at a relative viewport point
     * (0..1000, the screenshot scale). Exactly one way per call.
     * Both go through the sensitive-action checkpoint: by ref label,
     * or by the label of what the point would hit, read fresh from
     * the page. A point on a locked field is refused like a locked
     * ref.
     */
    internal suspend fun executeClick(
        session: BrowserSessionGateway,
        ref: Int?,
        x: Int? = null,
        y: Int? = null,
        cell: String? = null,
        cellEcho: String? = null,
        checker: ActionCheckerDeps? = null,
    ): String {
        if (cell != null) {
            if (ref != null) return webError("Give either ref or a cell, not both. Use ref when the element is in the snapshot; use a cell for something you can see.")
            return when (val parsed = CellGrid.parse(cell)) {
                is CellGrid.Parsed.Error -> webError(parsed.cause)
                is CellGrid.Parsed.Ok -> {
                    // Bounded random deviation around the centre, human-like.
                    val dx = kotlin.random.Random.nextInt(-10, 11)
                    val dy = kotlin.random.Random.nextInt(-6, 7)
                    executeClick(session, null,
                        (parsed.centreX + dx).coerceIn(0, 1000),
                        (parsed.centreY + dy).coerceIn(0, 1000),
                        cellEcho = "cell ${cell.uppercase().replace(" ", "")}",
                        checker = checker)
                }
            }
        }
        if (ref != null && (x != null || y != null)) {
            return webError(
                "Give either ref or a point (x and y), not both. " +
                    "Use ref when the element is in the snapshot; use a point only as a visual fallback.",
            )
        }
        if (ref != null) {
            val fresh = session.freshRef(ref)
            if (fresh != null && !fresh.exists) return staleRefMessage(ref)
            val entry = fresh?.entry
                ?: session.currentRefs().firstOrNull { it.ref == ref }
            if (entry != null) {
                if (entry.element.isLocked) {
                    return webError(
                        "That field is locked (password, one-time code, " +
                            "payment or identity). Locked fields cannot " +
                            "be tapped — ask the user to type it.",
                    )
                }
                val valueEntry = if (
                    entry.element.type.lowercase() in VALUE_CLICK_TYPES
                ) {
                    entry
                } else {
                    session.currentRefs().firstOrNull { other ->
                        other.element.type.lowercase() in
                            setOf("checkbox", "radio") &&
                            other.element.label.isNotBlank() &&
                            other.element.label == entry.element.label &&
                            (entry.element.formKey.isBlank() ||
                                other.element.formKey == entry.element.formKey)
                    }
                }
                if (valueEntry != null) {
                    fillGate(
                        session,
                        listOf(
                            FillApprovalItem(
                                identityOf(valueEntry.element), "toggle",
                            ),
                        ),
                    )?.let { return it }
                }
            }
            sensitiveCheckpoint(session, ref, checker = checker)
                ?.let { return it }
            return renderSnapshotForModel(session.click(ref))
        }
        if (x == null || y == null) {
            return webError(
                "Give ref (the element's reference number from the snapshot), " +
                    "or a cell containing the target object's centre, " +
                    "for example {\"cell\":\"E11\"}, " +
                    "from the latest screenshot.",
            )
        }
        if (!isValidRelativePoint(x, y)) {
            return webError("Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height.")
        }
        val target = try {
            session.tapTargetAt(x, y)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return webError("Could not tap that point: ${e.message ?: e.javaClass.simpleName}")
        }
        if (target.locked) {
            return webError(
                "That point is on a locked field (password, one-time code or payment). " +
                    "Locked fields cannot be tapped — ask the user to type it.",
            )
        }
        if (target.type.lowercase() in VALUE_CLICK_TYPES) {
            fillGate(
                session,
                listOf(FillApprovalItem(target.identity, "toggle")),
            )?.let { return it }
        }
        approvalCheckpoint(
            session, tapActionContext(session, "click", target),
            target.label.ifBlank { cellEcho ?: "Tap on the page" },
            checker = checker,
        )?.let { return it }
        val echo = listOfNotNull(
            cellEcho,
            target.label.takeIf { it.isNotBlank() }?.let { "\"${it.take(120)}\"" },
        ).joinToString(" ").ifBlank { null }
        return renderSnapshotForModel(session.clickPoint(x, y, echo))
    }

    internal suspend fun executeSelect(
        session: BrowserSessionGateway,
        ref: Int,
        values: List<String>,
        checker: ActionCheckerDeps? = null,
        preApproved: List<FormFillApproval> = emptyList(),
    ): String {
        val fresh = session.freshRef(ref)
        if (fresh != null && !fresh.exists) return staleRefMessage(ref)
        val entry = fresh?.entry
            ?: session.currentRefs().firstOrNull { it.ref == ref }
            ?: return staleRefMessage(ref)
        fillGate(
            session,
            listOf(
                FillApprovalItem(
                    identityOf(entry.element), values.joinToString(", "),
                ),
            ),
            preApproved = preApproved,
        )?.let { return it }
        sensitiveCheckpoint(
            session, ref,
            extraLine = "Choice: " + ApprovalContent.maskSensitiveText(
                values.joinToString(", "),
            ),
            action = "select",
            checker = checker,
        )?.let { return it }
        return renderSnapshotForModel(session.select(ref, values))
    }

    /**
     * Enter submits: on a payment-looking page it is sensitive and
     * asks every time; elsewhere it is a send/submit, asked once per
     * site with Always allow. Other keys (Tab, Escape, …) never ask.
     */
    internal suspend fun executeKey(
        session: BrowserSessionGateway,
        keys: String,
        checker: ActionCheckerDeps? = null,
    ): String {
        val focused = runCatching { session.focusedField() }.getOrNull()
        if (focused?.isLocked == true && !KeyGate.isEscape(keys)) {
            return webError(
                "That field is locked (password, one-time code, " +
                    "payment or identity), so keys were not sent. " +
                    "Ask the user to type it.",
            )
        }
        if (KeyGate.changesValue(keys)) {
            val identity = focused ?: FieldIdentity(type = "unknown")
            val focusedType = identity.type.lowercase()
            if (keys.trim() == " " &&
                focusedType in setOf("button", "submit", "a", "link")
            ) {
                val (host, path) = pageHostAndPath(session)
                approvalCheckpoint(
                    session,
                    ActionContext(
                        host = host, action = "click",
                        label = identity.displayLabel,
                        type = focusedType, pagePath = path,
                    ),
                    identity.displayLabel,
                    checker = checker,
                )?.let { return it }
            } else {
                fillGate(
                    session,
                    listOf(FillApprovalItem(identity, "key: $keys")),
                )?.let { return it }
            }
        }
        if (keys.trim().equals("Enter", ignoreCase = true)) {
            val (host, path) = pageHostAndPath(session)
            val actionLabel = "Press Enter to submit on ${host.ifBlank { "this site" }}"
            // Enter is not aimed at a known control; the context
            // is the page's field kinds and any amount shown.
            // No field value enters the context or the checker.
            val refs = session.currentRefs()
            val ctx = ActionContext(
                host = host,
                action = "enter",
                label = "",
                pagePath = path,
                nearbyAmount = refs.firstNotNullOfOrNull {
                    it.element.nearbyAmount.takeIf { amount ->
                        amount.isNotBlank()
                    }
                }.orEmpty(),
                sameFormFieldKinds = refs.map { entry ->
                    entry.element.sensitiveKind
                        ?: WebConventionTable.fieldKind(
                            entry.element.type,
                            entry.element.autocomplete,
                            entry.element.label,
                        )
                }.toSet(),
                inForm = refs.any { it.element.formKey.isNotBlank() },
            )
            approvalCheckpoint(
                session, ctx, actionLabel, checker = checker,
            )?.let { return it }
        }
        return renderSnapshotForModel(session.key(keys))
    }

    // ---------- web.scroll ----------

    /**
     * Scroll argument shape (Duy, 23/12/2026): exactly one of
     * direction up/down (amount optional) or target_y absolute.
     * Returns the specific cause, or null when runnable.
     */
    internal fun validateScrollArgs(
        direction: String?,
        amount: Int?,
        targetY: Int?,
    ): String? {
        val dir = direction?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return when {
            targetY != null && dir != null ->
                "Give either direction or target_y, not both. " +
                    "target_y already decides the direction from the current y."
            targetY != null && amount != null ->
                "Give target_y on its own, without amount. " +
                    "The app computes the distance from the current y."
            targetY != null && targetY < 0 ->
                "target_y cannot be negative. Give the absolute page y, 0 or more."
            targetY != null -> null
            dir == null ->
                "Choose one of three: direction \"down\", direction \"up\", " +
                    "or target_y, the absolute page y to scroll to."
            dir !in setOf("up", "down") ->
                "Scroll direction must be up or down, or give target_y instead."
            amount != null && amount < 0 ->
                "Scroll amount cannot be negative."
            else -> null
        }
    }

    internal suspend fun executeScroll(
        session: BrowserSessionGateway,
        direction: String?,
        amount: Int?,
        targetY: Int?,
    ): String {
        validateScrollArgs(direction, amount, targetY)?.let { return webError(it) }
        return if (targetY != null) {
            renderSnapshotForModel(session.scrollToY(targetY))
        } else {
            renderSnapshotForModel(
                session.scroll(direction!!.trim().lowercase(), amount),
            )
        }
    }

    // ---------- web.screenshot ----------

    /**
     * C2: capture the viewport, save it through the attached-image
     * path (already standardised to width 784 by the driver; JPEG 92 — [saveImage]), and attach it
     * to this tool call so the runner sends it to the model in a
     * message right after the result. Every failure names its real
     * cause; there is no bare "could not" for the model to guess at.
     */
    internal suspend fun executeScreenshot(
        session: BrowserSessionGateway,
        saveImage: suspend (ByteArray) -> String?,
        attach: suspend (String) -> Boolean,
    ): String {
        val capture = try {
            session.screenshot()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return webError("Could not take a screenshot: ${e.message ?: e.javaClass.simpleName}")
        }
        if (capture.bytes.isEmpty()) {
            return webError("Could not take a screenshot: the page view returned an empty image.")
        }
        val path = saveImage(capture.bytes)
            ?: return webError("Could not take a screenshot: the captured image could not be saved.")
        if (!attach(path)) {
            return webError("Could not take a screenshot: the image could not be attached to the tool result.")
        }
        return buildString {
            append("Screenshot attached. " + UntrustedContent.IMAGE_RULE + " ")
            append("Columns A-O across the top, ")
            append("rows 1-27 down the left; name a cell by column and row, ")
            append("for example C10.\n")
            append("Use the screenshot to understand the page context unless a visual target ")
            append("must be clicked, tapped, dragged, or otherwise located on the grid. ")
            append("When a target location is required:\n")
            append("Step 1: locate the target object's centre point.\n")
            append("Step 2: select the grid cell containing that point.\n")
            append("Step 3: before calling the tool, check once more that the object's ")
            append("centre really belongs to the selected cell.\n")
            append("Example: {\"cell\":\"E11\"}. ")
            append("Zoom takes one cell or an area like A1:F5. Zoom only when the target is very small.")
            append(maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount))
        }
    }

    /**
     * Full-page overview: attach every composited image in order
     * and report tile y ranges, the capture limit when reached,
     * and where the page sits afterwards. Any save/attach failure
     * names the image it stopped at; images already attached stay
     * attached and the result says how many were sent.
     */
    internal suspend fun executeScreenshotFullPage(
        session: BrowserSessionGateway,
        saveImage: suspend (ByteArray) -> String?,
        attach: suspend (String) -> Boolean,
    ): String {
        val capture = try {
            session.screenshotFullPage()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return webError(
                "Could not take a full-page screenshot: " +
                    (e.message ?: e.javaClass.simpleName),
            )
        }
        if (capture.images.isEmpty() || capture.tiles.isEmpty()) {
            return webError(
                "Could not take a full-page screenshot: the page view returned no tiles.",
            )
        }
        var attached = 0
        for ((index, bytes) in capture.images.withIndex()) {
            val path = saveImage(bytes) ?: return webError(
                "Full-page image ${index + 1} of ${capture.images.size} could not be saved; " +
                    "$attached image(s) were attached before it.",
            )
            if (!attach(path)) {
                return webError(
                    "Full-page image ${index + 1} of ${capture.images.size} could not be " +
                        "attached to the tool result; $attached image(s) were attached before it.",
                )
            }
            attached++
        }
        return buildString {
            append(
                "Full-page overview attached: ${capture.images.size} image(s), " +
                    UntrustedContent.IMAGE_RULE + " " +
                    "${capture.tiles.size} numbered tile(s), page height " +
                    "${capture.pageHeightCss} CSS px, captured to y=${capture.capturedToYCss}. ",
            )
            append(
                "Tiles read left to right, then down to the next row. " +
                    "Tile positions cannot be clicked; to act in a tile, scroll with " +
                    "web_scroll target_y set to that tile's y, then call web_screenshot.\n",
            )
            append("Tiles: ")
            append(
                capture.tiles.joinToString(", ") { (number, yStart, yEnd) ->
                    "#$number y$yStart-$yEnd"
                },
            )
            append(".\n")
            if (capture.limitReached) {
                append(
                    "Capture stopped at the length limit: the page continues past " +
                        "y=${capture.capturedToYCss} and was not captured beyond it.\n",
                )
            }
            if (capture.finalYCss == capture.originalYCss) {
                append("Scroll position restored to y=${capture.finalYCss}.")
            } else {
                append(
                    "Scroll position is now y=${capture.finalYCss} " +
                        "(it was y=${capture.originalYCss} before capture).",
                )
            }
            append(maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount))
        }
    }

    internal suspend fun executeZoom(
        session: BrowserSessionGateway,
        cell: String,
        saveImage: suspend (ByteArray) -> String?,
        attach: suspend (String) -> Boolean,
    ): String {
        val region = CellGrid.parseZoom(cell.trim())
            ?: return webError("Cell \"$cell\" is outside the grid (columns A-O, rows 1-27). Zoom one cell like A4 or an area like A1:F5.")
        val capture = try { session.zoomRegion(region.col0, region.row0, region.col1, region.row1) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return webError("Could not zoom cell ${cell.uppercase()}: ${e.message ?: e.javaClass.simpleName}") }
        if (capture.bytes.isEmpty()) return webError("Could not zoom cell ${cell.uppercase()}: the page view returned an empty image.")
        val path = saveImage(capture.bytes) ?: return webError("Could not zoom cell ${cell.uppercase()}: the image could not be saved.")
        if (!attach(path)) return webError("Could not zoom cell ${cell.uppercase()}: the image could not be attached to the tool result.")
        val colRange = if (region.cols == 1) {
            "${region.colLabels.single()}"
        } else {
            "${region.colLabels.first()}-${region.colLabels.last()}"
        }
        val rowRange = if (region.rows == 1) {
            "${region.rowLabels.single()}"
        } else {
            "${region.rowLabels.first()}-${region.rowLabels.last()}"
        }
        return "Zoomed ${region.label} attached, enlarged. " +
            UntrustedContent.IMAGE_RULE + " Columns $colRange " +
            "across the top, rows $rowRange down the left — the same main " +
            "grid labels as the screenshot, no sub-grid.\n" +
            "Step 1: locate the target object's centre point.\n" +
            "Step 2: select the grid cell containing that point.\n" +
            "Step 3: before calling the tool, check once more that the object's " +
            "centre really belongs to the selected cell.\n" +
            "Example: {\"cell\":\"${region.centreName}\"}. " +
            maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount).trim()
    }

    internal suspend fun executeDrag(
        session: BrowserSessionGateway,
        from: String,
        to: String,
        checker: ActionCheckerDeps? = null,
    ): String {
        val start = when (val p = CellGrid.parse(from)) {
            is CellGrid.Parsed.Error -> return webError("Drag start: ${p.cause}")
            is CellGrid.Parsed.Ok -> p
        }
        val end = when (val p = CellGrid.parse(to)) {
            is CellGrid.Parsed.Error -> return webError("Drag end: ${p.cause}")
            is CellGrid.Parsed.Ok -> p
        }
        val target = try { session.tapTargetAt(start.centreX, start.centreY) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return webError("Could not drag from $from: ${e.message ?: e.javaClass.simpleName}") }
        if (target.locked) return webError("That drag starts on a locked field (password, one-time code, payment or identity), so it was not performed.")
        val destination = try { session.tapTargetAt(end.centreX, end.centreY) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return webError("Could not check the drag destination: ${e.message ?: e.javaClass.simpleName}") }
        if (destination.locked) return webError("That drag ends on a locked field (password, one-time code, payment or identity), so it was not performed.")
        val dragItems = listOf(target, destination)
            .filter { it.type.lowercase() in VALUE_CLICK_TYPES }
            .map { FillApprovalItem(it.identity, "drag") }
        if (dragItems.isNotEmpty()) {
            fillGate(session, dragItems)?.let { return it }
        }
        approvalCheckpoint(
            session, tapActionContext(session, "click", target),
            target.label.ifBlank { "Drag from $from to $to" },
            checker = checker, grayAsks = false,
        )?.let { return it }
        approvalCheckpoint(
            session, tapActionContext(session, "click", destination),
            destination.label.ifBlank { "Drag from $from to $to" },
            checker = checker, grayAsks = false,
        )?.let { return it }
        return renderSnapshotForModel(session.dragPoint(start.centreX, start.centreY, end.centreX, end.centreY, "from ${from.uppercase().replace(" ", "")} to ${to.uppercase().replace(" ", "")}"))
    }

    internal suspend fun executeSwipe(
        session: BrowserSessionGateway,
        from: String,
        direction: String,
        checker: ActionCheckerDeps? = null,
    ): String {
        val dir = direction.lowercase()
        if (dir !in setOf("up", "down", "left", "right")) {
            return webError("Swipe direction must be up, down, left or right.")
        }
        val start = when (val p = CellGrid.parse(from)) {
            is CellGrid.Parsed.Error -> return webError("Swipe start: ${p.cause}")
            is CellGrid.Parsed.Ok -> p
        }
        val target = try { session.tapTargetAt(start.centreX, start.centreY) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return webError("Could not swipe from $from: ${e.message ?: e.javaClass.simpleName}") }
        if (target.locked) return webError("That swipe starts on a locked field (password, one-time code, payment or identity), so it was not performed.")
        if (target.type.lowercase() in VALUE_CLICK_TYPES) {
            fillGate(
                session,
                listOf(FillApprovalItem(target.identity, "swipe")),
            )?.let { return it }
        }
        approvalCheckpoint(
            session, tapActionContext(session, "click", target),
            target.label.ifBlank { "Swipe $dir from $from" },
            checker = checker, grayAsks = false,
        )?.let { return it }
        return renderSnapshotForModel(session.swipePoint(start.centreX, start.centreY, dir, from.uppercase().replace(" ", "")))
    }

    // ---------- Verification screenshot after motion ----------

    /** Motion tools in the narrow trial: cell click, drag, swipe, scroll. */
    internal fun isVerificationMotion(uid: String, args: JsonObject): Boolean =
        when (uid) {
            "web.click" -> !args.str("cell").isNullOrBlank()
            "web.drag", "web.swipe", "web.scroll" -> true
            else -> false
        }

    /**
     * The chain condition, per run: the previous result sent an
     * image, and the current tool is a motion. Screenshot/zoom are
     * just one way the previous result sent an image; a motion
     * result carrying its verification screenshot is another, so a
     * screenshot -> click -> click chain keeps receiving images
     * instead of breaking after the first motion.
     */
    internal class VerificationScreenshotChain {
        private val previousResultSentImageByRun = mutableMapOf<String, Boolean>()

        fun isEligible(runKey: String, uid: String, args: JsonObject): Boolean =
            synchronized(previousResultSentImageByRun) {
                previousResultSentImageByRun[runKey] == true
            } && isVerificationMotion(uid, args)

        fun recordResult(runKey: String, sentImage: Boolean) {
            synchronized(previousResultSentImageByRun) {
                previousResultSentImageByRun[runKey] = sentImage
            }
        }
    }

    internal data class VerificationWaitOutcome(
        val quiet: Boolean,
        val waitedSeconds: Double,
        val checks: Int,
    )

    /**
     * Wait/check rhythm (Duy, 22/12/2026): wait the chosen interval,
     * check whether the page is quiet, repeat for the chosen number
     * of rechecks; if it never goes quiet, wait a final 3 seconds
     * and capture anyway, saying the page may still be changing.
     * Longest wait = interval x rechecks + 3 seconds.
     */
    internal suspend fun awaitVerificationPageQuiet(
        config: AutoScreenshotAfterMotionConfig,
        isQuiet: suspend () -> Boolean,
        delaySeconds: suspend (Double) -> Unit = { seconds ->
            delay((seconds * 1000).toLong())
        },
    ): VerificationWaitOutcome {
        val interval = AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(
            config.checkIntervalSeconds,
        )
        val rechecks = AutoScreenshotAfterMotionPolicy.normalizeRechecks(
            config.rechecks,
        )
        var waited = 0.0
        repeat(rechecks) { index ->
            delaySeconds(interval)
            waited += interval
            if (isQuiet()) {
                return VerificationWaitOutcome(true, waited, index + 1)
            }
        }
        delaySeconds(AutoScreenshotAfterMotionPolicy.FINAL_AWAIT_SECONDS)
        waited += AutoScreenshotAfterMotionPolicy.FINAL_AWAIT_SECONDS
        return VerificationWaitOutcome(isQuiet(), waited, rechecks)
    }

    internal fun formatVerificationSeconds(seconds: Double): String =
        if (seconds % 1.0 == 0.0) {
            seconds.toInt().toString()
        } else {
            seconds.toString()
        }

    /**
     * Attach the verification screenshot to a delivered motion
     * result. A capture failure never turns the motion into an
     * error: the result keeps its own outcome and gains the real
     * cause, so the model can call web_screenshot itself.
     */
    internal suspend fun appendVerificationScreenshot(
        session: BrowserSessionGateway,
        result: String,
        saveImage: suspend (ByteArray) -> String?,
        attach: suspend (String) -> Boolean,
        delaySeconds: suspend (Double) -> Unit = { seconds ->
            delay((seconds * 1000).toLong())
        },
    ): String {
        val config = session.autoScreenshotAfterMotionConfig()
        if (!config.enabled || !result.startsWith("ok=true")) return result
        val outcome = awaitVerificationPageQuiet(
            config = config,
            isQuiet = { session.verificationPageQuiet() },
            delaySeconds = delaySeconds,
        )
        val waited = formatVerificationSeconds(outcome.waitedSeconds)
        val capture = try {
            session.screenshot()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return result + "\nVerification screenshot could not be taken after " +
                "$waited seconds: ${e.message ?: e.javaClass.simpleName}. " +
                "Call web_screenshot if you still need to verify."
        }
        if (capture.bytes.isEmpty()) {
            return result + "\nVerification screenshot could not be taken after " +
                "$waited seconds: the page view returned an empty image. " +
                "Call web_screenshot if you still need to verify."
        }
        val path = saveImage(capture.bytes)
            ?: return result + "\nVerification screenshot could not be saved after " +
                "$waited seconds. Call web_screenshot if you still need to verify."
        if (!attach(path)) {
            return result + "\nVerification screenshot could not be attached after " +
                "$waited seconds. Call web_screenshot if you still need to verify."
        }
        val quietLine = if (outcome.quiet) {
            "page quiet after $waited seconds"
        } else {
            "page may still be changing after $waited seconds"
        }
        return result + "\nVerification screenshot attached ($quietLine; " +
            "columns A-O, rows 1-27). " + UntrustedContent.IMAGE_RULE +
            " Use it to verify this motion result " +
            "instead of calling web_screenshot again." +
            maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount)
    }


    // ---------- web.batch: sequential actions, one tool round ----------

    /** Actions web.batch may sequence; everything else keeps its own call. */
    internal val VALUE_CLICK_TYPES = setOf(
        "checkbox", "radio", "range", "date", "select",
    )

    internal val BATCH_ACTIONS = listOf(
        "navigate", "back", "forward", "reload", "stop", "read_page",
        "find", "get_text", "click", "fill", "select", "scroll",
        "key", "wait", "drag", "swipe",
    )

    internal const val BATCH_MAX_ACTIONS = 12

    /** JSON Schema for web.batch (hand-built: array of action objects). */
    internal fun batchSchema(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("actions", buildJsonObject {
                put("type", "array")
                put(
                    "description",
                    "1 to 12 actions, run in order. Each has an 'action' plus " +
                        "that action's own parameters.",
                )
                put("minItems", 1)
                put("maxItems", BATCH_MAX_ACTIONS)
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        fun prop(
                            name: String,
                            type: String,
                            desc: String,
                            enum: List<String>? = null,
                        ) {
                            put(name, buildJsonObject {
                                put("type", type)
                                put("description", desc)
                                if (enum != null) {
                                    put("enum", JsonArray(enum.map { JsonPrimitive(it) }))
                                }
                            })
                        }
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", JsonArray(BATCH_ACTIONS.map { JsonPrimitive(it) }))
                            put("description", "Which action to run at this step")
                        })
                        prop("url", "string", "navigate: page to open")
                        prop("query", "string", "find: word or phrase to look for")
                        prop("ref", "integer", "click/fill/select/get_text: reference number")
                        prop("marker", "string", "get_text: marker of held text to read")
                        prop("offset", "integer", "get_text: with marker, the character offset named")
                        prop("cell", "string", "click: cell containing the target object's centre, for example E11")
                        prop("text", "string", "fill: text to type")
                        put("values", buildJsonObject {
                            put("type", "array")
                            put("description", "select: option values to choose")
                            put("items", buildJsonObject { put("type", "string") })
                        })
                        prop("direction", "string", "scroll: up or down, instead of target_y; swipe: up, down, left or right")
                        prop("amount", "integer", "scroll with direction: pixels; leave empty for one screen")
                        prop("target_y", "integer", "scroll: absolute page y, instead of direction and amount")
                        prop("keys", "string", "key: keys to press, for example Enter")
                        prop("seconds", "integer", "wait: seconds to wait")
                        prop("from", "string", "drag: cell containing the centre of the object or handle; swipe: cell containing the swipe start point")
                        prop("to", "string", "drag: cell containing the intended drop point")
                    })
                    put("required", JsonArray(listOf(JsonPrimitive("action"))))
                })
            })
        })
        put("required", JsonArray(listOf(JsonPrimitive("actions"))))
    }

    /**
     * Sequential batch (Duy, 20/12/2026): many actions in one tool
     * round, run strictly in order — three clicks, or fill then
     * Enter, without a round each. Every step keeps its own
     * checkpoint, results are reported per step, and the first
     * failure stops the batch with its specific cause; later
     * steps are not run. Shape errors are caught before anything
     * runs, so a typo in step 5 never leaves steps 1-4 half-done
     * by surprise.
     *
     * Compaction is disclosed in the tool description (audit
     * item 5): intermediate steps are summaries with a marker to
     * the full held step result; only the final page is full.
     *
     * Quick batch action (user toggle, default off): steps run
     * back to back — action only, with approvals and cheap checks
     * (element exists, filled value read back) — and the
     * after-action settle / page check / snapshot runs once at
     * the end, including after a denial or failure, so the final
     * page shown is the settled one. Off: every step settles and
     * snapshots as before, with the last snapshot forced full
     * (the model only saw the earlier ones compacted).
     */
    internal suspend fun executeBatch(
        session: BrowserSessionGateway,
        args: JsonObject,
        checker: ActionCheckerDeps? = null,
    ): String {
        val raw = args["actions"] as? JsonArray
            ?: return webError("Give 'actions': a list of 1 to $BATCH_MAX_ACTIONS actions to run in order.")
        if (raw.isEmpty()) {
            return webError("Give at least one action in 'actions'.")
        }
        if (raw.size > BATCH_MAX_ACTIONS) {
            return webError(
                "A batch holds at most $BATCH_MAX_ACTIONS actions; " +
                    "you gave ${raw.size}. Split it into two batches.",
            )
        }
        val steps = mutableListOf<JsonObject>()
        for ((index, element) in raw.withIndex()) {
            val step = element as? JsonObject
                ?: return webError("Batch step ${index + 1} is not an action object.")
            validateBatchStep(step)?.let { cause ->
                return webError("Batch step ${index + 1}: $cause Nothing was run.")
            }
            steps += step
        }
        // One step has nothing to run back to back; it keeps the
        // ordinary per-step settle either way.
        val quick = steps.size > 1 && session.quickBatchActionEnabled()
        if (quick) session.beginQuickBatch()
        var quickSettled = false
        suspend fun finalPageAfterQuick(): String {
            quickSettled = true
            return try {
                renderSnapshotForModel(session.settleAfterQuickBatch())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                webError(
                    "The batch actions were delivered, but the final " +
                        "page check failed: " +
                        (e.message ?: e.javaClass.simpleName),
                )
            }
        }
        try {
            val lines = mutableListOf<String>()
            var lastResult = ""
            var lastAction = ""
            val formApprovals = mutableMapOf<String, FormFillApproval>()
            for ((index, step) in steps.withIndex()) {
                val action = step.str("action")?.trim()?.lowercase().orEmpty()
                lastAction = action
                val isLast = index == steps.lastIndex
                val result = try {
                    val refusal = if (action == "fill" || action == "select") {
                        preapproveBatchForm(
                            session, steps, index, formApprovals,
                        )
                    } else {
                        null
                    }
                    val preApproved = formApprovals.values.toList()
                    if (refusal != null) {
                        refusal
                    } else if (!quick && isLast) {
                        session.withFullFinalBatchSnapshot {
                            runBatchStep(session, step, checker, preApproved)
                        }
                    } else {
                        runBatchStep(session, step, checker, preApproved)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    webError(e.message ?: e.javaClass.simpleName)
                }
                lastResult = result
                lines += batchStepLine(
                    index = index,
                    action = action,
                    result = result,
                    intermediate = !isLast,
                )
                // An approval denial/timeout inside a step (audit
                // item 2) stops the batch like a failure, but the
                // result stays denied/neutral — not an error for
                // the lock. In quick mode the actions before it
                // still get their one settle + final page, appended
                // after the denial wording so its classification
                // (a prefix check) is unchanged.
                if (ApprovalText.classificationOf(result) != null) {
                    val finalPage = if (quick) finalPageAfterQuick() else null
                    return buildString {
                        append(result)
                        append(
                            "\nBatch stopped at step ${index + 1} of " +
                                "${steps.size} ($action); later steps " +
                                "were not run.",
                        )
                        if (lines.size > 1) {
                            append("\n")
                                .append(lines.dropLast(1).joinToString("\n"))
                        }
                        if (finalPage != null) {
                            append("\nFinal page:\n").append(finalPage)
                        }
                    }
                }
                if (result.startsWith("ok=false")) {
                    val cause = batchErrorCause(result)
                    val finalPage = if (quick) {
                        finalPageAfterQuick()
                    } else {
                        lastResult
                    }
                    return buildString {
                        append(
                            "ok=false effect=refused error=\"Batch " +
                                "stopped at step ",
                        )
                        append("${index + 1} of ${steps.size} ($action): ")
                        append(cause.replace("\"", "'"))
                        append(" Later steps were not run.\"\n")
                        append(lines.joinToString("\n"))
                        append("\nFinal page:\n").append(finalPage)
                    }
                }
            }
            val finalPage = if (quick) finalPageAfterQuick() else lastResult
            if (quick && finalPage.startsWith("ok=false")) {
                // Every step delivered, but the one final page
                // check failed (for example the batch landed on an
                // unapproved site and the user said no): that is
                // the batch outcome, with its specific cause.
                val cause = batchErrorCause(finalPage)
                return buildString {
                    append(
                        "ok=false effect=refused error=\"Batch steps " +
                            "were delivered, but the final page check " +
                            "failed: ",
                    )
                    append(cause.replace("\"", "'"))
                    append("\"\n")
                    append(lines.joinToString("\n"))
                    append("\nFinal page:\n").append(finalPage)
                }
            }
            return buildString {
                append("ok=true effect=batch steps=${steps.size} ")
                append(
                    "url=${session.currentUrl()} " +
                        "title=\"${session.currentTitle()}\"\n",
                )
                append(lines.joinToString("\n"))
                if (!quick && lastAction == "get_text") {
                    append("\nFinal result:\n")
                } else {
                    append("\nFinal page:\n")
                }
                append(finalPage)
            }
        } finally {
            if (quick && !quickSettled) session.cancelQuickBatch()
        }
    }

    /**
     * One step's line in the batch result. Intermediate results
     * are compacted, never silently: a get_text excerpt and a
     * summarized snapshot / plain-text result carry a marker to
     * the full held step result, or say plainly it could not be
     * held. The last step needs no marker — its result (or the
     * quick final page) follows in full.
     */
    private suspend fun batchStepLine(
        index: Int,
        action: String,
        result: String,
        intermediate: Boolean,
    ): String {
        val head = "Step ${index + 1} $action: "
        if (action == "get_text" && !result.startsWith("ok=false") &&
            ApprovalText.classificationOf(result) == null
        ) {
            // Shared long-content plumbing (audit item 4): the
            // step line is a labelled excerpt and the full text
            // is held behind a marker.
            val entry = LongContent.hold(
                label = "batch get_text step ${index + 1} text",
                text = result,
                continuation = ContinuationCall("web_get_text"),
            )
            val excerpt = result.replace("\n", " ").take(300)
            return head + "[untrusted excerpt of ${result.length} characters] " +
                excerpt + if (entry != null) {
                    " [full text held: " +
                        entry.continuation.render(entry.marker, 0) + "]"
                } else {
                    " [full text could not be held (no conversation " +
                        "scope); call web_get_text on its own for it]"
                }
        }
        val compact = compactStepResult(result)
        if (!intermediate || result.startsWith("ok=false") ||
            ApprovalText.classificationOf(result) != null
        ) {
            return head + compact
        }
        // Was anything actually omitted by the summary? A quick
        // step's short delivered line omits nothing; a snapshot
        // (Page:/delta section) or a long plain result does.
        val omittedSnapshot = result.lines().any { line ->
            line.startsWith("Page: ") ||
                line.startsWith("Page delta since") ||
                line.startsWith("No change since the previous snapshot")
        }
        val omittedPlain = !result.startsWith("ok=true") &&
            result.replace("\n", " ").length > 300
        if (!omittedSnapshot && !omittedPlain) return head + compact
        val entry = LongContent.hold(
            label = "batch step ${index + 1} $action result",
            text = result,
            continuation = ContinuationCall("web_get_text"),
        )
        val label = if (omittedSnapshot) {
            "[intermediate snapshot summarized"
        } else {
            "[excerpt of ${result.length} characters"
        }
        return head + compact + " " + label + if (entry != null) {
            "; full step result held: " +
                entry.continuation.render(entry.marker, 0) + "]"
        } else {
            "; full step result could not be held (no conversation " +
                "scope), so only this summary and the final page " +
                "are available]"
        }
    }

    /** Shape check for one step; returns the specific cause, or null when runnable. */
    internal fun validateBatchStep(step: JsonObject): String? {
        val action = step.str("action")?.trim()?.lowercase()
            ?: return "give an 'action' for this step."
        if (action !in BATCH_ACTIONS) {
            return "\"$action\" cannot run in a batch. Batch actions are: " +
                BATCH_ACTIONS.joinToString(", ") +
                ". Use its own tool for screenshot, zoom, upload, tabs and scripts."
        }
        fun missing(name: String) = "$action needs '$name'."
        return when (action) {
            "navigate" -> {
                val url = step.str("url")
                if (url.isNullOrBlank()) missing("url")
                else if (normalizeNavigateUrl(url) == null) {
                    "give a valid https:// URL to open."
                } else null
            }
            "find" -> if (step.str("query").isNullOrBlank()) missing("query") else null
            "get_text" -> {
                val ref = step.int("ref")
                val offset = step.int("offset")
                when {
                    ref != null && ref <= 0 -> "ref must be a positive reference number."
                    offset != null && offset < 0 -> "offset cannot be negative."
                    else -> null
                }
            }
            "click" -> {
                val ref = step.int("ref")
                val cell = step.str("cell")
                when {
                    ref != null && cell != null ->
                        "give either ref or a cell, not both."
                    ref == null && cell.isNullOrBlank() ->
                        "give ref, or a cell containing the target object's centre, " +
                            "for example {\"cell\":\"E11\"}."
                    ref != null && ref <= 0 -> "ref must be a positive reference number."
                    cell != null -> when (val parsed = CellGrid.parse(cell)) {
                        is CellGrid.Parsed.Error -> parsed.cause
                        is CellGrid.Parsed.Ok -> null
                    }
                    else -> null
                }
            }
            "fill" -> when {
                step.int("ref") == null -> missing("ref")
                (step.int("ref") ?: 0) <= 0 -> "ref must be a positive reference number."
                step.str("text") == null -> missing("text")
                else -> null
            }
            "select" -> when {
                step.int("ref") == null -> missing("ref")
                step.strList("values").isNullOrEmpty() -> missing("values")
                else -> null
            }
            "scroll" -> validateScrollArgs(
                step.str("direction"), step.int("amount"), step.int("target_y"),
            )
            "key" -> if (step.str("keys").isNullOrBlank()) missing("keys") else null
            "wait" -> {
                val seconds = step.int("seconds")
                when {
                    seconds == null -> missing("seconds")
                    seconds !in 0..30 -> "wait seconds must be between 0 and 30."
                    else -> null
                }
            }
            "drag" -> {
                val from = step.str("from")
                val to = step.str("to")
                when {
                    from.isNullOrBlank() -> missing("from")
                    to.isNullOrBlank() -> missing("to")
                    else -> when (val p = CellGrid.parse(from)) {
                        is CellGrid.Parsed.Error -> "drag start: ${p.cause}"
                        is CellGrid.Parsed.Ok -> when (val q = CellGrid.parse(to)) {
                            is CellGrid.Parsed.Error -> "drag end: ${q.cause}"
                            is CellGrid.Parsed.Ok -> null
                        }
                    }
                }
            }
            "swipe" -> {
                val from = step.str("from")
                val dir = step.str("direction")?.lowercase()
                when {
                    from.isNullOrBlank() -> missing("from")
                    dir !in setOf("up", "down", "left", "right") ->
                        "swipe direction must be up, down, left or right."
                    else -> when (val p = CellGrid.parse(from)) {
                        is CellGrid.Parsed.Error -> "swipe start: ${p.cause}"
                        is CellGrid.Parsed.Ok -> null
                    }
                }
            }
            else -> null
        }
    }

    internal suspend fun preapproveBatchForm(
        session: BrowserSessionGateway,
        steps: List<JsonObject>,
        fromIndex: Int,
        approvals: MutableMap<String, FormFillApproval>,
    ): String? {
        val refs = session.currentRefs().associateBy { it.ref }
        fun itemOf(step: JsonObject): FillApprovalItem? {
            val action = step.str("action")?.trim()?.lowercase()
            val ref = step.int("ref") ?: return null
            val entry = refs[ref] ?: return null
            val value = when (action) {
                "fill" -> step.str("text") ?: return null
                "select" -> step.strList("values")
                    ?.joinToString(", ") ?: return null
                else -> return null
            }
            return FillApprovalItem(identityOf(entry.element), value)
        }
        val first = itemOf(steps[fromIndex]) ?: return null
        val formKey = first.identity.formKey
        val items = mutableListOf<FillApprovalItem>()
        for (index in fromIndex..steps.lastIndex) {
            val step = steps[index]
            val action = step.str("action")?.trim()?.lowercase()
            if (action in setOf(
                    "navigate", "back", "forward", "reload",
                )
            ) {
                break
            }
            if (action == "key" &&
                step.str("keys")?.trim()
                    .equals("Enter", ignoreCase = true)
            ) {
                break
            }
            if (action != "fill" && action != "select") continue
            val item = itemOf(step) ?: continue
            if (item.identity.formKey != formKey) continue
            items += item
        }
        if (items.size <= 1) return null
        val host = hostOf(session)
        val existing = approvals[formKey]
        if (existing != null && items.all { existing.covers(host, it) }) {
            return null
        }
        fillGate(session, items, formApproval = true)
            ?.let { return it }
        approvals[formKey] = FormFillApproval(host, formKey, items)
        return null
    }

    private suspend fun runBatchStep(
        session: BrowserSessionGateway,
        step: JsonObject,
        checker: ActionCheckerDeps? = null,
        preApproved: List<FormFillApproval> = emptyList(),
    ): String = when (step.str("action")?.trim()?.lowercase()) {
        "navigate" -> executeNavigate(session, step.str("url"))
        "back" -> renderSnapshotForModel(session.back())
        "forward" -> renderSnapshotForModel(session.forward())
        "reload" -> renderSnapshotForModel(session.reload())
        "stop" -> renderSnapshotForModel(session.stopLoading())
        "read_page" -> renderSnapshotForModel(session.readPage())
        "find" -> renderSnapshotForModel(session.find(step.reqStr("query")))
        "get_text" -> executeGetText(
            session, step.int("ref"), step.str("marker"), step.int("offset") ?: 0,
        )
        "click" -> executeClick(
            session, step.int("ref"), cell = step.str("cell"),
            checker = checker,
        )
        "fill" -> executeFill(session, step.int("ref")!!, step.reqStr("text"), preApproved)
        "select" -> executeSelect(session, step.int("ref")!!, step.strList("values")!!, checker, preApproved)
        "scroll" -> executeScroll(
            session, step.str("direction"), step.int("amount"), step.int("target_y"),
        )
        "key" -> executeKey(session, step.reqStr("keys"), checker)
        "wait" -> renderSnapshotForModel(session.wait(step.int("seconds")!!))
        "drag" -> executeDrag(session, step.reqStr("from"), step.reqStr("to"), checker)
        "swipe" -> executeSwipe(session, step.reqStr("from"), step.reqStr("direction"), checker)
        else -> webError("That action cannot run in a batch.")
    }

    /**
     * One step's result in short: the header plus every note and
     * state line before the snapshot section — popup, download,
     * overlay, media, fullscreen and permission lines included,
     * never silently dropped (audit item 5). A long note line is
     * cut only with its full length stated. The snapshot section
     * itself is the summarized part; [batchStepLine] labels it
     * and holds the full step result behind a marker.
     */
    internal fun compactStepResult(result: String): String {
        val lines = result.lines()
        val head = lines.firstOrNull().orEmpty()
        if (head.startsWith("ok=false")) return head
        if (!head.startsWith("ok=true")) {
            // Plain-text result: a labelled excerpt, never a
            // silent cut. (get_text steps and intermediate plain
            // results carry a marker instead; see batchStepLine.)
            val flat = result.replace("\n", " ")
            return if (flat.length <= 300) flat
            else "[excerpt of ${result.length} characters] " +
                flat.take(300) + "…"
        }
        val extra = lines.drop(1)
            .takeWhile { line ->
                !line.startsWith("[Untrusted ") &&
                    !line.startsWith("<untrusted") &&
                    !line.startsWith("Page: ") &&
                    !line.startsWith("Page delta since") &&
                    !line.startsWith("No change since the previous snapshot")
            }
            .filter { it.isNotBlank() }
            .joinToString(" ") { line ->
                if (line.length <= 240) {
                    line
                } else {
                    line.take(240) +
                        "…[line cut for length: ${line.length} " +
                        "characters in full]"
                }
            }
        return if (extra.isBlank()) head else "$head $extra"
    }

    internal fun batchErrorCause(result: String): String {
        val match = Regex("""error="([^"]*)"""").find(result)
        return match?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
            ?: result.lines().firstOrNull().orEmpty().take(300)
    }

    // ---------- web.script: the §4 gate, in order ----------

    /** Ref numbers a script mentions: [ref=12], ref="12", data-ref="12", ref 12, ref#12. */
    internal fun extractRefNumbers(code: String): List<Int> =
        Regex("""ref\s*(?:=\s*["']?|#?\s*)(\d+)""").findAll(code)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .distinct().toList()

    /**
     * Gate pipeline (brief §4), in order:
     * (a) ScriptCheckpoint static check → Blocked = readable error, no
     *     dialog, audit-logged;
     * (b) resolve touched refs from the SAME snapshot the code was
     *     written against; a stale ref → readable error, no interpreter
     *     call;
     * (c) mid-level interpreter input via InterpreterContextBuilder;
     * (d) interpret() with the current model/provider;
     * (e) user approval through the session's channel — the dialog shows
     *     the plain-language verdict; a verdict that is not clean AND a
     *     checkpoint hard-rule violation has no Run path (unreachable
     *     here: (a) already returned — kept as a defensive check);
     * (f) on Run, execute with a 30s timeout and return the result +
     *     a fresh snapshot; on Skip, "User denied." (+ optional reason); a blocked verdict is "System denied."
     * Every attempt (blocked/approved/skipped) goes to the audit log.
     * The raw code is never written to the log — it may contain data
     * the model read off the page.
     */
    internal suspend fun executeScript(
        session: BrowserSessionGateway,
        interpreter: ScriptInterpreterDeps,
        audit: BrowserAuditLog,
        auditSessionId: () -> String,
        task: String,
        code: String,
    ): String {
        val url = session.currentUrl()
        val origin = ScriptCheckpoint.normalizeOrigin(url)
        // (a) Deterministic checkpoint on the full code.
        val checkpointBlocked = when (val check = ScriptCheckpoint.check(code, origin)) {
            is CheckpointResult.Blocked -> {
                audit.log(auditSessionId(), "script.blocked", mapOf("url" to url, "reason" to check.reason))
                return ApprovalText.systemDenied(check.reason)
            }
            CheckpointResult.Allowed -> false
        }
        // (b) Resolve touched refs; flag stale ones before spending a model call.
        val refs = session.currentRefs()
        val byRef = refs.associateBy { it.ref }
        val touchedNumbers = extractRefNumbers(code)
        val stale = touchedNumbers.firstOrNull { it !in byRef }
        if (stale != null) return staleRefMessage(stale)
        // (c) Mid-level context: code + touched refs + locked refs on the page + task + URL/title.
        val context = InterpreterContextBuilder.build(
            code = code,
            touchedRefs = touchedNumbers.mapNotNull { byRef[it] }.map { (ref, el) ->
                TouchedRef(ref, el.role, el.label, describeElement(el))
            },
            lockedRefs = refs.filter { it.element.isLocked }.map { (ref, el) ->
                LockedRef(ref, el.sensitiveKind ?: "password")
            },
            task = task,
            pageUrl = url,
            pageTitle = session.currentTitle(),
        )
        val input = ScriptCheckInput(
            code = context.code,
            touchedRefs = context.touchedRefs.map { ResolvedRef(it.ref, it.role, it.label, it.description) },
            lockedRefs = context.lockedRefs.map {
                ResolvedRef(it.ref, "textbox", lockedLabel(it.kind), lockedDescription(it.kind), locked = true)
            },
            task = context.task,
            pageUrl = context.pageUrl,
            pageTitle = context.pageTitle,
        )
        // (d) Interpreter (fail-closed: an unverifiable script is not clean).
        val verdict = interpret(input, interpreter::callModel)
        // (e) Approval. No Run path when the verdict is not clean AND the
        // checkpoint flagged a hard-rule violation — unreachable here
        // ((a) already returned), kept so a future reorder cannot skip it.
        if (!verdict.clean && checkpointBlocked) {
            audit.log(auditSessionId(), "script.blocked", mapOf("url" to url, "reason" to (verdict.reason ?: "")))
            return ApprovalText.systemDenied(verdict.reason ?: "It was not verified as safe.")
        }
        val approval = session.requestScriptApproval(verdict.explanation, verdict.clean, verdict.reason, code)
        if (!approval.isApproved) {
            audit.log(
                auditSessionId(), "script.skipped",
                mapOf("url" to url, "clean" to verdict.clean.toString(), "reason" to (verdict.reason ?: "")),
            )
            // A verdict that is not clean is the script-checking
            // agent blocking the script (audit item 2): the dialog
            // only lets the user close it, so the result is System
            // denied with the checker's reason — never User denied,
            // whatever button or timeout closed the dialog. A clean
            // verdict the user skips is User denied (+ their reason);
            // a timeout/cancellation says so specifically.
            return if (!verdict.clean) {
                ApprovalText.systemDenied(verdict.reason ?: "It was not verified as safe.")
            } else {
                approval.resultText() ?: ApprovalText.userDenied(null)
            }
        }
        audit.log(
            auditSessionId(), "script.approved",
            mapOf("url" to url, "clean" to verdict.clean.toString(), "reason" to (verdict.reason ?: "")),
        )
        // (f) Run only on approval, with a 30s timeout; return result + fresh snapshot.
        val result = try {
            withTimeout(SCRIPT_TIMEOUT_MS) { session.runScriptApproved(code) }
        } catch (e: TimeoutCancellationException) {
            return webError("The script timed out after ${SCRIPT_TIMEOUT_MS / 1000} seconds.")
        }
        // Script output is long content with its own budget,
        // separate from the snapshot's (audit item 4).
        return "Script result: ${result.length} characters.\n" + LongContent.page(
            label = "script output",
            text = result,
            continuation = ContinuationCall("web_script"),
            noScopeNote = "Run a script that returns a smaller result.",
            untrusted = UntrustedKind.SCRIPT_OUTPUT,
        ) + "\nSnapshot after the script:\n" + renderSnapshotForModel(session.readPage())
    }

    // ---------- Saved user scripts: create once, run without re-approval ----------

    internal fun createScriptSchema(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("name", buildJsonObject {
                put("type", "string")
                put("description", "Short name for the script, e.g. YouTube seek")
            })
            put("description", buildJsonObject {
                put("type", "string")
                put("description", "One short sentence, in plain language, saying what the script does. The user reads this before approving.")
            })
            put("code", buildJsonObject {
                put("type", "string")
                put(
                    "description",
                    "JavaScript function body to run on the page. Read inputs from the args " +
                        "object (for a parameter named seconds: args.seconds), await " +
                        "bounded waits if needed, and return a value to report it. " +
                        "A thrown error is reported with its message.",
                )
            })
            put("params", buildJsonObject {
                put("type", "array")
                put(
                    "description",
                    "Parameters the script takes. Declare every input the code reads from args.",
                )
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("name", buildJsonObject {
                            put("type", "string")
                            put("description", "Parameter name, as read from args")
                        })
                        put("type", buildJsonObject {
                            put("type", "string")
                            put("enum", JsonArray(listOf("string", "number", "boolean").map { JsonPrimitive(it) }))
                            put("description", "Value type")
                        })
                        put("required", buildJsonObject {
                            put("type", "boolean")
                            put("description", "Whether every run must give this parameter")
                        })
                        put("description", buildJsonObject {
                            put("type", "string")
                            put("description", "What the parameter means")
                        })
                    })
                    put("required", JsonArray(listOf(JsonPrimitive("name"), JsonPrimitive("type"))))
                })
            })
            put("sites", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject { put("type", "string") })
                put(
                    "description",
                    "Sites the script may run on, as hosts like youtube.com. Each site " +
                        "covers its exact host and the www pair only; subdomains need " +
                        "include_subdomains. The user can edit this list before approving.",
                )
            })
            put("include_subdomains", buildJsonObject {
                put("type", "boolean")
                put(
                    "description",
                    "True only when the script must also run on subdomains of the " +
                        "listed sites, for example m.youtube.com for youtube.com. " +
                        "The user sees this as a separate tick and decides.",
                )
            })
            put("all_sites", buildJsonObject {
                put("type", "boolean")
                put(
                    "description",
                    "True only when the script is meant for every site, instead of the sites list.",
                )
            })
        })
        put(
            "required",
            JsonArray(listOf("name", "description", "code").map { JsonPrimitive(it) }),
        )
    }

    /**
     * Catalog split by tag (Duy, 17/12/2026 evening): intent entries
     * (sequenced programs) and motion entries (recorded hand
     * movements), each with scope and parameters. No code/profile.
     */
    internal fun userScriptCatalog(store: UserScriptStore): String {
        val scripts = store.list()
        if (scripts.isEmpty()) return "No saved scripts yet."
        fun line(script: com.example.byokchat.browser.UserScript): String = buildString {
            append("\"${script.name}\" — ${script.description}")
            append(" Sites: ${script.scopeSummary()}.")
            if (!script.enabled) append(" Disabled.")
            val approvalState = ScriptApproval.state(
                script, System.currentTimeMillis(),
            )
            if (approvalState !=
                com.example.byokchat.browser.ScriptApprovalState.CURRENT
            ) {
                append(
                    " " + ScriptApproval.statusLabel(approvalState) +
                        "; it cannot run until the user reapproves it.",
                )
            }
            if (script.autoRun && script.enabled) {
                append(
                    " Auto-run is on: it runs by itself on matching page " +
                        "loads (${script.autoRunTiming.label.lowercase()}), " +
                        "so do not run it again for that.",
                )
            }
            if (script.params.isEmpty()) {
                append(" No parameters.")
            } else {
                append(" Parameters: ")
                append(script.params.joinToString(", ") { param ->
                    "${param.name}:${param.type}" +
                        (if (param.required) " required" else " optional") +
                        (if (param.description.isNotBlank()) " (${param.description})" else "")
                })
                append(".")
            }
        }
        val intent = scripts.filter {
            it.kind != com.example.byokchat.browser.MotionScripts.KIND_MOTION
        }
        val motion = scripts.filter {
            it.kind == com.example.byokchat.browser.MotionScripts.KIND_MOTION
        }
        return buildString {
            append("Intent (sequenced multi-step work):")
            if (intent.isEmpty()) append("\n(none)")
            else intent.forEach { append("\n").append(line(it)) }
            append("\nMotion (fixed recordings, replayed exactly; pass only cell):")
            if (motion.isEmpty()) append("\n(none)")
            else motion.forEach { append("\n").append(line(it)) }
        }
    }

    internal fun runScriptSchema(store: UserScriptStore): JsonObject {
        val scripts = store.list()
        return buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("script", buildJsonObject {
                    put("type", "string")
                    put(
                        "description",
                        "Saved script to run, by name.\n" + userScriptCatalog(store),
                    )
                    if (scripts.isNotEmpty()) {
                        put(
                            "enum",
                            JsonArray(scripts.map { JsonPrimitive(it.name) }),
                        )
                    }
                })
                put("params", buildJsonObject {
                    put("type", "object")
                    put(
                        "description",
                        "Values for the script's declared parameters, by parameter name.",
                    )
                })
            })
            put("required", JsonArray(listOf(JsonPrimitive("script"))))
        }
    }

    /** Parses the create arguments into a draft; the error names the exact problem. */
    internal fun parseScriptDraft(args: JsonObject): Pair<UserScriptDraft?, String?> {
        val params = mutableListOf<UserScriptParam>()
        val rawParams = args["params"]
        if (rawParams != null) {
            val array = rawParams as? JsonArray
                ?: return null to "Parameter 'params' must be a list of parameter declarations."
            for ((index, element) in array.withIndex()) {
                val o = element as? JsonObject
                    ?: return null to "Parameter declaration ${index + 1} must be an object with name and type."
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull
                    ?: return null to "Parameter declaration ${index + 1} is missing its name."
                val type = (o["type"] as? JsonPrimitive)?.contentOrNull
                    ?: return null to "Parameter \"$name\" is missing its type (string, number or boolean)."
                params += UserScriptParam(
                    name = name,
                    type = type,
                    required = (o["required"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    description = (o["description"] as? JsonPrimitive)?.contentOrNull ?: "",
                )
            }
        }
        val rawSites = args["sites"]
        val sites = when {
            rawSites == null -> emptyList()
            rawSites is JsonArray -> rawSites.mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull
            }
            else -> return null to "Parameter 'sites' must be a list of site hosts like youtube.com."
        }
        return UserScriptDraft(
            name = args.str("name")?.trim() ?: "",
            description = args.str("description")?.trim() ?: "",
            code = args.str("code") ?: "",
            params = params,
            sites = sites,
            allSites = args.bool("all_sites") ?: false,
            includeSubdomains = args.bool("include_subdomains") ?: false,
        ) to null
    }

    /**
     * Static checkpoint for a draft, before any approval: the
     * code must pass against at least one origin in its proposed
     * scope (its own site address, or the strict reading for
     * all-sites / subdomain scope). Blocked everywhere returns
     * the specific cause; the per-page run check still decides
     * on the real page later.
     */
    internal fun draftStaticBlocker(draft: UserScriptDraft): String? {
        val origins = if (draft.allSites) {
            listOf("")
        } else {
            UserScripts.normalizeSites(draft.sites).flatMap { site ->
                listOf("https://$site", "https://www.$site") +
                    if (draft.includeSubdomains) listOf("") else emptyList()
            }
        }
        var firstReason: String? = null
        for (origin in origins) {
            when (val check = ScriptCheckpoint.check(draft.code, origin)) {
                CheckpointResult.Allowed -> return null
                is CheckpointResult.Blocked ->
                    if (firstReason == null) firstReason = check.reason
            }
        }
        return firstReason
    }

    /**
     * Creates a saved script (chunk 3): structural check, then
     * the static checkpoint, then the AI script check — the same
     * checks an ad-hoc script gets — all BEFORE the user's
     * approval dialog. A verdict that is not clean saves
     * nothing and runs nothing; there is no approval path around
     * it. Approved enters the store enabled with the scope and
     * subdomain tick as the user left them. The code is never
     * written to the audit log.
     */
    internal suspend fun executeCreateScript(
        session: BrowserSessionGateway,
        store: UserScriptStore,
        audit: BrowserAuditLog,
        auditSessionId: () -> String,
        args: JsonObject,
        interpreter: ScriptInterpreterDeps? = null,
        task: String = DEFAULT_SCRIPT_TASK,
    ): String {
        val (draft, parseError) = parseScriptDraft(args)
        if (parseError != null) return webError(parseError)
        draft!!
        UserScripts.validateDraft(draft, store.list().map { it.name })?.let { return webError(it) }
        draftStaticBlocker(draft)?.let { reason ->
            audit.log(
                auditSessionId(), "user_script.blocked",
                mapOf("name" to draft.name, "reason" to reason),
            )
            return ApprovalText.systemDenied(reason)
        }
        // AI check before the approval dialog, fail-closed: no
        // checker model wired means the script is not verified,
        // so it is not saved.
        val refs = session.currentRefs()
        val byRef = refs.associateBy { it.ref }
        val touchedNumbers = extractRefNumbers(draft.code)
        val scopeText = if (draft.allSites) {
            "all sites"
        } else {
            UserScripts.normalizeSites(draft.sites).joinToString(", ") +
                if (draft.includeSubdomains) " (subdomains included)" else ""
        }
        val input = ScriptCheckInput(
            code = draft.code,
            touchedRefs = touchedNumbers.mapNotNull { byRef[it] }.map { (ref, el) ->
                ResolvedRef(ref, el.role, el.label, describeElement(el))
            },
            lockedRefs = refs.filter { it.element.isLocked }.map { (ref, el) ->
                ResolvedRef(
                    ref, "textbox", lockedLabel(el.sensitiveKind ?: "password"),
                    lockedDescription(el.sensitiveKind ?: "password"),
                    locked = true,
                )
            },
            task = task + "\nSave a script named \"" + draft.name +
                "\" that will run later without approval on " + scopeText +
                ". Its stated purpose: " + draft.description,
            pageUrl = session.currentUrl().ifBlank {
                UserScripts.normalizeSites(draft.sites).firstOrNull()
                    ?.let { "https://$it/" } ?: ""
            },
            pageTitle = session.currentTitle(),
        )
        val verdict = if (interpreter == null) {
            com.example.byokchat.chat.InterpreterVerdict(
                explanation = "",
                clean = false,
                reason = com.example.byokchat.chat.UNVERIFIED_REASON,
            )
        } else {
            interpret(input, interpreter::callModel)
        }
        if (!verdict.clean) {
            audit.log(
                auditSessionId(), "user_script.blocked",
                mapOf(
                    "name" to draft.name,
                    "reason" to (verdict.reason ?: ""),
                ),
            )
            return ApprovalText.systemDenied(
                verdict.reason ?: "It was not verified as safe.",
            )
        }
        val decision = when (
            val outcome = session.requestUserScriptApproval(
                draft, verdict.explanation, verdict.clean,
            )
        ) {
            is UserScriptApprovalOutcome.Approved -> outcome.decision
            is UserScriptApprovalOutcome.Denied -> {
                audit.log(
                    auditSessionId(), "user_script.rejected",
                    mapOf("name" to draft.name),
                )
                return ApprovalText.userDenied(outcome.reason)
            }
            is UserScriptApprovalOutcome.TimedOut -> {
                audit.log(
                    auditSessionId(), "user_script.rejected",
                    mapOf("name" to draft.name),
                )
                return ApprovalText.timedOut(outcome.waitMs)
            }
            is UserScriptApprovalOutcome.Cancelled -> {
                audit.log(
                    auditSessionId(), "user_script.rejected",
                    mapOf("name" to draft.name),
                )
                return ApprovalText.cancelled()
            }
        }
        val sites = if (decision.allSites) emptyList()
        else UserScripts.normalizeSites(decision.sites)
        if (!decision.allSites && sites.isEmpty()) {
            return webError(
                "The approved scope for \"${draft.name}\" has no valid site, so the " +
                    "script was not saved.",
            )
        }
        val script = ScriptApproval.approvedCopy(UserScript(
            id = java.util.UUID.randomUUID().toString(),
            name = draft.name,
            description = draft.description,
            code = draft.code,
            params = draft.params,
            sites = sites,
            allSites = decision.allSites,
            includeSubdomains = !decision.allSites &&
                decision.includeSubdomains,
            enabled = true,
            createdAt = System.currentTimeMillis(),
        ), System.currentTimeMillis())
        store.upsert(script)
        audit.log(
            auditSessionId(), "user_script.created",
            mapOf("name" to script.name, "scope" to script.scopeSummary()),
        )
        return "Saved script \"${script.name}\". It can now run without approval on " +
            "${script.scopeSummary()}" +
            (if (script.params.isEmpty()) " with no parameters."
            else " with parameters: " + script.params.joinToString(", ") {
                "${it.name} (${it.type}${if (it.required) ", required" else ""})"
            } + ".")
    }

    /**
     * Runs a saved script. No interpreter and no re-approval: the user
     * approved this exact code and scope at creation. Everything else
     * from the web.script fence still applies — enabled + in-scope
     * check, parameter validation, locked-field and stale-ref checks,
     * the static checkpoint, the session's login gate and timeout, the
     * audit log, and a fresh snapshot with the effect signals. Every
     * refusal names its specific cause; there is no silent fallback to
     * ad-hoc code. The model never sees the stored code here.
     */
    internal suspend fun executeRunScript(
        session: BrowserSessionGateway,
        store: UserScriptStore,
        audit: BrowserAuditLog,
        auditSessionId: () -> String,
        args: JsonObject,
    ): String {
        val marker = args.str("marker")?.trim()?.takeIf { it.isNotEmpty() }
        if (marker != null) {
            return try {
                LongContent.continuePage(marker, args.int("offset") ?: 0)
            } catch (e: ToolException) {
                webError(e.message ?: "Unknown marker.")
            }
        }
        val name = args.str("script")?.trim()
            ?: return webError("Missing parameter 'script': give the saved script's name (or a marker from a partial output).")
        val script = store.find(name) ?: run {
            val available = store.list().map { it.name }
            return webError(
                if (available.isEmpty()) {
                    "There is no saved script named \"$name\"; no scripts are saved yet. " +
                        "Use the normal web tools, or create the script first if the user " +
                        "wants it saved."
                } else {
                    "There is no saved script named \"$name\". Saved scripts: " +
                        available.joinToString(", ") { "\"$it\"" } + "."
                },
            )
        }
        if (!script.enabled) {
            return webError(
                "Saved ${script.kind} \"${script.name}\" is disabled, so it was not run. " +
                    "The user can enable it in Browser settings, under Saved scripts. " +
                    "Use the normal web tools meanwhile.",
            )
        }
        val approvalState = ScriptApproval.state(
            script, System.currentTimeMillis(),
        )
        if (approvalState !=
            com.example.byokchat.browser.ScriptApprovalState.CURRENT
        ) {
            audit.log(
                auditSessionId(), "user_script.approval_not_current",
                mapOf(
                    "name" to script.name,
                    "state" to approvalState.name,
                ),
            )
            return webError(
                "Saved script \"${script.name}\" was not run: " +
                    ScriptApproval.statusLabel(approvalState).lowercase() +
                    ". The user can reapprove it in Browser settings, " +
                    "under Agent access, then Scripts. " +
                    "Use the normal web tools meanwhile.",
            )
        }
        val rawParams = args["params"]
        if (rawParams != null && rawParams !is JsonObject) {
            return webError("Parameter 'params' must be an object of parameter values by name.")
        }
        val values = when (val check = UserScripts.validateParams(script, rawParams as? JsonObject)) {
            is UserScripts.ParamCheck.Error -> return webError(check.cause)
            is UserScripts.ParamCheck.Ok -> check.values
        }
        val url = session.currentUrl()
        if (url.isBlank() || url == "about:blank") {
            return webError(
                "Saved script \"${script.name}\" was not run: no page is open in the " +
                    "AI tab. Open the page first, then run it.",
            )
        }
        if (!UserScripts.matchesScope(script, url)) {
            val host = com.example.byokchat.browser.AddressInput.hostOf(url)
            audit.log(
                auditSessionId(), "user_script.out_of_scope",
                mapOf("name" to script.name, "host" to host),
            )
            return webError(
                "Saved script \"${script.name}\" was not run: this page is on $host, " +
                    "outside its approved scope (${script.scopeSummary()}). Use the normal " +
                    "web tools here, or ask the user to widen the scope in Browser settings, " +
                    "under Saved scripts.",
            )
        }
        if (script.kind == com.example.byokchat.browser.MotionScripts.KIND_MOTION) {
            audit.log(
                auditSessionId(), "motion.run",
                mapOf("name" to script.name, "url" to url),
            )
            // Fixed replay runs its recorded duration; timeout
            // scales with it instead of cutting long recordings.
            val motionTimeoutMs = (
                com.example.byokchat.browser.MotionScripts.decode(script.code)
                    .first?.durationMs ?: 0L
                ) + SCRIPT_TIMEOUT_MS
            val result = try {
                withTimeout(motionTimeoutMs) { session.runMotion(script, values) }
            } catch (e: TimeoutCancellationException) {
                return webError(
                    "Motion \"${script.name}\" timed out after " +
                        "${motionTimeoutMs / 1000} seconds.",
                )
            }
            return "Motion \"${script.name}\" result: ${result.length} characters.\n" +
                LongContent.page(
                    label = "motion \"${script.name}\" output",
                    text = result,
                    continuation = ContinuationCall("web_run_script"),
                    noScopeNote = "Run it again; a recording replays exactly.",
                    untrusted = UntrustedKind.SCRIPT_OUTPUT,
                ) + "\nSnapshot after the motion:\n" + renderSnapshotForModel(session.readPage())
        }
        val wrapped = UserScripts.wrapCode(script, values)
        val origin = ScriptCheckpoint.normalizeOrigin(url)
        when (val check = ScriptCheckpoint.check(wrapped, origin)) {
            is CheckpointResult.Blocked -> {
                audit.log(
                    auditSessionId(), "user_script.blocked",
                    mapOf("name" to script.name, "url" to url, "reason" to check.reason),
                )
                return webError("Saved script \"${script.name}\" cannot run: ${check.reason}")
            }
            CheckpointResult.Allowed -> Unit
        }
        val refs = session.currentRefs()
        val byRef = refs.associateBy { it.ref }
        val touched = extractRefNumbers(script.code)
        val lockedTouched = touched.firstOrNull { byRef[it]?.element?.isLocked == true }
        if (lockedTouched != null) {
            return webError(
                "Saved script \"${script.name}\" was not run: it touches ref " +
                    "$lockedTouched, a locked password, one-time-code or payment field. " +
                    "Locked fields cannot be read or changed by code.",
            )
        }
        val stale = touched.firstOrNull { it !in byRef }
        if (stale != null) return staleRefMessage(stale)
        audit.log(
            auditSessionId(), "user_script.run",
            mapOf(
                "name" to script.name,
                "url" to url,
                "params" to values.keys.joinToString(","),
            ),
        )
        val result = try {
            withTimeout(SCRIPT_TIMEOUT_MS) {
                session.runScriptApproved(wrapped, script.sites, script.allSites, script.includeSubdomains, script.id)
            }
        } catch (e: TimeoutCancellationException) {
            return webError(
                "Saved script \"${script.name}\" timed out after " +
                    "${SCRIPT_TIMEOUT_MS / 1000} seconds.",
            )
        }
        return "Saved script \"${script.name}\" result: ${result.length} characters.\n" +
            LongContent.page(
                label = "saved script \"${script.name}\" output",
                text = result,
                continuation = ContinuationCall("web_run_script"),
                noScopeNote = "Run the script again for its full output.",
                untrusted = UntrustedKind.SCRIPT_OUTPUT,
            ) + "\nSnapshot after the script:\n" + renderSnapshotForModel(session.readPage())
    }
}
