package com.example.byokchat.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.os.Parcel
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ActionMode
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.byokchat.tools.DistilledPage
import com.example.byokchat.tools.WebDomDistiller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

const val LOAD_TIMEOUT_MS = 30_000L
private const val SCREENSHOT_ATTEMPTS = 6
private const val VIRTUAL_FRAME_WAIT_MS = 6_000L
private const val SCREENSHOT_RETRY_MS = 350L
private const val SCROLL_SETTLE_MS = 500L

data class ActionProbe(
    val mediaPlaying: Boolean? = null,
    val mediaState: String? = null,
    val mediaMuted: Boolean? = null,
    val mediaVolumePercent: Int? = null,
    val fullscreen: Boolean? = null,
    val focusedLabel: String? = null,
    val chosenFileCount: Int? = null,
    val scrollX: Int? = null,
    val scrollY: Int? = null,
)

data class LoadResult(val url: String, val title: String, val ok: Boolean, val error: String?)

data class DriverScreenshot(
    val bytes: ByteArray,
    val viewportCssWidth: Int,
    val viewportCssHeight: Int,
    val maskedFieldCount: Int,
    val presentation: BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT,
    val attempts: Int = 1,
    val waitedMs: Long = 0,
    val stateLine: String = "",
    val captureMethod: String = "redraw",
    val snapshotText: String = "",
    val loadingImageCount: Int = 0,
    val imageRetakes: Int = 0,
    val horizontalScrollCss: Int = 0,
    val transitionRetakes: Int = 0,
    val transitionPhase: String = "settled",
    val uninspectableFrameCount: Int = 0,
)

sealed interface DriverEvent {
    data class Started(val url: String) : DriverEvent
    data class Finished(val url: String, val title: String) : DriverEvent
    data class HistoryChanged(val url: String) : DriverEvent
    data class TitleChanged(val title: String) : DriverEvent
    data class Progress(val percent: Int) : DriverEvent
    data class PageError(val url: String, val message: String, val detail: String = "") : DriverEvent
    data class ErrorSearch(val failedUrl: String) : DriverEvent
    data class HttpError(val url: String, val statusCode: Int) : DriverEvent
    data class SslErrorEvent(val url: String, val message: String) : DriverEvent
    data object RenderGone : DriverEvent
    data class Popup(
        val url: String,
        val userGesture: Boolean,
        val agentGesture: Boolean = false,
    ) : DriverEvent
    data class PopupBlocked(val url: String) : DriverEvent
    data class PopupTabUnderBlocked(val url: String) : DriverEvent
    data object CloseWindow : DriverEvent
    data class Download(
        val url: String,
        val userAgent: String,
        val contentDisposition: String,
        val mimeType: String,
        val contentLength: Long,
    ) : DriverEvent

    data class ExternalLink(val url: String) : DriverEvent

    data class InsecurePage(val url: String) : DriverEvent
    data class FindResult(val activeMatch: Int, val totalMatches: Int) : DriverEvent
    data class Fullscreen(val view: View, val exit: () -> Unit) : DriverEvent
    data object ExitFullscreen : DriverEvent
}

class PermissionAsk(
    val origin: String,
    val resources: List<String>,
    val grant: (List<String>) -> Unit,
    val deny: () -> Unit,
) {
    var tabId: String? = null

    var incognito: Boolean = false
}

class GeolocationAsk(val origin: String, val answer: (Boolean) -> Unit) {
    var tabId: String? = null

    var incognito: Boolean = false
}

class SafeBrowsingAsk(
    val url: String,
    val threatType: Int,
    val backToSafety: () -> Unit,
    val proceed: () -> Unit,
) {
    var tabId: String? = null
}

class FileChooserAsk(
    val acceptTypes: List<String>,
    val allowMultiple: Boolean,
    val result: (Array<Uri>?) -> Unit,
) {
    var tabId: String? = null
}

class JsDialogAsk(
    val kind: String,
    val message: String,
    val defaultValue: String?,
    val confirm: (String?) -> Unit,
    val cancel: () -> Unit,
    val host: String = "",
) {
    var tabId: String? = null
}

object IncognitoProfiles {
    fun supported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }.getOrDefault(false)

    fun deleteProfile(name: String): Boolean {
        if (!supported()) return false
        return runCatching { ProfileStore.getInstance().deleteProfile(name) }.getOrDefault(false)
    }

    fun clearProfileData(profileName: String?) {
        runCatching {
            cookieManager(profileName)?.apply {
                removeAllCookies(null)
                flush()
            }
        }
        runCatching {
            if (profileName == null) {
                android.webkit.WebStorage.getInstance().deleteAllData()
            } else if (supported()) {
                ProfileStore.getInstance().getOrCreateProfile(profileName)
                    .webStorage.deleteAllData()
            }
        }
    }

    fun cookieManager(profileName: String?): CookieManager? = runCatching {
        if (profileName == null) {
            CookieManager.getInstance()
        } else if (supported()) {
            ProfileStore.getInstance().getOrCreateProfile(profileName).cookieManager
        } else {
            null
        }
    }.getOrNull()
}

object SafeBrowsingSupport {
    fun supported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)
    }.getOrDefault(false)

    fun enable(wv: WebView) {
        if (!supported()) return
        runCatching { WebSettingsCompat.setSafeBrowsingEnabled(wv.settings, true) }
    }

    fun statusText(): String = if (supported()) {
        "On. Pages reported for malware or phishing show a warning " +
            "before they load."
    } else {
        "Not supported on this device's WebView, so reported pages " +
            "cannot be checked this way."
    }
}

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

    suspend fun screenshotChecked(allowRedraw: Boolean = true, drawGrid: Boolean = false): DriverScreenshot {
        val bytes = screenshot()
            ?: throw IllegalStateException("The drawn screenshot was blank or incomplete, so no image was sent.")
        return DriverScreenshot(bytes, 0, 0, 0)
    }

    suspend fun screenshotVirtual(): DriverScreenshot {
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

    fun setKeyboardLocked(locked: Boolean) {}

    fun onRealUserTap(fx: Float, fy: Float) {}

    fun onForwardedTouch() {}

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

internal fun shouldParkForPlayback(keepVisible: Boolean, virtualHosted: Boolean): Boolean =
    keepVisible && !virtualHosted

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

class TovWebView(context: Context) : WebView(context) {
    var onSendSelectedText: ((String) -> Unit)? = null

    var keyboardSuppressedForAgent: () -> Boolean = { false }

    override fun onCheckIsTextEditor(): Boolean =
        if (keyboardSuppressedForAgent()) false else super.onCheckIsTextEditor()

    override fun onCreateInputConnection(outAttrs: EditorInfo?): InputConnection? {
        if (keyboardSuppressedForAgent()) {
            outAttrs?.inputType = InputType.TYPE_NULL
            return null
        }
        return super.onCreateInputConnection(outAttrs)
    }

    var keepWindowVisible: Boolean = false
        set(value) {
            field = value
            if (value) {
                if (windowVisibility != View.VISIBLE) {
                    super.onWindowVisibilityChanged(View.VISIBLE)
                }
            } else {
                if (!attachedToWindow) super.onDetachedFromWindow()
                val real = windowVisibility
                if (real != View.VISIBLE) super.onWindowVisibilityChanged(real)
            }
        }

    private var attachedToWindow: Boolean = false

    override fun onAttachedToWindow() {
        attachedToWindow = true
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        attachedToWindow = false
        if (shouldForwardDetach(keepWindowVisible)) super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(windowVisibilityToForward(keepWindowVisible, visibility))
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(
            changedView,
            windowVisibilityToForward(keepWindowVisible, visibility),
        )
    }

    override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
        super.startActionMode(wrapSelectionCallback(callback))

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(wrapSelectionCallback(callback), type)

    private fun wrapSelectionCallback(original: ActionMode.Callback): ActionMode.Callback =
        object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val created = original.onCreateActionMode(mode, menu)
                ensureSendToAi(menu)
                return created
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val prepared = original.onPrepareActionMode(mode, menu)
                ensureSendToAi(menu)
                return prepared
            }

            private fun ensureSendToAi(menu: Menu) {
                if (menu.findItem(MENU_SEND_TO_AI) == null) {
                    menu.add(Menu.NONE, MENU_SEND_TO_AI, Menu.NONE, "Send to AI")
                }
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId == MENU_SEND_TO_AI) {
                    evaluateJavascript(SELECTION_TEXT_JS) { result ->
                        val text = unquoteJsResult(result).trim()
                        if (text.isNotEmpty()) onSendSelectedText?.invoke(text)
                        mode.finish()
                    }
                    return true
                }
                return original.onActionItemClicked(mode, item)
            }

            override fun onDestroyActionMode(mode: ActionMode) = original.onDestroyActionMode(mode)
        }

    private companion object {
        const val MENU_SEND_TO_AI = 0x7e01
                val SELECTION_TEXT_JS: String by lazy {
            JsAssets.load("js/selection-text.js")
        }
    }
}

class WebViewDriver(
    private val context: Context,
    val profileName: String? = null,
) : BrowserDriver {

    var onSendSelectedText: ((String) -> Unit)? = null
    var onEvent: ((DriverEvent) -> Unit)? = null
    var onPermissionAsk: ((PermissionAsk) -> Unit)? = null
    var onGeolocationAsk: ((GeolocationAsk) -> Unit)? = null
    var onSafeBrowsingAsk: ((SafeBrowsingAsk) -> Unit)? = null
    var onFileChooserAsk: ((FileChooserAsk) -> Unit)? = null
    var onJsDialogAsk: ((JsDialogAsk) -> Unit)? = null

    var onConsoleMessage: ((level: String, message: String, source: String, line: Int) -> Unit)? = null

    var onMediaPlaybackSignal: ((playing: Boolean) -> Unit)? = null
    var onPasswordMessage:
        ((json: String, token: String, scheme: String, host: String, port: Int) -> Unit)? =
        null
    var passwordOfferEnabled: Boolean = true
    var passwordAutofillEnabled: Boolean = true
    val passwordCaptureEnabled: Boolean
        get() = passwordOfferEnabled || passwordAutofillEnabled

    var mediaAutoplayPolicy: MediaAutoplayPolicy = MediaAutoplayPolicy.MUTED_ONLY
        private set

    var backgroundKeepVisible: Boolean = false
        private set

    @Volatile
    var parkedForPlayback: Boolean = false
        private set

    override fun setBackgroundPlaybackKeepVisible(keep: Boolean) {
        backgroundKeepVisible = keep
        val wv = webView as? TovWebView ?: return
        val apply = {
            wv.keepWindowVisible = keep
            if (keep) {
                if (wv.parent == null) parkForPlayback(wv)
            } else if (parkedForPlayback && !virtualHostedNow) {
                unparkForPlayback()
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            apply()
        } else {
            wv.post { apply() }
        }
    }

    private fun activityDecorView(wv: WebView): ViewGroup? {
        var ctx: Context? = wv.context
        while (ctx is ContextWrapper && ctx !is Activity) ctx = ctx.baseContext
        val activity = (ctx as? Activity)
            ?: (WebViewActivityContext.current() as? Activity)
            ?: return null
        if (activity.isFinishing || activity.isDestroyed) return null
        return activity.window?.decorView as? ViewGroup
    }

    fun parkForPlayback(view: WebView, fromRelease: Boolean = false): Boolean {
        if (view !== webView) return false
        if (!shouldParkForPlayback(backgroundKeepVisible, virtualHostedNow)) return false
        val decor = activityDecorView(view) ?: return false
        val parent = view.parent as? ViewGroup
        if (!fromRelease && parent != null && parent !== decor &&
            parent.isAttachedToWindow
        ) {
            return false
        }
        if (parkedForPlayback && view.parent === decor && decor.indexOfChild(view) == 0) {
            return true
        }
        val parkWidth = view.width
        val parkHeight = view.height
        val parkLocation = IntArray(2)
        runCatching { view.getLocationInWindow(parkLocation) }
        (view.parent as? ViewGroup)?.removeView(view)
        view.layoutParams = if (parkWidth > 0 && parkHeight > 0) {
            android.widget.FrameLayout.LayoutParams(parkWidth, parkHeight).apply {
                leftMargin = parkLocation[0]
                topMargin = parkLocation[1]
            }
        } else {
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        view.alpha = 0f
        view.isFocusable = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.clearFocus()
        decor.addView(view, 0)
        parkedForPlayback = true
        return true
    }

    fun prepareReclaimFromPark() {
        if (!parkedForPlayback) return
        parkedForPlayback = false
        webView?.let { wv ->
            wv.alpha = 1f
            wv.isFocusable = true
            wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    fun unparkForPlayback() {
        val wv = webView ?: run { parkedForPlayback = false; return }
        if (!parkedForPlayback) return
        parkedForPlayback = false
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.alpha = 1f
        restoreWebViewFullFrame(wv)
        wv.isFocusable = true
        wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    var desktopSite: Boolean = false
    var forceEnableZoom: Boolean = true
    var userAgentChoice: UserAgentChoice = UserAgentChoice.DEFAULT
    var textZoom: Int = 100
    var blockThirdPartyCookies: Boolean = false
    var blockPopups: Boolean = true

    var privacyMode: PrivacyMode = PrivacyMode.NORMAL

    var strictWhitelistProvider: () -> Set<String> = { emptySet() }

    private var gpcHandler: ScriptHandler? = null
    private var gpcKey: String? = null

    private var lastUpgradeFromUrl: String = ""
    private var lastUpgradeAtMs: Long = 0L

    private var lastInsecureWarnedUrl: String = ""

    private fun strictFor(url: String): Boolean = PrivacyPolicy.effectiveStrict(
        privacyMode, AddressInput.hostOf(url), strictWhitelistProvider(),
    )

    private fun applySitePrivacy(wv: WebView, url: String) {
        val strict = strictFor(url)
        runCatching {
            wv.settings.mixedContentMode = if (strict) {
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
            } else {
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
        }
        runCatching {
            IncognitoProfiles.cookieManager(profileName)
                ?.setAcceptThirdPartyCookies(
                    wv, !blockThirdPartyCookies && !strict,
                )
        }
    }

    fun applyPrivacySettings() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyPrivacySettings(wv)
        } else {
            wv.post { applyPrivacySettings(wv) }
        }
    }

    private fun applyPrivacySettings(wv: WebView) {
        applySitePrivacy(wv, currentPageUrl)
        if (!documentStartSupported) return
        val whitelist = strictWhitelistProvider()
        val key = if (privacyMode == PrivacyMode.STRICT) {
            whitelist.sorted().joinToString(",")
        } else {
            null
        }
        if (key != null && (gpcHandler == null || gpcKey != key)) {
            runCatching { gpcHandler?.remove() }
            gpcHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv, PrivacyPolicy.gpcScript(whitelist), setOf("*"),
                )
            }.getOrNull()
            gpcKey = key
        } else if (key == null && gpcHandler != null) {
            runCatching { gpcHandler?.remove() }
            gpcHandler = null
            gpcKey = null
        }
    }

    fun clearHistory() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            runCatching { wv.clearHistory() }
        } else {
            wv.post { runCatching { wv.clearHistory() } }
        }
    }

    var popupAllowlistProvider: () -> Set<String> = { emptySet() }

    var redirectGate: ((url: String) -> Boolean)? = null

    var onRedirectHeld: ((url: String) -> Unit)? = null

    var tabUnderHandler: ((TabUnderAttempt) -> TabUnderResult)? = null

    @Volatile
    private var lastUserTouchAtMs: Long = 0L

    private fun tabUnderOrigin(hasGesture: Boolean): GestureOrigin = when {
        agentTouchActive -> GestureOrigin.AGENT
        hasGesture -> GestureOrigin.USER
        else -> GestureOrigin.NONE
    }

    private fun tabUnderGestureAtMs(): Long? =
        lastUserTouchAtMs.takeIf { it > 0L && !agentTouchActive }

    var onCreatePopupTab: ((userGesture: Boolean, agentGesture: Boolean) -> WebView?)? = null

    var youtubeAdBlock: Boolean = true

    private var adBlockHandler: ScriptHandler? = null

    var adBlockEnabled: Boolean = true

    var adBlockAllowlistProvider: () -> Set<String> = { emptySet() }

    var hideNotices: Boolean = true

    var typingSimulationEnabled: Boolean = true
    var autoTypingGapSpeedMultiplier: Double = 1.0
    var autoTypingHesitationSpeedMultiplier: Double = 1.0

    @Volatile
    private var agentTouchActive: Boolean = false

    private val keyboardGate = AgentKeyboardGate()

    private fun beginAgentInput() {
        if (keyboardGate.beginAgentAction()) hideKeyboardForAgent()
    }

    override fun setKeyboardLocked(locked: Boolean) {
        if (keyboardGate.setLocked(locked)) hideKeyboardForAgent()
    }

    override fun onForwardedTouch() {
        keyboardGate.onForwardedTouch()
    }

    private fun hideKeyboardForAgent() {
        mainHandler.post {
            runCatching {
                val wv = webView ?: return@post
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                    as? InputMethodManager
                imm?.hideSoftInputFromWindow(wv.windowToken, 0)
            }
        }
    }

    @Volatile
    private var userMediaPauseUrl: String? = null
    private var userTouchDownX = 0f
    private var userTouchDownY = 0f
    private var userTouchDownTime = 0L

    var onAgentTap: ((Int, Int) -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val keyboardRestoreGeneration = AtomicInteger(0)

    override fun onRealUserTap(fx: Float, fy: Float) {
        if (!keyboardGate.onRealUserTouch()) return
        val wv = webView ?: return
        val generation = keyboardRestoreGeneration.incrementAndGet()
        restoreKeyboardAttempt(wv, fx, fy, generation, attempt = 0)
    }

    private fun restoreKeyboardAttempt(
        wv: WebView,
        fx: Float,
        fy: Float,
        generation: Int,
        attempt: Int,
    ) {
        mainHandler.postDelayed({
            if (generation != keyboardRestoreGeneration.get()) return@postDelayed
            if (keyboardGate.isSuppressed()) return@postDelayed
            runCatching {
                wv.evaluateJavascript(EditableHit.js(fx, fy)) { raw ->
                    if (generation != keyboardRestoreGeneration.get()) {
                        return@evaluateJavascript
                    }
                    if (keyboardGate.isSuppressed()) {
                        return@evaluateJavascript
                    }
                    if (unquoteJsResult(raw ?: "") == "editable") {
                        runCatching {
                            wv.requestFocus()
                            val imm = wv.context
                                .getSystemService(Context.INPUT_METHOD_SERVICE)
                                as? InputMethodManager
                            imm?.restartInput(wv)
                            imm?.showSoftInput(
                                wv,
                                InputMethodManager.SHOW_IMPLICIT,
                            )
                        }
                    } else if (attempt == 0) {
                        restoreKeyboardAttempt(wv, fx, fy, generation, 1)
                    }
                }
            }
        }, if (attempt == 0) 90L else 230L)
    }

    private fun trackUserMediaTouch(event: MotionEvent) {
        if (agentTouchActive) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                userTouchDownX = event.x
                userTouchDownY = event.y
                userTouchDownTime = event.eventTime
            }
            MotionEvent.ACTION_UP -> {
                val drift = kotlin.math.hypot(
                    (event.x - userTouchDownX).toDouble(),
                    (event.y - userTouchDownY).toDouble(),
                )
                if (drift > 40 || event.eventTime - userTouchDownTime > 600) return
                val wv = webView ?: return
                if (wv.width <= 0 || wv.height <= 0) return
                val fx = event.x / wv.width
                val fy = event.y / wv.height
                val urlAtTap = currentPageUrl
                mainHandler.postDelayed({
                    runCatching {
                        wv.evaluateJavascript(userMediaTouchJs(fx, fy)) { raw ->
                            when (unquoteJsResult(raw ?: "")) {
                                "user-paused" -> userMediaPauseUrl = urlAtTap
                                "user-playing" ->
                                    if (userMediaPauseUrl == urlAtTap) userMediaPauseUrl = null
                            }
                        }
                    }
                }, 400)
            }
        }
    }

    private fun userMediaTouchJs(fx: Float, fy: Float): String =
        JsAssets.fill(
            "js/user-media-touch.js",
            "fx" to (fx).toString(),
            "fy" to (fy).toString(),
        ).trimIndent()

    private var cosmeticHandler: ScriptHandler? = null
    private var mediaSignalHandler: ScriptHandler? = null
    private var cosmeticKey: String? = null

    @Volatile
    private var currentPageHost: String = ""

    @Volatile
    private var currentPageUrl: String = ""

    @Volatile
    private var lastFailedUrl: String = ""

    private val blockedOnPage = AtomicInteger(0)

    fun blockedCountOnPage(): Int = blockedOnPage.get()

    fun applyAdBlock() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyAdBlock(wv)
        } else {
            wv.post { applyAdBlock(wv) }
        }
    }

    private fun cosmeticScript(): String =
        CosmeticScript.script(adBlockAllowlistProvider())

    private var cosmeticBridgeInstalled: Boolean = false

    private val cosmeticExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tov-cosmetic").apply { isDaemon = true }
    }

    private val webMessageListenerSupported: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }.getOrDefault(false)
    }

    @Volatile
    private var pageDownloadHandler:
        ((data: String, reply: (String) -> Unit) -> Unit)? = null
    private var pageDownloadBridgeInstalled: Boolean = false

    override val pageDownloadBridgeSupported: Boolean
        get() = webMessageListenerSupported

    override fun setPageDownloadHandler(
        handler: ((data: String, reply: (String) -> Unit) -> Unit)?,
    ) {
        pageDownloadHandler = handler
    }

    private fun applyPageDownloadBridge(wv: WebView) {
        if (pageDownloadBridgeInstalled || !webMessageListenerSupported) return
        pageDownloadBridgeInstalled = runCatching {
            WebViewCompat.addWebMessageListener(
                wv, "tovDownload", setOf("*"),
            ) { _, message, _, isMainFrame, replyProxy ->
                if (!isMainFrame) return@addWebMessageListener
                val data = message.data ?: return@addWebMessageListener
                if (data.length > 400 * 1024) return@addWebMessageListener
                pageDownloadHandler?.invoke(data) { reply ->
                    runCatching { replyProxy.postMessage(reply) }
                }
            }
            true
        }.getOrDefault(false)
    }

    private val passwordToken: String =
        java.util.UUID.randomUUID().toString()
    private var passwordBridgeInstalled: Boolean = false
    private var passwordCaptureHandler: ScriptHandler? = null
    private var passwordCaptureKey: String? = null

    fun applyPasswordCapture() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyPasswordCapture(wv)
        } else {
            wv.post { applyPasswordCapture(wv) }
        }
    }

    private fun applyPasswordCapture(wv: WebView) {
        applyPasswordBridge(wv)
        if (!documentStartSupported) return
        val key = if (passwordCaptureEnabled) {
            passwordOfferEnabled.toString()
        } else {
            null
        }
        if (key != null && passwordCaptureKey != key) {
            runCatching { passwordCaptureHandler?.remove() }
            passwordCaptureHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    PasswordCaptureScript.script(
                        passwordToken, passwordOfferEnabled,
                    ),
                    setOf("*"),
                )
            }.getOrNull()
            passwordCaptureKey = if (passwordCaptureHandler != null) {
                key
            } else {
                null
            }
        } else if (key == null && passwordCaptureHandler != null) {
            runCatching { passwordCaptureHandler?.remove() }
            passwordCaptureHandler = null
            passwordCaptureKey = null
        }
    }

    private fun applyPasswordBridge(wv: WebView) {
        if (passwordBridgeInstalled || !webMessageListenerSupported) return
        passwordBridgeInstalled = runCatching {
            WebViewCompat.addWebMessageListener(
                wv, "tovPasswords", setOf("*"),
            ) { _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || !passwordCaptureEnabled) {
                    return@addWebMessageListener
                }
                val data = message.data ?: return@addWebMessageListener
                if (data.length > 64 * 1024) return@addWebMessageListener
                runCatching {
                    onPasswordMessage?.invoke(
                        data,
                        passwordToken,
                        sourceOrigin.scheme.orEmpty(),
                        sourceOrigin.host.orEmpty(),
                        sourceOrigin.port,
                    )
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun applyAdBlock(wv: WebView) {
        if (adBlockEnabled || hideNotices) {
            AdBlockManager.init(context)
            AdBlockManager.ensureUpdating()
            applyCosmeticBridge(wv)
        }
        if (!documentStartSupported) return
        val key = "$adBlockEnabled|$hideNotices|${adBlockAllowlistProvider().sorted()}"
        if ((adBlockEnabled || hideNotices) && (cosmeticHandler == null || cosmeticKey != key)) {
            runCatching { cosmeticHandler?.remove() }
            cosmeticHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(wv, cosmeticScript(), setOf("*"))
            }.getOrNull()
            cosmeticKey = key
        } else if (!adBlockEnabled && !hideNotices && cosmeticHandler != null) {
            runCatching { cosmeticHandler?.remove() }
            cosmeticHandler = null
            cosmeticKey = null
        }
    }

    private fun applyCosmeticBridge(wv: WebView) {
        if (cosmeticBridgeInstalled || !webMessageListenerSupported) return
        cosmeticBridgeInstalled = runCatching {
            WebViewCompat.addWebMessageListener(
                wv, "tovCosmetic", setOf("*"),
            ) { _, message, sourceOrigin, _, replyProxy ->
                val data = message.data ?: return@addWebMessageListener
                if (data.length > 256 * 1024) return@addWebMessageListener
                val originHost = sourceOrigin.host?.lowercase() ?: ""
                cosmeticExecutor.execute {
                    val reply = runCatching {
                        cosmeticReply(data, originHost)
                    }.getOrNull()
                    if (reply != null) {
                        runCatching { replyProxy.postMessage(reply) }
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun cosmeticReply(data: String, originHost: String): String? {
        if (!adBlockEnabled && !hideNotices) return null
        if (originHost.isBlank()) return null
        if (CloudflareChallenge.isChallengeHost(originHost)) return null
        if (AdBlock.isAllowlisted(originHost, adBlockAllowlistProvider())) return null
        val msg = runCatching { org.json.JSONObject(data) }.getOrNull() ?: return null
        val claimedUrl = msg.optString("u")
        val pageUrl = if (AddressInput.hostOf(claimedUrl) == originHost) {
            claimedUrl
        } else {
            "https://$originHost/"
        }
        if (CloudflareChallenge.isChallengeUrl(pageUrl)) return null
        return when (msg.optString("k")) {
            "page" -> {
                val page = AdBlockManager.cosmeticPage(
                    pageUrl, adBlockEnabled, hideNotices,
                )
                org.json.JSONObject()
                    .put("k", "page")
                    .put("ready", page.ready)
                    .put("css", page.css)
                    .put("generichide", page.generichide)
                    .put("procedural", org.json.JSONArray(page.procedural))
                    .toString()
            }
            "generic" -> {
                fun tokens(name: String): List<String> {
                    val array = msg.optJSONArray(name) ?: return emptyList()
                    val raw = ArrayList<String>(array.length())
                    for (i in 0 until array.length()) {
                        array.optString(i).takeIf { it.isNotEmpty() }?.let { raw += it }
                    }
                    return CosmeticBridge.validateTokens(raw)
                }
                val css = AdBlockManager.genericCss(
                    pageUrl, adBlockEnabled, hideNotices,
                    tokens("c"), tokens("i"),
                )
                org.json.JSONObject()
                    .put("k", "generic")
                    .put("css", css)
                    .toString()
            }
            else -> null
        }
    }

    private fun applyCosmeticFallback(view: WebView, url: String) {
        if (webMessageListenerSupported) return
        if (!adBlockEnabled && !hideNotices) return
        if (CloudflareChallenge.isChallengeUrl(url)) return
        val host = AddressInput.hostOf(url)
        if (host.isBlank()) return
        if (AdBlock.isAllowlisted(host, adBlockAllowlistProvider())) return
        cosmeticExecutor.execute {
            val page = AdBlockManager.cosmeticPage(url, adBlockEnabled, hideNotices)
            val script = CosmeticScript.fallbackScript(page.css)
            if (script.isNotEmpty()) {
                view.post { runCatching { view.evaluateJavascript(script, null) } }
            }
        }
    }

    private fun applyMediaSignal(wv: WebView) {
        if (runCatching {
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
            }.getOrDefault(false)
        ) {
            runCatching {
                WebViewCompat.addWebMessageListener(wv, "tovMedia", setOf("*")) { _, message, _, _, _ ->
                    when (message.data) {
                        "playing" -> onMediaPlaybackSignal?.invoke(true)
                        "stopped", "metadata" -> onMediaPlaybackSignal?.invoke(false)
                    }
                }
            }
        }
        if (documentStartSupported && mediaSignalHandler == null) {
            mediaSignalHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(wv, MEDIA_SIGNAL_JS, setOf("*"))
            }.getOrNull()
        }
    }

    @Volatile
    var motionCapture: ((List<RawTouchSample>) -> Unit)? = null
    private var motionSamples = mutableListOf<RawTouchSample>()

    private fun captureMotionTouch(event: MotionEvent) {
        val callback = motionCapture ?: return
        if (agentTouchActive) return
        val view = webView ?: return
        if (view.width <= 0 || view.height <= 0) return
        runCatching {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> motionSamples = mutableListOf()
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE,
                MotionEvent.ACTION_POINTER_UP -> Unit
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    motionSamples += sampleOf(event, view)
                    val done = motionSamples.toList()
                    motionSamples = mutableListOf()
                    if (event.actionMasked == MotionEvent.ACTION_UP && done.isNotEmpty()) {
                        callback(done)
                    }
                    return
                }
                else -> return
            }
            motionSamples += sampleOf(event, view)
            if (motionSamples.size > 600) {
                motionSamples = motionSamples.filterIndexed { i, _ -> i % 2 == 0 }
                    .toMutableList()
            }
        }
    }

    private fun sampleOf(event: MotionEvent, view: WebView): RawTouchSample {
        val pointers = (0 until event.pointerCount).map { i ->
            (event.getX(i) / view.width).toDouble() to
                (event.getY(i) / view.height).toDouble()
        }
        return RawTouchSample(
            timeMs = event.eventTime,
            pointers = pointers,
            pressure = event.pressure.toDouble(),
            contactPx = maxOf(event.touchMajor, event.touchMinor).toDouble(),
            action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> "down"
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> "up"
                MotionEvent.ACTION_POINTER_DOWN -> "pointer_down"
                MotionEvent.ACTION_POINTER_UP -> "pointer_up"
                else -> "move"
            },
        )
    }

    private fun blockedResponse(requestType: String): WebResourceResponse {
        if (requestType == "image") {
            return WebResourceResponse(
                "image/gif", null, 200, "OK",
                mapOf("Cache-Control" to "no-store"),
                ByteArrayInputStream(TRANSPARENT_GIF),
            )
        }
        val mime = when (requestType) {
            "script" -> "application/javascript"
            "stylesheet" -> "text/css"
            "subdocument" -> "text/html"
            else -> "text/plain"
        }
        return WebResourceResponse(
            mime, "utf-8", 403, "Blocked",
            mapOf("Cache-Control" to "no-store"),
            null,
        )
    }

    private val documentStartSupported: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }.getOrDefault(false)
    }

    fun applyYouTubeAdBlock() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyYouTubeAdBlock(wv)
        } else {
            wv.post { applyYouTubeAdBlock(wv) }
        }
    }

    private fun applyYouTubeAdBlock(wv: WebView) {
        if (!documentStartSupported) return
        val youtubeAllowlisted = YoutubeAdBlock.YOUTUBE_HOSTS.any {
            AdBlock.isAllowlisted(it, adBlockAllowlistProvider())
        }
        if (youtubeAdBlock && !youtubeAllowlisted && adBlockHandler == null) {
            adBlockHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv, YoutubeAdBlock.SCRIPT, YoutubeAdBlock.ORIGIN_RULES,
                )
            }.getOrNull()
        } else if ((!youtubeAdBlock || youtubeAllowlisted) && adBlockHandler != null) {
            runCatching { adBlockHandler?.remove() }
            adBlockHandler = null
        }
    }

    var autoRunProvider: () -> List<AutoRunScripts.EarlyRegistration> =
        { emptyList() }

    var onAutoRunReport: ((json: String, originHost: String) -> Unit)? = null

    private val autoRunHandlers = mutableMapOf<String, ScriptHandler>()
    private var autoRunBridgeInstalled: Boolean = false

    fun applyAutoRunScripts() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyAutoRunScripts(wv)
        } else {
            wv.post { applyAutoRunScripts(wv) }
        }
    }

    private fun applyAutoRunScripts(wv: WebView) {
        applyAutoRunBridge(wv)
        if (!documentStartSupported) return
        val desired = runCatching { autoRunProvider() }
            .getOrDefault(emptyList())
            .associateBy { it.key }
        val stale = autoRunHandlers.keys.filter { it !in desired }
        stale.forEach { key ->
            runCatching { autoRunHandlers.remove(key)?.remove() }
        }
        for ((key, registration) in desired) {
            if (key in autoRunHandlers) continue
            val handler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv, registration.js, registration.originRules,
                )
            }.getOrNull()
            if (handler != null) autoRunHandlers[key] = handler
        }
    }

    private fun applyAutoRunBridge(wv: WebView) {
        if (autoRunBridgeInstalled || !webMessageListenerSupported) return
        autoRunBridgeInstalled = runCatching {
            WebViewCompat.addWebMessageListener(
                wv, "tovAutoRun", setOf("*"),
            ) { _, message, sourceOrigin, _, _ ->
                val data = message.data ?: return@addWebMessageListener
                if (data.length > 4096) return@addWebMessageListener
                val originHost = sourceOrigin.host?.lowercase() ?: ""
                runCatching { onAutoRunReport?.invoke(data, originHost) }
            }
            true
        }.getOrDefault(false)
    }

    @Volatile
    var favicon: Bitmap? = null
        private set

    private var webView: WebView? = null

    override val hasLiveWebView: Boolean get() = webView != null

    override val mediaKeepAlive: Boolean
        get() = backgroundKeepVisible || parkedForPlayback

    @Volatile
    private var pendingRestoredState: SavedTabState? = null

    private fun applyPendingRestoredState(view: WebView, url: String) {
        val state = pendingRestoredState ?: return
        if (url.isBlank() || url == "about:blank") return
        pendingRestoredState = null
        val savedHost = AddressInput.hostOf(state.url)
        if (savedHost.isNotBlank() && savedHost != AddressInput.hostOf(url)) return
        val effective = if (state.formAppliesTo(url)) state else state.withoutForm()
        if (effective.scrollX == 0 && effective.scrollY == 0 &&
            effective.formJson == null
        ) return
        runCatching {
            view.evaluateJavascript(restoredScrollAndFormJs(effective), null)
        }
    }

    @Volatile
    private var keptScreenshot: Bitmap? = null
    @Volatile
    private var keptMaskedFieldCount: Int = 0
    @Volatile
    private var keptUninspectableFrameCount: Int = 0

    override fun discardKeptScreenshot() {
        val old = keptScreenshot
        keptScreenshot = null
        if (old != null && !old.isRecycled) old.recycle()
    }

    private fun keepScreenshotOriginal(
        bitmap: Bitmap,
        maskedFieldCount: Int,
        uninspectableFrameCount: Int = 0,
    ) {
        val copy = runCatching {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull() ?: return
        val old = keptScreenshot
        keptScreenshot = copy
        keptMaskedFieldCount = maskedFieldCount
        keptUninspectableFrameCount = uninspectableFrameCount
        if (old != null && old !== copy && !old.isRecycled) old.recycle()
    }

    @Volatile
    private var lastAttachAtMs: Long = 0L
    private val pendingLoad = AtomicReference<CompletableDeferred<LoadResult>?>(null)
    private var defaultUserAgent: String? = null

    fun webViewOrNull(): WebView? = webView

    suspend fun ensureCreated(): WebView = withContext(Dispatchers.Main) { getOrCreate() }

    override suspend fun ensureViewport() {
        withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            if (wv.width > 0 && wv.height > 0) return@withContext
            val metrics = context.resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            wv.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY),
            )
            wv.layout(0, 0, width, height)
        }
    }

    override suspend fun presentation(): BrowserPresentation = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext BrowserPresentation.DETACHED
        if (parkedForPlayback) return@withContext BrowserPresentation.OFFSCREEN_LAYOUT
        PresentationClassifier.classify(
            virtualHosted = virtualHosted && virtualPresentation?.isShowing == true,
            shown = wv.isShown,
            windowVisible = wv.windowVisibility == View.VISIBLE,
            widthPx = wv.width,
            heightPx = wv.height,
        )
    }

    private fun emit(event: DriverEvent) {
        runCatching { onEvent?.invoke(event) }
    }

    private fun webViewCreationContext(): Context =
        WebViewActivityContext.current() ?: context.applicationContext

    private fun getOrCreate(): WebView {
        webView?.let { return it }
        val wv = TovWebView(webViewCreationContext())
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        val profile = profileName
        if (profile != null && IncognitoProfiles.supported()) {
            runCatching { WebViewCompat.setProfile(wv, profile) }
        }
        wv.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                lastAttachAtMs = System.currentTimeMillis()
            }

            override fun onViewDetachedFromWindow(view: View) = Unit
        })
        wv.onSendSelectedText = { text -> onSendSelectedText?.invoke(text) }
        wv.keyboardSuppressedForAgent = { keyboardGate.isSuppressed() }
        wv.keepWindowVisible = backgroundKeepVisible
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
        }
        defaultUserAgent = wv.settings.userAgentString
        applyPageDownloadBridge(wv)
        applyPasswordCapture(wv)
        applyDisplaySettings(wv)
        applyYouTubeAdBlock(wv)
        applyAdBlock(wv)
        applyMediaSignal(wv)
        applyMutedAutoplay(wv)
        applyAutoRunScripts(wv)
        wv.setOnTouchListener { _, event ->
            if (!agentTouchActive && event.actionMasked == MotionEvent.ACTION_DOWN) {
                lastUserTouchAtMs = System.currentTimeMillis()
            }
            trackUserMediaTouch(event)
            captureMotionTouch(event)
            false
        }
        SafeBrowsingSupport.enable(wv)
        applyPrivacySettings(wv)
        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            emit(DriverEvent.Download(url ?: "", userAgent ?: "", contentDisposition ?: "", mimeType ?: "", contentLength))
        }
        wv.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            if (isDoneCounting) emit(DriverEvent.FindResult(activeMatchOrdinal, numberOfMatches))
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                currentPageHost = AddressInput.hostOf(url)
                currentPageUrl = url
                blockedOnPage.set(0)
                applySitePrivacy(view, url)
                if (!documentStartSupported && strictFor(url)) {
                    runCatching {
                        view.evaluateJavascript(
                            PrivacyPolicy.gpcScript(strictWhitelistProvider()),
                            null,
                        )
                    }
                }
                if (PrivacyPolicy.staysHttpInStrict(
                        url, privacyMode, strictWhitelistProvider(),
                    ) && url != lastInsecureWarnedUrl
                ) {
                    lastInsecureWarnedUrl = url
                    emit(DriverEvent.InsecurePage(url))
                }
                if (youtubeAdBlock && !documentStartSupported &&
                    YoutubeAdBlock.isYouTubeUrl(url) &&
                    !AdBlock.isAllowlisted(
                        AddressInput.hostOf(url), adBlockAllowlistProvider(),
                    )
                ) {
                    runCatching { view.evaluateJavascript(YoutubeAdBlock.SCRIPT, null) }
                }
                if ((adBlockEnabled || hideNotices) && !documentStartSupported) {
                    runCatching { view.evaluateJavascript(cosmeticScript(), null) }
                }
                if (!desktopSite && !documentStartSupported) {
                    runCatching {
                        view.evaluateJavascript(
                            HorizontalOverflowGuard.INSTALL_JS, null,
                        )
                    }
                }
                if (!documentStartSupported &&
                    BrowserViewport.needsScript(desktopSite, forceEnableZoom)
                ) {
                    runCatching {
                        view.evaluateJavascript(
                            BrowserViewport.script(desktopSite, forceEnableZoom),
                            null,
                        )
                    }
                }
                applyCosmeticFallback(view, url)
                if (!documentStartSupported && passwordCaptureEnabled) {
                    runCatching {
                        view.evaluateJavascript(
                            PasswordCaptureScript.script(
                                passwordToken, passwordOfferEnabled,
                            ),
                            null,
                        )
                    }
                }
                if (!documentStartSupported) {
                    runCatching { view.evaluateJavascript(MEDIA_SIGNAL_JS, null) }
                    if (mediaAutoplayPolicy == MediaAutoplayPolicy.MUTED_ONLY) {
                        runCatching {
                            view.evaluateJavascript(MutedAutoplay.INSTALL_JS, null)
                        }
                    }
                    runCatching {
                        autoRunProvider().forEach { registration ->
                            runCatching {
                                view.evaluateJavascript(registration.js, null)
                            }
                        }
                    }
                }
                emit(DriverEvent.Started(url))
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                if (!adBlockEnabled || request.isForMainFrame) return null
                val url = request.url.toString()
                val requestType = RequestTypeMapper.requestType(
                    url, request.requestHeaders, request.method ?: "GET",
                )
                val block = AdBlockManager.shouldBlock(
                    url = url,
                    sourceUrl = currentPageUrl,
                    pageHost = currentPageHost,
                    pageUrl = currentPageUrl,
                    requestType = requestType,
                    method = request.method ?: "GET",
                    allowlist = adBlockAllowlistProvider(),
                )
                if (!block) return null
                blockedOnPage.incrementAndGet()
                return blockedResponse(requestType)
            }

            override fun onPageFinished(view: WebView, url: String) {
                currentPageHost = AddressInput.hostOf(url)
                currentPageUrl = url
                applyCosmeticFallback(view, url)
                runCatching { view.evaluateJavascript(MEDIA_SIGNAL_JS, null) }
                applyPendingRestoredState(view, url)
                emit(DriverEvent.Finished(url, view.title ?: ""))
                pendingLoad.getAndSet(null)?.complete(LoadResult(url, view.title ?: "", true, null))
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                currentPageHost = AddressInput.hostOf(url)
                currentPageUrl = url
                emit(DriverEvent.HistoryChanged(url))
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    val failedUrl = request.url.toString()
                    val msg = plainLoadError(error.errorCode)
                    emit(
                        DriverEvent.PageError(
                            failedUrl, msg,
                            detail = "code=${error.errorCode} ${error.description ?: ""}".trim(),
                        ),
                    )
                    pendingLoad.getAndSet(null)?.complete(
                        LoadResult(failedUrl, view.title ?: "", false, msg),
                    )
                    showErrorPage(view, failedUrl, msg)
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                if (request.isForMainFrame) {
                    emit(DriverEvent.HttpError(request.url.toString(), errorResponse.statusCode))
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                val url = error.url ?: view.url ?: ""
                val msg = "The site's security certificate could not be verified, so the page was not loaded."
                emit(DriverEvent.SslErrorEvent(url, msg))
                pendingLoad.getAndSet(null)?.complete(LoadResult(url, view.title ?: "", false, msg))
                showErrorPage(view, url, msg)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                emit(DriverEvent.RenderGone)
                pendingLoad.getAndSet(null)?.complete(
                    LoadResult(view.url ?: "", "", false, "The page stopped unexpectedly. Reload to try again."),
                )
                if (webView === view) {
                    webView = null
                    adBlockHandler = null
                    mutedAutoplayHandler = null
                    mutedAutoplayApplied = null
                    cosmeticHandler = null
                    cosmeticKey = null
                    gpcHandler = null
                    gpcKey = null
                    cosmeticBridgeInstalled = false
                    passwordBridgeInstalled = false
                    passwordCaptureHandler = null
                    passwordCaptureKey = null
                    autoRunHandlers.clear()
                    autoRunBridgeInstalled = false
                }
                runCatching { view.destroy() }
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (url == ErrorPage.RETRY_URL) {
                    val target = lastFailedUrl
                    if (target.isNotBlank()) view.loadUrl(target)
                    return true
                }
                if (url == ErrorPage.SEARCH_URL) {
                    emit(DriverEvent.ErrorSearch(lastFailedUrl))
                    return true
                }
                val scheme = request.url.scheme?.lowercase()
                val tabUnder = tabUnderHandler
                if (tabUnder != null && scheme !in setOf("about", "data", "blob")) {
                    val isWeb = scheme == "http" || scheme == "https"
                    val refererHost = request.requestHeaders
                        ?.entries?.firstOrNull {
                            it.key.equals("Referer", ignoreCase = true)
                        }?.value?.let { AddressInput.hostOf(it) }
                    val attempt = TabUnderAttempt(
                        kind = when {
                            !isWeb -> TabUnderActionKind.EXTERNAL
                            request.isForMainFrame ->
                                TabUnderActionKind.MAIN_NAVIGATION
                            else -> TabUnderActionKind.IFRAME_NAVIGATION
                        },
                        sourceHost = refererHost?.takeIf { it.isNotBlank() }
                            ?: AddressInput.hostOf(view.url ?: currentPageUrl),
                        targetUrl = url,
                        targetHost = if (isWeb) {
                            AddressInput.hostOf(url)
                        } else {
                            TabUnderPolicy.externalHostOf(url)
                        },
                        hasGesture = request.hasGesture(),
                        isRedirect = request.isRedirect(),
                        isMainFrame = request.isForMainFrame,
                        method = request.method ?: "GET",
                        origin = tabUnderOrigin(request.hasGesture()),
                        gestureAtMs = tabUnderGestureAtMs(),
                    )
                    val verdict = runCatching { tabUnder(attempt) }
                        .getOrNull()
                    if (verdict?.decision == TabUnderDecision.BLOCK) {
                        return true
                    }
                }
                if ((scheme == "http" || scheme == "https") &&
                    request.isForMainFrame &&
                    (request.method ?: "GET").equals("GET", ignoreCase = true)
                ) {
                    val gate = redirectGate
                    if (gate != null && runCatching { gate(url) }
                            .getOrDefault(false)
                    ) {
                        onRedirectHeld?.invoke(url)
                        return true
                    }
                    val transformed = PrivacyPolicy.navigationUrl(
                        url, privacyMode, strictWhitelistProvider(),
                    )
                    if (transformed != url) {
                        val upgraded = PrivacyPolicy.isHttp(url) &&
                            PrivacyPolicy.isHttps(transformed)
                        val redirectBack = upgraded &&
                            url == lastUpgradeFromUrl &&
                            System.currentTimeMillis() - lastUpgradeAtMs < 15_000
                        if (!redirectBack) {
                            if (upgraded) {
                                lastUpgradeFromUrl = url
                                lastUpgradeAtMs = System.currentTimeMillis()
                            }
                            applySitePrivacy(view, transformed)
                            view.loadUrl(
                                transformed,
                                PrivacyPolicy.gpcHeaders(
                                    transformed, privacyMode,
                                    strictWhitelistProvider(),
                                ),
                            )
                            return true
                        }
                    }
                }
                return when (scheme) {
                    "http", "https", "about", "data", "blob" -> false
                    "file", "content", "javascript" -> true
                    else -> {
                        emit(DriverEvent.ExternalLink(url))
                        true
                    }
                }
            }

            override fun onSafeBrowsingHit(
                view: WebView,
                request: WebResourceRequest,
                threatType: Int,
                callback: SafeBrowsingResponse,
            ) {
                val ask = onSafeBrowsingAsk
                if (ask == null) {
                    runCatching { callback.backToSafety(false) }
                    return
                }
                ask(
                    SafeBrowsingAsk(
                        url = request.url.toString(),
                        threatType = threatType,
                        backToSafety = {
                            runCatching { callback.backToSafety(false) }
                        },
                        proceed = {
                            runCatching { callback.proceed(false) }
                        },
                    ),
                )
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                runCatching {
                    onConsoleMessage?.invoke(
                        consoleMessage.messageLevel()?.name ?: "LOG",
                        consoleMessage.message() ?: "",
                        consoleMessage.sourceId() ?: "",
                        consoleMessage.lineNumber(),
                    )
                }
                return true
            }

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                emit(DriverEvent.Progress(newProgress))
            }

            override fun onReceivedTitle(view: WebView, title: String) {
                emit(DriverEvent.TitleChanged(title))
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap) {
                favicon = icon
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean {
                val sourceHost = AddressInput.hostOf(view.url ?: "")
                val alwaysAllowed = PopupAllowlist.matches(
                    sourceHost, popupAllowlistProvider(),
                )
                val blockedBySettings =
                    blockPopups && !isUserGesture && !alwaysAllowed
                val verdict = tabUnderHandler?.let { handler ->
                    runCatching {
                        handler(
                            TabUnderAttempt(
                                kind = TabUnderActionKind.POPUP,
                                sourceHost = sourceHost,
                                hasGesture = isUserGesture,
                                isMainFrame = true,
                                origin = tabUnderOrigin(isUserGesture),
                                gestureAtMs = tabUnderGestureAtMs(),
                                popupAlwaysAllowed = alwaysAllowed,
                                popupBlockedBySettings = blockedBySettings,
                            ),
                        )
                    }.getOrNull()
                }
                if (verdict?.decision == TabUnderDecision.BLOCK) {
                    if (verdict.reason == "popup-blocked-no-gesture") {
                        emit(DriverEvent.PopupBlocked(""))
                        return false
                    }
                    return capturePopupUrl(resultMsg, blankValue = "") { url ->
                        emit(DriverEvent.PopupTabUnderBlocked(url))
                    }
                }
                if (verdict == null && blockedBySettings) {
                    emit(DriverEvent.PopupBlocked(""))
                    return false
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val popupView = onCreatePopupTab?.invoke(isUserGesture, agentTouchActive)
                if (popupView != null) {
                    transport.webView = popupView
                    resultMsg.sendToTarget()
                    return true
                }
                return capturePopupUrl(resultMsg, blankValue = "about:blank") { url ->
                    emit(DriverEvent.Popup(url, isUserGesture, agentTouchActive))
                }
            }

            private fun capturePopupUrl(
                resultMsg: Message,
                blankValue: String,
                report: (String) -> Unit,
            ): Boolean {
                val transport = resultMsg.obj as? WebView.WebViewTransport
                    ?: return false
                val popup = WebView(webViewCreationContext())
                popup.layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                popup.settings.javaScriptEnabled = true
                SafeBrowsingSupport.enable(popup)
                var reported = false
                fun reportOnce(url: String) {
                    if (reported) return
                    reported = true
                    report(url)
                    runCatching { popup.stopLoading(); popup.destroy() }
                }
                popup.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        reportOnce(request.url.toString())
                        return true
                    }

                    override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                        if (url.isNotBlank() && url != "about:blank") reportOnce(url)
                    }
                }
                popup.postDelayed({ reportOnce(blankValue) }, 1500)
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                emit(DriverEvent.CloseWindow)
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val ask = onPermissionAsk
                if (ask == null) {
                    request.deny()
                    return
                }
                ask(
                    PermissionAsk(
                        origin = request.origin?.toString() ?: "",
                        resources = request.resources.toList(),
                        grant = { granted -> runCatching { request.grant(granted.toTypedArray()) } },
                        deny = { runCatching { request.deny() } },
                    ),
                )
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback,
            ) {
                val ask = onGeolocationAsk
                if (ask == null) {
                    callback.invoke(origin, false, false)
                    return
                }
                ask(GeolocationAsk(origin) { allow -> callback.invoke(origin, allow, false) })
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                val ask = onFileChooserAsk ?: return false
                ask(
                    FileChooserAsk(
                        acceptTypes = fileChooserParams.acceptTypes.toList(),
                        allowMultiple = fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE,
                        result = { uris -> runCatching { filePathCallback.onReceiveValue(uris) } },
                    ),
                )
                return true
            }

            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val ask = onJsDialogAsk ?: return false
                ask(JsDialogAsk("alert", message, null, { result.confirm() }, { result.cancel() }, AddressInput.hostOf(url)))
                return true
            }

            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val ask = onJsDialogAsk ?: return false
                ask(JsDialogAsk("confirm", message, null, { result.confirm() }, { result.cancel() }, AddressInput.hostOf(url)))
                return true
            }

            override fun onJsPrompt(
                view: WebView,
                url: String,
                message: String,
                defaultValue: String?,
                result: JsPromptResult,
            ): Boolean {
                val ask = onJsDialogAsk ?: return false
                ask(
                    JsDialogAsk(
                        "prompt", message, defaultValue,
                        { value -> result.confirm(value ?: "") },
                        { result.cancel() },
                        AddressInput.hostOf(url),
                    ),
                )
                return true
            }

            override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val ask = onJsDialogAsk ?: return false
                ask(JsDialogAsk("beforeunload", message, null, { result.confirm() }, { result.cancel() }, AddressInput.hostOf(url)))
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                emit(DriverEvent.Fullscreen(view) { runCatching { callback.onCustomViewHidden() } })
            }

            override fun onHideCustomView() {
                emit(DriverEvent.ExitFullscreen)
            }
        }
        webView = wv
        return wv
    }

    private fun plainLoadError(code: Int): String = when (code) {
        WebViewClient.ERROR_HOST_LOOKUP -> "The site could not be found. Check the address or your connection."
        WebViewClient.ERROR_CONNECT -> "Could not connect to the site. Check your connection and try again."
        WebViewClient.ERROR_TIMEOUT -> "The site took too long to answer. Try again."
        WebViewClient.ERROR_IO -> "The connection was interrupted while loading. Try again."
        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "A secure connection to the site could not be made."
        else -> "Could not load the page. Check your connection and try again."
    }

    private fun showErrorPage(view: WebView, failedUrl: String, message: String) {
        if (failedUrl.isBlank() || failedUrl.startsWith("tov-error:")) return
        lastFailedUrl = failedUrl
        runCatching {
            view.loadDataWithBaseURL(
                failedUrl, ErrorPage.html(message, failedUrl),
                "text/html", "utf-8", failedUrl,
            )
        }
    }

    override fun setMediaAutoplayPolicy(policy: MediaAutoplayPolicy) {
        mediaAutoplayPolicy = policy
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyMutedAutoplay(wv)
        } else {
            wv.post { applyMutedAutoplay(wv) }
        }
    }

    private var mutedAutoplayHandler: ScriptHandler? = null

    private var mutedAutoplayApplied: Pair<WebView, MediaAutoplayPolicy>? = null

    private fun applyMutedAutoplay(wv: WebView) {
        if (mutedAutoplayApplied == (wv to mediaAutoplayPolicy)) return
        mutedAutoplayApplied = wv to mediaAutoplayPolicy
        wv.settings.mediaPlaybackRequiresUserGesture = false
        if (mediaAutoplayPolicy == MediaAutoplayPolicy.MUTED_ONLY) {
            if (documentStartSupported && mutedAutoplayHandler == null) {
                mutedAutoplayHandler = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(
                        wv, MutedAutoplay.INSTALL_JS, setOf("*"),
                    )
                }.getOrNull()
            }
            runCatching { wv.evaluateJavascript(MutedAutoplay.INSTALL_JS, null) }
        } else {
            runCatching { mutedAutoplayHandler?.remove() }
            mutedAutoplayHandler = null
            runCatching { wv.evaluateJavascript(MutedAutoplay.DISABLE_JS, null) }
        }
    }

    override fun dispatchMediaKey(keyCode: Int) {
        val wv = webView ?: return
        val send = {
            runCatching { wv.evaluateJavascript(MutedAutoplay.GESTURE_JS, null) }
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) send()
        else wv.post { send() }
    }

    fun applyDisplaySettings() {
        webView?.let { applyDisplaySettings(it) }
    }

    private var overflowGuardHandler: ScriptHandler? = null

    private var overflowGuardApplied: Pair<WebView, Boolean>? = null

    private fun applyOverflowGuard(wv: WebView) {
        if (overflowGuardApplied == (wv to desktopSite)) return
        overflowGuardApplied = wv to desktopSite
        if (!desktopSite) {
            if (documentStartSupported && overflowGuardHandler == null) {
                overflowGuardHandler = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(
                        wv, HorizontalOverflowGuard.INSTALL_JS, setOf("*"),
                    )
                }.getOrNull()
            }
            runCatching {
                wv.evaluateJavascript(HorizontalOverflowGuard.INSTALL_JS, null)
            }
        } else {
            runCatching { overflowGuardHandler?.remove() }
            overflowGuardHandler = null
            runCatching {
                wv.evaluateJavascript(HorizontalOverflowGuard.REMOVE_JS, null)
            }
        }
    }

    private var viewportScriptHandler: ScriptHandler? = null
    private var viewportScriptApplied: Triple<WebView, Boolean, Boolean>? = null

    private fun applyViewportScript(wv: WebView) {
        val key = Triple(wv, desktopSite, forceEnableZoom)
        if (viewportScriptApplied != key) {
            viewportScriptApplied = key
            runCatching { viewportScriptHandler?.remove() }
            viewportScriptHandler = null
            if (documentStartSupported &&
                BrowserViewport.needsScript(desktopSite, forceEnableZoom)
            ) {
                viewportScriptHandler = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(
                        wv,
                        BrowserViewport.script(desktopSite, forceEnableZoom),
                        setOf("*"),
                    )
                }.getOrNull()
            }
        }
        runCatching {
            wv.evaluateJavascript(
                BrowserViewport.script(desktopSite, forceEnableZoom), null,
            )
        }
    }

    private fun applyDisplaySettings(wv: WebView) {
        wv.settings.textZoom = textZoom.coerceIn(50, 300)
        wv.settings.userAgentString =
            UserAgents.resolve(userAgentChoice, desktopSite, defaultUserAgent)
        wv.settings.loadWithOverviewMode = true
        wv.settings.useWideViewPort = true
        applyOverflowGuard(wv)
        applyViewportScript(wv)
    }

    private suspend fun awaitLoad(deferred: CompletableDeferred<LoadResult>, url: String): LoadResult =
        withTimeoutOrNull(LOAD_TIMEOUT_MS) { deferred.await() }
            ?: run {
                pendingLoad.compareAndSet(deferred, null)
                LoadResult(url, "", false, "Timed out after 30 seconds while loading $url.")
            }

    override suspend fun loadUrl(url: String): LoadResult {
        val deferred = CompletableDeferred<LoadResult>()
        val target = PrivacyPolicy.navigationUrl(
            url, privacyMode, strictWhitelistProvider(),
        )
        if (PrivacyPolicy.isHttp(url) && PrivacyPolicy.isHttps(target)) {
            lastUpgradeFromUrl = url
            lastUpgradeAtMs = System.currentTimeMillis()
        }
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            val wv = getOrCreate()
            wv.settings.mediaPlaybackRequiresUserGesture = false
            applySitePrivacy(wv, target)
            val headers = PrivacyPolicy.gpcHeaders(
                target, privacyMode, strictWhitelistProvider(),
            )
            if (headers.isEmpty()) {
                wv.loadUrl(target)
            } else {
                wv.loadUrl(target, headers)
            }
        }
        return awaitLoad(deferred, target)
    }

    override suspend fun loadBlank() {
        runCatching { loadUrl("about:blank") }
    }

    override suspend fun reloadPage(): Boolean {
        val deferred = CompletableDeferred<LoadResult>()
        val url = currentUrl()
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            val wv = getOrCreate()
            wv.settings.mediaPlaybackRequiresUserGesture = false
            wv.reload()
        }
        return awaitLoad(deferred, url).ok
    }

    override suspend fun stopLoading() {
        withContext(Dispatchers.Main) { webView?.stopLoading() }
        pendingLoad.getAndSet(null)?.complete(
            LoadResult(currentUrl(), currentTitle(), false, "Loading stopped."),
        )
    }

    override suspend fun findInPage(query: String) {
        withContext(Dispatchers.Main) { getOrCreate().findAllAsync(query) }
    }

    override suspend fun findNext(forward: Boolean) {
        withContext(Dispatchers.Main) { webView?.findNext(forward) }
    }

    override suspend fun clearFind() {
        withContext(Dispatchers.Main) { webView?.clearMatches() }
    }

    override suspend fun currentUrl(): String = withContext(Dispatchers.Main) { webView?.url ?: "" }
    override suspend fun currentTitle(): String = withContext(Dispatchers.Main) { webView?.title ?: "" }

    override suspend fun evaluateJs(script: String, timeoutMs: Long): String {
        val result = withTimeoutOrNull(timeoutMs.coerceAtLeast(1)) {
            withContext(Dispatchers.Main) {
                val wv = getOrCreate()
                suspendCancellableCoroutine { cont ->
                    wv.evaluateJavascript(script) { value ->
                        if (cont.isActive) cont.resume(value ?: "null")
                    }
                }
            }
        }
        return result ?: throw IllegalStateException(
            "The page did not answer within ${timeoutMs / 1000} seconds " +
                "(it may be busy or still loading).",
        )
    }

    override suspend fun scanPage(): DistilledPage =
        WebDomDistiller.parse(evaluateJs(WebDomDistiller.DISTILLER_JS))

    override suspend fun getPageText(): String =
        unquoteJsResult(evaluateJs(JsAssets.load("js/page-text.js"))))

    override suspend fun getElementText(selector: String): String =
        unquoteJsResult(
            evaluateJs(
                JsAssets.fill(
                    "js/element-text.js",
                    "resolveJs" to (RESOLVE_JS).toString(),
                    "selector" to (jsString(selector)).toString(),
                ),
            ),
        )

    override suspend fun clickElement(selector: String) {
        beginAgentInput()
        val probe = probeElement(selector)
        when (probe.state) {
            "disabled" -> throw IllegalStateException(
                "That element is disabled, so it cannot be clicked. " +
                    "Something else on the page must be done first.",
            )
            "media-playing" -> return
            "media-gated" -> { tapMediaToPlay(selector); return }
            "not-found" -> throw staleRefError()
        }
        var decision = ScrollClickPolicy.decide(
            probe.centreX, probe.centreY, probe.obscured, probe.stickyOrFixed,
            afterScroll = false,
        )
        var centreX = probe.centreX
        var centreY = probe.centreY
        if (decision == ScrollClickPolicy.Decision.SCROLL_THEN_TOUCH) {
            scrollCentreToMiddle(selector)
            delay(SCROLL_SETTLE_MS)
            val again = probeElement(selector)
            if (again.state == "not-found") throw staleRefError()
            if (again.state == "disabled") throw IllegalStateException(
                "That element is disabled, so it cannot be clicked. " +
                    "Something else on the page must be done first.",
            )
            centreX = again.centreX; centreY = again.centreY
            decision = ScrollClickPolicy.decide(
                centreX, centreY, again.obscured, again.stickyOrFixed,
                afterScroll = true,
            )
        }
        if (decision == ScrollClickPolicy.Decision.TOUCH &&
            centreX != null && centreY != null
        ) {
            try {
                tapRelativePoint(centreX, centreY)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
            }
        }
        codeClick(selector)
    }

    private fun staleRefError() = IllegalStateException(
        "That reference is stale: the element is no longer on the page. " +
            "Re-read the page to get fresh references.",
    )

    private data class ElementProbe(
        val state: String,
        val centreX: Int?, val centreY: Int?,
        val obscured: Boolean, val stickyOrFixed: Boolean,
    )

    private suspend fun probeElement(selector: String): ElementProbe {
        val json = try {
            org.json.JSONObject(unquoteJsResult(evaluateJs(probeElementJs(selector))))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ElementProbe("unmeasurable", null, null, false, false)
        }
        val state = json.optString("state", "unmeasurable")
        if (state != "ok") return ElementProbe(state, null, null, false, false)
        val vw = json.optDouble("vw", 0.0); val vh = json.optDouble("vh", 0.0)
        val w = json.optDouble("w", 0.0); val h = json.optDouble("h", 0.0)
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) {
            return ElementProbe("unmeasurable", null, null, false, false)
        }
        val cx = ((json.optDouble("x", 0.0) + w / 2 - json.optDouble("vox", 0.0)) / vw * 1000)
        val cy = ((json.optDouble("y", 0.0) + h / 2 - json.optDouble("voy", 0.0)) / vh * 1000)
        return ElementProbe(
            state = "ok",
            centreX = Math.round(cx).toInt(), centreY = Math.round(cy).toInt(),
            obscured = json.optBoolean("obscured", false),
            stickyOrFixed = json.optBoolean("sticky", false),
        )
    }

    private fun probeElementJs(selector: String): String =
        JsAssets.fill(
            "js/probe-element.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        ).trimIndent()

    private suspend fun scrollCentreToMiddle(selector: String) {
        runCatching {
            evaluateJs(
                JsAssets.fill(
                    "js/scroll-centre.js",
                    "resolveJs" to (RESOLVE_JS).toString(),
                    "selector" to (jsString(selector)).toString(),
                ),
            )
        }
    }

    private suspend fun codeClick(selector: String) {
        beginAgentInput()
        val result = unquoteJsResult(evaluateJs(
            JsAssets.fill(
                "js/code-click.js",
                "resolveJs" to (RESOLVE_JS).toString(),
                "selector" to (jsString(selector)).toString(),
            ),
        ))
        when (result) {
            "ok" -> Unit
            "disabled" -> throw IllegalStateException(
                "That element is disabled, so it cannot be clicked. " +
                    "Something else on the page must be done first.",
            )
            else -> throw staleRefError()
        }
    }

    private suspend fun tapMediaToPlay(selector: String) {
        if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) {
            throw IllegalStateException(
                "The user paused or muted this media themselves, so it was not " +
                    "restarted. Ask the user before playing it again.",
            )
        }
        val measured = try {
            org.json.JSONObject(unquoteJsResult(evaluateJs(measureElementJs(selector))))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not measure that media element on the page, so it was not tapped " +
                    "(${e.message ?: e.javaClass.simpleName}). Re-read the page, or " +
                    "screenshot and click by coordinates.",
            )
        }
        if (measured.optString("state") == "not-found") {
            throw IllegalStateException(
                "That reference is stale: the element is no longer on the page. " +
                    "Re-read the page to get fresh references.",
            )
        }
        if (!measured.optBoolean("paused", true) && !measured.optBoolean("muted", true)) return
        fun pointIn(rect: CssRect, inner: Boolean = true): Pair<Int, Int> =
            mediaTapRelativePoint(
                rect,
                measured.optDouble("vox", 0.0), measured.optDouble("voy", 0.0),
                measured.optDouble("vw", 0.0), measured.optDouble("vh", 0.0),
                radiusFraction = if (inner) 0.0..0.25 else 0.05..0.10,
            ) ?: throw IllegalStateException(
                "That media element has no tappable area in the viewport, so it was not " +
                    "tapped. Screenshot to see the page, then click by coordinates " +
                    "or re-read the page for a fresh reference.",
            )
        val safeRect = CssRect(
            measured.optDouble("x", 0.0), measured.optDouble("y", 0.0),
            measured.optDouble("w", 0.0), measured.optDouble("h", 0.0),
        )
        val first = pointIn(safeRect)
        tapRelativePoint(first.first, first.second)
        delay(600)
        if (mediaPlayingWithSound(selector)) return
        if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) return
        val videoRect = CssRect(
            measured.optDouble("vx", 0.0), measured.optDouble("vy", 0.0),
            measured.optDouble("vwid", 0.0), measured.optDouble("vhei", 0.0),
        )
        val second = pointIn(videoRect, inner = false)
        tapRelativePoint(second.first, second.second)
        delay(600)
        if (mediaPlayingWithSound(selector)) return
        throw IllegalStateException(
            "The media is still paused or muted after two taps. " +
                "Screenshot to see the player, then click by coordinates " +
                "on its play or unmute control, or re-read the page.",
        )
    }

    override suspend fun autoPlayGatedMedia(): String? {
        if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) return null
        repeat(6) { attempt ->
            val found = runCatching {
                unquoteJsResult(evaluateJs(FIND_GATED_MEDIA_JS, 3_000))
            }.getOrDefault("none")
            when (found) {
                "playing" -> return null
                "gated" -> {
                    return try {
                        tapMediaToPlay("#__tov_auto_media")
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.message
                    }
                }
                else -> if (attempt < 5) delay(800)
            }
        }
        return null
    }

    override fun noteExplicitUserMediaPause() {
        userMediaPauseUrl = currentPageUrl
    }

    private suspend fun mediaPlayingWithSound(selector: String): Boolean = try {
        unquoteJsResult(evaluateJs(
            JsAssets.fill(
                "js/media-playing.js",
                "resolveJs" to (RESOLVE_JS).toString(),
                "selector" to (jsString(selector)).toString(),
            ),
        )) == "playing"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun measureElementJs(selector: String): String =
        JsAssets.fill(
            "js/measure-element.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        ).trimIndent()

    override suspend fun tapRelativePoint(x: Int, y: Int) {
        beginAgentInput()
        if (!isValidRelativePoint(x, y)) {
            throw IllegalStateException(
                "Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height.",
            )
        }
        val view = sizedWebViewOrThrow()
        val metrics = try {
            org.json.JSONObject(unquoteJsResult(evaluateJs(VIEWPORT_METRICS_JS)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not read the page viewport size, so the finger touch was not sent (${e.message ?: e.javaClass.simpleName}).",
            )
        }
        val innerWidth = metrics.optDouble("w", 0.0)
        val innerHeight = metrics.optDouble("h", 0.0)
        if (innerWidth <= 0 || innerHeight <= 0) {
            throw IllegalStateException("The page viewport has no size yet, so the finger touch was not sent.")
        }
        val presentation = presentation()
        val (tapX, tapY) = autoCatchPoint(x, y)
        agentTouchActive = true
        try {
            withContext(Dispatchers.Main) {
                if (view.width <= 0 || view.height <= 0) throw noViewportSizeError()
                val startX = relativePointToViewPx(tapX, view.width.toDouble())
                    .coerceIn(0.0, (view.width - 1).toDouble()).toFloat()
                val startY = relativePointToViewPx(tapY, view.height.toDouble())
                    .coerceIn(0.0, (view.height - 1).toDouble()).toFloat()
                val sample = FingerTouchSpec.sample(kotlin.random.Random, view.resources.displayMetrics.density.toDouble())
                val downTime = SystemClock.uptimeMillis()
                val downAccepted = dispatchFingerTouch(
                    view, MotionEvent.ACTION_DOWN, downTime, downTime, startX, startY,
                    sample.contactPx,
                )
                if (downAccepted) onAgentTap?.invoke(tapX, tapY)
                delay(sample.holdMs)
                dispatchFingerTouch(
                    view, MotionEvent.ACTION_UP, downTime,
                    SystemClock.uptimeMillis(), startX, startY, sample.contactPx,
                )
                if (!downAccepted) {
                    throw IllegalStateException(
                        "The ${presentation.label} WebView did not accept the finger-touch " +
                            "ACTION_DOWN at ($x, $y), so the coordinate tap cannot be confirmed; " +
                            "no synthetic click was sent instead.",
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "The finger touch could not be delivered to the ${presentation.label} WebView " +
                    "at ($x, $y) (${e.message ?: e.javaClass.simpleName}); " +
                    "no synthetic click was sent instead.",
            )
        } finally {
            agentTouchActive = false
        }
    }

    override suspend fun replayMotion(plan: PlannedMotion) {
        beginAgentInput()
        val view = sizedWebViewOrThrow()
        agentTouchActive = true
        try {
            withContext(Dispatchers.Main) {
                if (view.width <= 0 || view.height <= 0) throw noViewportSizeError()
                var downTime = SystemClock.uptimeMillis()
                val replayStart = SystemClock.uptimeMillis()
                plan.frames.forEach { frame ->
                    val wait = replayStart + frame.atMs - SystemClock.uptimeMillis()
                    if (wait > 0) delay(wait)
                    if (frame.action == "down") downTime = SystemClock.uptimeMillis()
                    val action = when (frame.action) {
                        "down" -> MotionEvent.ACTION_DOWN
                        "up" -> MotionEvent.ACTION_UP
                        "pointer_down" -> MotionEvent.ACTION_POINTER_DOWN or
                            (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        "pointer_up" -> MotionEvent.ACTION_POINTER_UP or
                            (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        else -> MotionEvent.ACTION_MOVE
                    }
                    val accepted = dispatchMotionFrame(view, action, downTime, frame)
                    if (frame.action == "down") {
                        onAgentTap?.invoke(frame.x.toInt(), frame.y.toInt())
                        if (!accepted) {
                            throw IllegalStateException(
                                "The WebView did not accept the motion touch, " +
                                    "so the ${plan.gesture} was not performed.",
                            )
                        }
                    }
                }
            }
        } finally {
            agentTouchActive = false
        }
    }

    private fun dispatchMotionFrame(
        view: WebView,
        action: Int,
        downTime: Long,
        frame: PlannedMotionFrame,
    ): Boolean {
        val points = listOfNotNull(
            frame.x to frame.y,
            if (frame.x2 != null && frame.y2 != null) frame.x2 to frame.y2 else null,
        )
        val properties = points.indices.map { i ->
            MotionEvent.PointerProperties().apply {
                id = i
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }.toTypedArray()
        val coords = points.map { (rx, ry) ->
            MotionEvent.PointerCoords().apply {
                x = relativePointToViewPx(rx.toInt(), view.width.toDouble()).toFloat() +
                    ((rx - rx.toInt()) / 1000.0 * view.width).toFloat()
                y = relativePointToViewPx(ry.toInt(), view.height.toDouble()).toFloat() +
                    ((ry - ry.toInt()) / 1000.0 * view.height).toFloat()
                pressure = frame.pressure.toFloat().coerceIn(0.1f, 1f)
                size = (frame.contactPx / maxOf(view.width, view.height).coerceAtLeast(1))
                    .toFloat().coerceIn(0f, 1f)
                touchMajor = frame.contactPx.toFloat()
                touchMinor = frame.contactPx.toFloat()
                orientation = 0f
            }
        }.toTypedArray()
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, points.size,
            properties, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        return try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun dispatchFingerTouch(
        view: WebView,
        action: Int,
        downTime: Long,
        eventTime: Long,
        px: Float,
        py: Float,
        contactPx: Float,
    ): Boolean {
        val properties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = px
                y = py
                pressure = FingerTouchSpec.PRESSURE
                size = (contactPx / maxOf(view.width, view.height).coerceAtLeast(1))
                    .coerceIn(0f, 1f)
                touchMajor = contactPx
                touchMinor = contactPx
                orientation = 0f
            },
        )
        val event = MotionEvent.obtain(
            downTime, eventTime, action, 1, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        return try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private suspend fun autoCatchPoint(x: Int, y: Int): Pair<Int, Int> = try {
        val r = org.json.JSONObject(unquoteJsResult(evaluateJs(autoCatchJs(x, y))))
        if (r.optBoolean("caught", false)) {
            r.optInt("x", x).coerceIn(0, 1000) to r.optInt("y", y).coerceIn(0, 1000)
        } else x to y
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        x to y
    }

    private fun autoCatchJs(x: Int, y: Int): String =
        JsAssets.fill(
            "js/auto-catch.js",
            "x" to (x).toString(),
            "y" to (y).toString(),
            "radiusDp" to (AutoCatch.RADIUS_DP).toString(),
            "clearMarginDp" to (AutoCatch.CLEAR_MARGIN_DP).toString(),
        ).trimIndent()

    override suspend fun tapTargetAt(x: Int, y: Int): TapTarget {
        if (!isValidRelativePoint(x, y)) {
            throw IllegalStateException(
                "Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height.",
            )
        }
        sizedWebViewOrThrow()
        val result = try {
            org.json.JSONObject(unquoteJsResult(evaluateJs(tapTargetJs(x, y))))
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not check what is at that point on the page, so the tap was not sent (${e.message ?: e.javaClass.simpleName}).",
            )
        }
        val kinds = mutableSetOf<String>()
        result.optJSONArray("sameFormFieldKinds")?.let { array ->
            for (i in 0 until array.length()) {
                array.optString(i).takeIf { it.isNotBlank() }
                    ?.let { kinds += it }
            }
        }
        return TapTarget(
            label = result.optString("label", ""),
            locked = result.optBoolean("locked", false),
            role = result.optString("role", ""),
            type = result.optString("type", ""),
            autocomplete = result.optString("autocomplete", ""),
            formAction = result.optString("formAction", ""),
            nearbyAmount = result.optString("nearbyAmount", ""),
            sameFormFieldKinds = kinds,
            inForm = result.optBoolean("inForm", false),
            identity = FieldIdentity(
                label = result.optString("label", ""),
                placeholder = result.optString("placeholder", ""),
                name = result.optString("fieldName", ""),
                id = result.optString("fieldId", ""),
                autocomplete = result.optString("autocomplete", ""),
                ariaLabel = result.optString("ariaLabel", ""),
                type = result.optString("type", ""),
                lockedKind = result.optString("sensitiveKind", "")
                    .takeIf { it.isNotBlank() && it != "null" },
            ),
        )
    }

    override suspend fun probeRefElement(selector: String): RefElementProbe {
        val js = JsAssets.fill(
            "js/probe-ref-element.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        )
        val result = try {
            org.json.JSONObject(unquoteJsResult(evaluateJs(js)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not check that element on the page, so the " +
                    "action was not sent (${e.message ?: e.javaClass.simpleName}).",
            )
        }
        return RefElementProbe(
            exists = result.optBoolean("exists", false),
            label = result.optString("label", ""),
            type = result.optString("type", ""),
            locked = result.optBoolean("locked", false),
            sensitiveKind = result.optString("sensitiveKind", "")
                .takeIf { it.isNotBlank() && it != "null" },
            identity = FieldIdentity(
                label = result.optString("label", ""),
                placeholder = result.optString("placeholder", ""),
                name = result.optString("fieldName", ""),
                id = result.optString("fieldId", ""),
                autocomplete = result.optString("autocomplete", ""),
                ariaLabel = result.optString("ariaLabel", ""),
                type = result.optString("type", ""),
                lockedKind = result.optString("sensitiveKind", "")
                    .takeIf { it.isNotBlank() && it != "null" },
                selector = selector,
            ),
        )
    }

    override suspend fun focusedField(): FieldIdentity? {
        val js = JsAssets.fill(
            "js/focused-field.js",
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        )
        val result = org.json.JSONObject(unquoteJsResult(evaluateJs(js, 3_000)))
        if (result.optBoolean("none", false)) return null
        if (result.optBoolean("unknown", false)) {
            return FieldIdentity(type = "unknown")
        }
        return FieldIdentity(
            label = result.optString("label", ""),
            placeholder = result.optString("placeholder", ""),
            name = result.optString("fieldName", ""),
            id = result.optString("fieldId", ""),
            autocomplete = result.optString("autocomplete", ""),
            ariaLabel = result.optString("ariaLabel", ""),
            type = result.optString("type", ""),
            lockedKind = result.optString("sensitiveKind", "")
                .takeIf { it.isNotBlank() && it != "null" },
        )
    }

    private fun noViewportSizeError() = IllegalStateException(
        "The AI tab viewport has no size yet, so the coordinate tap was not sent. " +
            "Click by ref instead; do not ask the user to open or switch tabs.",
    )

    private suspend fun sizedWebViewOrThrow(): WebView {
        ensureViewport()
        return withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            if (wv.width <= 0 || wv.height <= 0) throw noViewportSizeError()
            wv
        }
    }

    override suspend fun fillField(selector: String, value: String): String? {
        beginAgentInput()
        suspend fun directFill(): String? {
            val direct = unquoteJsResult(evaluateJs(fillDirectJs(selector, value)))
            return when {
                direct.startsWith("{") -> runCatching {
                    org.json.JSONObject(direct).optString("v")
                }.getOrNull()
                direct == "disabled" ->
                    throw IllegalStateException("That field is disabled, so it cannot be filled.")
                direct == "not-found" ->
                    throw IllegalStateException("Field not found on the page.")
                else -> throw IllegalStateException(
                    "Could not fill the field on the page (${direct.removePrefix("error:")}).",
                )
            }
        }
        val measured = runCatching {
            org.json.JSONObject(
                unquoteJsResult(evaluateJs(fillMeasureJs(selector, scroll = true))),
            )
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            throw IllegalStateException(
                "Could not measure that field on the page, so it was not " +
                    "tapped or filled (${e.message ?: e.javaClass.simpleName}).",
            )
        }
        when (measured.optString("state")) {
            "direct" -> return directFill()
            "disabled" ->
                throw IllegalStateException("That field is disabled, so it cannot be filled.")
            "locked" ->
                throw IllegalStateException("That field is locked, so it cannot be filled.")
            "not-found" ->
                throw IllegalStateException("Field not found on the page.")
            "ok" -> Unit
            else -> throw IllegalStateException(
                "Could not fill the field on the page " +
                    "(${measured.optString("error").ifBlank { "measure failed" }}).",
            )
        }
        delay(60)
        tapTextFieldHuman(selector)
        delay(80)
        beginAgentInput()
        val prepared = unquoteJsResult(evaluateJs(fillPrepareJs(selector)))
        if (prepared == "direct") return directFill()
        when {
            prepared == "disabled" ->
                throw IllegalStateException("That field is disabled, so it cannot be filled.")
            prepared == "not-found" ->
                throw IllegalStateException("Field not found on the page.")
            prepared.startsWith("error:") ->
                throw IllegalStateException(
                    "Could not fill the field on the page (${prepared.removePrefix("error:")}).",
                )
        }
        val steps = TypingPlanner.plan(
            value,
            gapSpeedMultiplier = autoTypingGapSpeedMultiplier,
            hesitationSpeedMultiplier = autoTypingHesitationSpeedMultiplier,
            simulationEnabled = typingSimulationEnabled,
        )
        for (step in steps) {
            beginAgentInput()
            if (step.delayBeforeMs > 0) delay(step.delayBeforeMs)
            val js = when (step.action) {
                TypingAction.INSERT -> fillCharJs(selector, step.text)
                TypingAction.REPLACE_LAST ->
                    fillReplaceJs(selector, step.replaces, step.text)
                TypingAction.PASTE -> fillPasteJs(selector, step.text)
            }
            val r = unquoteJsResult(evaluateJs(js))
            if (r == "not-found") {
                throw IllegalStateException(
                    "The field left the page while typing, so the text was not finished. " +
                        "Re-read the page to get fresh references.",
                )
            }
            if (r.startsWith("error:")) {
                throw IllegalStateException(
                    "Could not type into the field on the page (${r.removePrefix("error:")}).",
                )
            }
        }
        beginAgentInput()
        val done = unquoteJsResult(evaluateJs(fillFinishJs(selector)))
        return when {
            done.startsWith("{") -> runCatching {
                org.json.JSONObject(done).optString("v")
            }.getOrNull()
            done == "not-found" -> throw IllegalStateException("Field not found on the page.")
            else -> null
        }
    }

    private suspend fun tapTextFieldHuman(selector: String) {
        beginAgentInput()
        val view = try {
            sizedWebViewOrThrow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "The AI tab viewport has no size yet, so the text " +
                    "field could not be tapped before typing. Open " +
                    "the browser tab once, then try again.",
                e,
            )
        }
        repeat(3) { attempt ->
            val measured = runCatching {
                org.json.JSONObject(
                    unquoteJsResult(
                        evaluateJs(fillMeasureJs(selector, scroll = false)),
                    ),
                )
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                throw IllegalStateException(
                    "Could not measure that text field, so it was not " +
                        "tapped before typing " +
                        "(${e.message ?: e.javaClass.simpleName}).",
                )
            }
            when (measured.optString("state")) {
                "ok" -> Unit
                "disabled" -> throw IllegalStateException(
                    "That field is disabled, so it cannot be filled.",
                )
                "not-found" ->
                    throw IllegalStateException("Field not found on the page.")
                else -> throw IllegalStateException(
                    "That field is no longer a text field, so it was " +
                        "not tapped before typing. Re-read the page " +
                        "for fresh references.",
                )
            }
            val rect = CssRect(
                measured.optDouble("x", 0.0), measured.optDouble("y", 0.0),
                measured.optDouble("w", 0.0), measured.optDouble("h", 0.0),
            )
            val vox = measured.optDouble("vox", 0.0)
            val voy = measured.optDouble("voy", 0.0)
            val vw = measured.optDouble("vw", 0.0)
            val vh = measured.optDouble("vh", 0.0)
            val point = TextFieldTapSpec.randomSafePoint(
                rect, vox, voy, vw, vh, kotlin.random.Random,
            ) ?: throw IllegalStateException(
                "That text field is not visible in the viewport, so " +
                    "it could not be tapped before typing. Scroll " +
                    "it into view, then try again.",
            )
            val hit = unquoteJsResult(
                evaluateJs(fillHitJs(selector, point.x, point.y)),
            )
            if (hit != "hit") {
                if (attempt == 2) {
                    throw IllegalStateException(
                        "Something on the page covers that text field, " +
                            "so a tap cannot land on it and the text " +
                            "was not typed. Dismiss what covers it, " +
                            "then try again.",
                    )
                }
                return@repeat
            }
            val fx = (point.x - vox) / vw
            val fy = (point.y - voy) / vh
            agentTouchActive = true
            try {
                withContext(Dispatchers.Main) {
                    if (view.width <= 0 || view.height <= 0) {
                        throw IllegalStateException(
                            "The AI tab viewport has no size yet, so " +
                                "the text field could not be tapped " +
                                "before typing.",
                        )
                    }
                    val px = (fx * view.width).toFloat()
                        .coerceIn(0f, (view.width - 1).toFloat())
                    val py = (fy * view.height).toFloat()
                        .coerceIn(0f, (view.height - 1).toFloat())
                    val sample = FingerTouchSpec.sample(
                        kotlin.random.Random,
                        view.resources.displayMetrics.density.toDouble(),
                    )
                    val downTime = SystemClock.uptimeMillis()
                    val downAccepted = dispatchFingerTouch(
                        view, MotionEvent.ACTION_DOWN, downTime,
                        downTime, px, py, sample.contactPx,
                    )
                    if (downAccepted) {
                        onAgentTap?.invoke(
                            (fx * 1000).toInt().coerceIn(0, 1000),
                            (fy * 1000).toInt().coerceIn(0, 1000),
                        )
                    }
                    delay(sample.holdMs)
                    dispatchFingerTouch(
                        view, MotionEvent.ACTION_UP, downTime,
                        SystemClock.uptimeMillis(), px, py,
                        sample.contactPx,
                    )
                    if (!downAccepted) {
                        throw IllegalStateException(
                            "The WebView did not accept the finger " +
                                "touch on that text field, so the " +
                                "text was not typed.",
                        )
                    }
                }
            } finally {
                agentTouchActive = false
            }
            return
        }
    }

    private fun fillMeasureJs(selector: String, scroll: Boolean): String =
        JsAssets.fill(
            "js/fill-measure.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            "scrollChunk" to if (scroll) {
                JsAssets.load("js/fill-measure-scroll.js")
            } else {
                ""
            },
        )

    private fun fillHitJs(selector: String, x: Double, y: Double): String =
        JsAssets.fill(
            "js/fill-hit.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "x" to (x).toString(),
            "y" to (y).toString(),
        )

    private fun fillPrepareJs(selector: String): String =
        JsAssets.fill(
            "js/fill-prepare.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        )

    private fun fillDirectJs(selector: String, value: String): String =
        JsAssets.fill(
            "js/fill-direct.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            "value" to (jsString(value)).toString(),
        )

    private fun fillCharJs(selector: String, ch: String): String =
        JsAssets.fill(
            "js/fill-char.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "ch" to (jsString(ch)).toString(),
        )

    private fun fillReplaceJs(selector: String, base: String, final: String): String =
        JsAssets.fill(
            "js/fill-replace.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "base" to (jsString(base)).toString(),
            "final" to (jsString(final)).toString(),
        )

    private fun fillPasteJs(selector: String, text: String): String =
        JsAssets.fill(
            "js/fill-paste.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "text" to (jsString(text)).toString(),
        )

    private fun fillFinishJs(selector: String): String =
        JsAssets.fill(
            "js/fill-finish.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        )

    override suspend fun fillSavedLoginField(selector: String, value: String) {
        val result = unquoteJsResult(
            evaluateJs(fillSavedLoginJs(selector, value)),
        )
        when (result) {
            "ok" -> Unit
            "not-found" -> throw IllegalStateException(
                "Field not found on the page.",
            )
            "disabled" -> throw IllegalStateException(
                "That field is disabled, so it cannot be filled.",
            )
            else -> throw IllegalStateException(
                "Could not fill the field on the page.",
            )
        }
    }

    private fun fillSavedLoginJs(selector: String, value: String): String =
        JsAssets.fill(
            "js/fill-saved-login.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "value" to (jsString(value)).toString(),
        )

    override suspend fun selectOptions(selector: String, values: List<String>) {
        beginAgentInput()
        val valuesJson = values.joinToString(",", "[", "]") { jsString(it) }
        val result = evaluateJs(
            JsAssets.fill(
                "js/select-options.js",
                "resolveJs" to (RESOLVE_JS).toString(),
                "selector" to (jsString(selector)).toString(),
                "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
                "valuesJson" to (valuesJson).toString(),
            ),
        )
        val r = unquoteJsResult(result)
        when {
            r == "ok" -> Unit
            r == "locked" -> throw IllegalStateException("That field is locked, so it cannot be changed.")
            r == "disabled" -> throw IllegalStateException("That dropdown is disabled, so it cannot be changed.")
            r.startsWith("invalid:") -> {
                val parts = r.removePrefix("invalid:").split("|", limit = 2)
                throw IllegalStateException(
                    "Option \"${parts[0]}\" is not in this dropdown. " +
                        "Valid options: ${parts.getOrElse(1) { "" }}.",
                )
            }
            else -> throw IllegalStateException("Dropdown not found on the page.")
        }
    }

    override suspend fun scroll(direction: String, amount: Int): ScrollPosition {
        beginAgentInput()
        val dir = direction.lowercase()
        val vertical = dir == "up" || dir == "down"
        val sign = if (dir == "down" || dir == "right") 1 else -1
        var position = readScrollPosition()
        val viewportCss = if (vertical) position.viewportHeight else position.viewportWidth
        val requested = (if (amount > 0) amount else viewportCss).toDouble()
        if (requested <= 0) return position
        val start = if (vertical) position.scrollY else position.scrollX
        val maxScroll = if (vertical) position.maxScrollY else position.maxScrollX
        val remaining = if (sign > 0) (maxScroll - start).toDouble() else start.toDouble()
        val target = requested.coerceAtMost(remaining.coerceAtLeast(0.0))
        if (target <= 0) return position
        val random = kotlin.random.Random
        val density = context.resources.displayMetrics.density.toDouble()
        var attempt = 0
        while (true) {
            val plan = MotionSimulation.planScroll(target, random, density)
            val crossShift = listOf(0.0, -0.18, 0.18)[attempt % 3]
            for (stroke in plan.strokes) {
                scrollStroke(
                    dir,
                    stroke.fingerCss,
                    stroke.profile,
                    (stroke.crossFraction + crossShift).coerceIn(0.12, 0.88),
                    viewportCss.toDouble(),
                )
                if (stroke.gapAfterMs > 0) delay(stroke.gapAfterMs)
            }
            position = awaitScrollSettle(vertical)
            val travelled = ((if (vertical) position.scrollY else position.scrollX) - start) * sign
            if (travelled > 1) return position
            attempt++
            if (attempt >= MotionSimulation.MAX_SCROLL_TOUCH_POINTS) {
                throw IllegalStateException(
                    "The page did not scroll: an inner frame at every tried point " +
                        "absorbed the movement, so the main page stayed at " +
                        "x=${position.scrollX}, y=${position.scrollY}. " +
                        "Try web_drag on a visible part of the page, or read the page as it is.",
                )
            }
        }
    }

    override suspend fun scrollToY(targetY: Int): ScrollPosition {
        val position = readScrollPosition()
        val target = targetY.coerceIn(0, position.maxScrollY)
        val delta = target - position.scrollY
        if (delta == 0) return position
        return scroll(if (delta > 0) "down" else "up", kotlin.math.abs(delta))
    }

    private suspend fun awaitScrollSettle(vertical: Boolean): ScrollPosition {
        var pos = readScrollPosition()
        val deadline = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < deadline) {
            delay(150)
            val next = readScrollPosition()
            val a = if (vertical) pos.scrollY else pos.scrollX
            val b = if (vertical) next.scrollY else next.scrollX
            pos = next
            if (a == b) break
        }
        return pos
    }

    private suspend fun readScrollPosition(): ScrollPosition {
        val json = org.json.JSONObject(
            unquoteJsResult(evaluateJs(SCROLL_POSITION_JS, 2_000)),
        )
        return ScrollPosition(
            scrollX = json.optInt("x", 0),
            scrollY = json.optInt("y", 0),
            viewportWidth = json.optInt("vw", 0),
            viewportHeight = json.optInt("vh", 0),
            documentWidth = json.optInt("dw", 0),
            documentHeight = json.optInt("dh", 0),
        )
    }

    private suspend fun scrollStroke(
        dir: String,
        distanceCss: Double,
        profile: MotionSimulation.Profile,
        crossFraction: Double,
        viewportCss: Double,
    ) {
        val view = sizedWebViewOrThrow()
        val vertical = dir == "up" || dir == "down"
        val viewportCss = viewportCss.coerceAtLeast(1.0)
        val viewSize = if (vertical) view.height else view.width
        val cssToView = viewSize / viewportCss
        val strokeCss = distanceCss.coerceAtMost(viewportCss * 0.85)
        val travelPx = (strokeCss * cssToView).toFloat()
        val crossPx = ((if (vertical) view.width else view.height) * crossFraction).toFloat()
        val centre = viewSize / 2f
        val touchSign = if (dir == "down" || dir == "right") -1f else 1f
        val startAlong = (centre - touchSign * travelPx / 2f)
            .coerceIn(viewSize * 0.06f, viewSize * 0.94f)
        val endAlong = (startAlong + touchSign * travelPx)
            .coerceIn(viewSize * 0.04f, viewSize * 0.96f)
        val sx = if (vertical) crossPx else startAlong
        val sy = if (vertical) startAlong else crossPx
        val ex = if (vertical) crossPx else endAlong
        val ey = if (vertical) endAlong else crossPx
        dispatchMotionPath(view, sx, sy, ex, ey, profile)
    }

    private suspend fun dispatchMotionPath(
        view: WebView,
        sx: Float, sy: Float, ex: Float, ey: Float,
        profile: MotionSimulation.Profile,
    ) {
        beginAgentInput()
        agentTouchActive = true
        try {
            withContext(Dispatchers.Main) {
                if (view.width <= 0 || view.height <= 0) throw noViewportSizeError()
                val downTime = SystemClock.uptimeMillis()
                if (!dispatchFingerTouch(view, MotionEvent.ACTION_DOWN, downTime, downTime, sx, sy, profile.contactPx)) {
                    throw IllegalStateException(
                        "The WebView did not accept the touch, so the movement was not performed.",
                    )
                }
                onAgentTap?.invoke(
                    (sx / view.width.coerceAtLeast(1) * 1000).toInt(),
                    (sy / view.height.coerceAtLeast(1) * 1000).toInt(),
                )
                if (profile.holdBeforeMs > 0) delay(profile.holdBeforeMs)
                val steps = (profile.durationMs / 16).toInt().coerceIn(4, 120)
                val dx = ex - sx; val dy = ey - sy
                val length = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
                val perpX = -dy / length; val perpY = dx / length
                val jitterRandom = kotlin.random.Random
                var lastP = 0.0
                for (i in 1..steps) {
                    val stepDelay = (profile.durationMs.toDouble() / steps *
                        jitterRandom.nextDouble(0.65, 1.35)).toLong().coerceAtLeast(1)
                    delay(stepDelay)
                    val rawP = profile.progress(i.toDouble() / steps)
                    val p = if (i == steps) 1.0 else
                        (rawP + jitterRandom.nextDouble(-0.012, 0.012))
                            .coerceIn(minOf(lastP + 0.001, 0.999), 0.999)
                    lastP = p
                    val curve = profile.curveOffset(p).toFloat() +
                        if (i == steps) 0f else
                            jitterRandom.nextDouble(
                                -profile.jitterPx.toDouble(), profile.jitterPx.toDouble(),
                            ).toFloat()
                    val alongJitter = if (i == steps) 0f else
                        jitterRandom.nextDouble(
                            -profile.jitterPx.toDouble(), profile.jitterPx.toDouble(),
                        ).toFloat()
                    val x = if (i == steps) ex else
                        sx + dx * p.toFloat() + perpX * curve + (dx / length) * alongJitter
                    val y = if (i == steps) ey else
                        sy + dy * p.toFloat() + perpY * curve + (dy / length) * alongJitter
                    dispatchFingerTouch(
                        view, MotionEvent.ACTION_MOVE, downTime,
                        SystemClock.uptimeMillis(), x, y,
                        (profile.contactPx + jitterRandom.nextDouble(-1.5, 1.5).toFloat())
                            .coerceAtLeast(1f),
                    )
                    onAgentTap?.invoke(
                        (x / view.width.coerceAtLeast(1) * 1000).toInt(),
                        (y / view.height.coerceAtLeast(1) * 1000).toInt(),
                    )
                }
                if (profile.settleHoldMs > 0) delay(profile.settleHoldMs)
                dispatchFingerTouch(
                    view, MotionEvent.ACTION_UP, downTime,
                    SystemClock.uptimeMillis(), ex, ey, profile.contactPx,
                )
            }
        } finally {
            agentTouchActive = false
        }
    }

    override suspend fun pressKeys(keys: String) {
        beginAgentInput()
        if (!KeyGate.isEscape(keys)) {
            val focused = runCatching { focusedField() }.getOrNull()
            if (focused?.isLocked == true) {
                throw IllegalStateException(
                    "That field is locked (password, one-time code, " +
                        "payment or identity), so keys were not sent. " +
                        "Ask the user to type it.",
                )
            }
        }
        if (keys.trim().equals("enter", ignoreCase = true)) {
            val result = runCatching {
                unquoteJsResult(evaluateJs(ENTER_SEND_JS))
            }.getOrNull()
            when (result) {
                "submitted", "clicked-send", "sent-by-enter" -> return
                "no-focus" -> throw IllegalStateException(
                    "Enter did not send anything: no text field is focused. " +
                        "Click or fill the message box first, then press Enter.",
                )
                "no-send" -> throw IllegalStateException(
                    "Enter did not send: this field has no form and no enabled " +
                        "Send button was found, so the text was left unchanged " +
                        "(Enter here would only add a new line). Click the " +
                        "page's Send button instead.",
                )
            }
        }
        val code = REAL_KEYS[keys.trim().lowercase()]
        if (code != null) {
            withContext(Dispatchers.Main) {
                val wv = getOrCreate()
                wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            return
        }
        evaluateJs(
            JsAssets.fill(
                "js/press-keys.js",
                "keys" to (jsString(keys)).toString(),
            ),
        )
    }

    override suspend fun goBack(): Boolean {
        val can = withContext(Dispatchers.Main) { getOrCreate().canGoBack() }
        if (!can) return false
        val deferred = CompletableDeferred<LoadResult>()
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            getOrCreate().goBack()
        }
        awaitLoad(deferred, currentUrl())
        return true
    }

    override suspend fun goForward(): Boolean {
        val can = withContext(Dispatchers.Main) { getOrCreate().canGoForward() }
        if (!can) return false
        val deferred = CompletableDeferred<LoadResult>()
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            getOrCreate().goForward()
        }
        awaitLoad(deferred, currentUrl())
        return true
    }

    override suspend fun canGoBack(): Boolean = withContext(Dispatchers.Main) { getOrCreate().canGoBack() }
    override suspend fun canGoForward(): Boolean = withContext(Dispatchers.Main) { getOrCreate().canGoForward() }

    override suspend fun screenshot(): ByteArray? =
        runCatching { screenshotChecked().bytes }.getOrNull()

    private suspend fun screenshotMetrics(): org.json.JSONObject = try {
        org.json.JSONObject(unquoteJsResult(evaluateJs(SCREENSHOT_METRICS_JS, 2_000)))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException(
            "Could not check the page for sensitive fields, so no screenshot was taken (${e.message ?: e.javaClass.simpleName}).",
        )
    }

    private suspend fun transitionUnstableReason(): String? =
        withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            var minAlpha = wv.alpha
            var translated = wv.translationX != 0f || wv.translationY != 0f
            var layoutRequested = wv.isLayoutRequested
            var parent = wv.parent as? View
            while (parent != null) {
                if (parent.alpha < minAlpha) minAlpha = parent.alpha
                if (parent.translationX != 0f || parent.translationY != 0f) {
                    translated = true
                }
                if (parent.isLayoutRequested) layoutRequested = true
                parent = parent.parent as? View
            }
            val now = System.currentTimeMillis()
            ScreenshotTransitionReadiness.unstableReason(
                phase = BrowserScreenTransition.phase,
                phaseAgeMs = BrowserScreenTransition.phaseAgeMs(now),
                minChainAlpha = minAlpha,
                chainTranslated = translated,
                layoutRequested = layoutRequested,
                attached = wv.isAttachedToWindow,
                shown = wv.isShown && wv.windowVisibility == View.VISIBLE,
                attachAgeMs = if (lastAttachAtMs == 0L) {
                    Long.MAX_VALUE
                } else {
                    now - lastAttachAtMs
                },
            )
        }

    private suspend fun refuseCompressedViewport() {
        val imeBottom = withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            val insets = ViewCompat.getRootWindowInsets(wv)
            val ime = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
            val visible = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (visible) ime else 0
        }
        val displayHeight = context.resources.displayMetrics.heightPixels.coerceAtLeast(1)
        if (imeBottom > displayHeight * 0.15) {
            throw IllegalStateException(
                "Screenshot stopped: the keyboard is open and compresses the page " +
                    "viewport, so a capture would not show the real screen. Stop and " +
                    "ask the user: if they are typing, they should wait until the " +
                    "screenshot is done, then continue typing. Retry only after the " +
                    "user confirms the keyboard is closed.",
            )
        }
    }

    override suspend fun screenshotChecked(allowRedraw: Boolean, drawGrid: Boolean): DriverScreenshot {
        ensureViewport()
        if (drawGrid) refuseCompressedViewport()
        val started = System.currentTimeMillis()
        var lastCause = "the page had not rendered a complete frame"
        var imageRetakes = 0
        var transitionRetakes = 0
        var transitionPhase = BrowserScreenTransition.phase.label
        val maxAttempts = SCREENSHOT_ATTEMPTS + ScreenshotImageReadiness.MAX_RETAKES +
            ScreenshotTransitionReadiness.MAX_RETAKES
        for (attempt in 1..maxAttempts) {
            awaitVisualFrame()
            val presentation = presentation()
            if (presentation == BrowserPresentation.FULL) {
                transitionPhase = BrowserScreenTransition.phase.label
                val unstable = transitionUnstableReason()
                if (unstable != null) {
                    if (!ScreenshotTransitionReadiness.shouldRetake(
                            unstable, transitionRetakes,
                        )
                    ) {
                        throw IllegalStateException(
                            ScreenshotTransitionReadiness.unstableCause(
                                unstable, transitionRetakes,
                            ),
                        )
                    }
                    transitionRetakes++
                    delay(
                        ScreenshotTransitionReadiness.retakeDelayMs(transitionRetakes),
                    )
                    continue
                }
            }
            val metrics = screenshotMetrics()
            val loadingImages = metrics.optInt("imgLoading", 0)
            if (ScreenshotImageReadiness.shouldRetake(loadingImages, imageRetakes)) {
                imageRetakes++
                delay(ScreenshotImageReadiness.retakeDelayMs(imageRetakes))
                continue
            }
            val (bitmap, captureMethod) = captureViewportBitmap(presentation, allowRedraw)
            try {
                val cause = if (captureMethod == "pixelcopy") null
                else ScreenshotFramePolicy.rejectionCause(frameStats(bitmap))
                if (cause != null) {
                    lastCause = cause
                    if (attempt < maxAttempts) {
                        delay(SCREENSHOT_RETRY_MS * attempt)
                        continue
                    }
                    throw IllegalStateException(
                        "No screenshot after $attempt attempts over " +
                            "${System.currentTimeMillis() - started}ms: $lastCause. " +
                            "The AI tab presentation is ${presentation.label}.",
                    )
                }
                val cssWidth = metrics.optDouble("w", 0.0)
                val cssHeight = metrics.optDouble("h", 0.0)
                val dpr = metrics.optDouble("dpr", 1.0)
                val scale = metrics.optDouble("scale", 1.0)
                val rects = metrics.optJSONArray("rects")
                var masked = 0
                if (rects != null && rects.length() > 0) {
                    val canvas = Canvas(bitmap)
                    val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                    for (i in 0 until rects.length()) {
                        val r = rects.optJSONObject(i) ?: continue
                        val left = cssToViewPx(r.optDouble("x", 0.0), dpr, scale).toFloat()
                        val top = cssToViewPx(r.optDouble("y", 0.0), dpr, scale).toFloat()
                        val right = left + cssToViewPx(r.optDouble("w", 0.0), dpr, scale).toFloat()
                        val bottom = top + cssToViewPx(r.optDouble("h", 0.0), dpr, scale).toFloat()
                        canvas.drawRect(RectF(left, top, right, bottom), paint)
                        masked++
                    }
                }
                if (drawGrid) keepScreenshotOriginal(
                    bitmap, masked, metrics.optInt("uninspectableFrames", 0),
                )
                val shotBitmap = if (drawGrid) {
                    val page = standardiseScreenshot(bitmap)
                    spreadsheetGridImage(page, CellGrid.COLS, CellGrid.ROWS)
                        .also { if (page !== bitmap) page.recycle() }
                } else bitmap
                val out = ByteArrayOutputStream()
                if (!shotBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IllegalStateException("The screenshot image could not be encoded.")
                }
                return DriverScreenshot(
                    bytes = out.toByteArray(),
                    viewportCssWidth = cssWidth.toInt(),
                    viewportCssHeight = cssHeight.toInt(),
                    maskedFieldCount = masked,
                    presentation = presentation,
                    attempts = attempt,
                    waitedMs = System.currentTimeMillis() - started,
                    captureMethod = captureMethod,
                    loadingImageCount = loadingImages,
                    imageRetakes = imageRetakes,
                    horizontalScrollCss = metrics.optInt("scrollX", 0),
                    transitionRetakes = transitionRetakes,
                    transitionPhase = transitionPhase,
                    uninspectableFrameCount =
                        metrics.optInt("uninspectableFrames", 0),
                )
            } finally {
                bitmap.recycle()
            }
        }
        throw IllegalStateException("No trustworthy screenshot: $lastCause.")
    }

    private suspend fun captureViewportBitmap(
        presentation: BrowserPresentation,
        allowRedraw: Boolean,
    ): Pair<Bitmap, String> {
        val wv = withContext(Dispatchers.Main) { getOrCreate() }
        if (wv.width <= 0 || wv.height <= 0) {
            throw IllegalStateException(
                "The page view has no size even after giving it a viewport, so no screenshot could be taken. " +
                    "Next step: navigate to the page or read the page snapshot instead.",
            )
        }
        if (presentation == BrowserPresentation.FULL) {
            repeat(3) { attempt ->
                pixelCopyViewport(wv)?.let { return it to "pixelcopy" }
                if (attempt < 2) delay(150)
            }
            if (!allowRedraw) {
                throw IllegalStateException(
                    "PixelCopy could not capture the visible AI tab after 3 attempts.",
                )
            }
        } else if (!allowRedraw) {
            throw IllegalStateException(
                "The AI tab is ${presentation.label}, so PixelCopy cannot capture it.",
            )
        }
        val bitmap = withContext(Dispatchers.Main) {
            Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888).also { bmp ->
                wv.draw(Canvas(bmp))
            }
        }
        return bitmap to "redraw"
    }

    private suspend fun pixelCopyViewport(wv: WebView): Bitmap? {
        val setup = withContext(Dispatchers.Main) {
            if (virtualHosted) return@withContext null
            if (!wv.isShown || wv.windowVisibility != View.VISIBLE) return@withContext null
            var ctx: Context? = wv.context
            var activity: Activity? = null
            while (ctx != null) {
                if (ctx is Activity) { activity = ctx; break }
                ctx = (ctx as? ContextWrapper)?.baseContext
            }
            val window = activity?.window ?: return@withContext null
            val loc = IntArray(2)
            wv.getLocationInWindow(loc)
            val src = Rect(loc[0], loc[1], loc[0] + wv.width, loc[1] + wv.height)
            Triple(window, src, Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888))
        } ?: return null
        val (window, src, bitmap) = setup
        val result = withTimeoutOrNull(2_000) {
            suspendCancellableCoroutine<Int> { cont ->
                PixelCopy.request(window, src, bitmap, { copyResult ->
                    if (cont.isActive) cont.resume(copyResult)
                }, Handler(Looper.getMainLooper()))
            }
        }
        if (result != PixelCopy.SUCCESS) {
            bitmap.recycle()
            return null
        }
        return bitmap
    }

    private suspend fun awaitVisualFrame() {
        repeat(2) {
            withContext(Dispatchers.Main) {
                val wv = getOrCreate()
                wv.invalidate()
                if (wv.isAttachedToWindow) {
                    withTimeoutOrNull(2_500) {
                        suspendCancellableCoroutine<Unit> { cont ->
                            wv.postVisualStateCallback(
                                System.nanoTime(),
                                object : WebView.VisualStateCallback() {
                                    override fun onComplete(requestId: Long) {
                                        if (cont.isActive) cont.resume(Unit)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        runCatching {
            withTimeoutOrNull(1_500) {
                evaluateJs(
                    JsAssets.load("js/await-visual-frame.js"),
                    1_500,
                )
            }
        }
        delay(150)
    }

    private fun frameStats(bitmap: Bitmap): ScreenshotFrameStats {
        val stepX = (bitmap.width / 48).coerceAtLeast(1)
        val stepY = (bitmap.height / 64).coerceAtLeast(1)
        var total = 0
        var white = 0
        var black = 0
        var transparent = 0
        val colors = HashSet<Int>()
        var blankRows = 0
        var rows = 0
        var y = 0
        while (y < bitmap.height) {
            var rowTotal = 0
            var rowBlank = 0
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                total++
                rowTotal++
                if (colors.size < 512) colors += pixel
                when {
                    Color.alpha(pixel) < 16 -> { transparent++; rowBlank++ }
                    pixel == Color.WHITE -> { white++; rowBlank++ }
                    pixel == Color.BLACK -> { black++; rowBlank++ }
                }
                x += stepX
            }
            rows++
            if (rowTotal > 0 && rowBlank.toDouble() / rowTotal >= 0.98) blankRows++
            y += stepY
        }
        if (total == 0) return ScreenshotFrameStats(1.0, 0.0, 0.0, 0, 1.0)
        return ScreenshotFrameStats(
            whiteRatio = white.toDouble() / total,
            blackRatio = black.toDouble() / total,
            transparentRatio = transparent.toDouble() / total,
            distinctColors = colors.size,
            blankBandRatio = if (rows == 0) 1.0 else blankRows.toDouble() / rows,
        )
    }

    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var virtualPresentation: android.app.Presentation? = null
    private var virtualReader: android.media.ImageReader? = null
    private var virtualPlan: VirtualScreenGeometry.Plan? = null

    @Volatile
    private var virtualHosted: Boolean = false

    override val virtualHostedNow: Boolean
        get() = virtualHosted && virtualPresentation?.isShowing == true

    private var virtualOriginalParent: ViewGroup? = null
    private var virtualOriginalLayoutParams: ViewGroup.LayoutParams? = null
    private var virtualOriginalScaleX: Float = 1f
    private var virtualOriginalScaleY: Float = 1f
    private var virtualOriginalPivotX: Float = 0f
    private var virtualOriginalPivotY: Float = 0f
    private var virtualOriginalAlpha: Float = 1f
    private var virtualOriginalFocusable: Boolean = true
    private var virtualOriginalAccessibility: Int = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO

    override fun releaseVirtualScreen() {
        val run: () -> Unit = run@{

            if (!VirtualScreenReleasePolicy.needed(
                    hosted = virtualHosted,
                    hasPresentation = virtualPresentation != null,
                    hasDisplay = virtualDisplay != null,
                    hasReader = virtualReader != null,
                )
            ) return@run
            virtualHosted = false
            runCatching { virtualPresentation?.dismiss() }
            runCatching { virtualDisplay?.release() }
            runCatching { virtualReader?.close() }
            virtualPresentation = null
            virtualDisplay = null
            virtualReader = null
            virtualPlan = null
            val originalParent = virtualOriginalParent
            val originalLayoutParams = virtualOriginalLayoutParams
            webView?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.scaleX = virtualOriginalScaleX
                wv.scaleY = virtualOriginalScaleY
                wv.pivotX = virtualOriginalPivotX
                wv.pivotY = virtualOriginalPivotY
                wv.alpha = virtualOriginalAlpha
                wv.isFocusable = virtualOriginalFocusable
                wv.importantForAccessibility = virtualOriginalAccessibility
                val originalMargins =
                    originalLayoutParams as? ViewGroup.MarginLayoutParams
                val staleParkedGeometry = !parkedForPlayback &&
                    WebViewFramePolicy.needsFullFrameRestore(
                        width = originalLayoutParams?.width ?: 0,
                        height = originalLayoutParams?.height ?: 0,
                        leftMargin = originalMargins?.leftMargin ?: 0,
                        topMargin = originalMargins?.topMargin ?: 0,
                        rightMargin = originalMargins?.rightMargin ?: 0,
                        bottomMargin = originalMargins?.bottomMargin ?: 0,
                        translationX = 0f,
                        translationY = 0f,
                        matchParent = ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                wv.layoutParams = if (staleParkedGeometry) {
                    android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                } else {
                    originalLayoutParams ?: ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
                if (originalParent != null && originalParent.isAttachedToWindow &&
                    wv.parent == null
                ) {
                    runCatching { originalParent.addView(wv) }
                }
            }
            webView?.let { wv ->
                if (parkedForPlayback && backgroundKeepVisible) {
                    parkForPlayback(wv)
                } else if (parkedForPlayback) {
                    unparkForPlayback()
                }
            }
            virtualOriginalParent = null
            virtualOriginalLayoutParams = null
            virtualOriginalScaleX = 1f
            virtualOriginalScaleY = 1f
            virtualOriginalPivotX = 0f
            virtualOriginalPivotY = 0f
            virtualOriginalAlpha = 1f
            virtualOriginalFocusable = true
            virtualOriginalAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else webView?.post(run)
            ?: Handler(Looper.getMainLooper()).post(run)
    }

    private fun ensureVirtualScreen(wv: WebView): VirtualScreenGeometry.Plan {
        val hostedPlan = virtualPlan
        if (virtualHosted && virtualDisplay != null && hostedPlan != null &&
            virtualPresentation?.isShowing == true
        ) return hostedPlan
        val originalWidth = if (virtualHosted && hostedPlan != null) {
            hostedPlan.originalWidthPx
        } else {
            wv.width
        }
        val originalHeight = if (virtualHosted && hostedPlan != null) {
            hostedPlan.originalHeightPx
        } else {
            wv.height
        }
        val plan = VirtualScreenGeometry.plan(originalWidth, originalHeight)
        releaseVirtualScreen()
        val metrics = context.resources.displayMetrics
        val reader = android.media.ImageReader.newInstance(
            plan.surfaceWidthPx, plan.surfaceHeightPx,
            android.graphics.PixelFormat.RGBA_8888, 2,
        )
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE)
            as android.hardware.display.DisplayManager
        val display = displayManager.createVirtualDisplay(
            "tov-agent-virtual-screen", plan.surfaceWidthPx, plan.surfaceHeightPx,
            metrics.densityDpi,
            reader.surface,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        ) ?: throw IllegalStateException(
            "The virtual screen could not be created on this device, so no screenshot was taken.",
        )
        val presentation = android.app.Presentation(context, display.display)
        virtualOriginalParent = wv.parent as? ViewGroup
        virtualOriginalLayoutParams = wv.layoutParams
        virtualOriginalScaleX = wv.scaleX
        virtualOriginalScaleY = wv.scaleY
        virtualOriginalPivotX = wv.pivotX
        virtualOriginalPivotY = wv.pivotY
        virtualOriginalAlpha = wv.alpha
        virtualOriginalFocusable = wv.isFocusable
        virtualOriginalAccessibility = wv.importantForAccessibility
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.alpha = 1f
        wv.layoutParams = ViewGroup.LayoutParams(plan.originalWidthPx, plan.originalHeightPx)
        wv.pivotX = 0f
        wv.pivotY = 0f
        wv.scaleX = plan.scaleX
        wv.scaleY = plan.scaleY
        val host = android.widget.FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            clipChildren = false
            clipToPadding = false
            addView(wv)
        }
        virtualReader = reader
        virtualDisplay = display
        virtualPresentation = presentation
        virtualPlan = plan
        virtualHosted = true
        presentation.setContentView(host)
        presentation.show()
        presentation.window?.setLayout(plan.surfaceWidthPx, plan.surfaceHeightPx)
        return plan
    }

    override suspend fun screenshotVirtual(): DriverScreenshot = screenshotVirtualDrawn(true)

    private suspend fun screenshotVirtualDrawn(drawGrid: Boolean): DriverScreenshot {
        return VirtualScreenLifecycle.capture(
            release = {
                withContext(Dispatchers.Main) { releaseVirtualScreen() }
            },
        ) { screenshotVirtualOnce(drawGrid) }
    }

    private suspend fun screenshotVirtualOnce(drawGrid: Boolean = true): DriverScreenshot {
        ensureViewport()
        val started = System.currentTimeMillis()
        val wv = withContext(Dispatchers.Main) { getOrCreate() }
        if (!virtualHosted && (wv.width <= 0 || wv.height <= 0)) {
            throw IllegalStateException(
                "The page view has no size even after giving it a viewport, so no screenshot could be taken.",
            )
        }
        val plan = withContext(Dispatchers.Main) { ensureVirtualScreen(wv) }
        var imageRetakes = 0
        while (true) {
            awaitVisualFrame()
            val loading = screenshotMetrics().optInt("imgLoading", 0)
            if (!ScreenshotImageReadiness.shouldRetake(loading, imageRetakes)) break
            imageRetakes++
            delay(ScreenshotImageReadiness.retakeDelayMs(imageRetakes))
        }
        awaitVisualFrame()
        delay(200)
        val bitmap = acquireVirtualFrame(plan.surfaceWidthPx, plan.surfaceHeightPx)
        val frame = bitmap ?: throw IllegalStateException(
            "The virtual screen produced no frame within ${VIRTUAL_FRAME_WAIT_MS}ms " +
                "(waited ${System.currentTimeMillis() - started}ms in total), so no screenshot was taken. " +
                "The page may still be rendering; wait a moment and screenshot again, or read the page snapshot.",
        )
        try {
            val metrics = screenshotMetrics()
            val cssWidth = metrics.optDouble("w", 0.0)
            val cssHeight = metrics.optDouble("h", 0.0)
            val dpr = metrics.optDouble("dpr", 1.0)
            val scale = metrics.optDouble("scale", 1.0)
            if (cssWidth <= 0 || cssHeight <= 0) {
                throw IllegalStateException(
                    "Could not verify the page viewport for sensitive-field masking, so no screenshot was taken.",
                )
            }
            val rects = metrics.optJSONArray("rects")
            var masked = 0
            if (rects != null && rects.length() > 0) {
                val canvas = Canvas(frame)
                val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                val effectiveDpr = dpr * (frame.width.toDouble() / (cssWidth * dpr * scale))
                for (i in 0 until rects.length()) {
                    val r = rects.optJSONObject(i) ?: continue
                    val m = VirtualScreenGeometry.maskRect(
                        r.optDouble("x", 0.0), r.optDouble("y", 0.0),
                        r.optDouble("w", 0.0), r.optDouble("h", 0.0),
                        effectiveDpr, scale,
                    )
                    canvas.drawRect(RectF(m[0], m[1], m[2], m[3]), paint)
                    masked++
                }
            }
            if (drawGrid) keepScreenshotOriginal(
                frame, masked, metrics.optInt("uninspectableFrames", 0),
            )
            val shotFrame = if (drawGrid) {
                val page = standardiseScreenshot(frame)
                spreadsheetGridImage(page, CellGrid.COLS, CellGrid.ROWS)
                    .also { if (page !== frame) page.recycle() }
            } else frame
            val out = ByteArrayOutputStream()
            if (!shotFrame.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IllegalStateException("The screenshot image could not be encoded.")
            }
            return DriverScreenshot(
                bytes = out.toByteArray(),
                viewportCssWidth = cssWidth.toInt(),
                viewportCssHeight = cssHeight.toInt(),
                maskedFieldCount = masked,
                presentation = BrowserPresentation.VIRTUAL_SCREEN,
                attempts = 1,
                waitedMs = System.currentTimeMillis() - started,
                captureMethod = "virtual",
                loadingImageCount = metrics.optInt("imgLoading", 0),
                uninspectableFrameCount =
                    metrics.optInt("uninspectableFrames", 0),
                imageRetakes = imageRetakes,
                horizontalScrollCss = metrics.optInt("scrollX", 0),
            )
        } finally {
            frame.recycle()
        }
    }

    override suspend fun screenshotFullPage(): DriverFullPageScreenshot {
        ensureViewport()
        refuseCompressedViewport()
        beginAgentInput()
        val start = readScrollPosition()
        if (start.viewportHeight <= 0 || start.documentHeight <= 0) {
            throw IllegalStateException(
                "The page size could not be read, so no full-page screenshot was taken. " +
                    "Read the page snapshot instead.",
            )
        }
        val originalY = start.scrollY
        val viewportCss = start.viewportHeight
        var pageHeight = start.documentHeight
        val tiles = mutableListOf<FullPageScreenshot.Tile>()
        val images = mutableListOf<ByteArray>()
        var maskedTotal = 0
        var uninspectableMax = 0
        var captureMethod = ""
        var composite: Bitmap? = null
        var compositeCanvas: Canvas? = null
        fun flushComposite() {
            val bmp = composite ?: return
            val out = ByteArrayOutputStream()
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)) {
                bmp.recycle()
                throw IllegalStateException("A full-page composite image could not be encoded.")
            }
            images += out.toByteArray()
            bmp.recycle()
            composite = null
            compositeCanvas = null
        }
        try {
            if (originalY > 0) scroll("up", originalY)
            var position = awaitScrollSettle(vertical = true)
            pageHeight = maxOf(pageHeight, position.documentHeight)
            val captureLimit = minOf(pageHeight, FullPageScreenshot.MAX_CAPTURE_CSS_PX)
            val step = FullPageScreenshot.stepCss(viewportCss)
            val density = context.resources.displayMetrics.density.toDouble()
            while (tiles.size < 200) {
                val shot = if (presentation() == BrowserPresentation.FULL) {
                    screenshotChecked(allowRedraw = false, drawGrid = false)
                } else {
                    screenshotVirtualDrawn(drawGrid = false)
                }
                if (captureMethod.isEmpty()) captureMethod = shot.captureMethod
                maskedTotal += shot.maskedFieldCount
                uninspectableMax = maxOf(uninspectableMax, shot.uninspectableFrameCount)
                val frame = BitmapFactory.decodeByteArray(shot.bytes, 0, shot.bytes.size)
                    ?: throw IllegalStateException(
                        "A captured page segment could not be decoded, so the full-page " +
                            "screenshot stopped at tile ${tiles.size + 1}.",
                    )
                val yStart = position.scrollY
                val yEnd = minOf(yStart + viewportCss, maxOf(pageHeight, yStart + viewportCss))
                val tile = FullPageScreenshot.Tile(tiles.size + 1, yStart, yEnd)
                tiles += tile
                if (composite == null) {
                    composite = Bitmap.createBitmap(
                        FullPageScreenshot.IMAGE_MAX_PX,
                        FullPageScreenshot.IMAGE_MAX_PX,
                        Bitmap.Config.ARGB_8888,
                    )
                    compositeCanvas = Canvas(composite!!).apply { drawColor(Color.WHITE) }
                }
                val (tileW, tileH) = FullPageScreenshot.tileSizePx(frame.width, frame.height)
                val scaled = Bitmap.createScaledBitmap(frame, tileW, tileH, true)
                frame.recycle()
                val indexInImage = (tile.number - 1) % FullPageScreenshot.TILES_PER_IMAGE
                val cellW = FullPageScreenshot.IMAGE_MAX_PX / FullPageScreenshot.COLUMNS
                val cellH = FullPageScreenshot.IMAGE_MAX_PX / FullPageScreenshot.ROWS
                val left = (indexInImage % FullPageScreenshot.COLUMNS) * cellW +
                    (cellW - tileW) / 2
                val top = (indexInImage / FullPageScreenshot.COLUMNS) * cellH +
                    (cellH - tileH) / 2
                val canvas = compositeCanvas!!
                canvas.drawBitmap(scaled, left.toFloat(), top.toFloat(), null)
                scaled.recycle()
                val label = "#${tile.number} y${tile.yStart}-${tile.yEnd}"
                val textPaint = Paint().apply {
                    color = Color.WHITE
                    textSize = 26f
                    isAntiAlias = true
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                val labelW = textPaint.measureText(label) + 16f
                canvas.drawRect(
                    RectF(left.toFloat(), top.toFloat(), left + labelW, top + 38f),
                    Paint().apply { color = Color.argb(200, 0, 0, 0) },
                )
                canvas.drawText(label, left + 8f, top + 29f, textPaint)
                if (indexInImage == FullPageScreenshot.TILES_PER_IMAGE - 1) {
                    flushComposite()
                }
                if (yEnd >= captureLimit || position.atBottom) break
                val stroke = MotionSimulation.type1Stroke(kotlin.random.Random, density)
                val scaledFinger = stroke.fingerCss * step /
                    MotionSimulation.medianTravelCss(MotionSimulation.ScrollType.TYPE_1)
                scrollStroke(
                    "down", scaledFinger, stroke.profile,
                    stroke.crossFraction, viewportCss.toDouble(),
                )
                delay(stroke.gapAfterMs)
                val next = awaitScrollSettle(vertical = true)
                pageHeight = maxOf(pageHeight, next.documentHeight)
                if (next.scrollY <= yStart + 1) {
                    position = next
                    break
                }
                position = next
            }
            flushComposite()
        } catch (e: Exception) {
            composite?.recycle()
            runCatching { scrollToY(originalY) }
            throw e
        }
        val restored = runCatching { scrollToY(originalY) }.getOrNull()
        return DriverFullPageScreenshot(
            images = images,
            pageHeightCss = pageHeight,
            tiles = tiles.toList(),
            capturedToYCss = tiles.lastOrNull()?.yEnd ?: 0,
            limitReached = FullPageScreenshot.limitReached(pageHeight) &&
                (tiles.lastOrNull()?.yEnd ?: 0) >= FullPageScreenshot.MAX_CAPTURE_CSS_PX,
            originalYCss = originalY,
            finalYCss = restored?.scrollY ?: readScrollPosition().scrollY,
            maskedFieldCount = maskedTotal,
            uninspectableFrameCount = uninspectableMax,
            captureMethod = captureMethod.ifBlank { "unknown" },
        )
    }

    private fun standardiseScreenshot(bitmap: Bitmap): Bitmap {
        if (bitmap.width == ScreenshotSize.WIDTH_PX) return bitmap
        return Bitmap.createScaledBitmap(
            bitmap, ScreenshotSize.WIDTH_PX,
            ScreenshotSize.heightPx(bitmap.width, bitmap.height), true,
        )
    }

    private fun spreadsheetGridImage(
        page: Bitmap,
        cols: Int,
        rows: Int,
        colOffset: Int = 0,
        rowOffset: Int = 0,
    ): Bitmap {
        val gutter = CellGrid.gutterPx(page.width)
        val out = Bitmap.createBitmap(
            page.width + gutter, page.height + gutter, Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(240, 240, 240))
        canvas.drawBitmap(page, gutter.toFloat(), gutter.toFloat(), null)
        val line = Paint().apply {
            color = Color.argb(90, 255, 0, 0)
            strokeWidth = 1f
            style = Paint.Style.STROKE
            isAntiAlias = false
        }
        val cellW = page.width / cols.toFloat()
        val cellH = page.height / rows.toFloat()
        for (i in 0..cols) {
            val x = gutter + i * cellW
            canvas.drawLine(x, gutter.toFloat(), x, (gutter + page.height).toFloat(), line)
        }
        for (j in 0..rows) {
            val y = gutter + j * cellH
            canvas.drawLine(gutter.toFloat(), y, (gutter + page.width).toFloat(), y, line)
        }
        val header = Paint().apply {
            color = Color.rgb(51, 51, 51)
            textSize = CellGrid.headerTextPx(page.width)
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            typeface = runCatching {
                android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }.getOrDefault(android.graphics.Typeface.DEFAULT)
        }
        val fm = header.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        for (i in 0 until cols) {
            canvas.drawText(
                "${'A' + colOffset + i}",
                gutter + (i + 0.5f) * cellW,
                gutter / 2f + baselineOffset,
                header,
            )
        }
        for (j in 0 until rows) {
            canvas.drawText(
                "${rowOffset + j + 1}",
                gutter / 2f,
                gutter + (j + 0.5f) * cellH + baselineOffset,
                header,
            )
        }
        return out
    }

    override suspend fun screenshotZoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
        val src = keptScreenshot ?: throw IllegalStateException(
            "No screenshot is kept to zoom into: no screenshot has been taken yet " +
                "in this session. Call web_screenshot first, then zoom a cell from it.",
        )
        if (src.isRecycled) {
            keptScreenshot = null
            throw IllegalStateException(
                "The kept screenshot is no longer available. Call web_screenshot first, then zoom a cell from it.",
            )
        }
        val x0 = col0 * src.width / CellGrid.COLS
        val x1 = (col1 + 1) * src.width / CellGrid.COLS
        val y0 = row0 * src.height / CellGrid.ROWS
        val y1 = (row1 + 1) * src.height / CellGrid.ROWS
        val crop = Bitmap.createBitmap(src, x0, y0, (x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1))
        try {
            val scale = minOf(
                ScreenshotSize.WIDTH_PX.toFloat() / crop.width.coerceAtLeast(1),
                1568f / crop.height.coerceAtLeast(1),
            )
            val scaled = Bitmap.createScaledBitmap(
                crop,
                (crop.width * scale).toInt().coerceAtLeast(1),
                (crop.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            val zoomed = spreadsheetGridImage(
                scaled,
                cols = col1 - col0 + 1,
                rows = row1 - row0 + 1,
                colOffset = col0,
                rowOffset = row0,
            )
            if (scaled !== crop) scaled.recycle()
            val out = ByteArrayOutputStream()
            if (!zoomed.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IllegalStateException("The zoomed image could not be encoded.")
            }
            return DriverScreenshot(
                bytes = out.toByteArray(),
                viewportCssWidth = 0,
                viewportCssHeight = 0,
                maskedFieldCount = keptMaskedFieldCount,
                captureMethod = "zoom",
                uninspectableFrameCount = keptUninspectableFrameCount,
            )
        } finally {
            crop.recycle()
        }
    }

    override suspend fun dragRelativePoint(fromX: Int, fromY: Int, toX: Int, toY: Int) {
        val view = sizedWebViewOrThrow()
        fun px(x: Int, size: Int) = relativePointToViewPx(x, size.toDouble()).coerceIn(0.0, (size - 1).toDouble()).toFloat()
        dispatchMotionPath(
            view,
            px(fromX, view.width), px(fromY, view.height),
            px(toX, view.width), px(toY, view.height),
            MotionSimulation.dragProfile(kotlin.random.Random, view.resources.displayMetrics.density.toDouble()),
        )
    }

    override suspend fun swipeRelativePoint(x: Int, y: Int, direction: String) {
        val view = sizedWebViewOrThrow()
        fun px(v: Int, size: Int) = relativePointToViewPx(v, size.toDouble()).coerceIn(0.0, (size - 1).toDouble()).toFloat()
        val sx = px(x, view.width); val sy = px(y, view.height)
        val random = kotlin.random.Random
        val vertical = direction == "up" || direction == "down"
        val size = if (vertical) view.height else view.width
        val travel = size * random.nextDouble(0.35, 0.51).toFloat()
        val sign = if (direction == "down" || direction == "right") 1f else -1f
        val ex = if (vertical) sx else (sx + sign * travel).coerceIn(view.width * 0.03f, view.width * 0.97f)
        val ey = if (vertical) (sy + sign * travel).coerceIn(view.height * 0.03f, view.height * 0.97f) else sy
        dispatchMotionPath(view, sx, sy, ex, ey, MotionSimulation.swipeProfile(random, view.resources.displayMetrics.density.toDouble()))
    }

    private suspend fun acquireVirtualFrame(vw: Int, vh: Int): Bitmap? {
        val reader = virtualReader ?: return null
        val deadline = System.currentTimeMillis() + VIRTUAL_FRAME_WAIT_MS
        var lastNudge = 0L
        while (true) {
            val image = runCatching { reader.acquireLatestImage() }.getOrNull()
            if (image != null) {
                try {
                    val plane = image.planes.firstOrNull() ?: return null
                    val buffer = plane.buffer
                    val rowStride = plane.rowStride
                    val pixelStride = plane.pixelStride
                    val rowPadding = rowStride - pixelStride * vw
                    val padded = Bitmap.createBitmap(
                        vw + rowPadding / pixelStride, vh, Bitmap.Config.ARGB_8888,
                    )
                    padded.copyPixelsFromBuffer(buffer)
                    return if (rowPadding == 0) padded
                    else Bitmap.createBitmap(padded, 0, 0, vw, vh).also { padded.recycle() }
                } finally {
                    image.close()
                }
            }
            val now = System.currentTimeMillis()
            if (now >= deadline) return null
            if (now - lastNudge >= 500) {
                lastNudge = now
                withContext(Dispatchers.Main) { webView?.invalidate() }
            }
            delay(80)
        }
    }

    override suspend fun actionProbe(): ActionProbe = try {
        val json = org.json.JSONObject(unquoteJsResult(evaluateJs(ACTION_PROBE_JS, 2_000)))
        ActionProbe(
            mediaPlaying = if (json.isNull("playing")) null else json.optBoolean("playing"),
            mediaState = json.optString("mediaState", "").ifBlank { null },
            mediaMuted = if (json.isNull("muted")) null else json.optBoolean("muted"),
            mediaVolumePercent = if (json.isNull("volume")) null else json.optInt("volume"),
            fullscreen = if (json.isNull("fullscreen")) null else json.optBoolean("fullscreen"),
            focusedLabel = json.optString("focus", "").ifBlank { null },
            chosenFileCount = if (json.isNull("files")) null else json.optInt("files"),
            scrollX = if (json.isNull("scrollX")) null else json.optInt("scrollX"),
            scrollY = if (json.isNull("scrollY")) null else json.optInt("scrollY"),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ActionProbe()
    }

    override fun popupWebView(): WebView? =
        runCatching { getOrCreate() }.getOrNull()

    override suspend fun destroy() {
        pendingRestoredState = null
        discardKeptScreenshot()
        releaseVirtualScreen()
        withContext(Dispatchers.Main) {
            val wv = webView ?: return@withContext
            unparkForPlayback()
            webView = null
            autoRunHandlers.clear()
            autoRunBridgeInstalled = false
            passwordBridgeInstalled = false
            passwordCaptureHandler = null
            passwordCaptureKey = null
            runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
            runCatching { wv.stopLoading(); wv.destroy() }
        }
    }

    override fun downloadCookieHeader(url: String): String? =
        runCatching {
            IncognitoProfiles.cookieManager(profileName)?.getCookie(url)
        }.getOrNull()

    override fun storeDownloadCookies(url: String, setCookies: List<String>) {
        val manager = IncognitoProfiles.cookieManager(profileName) ?: return
        setCookies.forEach { header ->
            runCatching { manager.setCookie(url, header) }
        }
        runCatching { manager.flush() }
    }

    override fun applyRestoredScrollAndForm(state: SavedTabState) {
        pendingRestoredState = state
    }

    override suspend fun saveTabState(includeForm: Boolean): SavedTabState? {
        val wv = webView ?: return null
        val pageUrl = runCatching { currentUrl() }.getOrDefault("")
        if (pageUrl.isBlank() || pageUrl == "about:blank") return null
        var scrollX = 0
        var scrollY = 0
        var formJson: String? = null
        if (pageUrl.startsWith("http://") || pageUrl.startsWith("https://")) {
            val raw = runCatching {
                unquoteJsResult(
                    evaluateJs(
                        if (includeForm) FORM_AND_SCROLL_CAPTURE_JS else SCROLL_CAPTURE_JS,
                        3_000,
                    ),
                )
            }.getOrNull()
            if (webView !== wv) {
                runCatching { destroy() }
                return null
            }
            if (raw != null) {
                val parsed = parseScrollAndForm(raw)
                scrollX = parsed.first
                scrollY = parsed.second
                formJson = TabStateBounds.boundFormJson(parsed.third)
            }
        }
        val stateBytes = withContext(Dispatchers.Main) {
            if (webView !== wv) return@withContext null
            val bundle = Bundle()
            val bounded = runCatching { saveStateBounded(wv, bundle) }
                .getOrDefault(false)
            if (!bounded) {
                val entries = runCatching { wv.copyBackForwardList().size }
                    .getOrDefault(0)
                if (!TabStateBounds.shouldAttemptPlainSave(entries)) {
                    return@withContext null
                }
                runCatching { wv.saveState(bundle) }
            }
            if (bundle.isEmpty) return@withContext null
            TabStateBounds.acceptStateBytes(marshalBundle(bundle))
        }
        return SavedTabState(stateBytes, scrollX, scrollY, formJson, pageUrl)
    }

    override suspend fun restoreTabState(state: SavedTabState): TabRestoreOutcome {
        when (TabStateBounds.restorePlan(state.stateBytes)) {
            TabStateBounds.RestorePlan.LOAD_URL_NO_STATE ->
                return TabRestoreOutcome(false, "no saved history state was kept for this tab")
            TabStateBounds.RestorePlan.LOAD_URL_STATE_TOO_LARGE ->
                return TabRestoreOutcome(
                    false,
                    "the saved history state was larger than " +
                        "${TabStateBounds.MAX_STATE_BYTES / 1024} KB and was dropped",
                )
            TabStateBounds.RestorePlan.RESTORE_STATE -> Unit
        }
        val bundle = unmarshalBundle(state.stateBytes!!)
            ?: return TabRestoreOutcome(
                false,
                "the saved history state could not be read (it was corrupt)",
            )
        val deferred = CompletableDeferred<LoadResult>()
        val restored = withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            pendingRestoredState = state
            pendingLoad.set(deferred)
            wv.settings.mediaPlaybackRequiresUserGesture = false
            val list = runCatching { wv.restoreState(bundle) }.getOrNull()
            if (list == null) {
                pendingLoad.compareAndSet(deferred, null)
                pendingRestoredState = null
            }
            list != null
        }
        if (!restored) {
            return TabRestoreOutcome(
                false,
                "the saved history state held no page to restore",
            )
        }
        val load = awaitLoad(deferred, state.url)
        return TabRestoreOutcome(true, load.error)
    }

    private fun saveStateBounded(wv: WebView, bundle: Bundle): Boolean {
        val feature = WebViewFeature::class.java
            .getField("SAVE_STATE").get(null) as? String ?: return false
        if (!WebViewFeature.isFeatureSupported(feature)) return false
        val method = WebViewCompat::class.java.getMethod(
            "saveState",
            WebView::class.java,
            Bundle::class.java,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        method.invoke(
            null, wv, bundle,
            TabStateBounds.MAX_STATE_BYTES, true,
        )
        return !bundle.isEmpty
    }

    private fun marshalBundle(bundle: Bundle): ByteArray? {
        val parcel = Parcel.obtain()
        return try {
            bundle.writeToParcel(parcel, 0)
            parcel.marshall()
        } catch (e: Exception) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun unmarshalBundle(bytes: ByteArray): Bundle? {
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            Bundle.CREATOR.createFromParcel(parcel)?.apply {
                classLoader = WebView::class.java.classLoader
            }
        } catch (e: Exception) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun tapTargetJs(x: Int, y: Int): String =
        JsAssets.fill(
            "js/tap-target.js",
            "x" to (x).toString(),
            "y" to (y).toString(),
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        ).trimIndent()

    private companion object {
                val ENTER_SEND_JS: String by lazy {
            JsAssets.load("js/enter-send.js")
        }

                val FIND_GATED_MEDIA_JS: String by lazy {
            JsAssets.load("js/find-gated-media.js")
        }

                val SCREENSHOT_METRICS_JS: String by lazy {
            JsAssets.fill(
                "js/screenshot-metrics.js",
                "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("sensitive")).toString(),
            )
        }

                val SCROLL_POSITION_JS: String by lazy {
            JsAssets.load("js/scroll-position.js")
        }

                val ACTION_PROBE_JS: String by lazy {
            JsAssets.load("js/action-probe.js")
        }

                val VIEWPORT_METRICS_JS: String by lazy {
            JsAssets.load("js/viewport-metrics.js")
        }

        val TRANSPARENT_GIF: ByteArray = android.util.Base64.decode(
            "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",
            android.util.Base64.DEFAULT,
        )

                val SCROLL_CAPTURE_JS: String by lazy {
            JsAssets.load("js/scroll-capture.js")
        }

                val FORM_AND_SCROLL_CAPTURE_JS: String by lazy {
            JsAssets.fill(
                "js/form-scroll-capture.js",
                "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            )
        }

        val REAL_KEYS = mapOf(
            "enter" to KeyEvent.KEYCODE_ENTER,
            "tab" to KeyEvent.KEYCODE_TAB,
            "escape" to KeyEvent.KEYCODE_ESCAPE,
            "esc" to KeyEvent.KEYCODE_ESCAPE,
            "backspace" to KeyEvent.KEYCODE_DEL,
            "delete" to KeyEvent.KEYCODE_FORWARD_DEL,
            "arrowup" to KeyEvent.KEYCODE_DPAD_UP,
            "arrowdown" to KeyEvent.KEYCODE_DPAD_DOWN,
            "arrowleft" to KeyEvent.KEYCODE_DPAD_LEFT,
            "arrowright" to KeyEvent.KEYCODE_DPAD_RIGHT,
            " " to KeyEvent.KEYCODE_SPACE,
            "pageup" to KeyEvent.KEYCODE_PAGE_UP,
            "pagedown" to KeyEvent.KEYCODE_PAGE_DOWN,
            "home" to KeyEvent.KEYCODE_MOVE_HOME,
            "end" to KeyEvent.KEYCODE_MOVE_END,
        )
    }
}
