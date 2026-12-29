package com.example.byokchat.tools

import com.example.byokchat.ai.AiEvent
import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiRequest
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.ai.Role
import com.example.byokchat.browser.InMemoryUserScriptStore
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.chat.DEFAULT_TIMEOUT_MS
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.ProviderType
import com.example.byokchat.data.SettingsRepository
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject


object WebTools {

    const val WEB_AGENT_ID = "web-agent"

    val WEB_TOOL_UIDS: List<String> = listOf(
        "web.url", "web.navigation",
        "web.read_page", "web.find", "web.get_text", "web.read_download",
        "web.click", "web.fill", "web.upload", "web.select", "web.scroll", "web.key",
        "web.wait", "web.screenshot", "web.screenshot_full_page", "web.zoom", "web.drag", "web.swipe", "web.tab", "web.script",
        "web.create_script", "web.run_script", "web.batch",
    )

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

    const val SCRIPT_TIMEOUT_MS = 30_000L

    const val DEFAULT_SCRIPT_TASK = "Complete the browsing task."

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

    fun build(
        session: BrowserSessionGateway,
        interpreter: ScriptInterpreterDeps,
        vault: BrowserVault,
        audit: BrowserAuditLog,
        taskProvider: () -> String = { DEFAULT_SCRIPT_TASK },
        userScripts: UserScriptStore = InMemoryUserScriptStore(),
    ): List<Tool> {
        val auditSessionId: () -> String = { session.auditSessionId() }
        val verificationChain = VerificationScreenshotChain()
        fun webTool(
            uid: String,
            risk: Risk,
            description: String,
            schema: JsonObject,
            run: suspend (ToolEnv, JsonObject) -> String,
        ) = Tool(
            uid, ToolGroup.WEB, risk, uid.replace('.', '_'), description, schema,
            needsWorkspace = false,
            run = { env, args ->
                val runKey = currentRunKey()
                    ?: currentTurnId()?.let { "main:$it" }
                    ?: currentConversationId()
                    ?: "default"
                val verificationEligible =
                    verificationChain.isEligible(runKey, uid, args)
                val attachedImagesBefore = currentToolAttachedImageCount()
                try {
                    val blocked = session.beginAgentRun(
                        currentRunKey() ?: currentTurnId()?.let { "main:$it" },
                        currentConversationId(),
                        currentRunExplicitUserTask(),
                        currentRunTaskStartedAtMs(),
                        agentId = currentCallerAgentId(),
                        agentName = currentRunScope()?.agentName ?: "Main",
                        turnId = currentTurnId() ?: "",
                        turnNo = currentRunScope()?.turnNo ?: 0,
                    )
                    if (blocked != null) {
                        verificationChain.recordResult(runKey, sentImage = false)
                        webError(blocked)
                    } else session.withBrowserOperation {
                        val accessExempt = uid in setOf(
                            "web.navigate", "web.new_tab",
                            "web.list_tabs", "web.switch_tab",
                            "web.close_tab",
                        )
                        val access = if (accessExempt) {
                            null
                        } else {
                            session.ensureCurrentSiteAccess()
                        }
                        if (access != null && !access.isApproved) {
                            verificationChain.recordResult(
                                runKey, sentImage = false,
                            )
                            return@withBrowserOperation webError(
                                access.resultText()
                                    ?: "Access to this site was not approved.",
                            )
                        }
                        val result = run(env, args)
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
            ) { _, a -> executeClick(session, a.int("ref"), cell = a.str("cell")) },
            webTool(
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
                "web.upload", Risk.READ,
                "Attach one file from your playground to a file input on " +
                    "the page. Give a path inside a granted playground " +
                    "folder, for example \"folder_01/report.pdf\"; only " +
                    "playground files can be uploaded, files elsewhere " +
                    "on the device cannot. File inputs appear in the " +
                    "snapshot as file elements with a ref, their label " +
                    "and any accepted types. On a page with several " +
                    "file inputs, pass the ref of the input you want; " +
                    "with no ref, the file goes to the upload input " +
                    "you just clicked, or to the page's only file " +
                    "input, and if neither applies the result lists " +
                    "the inputs so you can retry with a ref. Open the " +
                    "page's upload control first if no file input is " +
                    "on the page yet. One file is attached per call, " +
                    "even when the input accepts multiple files.",
                schema {
                    str("path", "Playground path of the file to upload", required = true)
                    int(
                        "ref",
                        "Reference number of the file input to attach " +
                            "to. Needed when the page has several file " +
                            "inputs and you have not just clicked the " +
                            "one you want.",
                    )
                },
            ) { _, a -> executeUpload(session, a.reqStr("path"), a.int("ref")) },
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
            ) { _, a -> executeKey(session, a.reqStr("keys")) },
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
            ) { _, a -> executeDrag(session, a.reqStr("from"), a.reqStr("to")) },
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
            ) { _, a -> executeSwipe(session, a.reqStr("from"), a.reqStr("direction")) },
            webTool(
                "web.new_tab", Risk.READ,
                "Open a new AI tab, optionally with a URL. Returns the new tab's page snapshot.",
                schema { str("url", "Page to open in the new tab. Leave empty for a blank tab.") },
            ) { _, a ->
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
                "web.close_tab", Risk.READ,
                "Close an AI tab by its id. Returns the snapshot of the tab that becomes active.",
                schema { str("tab_id", "Id of the AI tab to close", required = true) },
            ) { _, a -> executeCloseTab(session, a.reqStr("tab_id")) },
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
                Tool(
                    tool.uid, tool.group, tool.risk, tool.defaultName, tool.defaultDescription,
                    tool.schema, needsWorkspace = false,
                    previewFn = { _, _ -> "Run a script on the current page. It is checked first, then you decide whether it runs." },
                    run = tool.run,
                )
            },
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
                    schemaProvider = { runScriptSchema(userScripts) },
                    run = tool.run,
                )
            },
            webTool(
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
            ) { _, a -> executeBatch(session, a) },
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
                errorResult = WebTools::webError,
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
                errorResult = WebTools::webError,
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
                "close closes an AI tab (needs tab_id; site permissions decide whether to ask) and returns the snapshot of the tab that becomes active. " +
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
            errorResult = WebTools::webError,
        )
        val scriptAt = middle.indexOfFirst { it.uid == "web.script" }
        return grouped + middle.take(scriptAt) + webTab + middle.drop(scriptAt)
    }

    internal class VerificationScreenshotChain {
        private val previousResultSentImageByRun = mutableMapOf<String, Boolean>()

        fun isEligible(runKey: String, uid: String, args: JsonObject): Boolean =
            synchronized(previousResultSentImageByRun) {
                previousResultSentImageByRun[runKey] == true
            } && WebTools.isVerificationMotion(uid, args)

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
}
