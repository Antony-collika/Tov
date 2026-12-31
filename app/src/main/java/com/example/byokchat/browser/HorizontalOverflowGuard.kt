package com.example.byokchat.browser

object HorizontalOverflowGuard {

    fun installJs(layoutFix: Boolean, watchers: Boolean): String =
        JsAssets.fill(
            "js/overflow-guard-install.js",
            "cloudflareCheck" to (CloudflareChallenge.JS_CHECK).toString(),
            "layoutFix" to layoutFix.toString(),
            "watchers" to watchers.toString(),
        ).trimIndent()

    val INSTALL_JS: String by lazy { installJs(true, true) }

    val REMOVE_JS: String by lazy {
        JsAssets.load("js/overflow-guard-remove.js").trimIndent()
    }
}
