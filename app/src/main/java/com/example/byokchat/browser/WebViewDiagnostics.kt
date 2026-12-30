package com.example.byokchat.browser

object WebViewDiagnostics {
    fun lines(
        webViewPackage: String?,
        webViewVersion: String?,
        defaultUserAgent: String?,
        settings: BrowserSettings,
        documentStartSupported: Boolean,
    ): List<Pair<String, String>> = listOf(
        "WebView" to listOfNotNull(
            webViewPackage?.takeIf { it.isNotBlank() },
            webViewVersion?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "Unknown" },
        "User agent" to settings.userAgent.label,
        "Default user agent" to
            (defaultUserAgent?.takeIf { it.isNotBlank() } ?: "Unknown"),
        "Cookies" to "Accepted",
        "Third-party cookies" to if (settings.blockThirdPartyCookies) {
            "Blocked, allowed on challenge pages"
        } else {
            "Allowed"
        },
        "Block ads and trackers" to if (settings.adBlock) "On" else "Off",
        "Hide cookie notices" to if (
            AdBlockingPolicy.effectiveHideNotices(
                settings.adBlock, settings.hideNotices,
            )
        ) {
            "On"
        } else {
            "Off"
        },
        "YouTube ad block" to if (
            settings.adBlock && settings.youtubeAdBlock
        ) {
            "On"
        } else {
            "Off"
        },
        "Privacy mode" to settings.privacyMode.label,
        "Document-start scripts" to if (documentStartSupported) {
            "Supported, skipped on challenge pages"
        } else {
            "Not supported"
        },
    )
}
