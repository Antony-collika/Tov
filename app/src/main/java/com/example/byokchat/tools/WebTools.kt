package com.example.byokchat.tools

import com.example.byokchat.ai.AiEvent
import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiRequest
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.ai.Role
import com.example.byokchat.browser.FillFieldClassifier
import com.example.byokchat.browser.FillFieldKind
import com.example.byokchat.browser.SensitiveAction
import com.example.byokchat.browser.InMemoryUserScriptStore
import com.example.byokchat.browser.CellGrid
import com.example.byokchat.browser.TapTarget
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptApprovalDecision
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
import com.example.byokchat.util.cap
import kotlinx.coroutines.TimeoutCancellationException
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
)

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
 * - scroll(direction, amount) → amount ?: 600.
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
     * Returns true only when the user approved [actionLabel].
     */
    suspend fun requestSensitiveApproval(actionLabel: String): Boolean = false

    /**
     * Ends the current browser task (web.done). The session starts a
     * task implicitly on the agent's first action, so there is no
     * matching start call here. Default no-op for test fakes.
     */
    /** Ends the task; returns a note when the page was still loading. */
    suspend fun endTask(): String = ""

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
    suspend fun clickPoint(x: Int, y: Int): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real tap is not available in this browser session.",
    )

    /** C4: what a relative-point tap would hit (label + locked), for the sensitive checkpoint. */
    suspend fun tapTargetAt(x: Int, y: Int): TapTarget = TapTarget("", false)
    suspend fun fill(ref: Int, text: String): Snapshot
    suspend fun select(ref: Int, values: List<String>): Snapshot
    suspend fun scroll(direction: String, amount: Int?): Snapshot
    suspend fun key(keys: String): Snapshot
    suspend fun wait(seconds: Int): Snapshot

    /**
     * C2: capture the visible viewport for the model. Throws with a
     * plain-language cause when no image could be taken — never a
     * silent null the model cannot act on.
     */
    suspend fun screenshot(): ScreenshotCapture
    suspend fun zoom(col: Int, row: Int): ScreenshotCapture =
        throw IllegalStateException("Zoom is not available in this browser session.")
    suspend fun dragPoint(fromX: Int, fromY: Int, toX: Int, toY: Int): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real drag is not available in this browser session.",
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
     * behind "See technical details". Returns true only when the user
     * pressed Run.
     */
    suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
    ): Boolean

    /**
     * User approval for saving a user script (16/12/2026): the dialog
     * shows the draft's name, description, declared parameters and
     * proposed scope (editable); code stays behind technical details.
     * Returns the approved scope, or null when rejected. Default
     * rejects (fail-closed) so test fakes keep compiling.
     */
    suspend fun requestUserScriptApproval(
        draft: UserScriptDraft,
    ): UserScriptApprovalDecision? = null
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
        "web.navigate", "web.back", "web.forward", "web.reload", "web.stop",
        "web.read_page", "web.find", "web.get_text", "web.read_download",
        "web.click", "web.fill", "web.select", "web.scroll", "web.key",
        "web.wait", "web.screenshot", "web.zoom", "web.drag", "web.new_tab", "web.list_tabs",
        "web.switch_tab", "web.close_tab", "web.script",
        "web.create_script", "web.run_script", "web.done",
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
            "playing."

    const val POPUP_LINE: String =
        "If the page opens a popup, the result includes a \"popup:\" line with the new " +
            "tab id: use web_switch_tab to go there or web_close_tab to close it."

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
                try {
                    session.withBrowserOperation {
                        val blocked = session.beginAgentRun(
                            currentRunKey() ?: currentTurnId()?.let { "main:$it" },
                            currentConversationId(),
                        )
                        if (blocked != null) blocked else run(env, args)
                    }
                } catch (e: IllegalStateException) {
                    e.message ?: "The browser is busy with another agent task."
                }
            },
        )

        return listOf(
            webTool(
                "web.navigate", Risk.READ,
                "Open a web page by URL. Start here (or with web_new_tab) when no page is open yet; " +
                    "the browsing session opens automatically on your first web tool call. " +
                    "Use a full https:// URL; a URL without a scheme is treated as https://. " +
                    SNAPSHOT_GUIDE + " " + POPUP_LINE,
                schema { str("url", "The page to open, e.g. https://example.com", required = true) },
            ) { _, a -> executeNavigate(session, a.reqStr("url")) },
            webTool(
                "web.back", Risk.READ,
                "Go back to the previous page in this tab. Returns the page as a list of elements with reference numbers. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
                schema {},
            ) { _, _ -> renderSnapshot(session.back()) },
            webTool(
                "web.forward", Risk.READ,
                "Go forward to the next page in this tab, after going back. Returns the page as a list of elements with reference numbers. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
                schema {},
            ) { _, _ -> renderSnapshot(session.forward()) },
            webTool(
                "web.reload", Risk.READ,
                "Reload the current page. Returns the page as a list of elements with reference numbers. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
                schema {},
            ) { _, _ -> renderSnapshot(session.reload()) },
            webTool(
                "web.stop", Risk.READ,
                "Stop loading the current page. Returns the page as it is now, with reference numbers.",
                schema {},
            ) { _, _ -> renderSnapshot(session.stopLoading()) },
            webTool(
                "web.read_page", Risk.READ,
                "Read the current AI tab's page and return its elements with reference numbers. " +
                    "The result states plainly when the tab is blank, still loading, or when no " +
                    "AI tab is open (the user's own tab is never read). " +
                    "Every action already returns a fresh snapshot, so use that instead of re-reading; " +
                    "call this only when the last snapshot was empty, a reference is stale, or you " +
                    "suspect the page had not finished drawing. " + SNAPSHOT_GUIDE,
                schema {},
            ) { _, _ -> renderSnapshot(session.readPage()) },
            webTool(
                "web.find", Risk.READ,
                "Find elements on the current page matching a word or phrase, and return them with reference numbers.",
                schema { str("query", "Word or phrase to look for, e.g. a button label or heading", required = true) },
            ) { _, a -> renderSnapshot(session.find(a.reqStr("query"))) },
            webTool(
                "web.get_text", Risk.READ,
                "Read the plain text of the whole page, or of one element when a reference is given.",
                schema { int("ref", "Reference number of the element to read. Leave empty to read the whole page.") },
            ) { _, a -> executeGetText(session, a.int("ref")) },
            webTool(
                "web.read_download", Risk.READ,
                "Read a file that finished downloading in the browser. When a download " +
                    "finishes, the snapshot includes a \"download: done\" line with its id; " +
                    "give that id here. Text files return their text; other files report " +
                    "their name, size, type and where they are saved.",
                schema { str("download_id", "Id from the download completion line", required = true) },
            ) { _, a -> session.readDownload(a.reqStr("download_id")).cap() },
            webTool(
                "web.click", Risk.READ,
                "Click by ref when the element is in the snapshot. " +
                    "Tap a cell or adjacent cluster when you need to touch something you can see. " +
                    "Pass the cell name, cluster names joined with +, or a zoomed sub-cell, " +
                    "for example C10, A12+B12, or A4.D2. The tap lands on the centre of the cell or cluster. " +
                    "If you have not seen the target, call web_screenshot first; never guess a cell. " +
                    "If clicking fails about twice, stop repeating clicks and use web_script to investigate; script approval still applies. " +
                    POPUP_LINE,
                schema {
                    int("ref", "Reference number of the element to click. Use this when the element is in the snapshot.")
                    str("cell", "Cell or cluster to tap, for example C10, A12+B12, or A4.D2. Give instead of ref.")
                },
            ) { _, a -> executeClick(session, a.int("ref"), cell = a.str("cell")) },
            webTool(
                // READ/AUTO on purpose (12/12/2026): typing into an
                // ordinary field (search included) is not submitting.
                // Locked fields hard-block in executeFill; the submit
                // action carries the sensitive checkpoint.
                "web.fill", Risk.READ,
                "Type text into a field by its reference number. Never use it on a password, one-time-code or payment field — those are locked. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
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
                "web.select", Risk.READ,
                "Choose one or more options in a dropdown by its reference number. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
                schema {
                    int("ref", "Reference number of the dropdown", required = true)
                    strArray("values", "Option values to choose", required = true)
                },
            ) { _, a ->
                executeSelect(
                    session,
                    a.int("ref") ?: throw ToolException("Missing parameter 'ref'."),
                    a.strList("values") ?: throw ToolException("Missing parameter 'values'."),
                )
            },
            webTool(
                "web.scroll", Risk.READ,
                "Scroll the page up, down, left or right. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
                schema {
                    str("direction", "Which way to scroll", required = true, enum = listOf("up", "down", "left", "right"))
                    int("amount", "How far to scroll, in pixels. Leave empty for one screen.")
                },
            ) { _, a -> renderSnapshot(session.scroll(a.reqStr("direction"), a.int("amount"))) },
            webTool(
                "web.key", Risk.READ,
                "Press keys, for example Enter or Tab. If the page opens a popup, the result includes a \"popup:\" line with the new tab id: use web_switch_tab to go there or web_close_tab to close it.",
                schema { str("keys", "Keys to press, e.g. Enter, Tab, Escape", required = true) },
            ) { _, a -> executeKey(session, a.reqStr("keys")) },
            webTool(
                "web.wait", Risk.READ,
                "Wait a number of seconds for the page to load or change.",
                schema { int("seconds", "Seconds to wait", required = true) },
            ) { _, a -> renderSnapshot(session.wait(a.int("seconds") ?: throw ToolException("Missing parameter 'seconds'."))) },
            webTool(
                "web.screenshot", Risk.READ,
                "Screenshot the page.",
                schema {},
            ) { env, _ ->
                executeScreenshot(
                    session,
                    saveImage = { bytes -> com.example.byokchat.ai.ImageStore.importBytes(env.app, bytes) },
                    attach = { path -> attachToolImage(path) },
                )
            },
            webTool(
                "web.zoom", Risk.READ,
                "Zoom into one cell when you need to see a small target clearly. Pass the cell name, for example A4.",
                schema { str("cell", "Cell to zoom into, for example A4", required = true) },
            ) { env, a ->
                executeZoom(
                    session, a.reqStr("cell"),
                    saveImage = { bytes -> com.example.byokchat.ai.ImageStore.importBytes(env.app, bytes) },
                    attach = { path -> attachToolImage(path) },
                )
            },
            webTool(
                "web.drag", Risk.READ,
                "Drag from one cell or cluster to another when you need to move something you can see, " +
                    "for example from A4.D2 to D4.D2. Pass cell or cluster names like web_click.",
                schema {
                    str("from", "Start cell or cluster, for example A4.D2", required = true)
                    str("to", "End cell or cluster, for example D4.D2", required = true)
                },
            ) { _, a -> executeDrag(session, a.reqStr("from"), a.reqStr("to")) },
            webTool(
                "web.new_tab", Risk.READ,
                "Open a new AI tab, optionally with a URL. Start here (or with web_navigate) when " +
                    "no page is open yet; the browsing session opens automatically on your first " +
                    "web tool call. Returns the new tab's page snapshot.",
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
                "Switch to another AI tab by its id (from web_list_tabs). Returns that tab's page snapshot.",
                schema { str("tab_id", "Id of the AI tab to switch to (from web_list_tabs)", required = true) },
            ) { _, a -> executeSwitchTab(session, a.reqStr("tab_id")) },
            webTool(
                "web.close_tab", Risk.DELETE,
                "Close an AI tab by its id (from web_list_tabs). Returns the snapshot of the tab that becomes active.",
                schema { str("tab_id", "Id of the AI tab to close (from web_list_tabs)", required = true) },
            ) { _, a -> executeCloseTab(session, a.reqStr("tab_id")) },
            // Risk.READ on purpose: the specialized script approval
            // (interpreter verdict + plain-language dialog, §4) is the
            // one approval for a script. Risk.WRITE would also trigger
            // the generic tool ASK box first — two approvals for the
            // same action. The gate in executeScript still runs before
            // any code executes; nothing runs without the user.
            webTool(
                "web.script", Risk.READ,
                "Run a short JavaScript snippet on the current page. The script is checked first and the user is asked before it runs. Use it to investigate page structure and event paths when refs and coordinate clicks cannot explain or reach the target. Do not add scope or lifetime limits to the code: the app enforces the user's script scope setting (current page or current tab) and stops the script, loops included, when it leaves that scope.",
                schema { str("code", "JavaScript code to run on the current page", required = true) },
            ) { _, a ->
                executeScript(session, interpreter, audit, auditSessionId, taskProvider(), a.reqStr("code"))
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
                "Save a repeatable site-specific multi-step action as a script the user " +
                    "approves once, so later runs need no approval. Use it only when the user " +
                    "asks to save the action or the same steps will clearly repeat; for a " +
                    "one-off action use the normal web tools, and for new ad-hoc code use " +
                    "web_script.",
                createScriptSchema(),
            ) { _, a ->
                executeCreateScript(session, userScripts, audit, auditSessionId, a)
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
                    "drag, tap, hold, pinch) — use them when the job needs a real hand movement " +
                    "that clicking and scrolling cannot do, and pass from_x/from_y/to_x/to_y " +
                    "(0-1000) to place the movement. If no saved entry fits, use the normal web " +
                    "tools; new ad-hoc code still goes through web_script and its approval. " +
                    "The app enforces the user's script scope setting (current page or " +
                    "current tab) for every entry and stops it when it leaves that scope.",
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
                "web.done", Risk.READ,
                "Finish the task and report the result. Give the result text and whether the task succeeded.",
                schema {
                    str("text", "The result to report", required = true)
                    bool("success", "Whether the task succeeded", required = true)
                },
            ) { _, a -> executeDone(session, a.reqStr("text"), a.bool("success") ?: true) },
        )
    }

    // ---------- Tab actions: own snapshot, own error (12/12/2026) ----------

    internal suspend fun executeNewTab(session: BrowserSessionGateway, url: String?): String =
        renderSnapshot(session.newTab(url?.trim()?.takeIf { it.isNotEmpty() }))

    internal suspend fun executeListTabs(session: BrowserSessionGateway): String {
        val snap = session.listTabs()
        if (!snap.ok) return renderSnapshot(snap)
        return buildString {
            append("ok=true effect=read presentation=${snap.presentation} url=${snap.url} title=\"${snap.title}\" changed=false")
            if (!snap.note.isNullOrBlank()) append("\n").append(snap.note)
            if (snap.stateLine.isNotBlank()) append("\n").append(snap.stateLine)
            append("\n").append(renderTabs(snap.tabs ?: emptyList()))
        }
    }

    internal suspend fun executeSwitchTab(session: BrowserSessionGateway, id: String): String =
        renderSnapshot(session.switchTab(id))

    internal suspend fun executeCloseTab(session: BrowserSessionGateway, id: String): String =
        renderSnapshot(session.closeTab(id))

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
            append(" url=${snapshot.url}")
            append(" title=\"${snapshot.title}\"")
            if (snapshot.error != null) append(" error=\"${snapshot.error}\"")
            append(" changed=${snapshot.changed}")
            if (!snapshot.note.isNullOrBlank()) append("\n").append(snapshot.note)
            if (snapshot.stateLine.isNotBlank()) append("\n").append(snapshot.stateLine)
            append("\n")
            append(snapshot.text)
            if (effectiveTabs != null) {
                append("\n")
                append(renderTabs(effectiveTabs))
            }
        }
    }

    internal fun renderTabs(tabs: List<TabInfo>): String =
        BrowserGlance.render(
            tabs.map { Triple(it.id, it.url, it.title) },
            tabs.firstOrNull { it.isActive }?.id,
        )

    /** Brief §2: stale ref → readable error, never a crash. */
    internal fun staleRefMessage(ref: Int): String =
        "ref $ref is stale or not found on the current page. Re-read the page to get fresh references."

    internal fun lockedLabel(kind: String): String = when (kind) {
        "otp" -> "One-time code"
        "payment" -> "Payment"
        else -> "Password"
    }

    internal fun lockedDescription(kind: String): String = when (kind) {
        "otp" -> "Locked one-time-code field"
        "payment" -> "Locked payment field"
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
            ?: return "Give a valid https:// URL to open."
        try {
            URI(url).host?.lowercase()
        } catch (e: Exception) {
            null
        } ?: return "Could not read a host from '$url'."
        return renderSnapshot(session.navigate(url))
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

    internal suspend fun executeGetText(session: BrowserSessionGateway, ref: Int?): String {
        if (ref != null) {
            session.currentRefs().firstOrNull { it.ref == ref } ?: return staleRefMessage(ref)
        }
        return session.getText(ref).cap()
    }

    /**
     * HARD BLOCK (brief §2): resolve the ref first; a locked
     * (password/OTP/payment) field is never filled — readable error,
     * nothing happens. The harness's fill must enforce the same block
     * (defense in depth); this check keeps the model from even trying.
     */
    internal suspend fun executeFill(
        session: BrowserSessionGateway,
        ref: Int,
        text: String,
    ): String {
        val entry = session.currentRefs().firstOrNull { it.ref == ref }
            ?: return staleRefMessage(ref)
        when (FillFieldClassifier.classify(
            entry.element.type, entry.element.label,
            entry.element.isLocked, entry.element.sensitiveKind,
        )) {
            FillFieldKind.LOCKED -> return "That field is locked " +
                "(${lockedLabel(entry.element.sensitiveKind ?: "password")}). " +
                "Password, one-time-code and payment fields cannot be filled."
            FillFieldKind.UNKNOWN -> {
                // Unrecognised field type: ask, never guess.
                val actionLabel = "Fill field \"${entry.element.label}\" " +
                    "(type ${entry.element.type})"
                if (!session.requestSensitiveApproval(actionLabel)) {
                    return sensitiveRefusalMessage(actionLabel)
                }
            }
            FillFieldKind.ORDINARY, FillFieldKind.PERSONAL -> Unit
        }
        return renderSnapshot(session.fill(ref, text))
    }

    // ---------- Sensitive-action checkpoint (click / select / Enter) ----------

    /**
     * Readable refusal when the user does not approve a sensitive
     * action. Plain text, not a snapshot: nothing happened on the page,
     * and the model must not retry the same action on its own.
     */
    internal fun sensitiveRefusalMessage(actionLabel: String): String =
        "The user did not approve this action (\"$actionLabel\"), so it was not done. " +
            "Do not retry it; ask the user or choose a different approach."

    /**
     * Checkpoint shared by web.click and web.select: resolve the ref
     * against the latest snapshot and, when its label (in the current
     * page's URL context) looks sensitive — pay, checkout, delete,
     * send, … — ask the user first via
     * [BrowserSessionGateway.requestSensitiveApproval]. Returns the
     * refusal text when the user says no, null when the action may
     * proceed (not sensitive, approved, or ref unknown — an unknown
     * ref is left for the session, which reports it as before).
     */
    private suspend fun sensitiveCheckpoint(session: BrowserSessionGateway, ref: Int): String? {
        val entry = session.currentRefs().firstOrNull { it.ref == ref } ?: return null
        val label = entry.element.label
        if (!SensitiveAction.isSensitive(label, url = session.currentUrl())) return null
        // A blank label can still be sensitive on a payment page
        // ("Continue"-style submit); show the role rather than "".
        val actionLabel = label.ifBlank { describeElement(entry.element) }
        return if (session.requestSensitiveApproval(actionLabel)) null
        else sensitiveRefusalMessage(actionLabel)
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
    ): String {
        if (cell != null) {
            if (ref != null) return "Give either ref or a cell, not both. Use ref when the element is in the snapshot; use a cell for something you can see."
            return when (val parsed = CellGrid.parse(cell)) {
                is CellGrid.Parsed.Error -> parsed.cause
                is CellGrid.Parsed.Ok -> {
                    // Bounded random deviation around the centre, human-like.
                    val dx = kotlin.random.Random.nextInt(-10, 11)
                    val dy = kotlin.random.Random.nextInt(-6, 7)
                    executeClick(session, null,
                        (parsed.centreX + dx).coerceIn(0, 1000),
                        (parsed.centreY + dy).coerceIn(0, 1000))
                }
            }
        }
        if (ref != null && (x != null || y != null)) {
            return "Give either ref or a point (x and y), not both. " +
                "Use ref when the element is in the snapshot; use a point only as a visual fallback."
        }
        if (ref != null) {
            sensitiveCheckpoint(session, ref)?.let { return it }
            return renderSnapshot(session.click(ref))
        }
        if (x == null || y == null) {
            return "Give ref (the element's reference number from the snapshot), " +
                "or a cell name like C10 or A12+B12 from the latest screenshot."
        }
        if (!isValidRelativePoint(x, y)) {
            return "Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height."
        }
        val target = try {
            session.tapTargetAt(x, y)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return "Could not tap that point: ${e.message ?: e.javaClass.simpleName}"
        }
        if (target.locked) {
            return "That point is on a locked field (password, one-time code or payment). " +
                "Locked fields cannot be tapped — ask the user to type it."
        }
        if (SensitiveAction.isSensitive(target.label, url = session.currentUrl())) {
            val actionLabel = target.label.ifBlank { "Tap at ($x, $y)" }
            if (!session.requestSensitiveApproval(actionLabel)) {
                return sensitiveRefusalMessage(actionLabel)
            }
        }
        return renderSnapshot(session.clickPoint(x, y))
    }

    internal suspend fun executeSelect(
        session: BrowserSessionGateway,
        ref: Int,
        values: List<String>,
    ): String {
        sensitiveCheckpoint(session, ref)?.let { return it }
        return renderSnapshot(session.select(ref, values))
    }

    /**
     * Enter can submit a form, so on a payment-looking page it goes
     * through the same checkpoint as a sensitive click. Other keys
     * (Tab, Escape, …) never ask.
     */
    internal suspend fun executeKey(session: BrowserSessionGateway, keys: String): String {
        if (keys.trim().equals("Enter", ignoreCase = true) &&
            SensitiveAction.isSensitive("", url = session.currentUrl())
        ) {
            val actionLabel = "Press Enter"
            if (!session.requestSensitiveApproval(actionLabel)) {
                return sensitiveRefusalMessage(actionLabel)
            }
        }
        return renderSnapshot(session.key(keys))
    }

    // ---------- web.screenshot ----------

    /**
     * C2: capture the viewport, save it through the attached-image
     * path (already standardised to width 588 by the driver; JPEG 85 — [saveImage]), and attach it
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
            return "Could not take a screenshot: ${e.message ?: e.javaClass.simpleName}"
        }
        if (capture.bytes.isEmpty()) {
            return "Could not take a screenshot: the page view returned an empty image."
        }
        val path = saveImage(capture.bytes)
            ?: return "Could not take a screenshot: the captured image could not be saved."
        if (!attach(path)) {
            return "Could not take a screenshot: the image could not be attached to the tool result."
        }
        // Fewshot example: cluster choice + 24dp radius (Duy, 19/12/2026).
        runCatching {
            val examplePath = saveImage(java.util.Base64.getDecoder().decode(FEWSHOT_CELL_EXAMPLE_B64))
            if (examplePath != null) attach(examplePath)
        }
        return buildString {
            append(
                "Screenshot attached, divided into labelled cells, columns A-J, rows 1-18, " +
                    "each cell about 40dp, crosshair at each cell centre. " +
                    "Name cells by column and row, for example C10. " +
                    "For a cluster, name every cell joined with +, for example A12+B12 or C10+D10+C11+D11, at most 2 by 2. " +
                    "If you need to tap something, choose the cell or cluster whose centre lies within about 24dp " +
                    "of the target centre, as in the example, and tap it directly. " +
                    "Do not zoom when a centre already falls within that radius. " +
                    "Zoom only when the target is very small or no centre falls within the radius.",
            )
            if (capture.maskedFieldCount > 0) {
                append(" ${capture.maskedFieldCount} sensitive field(s) were covered before capture.")
            }
        }
    }

    internal suspend fun executeZoom(
        session: BrowserSessionGateway,
        cell: String,
        saveImage: suspend (ByteArray) -> String?,
        attach: suspend (String) -> Boolean,
    ): String {
        val parent = CellGrid.parseParent(cell.trim())
            ?: return "Cell \"$cell\" is outside the grid (columns A-J, rows 1-18). Zoom one cell like A4."
        val capture = try { session.zoom(parent.col, parent.row) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return "Could not zoom cell ${cell.uppercase()}: ${e.message ?: e.javaClass.simpleName}" }
        if (capture.bytes.isEmpty()) return "Could not zoom cell ${cell.uppercase()}: the page view returned an empty image."
        val path = saveImage(capture.bytes) ?: return "Could not zoom cell ${cell.uppercase()}: the image could not be saved."
        if (!attach(path)) return "Could not zoom cell ${cell.uppercase()}: the image could not be attached to the tool result."
        return "Zoomed cell ${cell.uppercase()} attached, divided into labelled sub-cells. " +
            "Name a sub-cell as parent and sub-cell, for example ${cell.uppercase()}.D2, clusters joined with +. " +
            "If you need to tap the target, choose the sub-cell or cluster whose centre lies within about 24dp of the target centre."
    }

    internal suspend fun executeDrag(session: BrowserSessionGateway, from: String, to: String): String {
        val start = when (val p = CellGrid.parse(from)) {
            is CellGrid.Parsed.Error -> return "Drag start: ${p.cause}"
            is CellGrid.Parsed.Ok -> p
        }
        val end = when (val p = CellGrid.parse(to)) {
            is CellGrid.Parsed.Error -> return "Drag end: ${p.cause}"
            is CellGrid.Parsed.Ok -> p
        }
        val target = try { session.tapTargetAt(start.centreX, start.centreY) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return "Could not drag from $from: ${e.message ?: e.javaClass.simpleName}" }
        if (target.locked) return "That drag starts on a locked field (password, one-time code or payment), so it was not performed."
        if (SensitiveAction.isSensitive(target.label, url = session.currentUrl())) {
            val label = target.label.ifBlank { "Drag from $from to $to" }
            if (!session.requestSensitiveApproval(label)) return sensitiveRefusalMessage(label)
        }
        return renderSnapshot(session.dragPoint(start.centreX, start.centreY, end.centreX, end.centreY))
    }

    // ---------- web.done ----------

    /**
     * No "done" precedent exists in the engine — the runner treats a
     * tool result as the turn's text and the model stops calling tools
     * after this one. web.done ends the browser task in the session
     * (real task lifecycle; the session started it implicitly on the
     * agent's first action), then returns its text.
     */
    internal suspend fun executeDone(
        session: BrowserSessionGateway,
        text: String,
        success: Boolean,
    ): String {
        val note = session.endTask()
        val result = if (success) {
            "Task completed successfully. $text"
        } else {
            "Task ended without success. $text"
        }
        return if (note.isBlank()) result else "$result\n$note"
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
     *     a fresh snapshot; on Skip, "Script skipped by the user."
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
                return "This script cannot run: ${check.reason}"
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
            return "This script cannot run: ${verdict.reason ?: "It was not verified as safe."}"
        }
        val approved = session.requestScriptApproval(verdict.explanation, verdict.clean, verdict.reason, code)
        if (!approved) {
            audit.log(
                auditSessionId(), "script.skipped",
                mapOf("url" to url, "clean" to verdict.clean.toString(), "reason" to (verdict.reason ?: "")),
            )
            return "Script skipped by the user."
        }
        audit.log(
            auditSessionId(), "script.approved",
            mapOf("url" to url, "clean" to verdict.clean.toString(), "reason" to (verdict.reason ?: "")),
        )
        // (f) Run only on approval, with a 30s timeout; return result + fresh snapshot.
        val result = try {
            withTimeout(SCRIPT_TIMEOUT_MS) { session.runScriptApproved(code) }
        } catch (e: TimeoutCancellationException) {
            return "The script timed out after ${SCRIPT_TIMEOUT_MS / 1000} seconds."
        }
        return "Script result: ${result.cap()}\n" + renderSnapshot(session.readPage())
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
                    "Sites the script may run on, as hosts like youtube.com. Subdomains are " +
                        "included. The user can edit this list before approving.",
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
            append("\nMotion (recorded hand movements; pass from_x/from_y/to_x/to_y 0-1000):")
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
        ) to null
    }

    /**
     * Creates a saved script: structural check first (specific cause, no
     * dialog), then the user's approval with the scope shown and
     * editable. Approved enters the store enabled; rejected saves
     * nothing. The code is never written to the audit log.
     */
    internal suspend fun executeCreateScript(
        session: BrowserSessionGateway,
        store: UserScriptStore,
        audit: BrowserAuditLog,
        auditSessionId: () -> String,
        args: JsonObject,
    ): String {
        val (draft, parseError) = parseScriptDraft(args)
        if (parseError != null) return parseError
        draft!!
        UserScripts.validateDraft(draft, store.list().map { it.name })?.let { return it }
        val decision = session.requestUserScriptApproval(draft)
        if (decision == null) {
            audit.log(
                auditSessionId(), "user_script.rejected",
                mapOf("name" to draft.name),
            )
            return "The user did not approve saving the script \"${draft.name}\", so it was " +
                "not saved. Do not retry saving it without asking the user."
        }
        val sites = if (decision.allSites) emptyList()
        else UserScripts.normalizeSites(decision.sites)
        if (!decision.allSites && sites.isEmpty()) {
            return "The approved scope for \"${draft.name}\" has no valid site, so the " +
                "script was not saved."
        }
        val script = UserScript(
            id = java.util.UUID.randomUUID().toString(),
            name = draft.name,
            description = draft.description,
            code = draft.code,
            params = draft.params,
            sites = sites,
            allSites = decision.allSites,
            enabled = true,
            createdAt = System.currentTimeMillis(),
        )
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
        val name = args.str("script")?.trim()
            ?: return "Missing parameter 'script': give the saved script's name."
        val script = store.find(name) ?: run {
            val available = store.list().map { it.name }
            return if (available.isEmpty()) {
                "There is no saved script named \"$name\"; no scripts are saved yet. " +
                    "Use the normal web tools, or create the script first if the user " +
                    "wants it saved."
            } else {
                "There is no saved script named \"$name\". Saved scripts: " +
                    available.joinToString(", ") { "\"$it\"" } + "."
            }
        }
        if (!script.enabled) {
            return "Saved ${script.kind} \"${script.name}\" is disabled, so it was not run. " +
                "The user can enable it in Browser settings, under Saved scripts. " +
                "Use the normal web tools meanwhile."
        }
        val rawParams = args["params"]
        if (rawParams != null && rawParams !is JsonObject) {
            return "Parameter 'params' must be an object of parameter values by name."
        }
        val values = when (val check = UserScripts.validateParams(script, rawParams as? JsonObject)) {
            is UserScripts.ParamCheck.Error -> return check.cause
            is UserScripts.ParamCheck.Ok -> check.values
        }
        val url = session.currentUrl()
        if (url.isBlank() || url == "about:blank") {
            return "Saved script \"${script.name}\" was not run: no page is open in the " +
                "AI tab. Open the page first, then run it."
        }
        if (!UserScripts.matchesScope(script, url)) {
            val host = com.example.byokchat.browser.AddressInput.hostOf(url)
            audit.log(
                auditSessionId(), "user_script.out_of_scope",
                mapOf("name" to script.name, "host" to host),
            )
            return "Saved script \"${script.name}\" was not run: this page is on $host, " +
                "outside its approved scope (${script.scopeSummary()}). Use the normal " +
                "web tools here, or ask the user to widen the scope in Browser settings, " +
                "under Saved scripts."
        }
        if (script.kind == com.example.byokchat.browser.MotionScripts.KIND_MOTION) {
            audit.log(
                auditSessionId(), "motion.run",
                mapOf("name" to script.name, "url" to url),
            )
            val result = try {
                withTimeout(SCRIPT_TIMEOUT_MS) { session.runMotion(script, values) }
            } catch (e: TimeoutCancellationException) {
                return "Motion \"${script.name}\" timed out after " +
                    "${SCRIPT_TIMEOUT_MS / 1000} seconds."
            }
            return "$result\n" + renderSnapshot(session.readPage())
        }
        val wrapped = UserScripts.wrapCode(script, values)
        val origin = ScriptCheckpoint.normalizeOrigin(url)
        when (val check = ScriptCheckpoint.check(wrapped, origin)) {
            is CheckpointResult.Blocked -> {
                audit.log(
                    auditSessionId(), "user_script.blocked",
                    mapOf("name" to script.name, "url" to url, "reason" to check.reason),
                )
                return "Saved script \"${script.name}\" cannot run: ${check.reason}"
            }
            CheckpointResult.Allowed -> Unit
        }
        val refs = session.currentRefs()
        val byRef = refs.associateBy { it.ref }
        val touched = extractRefNumbers(script.code)
        val lockedTouched = touched.firstOrNull { byRef[it]?.element?.isLocked == true }
        if (lockedTouched != null) {
            return "Saved script \"${script.name}\" was not run: it touches ref " +
                "$lockedTouched, a locked password, one-time-code or payment field. " +
                "Locked fields cannot be read or changed by code."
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
                session.runScriptApproved(wrapped, script.sites, script.allSites)
            }
        } catch (e: TimeoutCancellationException) {
            return "Saved script \"${script.name}\" timed out after " +
                "${SCRIPT_TIMEOUT_MS / 1000} seconds."
        }
        return "Saved script \"${script.name}\" result: ${result.cap()}\n" +
            renderSnapshot(session.readPage())
    }
}

/** Fewshot: cluster A12+B12, 24dp radius, tap directly (Duy, 19/12/2026). */
internal const val FEWSHOT_CELL_EXAMPLE_B64: String =
        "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" +
        "EBISEpKRkVFbW1tcXLxx40ZTU9MJEyaoqvCXX35JCPH29j558mRpaWlxcXFcXNycOXO0E3eOusnl8ri4OEJIYmIi83S1daZMampq" +
        "umHDBkq1VVFfXy+RSMaPH0/9uWvXLkLIzz//3BINffbs2fDhwz08POrq6rQWd8WP6v3797fkkUJtrfh80ih1B7cHNeo/fHqj2vGi" +
        "tJJKu4QWnR9A3OVyuVwkEnXr1k1tMarbffLJJ8ydHh4evr6+1LaPj4+lpWVhYSF9tLCw0MrKytPTk2cBf39/VeOtX79+Tk5OT58+" +
        "Ze6cOXOmWCxW9bHk5+cnEony8vKUHtVU3Dnqpmqgqq0zZdJ58+apNX5MTAwh5Pjx49Sf1dXVlpaWU6ZMaYmGTp8+3dbW9tdff2W6" +
        "Q22WLzs7m0PchULh3LlzVeX31FZMaa1aS9y5PahR/+HTG9WOFw5xZ3UJLTo/MAbUr5axsbGpqqpqamoyNTVVW5j1oOrm5paXl0dt" +
        "379/39/f39HRkT7q6Ojo7+9/9epVuVwuEAjUFoiOjp48eXLfvn1fe+21gICAMWPGdO3alV5OV19fb25urlilsrIyBwcHxf337t3z" +
        "8/Nzd3dvlakLjrqpgmedqbSY2qnULl26vPnmm9SfnTp1mjRp0tGjR8vKyjp37qxpW+rr66dOnXr58uWUlBR/f/+WmGXp0qX/93//" +
        "R62KefTo0ebNm6Ojo0Ui0b/+9a8OrFWreJCj//DvjRzjhQNWl9Ci8wOsliGEkD59+jQ0NKSnp/O5nEgkYuUQmT8pLBAIuE/nLhAY" +
        "GHj//v3169eLxeIDBw64urouWbKEuj7HDxc3NjaqmknWwEwmJoqn1NfX86kbx1Q2nzqrXY90//798+fPl5aWCoVCel35wYMHGxsb" +
        "Dx8+rGmHkEqlo0ePvnbt2oULFwICApiHHB0d1aZlfH19lV7WzMzM3d19y5Ytzs7O+/fvb8VatRaaelC7Q6zeyD1eVMHqElp0fgBx" +
        "J4SQiRMnUs+PDQ0NLbmTu7t7ZmZmUVERvae4uPjWrVtubm6UpqstQAgRi8UhISFr1qw5ffr0sWPHoqOjjx8/Tgjp1auXp6en0ilE" +
        "pV/YoU7JyspiLRlUBRXEMQvn5+c/evSIWUZV3ejPhqamJlYFNK2zUvbt26dqeO/du1cjH+Xm5g4dOrSgoODSpUuqZLrl1NbWavQt" +
        "pFavlVJ3cHtQo/7TKp5VVck2uh0wRnGfPXt27969r169Onjw4Pj4eKlU+vTp0z///DM1NXXJkiXULCgfJkyYUFdXFxYWduPGjbq6" +
        "ups3b4aGhtbW1k6YMIFPAZlMNmzYsJiYmNzc3MbGxsePH58+fZqKWwkhERERubm5YWFhV65cqaqqqq2tzc7O/uqrr+bMmaOqPu+8" +
        "805DQ8O4ceOSk5PLy8tLSkri4+Pnzp2rtLC3tzch5LPPPrt7925dXV16enpoaCgtqdx1I4RIJBJCyLlz5+rq6uhralFnRZ4/f75/" +
        "/35ra+vq6mrWwA4NDc3Kyrp+/TrPS2VkZAwZMoQQkpaWprhsqYU8e/YsPz9/yZIlBQUFL730krW1dQfWStEdaj2oUf9pFc8q7TNK" +
        "aZXbAQOET2I+NzeXUjdFIiMjWet2WcsoXV1duVc6lpeX8ynAzIEwQy1qvVdjY+PYsWOVZic5FikPHTqUVV7VUki5XD5gwABmySFD" +
        "hnh6elLluesml8urqqrEYjF9iF4KyV1npSZlkZycTAj5+9//rurQ/PnzqT+HDRumeK+AgAC6/Ntvv63UxeHh4a21Wobi0KFDzJLc" +
        "FeNTK6lUyvSd2glVRXeo9aBG/YdPb1Q7XpT2GaVnadH5gTHA67dlPDw8bty4sXnz5uHDh0skEqFQ+PLLL1O/LUMtI+GDra3t5cuX" +
        "FyxY0L17dzMzM2dn58jIyPT0dCpCUVtAJBKlp6fPmjXL09PTwsLCxcVl6tSpV65c8fLyIoSYm5snJSVt2bIlICDA0tLSxsbG399/" +
        "5cqV+/btU1UfCwuLlJSU1atX+/j4WFhYODs7h4eHc5SPj49/8803rays7OzsZs6ceerUKTMzMzpzylE3QoiNjU1sbKyfn59QKKQv" +
        "qEWdFdmzZw8h5L333lM8NHbsWFdX19jYWKXK1c4IBAJ7e/u//e1vp0+fZi3ubn8U3aHWgxr1n1bxrNI+o5RWuR0wPPAOVQAAMMqc" +
        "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" +
        "N27U1dXdvHkzNDS0trZ2woQJqi4okUgoXa6rq2PuNzMzs7a2trKyqq6uTkxM/Mc//qF47t69ezds2FBSUiKVSjdv3rxjxw57e3vF" +
        "lSoUb731VkVFxaRJk27fvl1bW5uamspaL8GTiIiI3NzcsLCwK1euVFVV1dbWZmdnf/XVV3PmzKEKvPPOOw0NDePGjUtOTi4vLy8p" +
        "KYmPj587dy53e5UG7zdv3ly8eDGVf9eiqnV1db/99tumTZv69ev3+PHjkSNHjh07ljqkhafUovaaPNuenp6+aNGipKQkJycnLe7S" +
        "Fk0DwBDgTsnX19crDeSphYCqVqGVl5erumBVVRXzuZtaHrd8+XLWRaZNm0YlKJhzYorfytFoKaSfnx+fpZBnz55lXqexsZGWSCbB" +
        "wcH0IndmPpeCWgqpqr2s+1LU1NRQKfKZM2fSy7eZl1I1oaqUESNGlJaW0iW18JRSawQHB7u6uvK8ptK2s/jzzz+pzwAW9Dp3tXdR" +
        "W0BpQwgh06dPZ+6ZNWsWPRzUWh4AvZ9QFYlE6enps2bNor465OLiMnXq1CtXrlDJXFtb28uXLy9YsKB79+5mZmbOzs6RkZHp6elK" +
        "hyuFjY1NbGysn58fcy4rKipq1apVrq6uFhYWPj4+O3bsUBq5z58/Pzo62t3dXSgU+vr6HjlyhBqQqh4RUlNTJ02a1KlTJxsbm4kT" +
        "J545c8bc3FzTDz9zc/OkpKQtW7YEBARYWlra2Nj4+/uvXLly3759VAELC4uUlJTVq1f7+PhYWFg4OzuHh4fTR5W2VylWVlbUs8X8" +
        "+fO1eQQzMbGxsfH29p4xY8ZPP/104cKFzp0700e18JRa1F6TT9sfPXpUUVHRkru0RdMAMAD0YxLp8OHDERERZ8+eZS2YMTAGDhzY" +
        "0NBALdkEAIA2zLmD9uHp06ebN2/OyMiYOXMmrAEAaDlmMEGHs2jRIurXAmxtbel5WgAAQOSu9wgEAi8vr/j4eNYqewAA0FJV8MUN" +
        "AABA5A4AAADiDgAAAOIOAAAA4g4AAADiDgAAEHcAAAAQdwAAABB3AAAAEHcAAAAQdwAAgLgDAACAuAMAAIC4AwAAgLgDAACAuAMA" +
        "AIC4AwAAxB0AAADEHQAAAMQdAAAAxB0AAADEHQAAIO4AAAAg7gAAACDuAAAAIO4AAAAg7gAAACDuAAAAcQcAAABxBwAAAHEHAAAA" +
        "cQcAAABxBwAAiDsAAACIOwAAAIg7AAAAiDsAAACIOwAAAIg7AABA3AEAAEDcAQAAQNwBAABA3AEAAPDn/wGUkRWJlxWVVwAAAABJ" +
        "RU5ErkJggg==" 
