package com.example.byokchat.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * User script store (Duy, 16/12/2026): a script the AI writes once, the
 * user approves once (with its site scope), and later runs reuse
 * without asking again — as long as it stays enabled and the current
 * page is inside the approved scope. The stored code is never shown
 * back to the model at run time; the model only picks the script and
 * passes the declared parameters.
 *
 * This file is the pure core: the model, scope matching, parameter
 * validation, the JSON codec behind persistence, and the wrapper that
 * injects parameters as a JSON-encoded `args` object (never string
 * interpolation into the code). Persistence itself lives in
 * [BrowserStore] (same SharedPreferences file as the rest of the
 * browser data); execution goes through the same fence as web.script.
 */

/** One declared parameter of a saved script. [type] is string, number or boolean. */
data class UserScriptParam(
    val name: String,
    val type: String,
    val required: Boolean = false,
    val description: String = "",
)

/** A script in the store. [sites] empty + [allSites] false never happens: validation requires one or the other. */
data class UserScript(
    val id: String,
    val name: String,
    val description: String,
    val code: String,
    val params: List<UserScriptParam> = emptyList(),
    /**
     * Approved site hosts (bare, e.g. "youtube.com"). A site
     * covers its exact host and the www/bare pair only, unless
     * [includeSubdomains] was ticked separately at approval.
     */
    val sites: List<String> = emptyList(),
    /** Approved for every site. */
    val allSites: Boolean = false,
    /**
     * Subdomains of [sites] are included too. A separate tick
     * at approval (chunk 3); default off, so a new approval
     * covers the exact host only. Scripts saved before this
     * tick existed decode with it on, because their approval
     * already included subdomains.
     */
    val includeSubdomains: Boolean = false,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    /** Tag: "intent" (semantic program) or "motion" (recorded hand movement). */
    val kind: String = MotionScripts.KIND_INTENT,
    /**
     * Run by itself on every matching page load, without the AI
     * and without asking again (see [AutoRunScripts]). Default
     * OFF, for old scripts and new ones alike; only the user
     * switches it on, per script, in Saved scripts. A draft the
     * agent proposes never carries it.
     */
    val autoRun: Boolean = false,
    /** When auto-run fires; early by default so removed ads never flash. */
    val autoRunTiming: AutoRunTiming = AutoRunTiming.EARLY,
    val approvedHash: String = "",
    val approvedAt: Long = 0L,
    val approvalRevoked: Boolean = false,
) {
    /** Plain scope summary for the user and for the model catalog. */
    fun scopeSummary(): String = when {
        allSites -> "all sites"
        includeSubdomains ->
            sites.joinToString(", ") + " (subdomains included)"
        else -> sites.joinToString(", ")
    }
}

/** What the AI proposes when creating a script, before the user approves it. */
data class UserScriptDraft(
    val name: String,
    val description: String,
    val code: String,
    val params: List<UserScriptParam> = emptyList(),
    val sites: List<String> = emptyList(),
    val allSites: Boolean = false,
    val kind: String = MotionScripts.KIND_INTENT,
    /** Proposed subdomain inclusion; the user's tick decides. */
    val includeSubdomains: Boolean = false,
)

/** The scope the user approved in the dialog (possibly edited). */
data class UserScriptApprovalDecision(
    val sites: List<String>,
    val allSites: Boolean,
    /** The separate subdomain tick, as the user left it. */
    val includeSubdomains: Boolean = false,
)

/**
 * The answer to a create-script approval (audit item 2): approved
 * with its scope, denied by the user with an optional reason, timed
 * out with no answer (never reported as a denial), or cancelled
 * because the task ended first.
 */
sealed interface UserScriptApprovalOutcome {
    data class Approved(val decision: UserScriptApprovalDecision) : UserScriptApprovalOutcome
    data class Denied(val reason: String? = null) : UserScriptApprovalOutcome
    data class TimedOut(val waitMs: Long) : UserScriptApprovalOutcome
    data object Cancelled : UserScriptApprovalOutcome
}

/** A create-script approval waiting for the user. Resolved via [BrowserSession.resolveUserScriptApproval]. */
data class UserScriptApprovalRequest(
    val draft: UserScriptDraft,
    val result: CompletableDeferred<UserScriptApprovalOutcome> = CompletableDeferred(),
    /** Plain-language checker explanation of what the code does. */
    val explanation: String = "",
    /** Checker verdict; a script that is not clean never reaches here. */
    val verdictClean: Boolean = true,
)

/**
 * Where saved scripts live. [BrowserStore] is the on-device
 * implementation; [InMemoryUserScriptStore] serves tests and the
 * no-store fallback.
 */
interface UserScriptStore {
    fun list(): List<UserScript>
    fun upsert(script: UserScript)
    fun delete(id: String)
    fun setEnabled(id: String, enabled: Boolean)

    /** Switch one script's auto-run on or off, with its timing. User action only. */
    fun setAutoRun(id: String, autoRun: Boolean, timing: AutoRunTiming) {
        val script = list().firstOrNull { it.id == id } ?: return
        upsert(script.copy(autoRun = autoRun, autoRunTiming = timing))
    }

    /** By id, else by exact name, else by case-insensitive name. */
    fun find(idOrName: String): UserScript? {
        val all = list()
        val key = idOrName.trim()
        return all.firstOrNull { it.id == key }
            ?: all.firstOrNull { it.name == key }
            ?: all.firstOrNull { it.name.equals(key, ignoreCase = true) }
    }
}

class InMemoryUserScriptStore(initial: List<UserScript> = emptyList()) : UserScriptStore {
    private val lock = Any()
    private val scripts = initial.toMutableList()

    override fun list(): List<UserScript> = synchronized(lock) { scripts.toList() }

    override fun upsert(script: UserScript) {
        synchronized(lock) {
            val i = scripts.indexOfFirst { it.id == script.id }
            if (i >= 0) scripts[i] = script else scripts += script
        }
    }

    override fun delete(id: String) {
        synchronized(lock) { scripts.removeAll { it.id == id } }
    }

    override fun setEnabled(id: String, enabled: Boolean) {
        synchronized(lock) {
            val i = scripts.indexOfFirst { it.id == id }
            if (i >= 0) scripts[i] = scripts[i].copy(enabled = enabled)
        }
    }
}

object UserScripts {

    val PARAM_TYPES = setOf("string", "number", "boolean")

    private val paramNamePattern = Regex("""^[A-Za-z_$][A-Za-z0-9_$]*$""")
    private val hostPattern = Regex("""^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$""")

    /**
     * Normalizes one proposed site entry to a bare host, or null when it
     * cannot be read as one. Accepts "youtube.com", "www.youtube.com",
     * "*.youtube.com" and full URLs; the stored form drops www. so
     * the bare host and its www pair are one site. Subdomains are
     * a separate approval tick, never implied by the host entry.
     */
    fun normalizeSite(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty()) return null
        if (s.startsWith("*.")) s = s.removePrefix("*.")
        if ("://" in s) s = AddressInput.hostOf(s)
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfter('@').substringBefore(':').trimEnd('.')
            .removePrefix("www.")
        if (s == "localhost") return s
        return s.takeIf { hostPattern.matches(it) }
    }

    /** Normalized, de-duplicated sites; entries that are not hosts are dropped. */
    fun normalizeSites(raw: List<String>): List<String> =
        raw.mapNotNull { normalizeSite(it) }.distinct()

    /** Entries of [raw] that could not be read as a site host. */
    fun invalidSites(raw: List<String>): List<String> =
        raw.map { it.trim() }.filter { it.isNotEmpty() && normalizeSite(it) == null }

    /**
     * Structural check of a proposed script. Returns the specific cause
     * when it cannot be saved, null when it can be saved (or, on the
     * agent path, go to the user for approval). [existingNames] are the
     * names already in the store. The rules are identical whoever
     * creates the script; [forUser] only rewords the causes that would
     * otherwise address the model ("ask the user", `all_sites`) for the
     * person typing in the Saved scripts sheet.
     */
    fun validateDraft(
        draft: UserScriptDraft,
        existingNames: List<String> = emptyList(),
        forUser: Boolean = false,
    ): String? {
        if (draft.name.isBlank()) return "The script needs a name."
        if (existingNames.any { it.equals(draft.name.trim(), ignoreCase = true) }) {
            return "A saved script named \"${draft.name.trim()}\" already exists. " +
                if (forUser) "Pick a different name, or edit or delete the existing one first."
                else "Pick a different name, or ask the user to edit or delete the existing one in Browser settings."
        }
        if (draft.description.isBlank()) {
            return if (forUser) {
                "The script needs a short description, so you can tell what it does."
            } else {
                "The script needs a short description the user can read before approving it."
            }
        }
        if (draft.kind !in MotionScripts.KINDS) {
            return "Kind \"${draft.kind}\" is not intent or motion."
        }
        if (draft.code.isBlank()) {
            return if (draft.kind == MotionScripts.KIND_MOTION) {
                "The motion profile is empty. Record the gesture first."
            } else "The script code is empty."
        }
        if (draft.kind == MotionScripts.KIND_MOTION) {
            MotionScripts.decode(draft.code).second?.let { return it }
            val extra = draft.params.map { it.name } - setOf("cell")
            if (extra.isNotEmpty()) {
                return "Recorded scripts take only the start cell; " +
                    "remove ${extra.joinToString(", ")}."
            }
        }
        val seen = mutableSetOf<String>()
        for (param in draft.params) {
            if (!paramNamePattern.matches(param.name)) {
                return "Parameter name \"${param.name}\" is not a valid name. " +
                    "Use letters, digits, _ or $, not starting with a digit."
            }
            if (!seen.add(param.name)) return "Parameter \"${param.name}\" is declared twice."
            if (param.type !in PARAM_TYPES) {
                return "Parameter \"${param.name}\" has type \"${param.type}\". " +
                    "Supported types are string, number and boolean."
            }
        }
        if (!draft.allSites) {
            val invalid = invalidSites(draft.sites)
            if (invalid.isNotEmpty()) {
                return "These scope entries are not site hosts: ${invalid.joinToString(", ")}. " +
                    if (forUser) "Give hosts like youtube.com, or turn on \"Allow on all sites\"."
                    else "Give hosts like youtube.com, or set all_sites for every site."
            }
            if (normalizeSites(draft.sites).isEmpty()) {
                return if (forUser) {
                    "The script needs a scope: list the sites it may run on, " +
                        "or turn on \"Allow on all sites\"."
                } else {
                    "The script needs a scope: a list of sites it may run on, or all_sites."
                }
            }
        }
        return null
    }

    /**
     * Turns a draft typed by the user in the Saved scripts sheet into
     * a stored script, under exactly the agent path's rules: the same
     * [validateDraft] check (user-worded causes), sites normalized and
     * de-duplicated, an all-sites scope stored with no site list.
     * Returns the script to upsert, or the specific cause it cannot be
     * saved. [id] and [createdAt] are injected so this stays testable;
     * the sheet passes a fresh UUID and the current time. No approval
     * step: the user writing and saving it themselves is the approval.
     */
    fun buildManualScript(
        draft: UserScriptDraft,
        existingNames: List<String>,
        enabled: Boolean,
        id: String,
        createdAt: Long,
        autoRun: Boolean = false,
        autoRunTiming: AutoRunTiming = AutoRunTiming.EARLY,
    ): Pair<UserScript?, String?> {
        validateDraft(draft, existingNames, forUser = true)?.let { return null to it }
        return ScriptApproval.approvedCopy(UserScript(
            id = id,
            name = draft.name.trim(),
            description = draft.description.trim(),
            code = draft.code,
            params = draft.params,
            sites = if (draft.allSites) emptyList() else normalizeSites(draft.sites),
            allSites = draft.allSites,
            includeSubdomains = !draft.allSites && draft.includeSubdomains,
            enabled = enabled,
            createdAt = createdAt,
            kind = draft.kind,
            // The user typing it in the sheet may switch auto-run
            // on in the same form; that is their decision, made
            // with the code and scope in front of them.
            autoRun = autoRun,
            autoRunTiming = autoRunTiming,
        ), createdAt) to null
    }

    /**
     * Is [url]'s host inside the script's approved scope? A site
     * entry covers the exact host and its www/bare pair
     * (youtube.com covers www.youtube.com). Subdomains such as
     * m.youtube.com are inside only when the separate subdomain
     * tick was approved ([UserScript.includeSubdomains]). A
     * blank or host-less URL is never in scope, not even for an
     * all-sites script — there is no page to run on.
     */
    fun matchesScope(script: UserScript, url: String): Boolean {
        // No scheme = no real page (about:blank reads as host "about"
        // through hostOf, so the scheme check has to come first).
        if ("://" !in url) return false
        val host = AddressInput.hostOf(url)
        if (host.isBlank()) return false
        if (script.allSites) return true
        val bare = host.removePrefix("www.")
        return script.sites.any { site ->
            val root = normalizeSite(site) ?: return@any false
            bare == root ||
                (script.includeSubdomains && bare.endsWith(".$root"))
        }
    }

    /** Result of checking run parameters against the declared schema. */
    sealed interface ParamCheck {
        /** Normalized values, declared order, optional-missing omitted. */
        data class Ok(val values: JsonObject) : ParamCheck
        data class Error(val cause: String) : ParamCheck
    }

    /**
     * Validates the model's parameters against the declared schema:
     * unknown parameters are rejected, required ones must be present,
     * and each value must really be of the declared type (a number
     * given as text is an error, never silently converted).
     */
    fun validateParams(script: UserScript, given: JsonObject?): ParamCheck {
        val input = given ?: JsonObject(emptyMap())
        val declared = script.params.associateBy { it.name }
        val unknown = input.keys.filter { it !in declared }
        if (unknown.isNotEmpty()) {
            val known = if (declared.isEmpty()) "it declares no parameters"
            else "its parameters are: " + script.params.joinToString(", ") {
                "${it.name} (${it.type}${if (it.required) ", required" else ""})"
            }
            return ParamCheck.Error(
                "Script \"${script.name}\" has no parameter named " +
                    unknown.joinToString(", ") { "\"$it\"" } + "; $known.",
            )
        }
        val out = linkedMapOf<String, JsonPrimitive>()
        for (param in script.params) {
            val value = input[param.name]
            if (value == null || value is JsonNull) {
                if (param.required) {
                    return ParamCheck.Error(
                        "Script \"${script.name}\" needs parameter \"${param.name}\" " +
                            "(${param.type})" +
                            (if (param.description.isNotBlank()) ": ${param.description}" else "") +
                            ". It was not given.",
                    )
                }
                continue
            }
            val primitive = value as? JsonPrimitive
                ?: return ParamCheck.Error(
                    "Parameter \"${param.name}\" of script \"${script.name}\" must be a " +
                        "${param.type}, not an object or list.",
                )
            val ok = when (param.type) {
                "string" -> primitive.isString
                "number" -> !primitive.isString && primitive.booleanOrNull == null &&
                    primitive.doubleOrNull?.isFinite() == true
                "boolean" -> primitive.booleanOrNull != null
                else -> false
            }
            if (!ok) {
                return ParamCheck.Error(
                    "Parameter \"${param.name}\" of script \"${script.name}\" must be a " +
                        "${param.type}; the value given was ${describeValue(primitive)}.",
                )
            }
            out[param.name] = primitive
        }
        return ParamCheck.Ok(JsonObject(out))
    }

    private fun describeValue(value: JsonPrimitive): String = when {
        value.isString -> "the text \"${value.content.take(60)}\""
        value.booleanOrNull != null -> "the boolean ${value.content}"
        else -> "the number ${value.content}"
    }

    /**
     * The code actually evaluated in the page: the stored code as an
     * async function body with the validated parameters injected as
     * one JSON-encoded `args` object. Values are data, never
     * interpolated into the code text. The script reads `args.<name>`,
     * may `await` bounded waits (recorded scripts wait per step),
     * and may `return` a value to report; the run harness in
     * [AsyncScriptRun] waits for the async outcome and surfaces a
     * thrown error with its specific cause. No trailing semicolon:
     * the harness embeds this call as an expression.
     */
    fun wrapCode(script: UserScript, values: JsonObject): String =
        "(async function (args) {\n" +
            // Intent scripts may call a recorded motion as one step:
            //   await motion("Swipe up", {cell:"E11"});
            // The app picks the request up while the script runs.
            "var motion = function (name, params) { return new Promise(function (resolve, reject) {" +
            "window.__tovMotionQueue = window.__tovMotionQueue || [];" +
            "window.__tovMotionQueue.push({name: String(name), params: params || {}, resolve: resolve, reject: reject});" +
            "}); };\n" +
            "${script.code}\n})(${values})"

    // ------------------------------------------------- params as text
    // The store UI edits parameters as one line each:
    //   seconds | number | required | Second to seek to
    // The description may itself contain | — only the first three
    // separators split.

    fun formatParams(params: List<UserScriptParam>): String =
        params.joinToString("\n") { param ->
            "${param.name} | ${param.type} | " +
                (if (param.required) "required" else "optional") +
                (if (param.description.isNotBlank()) " | ${param.description}" else "")
        }

    /** Parses the UI's parameter lines; the error names the bad line. */
    fun parseParams(text: String): Pair<List<UserScriptParam>, String?> {
        val params = mutableListOf<UserScriptParam>()
        for ((index, rawLine) in text.lines().withIndex()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split("|", limit = 4).map { it.trim() }
            if (parts.size < 2) {
                return emptyList<UserScriptParam>() to
                    "Parameter line ${index + 1} needs at least a name and a type, " +
                    "like: seconds | number | required | Second to seek to"
            }
            val required = when (parts.getOrNull(2)?.lowercase()) {
                null, "", "optional" -> false
                "required" -> true
                else -> return emptyList<UserScriptParam>() to
                    "Parameter line ${index + 1}: write required or optional, " +
                    "not \"${parts[2]}\"."
            }
            params += UserScriptParam(
                name = parts[0],
                type = parts[1].lowercase(),
                required = required,
                description = parts.getOrNull(3) ?: "",
            )
        }
        return params to null
    }

    // ------------------------------------------------------------ codec
    // kotlinx.serialization JSON (not org.json) so the round-trip is
    // covered by JVM unit tests. Decoding is defensive: a corrupt entry
    // is skipped, never a crash — same rule as the rest of BrowserStore.

    fun encode(scripts: List<UserScript>): String = buildJsonArray {
        for (script in scripts) {
            add(buildJsonObject {
                put("id", script.id)
                put("name", script.name)
                put("description", script.description)
                put("code", script.code)
                put("params", buildJsonArray {
                    for (param in script.params) {
                        add(buildJsonObject {
                            put("name", param.name)
                            put("type", param.type)
                            put("required", param.required)
                            put("description", param.description)
                        })
                    }
                })
                put("sites", buildJsonArray { script.sites.forEach { add(JsonPrimitive(it)) } })
                put("allSites", script.allSites)
                put("includeSubdomains", script.includeSubdomains)
                put("enabled", script.enabled)
                put("createdAt", script.createdAt)
                put("kind", script.kind)
                put("autoRun", script.autoRun)
                put("autoRunTiming", script.autoRunTiming.name)
                put("approvedHash", script.approvedHash)
                put("approvedAt", script.approvedAt)
                put("approvalRevoked", script.approvalRevoked)
            })
        }
    }.toString()

    fun decode(raw: String?): List<UserScript> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val code = o.str("code")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val params = (o["params"] as? JsonArray).orEmpty().mapNotNull { p ->
                val po = p as? JsonObject ?: return@mapNotNull null
                val pname = po.str("name")?.takeIf { paramNamePattern.matches(it) }
                    ?: return@mapNotNull null
                val ptype = po.str("type")?.takeIf { it in PARAM_TYPES }
                    ?: return@mapNotNull null
                UserScriptParam(
                    name = pname,
                    type = ptype,
                    required = (po["required"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    description = po.str("description") ?: "",
                )
            }
            val sites = normalizeSites(
                (o["sites"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            )
            val allSites = (o["allSites"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (!allSites && sites.isEmpty()) return@mapNotNull null
            val kind = o.str("kind")?.takeIf { it in MotionScripts.KINDS }
                ?: MotionScripts.KIND_INTENT
            UserScript(
                id = id,
                name = name,
                description = o.str("description") ?: "",
                code = code,
                // Fixed recordings take only the start cell;
                // older motion entries declared end/speed/hold too.
                params = if (kind == MotionScripts.KIND_MOTION) {
                    MotionScripts.defaultParams("")
                } else params,
                sites = sites,
                allSites = allSites,
                // Saved before the subdomain tick existed: that
                // approval included subdomains, so it keeps them.
                // Every new save writes the tick explicitly.
                includeSubdomains =
                    (o["includeSubdomains"] as? JsonPrimitive)
                        ?.booleanOrNull ?: true,
                enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
                createdAt = (o["createdAt"] as? JsonPrimitive)?.contentOrNull
                    ?.toLongOrNull() ?: 0L,
                kind = kind,
                // Scripts saved before auto-run existed have no
                // field: they decode with auto-run OFF, never on.
                autoRun = (o["autoRun"] as? JsonPrimitive)?.booleanOrNull ?: false,
                autoRunTiming = AutoRunTiming.fromName(o.str("autoRunTiming")),
                approvedHash = o.str("approvedHash") ?: "",
                approvedAt = (o["approvedAt"] as? JsonPrimitive)?.contentOrNull
                    ?.toLongOrNull() ?: 0L,
                approvalRevoked =
                    (o["approvalRevoked"] as? JsonPrimitive)?.booleanOrNull ?: false,
            ).let { script ->
                if (!o.containsKey("approvedHash") &&
                    !script.approvalRevoked
                ) {
                    ScriptApproval.approvedCopy(
                        script,
                        script.createdAt.takeIf { it > 0 }
                            ?: System.currentTimeMillis(),
                    )
                } else {
                    script
                }
            }
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
}
