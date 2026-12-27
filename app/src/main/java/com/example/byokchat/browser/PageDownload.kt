package com.example.byokchat.browser

object PageDownload {

    const val DEADLINE_MS = 30L * 60L * 1000L

    const val FIRST_RESPONSE_MS = 3_000L

    const val STANDARD_FIRST_BYTE_MS = 8_000L

    const val PAGE_FIRST_MAX_BYTES = 10L * 1024L * 1024L

    const val INACTIVITY_MS = 60_000L

    enum class Route { SYSTEM_MANAGER, HTTP, PAGE }

    fun likelyPageGenerated(
        contentDisposition: String,
        contentLength: Long,
    ): Boolean {
        val attachment = contentDisposition.substringBefore(';')
            .trim().equals("attachment", ignoreCase = true)
        return attachment &&
            (contentLength < 0L || contentLength <= PAGE_FIRST_MAX_BYTES)
    }

    fun standardFirstByteTimedOut(
        startedMs: Long,
        nowMs: Long,
        downloadedBytes: Long,
    ): Boolean = downloadedBytes == 0L &&
        nowMs - startedMs >= STANDARD_FIRST_BYTE_MS

    fun routeOrder(
        userInitiated: Boolean,
        pageAvailable: Boolean,
        systemManagerAvailable: Boolean,
        pageFirst: Boolean = false,
    ): List<Route> {
        val standard =
            if (systemManagerAvailable) Route.SYSTEM_MANAGER else Route.HTTP
        val afterSystem =
            if (systemManagerAvailable) listOf(Route.HTTP) else emptyList()
        return when {
            userInitiated && pageAvailable && pageFirst ->
                listOf(Route.PAGE, standard) + afterSystem
            userInitiated && pageAvailable ->
                listOf(standard, Route.PAGE) + afterSystem
            userInitiated -> listOf(standard) + afterSystem
            pageAvailable -> listOf(Route.PAGE, Route.HTTP)
            else -> listOf(standard)
        }.distinct()
    }

    fun sameOrigin(pageUrl: String, downloadUrl: String): Boolean {
        fun origin(u: String): Triple<String, String, Int>? {
            val uri = runCatching { java.net.URI(u) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val port = if (uri.port >= 0) uri.port
                else if (scheme == "https") 443 else 80
            return Triple(scheme, host, port)
        }
        val a = origin(pageUrl) ?: return false
        return a == origin(downloadUrl)
    }

    fun startJs(key: String, url: String): String =
        JsAssets.fill(
            "js/page-download-start.js",
            "key" to (jsString(key)).toString(),
            "url" to (jsString(url)).toString(),
        )

    fun pushStartJs(token: String, url: String): String =
        JsAssets.fill(
            "js/page-download-push-start.js",
            "token" to (jsString(token)).toString(),
            "url" to (jsString(url)).toString(),
        )

    fun pushCancelJs(token: String): String =
        JsAssets.fill(
            "js/page-download-push-cancel.js",
            "token" to (jsString(token)).toString(),
        )

    fun pollJs(key: String): String =
        JsAssets.fill(
            "js/page-download-poll.js",
            "key" to (jsString(key)).toString(),
        )

    fun cancelJs(key: String): String =
        JsAssets.fill(
            "js/page-download-cancel.js",
            "key" to (jsString(key)).toString(),
        )

    fun cleanupJs(key: String): String =
        JsAssets.fill(
            "js/page-download-cleanup.js",
            "key" to (jsString(key)).toString(),
        )
}
