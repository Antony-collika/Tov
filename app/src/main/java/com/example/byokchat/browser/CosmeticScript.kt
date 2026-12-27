package com.example.byokchat.browser

object CosmeticScript {

    fun script(allowlist: Set<String>): String {
        val allowed = allowlist.joinToString(",") { host ->
            "\"" + host.lowercase().replace("\\", "").replace("\"", "") + "\""
        }
        return JS.replace("__TOV_ALLOWED__", allowed)
            .replace("__TOV_CF_CHECK__", CloudflareChallenge.JS_CHECK)
            .replace("__TOV_CF_GUARD__", CloudflareChallenge.JS_GUARD)
    }

    fun fallbackScript(css: String): String {
        if (css.isEmpty()) return ""
        return JsAssets.fill(
            "js/cosmetic-fallback.js",
            "cloudflareCheck" to (CloudflareChallenge.JS_CHECK).toString(),
            "css" to (jsString(css)).toString(),
        ).trimIndent()
    }

    fun jsString(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '<' -> append("\\u003c")
                else -> append(c)
            }
        }
        append('"')
    }

        private val JS: String by lazy {
        JsAssets.load("js/cosmetic.js").trimIndent()
    }
}
