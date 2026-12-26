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

    fun harnessJs(code: String, runId: String): String = """
(function () {
  function stringify(v) {
    if (v === undefined || v === null) return "null";
    if (typeof v === "object") {
      try { return JSON.stringify(v); } catch (e) { return String(v); }
    }
    return String(v);
  }
  function messageOf(e) {
    return (e && e.message) ? String(e.message) : String(e);
  }
  if (window.__tovRecordedContinueFor !== ${JsonPrimitive(runId)}) {
    window.__tovRecordedStartAt = 0;
  }
  window.__tovRecordedContinueFor = null;
  window.__tovRecordedProgress = null;
  var slot = { id: ${JsonPrimitive(runId)}, state: "running", value: "", error: "" };
  window.__tovScriptRun = slot;
  try {
    var result = ($code);
    if (result && typeof result.then === "function") {
      result.then(function (v) {
        slot.state = "done"; slot.value = stringify(v);
      }, function (e) {
        slot.state = "error"; slot.error = messageOf(e);
      });
    } else {
      slot.state = "done"; slot.value = stringify(result);
    }
  } catch (e) {
    slot.state = "error"; slot.error = messageOf(e);
  }
  return "started";
})()
""".trimIndent()

    fun startAtJs(completedSteps: Int, runId: String): String =
        "window.__tovRecordedStartAt = $completedSteps;" +
            "window.__tovRecordedContinueFor = ${JsonPrimitive(runId)}; 'ok'"

    fun pollJs(runId: String): String =
        "(function(){var s=window.__tovScriptRun;" +
            "if(!s||s.id!==${JsonPrimitive(runId)})" +
            "return JSON.stringify({state:\"missing\"});" +
            "return JSON.stringify({state:s.state,value:s.value,error:s.error," +
            "progress:window.__tovRecordedProgress||null});})()"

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

    val POLL_JS: String =
        "(function(){var q=window.__tovMotionQueue||[];" +
            "if(!q.length||q[0].__tovTaken)return '';" +
            "q[0].__tovTaken=true;" +
            "return JSON.stringify({name:q[0].name,params:q[0].params||{}});})()"

    fun resolveJs(ok: Boolean, message: String): String =
        "(function(){var q=window.__tovMotionQueue||[];var r=q.shift();" +
            "if(!r)return 'none';" +
            if (ok) "r.resolve(" + JsonPrimitive(message) + ");"
            else "r.reject(new Error(" + JsonPrimitive(message) + "));" +
            "return 'done';})()"

    fun parseRequest(json: String): Request? {
        if (json.isBlank()) return null
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
            ?: return null
        val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        return Request(name, (o["params"] as? JsonObject)?.toString() ?: "{}")
    }
}
