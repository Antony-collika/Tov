package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class AutoRunTiming(val label: String, val description: String) {
    EARLY(
        "As the page starts loading",
        "Runs before the page builds itself, so removed ads never flash. " +
            "The script watches for elements that arrive later.",
    ),
    AFTER_LOAD(
        "After the page loads",
        "Runs once the page has finished loading.",
    );

    companion object {
        fun fromName(name: String?): AutoRunTiming =
            entries.firstOrNull { it.name == name } ?: EARLY
    }
}

object AutoRunScripts {

    data class EarlyRegistration(
        val scriptId: String,
        val js: String,
        val originRules: Set<String>,
    ) {
        val key: String =
            scriptId + "|" + originRules.sorted().joinToString(",") +
                "|" + js.hashCode()
    }

    data class Decision(
        val script: UserScript,
        val run: Boolean,
        val skipReason: String? = null,
    )

    data class Report(
        val token: String,
        val scriptId: String,
        val outcome: String,
        val error: String,
        val trigger: String,
    )

    private val motionCall = Regex("""\bmotion\s*\(""")

    fun blocker(script: UserScript): String? = when {
        script.kind == MotionScripts.KIND_MOTION ->
            "Motion entries cannot auto-run: a recorded movement needs " +
                "its target chosen each run."
        script.params.any { it.required } ->
            "This script needs parameter values (" +
                script.params.filter { it.required }
                    .joinToString(", ") { it.name } +
                ") and auto-run has nobody to supply them. Make the " +
                "parameters optional, or run it by asking the agent."
        motionCall.containsMatchIn(script.code) ->
            "This script calls motion(...) as a step, which only works " +
                "while the agent runs it. Auto-run cannot replay movements."
        else -> null
    }

    fun wrappedCode(script: UserScript): String =
        UserScripts.wrapCode(script, JsonObject(emptyMap()))

    fun checkpointBlocker(
        script: UserScript,
        check: (code: String, origin: String) -> String?,
    ): String? {
        val wrapped = wrappedCode(script)
        val origins = originVariants(script).map { it.second }.distinct()
        var firstReason: String? = null
        for (origin in origins) {
            val reason = check(wrapped, origin)
            if (reason == null) return null
            if (firstReason == null) firstReason = reason
        }
        return firstReason
    }

    fun eligibilityBlocker(
        script: UserScript,
        check: (code: String, origin: String) -> String?,
    ): String? = blocker(script) ?: checkpointBlocker(script, check)

    fun originVariants(script: UserScript): List<Pair<Set<String>, String>> {
        if (script.allSites) return listOf(setOf("*") to "")
        val variants = mutableListOf<Pair<Set<String>, String>>()
        for (site in UserScripts.normalizeSites(script.sites)) {
            variants += setOf("https://$site") to "https://$site"
            variants += setOf("https://www.$site") to "https://www.$site"
            variants += setOf("http://$site") to "http://$site"
            variants += setOf("http://www.$site") to "http://www.$site"
            if (script.includeSubdomains) {
                variants += setOf("https://*.$site", "http://*.$site") to ""
            }
        }
        return variants
    }

    fun decisions(
        scripts: List<UserScript>,
        url: String,
        timing: AutoRunTiming?,
        adBlockAllowlist: Set<String>,
        check: (code: String, origin: String) -> String?,
        now: Long = System.currentTimeMillis(),
    ): List<Decision> {
        val host = AddressInput.hostOf(url)
        return scripts
            .filter { it.autoRun && it.enabled && ScriptApproval.isCurrent(it, now) }
            .filter { timing == null || it.autoRunTiming == timing }
            .filter { UserScripts.matchesScope(it, url) }
            .map { script ->
                val reason = when {
                    blocker(script) != null -> blocker(script)
                    CloudflareChallenge.isChallengeUrl(url) ->
                        "Cloudflare check page, left untouched"
                    script.allSites &&
                        AdBlock.isAllowlisted(host, adBlockAllowlist) ->
                        "ad blocking is off on this site"
                    script.allSites && AdBlock.isNeverBlock(host) ->
                        "sign-in, captcha or payment site"
                    else -> check(wrappedCode(script), originOf(url))
                }
                Decision(script, run = reason == null, skipReason = reason)
            }
    }

    fun originOf(url: String): String {
        val scheme = url.substringBefore("://", "")
        val host = AddressInput.hostOf(url)
        if (scheme.isBlank() || host.isBlank()) return ""
        val authority = url.substringAfter("://").substringBefore('/')
            .substringAfter('@')
        val port = authority.substringAfter(':', "")
            .takeIf { it.isNotBlank() && it.all { c -> c.isDigit() } }
        return if (port == null) "$scheme://$host" else "$scheme://$host:$port"
    }

    fun runJs(
        script: UserScript,
        adBlockAllowlist: Set<String>,
        scopeLevel: ScriptScopeLevel,
        token: String,
        trigger: String,
    ): String {
        val sites = UserScripts.normalizeSites(script.sites)
            .joinToString(",") { JsonPrimitive(it).toString() }
        val allowed = adBlockAllowlist
            .mapNotNull { UserScripts.normalizeSite(it) }
            .joinToString(",") { JsonPrimitive(it).toString() }
        val neverBlock = AdBlock.NEVER_BLOCK
            .joinToString(",") { JsonPrimitive(it).toString() }
        val guardRunIdPrefix = "autorun-" + script.id + "|"
        return JsAssets.fill(
            "js/auto-run.js",
            "allSites" to (script.allSites).toString(),
            "includeSubdomains" to (script.includeSubdomains).toString(),
            "sites" to (sites).toString(),
            "allowed" to (allowed).toString(),
            "neverBlock" to (neverBlock).toString(),
            "cloudflareCheck" to (CloudflareChallenge.JS_CHECK).toString(),
            "guardRunIdPrefix" to (JsonPrimitive(guardRunIdPrefix)).toString(),
            "token" to (JsonPrimitive(token)).toString(),
            "scriptId" to (JsonPrimitive(script.id)).toString(),
            "trigger" to (JsonPrimitive(trigger)).toString(),
            "scopeLevel" to (JsonPrimitive(scopeLevel.name)).toString(),
            "scopeGuard" to (ScriptLifetime.installGuardJsForCurrentPage(scopeLevel)).toString(),
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            "wrappedCode" to (wrappedCode(script)).toString(),
        ).trimIndent()
    }

    sealed interface FireResult {
        data object Ran : FireResult
        data class Skipped(val reason: String) : FireResult
        data class WrapperError(val message: String) : FireResult
    }

    fun classifyFireResult(result: String): FireResult = when {
        result == "run:entered" || result == "run:finished" ||
            result == "run:error" -> FireResult.Ran
        result.startsWith("skipped:") ->
            FireResult.Skipped(result.removePrefix("skipped:"))
        else -> FireResult.WrapperError(
            result.removePrefix("error:").take(200),
        )
    }

    fun recordsAsRun(outcome: String): Boolean =
        outcome == "entered" || outcome == "finished" ||
            outcome == "error" || outcome == "locked_changed"

    fun parseReport(json: String): Report? {
        if (json.isBlank() || json.length > 4096) return null
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }
            .getOrNull() ?: return null
        fun str(key: String): String? =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val token = str("token")?.takeIf { it.isNotBlank() } ?: return null
        val id = str("id")?.takeIf { it.isNotBlank() } ?: return null
        val outcome = str("outcome")?.takeIf {
            it == "entered" || it == "finished" ||
            it == "error" || it == "locked_changed"
        } ?: return null
        return Report(
            token = token,
            scriptId = id,
            outcome = outcome,
            error = (str("error") ?: "").take(200),
            trigger = (str("trigger") ?: "").take(32),
        )
    }
}
