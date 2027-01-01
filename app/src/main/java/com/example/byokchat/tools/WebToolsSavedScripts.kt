package com.example.byokchat.tools

import com.example.byokchat.browser.LockedRoute
import com.example.byokchat.browser.ScriptApproval
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptApprovalOutcome
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.chat.ResolvedRef
import com.example.byokchat.chat.ScriptCheckInput
import com.example.byokchat.chat.interpret
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject


internal suspend fun WebTools.executeCreateScript(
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
        touchedRefs = touchedNumbers.mapNotNull { byRef[it] }
            .filter { !it.element.isLocked }
            .map { (ref, el) ->
                ResolvedRef(ref, el.role, el.label, describeElement(el))
            },
        lockedFieldKinds = refs.filter { it.element.isLocked }
            .map { it.element.sensitiveKind ?: "password" },
        touchesLockedField = touchedNumbers.any {
            byRef[it]?.element?.isLocked == true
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
    val decision = when (
        val outcome = session.requestUserScriptApproval(
            draft, verdict.explanation, verdict.clean,
            verdict.reason,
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

internal suspend fun WebTools.executeRunScript(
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
    var reapprovedNow = false
    if (approvalState !=
        com.example.byokchat.browser.ScriptApprovalState.CURRENT
    ) {
        val hostNow = com.example.byokchat.browser.AddressInput
            .hostOf(session.currentUrl())
        val outcome = session.requestScriptApproval(
            explanation = "Saved script \"${script.name}\" " +
                ScriptApproval.statusLabel(approvalState)
                    .lowercase() +
                ". Approving runs it now and approves this " +
                "exact code, sites and parameters again.",
            verdictClean = approvalState ==
                com.example.byokchat.browser
                    .ScriptApprovalState.EXPIRED,
            reason = ScriptApproval.statusLabel(approvalState),
            code = script.code,
            host = hostNow,
            scriptName = script.name,
        )
        if (!outcome.isApproved) {
            audit.log(
                auditSessionId(), "user_script.reapproval_denied",
                mapOf(
                    "name" to script.name,
                    "state" to approvalState.name,
                ),
            )
            return outcome.resultText()
                ?: ApprovalText.userDenied(null)
        }
        store.upsert(
            ScriptApproval.approvedCopy(
                script, System.currentTimeMillis(),
            ),
        )
        reapprovedNow = true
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
    if (!reapprovedNow) {
        val gateHost = com.example.byokchat.browser.AddressInput
            .hostOf(url)
        val gate = session.requestSavedScriptGate(
            gateHost, script.name,
        )
        if (!gate.isApproved) {
            return gate.resultText()
                ?: ApprovalText.userDenied(null)
        }
    }
    if (script.kind == com.example.byokchat.browser.MotionScripts.KIND_MOTION) {
        audit.log(
            auditSessionId(), "motion.run",
            mapOf("name" to script.name, "url" to url),
        )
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
    val refs = session.currentRefs()
    val byRef = refs.associateBy { it.ref }
    val touched = extractRefNumbers(script.code)
    val lockedTouched = touched.firstNotNullOfOrNull {
        byRef[it]?.element?.takeIf { el -> el.isLocked }
    }
    if (lockedTouched != null) {
        lockedGate(
            session, LockedRoute.SCRIPT,
            lockedTouched.sensitiveKind ?: "password",
        )?.let { return it }
    }
    val wrapped = UserScripts.wrapCode(script, values)
    val origin = ScriptCheckpoint.normalizeOrigin(url)
    when (val check = ScriptCheckpoint.check(wrapped, origin)) {
        is CheckpointResult.Blocked -> {
            audit.log(
                auditSessionId(), "user_script.blocked",
                mapOf("name" to script.name, "url" to url, "reason" to check.reason),
            )
            if (check.lockedField) {
                lockedGate(
                    session, LockedRoute.SCRIPT, "password",
                )?.let { return it }
            }
            return webError("Saved script \"${script.name}\" cannot run: ${check.reason}")
        }
        CheckpointResult.Allowed -> Unit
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
