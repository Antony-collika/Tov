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
        reportStarted: Boolean,
    ): String {
        val sites = UserScripts.normalizeSites(script.sites)
            .joinToString(",") { JsonPrimitive(it).toString() }
        val allowed = adBlockAllowlist
            .mapNotNull { UserScripts.normalizeSite(it) }
            .joinToString(",") { JsonPrimitive(it).toString() }
        val neverBlock = AdBlock.NEVER_BLOCK
            .joinToString(",") { JsonPrimitive(it).toString() }
        val guardRunIdPrefix = "autorun-" + script.id + "|"
        return """
(function () {
  try {
    if (window.top !== window.self) return "skipped:frame";
    var host = location.hostname.toLowerCase();
    if (!host) return "skipped:no-host";
    var bare = host.replace(/^www\./, "");
    var allSites = ${script.allSites};
    var includeSubdomains = ${script.includeSubdomains};
    var sites = [$sites];
    var inScope = allSites || sites.some(function (s) {
      return bare === s ||
        (includeSubdomains && bare.endsWith("." + s));
    });
    if (!inScope) return "skipped:scope";
    if (allSites) {
      var allowed = [$allowed];
      for (var i = 0; i < allowed.length; i++) {
        var a = allowed[i];
        if (bare === a || bare.endsWith("." + a) || a.endsWith("." + bare)) {
          return "skipped:allowlisted";
        }
      }
      var neverBlock = [$neverBlock];
      for (var j = 0; j < neverBlock.length; j++) {
        if (host === neverBlock[j] || host.endsWith("." + neverBlock[j])) {
          return "skipped:protected";
        }
      }
    }
    if (${CloudflareChallenge.JS_CHECK}) return "skipped:cloudflare";
    var page = location.href.split("#")[0];
    var runKey = ${JsonPrimitive(guardRunIdPrefix)} + page;
    window.__tovAutoRunDone = window.__tovAutoRunDone || {};
    if (window.__tovAutoRunDone[runKey]) return "skipped:already-ran";
    window.__tovAutoRunDone[runKey] = true;
    var token = ${JsonPrimitive(token)};
    var scriptId = ${JsonPrimitive(script.id)};
    var trigger = ${JsonPrimitive(trigger)};
    function report(outcome, error) {
      var payload = JSON.stringify({
        token: token, id: scriptId, outcome: outcome,
        error: String(error || "").slice(0, 200), trigger: trigger
      });
      var tries = 0;
      function attempt() {
        try {
          var bridge = window.tovAutoRun;
          if (bridge) { bridge.postMessage(payload); return; }
        } catch (e) {}
        if (++tries < 20) {
          (window.__tovOrigSetTimeout || setTimeout)(attempt, 100);
        }
      }
      attempt();
    }
    function messageOf(e) {
      return (e && e.message) ? String(e.message) : String(e);
    }
    if (${JsonPrimitive(scopeLevel.name)} === "CURRENT_PAGE" &&
        !window.__tovAutoRunObserverPatched &&
        typeof window.MutationObserver === "function") {
      window.__tovAutoRunObserverPatched = true;
      window.__tovAutoRunObservers = window.__tovAutoRunObservers || {};
      var OrigMutationObserver = window.MutationObserver;
      window.MutationObserver = function (callback) {
        var observer = new OrigMutationObserver(callback);
        var owner = window.__tovAutoRunOwner || window.__tovScopeOwner;
        if (owner) {
          var list = window.__tovAutoRunObservers[owner] ||
            (window.__tovAutoRunObservers[owner] = []);
          list.push(observer);
        }
        return observer;
      };
      window.MutationObserver.prototype = OrigMutationObserver.prototype;
    }
    window.__tovPendingGuardRunId = runKey;
    ${ScriptLifetime.installGuardJsForCurrentPage(scopeLevel)}
    if ($reportStarted) report("started", "");
    ${SensitiveFieldClassifier.jsFunction("__tovSensitive")}
    function lockedValue(el) {
      return el.isContentEditable ? (el.innerText || el.textContent || "") :
        (el.value == null ? "" : String(el.value));
    }
    function lockedHash(text) {
      var h = 2166136261;
      for (var i = 0; i < text.length; i++) {
        h ^= text.charCodeAt(i); h = Math.imul(h, 16777619);
      }
      return String(h >>> 0);
    }
    function lockedFields() {
      var out = [];
      var all = document.querySelectorAll(
        "input,textarea,select,[contenteditable]");
      for (var i = 0; i < all.length; i++) {
        try { if (__tovSensitive(all[i]) !== null) out.push(all[i]); }
        catch (e) {}
      }
      return out;
    }
    function lockedEntry(el) {
      var v = lockedValue(el);
      return {
        tag: (el.tagName || "").toLowerCase(),
        type: (el.getAttribute("type") || "").toLowerCase(),
        name: el.getAttribute("name") || "", id: el.id || "",
        ac: (el.getAttribute("autocomplete") || "").toLowerCase(),
        hash: lockedHash(v + "\u0000" + (!!el.checked)), len: v.length
      };
    }
    var lockedBefore = lockedFields().map(lockedEntry);
    function checkLocked() {
      var now = lockedFields();
      var changed = 0;
      for (var i = 0; i < now.length; i++) {
        var entry = lockedEntry(now[i]);
        var old = null;
        for (var j = 0; j < lockedBefore.length; j++) {
          var b = lockedBefore[j];
          if (b.tag === entry.tag && b.type === entry.type &&
              b.name === entry.name && b.id === entry.id &&
              b.ac === entry.ac) { old = b; break; }
        }
        if ((!old && entry.len > 0) || (old && old.hash !== entry.hash)) {
          try {
            if (now[i].isContentEditable) now[i].textContent = "";
            else {
              var win = now[i].ownerDocument.defaultView;
              var proto = now[i].tagName === "TEXTAREA" ?
                win.HTMLTextAreaElement.prototype :
                now[i].tagName === "SELECT" ?
                win.HTMLSelectElement.prototype :
                win.HTMLInputElement.prototype;
              Object.getOwnPropertyDescriptor(proto, "value")
                .set.call(now[i], "");
              if (now[i].type === "checkbox" ||
                  now[i].type === "radio") now[i].checked = false;
            }
            now[i].dispatchEvent(new Event("input", {bubbles: true}));
            now[i].dispatchEvent(new Event("change", {bubbles: true}));
          } catch (e) {}
          changed++;
        }
      }
      if (changed > 0) report("locked_changed", String(changed));
      return changed;
    }
    var result;
    window.__tovAutoRunOwner = runKey;
    try {
      result = (${wrappedCode(script)});
    } catch (e) {
      seal();
      checkLocked();
      report("error", messageOf(e));
      return "started";
    }
    seal();
    function seal() {
      // The synchronous part is over: stop claiming new timers
      // and observers. At document start the page itself is
      // still to come, and its timers/observers are not the
      // script's to clear when the page changes. What the
      // script already registered stays registered, and its
      // own timer callbacks keep carrying the run as owner.
      window.__tovAutoRunOwner = null;
      if (window.__tovScopeOwner === runKey) {
        window.__tovScopeOwner = null;
      }
      var guard = (window.__tovScopeGuards || {})[runKey];
      if (guard) guard.sealed = true;
    }
    if (result && typeof result.then === "function") {
      result.then(function () { checkLocked(); report("done", ""); },
        function (e) { checkLocked(); report("error", messageOf(e)); });
    } else {
      checkLocked();
      report("done", "");
    }
    return "started";
  } catch (e) {
    return "error:" + ((e && e.message) ? String(e.message) : String(e));
  }
})()
""".trimIndent()
    }

    fun parseReport(json: String): Report? {
        if (json.isBlank() || json.length > 4096) return null
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }
            .getOrNull() ?: return null
        fun str(key: String): String? =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val token = str("token")?.takeIf { it.isNotBlank() } ?: return null
        val id = str("id")?.takeIf { it.isNotBlank() } ?: return null
        val outcome = str("outcome")?.takeIf {
            it == "started" || it == "done" || it == "error" ||
            it == "locked_changed"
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
