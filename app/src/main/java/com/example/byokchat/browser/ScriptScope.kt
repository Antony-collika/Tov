package com.example.byokchat.browser

import kotlinx.serialization.json.JsonPrimitive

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

    fun pageOf(url: String): String = url.substringBefore('#')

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

    fun installGuardJs(level: ScriptScopeLevel, startUrl: String, runId: String): String =
        guardJs(level, JsonPrimitive(pageOf(startUrl)).toString(), JsonPrimitive(runId).toString())

    fun installGuardJsForCurrentPage(level: ScriptScopeLevel): String =
        guardJs(level, """location.href.split("#")[0]""", "window.__tovPendingGuardRunId")

    private fun guardJs(
        level: ScriptScopeLevel,
        startPageJs: String,
        runIdJs: String,
    ): String =
        JsAssets.fill(
            "js/script-scope-guard.js",
            "runIdJs" to (runIdJs).toString(),
            "level" to (JsonPrimitive(level.name)).toString(),
            "startPageJs" to (startPageJs).toString(),
        ).trimIndent()

    fun stopGuardJs(runId: String): String =
        JsAssets.fill(
            "js/script-scope-stop.js",
            "runId" to (JsonPrimitive(runId)).toString(),
        )
}
