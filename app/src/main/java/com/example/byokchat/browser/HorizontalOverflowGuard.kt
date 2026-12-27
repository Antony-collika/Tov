package com.example.byokchat.browser

object HorizontalOverflowGuard {

        val INSTALL_JS: String by lazy {
        JsAssets.fill(
            "js/overflow-guard-install.js",
            "cloudflareCheck" to (CloudflareChallenge.JS_CHECK).toString(),
        ).trimIndent()
    }

        val REMOVE_JS: String by lazy {
        JsAssets.load("js/overflow-guard-remove.js").trimIndent()
    }
}
