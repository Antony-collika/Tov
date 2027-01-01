package com.example.byokchat.tools

import com.example.byokchat.browser.LockedRoute
import com.example.byokchat.browser.ScriptApproval
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScriptParam
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.chat.ResolvedRef
import com.example.byokchat.chat.ScriptCheckInput
import com.example.byokchat.chat.interpret
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put


internal suspend fun WebTools.executeScript(
    session: BrowserSessionGateway,
    interpreter: ScriptInterpreterDeps,
    audit: BrowserAuditLog,
    auditSessionId: () -> String,
    task: String,
    code: String,
): String {
    val url = session.currentUrl()
    val refs = session.currentRefs()
    val byRef = refs.associateBy { it.ref }
    val touchedNumbers = extractRefNumbers(code)
    val lockedTouched = touchedNumbers.firstNotNullOfOrNull {
        byRef[it]?.element?.takeIf { el -> el.isLocked }
    }
    if (lockedTouched != null) {
        lockedGate(
            session, LockedRoute.SCRIPT,
            lockedTouched.sensitiveKind ?: "password",
        )?.let { return it }
    }
    val origin = ScriptCheckpoint.normalizeOrigin(url)
    when (val check = ScriptCheckpoint.check(code, origin)) {
        is CheckpointResult.Blocked -> {
            audit.log(auditSessionId(), "script.blocked", mapOf("url" to url, "reason" to check.reason))
            if (check.lockedField) {
                lockedGate(
                    session, LockedRoute.SCRIPT, "password",
                )?.let { return it }
            }
            return ApprovalText.systemDenied(check.reason)
        }
        CheckpointResult.Allowed -> Unit
    }
    val stale = touchedNumbers.firstOrNull { it !in byRef }
    if (stale != null) return staleRefMessage(stale)
    val context = InterpreterContextBuilder.build(
        code = code,
        touchedRefs = touchedNumbers.mapNotNull { byRef[it] }
            .filter { !it.element.isLocked }
            .map { (ref, el) ->
                TouchedRef(ref, el.role, el.label, describeElement(el))
            },
        lockedFieldKinds = refs.filter { it.element.isLocked }
            .map { it.element.sensitiveKind ?: "password" },
        touchesLockedField = touchedNumbers.any {
            byRef[it]?.element?.isLocked == true
        },
        task = task,
        pageUrl = url,
        pageTitle = session.currentTitle(),
    )
    val input = ScriptCheckInput(
        code = context.code,
        touchedRefs = context.touchedRefs.map { ResolvedRef(it.ref, it.role, it.label, it.description) },
        lockedFieldKinds = context.lockedFieldKinds,
        touchesLockedField = context.touchesLockedField,
        task = context.task,
        pageUrl = context.pageUrl,
        pageTitle = context.pageTitle,
    )
    val verdict = interpret(input, interpreter::callModel)
    val host = com.example.byokchat.browser.AddressInput.hostOf(url)
    val approval = session.requestScriptApproval(
        verdict.explanation, verdict.clean, verdict.reason, code,
        host = host,
    )
    if (!approval.isApproved) {
        audit.log(
            auditSessionId(), "script.skipped",
            mapOf("url" to url, "clean" to verdict.clean.toString(), "reason" to (verdict.reason ?: "")),
        )
        return approval.resultText() ?: ApprovalText.userDenied(null)
    }
    audit.log(
        auditSessionId(), "script.approved",
        mapOf("url" to url, "clean" to verdict.clean.toString(), "reason" to (verdict.reason ?: "")),
    )
    val result = try {
        withTimeout(SCRIPT_TIMEOUT_MS) { session.runScriptApproved(code) }
    } catch (e: TimeoutCancellationException) {
        return webError("The script timed out after ${SCRIPT_TIMEOUT_MS / 1000} seconds.")
    }
    return "Script result: ${result.length} characters.\n" + LongContent.page(
        label = "script output",
        text = result,
        continuation = ContinuationCall("web_script"),
        noScopeNote = "Run a script that returns a smaller result.",
        untrusted = UntrustedKind.SCRIPT_OUTPUT,
    ) + "\nSnapshot after the script:\n" + renderSnapshotForModel(session.readPage())
}

internal fun WebTools.createScriptSchema(): JsonObject = buildJsonObject {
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

internal fun WebTools.userScriptCatalog(store: UserScriptStore): String {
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

internal fun WebTools.runScriptSchema(store: UserScriptStore): JsonObject {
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

internal fun WebTools.parseScriptDraft(args: JsonObject): Pair<UserScriptDraft?, String?> {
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

internal fun WebTools.draftStaticBlocker(draft: UserScriptDraft): String? {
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
