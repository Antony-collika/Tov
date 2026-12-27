package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object SavedScriptRun {
    fun shortUrl(url: String): String {
        val host = AddressInput.hostOf(url).removePrefix("www.")
        val path = url.substringAfter("://", "")
            .substringAfter('/', "")
            .substringBefore('?').substringBefore('#')
        val shown = if (path.isBlank()) host else "$host/$path"
        return if (shown.length <= 64) shown else shown.take(61) + "…"
    }

    fun canContinueAfterLoad(
        newUrl: String,
        segmentStartUrl: String,
        scopeSites: List<String>,
        scopeAllSites: Boolean,
        scopeIncludeSubdomains: Boolean = false,
    ): Boolean {
        if (scopeAllSites || scopeSites.isNotEmpty()) {
            val probe = UserScript(
                id = "", name = "", description = "", code = "return 1;",
                sites = scopeSites, allSites = scopeAllSites,
                includeSubdomains = scopeIncludeSubdomains,
            )
            return UserScripts.matchesScope(probe, newUrl)
        }
        val newHost = AddressInput.hostOf(newUrl).removePrefix("www.")
        val startHost = AddressInput.hostOf(segmentStartUrl).removePrefix("www.")
        if (newHost.isBlank() || startHost.isBlank()) return false
        return newHost == startHost ||
            newHost.endsWith(".$startHost") ||
            startHost.endsWith(".$newHost")
    }
}

object AsyncScriptRun {

    data class Progress(
        val step: Int,
        val total: Int,
        val label: String,
        val resumeAt: Int,
    )

    sealed interface Poll {
        data class Running(val progress: Progress?) : Poll
        data class Done(val value: String, val progress: Progress?) : Poll
        data class Failed(val error: String, val progress: Progress?) : Poll
        data object Missing : Poll
    }

    fun harnessJs(code: String, runId: String): String =
        JsAssets.fill(
            "js/async-script-harness.js",
            "runId" to (JsonPrimitive(runId)).toString(),
            "code" to (code).toString(),
        ).trimIndent()

    fun startAtJs(completedSteps: Int, runId: String): String =
        JsAssets.fill(
            "js/async-script-start-at.js",
            "completedSteps" to (completedSteps).toString(),
            "runId" to (JsonPrimitive(runId)).toString(),
        )

    fun pollJs(runId: String): String =
        JsAssets.fill(
            "js/async-script-poll.js",
            "runId" to (JsonPrimitive(runId)).toString(),
        )

    fun parsePoll(json: String): Poll {
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }
            .getOrNull() ?: return Poll.Missing
        fun str(key: String): String =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }
                ?.contentOrNull ?: ""
        val progress = (o["progress"] as? JsonObject)?.let { p ->
            fun num(key: String): Int? =
                (p[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
            val step = num("step") ?: return@let null
            val total = num("total") ?: return@let null
            Progress(
                step = step,
                total = total,
                label = (p["label"] as? JsonPrimitive)?.contentOrNull ?: "",
                resumeAt = num("resumeAt") ?: step,
            )
        }
        return when (str("state")) {
            "running" -> Poll.Running(progress)
            "done" -> Poll.Done(str("value"), progress)
            "error" -> Poll.Failed(str("error"), progress)
            else -> Poll.Missing
        }
    }
}

object MotionBridge {
    data class Request(val name: String, val paramsJson: String)

        val POLL_JS: String by lazy {
        JsAssets.load("js/motion-bridge-poll.js")
    }

    fun resolveJs(ok: Boolean, message: String): String =
        JsAssets.fill(
            "js/motion-bridge-resolve.js",
            "branch" to if (ok) {
                JsAssets.fill(
                    "js/motion-bridge-resolve-ok.js",
                    "message" to (JsonPrimitive(message)).toString(),
                )
            } else {
                JsAssets.fill(
                    "js/motion-bridge-resolve-error.js",
                    "message" to (JsonPrimitive(message)).toString(),
                )
            },
        )

    fun parseRequest(json: String): Request? {
        if (json.isBlank()) return null
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
            ?: return null
        val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        return Request(name, (o["params"] as? JsonObject)?.toString() ?: "{}")
    }
}
