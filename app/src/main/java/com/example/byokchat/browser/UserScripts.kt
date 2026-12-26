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

data class UserScriptParam(
    val name: String,
    val type: String,
    val required: Boolean = false,
    val description: String = "",
)

data class UserScript(
    val id: String,
    val name: String,
    val description: String,
    val code: String,
    val params: List<UserScriptParam> = emptyList(),
    val sites: List<String> = emptyList(),
    val allSites: Boolean = false,
    val includeSubdomains: Boolean = false,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val kind: String = MotionScripts.KIND_INTENT,
    val autoRun: Boolean = false,
    val autoRunTiming: AutoRunTiming = AutoRunTiming.EARLY,
    val approvedHash: String = "",
    val approvedAt: Long = 0L,
    val approvalRevoked: Boolean = false,
) {
    fun scopeSummary(): String = when {
        allSites -> "all sites"
        includeSubdomains ->
            sites.joinToString(", ") + " (subdomains included)"
        else -> sites.joinToString(", ")
    }
}

data class UserScriptDraft(
    val name: String,
    val description: String,
    val code: String,
    val params: List<UserScriptParam> = emptyList(),
    val sites: List<String> = emptyList(),
    val allSites: Boolean = false,
    val kind: String = MotionScripts.KIND_INTENT,
    val includeSubdomains: Boolean = false,
)

data class UserScriptApprovalDecision(
    val sites: List<String>,
    val allSites: Boolean,
    val includeSubdomains: Boolean = false,
)

sealed interface UserScriptApprovalOutcome {
    data class Approved(val decision: UserScriptApprovalDecision) : UserScriptApprovalOutcome
    data class Denied(val reason: String? = null) : UserScriptApprovalOutcome
    data class TimedOut(val waitMs: Long) : UserScriptApprovalOutcome
    data object Cancelled : UserScriptApprovalOutcome
}

data class UserScriptApprovalRequest(
    val draft: UserScriptDraft,
    val result: CompletableDeferred<UserScriptApprovalOutcome> = CompletableDeferred(),
    val explanation: String = "",
    val verdictClean: Boolean = true,
)

interface UserScriptStore {
    fun list(): List<UserScript>
    fun upsert(script: UserScript)
    fun delete(id: String)
    fun setEnabled(id: String, enabled: Boolean)

    fun setAutoRun(id: String, autoRun: Boolean, timing: AutoRunTiming) {
        val script = list().firstOrNull { it.id == id } ?: return
        upsert(script.copy(autoRun = autoRun, autoRunTiming = timing))
    }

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

    fun normalizeSites(raw: List<String>): List<String> =
        raw.mapNotNull { normalizeSite(it) }.distinct()

    fun invalidSites(raw: List<String>): List<String> =
        raw.map { it.trim() }.filter { it.isNotEmpty() && normalizeSite(it) == null }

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
            autoRun = autoRun,
            autoRunTiming = autoRunTiming,
        ), createdAt) to null
    }

    fun matchesScope(script: UserScript, url: String): Boolean {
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

    sealed interface ParamCheck {
        data class Ok(val values: JsonObject) : ParamCheck
        data class Error(val cause: String) : ParamCheck
    }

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

    fun wrapCode(script: UserScript, values: JsonObject): String =
        "(async function (args) {\n" +
            "var motion = function (name, params) { return new Promise(function (resolve, reject) {" +
            "window.__tovMotionQueue = window.__tovMotionQueue || [];" +
            "window.__tovMotionQueue.push({name: String(name), params: params || {}, resolve: resolve, reject: reject});" +
            "}); };\n" +
            "${script.code}\n})(${values})"

    fun formatParams(params: List<UserScriptParam>): String =
        params.joinToString("\n") { param ->
            "${param.name} | ${param.type} | " +
                (if (param.required) "required" else "optional") +
                (if (param.description.isNotBlank()) " | ${param.description}" else "")
        }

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
                params = if (kind == MotionScripts.KIND_MOTION) {
                    MotionScripts.defaultParams("")
                } else params,
                sites = sites,
                allSites = allSites,
                includeSubdomains =
                    (o["includeSubdomains"] as? JsonPrimitive)
                        ?.booleanOrNull ?: true,
                enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
                createdAt = (o["createdAt"] as? JsonPrimitive)?.contentOrNull
                    ?.toLongOrNull() ?: 0L,
                kind = kind,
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
