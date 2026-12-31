package com.example.byokchat.browser

object BrowserKeyboardViewport {
    const val VISUAL_VIEWPORT_IME_MIN_MAJOR = 144

    fun majorVersion(versionName: String?): Int? =
        versionName?.substringBefore('.')?.toIntOrNull()

    fun supportsVisualViewportIme(versionName: String?): Boolean =
        (majorVersion(versionName) ?: 0) >= VISUAL_VIEWPORT_IME_MIN_MAJOR

    fun excessPaddingPx(
        imeBottomPx: Int,
        bottomBarHeightPx: Int,
        webViewVersionName: String?,
    ): Int = if (supportsVisualViewportIme(webViewVersionName)) {
        0
    } else {
        (imeBottomPx - bottomBarHeightPx).coerceAtLeast(0)
    }
}

object BrowserViewport {

    const val DESKTOP_WIDTH_PX = 980

    fun needsScript(desktopSite: Boolean, forceEnableZoom: Boolean): Boolean =
        desktopSite || forceEnableZoom

    fun popupForeground(userGesture: Boolean, agentGesture: Boolean): Boolean =
        userGesture && !agentGesture

    fun popupLayoutReady(
        layoutReady: Boolean,
        loading: Boolean,
        url: String,
        hasError: Boolean,
    ): Boolean = layoutReady || hasError ||
        (!loading && url.isNotBlank() && url != "about:blank")

    const val POPUP_FOREGROUND_WAIT_MS = 10_000L

    fun script(desktopSite: Boolean, forceEnableZoom: Boolean): String {
        if (!needsScript(desktopSite, forceEnableZoom)) return RESTORE_JS
        val desktop = if (desktopSite) "true" else "false"
        val forceZoom = if (forceEnableZoom) "true" else "false"
        return JsAssets.fill(
            "js/viewport.js",
            "desktop" to (desktop).toString(),
            "forceZoom" to (forceZoom).toString(),
            "desktopWidthPx" to (DESKTOP_WIDTH_PX).toString(),
        ).trimIndent()
    }

        val RESTORE_JS: String by lazy {
        JsAssets.load("js/viewport-restore.js").trimIndent()
    }
}
