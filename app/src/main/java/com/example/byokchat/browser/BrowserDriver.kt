package com.example.byokchat.browser

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import com.example.byokchat.tools.DistilledPage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

interface BrowserDriver {
    suspend fun loadUrl(url: String): LoadResult
    suspend fun loadBlank()
    suspend fun currentUrl(): String
    suspend fun currentTitle(): String
    suspend fun evaluateJs(script: String, timeoutMs: Long = 10_000): String

    val pageDownloadBridgeSupported: Boolean get() = false
    fun setPageDownloadHandler(
        handler: ((data: String, reply: (String) -> Unit) -> Unit)?,
    ) {}

    suspend fun scanPage(): DistilledPage

    suspend fun getPageText(): String
    suspend fun getElementText(selector: String): String
    suspend fun clickElement(selector: String)

    suspend fun autoPlayGatedMedia(): String? = null

    fun noteExplicitUserMediaPause() {}
    suspend fun fillField(selector: String, value: String): String?
    suspend fun fillSavedLoginField(selector: String, value: String) {
        fillField(selector, value)
    }
    suspend fun selectOptions(selector: String, values: List<String>)
    suspend fun scroll(direction: String, amount: Int): ScrollPosition

    suspend fun scrollToY(targetY: Int): ScrollPosition {
        throw IllegalStateException("Scrolling to a target y is not available in this browser session.")
    }
    suspend fun pressKeys(keys: String)
    suspend fun goBack(): Boolean
    suspend fun goForward(): Boolean
    suspend fun canGoBack(): Boolean
    suspend fun canGoForward(): Boolean
    suspend fun screenshot(): ByteArray?

    suspend fun tapRelativePoint(x: Int, y: Int) {
        throw IllegalStateException("A real tap is not available in this browser session.")
    }

    suspend fun replayMotion(plan: PlannedMotion) {
        throw IllegalStateException("Motion replay is not available in this browser session.")
    }

    suspend fun tapTargetAt(x: Int, y: Int): TapTarget = TapTarget("", false)

    suspend fun probeRefElement(selector: String): RefElementProbe? = null

    suspend fun focusedField(): FieldIdentity? = null

    suspend fun screenshotChecked(allowRedraw: Boolean = true, drawGrid: Boolean = false, maskSensitiveFields: Boolean = true): DriverScreenshot {
        val bytes = screenshot()
            ?: throw IllegalStateException("The drawn screenshot was blank or incomplete, so no image was sent.")
        return DriverScreenshot(bytes, 0, 0, 0)
    }

    suspend fun screenshotVirtual(maskSensitiveFields: Boolean = true, drawGrid: Boolean = true): DriverScreenshot {
        throw IllegalStateException("A virtual screen is not available in this browser session.")
    }

    suspend fun screenshotFullPage(): DriverFullPageScreenshot {
        throw IllegalStateException("A full-page screenshot is not available in this browser session.")
    }

    suspend fun screenshotZoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
        throw IllegalStateException(
            "No screenshot is kept to zoom into. Call web_screenshot first, then zoom a cell or area from it.",
        )
    }

    fun discardKeptScreenshot() {}

    suspend fun dragRelativePoint(fromX: Int, fromY: Int, toX: Int, toY: Int) {
        throw IllegalStateException("A real drag is not available in this browser session.")
    }

    suspend fun swipeRelativePoint(x: Int, y: Int, direction: String) {
        throw IllegalStateException("A real swipe is not available in this browser session.")
    }

    fun releaseVirtualScreen() {}

    val virtualHostedNow: Boolean get() = false

    suspend fun actionProbe(): ActionProbe = ActionProbe()

    suspend fun destroy()

    fun popupWebView(): WebView? = null

    fun setMediaAutoplayPolicy(policy: MediaAutoplayPolicy) {}

    fun setAgentWebSessionTouchLocked(locked: Boolean) {}

    suspend fun ensureViewport() {}

    suspend fun presentation(): BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT

    fun dispatchMediaKey(keyCode: Int) {}

    fun setBackgroundPlaybackKeepVisible(keep: Boolean) {}

    val hasLiveWebView: Boolean get() = true

    val mediaKeepAlive: Boolean get() = false

    suspend fun saveTabState(includeForm: Boolean): SavedTabState? = null

    suspend fun restoreTabState(state: SavedTabState): TabRestoreOutcome =
        TabRestoreOutcome(false, "saved tab state is not available in this session")

    fun applyRestoredScrollAndForm(state: SavedTabState) {}

    fun downloadCookieHeader(url: String): String? = null

    fun storeDownloadCookies(url: String, setCookies: List<String>) {}

    suspend fun reloadPage(): Boolean = false
    suspend fun stopLoading() {}
    suspend fun findInPage(query: String) {}
    suspend fun findNext(forward: Boolean) {}
    suspend fun clearFind() {}
}

internal val RESOLVE_JS: String by lazy {
    JsAssets.load("js/resolve.js")
}

internal fun jsString(value: String): String {
    val sb = StringBuilder("\"")
    for (ch in value) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '<' -> sb.append("\\u003c")
            else -> sb.append(ch)
        }
    }
    return sb.append('"').toString()
}

internal fun parseScrollAndForm(raw: String): Triple<Int, Int, String?> {
    val obj = runCatching {
        Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
    }.getOrNull() ?: return Triple(0, 0, null)
    fun intOf(key: String): Int =
        (obj[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    val fields = obj["fields"]?.toString()?.takeIf { it != "[]" }
    return Triple(intOf("x"), intOf("y"), fields)
}

internal fun restoredScrollAndFormJs(state: SavedTabState): String {
    val fields = state.formJson
        ?.takeIf { it.startsWith("[") && it.endsWith("]") } ?: "[]"
    return JsAssets.fill(
        "js/restored-scroll-form.js",
        "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        "fields" to (fields).toString(),
        "scrollX" to (state.scrollX).toString(),
        "scrollY" to (state.scrollY).toString(),
    )
}

internal fun unquoteJsResult(result: String?): String {
    if (result.isNullOrBlank()) return "null"
    val trimmed = result.trim()
    if (!trimmed.startsWith("\"")) return trimmed
    return runCatching { Json.decodeFromString<JsonPrimitive>(trimmed).content }.getOrDefault(trimmed)
}

internal fun windowVisibilityToForward(keepVisible: Boolean, visibility: Int): Int =
    if (keepVisible) View.VISIBLE else visibility

internal fun shouldForwardDetach(keepVisible: Boolean): Boolean = !keepVisible

internal fun shouldParkForPlayback(
    keepVisible: Boolean,
    virtualHosted: Boolean,
    previewHosted: Boolean = false,
): Boolean = keepVisible && !virtualHosted && !previewHosted

internal fun restoreWebViewFullFrame(wv: WebView) {
    val params = wv.layoutParams
    val margins = params as? ViewGroup.MarginLayoutParams
    val needsRestore = WebViewFramePolicy.needsFullFrameRestore(
        width = params?.width ?: 0,
        height = params?.height ?: 0,
        leftMargin = margins?.leftMargin ?: 0,
        topMargin = margins?.topMargin ?: 0,
        rightMargin = margins?.rightMargin ?: 0,
        bottomMargin = margins?.bottomMargin ?: 0,
        translationX = wv.translationX,
        translationY = wv.translationY,
        matchParent = ViewGroup.LayoutParams.MATCH_PARENT,
    )
    if (!needsRestore) return
    wv.translationX = 0f
    wv.translationY = 0f
    wv.layoutParams = android.widget.FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    wv.requestLayout()
}
