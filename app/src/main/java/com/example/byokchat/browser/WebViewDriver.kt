package com.example.byokchat.browser

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewFeature
import com.example.byokchat.tools.DistilledPage
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class WebViewDriver(
    internal val context: Context,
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

    var convenienceOverflowLayoutFix: Boolean = true

    var convenienceOverflowWatchers: Boolean = true

    var convenienceAutoRunScripts: Boolean = true

    var conveniencePasswordScriptBridge: Boolean = true

    var convenienceMediaPlaybackTracking: Boolean = true

    var convenienceMediaAutoplayControl: Boolean = true

    var convenienceDownloadBridge: Boolean = true

    var convenienceCosmeticScriptBridge: Boolean = true

    var conveniencePrivacyScript: Boolean = true

    var convenienceAutoRunReportBridge: Boolean = true

    internal var pageConvenienceApplied: Pair<WebView, PageConvenienceSettings>? = null

    val passwordCaptureEnabled: Boolean
        get() = conveniencePasswordScriptBridge &&
            (passwordOfferEnabled || passwordAutofillEnabled)

    var mediaAutoplayPolicy: MediaAutoplayPolicy = MediaAutoplayPolicy.MUTED_ONLY
        internal set

    var backgroundKeepVisible: Boolean = false
        internal set

    @Volatile
    var parkedForPlayback: Boolean = false
        internal set

    @Volatile
    internal var previewHosted: Boolean = false

    @Volatile
    internal var previewInteractive: Boolean = false

    internal var onVirtualReleased: (() -> Unit)? = null

    override fun setBackgroundPlaybackKeepVisible(keep: Boolean) =
        setBackgroundPlaybackKeepVisibleImpl(keep)

    var desktopSite: Boolean = false

    var desktopSiteProvider: (String) -> Boolean? = { null }

    internal var lastDesktopReloadUrl: String = ""

    internal var lastDesktopReloadAtMs: Long = 0L

    internal var desktopReloadCount: Int = 0

    var forceEnableZoom: Boolean = true

    var userAgentChoice: UserAgentChoice = UserAgentChoice.DEFAULT

    var textZoom: Int = 100

    var blockThirdPartyCookies: Boolean = false

    var blockPopups: Boolean = true

    var privacyMode: PrivacyMode = PrivacyMode.NORMAL

    var strictWhitelistProvider: () -> Set<String> = { emptySet() }

    internal var gpcHandler: ScriptHandler? = null

    internal var gpcKey: String? = null

    internal var lastUpgradeFromUrl: String = ""

    internal var lastUpgradeAtMs: Long = 0L

    internal var lastInsecureWarnedUrl: String = ""

    var popupAllowlistProvider: () -> Set<String> = { emptySet() }

    var redirectGate: ((url: String) -> Boolean)? = null

    var onRedirectHeld: ((url: String) -> Unit)? = null

    var tabUnderHandler: ((TabUnderAttempt) -> TabUnderResult)? = null

    @Volatile
    internal var lastUserTouchAtMs: Long = 0L

    var onCreatePopupTab: ((userGesture: Boolean, agentGesture: Boolean) -> WebView?)? = null

    var youtubeAdBlock: Boolean = true

    internal var adBlockHandler: ScriptHandler? = null

    internal var adBlockOriginRules: Set<String> = emptySet()

    var adBlockEnabled: Boolean = true

    var adBlockAllowlistProvider: () -> Set<String> = { emptySet() }

    var hideNotices: Boolean = true

    var typingSimulationEnabled: Boolean = true

    var autoTypingGapSpeedMultiplier: Double = 1.0

    var autoTypingHesitationSpeedMultiplier: Double = 1.0

    @Volatile
    internal var agentTouchActive: Boolean = false

    @Volatile
    internal var agentWebSessionTouchLocked: Boolean = false

    override fun setAgentWebSessionTouchLocked(locked: Boolean) =
        setAgentWebSessionTouchLockedImpl(locked)

    @Volatile
    internal var userMediaPauseUrl: String? = null

    internal var userTouchDownX = 0f

    internal var userTouchDownY = 0f

    internal var userTouchDownTime = 0L

    var onAgentTap: ((Int, Int) -> Unit)? = null

    internal val mainHandler = Handler(Looper.getMainLooper())

    internal var cosmeticHandler: ScriptHandler? = null

    internal var mediaSignalHandler: ScriptHandler? = null

    internal var mediaBridgeInstalled: Boolean = false

    internal var cosmeticKey: String? = null

    @Volatile
    internal var currentPageHost: String = ""

    @Volatile
    internal var currentPageUrl: String = ""

    @Volatile
    internal var lastFailedUrl: String = ""

    internal val blockedOnPage = AtomicInteger(0)

    internal var cosmeticBridgeInstalled: Boolean = false

    internal val cosmeticExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tov-cosmetic").apply { isDaemon = true }
    }

    internal val webMessageListenerSupported: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }.getOrDefault(false)
    }

    @Volatile
    internal var pageDownloadHandler:
        ((data: String, reply: (String) -> Unit) -> Unit)? = null

    internal var pageDownloadBridgeInstalled: Boolean = false

    override val pageDownloadBridgeSupported: Boolean
        get() = webMessageListenerSupported

    override fun setPageDownloadHandler(
        handler: ((data: String, reply: (String) -> Unit) -> Unit)?,
    ) =
        setPageDownloadHandlerImpl(handler)

    internal val passwordToken: String =
        java.util.UUID.randomUUID().toString()

    internal var passwordBridgeInstalled: Boolean = false

    internal var passwordCaptureHandler: ScriptHandler? = null

    internal var passwordCaptureKey: String? = null

    @Volatile
    var motionCapture: ((List<RawTouchSample>) -> Unit)? = null

    internal var motionSamples = mutableListOf<RawTouchSample>()

    internal val documentStartSupported: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }.getOrDefault(false)
    }

    var autoRunProvider: () -> List<AutoRunScripts.EarlyRegistration> =
        { emptyList() }

    var onAutoRunReport: ((json: String, originHost: String) -> Unit)? = null

    internal val autoRunHandlers = mutableMapOf<String, ScriptHandler>()

    internal var autoRunBridgeInstalled: Boolean = false

    @Volatile
    var favicon: Bitmap? = null
        internal set

    @Volatile
    var faviconHost: String = ""
        internal set

    internal var webView: WebView? = null

    override val hasLiveWebView: Boolean get() = webView != null

    override val mediaKeepAlive: Boolean
        get() = backgroundKeepVisible || parkedForPlayback

    @Volatile
    internal var pendingRestoredState: SavedTabState? = null

    @Volatile
    internal var keptScreenshot: Bitmap? = null

    @Volatile
    internal var keptMaskedFieldCount: Int = 0

    @Volatile
    internal var keptUninspectableFrameCount: Int = 0

    override fun discardKeptScreenshot() =
        discardKeptScreenshotImpl()

    @Volatile
    internal var lastAttachAtMs: Long = 0L

    internal val pendingLoad = AtomicReference<CompletableDeferred<LoadResult>?>(null)

    internal var defaultUserAgent: String? = null

    override suspend fun ensureViewport() =
        ensureViewportImpl()

    override suspend fun presentation(): BrowserPresentation =
        presentationImpl()

    override fun setMediaAutoplayPolicy(policy: MediaAutoplayPolicy) =
        setMediaAutoplayPolicyImpl(policy)

    internal var mutedAutoplayHandler: ScriptHandler? = null

    internal var mutedAutoplayApplied: Triple<WebView, MediaAutoplayPolicy, Boolean>? = null

    override fun dispatchMediaKey(keyCode: Int) =
        dispatchMediaKeyImpl(keyCode)

    internal var overflowGuardHandler: ScriptHandler? = null

    internal var overflowGuardApplied: Pair<WebView, String>? = null

    internal var viewportScriptHandler: ScriptHandler? = null

    internal var viewportScriptApplied: Triple<WebView, Boolean, Boolean>? = null

    override suspend fun loadUrl(url: String): LoadResult =
        loadUrlImpl(url)

    override suspend fun loadBlank() =
        loadBlankImpl()

    override suspend fun reloadPage(): Boolean =
        reloadPageImpl()

    override suspend fun stopLoading() =
        stopLoadingImpl()

    override suspend fun findInPage(query: String) =
        findInPageImpl(query)

    override suspend fun findNext(forward: Boolean) =
        findNextImpl(forward)

    override suspend fun clearFind() =
        clearFindImpl()

    fun liveUrlTitle(): Pair<String, String>? =
        webView?.let { (it.url ?: "") to (it.title ?: "") }

    override suspend fun currentUrl(): String =
        currentUrlImpl()

    override suspend fun currentTitle(): String =
        currentTitleImpl()

    override suspend fun evaluateJs(script: String, timeoutMs: Long): String =
        evaluateJsImpl(script, timeoutMs)

    override suspend fun scanPage(): DistilledPage =
        scanPageImpl()

    override suspend fun getPageText(): String =
        getPageTextImpl()

    override suspend fun getElementText(selector: String): String =
        getElementTextImpl(selector)

    override suspend fun clickElement(selector: String) =
        clickElementImpl(selector)

    override suspend fun autoPlayGatedMedia(): String? =
        autoPlayGatedMediaImpl()

    override fun noteExplicitUserMediaPause() =
        noteExplicitUserMediaPauseImpl()

    override suspend fun tapRelativePoint(x: Int, y: Int) =
        tapRelativePointImpl(x, y)

    override suspend fun replayMotion(plan: PlannedMotion) =
        replayMotionImpl(plan)

    override suspend fun tapTargetAt(x: Int, y: Int): TapTarget =
        tapTargetAtImpl(x, y)

    override suspend fun probeRefElement(selector: String): RefElementProbe =
        probeRefElementImpl(selector)

    override suspend fun focusedField(): FieldIdentity? =
        focusedFieldImpl()

    override suspend fun fillField(selector: String, value: String): String? =
        fillFieldImpl(selector, value)

    override suspend fun fillSavedLoginField(selector: String, value: String) =
        fillSavedLoginFieldImpl(selector, value)

    override suspend fun selectOptions(selector: String, values: List<String>) =
        selectOptionsImpl(selector, values)

    override suspend fun scroll(direction: String, amount: Int): ScrollPosition =
        scrollImpl(direction, amount)

    override suspend fun scrollToY(targetY: Int): ScrollPosition =
        scrollToYImpl(targetY)

    override suspend fun pressKeys(keys: String) =
        pressKeysImpl(keys)

    override suspend fun goBack(): Boolean =
        goBackImpl()

    override suspend fun goForward(): Boolean =
        goForwardImpl()

    override suspend fun canGoBack(): Boolean =
        canGoBackImpl()

    override suspend fun canGoForward(): Boolean =
        canGoForwardImpl()

    override suspend fun screenshot(): ByteArray? =
        screenshotImpl()

    override suspend fun screenshotChecked(allowRedraw: Boolean, drawGrid: Boolean, maskSensitiveFields: Boolean): DriverScreenshot =
        screenshotCheckedImpl(allowRedraw, drawGrid, maskSensitiveFields)

    internal var virtualDisplay: android.hardware.display.VirtualDisplay? = null

    internal var virtualPresentation: android.app.Presentation? = null

    internal var virtualReader: android.media.ImageReader? = null

    internal var virtualPlan: VirtualScreenGeometry.Plan? = null

    @Volatile
    internal var virtualHosted: Boolean = false

    override val virtualHostedNow: Boolean
        get() = virtualHosted && virtualPresentation?.isShowing == true

    internal var virtualOriginalParent: ViewGroup? = null

    internal var virtualOriginalLayoutParams: ViewGroup.LayoutParams? = null

    internal var virtualOriginalScaleX: Float = 1f

    internal var virtualOriginalScaleY: Float = 1f

    internal var virtualOriginalPivotX: Float = 0f

    internal var virtualOriginalPivotY: Float = 0f

    internal var virtualOriginalAlpha: Float = 1f

    internal var virtualOriginalAccessibility: Int = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO

    override fun releaseVirtualScreen() =
        releaseVirtualScreenImpl()

    override suspend fun screenshotVirtual(maskSensitiveFields: Boolean, drawGrid: Boolean): DriverScreenshot =
        screenshotVirtualImpl(maskSensitiveFields, drawGrid)

    override suspend fun screenshotFullPage(): DriverFullPageScreenshot =
        screenshotFullPageImpl()

    override suspend fun screenshotZoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot =
        screenshotZoomRegionImpl(col0, row0, col1, row1)

    override suspend fun dragRelativePoint(fromX: Int, fromY: Int, toX: Int, toY: Int) =
        dragRelativePointImpl(fromX, fromY, toX, toY)

    override suspend fun swipeRelativePoint(x: Int, y: Int, direction: String) =
        swipeRelativePointImpl(x, y, direction)

    override suspend fun actionProbe(): ActionProbe =
        actionProbeImpl()

    override fun popupWebView(): WebView? =
        popupWebViewImpl()

    override suspend fun destroy() =
        destroyImpl()

    override fun downloadCookieHeader(url: String): String? =
        downloadCookieHeaderImpl(url)

    override fun storeDownloadCookies(url: String, setCookies: List<String>) =
        storeDownloadCookiesImpl(url, setCookies)

    override fun applyRestoredScrollAndForm(state: SavedTabState) =
        applyRestoredScrollAndFormImpl(state)

    override suspend fun saveTabState(includeForm: Boolean): SavedTabState? =
        saveTabStateImpl(includeForm)

    override suspend fun restoreTabState(state: SavedTabState): TabRestoreOutcome =
        restoreTabStateImpl(state)

}

internal val ENTER_SEND_JS: String by lazy {
        JsAssets.load("js/enter-send.js")
    }

internal val FIND_GATED_MEDIA_JS: String by lazy {
        JsAssets.load("js/find-gated-media.js")
    }

internal val SCREENSHOT_METRICS_JS: String by lazy {
        JsAssets.fill(
            "js/screenshot-metrics.js",
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("sensitive")).toString(),
        )
    }

internal val SCROLL_POSITION_JS: String by lazy {
        JsAssets.load("js/scroll-position.js")
    }

internal val ACTION_PROBE_JS: String by lazy {
        JsAssets.load("js/action-probe.js")
    }

internal val VIEWPORT_METRICS_JS: String by lazy {
        JsAssets.load("js/viewport-metrics.js")
    }

internal val TRANSPARENT_GIF: ByteArray = android.util.Base64.decode(
        "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",
        android.util.Base64.DEFAULT,
    )

internal val SCROLL_CAPTURE_JS: String by lazy {
        JsAssets.load("js/scroll-capture.js")
    }

internal val FORM_AND_SCROLL_CAPTURE_JS: String by lazy {
        JsAssets.fill(
            "js/form-scroll-capture.js",
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        )
    }

internal val REAL_KEYS = mapOf(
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
