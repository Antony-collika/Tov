package com.example.byokchat.browser

import kotlinx.serialization.json.JsonPrimitive

/**
 * Script lifetime scope (Duy, 18/12/2026): one Browser setting
 * decides how far EVERY script may live — intent scripts, ad-hoc
 * code and recorded motions alike. The user chooses, the app
 * enforces, and script code never has to carry its own scope.
 *
 * This is a lifetime ceiling on top of each saved script's site
 * scope: the site scope says where a script may run, this says
 * how long it may keep running. Neither level ever reaches other
 * tabs or the whole browser.
 */
enum class ScriptScopeLevel(val label: String, val description: String) {
    CURRENT_PAGE(
        "Current page",
        "Scripts stop when the page changes or the tab closes",
    ),
    CURRENT_TAB(
        "Current tab",
        "Scripts keep running across pages in the same tab, and stop when the tab closes",
    );

    companion object {
        fun fromName(name: String?): ScriptScopeLevel =
            entries.firstOrNull { it.name == name } ?: CURRENT_PAGE
    }
}

object ScriptLifetime {

    /** Page identity: the URL without its #fragment (an anchor jump is the same page). */
    fun pageOf(url: String): String = url.substringBefore('#')

    /**
     * Why a run started at [startUrl] must stop now, or null while
     * it is still inside its scope. Closing the tab ends every
     * level; leaving the page ends [ScriptScopeLevel.CURRENT_PAGE]
     * only.
     */
    fun violation(
        level: ScriptScopeLevel,
        startUrl: String,
        tabExists: Boolean,
        currentUrl: String,
    ): String? = when {
        !tabExists ->
            "the tab it started in was closed"
        level == ScriptScopeLevel.CURRENT_PAGE &&
            pageOf(currentUrl) != pageOf(startUrl) ->
            "the page changed from ${SavedScriptRun.shortUrl(startUrl)} " +
                "to ${SavedScriptRun.shortUrl(currentUrl)}, and script " +
                "scope is set to Current page"
        else -> null
    }

    /**
     * In-page guard for loops a script leaves behind (the swipe
     * every 30 seconds case): timers created by the script are
     * registered to this run, and leaving the page clears them.
     * A full page load or tab close destroys them anyway; this
     * covers same-document navigation, where timers would
     * otherwise keep firing on a page the script no longer owns.
     * Timer callbacks inherit the run that created them, so a
     * loop rescheduling itself stays registered.
     */
    fun installGuardJs(level: ScriptScopeLevel, startUrl: String, runId: String): String =
        guardJs(level, JsonPrimitive(pageOf(startUrl)).toString(), JsonPrimitive(runId).toString())

    /**
     * Same guard for a run that starts inside the page itself
     * (auto-run at document start): the start page is wherever
     * the document actually is, and the run id is read from
     * `window.__tovPendingGuardRunId`, set by the wrapper just
     * before this runs — the page address is not known when the
     * document-start script is registered.
     */
    fun installGuardJsForCurrentPage(level: ScriptScopeLevel): String =
        guardJs(level, """location.href.split("#")[0]""", "window.__tovPendingGuardRunId")

    private fun guardJs(
        level: ScriptScopeLevel,
        startPageJs: String,
        runIdJs: String,
    ): String = """
(function () {
  var runId = $runIdJs;
  var level = ${JsonPrimitive(level.name)};
  var startPage = $startPageJs;
  window.__tovScopeGuards = window.__tovScopeGuards || {};
  if (!window.__tovScopeWrapped) {
    window.__tovScopeWrapped = true;
    window.__tovScopeOwner = null;
    var origTimeout = window.setTimeout;
    var origInterval = window.setInterval;
    window.__tovOrigClearTimeout = window.clearTimeout;
    window.__tovOrigClearInterval = window.clearInterval;
    function owner() {
      if (window.__tovScopeOwner) return window.__tovScopeOwner;
      var ids = Object.keys(window.__tovScopeGuards);
      // A sealed guard (an auto-run run whose synchronous part
      // is over) no longer claims new timers: at document start
      // the whole page is still to come, and its timers must
      // never be cleared as if they were the script's. Timers
      // the script itself reschedules still register, through
      // the owner its callbacks carry.
      for (var i = ids.length - 1; i >= 0; i--) {
        if (!window.__tovScopeGuards[ids[i]].sealed) return ids[i];
      }
      return null;
    }
    function wrap(orig) {
      return function (fn, ms) {
        var rest = Array.prototype.slice.call(arguments, 2);
        var id;
        if (typeof fn === "function") {
          var mine = owner();
          var wrapped = function () {
            var prev = window.__tovScopeOwner;
            window.__tovScopeOwner = mine;
            try { return fn.apply(this, arguments); }
            finally { window.__tovScopeOwner = prev; }
          };
          id = orig.apply(window, [wrapped, ms].concat(rest));
        } else {
          id = orig.apply(window, arguments);
        }
        var guard = window.__tovScopeGuards[owner()];
        if (guard) guard.timers.push(id);
        return id;
      };
    }
    window.setTimeout = wrap(origTimeout);
    window.setInterval = wrap(origInterval);
    window.__tovScopeStop = function (id) {
      var guard = window.__tovScopeGuards[id];
      // Mutation observers an auto-run script created are loops
      // too (watch for the ad, remove it): leaving the page, or
      // the user switching auto-run off, disconnects them with
      // the timers. See AutoRunScripts.runJs for the registry.
      var observers = (window.__tovAutoRunObservers || {})[id];
      if (observers) {
        delete window.__tovAutoRunObservers[id];
        observers.forEach(function (o) {
          try { o.disconnect(); } catch (e) {}
        });
      }
      if (!guard) return observers ? "stopped" : "none";
      delete window.__tovScopeGuards[id];
      if (guard.checker) window.__tovOrigClearInterval(guard.checker);
      guard.timers.forEach(function (t) {
        window.__tovOrigClearTimeout(t);
        window.__tovOrigClearInterval(t);
      });
      return "stopped";
    };
    window.__tovOrigSetInterval = origInterval;
  }
  var guard = { timers: [], checker: null, sealed: false };
  window.__tovScopeGuards[runId] = guard;
  window.__tovScopeOwner = runId;
  if (level === "CURRENT_PAGE") {
    guard.checker = window.__tovOrigSetInterval(function () {
      if (location.href.split("#")[0] !== startPage) {
        window.__tovScopeStop(runId);
      }
    }, 200);
  }
  return "guarded";
})()
""".trimIndent()

    /** Clear one run's leftover timers now (Stop pressed, scope exited). */
    fun stopGuardJs(runId: String): String =
        "(function(){return window.__tovScopeStop ? " +
            "window.__tovScopeStop(${JsonPrimitive(runId)}) : 'none';})()"
}
