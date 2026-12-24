package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Helpers shared by saved intent scripts that survive a page load. */
object SavedScriptRun {
    /** Host + path of a URL, capped — enough to recognise the page. */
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

/**
 * Running a script that may `await`: evaluateJavascript returns at
 * once and cannot hand back a Promise result, so the code runs
 * inside a harness that stores its outcome in a slot the app polls
 * (bounded by the caller's deadline). Progress reported by a
 * recorded script rides along, so a page load that destroys the
 * slot still names the step reached — and the app can continue the
 * recorded script from the next step on the new page.
 */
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
        /** No slot: the document was replaced (page load) or the slot was cleared. */
        data object Missing : Poll
    }

    /**
     * Wrap [code] (an expression, e.g. a saved script's async call)
     * so its sync or async outcome lands in the slot. Returns the
     * literal "started" when the harness parsed and ran; anything
     * else means the code was not an expression and the caller
     * should fall back to evaluating it directly, as before.
     * A continuation segment first sets [startAtJs] with this run's
     * id; any other run starts recorded steps from the beginning.
     */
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

    /** Mark the next harness run [runId] as continuing after [completedSteps]. */
    fun startAtJs(completedSteps: Int, runId: String): String =
        "window.__tovRecordedStartAt = $completedSteps;" +
            "window.__tovRecordedContinueFor = ${JsonPrimitive(runId)}; 'ok'"

    fun pollJs(runId: String): String =
        "(function(){var s=window.__tovScriptRun;" +
            "if(!s||s.id!==${JsonPrimitive(runId)})" +
            "return JSON.stringify({state:\"missing\"});" +
            "return JSON.stringify({state:s.state,value:s.value,error:s.error," +
            "progress:window.__tovRecordedProgress||null});})()"

    /** Parse a poll result (already unquoted). Malformed = Missing. */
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

/**
 * Intent script -> motion step bridge: `await motion("Swipe up", {...})`
 * queues a request in the page; the session polls, replays the
 * recorded movement as real touches, then resolves the promise.
 */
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
