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
/** Poll cap for one real virtual-screen frame (Duy, 19/12/2026). */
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
    /** Page scroll (CSS px) — visual state the snapshot cannot see. */
    val scrollX: Int? = null,
    val scrollY: Int? = null,
)

data class LoadResult(val url: String, val title: String, val ok: Boolean, val error: String?)

/**
 * One viewport screenshot (C2): PNG bytes of the visible part of the
 * page, the viewport size in CSS pixels, and how many sensitive
 * fields were masked out before the image left the driver.
 */
data class DriverScreenshot(
    val bytes: ByteArray,
    val viewportCssWidth: Int,
    val viewportCssHeight: Int,
    val maskedFieldCount: Int,
    val presentation: BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT,
    val attempts: Int = 1,
    val waitedMs: Long = 0,
    val stateLine: String = "",
    /** pixelcopy | virtual | redraw — never present one as another. */
    val captureMethod: String = "redraw",
    /** Legacy field; agent screenshots carry no snapshot/ref table. */
    val snapshotText: String = "",
    /** Images inside the viewport still loading at capture time. */
    val loadingImageCount: Int = 0,
    /** Bounded waits/retakes spent on loading viewport images. */
    val imageRetakes: Int = 0,
    /** Sideways page scroll at capture time, CSS px (0 = flush left). */
    val horizontalScrollCss: Int = 0,
    /** Bounded waits spent on the Chat <-> Browser transition. */
    val transitionRetakes: Int = 0,
    /** Browser screen phase at capture: settled | entering | ... */
    val transitionPhase: String = "settled",
    /** Visible cross-origin frames whose fields could not be checked. */
    val uninspectableFrameCount: Int = 0,
)

/** Real page events from the WebView — the session's source of truth for tab state. */
sealed interface DriverEvent {
    data class Started(val url: String) : DriverEvent
    data class Finished(val url: String, val title: String) : DriverEvent
    /** SPA route change / history update without a full load. */
    data class HistoryChanged(val url: String) : DriverEvent
    data class TitleChanged(val title: String) : DriverEvent
    data class Progress(val percent: Int) : DriverEvent
    /** [message] is user-facing; [detail] is the technical cause for the audit log only. */
    data class PageError(val url: String, val message: String, val detail: String = "") : DriverEvent
    /** User tapped Search on Tov's error page for [failedUrl]. */
    data class ErrorSearch(val failedUrl: String) : DriverEvent
    data class HttpError(val url: String, val statusCode: Int) : DriverEvent
    data class SslErrorEvent(val url: String, val message: String) : DriverEvent
    data object RenderGone : DriverEvent
    /** A popup / target=_blank wanted to open [url] (empty when unknown yet). */
    data class Popup(
        val url: String,
        val userGesture: Boolean,
        val agentGesture: Boolean = false,
    ) : DriverEvent
    data class PopupBlocked(val url: String) : DriverEvent
    /**
     * A second pop-up from one tap was stopped by the tab-under
     * gate before loading; [url] is the destination captured
     * without loading it (blank when it never navigated), so the
     * notice can still offer Open.
     */
    data class PopupTabUnderBlocked(val url: String) : DriverEvent
    /** Page called window.close() (login popup finishing, B02). */
    data object CloseWindow : DriverEvent
    data class Download(
        val url: String,
        val userAgent: String,
        val contentDisposition: String,
        val mimeType: String,
        val contentLength: Long,
    ) : DriverEvent

    /** tel:/mailto:/geo:/intent: etc. — the app decides, the page never escapes silently. */
    data class ExternalLink(val url: String) : DriverEvent

    /** Strict mode could not upgrade this page; it loaded over HTTP. */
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
    /** Tab that asked; set by the session before publishing. */
    var tabId: String? = null

    /** Incognito tab: allow-once only, never offer Always allow. */
    var incognito: Boolean = false
}

class GeolocationAsk(val origin: String, val answer: (Boolean) -> Unit) {
    var tabId: String? = null

    /** Incognito tab: allow-once only, never offer Always allow. */
    var incognito: Boolean = false
}

/**
 * Safe Browsing stopped a page. Exactly one of [backToSafety]
 * / [proceed] must be called; the session asks the user and
 * defaults to back-to-safety on timeout.
 */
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
    /** Tab that asked; set by the session before publishing. */
    var tabId: String? = null
}

class JsDialogAsk(
    val kind: String, // alert | confirm | prompt | beforeunload
    val message: String,
    val defaultValue: String?,
    val confirm: (String?) -> Unit,
    val cancel: () -> Unit,
    /** Host of the page that opened the dialog, shown in the box. */
    val host: String = "",
) {
    /** Tab that asked; set by the session before publishing. */
    var tabId: String? = null
}

/** Incognito profile support (AndroidX WebKit multi-profile). */
object IncognitoProfiles {
    fun supported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }.getOrDefault(false)

    /** Best-effort delete; false when the platform refuses (e.g. profile still loaded). */
    fun deleteProfile(name: String): Boolean {
        if (!supported()) return false
        return runCatching { ProfileStore.getInstance().deleteProfile(name) }.getOrDefault(false)
    }

    /**
     * The cookie manager of one profile: null name = the normal
     * profile, a name = that incognito session profile. Null
     * when the platform cannot provide it — callers must then
     * send no cookies rather than fall back to another profile.
     */
    /** Clear one profile's cookies and web storage (clear browsing data). */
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

/** Safe Browsing availability on this device's WebView. */
object SafeBrowsingSupport {
    fun supported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)
    }.getOrDefault(false)

    /** Turn Safe Browsing on for [wv] where the platform allows it. */
    fun enable(wv: WebView) {
        if (!supported()) return
        runCatching { WebSettingsCompat.setSafeBrowsingEnabled(wv.settings, true) }
    }

    /** Status line for Privacy settings, saying plainly which case applies. */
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
    /** Runs JS in the page; throws with the cause when the page does
     *  not answer within [timeoutMs] (A04: no unbounded waits). */
    suspend fun evaluateJs(script: String, timeoutMs: Long = 10_000): String

    /**
     * Page-download push bridge (Android's recommended
     * addWebMessageListener): the page posts download blocks,
     * the handler replies with acks. False on WebViews without
     * the bridge; the session then polls as a fallback.
     */
    val pageDownloadBridgeSupported: Boolean get() = false
    fun setPageDownloadHandler(
        handler: ((data: String, reply: (String) -> Unit) -> Unit)?,
    ) {}

    suspend fun scanPage(): DistilledPage

    suspend fun getPageText(): String
    suspend fun getElementText(selector: String): String
    suspend fun clickElement(selector: String)

    /**
     * After an agent navigation: if the page's main media is held
     * by the site's autoplay gate (paused and/or muted at open),
     * tap it to play with sound. Returns a specific-cause note
     * only when gated media could not be started; null when no
     * gated media or it now plays. Never overrides an explicit
     * user pause/mute. Default no-op for test fakes.
     */
    suspend fun autoPlayGatedMedia(): String? = null

    /** User explicitly paused/muted via notification/media keys. */
    fun noteExplicitUserMediaPause() {}
    /** Fill a field; returns the field's final value read back, or null when it cannot be read. */
    suspend fun fillField(selector: String, value: String): String?
    suspend fun fillSavedLoginField(selector: String, value: String) {
        fillField(selector, value)
    }
    suspend fun selectOptions(selector: String, values: List<String>)
    /** Scroll; returns where the page now sits (edges included). */
    suspend fun scroll(direction: String, amount: Int): ScrollPosition

    /**
     * Scroll to an absolute page y (CSS px): the app computes the
     * direction and distance from the current y. Default derives
     * both from a position read for test fakes.
     */
    suspend fun scrollToY(targetY: Int): ScrollPosition {
        throw IllegalStateException("Scrolling to a target y is not available in this browser session.")
    }
    suspend fun pressKeys(keys: String)
    suspend fun goBack(): Boolean
    suspend fun goForward(): Boolean
    suspend fun canGoBack(): Boolean
    suspend fun canGoForward(): Boolean
    suspend fun screenshot(): ByteArray?

    /**
     * C4: a finger touch at a relative viewport point (0..1000
     * across width/height, the screenshot scale), dispatched into
     * the WebView whether the tab is visible or hidden. Defaults
     * keep test fakes compiling.
     */
    suspend fun tapRelativePoint(x: Int, y: Int) {
        throw IllegalStateException("A real tap is not available in this browser session.")
    }

    /** Replay a recorded motion plan as real finger touches. */
    suspend fun replayMotion(plan: PlannedMotion) {
        throw IllegalStateException("Motion replay is not available in this browser session.")
    }

    /** C4: what a tap at the relative point would hit, for the sensitive-action checkpoint. */
    suspend fun tapTargetAt(x: Int, y: Int): TapTarget = TapTarget("", false)

    /**
     * Fresh probe of the element behind [selector] (quick batch
     * cheap check). Null = this driver cannot probe; callers
     * then keep the snapshot entry, as before quick batch.
     */
    suspend fun probeRefElement(selector: String): RefElementProbe? = null

    suspend fun focusedField(): FieldIdentity? = null

    /**
     * C2: viewport screenshot with sensitive fields masked, or a
     * thrown [IllegalStateException] whose message names the real
     * cause. Default wraps [screenshot] for test fakes.
     */
    suspend fun screenshotChecked(allowRedraw: Boolean = true, drawGrid: Boolean = false): DriverScreenshot {
        val bytes = screenshot()
            ?: throw IllegalStateException("The drawn screenshot was blank or incomplete, so no image was sent.")
        return DriverScreenshot(bytes, 0, 0, 0)
    }

    /**
     * Hidden-tab agent screenshot on a half-size virtual screen
     * (VirtualDisplay + Presentation). Replaces the wireframe: the
     * real page renders on a smaller surface, viewport CSS size and
     * 0-1000 coordinates unchanged, sensitive fields masked, fail
     * closed with the specific cause. No wireframe/redraw fallback.
     */
    suspend fun screenshotVirtual(): DriverScreenshot {
        throw IllegalStateException("A virtual screen is not available in this browser session.")
    }

    /**
     * Full-page overview (Duy, 23/12/2026): one pass down the page
     * capturing one screen per numbered tile, composited into
     * images of at most 1568x1568 px. Sensitive fields masked on
     * every tile; the kept viewport screenshot is untouched.
     */
    suspend fun screenshotFullPage(): DriverFullPageScreenshot {
        throw IllegalStateException("A full-page screenshot is not available in this browser session.")
    }

    /** Zoom an area A1:F5 (any rows/cols) from the kept screenshot. */
    suspend fun screenshotZoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
        throw IllegalStateException(
            "No screenshot is kept to zoom into. Call web_screenshot first, then zoom a cell or area from it.",
        )
    }

    /** Drop the kept screenshot (driver destroy only; a new screenshot replaces it). */
    fun discardKeptScreenshot() {}

    /** Finger drag between relative viewport points. */
    suspend fun dragRelativePoint(fromX: Int, fromY: Int, toX: Int, toY: Int) {
        throw IllegalStateException("A real drag is not available in this browser session.")
    }

    /** Swipe from a relative viewport point in a direction (up/down/left/right). */
    suspend fun swipeRelativePoint(x: Int, y: Int, direction: String) {
        throw IllegalStateException("A real swipe is not available in this browser session.")
    }

    /** Release the virtual screen (after capture / reclaim / destroy). */
    fun releaseVirtualScreen() {}

    /** True only while the WebView is hosted in the virtual Presentation. */
    val virtualHostedNow: Boolean get() = false

    /**
     * Safe action-effect probe: media playing state, focused element
     * label (never its value), chosen-file count (never names).
     * Nulls mean "could not observe", never a guessed value.
     */
    suspend fun actionProbe(): ActionProbe = ActionProbe()

    suspend fun destroy()

    /**
     * B02: the real WebView to hand to a popup's WebViewTransport,
     * so window.opener, POST data and the source tab's profile
     * survive. Null for test fakes (popup then falls back to a
     * URL-capture tab).
     */
    fun popupWebView(): WebView? = null

    /**
     * C1: the tab's media autoplay rule — sound allowed (AI-collab
     * tabs, or the Video autoplay setting) or muted-only until a
     * real gesture (the Chrome rule for the user's own tabs).
     * Applied before the next page load; the real driver also
     * applies it to a live WebView at once.
     */
    fun setMediaAutoplayPolicy(policy: MediaAutoplayPolicy) {}

    /**
     * Keyboard state gate (Duy, 22/12/2026): while the agent
     * drives, page focus must never raise the soft keyboard;
     * user driving / Take over releases it. Default no-op.
     */
    fun setAgentDriving(agentDriving: Boolean) {}

    /**
     * Give the page a real viewport size before scanning (12/12/2026):
     * an agent tab driven from chat is not attached to any window, so
     * its WebView measures 0x0 and the scanner sees nothing. The real
     * driver measures/layouts offscreen at display size; an attached
     * WebView keeps its real size. Default no-op for test fakes.
     */
    suspend fun ensureViewport() {}

    /** Real presentation of this tab's view; viewport size alone never implies on-screen. */
    suspend fun presentation(): BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT

    /**
     * Background playback: send a media key (next/previous) to the
     * page. Chromium routes it to the page's own media session, which
     * is how next/previous track works without site-specific code.
     */
    fun dispatchMediaKey(keyCode: Int) {}

    /**
     * Background playback: keep the engine believing its window is
     * visible while media plays with the app in the background.
     * Chromium pauses video when the WebView window goes GONE, and
     * the JS fake-visibility script cannot lie to the engine — only
     * the view layer can (Duy, 12/12/2026). Turned off the moment
     * playback stops so the renderer is not kept awake for nothing.
     */
    fun setBackgroundPlaybackKeepVisible(keep: Boolean) {}

    /** True while this driver holds a live WebView (discard policy). */
    val hasLiveWebView: Boolean get() = true

    /** Media keep-alive armed (playing / parked): never discard. */
    val mediaKeepAlive: Boolean get() = false

    /**
     * Bounded saved state for discarding this tab (history
     * state bytes, scroll, and ordinary form values when
     * [includeForm]). Null when there is no live page to save.
     */
    suspend fun saveTabState(includeForm: Boolean): SavedTabState? = null

    /**
     * Restore saved history state into a fresh WebView. The
     * restored current entry loads like a reload (auto-run
     * fires once for that load, exactly as on reload — restore
     * itself never fires scripts a second time). Failure names
     * the cause; the caller then loads the tab's URL fresh.
     */
    suspend fun restoreTabState(state: SavedTabState): TabRestoreOutcome =
        TabRestoreOutcome(false, "saved tab state is not available in this session")

    /** Reapply scroll/form after a fresh load of the tab's URL. */
    fun applyRestoredScrollAndForm(state: SavedTabState) {}

    /**
     * Cookie header for a download from this tab, from THIS
     * tab's profile. Null = no cookies for that URL (or the
     * profile is unavailable — never another profile's).
     */
    fun downloadCookieHeader(url: String): String? = null

    /** Store a download response's cookies in this tab's profile. */
    fun storeDownloadCookies(url: String, setCookies: List<String>) {}

    // Basic-browser additions; defaults keep test fakes compiling.
    suspend fun reloadPage(): Boolean = false
    suspend fun stopLoading() {}
    suspend fun findInPage(query: String) {}
    suspend fun findNext(forward: Boolean) {}
    suspend fun clearFind() {}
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

/**
 * Parse the scroll/form capture: (scrollX, scrollY, fieldsJson).
 * Anything unreadable yields zeroes and no form — restore then
 * simply loads the page as-is.
 */
internal fun parseScrollAndForm(raw: String): Triple<Int, Int, String?> {
    val obj = runCatching {
        Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
    }.getOrNull() ?: return Triple(0, 0, null)
    fun intOf(key: String): Int =
        (obj[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
    val fields = obj["fields"]?.toString()?.takeIf { it != "[]" }
    return Triple(intOf("x"), intOf("y"), fields)
}

/** JS putting scroll + ordinary form values back after a restore. */
internal fun restoredScrollAndFormJs(state: SavedTabState): String {
    val fields = state.formJson
        ?.takeIf { it.startsWith("[") && it.endsWith("]") } ?: "[]"
    return "(function(){try{" +
        SensitiveFieldClassifier.jsFunction("__tovSensitive") +
        "var items=" + fields + ";" +
        "for(var k=0;k<items.length;k++){var item=items[k];" +
        "var el=null;try{el=document.querySelector(item.s);}catch(e){}" +
        "if(!el||__tovSensitive(el)!==null)continue;" +
        "if('c' in item){el.checked=!!item.c;}" +
        "else if('v' in item){el.value=item.v;}" +
        "el.dispatchEvent(new Event('input',{bubbles:true}));" +
        "el.dispatchEvent(new Event('change',{bubbles:true}));}" +
        "window.scrollTo(" + state.scrollX + "," + state.scrollY + ");" +
        "return 'ok';}catch(e){return 'error';}})()"
}

internal fun unquoteJsResult(result: String?): String {
    if (result.isNullOrBlank()) return "null"
    val trimmed = result.trim()
    if (!trimmed.startsWith("\"")) return trimmed
    return runCatching { Json.decodeFromString<JsonPrimitive>(trimmed).content }.getOrDefault(trimmed)
}

/**
 * Window visibility forwarded to Chromium: while background playback
 * keeps the tab alive, a GONE/INVISIBLE window is reported VISIBLE
 * so the engine does not pause the media. Otherwise the real value.
 */
internal fun windowVisibilityToForward(keepVisible: Boolean, visibility: Int): Int =
    if (keepVisible) View.VISIBLE else visibility

/** Detach is forwarded to the engine only when not keeping playback alive. */
internal fun shouldForwardDetach(keepVisible: Boolean): Boolean = !keepVisible

/**
 * Suppressing the detach callback is not enough for video: removing
 * the WebView from the window still destroys its video surface and
 * Chromium pauses. A playing tab leaving the Browser screen must
 * therefore stay attached to the window, parked invisibly behind
 * Chat, until playback stops or Browser reclaims it.
 */
internal fun shouldParkForPlayback(keepVisible: Boolean, virtualHosted: Boolean): Boolean =
    keepVisible && !virtualHosted

/**
 * Restore a WebView to full current frame: MATCH_PARENT size, no
 * margins, no translation (Duy, 17/12/2026). Parking assigns the
 * exact old size/position as fixed layout params; if the Browser
 * frame changed while parked (keyboard, rotation, another tab),
 * reclaiming with that stale geometry left the page offset and
 * clipped. Called when Browser reclaims the view and when
 * parking ends detached — never while still parked (resizing in
 * the decor would change the CSS viewport behind Chat and hitch
 * playback) and never while virtual-hosted (the presentation
 * owns the geometry then). No-op when already full-frame, so
 * calling it from every recomposition costs nothing.
 */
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

    /**
     * True while an agent-origin action is focusing the page
     * (Duy, 20/12/2026): the soft keyboard must not rise for the
     * agent's click/fill — it reflows the page and then screenshot
     * stops to ask the user. A real user touch clears the gate in
     * the driver's touch listener before this view handles it, so
     * the user's own tap still opens the keyboard.
     */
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

    /**
     * Background playback is active for this tab (media playing +
     * setting on). While true, window-visibility GONE and detach
     * (leaving the browser screen for chat removes the AndroidView)
     * are not forwarded to Chromium, which would pause the video.
     */
    var keepWindowVisible: Boolean = false
        set(value) {
            field = value
            if (value) {
                // Engaging while already in the background (resume
                // from the notification): tell the engine the window
                // is visible again before play() is called.
                if (windowVisibility != View.VISIBLE) {
                    super.onWindowVisibilityChanged(View.VISIBLE)
                }
            } else {
                // Playback stopped: hand the engine the real state
                // now, so the renderer is not kept awake for nothing.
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
            // Android's own selection menu (Copy, Share, Select
            // all, Web search, text-processing apps) is kept as
            // is; Tov only adds Send to AI. It is re-added on
            // prepare too, because adjusting the selection
            // rebuilds the menu and would drop it.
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
        const val SELECTION_TEXT_JS = "(function(){var s=window.getSelection();return s?s.toString():'';})()"
    }
}

/**
 * One tab's WebView. [profileName] null = the normal profile shared by
 * user + AI-collab tabs; a unique name = an incognito session profile
 * with separate cookies/storage (only when the platform supports
 * multi-profile — the session checks before offering incognito).
 */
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

    /** Page console line: level, message, source file, source line. */
    var onConsoleMessage: ((level: String, message: String, source: String, line: Int) -> Unit)? = null

    /** Page media started/stopped (playing=true on play/playing). Arms background playback at once. */
    var onMediaPlaybackSignal: ((playing: Boolean) -> Unit)? = null
    var onPasswordMessage:
        ((json: String, token: String, scheme: String, host: String, port: Int) -> Unit)? =
        null
    var passwordOfferEnabled: Boolean = true
    var passwordAutofillEnabled: Boolean = true
    val passwordCaptureEnabled: Boolean
        get() = passwordOfferEnabled || passwordAutofillEnabled

    /** C1: this tab's autoplay rule; see [mediaAutoplayPolicy]. */
    var mediaAutoplayPolicy: MediaAutoplayPolicy = MediaAutoplayPolicy.MUTED_ONLY
        private set

    /** Background playback keep-visible, applied to the WebView when it exists. */
    var backgroundKeepVisible: Boolean = false
        private set

    /** True while the WebView is parked invisibly in the activity window for playback. */
    @Volatile
    var parkedForPlayback: Boolean = false
        private set

    override fun setBackgroundPlaybackKeepVisible(keep: Boolean) {
        backgroundKeepVisible = keep
        val wv = webView as? TovWebView ?: return
        val apply = {
            wv.keepWindowVisible = keep
            if (keep) {
                // Armed while detached (resume from notification, or
                // an agent tab playing behind Chat): park it in the
                // window before play() so the video surface lives.
                // While Browser shows it, it has a parent and stays.
                if (wv.parent == null) parkForPlayback(wv)
            } else if (parkedForPlayback && !virtualHostedNow) {
                // Playback stopped: hand the view back to detached
                // life so the renderer is not kept awake for nothing.
                // While virtual-hosted, releaseVirtualScreen unparks.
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

    /**
     * Browser is leaving (or the viewed tab changed) while media
     * plays: move the WebView into the activity window behind Chat
     * instead of letting AndroidView detach it. Invisible,
     * unfocusable, hidden from accessibility, at the exact size
     * and position it had in Browser so the CSS viewport does not
     * change on park or reclaim (a resize makes the player hitch
     * one beat, Duy 16/12/2026). Returns false when not playing, so
     * the caller lets the normal detach happen.
     */
    fun parkForPlayback(view: WebView, fromRelease: Boolean = false): Boolean {
        if (view !== webView) return false
        if (!shouldParkForPlayback(backgroundKeepVisible, virtualHostedNow)) return false
        val decor = activityDecorView(view) ?: return false
        // Invariant: parking must never steal a WebView that is
        // visibly attached in the Browser screen. Only the
        // AndroidView release path (leaving Browser / viewed tab
        // changed) may hand over an attached view; every other
        // caller parks a detached or already-parked view. A steal
        // here leaves the page area white with nothing to
        // re-attach it (Duy, 16/12/2026).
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
        // Index 0: behind every app screen, never over Chat.
        decor.addView(view, 0)
        parkedForPlayback = true
        return true
    }


    /**
     * Browser is about to reclaim the parked WebView into its
     * AndroidView: clear the parked state WITHOUT removing it
     * from the window first. Removing it here left it detached
     * until composition attached it — the video surface died in
     * that gap and media hitched pause-then-play on every
     * Chat -> Browser switch (Duy, 16/12/2026). The AndroidView
     * factory removes + re-adds in the same frame instead, and
     * restores full-frame layout there ([restoreWebViewFullFrame])
     * so no stale parked size/margins survive the return; doing
     * it here, still parked in the decor, would resize the CSS
     * viewport behind Chat before the Browser frame is known.
     */
    fun prepareReclaimFromPark() {
        if (!parkedForPlayback) return
        parkedForPlayback = false
        webView?.let { wv ->
            wv.alpha = 1f
            wv.isFocusable = true
            wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    /** Browser reclaims the WebView (or playback stopped): undo parking. */
    fun unparkForPlayback() {
        val wv = webView ?: run { parkedForPlayback = false; return }
        if (!parkedForPlayback) return
        parkedForPlayback = false
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.alpha = 1f
        // Detached now: drop the parked fixed size/margins so the
        // next attach (Browser frame, whatever it is by then)
        // starts full-frame instead of at the old position.
        restoreWebViewFullFrame(wv)
        wv.isFocusable = true
        wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    var desktopSite: Boolean = false
    var forceEnableZoom: Boolean = true
    /** Standing UA identity from settings; Desktop site overrides it. */
    var userAgentChoice: UserAgentChoice = UserAgentChoice.DEFAULT
    var textZoom: Int = 100
    var blockThirdPartyCookies: Boolean = false
    var blockPopups: Boolean = true

    /** Privacy mode from settings; Strict rules apply per site. */
    var privacyMode: PrivacyMode = PrivacyMode.NORMAL

    /** Sites that keep Normal rules while Strict mode is on. */
    var strictWhitelistProvider: () -> Set<String> = { emptySet() }

    private var gpcHandler: ScriptHandler? = null
    private var gpcKey: String? = null

    /** Last HTTP URL upgraded to HTTPS, for the redirect-back guard. */
    private var lastUpgradeFromUrl: String = ""
    private var lastUpgradeAtMs: Long = 0L

    /** Last HTTP page already warned about, so one page warns once. */
    private var lastInsecureWarnedUrl: String = ""

    private fun strictFor(url: String): Boolean = PrivacyPolicy.effectiveStrict(
        privacyMode, AddressInput.hostOf(url), strictWhitelistProvider(),
    )

    /**
     * Per-site Strict rules that live on the WebView itself:
     * third-party cookies off and mixed content blocked on
     * Strict sites; the user's Normal choices elsewhere.
     * Applied at every navigation, because one WebView serves
     * one tab and the current page decides.
     */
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

    /**
     * Reconcile the Global Privacy Control document-start
     * script with the mode and whitelist, and re-apply the
     * per-site cookie/mixed-content rules to the open page.
     * Takes effect from the next load for the script.
     */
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

    /** Clear this tab's Back/forward stack (clear history). */
    fun clearHistory() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            runCatching { wv.clearHistory() }
        } else {
            wv.post { runCatching { wv.clearHistory() } }
        }
    }

    /** Sites the user always allows to open pop-ups (www/bare). */
    var popupAllowlistProvider: () -> Set<String> = { emptySet() }

    /**
     * Redirect gate (chunk 3): asked synchronously for a
     * main-frame GET navigation; true holds the load (the
     * session asks the user, then loads on approval). Platform
     * limit: shouldOverrideUrlLoading is not called for
     * server-side HTTP redirects or POST navigations, so those
     * cannot be held here; the session's after-action site
     * check still asks before the agent uses a new host.
     */
    var redirectGate: ((url: String) -> Boolean)? = null

    /** A navigation [redirectGate] held; the session asks now. */
    var onRedirectHeld: ((url: String) -> Unit)? = null

    /**
     * Tab-under gate: asked synchronously for every pop-up,
     * main/iframe navigation and external link this tab tries.
     * The session owns the per-tab gate, the notice with Open,
     * the external-link queue and the pop-up/redirect log; the
     * driver only stops or lets through what it decides. Null
     * (tests) keeps the old behaviour.
     */
    var tabUnderHandler: ((TabUnderAttempt) -> TabUnderResult)? = null

    /** When the user's own finger last touched this page. */
    @Volatile
    private var lastUserTouchAtMs: Long = 0L

    private fun tabUnderOrigin(hasGesture: Boolean): GestureOrigin = when {
        agentTouchActive -> GestureOrigin.AGENT
        hasGesture -> GestureOrigin.USER
        else -> GestureOrigin.NONE
    }

    private fun tabUnderGestureAtMs(): Long? =
        lastUserTouchAtMs.takeIf { it > 0L && !agentTouchActive }

    /**
     * B02: session creates the popup's real tab (same mode/profile
     * as this tab) and returns its WebView for the transport.
     * Returning null refuses the window.
     */
    var onCreatePopupTab: ((userGesture: Boolean, agentGesture: Boolean) -> WebView?)? = null

    /** Block YouTube ads (document-start script, YouTube origins only). */
    var youtubeAdBlock: Boolean = true

    private var adBlockHandler: ScriptHandler? = null

    /** Block known ad/tracker hosts on every site (network filter). */
    var adBlockEnabled: Boolean = true

    /** Sites where the user turned ad blocking off (bare hosts). */
    var adBlockAllowlistProvider: () -> Set<String> = { emptySet() }

    /** Hide cookie / pop-up notices by rule list (Brave-style). */
    var hideNotices: Boolean = true

    var typingSimulationEnabled: Boolean = true
    var autoTypingGapSpeedMultiplier: Double = 1.0
    var autoTypingHesitationSpeedMultiplier: Double = 1.0

    @Volatile
    private var agentTouchActive: Boolean = false

    /** Keyboard origin gate: agent focus never raises the IME. */
    private val keyboardGate = AgentKeyboardGate()

    private fun beginAgentInput() = keyboardGate.beginAgentAction()

    override fun setAgentDriving(agentDriving: Boolean) {
        keyboardGate.setAgentDriving(agentDriving)
        if (agentDriving) {
            // Also pull down a keyboard that is already up: the
            // gate only stops new input connections, it cannot
            // dismiss an IME the user (or a late focus) raised.
            mainHandler.post {
                runCatching {
                    val wv = webView ?: return@post
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                        as? InputMethodManager
                    imm?.hideSoftInputFromWindow(wv.windowToken, 0)
                }
            }
        }
    }

    /**
     * Page where the user explicitly paused/muted the player
     * themselves (Duy, 16/12/2026): auto-play at page open must
     * never override that. Cleared when the user plays again.
     */
    @Volatile
    private var userMediaPauseUrl: String? = null
    private var userTouchDownX = 0f
    private var userTouchDownY = 0f
    private var userTouchDownTime = 0L

    /** Live indicator hook: relative point of each agent finger tap. */
    var onAgentTap: ((Int, Int) -> Unit)? = null
    /** Delayed main-thread work (keyboard restore, media intent). */
    private val mainHandler = Handler(Looper.getMainLooper())


    /**
     * The user tapped while the agent gate was up and the field may
     * already be focused with no input connection: after the tap
     * lands, if it hit an editable element, restart input and show
     * the keyboard as their own tap normally would.
     */
    private fun restoreKeyboardForUserTap(wv: WebView, event: MotionEvent) {
        if (wv.width <= 0 || wv.height <= 0) return
        val fx = event.x / wv.width
        val fy = event.y / wv.height
        mainHandler.postDelayed({
            runCatching {
                wv.evaluateJavascript(editableHitJs(fx, fy)) { raw ->
                    if (unquoteJsResult(raw ?: "") == "editable") {
                        runCatching {
                            val imm = wv.context.getSystemService(Context.INPUT_METHOD_SERVICE)
                                as? InputMethodManager
                            imm?.restartInput(wv)
                            imm?.showSoftInput(wv, InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                }
            }
        }, 90)
    }

    private fun editableHitJs(fx: Float, fy: Float): String = """
        (function(){
          var vv = window.visualViewport;
          var px = (vv ? vv.offsetLeft : 0) + $fx * (vv ? vv.width : window.innerWidth);
          var py = (vv ? vv.offsetTop : 0) + $fy * (vv ? vv.height : window.innerHeight);
          var el = document.elementFromPoint(px, py);
          while (el) {
            var tag = el.tagName || '';
            if (el.isContentEditable) return 'editable';
            if (tag === 'TEXTAREA') return 'editable';
            if (tag === 'INPUT') {
              var t = (el.type || 'text').toLowerCase();
              if (['text','search','url','email','tel','number','password'].indexOf(t) >= 0)
                return 'editable';
              return 'other';
            }
            el = el.parentElement;
          }
          return 'other';
        })()
    """.trimIndent()


    /**
     * Explicit user media intent: a real user tap (never the
     * agent's finger tap) landing on the player, after which the
     * media is paused/muted, marks this page as user-paused so
     * page-open auto-play never restarts it. A tap after which
     * media plays with sound clears the mark. Other user actions
     * (switching screens/tabs, backgrounding) never touch this.
     */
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
                // Let the tap land and the player react first.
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

    private fun userMediaTouchJs(fx: Float, fy: Float): String = """
        (function(){
          var vv = window.visualViewport;
          var px = (vv ? vv.offsetLeft : 0) + $fx * (vv ? vv.width : window.innerWidth);
          var py = (vv ? vv.offsetTop : 0) + $fy * (vv ? vv.height : window.innerHeight);
          var hit = document.elementFromPoint(px, py);
          if (!hit) return 'none';
          var media = document.querySelectorAll('video,audio');
          for (var i = 0; i < media.length; i++) {
            var el = media[i];
            var scope = el.parentElement || el;
            if (hit === el || el.contains(hit) || scope.contains(hit)) {
              var r = el.getBoundingClientRect();
              if (px < r.x - 8 || px > r.x + r.width + 8 ||
                  py < r.y - 8 || py > r.y + r.height + 8) continue;
              return (!el.paused && !el.muted) ? 'user-playing' : 'user-paused';
            }
          }
          return 'none';
        })()
    """.trimIndent()


    private var cosmeticHandler: ScriptHandler? = null
    private var mediaSignalHandler: ScriptHandler? = null
    private var cosmeticKey: String? = null

    /** Host of the page currently loaded; read by the request filter. */
    @Volatile
    private var currentPageHost: String = ""

    @Volatile
    private var currentPageUrl: String = ""

    /** Last main-frame load failure, for the error page's Retry. */
    @Volatile
    private var lastFailedUrl: String = ""

    /** Requests blocked on the current page (reset on navigation). */
    private val blockedOnPage = AtomicInteger(0)

    fun blockedCountOnPage(): Int = blockedOnPage.get()

    /**
     * Register/remove the cosmetic ad-hiding script to match the
     * setting and the per-site allowlist (baked into the script).
     * Network filtering reads the setting live per request; the
     * cosmetic layer takes effect from the next page load.
     */
    fun applyAdBlock() {
        val wv = webView ?: return
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyAdBlock(wv)
        } else {
            wv.post { applyAdBlock(wv) }
        }
    }

    /** The cosmetic script for the current allowlist. */
    private fun cosmeticScript(): String =
        CosmeticScript.script(adBlockAllowlistProvider())

    private var cosmeticBridgeInstalled: Boolean = false

    /** Bridge work runs off the UI thread; replies post back. */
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

    /**
     * Install the tovDownload bridge once per WebView, before
     * any load (the listener object must exist when the page
     * starts). Main frame only, bounded message size; the
     * session validates the per-download token inside.
     */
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

    /**
     * Cosmetic bridge: the page sends only class/id tokens, only
     * CSS comes back (see [CosmeticScript] and [CosmeticBridge]).
     * Toggles, allowlist and the Cloudflare exemption are re-checked
     * here on every message, against the message's real origin —
     * never against data the page claims.
     */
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
        // The page URL is only trusted when its host is the real
        // origin host; otherwise the origin itself is the page.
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

    /**
     * Fallback for WebViews without the message-listener bridge:
     * inject the site-specific CSS directly once the page loads.
     * No generic class/id matching and no procedural rules there.
     */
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

    /**
     * Media playing/stopped signal bridge: document-start script +
     * web-message listener carrying only an enum word. This is
     * the event source for background playback (no polling);
     * where the platform lacks the bridge it does not arm.
     */
    private fun applyMediaSignal(wv: WebView) {
        if (runCatching {
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
            }.getOrDefault(false)
        ) {
            runCatching {
                WebViewCompat.addWebMessageListener(wv, "tovMedia", setOf("*")) { _, message, _, _, _ ->
                    when (message.data) {
                        "playing" -> onMediaPlaybackSignal?.invoke(true)
                        // stopped/metadata: reconcile this tab only,
                        // never arm keep-visible.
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

    /**
     * Motion recorder (Duy, 17/12/2026 evening): while recording,
     * real user touches are sampled with the same detail the
     * Browser log keeps — path, timing, pressure, contact — and
     * handed to the session on release as one gesture. Agent
     * touches are never recorded. Observation only; the touch
     * still reaches the page, so the user sees what they did.
     */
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
                // A very long gesture: keep the shape, drop density.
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

    /**
     * Blocked-request response, shaped like a connection error —
     * not the old empty 200, which left video players waiting
     * forever for an ad that would never arrive (browser audit
     * 16/12/2026). Images get a 1x1 transparent GIF so the layout
     * slot stays an image; everything else gets a null-body error
     * response, so the page sees the load fail (onerror) and
     * players skip the ad and play the content.
     */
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

    /**
     * Register/remove the YouTube ad-block script to match the
     * setting. Takes effect from the next page load; a page already
     * open keeps whatever it started with. When the platform has
     * no document-start support, [onPageStarted] injects as early
     * as it can instead (later than ideal: the player data may
     * already be read, so only the skip/fast-forward part is sure).
     */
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

    /**
     * Early auto-run registrations for this tab, computed by the
     * session from the script store (empty for incognito tabs).
     * Read live whenever registrations are refreshed, and at page
     * start on WebViews without document-start support.
     */
    var autoRunProvider: () -> List<AutoRunScripts.EarlyRegistration> =
        { emptyList() }

    /**
     * One auto-run outcome report from the page: the raw JSON and
     * the message's real origin host. The session validates the
     * token, scope and fences before anything reaches the audit
     * log — page data is never trusted as-is.
     */
    var onAutoRunReport: ((json: String, originHost: String) -> Unit)? = null

    private val autoRunHandlers = mutableMapOf<String, ScriptHandler>()
    private var autoRunBridgeInstalled: Boolean = false

    /**
     * Reconcile document-start registrations with the provider:
     * scripts the user just enabled, edited, disabled or deleted
     * in Saved scripts take effect from the next page load, and
     * a removed registration never fires again. Takes effect
     * from the next load either way — a page already open keeps
     * the run it started with (the session stops those timers
     * and observers separately when auto-run is switched off).
     */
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

    /**
     * Report bridge: the wrapper posts started/done/error with a
     * token only it knows. Installed once per WebView; where the
     * platform has no message listener, auto-run still runs and
     * only the outcome report is lost.
     */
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

    /** Scroll/form waiting for the restored page's first finish. */
    @Volatile
    private var pendingRestoredState: SavedTabState? = null

    /**
     * First finished load after a restore: put scroll and
     * ordinary form values back. Applied once; form values
     * only on the exact URL they were saved from, then dropped — a
     * later navigation must never inherit stale form values.
     */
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

    /**
     * Kept full-resolution original of the latest AGENT screenshot
     * (sensitive fields already masked, no grid drawn), for zoom
     * crops. Exactly one per session (Duy, 20/12/2026): kept until
     * a new agent screenshot replaces it — across turns, navigation
     * and scroll. None before the first screenshot.
     */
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

    /** Keep a copy of [bitmap] as the zoom source, replacing any old one. */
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

    /** Last window attach; a just-attached view has no stable frame. */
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
        // Parked behind Chat for playback: attached and window-visible
        // on paper, but NOT on screen — never the PixelCopy path.
        if (parkedForPlayback) return@withContext BrowserPresentation.OFFSCREEN_LAYOUT
        // Virtual hosting first: a WebView in the Presentation window
        // looks shown/visible, but it is NOT on the real display and
        // must never take the PixelCopy path (chat-capture defect).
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

    /**
     * Context a new WebView is born with (B31 trial, 13/12/2026):
     * the visible MainActivity context when one is registered, so
     * the WebView knows its real window from birth like other
     * WebView browsers. Falls back to the application context only
     * when no activity is registered/alive (e.g. a tab created
     * before MainActivity first registers, or after it is gone).
     * Everything else in this driver keeps using the app context.
     */
    private fun webViewCreationContext(): Context =
        WebViewActivityContext.current() ?: context.applicationContext

    private fun getOrCreate(): WebView {
        webView?.let { return it }
        val wv = TovWebView(webViewCreationContext())
        // Born with a MATCH_PARENT size declaration, like the standard
        // Android layout pattern. Without it, CSS viewport-height
        // units (vh/dvh/svh/lvh) computed to 0 in this WebView even
        // though innerHeight was correct, collapsing 100dvh panels
        // (B31, nguonc drawer). Set before any load or settings use.
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // Profile must be set before the WebView is used.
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
            // Chrome-like: http media on an https page is upgraded /
            // allowed in compatibility mode instead of silently
            // blocked, which left players spinning (audit 16/12/2026).
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            // Muted autoplay must be allowed to start; sound before
            // a gesture is stopped by the MutedAutoplay guard, not
            // by this all-or-nothing flag (see MutedAutoplay).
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
        // Observation only, never consumes the touch.
        wv.setOnTouchListener { _, event ->
            // Origin distinction (Duy, 20/12/2026): a real user
            // touch clears the agent keyboard gate before the
            // WebView handles it, so their tap opens the keyboard
            // normally. Agent touches never clear it.
            if (!agentTouchActive && event.actionMasked == MotionEvent.ACTION_DOWN) {
                // Real user touch: the tab-under gate tells a new
                // tap from a script reusing the previous one by
                // this time. Agent touches never set it.
                lastUserTouchAtMs = System.currentTimeMillis()
                if (keyboardGate.onUserTouch()) restoreKeyboardForUserTap(wv, event)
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
                // Fallback only: no document-start support on this
                // WebView, so inject at the earliest callback we get.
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
                    // Early auto-run fallback: no document-start
                    // support, so inject at the earliest callback.
                    // Later than ideal — an ad may flash once —
                    // and each wrapper re-checks its own scope,
                    // allowlist and Cloudflare fence in the page,
                    // so evaluating a non-matching one is a no-op.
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
                    // Technical detail (net::ERR_…) goes to the audit
                    // log only; the user sees one friendly page (B07).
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
                // Never silently proceed past a certificate problem.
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
                // Tov error-page actions never leave the app (B07).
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
                // Tab-under gate first, for every navigation and
                // external link that passes here (main and
                // iframe, gesture and redirect flags included).
                // POST and server-side redirects never pass this
                // callback, so they are never held here. A BLOCK
                // stops the load before it starts; the session
                // already showed the notice with Open. An
                // external ASK (or the old behaviour with the
                // gate off) falls through to the ask box below.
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
                    // Redirect gate first: an unapproved new host
                    // in an AI tab is held before loading, so the
                    // page never arrives unasked. The session
                    // loads it after approval (loadUrl applies
                    // the Strict transform itself).
                    val gate = redirectGate
                    if (gate != null && runCatching { gate(url) }
                            .getOrDefault(false)
                    ) {
                        onRedirectHeld?.invoke(url)
                        return true
                    }
                    // Strict: strip tracking parameters and upgrade
                    // HTTP to HTTPS. A site that redirects straight
                    // back to the same HTTP address is let through
                    // once instead of looping; onPageStarted warns.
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
                    "file", "content", "javascript" -> true // blocked, never escapes the app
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
                    // No one to ask: the safe choice wins.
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
                // Tab-under gate: a pop-up is one outside action.
                // The destination is not known yet; the session
                // notes it when the pop-up tab first navigates,
                // so a later source move can be compared with it.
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
                        // The old pop-up card, with its gear.
                        emit(DriverEvent.PopupBlocked(""))
                        return false
                    }
                    // Second pop-up from one tap: stopped before
                    // loading, but its first destination is
                    // captured without loading it so the notice
                    // can still offer Open.
                    return capturePopupUrl(resultMsg, blankValue = "") { url ->
                        emit(DriverEvent.PopupTabUnderBlocked(url))
                    }
                }
                if (verdict == null && blockedBySettings) {
                    emit(DriverEvent.PopupBlocked(""))
                    return false
                }
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                // B02: hand the popup a REAL tab's WebView (created by
                // the session in this tab's mode/profile), so
                // window.opener, POST bodies and login-popup return
                // flows keep working, and an about:blank popup that
                // writes its own content lives in a visible tab —
                // never a hidden throwaway running forever.
                val popupView = onCreatePopupTab?.invoke(isUserGesture, agentTouchActive)
                if (popupView != null) {
                    transport.webView = popupView
                    resultMsg.sendToTarget()
                    return true
                }
                // Fallback (no session hook, e.g. tests): capture the
                // first URL, then let the session open it as a tab.
                return capturePopupUrl(resultMsg, blankValue = "about:blank") { url ->
                    emit(DriverEvent.Popup(url, isUserGesture, agentTouchActive))
                }
            }

            /**
             * Hand the pop-up a throwaway WebView that reports its
             * first destination without loading it, then dies. An
             * about:blank pop-up that never navigates reports
             * blank after a beat instead of living hidden.
             */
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

    /**
     * Replace WebView's default error page (raw net::ERR_… text)
     * with Tov's single friendly page, based at the failed URL so
     * the address bar and history keep showing where the user is.
     */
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

    /**
     * C1: record the tab mode's media rule and apply it to the live
     * WebView when one exists. Called by the session before every
     * load and at once when a tab changes mode, so the rule in
     * force for the next load always matches the tab's mode.
     */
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

    /** Last (WebView, policy) the guard was applied to; driverFor
     *  re-asserts the policy on every hand-out, and re-evaluating
     *  the script each time would be pure overhead. */
    private var mutedAutoplayApplied: Pair<WebView, MediaAutoplayPolicy>? = null

    /**
     * Install/remove the muted-autoplay guard to match the policy
     * (Main thread). Document-start where supported, so the guard
     * is in place before any player script runs; the live document
     * is flipped at once either way. Sound-allowed removes the
     * handler so later loads carry no guard at all.
     */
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
            // A media key is a real user gesture: sound may follow.
            runCatching { wv.evaluateJavascript(MutedAutoplay.GESTURE_JS, null) }
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) send()
        else wv.post { send() }
    }

    /** Apply desktop-site / text-zoom to the live WebView (Main thread). */
    fun applyDisplaySettings() {
        webView?.let { applyDisplaySettings(it) }
    }

    private var overflowGuardHandler: ScriptHandler? = null

    /** Last (WebView, desktopSite) the overflow guard was applied
     *  to; driverFor re-asserts display settings on every
     *  hand-out, and re-evaluating the script each time would be
     *  pure overhead. */
    private var overflowGuardApplied: Pair<WebView, Boolean>? = null

    /**
     * Install/remove the light horizontal-overflow guard to match
     * the tab's desktop-site choice (Duy, 17/12/2026). Mobile
     * layout: document-start where supported, plus the live page
     * at once. Desktop layout is wider than the screen on
     * purpose, so the handler is removed and the live page is
     * unclamped. Idempotent per (WebView, desktopSite).
     */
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

    /**
     * Desktop viewport (980) and force-enable-zoom share one
     * document-start script. Re-register only when the pair
     * changes; always apply to the live page so toggling zoom
     * works without a reload.
     */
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
        // Desktop site (per tab) overrides the picker while on;
        // Default is the real device UA without the "; wv" marker.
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
        // Strict: tracking parameters stripped, HTTP upgraded,
        // Sec-GPC sent on this main-frame load.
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
            // Muted may start; the guard stops sound pre-gesture.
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
        unquoteJsResult(evaluateJs("(function(){return document.body ? (document.body.innerText || '') : '';})()"))

    override suspend fun getElementText(selector: String): String =
        unquoteJsResult(
            evaluateJs(
                "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
                    "if (!el) return '';" +
                    // Ordinary field content lives in value, not
                    // innerText (audit item 4: the snapshot excerpt
                    // points here for the full value). The session
                    // refuses locked fields before this is called.
                    "if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT') return el.value || '';" +
                    "return el.innerText || el.textContent || '';})()",
            ),
        )

    /**
     * Ref click (Duy, 18/12/2026): measure the element, finger-touch
     * its real centre when it is in the viewport unobscured; outside,
     * smooth-scroll the centre toward viewport y=500 (x unchanged),
     * settle, re-measure, and touch only if the centre landed safely
     * in the middle zone. Obscured, sticky/fixed needing scroll, no
     * measurable coordinates, or a scroll that cannot centre it
     * (video at the page top) falls back to the old code click —
     * never a near-middle touch, which would risk a misclick, and
     * never a report the model must untangle. Only a failing code
     * click throws, with its specific cause. Media keeps its gate
     * chain: a paused/muted player only opens to a trusted tap.
     * All inside this one tool call, no extra round.
     */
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
                // Touch not delivered: old code click below, silently.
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

    /** Geometry + hit test only; no page content leaves the page. */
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

    private fun probeElementJs(selector: String): String = """
        (function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});
          if(!el) return JSON.stringify({state:'not-found'});
          if(el.disabled) return JSON.stringify({state:'disabled'});
          var isMedia=(el.tagName==='VIDEO'||el.tagName==='AUDIO');
          if(isMedia) return JSON.stringify({state:(!el.paused&&!el.muted)?'media-playing':'media-gated'});
          var r=el.getBoundingClientRect();
          var vv=window.visualViewport;
          var vw=vv?vv.width:window.innerWidth, vh=vv?vv.height:window.innerHeight;
          var vox=vv?vv.offsetLeft:0, voy=vv?vv.offsetTop:0;
          var cx=r.x+r.width/2, cy=r.y+r.height/2;
          var obscured=false;
          if(cx>=vox&&cx<vox+vw&&cy>=voy&&cy<voy+vh){
            var hit=document.elementFromPoint(cx,cy);
            obscured=!!hit&&hit!==el&&!el.contains(hit)&&!hit.contains(el);
          }
          var sticky=false, node=el;
          while(node&&node!==document.body){
            var pos=window.getComputedStyle(node).position;
            if(pos==='fixed'||pos==='sticky'){sticky=true;break;}
            node=node.parentElement;
          }
          return JSON.stringify({state:'ok',x:r.x,y:r.y,w:r.width,h:r.height,
            vox:vox,voy:voy,vw:vw,vh:vh,obscured:obscured,sticky:sticky});
        })()
    """.trimIndent()

    /** Smooth vertical scroll only: x unchanged, centre toward y=500. */
    private suspend fun scrollCentreToMiddle(selector: String) {
        runCatching {
            evaluateJs(
                "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
                    "if(!el) return 'gone';" +
                    "var r=el.getBoundingClientRect();" +
                    "var vv=window.visualViewport;" +
                    "var vh=vv?vv.height:window.innerHeight;" +
                    "var voy=vv?vv.offsetTop:0;" +
                    "var delta=(r.y+r.height/2)-(voy+vh/2);" +
                    "window.scrollBy({top:delta,left:0,behavior:'smooth'});" +
                    "return 'ok';})()",
            )
        }
    }

    /** Old code click: the silent fallback, specific cause on failure. */
    private suspend fun codeClick(selector: String) {
        beginAgentInput()
        val result = unquoteJsResult(evaluateJs(
            "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
                "if(!el) return 'not-found';" +
                "if(el.disabled) return 'disabled';" +
                "el.scrollIntoView({block:'center'});" +
                "if(el.focus) el.focus();" +
                "el.click(); return 'ok';})()",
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

    /**
     * Media gate chain (Duy): detect state before touching, tap
     * the safe region, check, one near-centre tap with slight
     * offset, check again, then hand back to the AI with the
     * specific cause. Bounded, no loop. An explicit user
     * pause/mute on this page is never overridden.
     */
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

    /**
     * Page-open media gate (Duy, 16/12/2026): right after an
     * agent navigation, if the main media is held paused/muted
     * by the site's autoplay gate, tap it to play with sound.
     * Only at open — never a standing watcher. An explicit user
     * pause/mute is respected; playing-with-sound is untouched.
     */
    override suspend fun autoPlayGatedMedia(): String? {
        if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) return null
        // The player may mount a beat after settle; probe a few
        // times, bounded, only on this navigation.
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

    /** True only when the media element is playing and not muted. */
    private suspend fun mediaPlayingWithSound(selector: String): Boolean = try {
        unquoteJsResult(evaluateJs(
            "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
                "if(!el) return 'gone';" +
                "return (!el.paused && !el.muted) ? 'playing' : 'not';})()",
        )) == "playing"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Media geometry; only numbers and a state word leave the page. */
    private fun measureElementJs(selector: String): String = """
        (function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});
          if (!el) return JSON.stringify({state:'not-found'});
          var r = el.getBoundingClientRect();
          var isMedia = (el.tagName === 'VIDEO' || el.tagName === 'AUDIO');
          var vr = {x:r.x, y:r.y, w:r.width, h:r.height};
          // Media safe region (Duy): players put settings/controls
          // at the top and bottom edges; the play triangle sits in
          // the middle band, and some players only play when the
          // exact play button is hit. Prefer an identifiable
          // play/unmute button inside the player container;
          // otherwise tap the video's middle band, never the
          // top/bottom control strips.
          if (el.tagName === 'VIDEO' || el.tagName === 'AUDIO') {
            var scope = el.parentElement || el;
            var btns = scope.querySelectorAll('button,[role="button"]');
            var playBtn = null;
            for (var i = 0; i < btns.length; i++) {
              var lab = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                (btns[i].getAttribute('title') || '')).toLowerCase();
              if (/play|unmute|tap to/.test(lab)) {
                var br = btns[i].getBoundingClientRect();
                if (br.width > 0 && br.height > 0 &&
                    br.x >= r.x - 4 && br.y >= r.y - 4 &&
                    br.x + br.width <= r.x + r.width + 4 &&
                    br.y + br.height <= r.y + r.height + 4) { playBtn = br; break; }
              }
            }
            if (playBtn) { r = playBtn; }
            else {
              r = { x: r.x + r.width * 0.3, y: r.y + r.height * 0.35,
                    width: r.width * 0.4, height: r.height * 0.3 };
            }
          }
          var vv = window.visualViewport;
          var vw = vv ? vv.width : window.innerWidth;
          var vh = vv ? vv.height : window.innerHeight;
          var vox = vv ? vv.offsetLeft : 0;
          var voy = vv ? vv.offsetTop : 0;
          return JSON.stringify({state: 'ok',
            x:r.x, y:r.y, w:r.width, h:r.height, vox:vox, voy:voy, vw:vw, vh:vh,
            isMedia:isMedia, paused:isMedia ? !!el.paused : false,
            muted:isMedia ? !!el.muted : false,
            vx:vr.x, vy:vr.y, vwid:vr.w, vhei:vr.h});
        })()
    """.trimIndent()

    /**
     * C4: finger touch at a relative viewport point. The viewport
     * size is read fresh right before the touch, the relative point
     * is converted through CSS pixels with devicePixelRatio and the
     * visual-viewport scale, and an Android touch sequence
     * (ACTION_DOWN -> ACTION_UP at the same point, no MOVE,
     * TOOL_TYPE_FINGER,
     * touchscreen source) is dispatched straight into the WebView
     * — visible or hidden, bypassing the touch-lock overlay so it
     * never triggers take-over. No synthetic PointerEvent,
     * MouseEvent or click is dispatched in the page; the WebView
     * generates pointer/touch/click from the touch sequence itself,
     * and the topmost element at the point receives it. Media
     * gate taps measure the player and land here too.
     */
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
                // Screenshot fraction -> same fraction of the view
                // bitmap. innerWidth/visual scale describe the page
                // box, not the image, and drift under ad overflow.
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

    /**
     * Replay a fixed recorded manipulation exactly: recorded
     * segments, gaps, actions, path, timing, pressure and contact,
     * translated only by the start coordinate. Visible or hidden,
     * like the coordinate tap; the touch indicator follows.
     */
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
                    // Absolute schedule: dispatch overhead does not
                    // accumulate into timing drift.
                    val wait = replayStart + frame.atMs - SystemClock.uptimeMillis()
                    if (wait > 0) delay(wait)
                    // Fixed replay: recorded actions and gaps exactly,
                    // segment by segment (double-tap, pauses, pinch).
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

    /** One MotionEvent of a finger touch: finger tool, touchscreen source, human pressure/contact. */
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


    /**
     * Auto-catch: snap a near-miss point to an element centre when
     * within 12dp (CSS px here), sole candidate and clearly nearest.
     * Any failure keeps the original point.
     */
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

    private fun autoCatchJs(x: Int, y: Int): String = """
        (function() {
          var vv = window.visualViewport;
          var vw = vv ? vv.width : window.innerWidth;
          var vh = vv ? vv.height : window.innerHeight;
          var vox = vv ? vv.offsetLeft : 0, voy = vv ? vv.offsetTop : 0;
          var px = vox + $x / 1000 * vw, py = voy + $y / 1000 * vh;
          var hit = document.elementFromPoint(px, py);
          var hitInteractive = hit && hit.closest('a,button,input,select,textarea,[role="button"],[role="link"],label');
          if (hitInteractive) return JSON.stringify({caught:false});
          var els = document.querySelectorAll('a,button,input,select,textarea,[role="button"],[role="link"],label');
          var best = null, bestD = 1e9, secondD = 1e9, bestCx = 0, bestCy = 0;
          for (var i = 0; i < els.length; i++) {
            var el = els[i], r = el.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0 || el.disabled) continue;
            var cx = r.x + r.width / 2, cy = r.y + r.height / 2;
            if (cx < vox || cx >= vox + vw || cy < voy || cy >= voy + vh) continue;
            var d = Math.hypot(px - cx, py - cy);
            if (d < bestD) { secondD = bestD; bestD = d; best = el; bestCx = cx; bestCy = cy; }
            else if (d < secondD) { secondD = d; }
          }
          var caught = best && bestD <= ${AutoCatch.RADIUS_DP} &&
            (secondD > ${AutoCatch.RADIUS_DP} || secondD >= bestD + ${AutoCatch.CLEAR_MARGIN_DP});
          if (!caught) return JSON.stringify({caught:false});
          return JSON.stringify({caught:true,
            x: Math.round((bestCx - vox) / vw * 1000),
            y: Math.round((bestCy - voy) / vh * 1000)});
        })()
    """.trimIndent()

    /**
     * C4: label/locked state of what a relative-point tap would hit,
     * read fresh from the page. Only label text leaves the page —
     * never a field value (a submit button's own caption excepted,
     * it is the label). Works while the tab is offscreen; throws
     * when the page cannot be checked, so the checkpoint fails closed.
     */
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
        val js = "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return JSON.stringify({exists:false});" +
            SensitiveFieldClassifier.jsFunction("__tovSensitive") +
            "var tag=(el.tagName||'').toLowerCase();" +
            "var type=tag==='input'?(el.getAttribute('type')||'text').toLowerCase():tag;" +
            "var kind=__tovSensitive(el);" +
            "var label=el.getAttribute('aria-label')||el.getAttribute('title')||'';" +
            "if(!label&&tag==='input'){" +
            "if(type==='submit'||type==='button')label=el.value||'';" +
            "else label=__tovFieldLabel(el);}" +
            "if(!label&&tag!=='input'&&tag!=='textarea'&&tag!=='select')" +
            "label=(el.innerText||el.textContent||'');" +
            "label=label.replace(/\\s+/g,' ').trim().slice(0,200);" +
            "return JSON.stringify({exists:true,label:label,type:type," +
            "locked:kind!==null,sensitiveKind:kind," +
            "placeholder:el.getAttribute('placeholder')||''," +
            "fieldName:el.getAttribute('name')||'',fieldId:el.id||''," +
            "ariaLabel:el.getAttribute('aria-label')||''," +
            "autocomplete:(el.getAttribute('autocomplete')||'').toLowerCase()});})()"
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
        val js = "(function(){" +
            SensitiveFieldClassifier.jsFunction("__tovSensitive") +
            "var el=document.activeElement;" +
            "for(var i=0;i<8&&el;i++){" +
            "if(el.shadowRoot&&el.shadowRoot.activeElement)" +
            "{el=el.shadowRoot.activeElement;continue;}" +
            "if(el.tagName==='IFRAME'){try{" +
            "if(el.contentDocument&&el.contentDocument.activeElement)" +
            "{el=el.contentDocument.activeElement;continue;}" +
            "}catch(e){return JSON.stringify({unknown:true});}}" +
            "break;}" +
            "if(!el||el===document.body)return JSON.stringify({none:true});" +
            "var tag=(el.tagName||'').toLowerCase();" +
            "var type=el.isContentEditable?'contenteditable':" +
            "tag==='input'?(el.getAttribute('type')||'text').toLowerCase():tag;" +
            "return JSON.stringify({label:__tovFieldLabel(el)," +
            "placeholder:el.getAttribute('placeholder')||''," +
            "fieldName:el.getAttribute('name')||'',fieldId:el.id||''," +
            "ariaLabel:el.getAttribute('aria-label')||''," +
            "autocomplete:(el.getAttribute('autocomplete')||'').toLowerCase()," +
            "type:type,sensitiveKind:__tovSensitive(el)});})()"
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

    /** The tab's WebView with a viewport size, on screen or offscreen. */
    private suspend fun sizedWebViewOrThrow(): WebView {
        ensureViewport()
        return withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            if (wv.width <= 0 || wv.height <= 0) throw noViewportSizeError()
            wv
        }
    }

    /**
     * Simulated typing (Duy, 20/12/2026): the text is released
     * character by character at the rhythm from his real chat
     * Typing log — log-normal gaps, hesitation by probability,
     * Vietnamese diacritics forming in place. Past 300
     * characters a person pastes, so the text goes in as one
     * paste. A text field is first tapped like a person would:
     * a real finger touch at a random safe point inside the
     * field, in WebView coordinates, and only then cleared and
     * typed into. Each character goes through the page event order
     * a real keystroke produces: keydown, beforeinput, the
     * insertion, input, keyup. The keyboard gate is held
     * throughout, so focusing the field never raises the soft
     * keyboard for the agent.
     */
    override suspend fun fillField(selector: String, value: String): String? {
        beginAgentInput()
        suspend fun directFill(): String? {
            // Non-text controls (select, checkbox, date, range...):
            // no typing rhythm applies; set the value directly.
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
        // Classify and bring the field into view first, without
        // focusing it: the focus must come from the human tap.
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
        // Let the scroll settle, tap the field like a person,
        // then clear and type.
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
            // "prevented": the page cancelled the keystroke, as it
            // would for a person; typing continues with the rest.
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

    /**
     * Human tap on a text field before typing: re-measure the
     * field, pick a random safe point inside it, check that
     * point really lands on the field, then dispatch a real
     * finger touch (ACTION_DOWN -> ACTION_UP, finger tool,
     * touchscreen source) at that point in WebView coordinates.
     * No synthetic click or JS focus stands in for the tap; a
     * point that cannot land is reported with its real cause.
     */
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
            // CSS point -> fraction of the visual viewport ->
            // WebView pixel coordinates.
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

    /** Classify + measure a field; optionally scroll it to centre. */
    private fun fillMeasureJs(selector: String, scroll: Boolean): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return JSON.stringify({state:'not-found'});" +
            "if(el.disabled) return JSON.stringify({state:'disabled'});" +
            SensitiveFieldClassifier.jsFunction("__tovSensitive") +
            "if(__tovSensitive(el)!==null) return JSON.stringify({state:'locked'});" +
            "try {" +
            "var inputType = el.tagName==='INPUT' ? (el.type||'text').toLowerCase() : '';" +
            "var textLike = el.isContentEditable || el.tagName==='TEXTAREA' ||" +
            "['text','search','url','email','tel','password','number',''].indexOf(inputType)>=0;" +
            "if(!textLike) return JSON.stringify({state:'direct'});" +
            (if (scroll) {
                "el.scrollIntoView({block:'center',behavior:'instant'});"
            } else {
                ""
            }) +
            "var r = el.getBoundingClientRect();" +
            "var vv = window.visualViewport;" +
            "var vw = vv ? vv.width : window.innerWidth;" +
            "var vh = vv ? vv.height : window.innerHeight;" +
            "var vox = vv ? vv.offsetLeft : 0;" +
            "var voy = vv ? vv.offsetTop : 0;" +
            "return JSON.stringify({state:'ok',x:r.x,y:r.y," +
            "w:r.width,h:r.height,vox:vox,voy:voy,vw:vw,vh:vh});" +
            "} catch(e) { return JSON.stringify({state:'error'," +
            "error:String(e.message||e)}); }})()"

    /** Does a CSS point land on the field (or its label)? */
    private fun fillHitJs(selector: String, x: Double, y: Double): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'gone';" +
            "var hit = document.elementFromPoint($x, $y);" +
            "var node = hit;" +
            "while(node){" +
            "if(node===el) return 'hit';" +
            "if(node.tagName==='LABEL' && node.contains(el)) return 'hit';" +
            "node = node.parentElement;" +
            "}" +
            "return 'covered';})()"

    /**
     * Clear any old value with real edit events. The human tap
     * already focused the field; focus again only if the page
     * replaced the field under the tap and focus was lost.
     */
    private fun fillPrepareJs(selector: String): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "if(el.disabled) return 'disabled';" +
            "try {" +
            "if(document.activeElement!==el && el.focus) el.focus();" +
            "var inputType = el.tagName==='INPUT' ? (el.type||'text').toLowerCase() : '';" +
            "var textLike = el.isContentEditable || el.tagName==='TEXTAREA' ||" +
            "['text','search','url','email','tel','password','number',''].indexOf(inputType)>=0;" +
            "if(!textLike) return 'direct';" +
            "var old = el.isContentEditable ? (el.textContent||'') : (el.value||'');" +
            "if(old){" +
            "el.dispatchEvent(new KeyboardEvent('keydown',{key:'Backspace',bubbles:true,cancelable:true}));" +
            "var bi=new InputEvent('beforeinput',{bubbles:true,cancelable:true,inputType:'deleteContentBackward',data:null});" +
            "if(el.dispatchEvent(bi)){" +
            "if(el.isContentEditable){el.textContent='';}" +
            "else{var win=el.ownerDocument.defaultView;" +
            "var setter=Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype,'value').set;" +
            "if(el.tagName==='TEXTAREA') setter=Object.getOwnPropertyDescriptor(win.HTMLTextAreaElement.prototype,'value').set;" +
            "setter.call(el,'');}" +
            "el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'deleteContentBackward',data:null}));" +
            "}" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{key:'Backspace',bubbles:true,cancelable:true}));" +
            "}" +
            "return 'ok';" +
            "} catch(e) { return 'error:'+(e.message||e); }})()"

    /** Direct value set for non-text controls, with input/change events. */
    private fun fillDirectJs(selector: String, value: String): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "if(el.disabled) return 'disabled';" +
            SensitiveFieldClassifier.jsFunction("__tovSensitive") +
            "if(__tovSensitive(el)!==null) return 'error:locked field';" +
            "try {" +
            "el.scrollIntoView({block:'center'}); if(el.focus) el.focus();" +
            "if(el.isContentEditable){el.textContent=${jsString(value)};}" +
            "else if(el.type==='checkbox'||el.type==='radio'){" +
            "var want=${jsString(value)}.toLowerCase();" +
            "el.checked=['true','checked','yes','on','1'].indexOf(want)>=0;}" +
            "else{var win=el.ownerDocument.defaultView;" +
            "var proto = el.tagName==='TEXTAREA' ? win.HTMLTextAreaElement.prototype" +
            " : (el.tagName==='SELECT' ? win.HTMLSelectElement.prototype" +
            " : win.HTMLInputElement.prototype);" +
            "var setter=Object.getOwnPropertyDescriptor(proto,'value').set;" +
            "setter.call(el, ${jsString(value)});}" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "var v = el.isContentEditable ? (el.textContent||'')" +
            " : (el.type==='checkbox'||el.type==='radio') ? String(!!el.checked)" +
            " : (el.value==null?'':String(el.value));" +
            "return JSON.stringify({s:'ok',v:v});" +
            "} catch(e) { return 'error:'+(e.message||e); }})()"

    /** One character, in keystroke event order. */
    private fun fillCharJs(selector: String, ch: String): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "try {" +
            "if(document.activeElement!==el && el.focus) el.focus();" +
            "var data=${jsString(ch)};" +
            "var key = data==='\\n' ? 'Enter' : (data==='\\t' ? 'Tab' : data);" +
            "var kd=new KeyboardEvent('keydown',{key:key,bubbles:true,cancelable:true});" +
            "if(!el.dispatchEvent(kd)) return 'prevented';" +
            "el.dispatchEvent(new KeyboardEvent('keypress',{key:key,bubbles:true,cancelable:true}));" +
            "var singleLine = el.tagName==='INPUT';" +
            "if((data==='\\n' && singleLine) || data==='\\t'){" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{key:key,bubbles:true,cancelable:true}));" +
            "return 'ok';}" +
            "var bi=new InputEvent('beforeinput',{bubbles:true,cancelable:true,inputType:'insertText',data:data});" +
            "if(!el.dispatchEvent(bi)){" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{key:key,bubbles:true,cancelable:true}));" +
            "return 'prevented';}" +
            "if(el.isContentEditable){" +
            "var done=false;" +
            "try{done=document.execCommand('insertText',false,data);}catch(e){}" +
            "if(!done){var sel=window.getSelection();" +
            "if(sel && sel.rangeCount){var range=sel.getRangeAt(0);range.deleteContents();" +
            "var node=document.createTextNode(data);range.insertNode(node);" +
            "range.setStartAfter(node);range.collapse(true);sel.removeAllRanges();sel.addRange(range);}" +
            "else{el.textContent=(el.textContent||'')+data;}}" +
            "}else{" +
            "var win=el.ownerDocument.defaultView;" +
            "var setter=Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype,'value').set;" +
            "if(el.tagName==='TEXTAREA') setter=Object.getOwnPropertyDescriptor(win.HTMLTextAreaElement.prototype,'value').set;" +
            "var cur=el.value||'';" +
            "var start=(typeof el.selectionStart==='number')?el.selectionStart:cur.length;" +
            "var end=(typeof el.selectionEnd==='number')?el.selectionEnd:cur.length;" +
            "setter.call(el,cur.slice(0,start)+data+cur.slice(end));" +
            "try{el.setSelectionRange(start+data.length,start+data.length);}catch(e){}" +
            "}" +
            "el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:data}));" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{key:key,bubbles:true,cancelable:true}));" +
            "return 'ok';" +
            "} catch(e) { return 'error:'+(e.message||e); }})()"

    /**
     * A diacritic forming in place: the base character already
     * sits before the caret; replace it with the final
     * character, in keystroke event order. If the base is not
     * where it should be (the page rewrote the value), insert
     * the final character instead of corrupting the text.
     */
    private fun fillReplaceJs(selector: String, base: String, final: String): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "try {" +
            "if(document.activeElement!==el && el.focus) el.focus();" +
            "var base=${jsString(base)}; var data=${jsString(final)};" +
            "var kd=new KeyboardEvent('keydown',{key:data,bubbles:true,cancelable:true});" +
            "if(!el.dispatchEvent(kd)) return 'prevented';" +
            "var bi=new InputEvent('beforeinput',{bubbles:true,cancelable:true,inputType:'insertText',data:data});" +
            "if(!el.dispatchEvent(bi)){" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{key:data,bubbles:true,cancelable:true}));" +
            "return 'prevented';}" +
            "if(el.isContentEditable){" +
            "var t=el.textContent||'';" +
            "if(t.slice(t.length-base.length)===base){el.textContent=t.slice(0,t.length-base.length)+data;}" +
            "else{el.textContent=t+data;}" +
            "var sel=window.getSelection();" +
            "if(sel){var range=document.createRange();range.selectNodeContents(el);range.collapse(false);sel.removeAllRanges();sel.addRange(range);}" +
            "}else{" +
            "var win=el.ownerDocument.defaultView;" +
            "var setter=Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype,'value').set;" +
            "if(el.tagName==='TEXTAREA') setter=Object.getOwnPropertyDescriptor(win.HTMLTextAreaElement.prototype,'value').set;" +
            "var cur=el.value||'';" +
            "var start=(typeof el.selectionStart==='number')?el.selectionStart:cur.length;" +
            "if(start>=base.length && cur.slice(start-base.length,start)===base){" +
            "setter.call(el,cur.slice(0,start-base.length)+data+cur.slice(start));" +
            "try{el.setSelectionRange(start-base.length+data.length,start-base.length+data.length);}catch(e){}" +
            "}else{" +
            "setter.call(el,cur.slice(0,start)+data+cur.slice(start));" +
            "try{el.setSelectionRange(start+data.length,start+data.length);}catch(e){}" +
            "}}" +
            "el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:data}));" +
            "el.dispatchEvent(new KeyboardEvent('keyup',{key:data,bubbles:true,cancelable:true}));" +
            "return 'ok';" +
            "} catch(e) { return 'error:'+(e.message||e); }})()"

    /** One paste of the whole text, with paste event order. */
    private fun fillPasteJs(selector: String, text: String): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "try {" +
            "if(document.activeElement!==el && el.focus) el.focus();" +
            "var data=${jsString(text)};" +
            "var pe;" +
            "try{pe=new ClipboardEvent('paste',{bubbles:true,cancelable:true});}catch(e){pe=new Event('paste',{bubbles:true,cancelable:true});}" +
            "if(!el.dispatchEvent(pe)) return 'prevented';" +
            "var bi=new InputEvent('beforeinput',{bubbles:true,cancelable:true,inputType:'insertFromPaste',data:data});" +
            "if(!el.dispatchEvent(bi)) return 'prevented';" +
            "if(el.isContentEditable){el.textContent=(el.textContent||'')+data;}" +
            "else{" +
            "var win=el.ownerDocument.defaultView;" +
            "var setter=Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype,'value').set;" +
            "if(el.tagName==='TEXTAREA') setter=Object.getOwnPropertyDescriptor(win.HTMLTextAreaElement.prototype,'value').set;" +
            "var cur=el.value||'';" +
            "var start=(typeof el.selectionStart==='number')?el.selectionStart:cur.length;" +
            "var end=(typeof el.selectionEnd==='number')?el.selectionEnd:cur.length;" +
            "setter.call(el,cur.slice(0,start)+data+cur.slice(end));" +
            "try{el.setSelectionRange(start+data.length,start+data.length);}catch(e){}" +
            "}" +
            "el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertFromPaste',data:data}));" +
            "return 'ok';" +
            "} catch(e) { return 'error:'+(e.message||e); }})()"

    /** Final change event + read back the field's real value. */
    private fun fillFinishJs(selector: String): String =
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "try { el.dispatchEvent(new Event('change',{bubbles:true})); } catch(e) {}" +
            "var v = el.isContentEditable ? (el.textContent||'') : (el.value==null?'':String(el.value));" +
            "return JSON.stringify({s:'ok',v:v});})()"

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
        "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
            "if(!el) return 'not-found';" +
            "if(el.disabled) return 'disabled';" +
            "try {" +
            "var win=el.ownerDocument.defaultView;" +
            "var setter=Object.getOwnPropertyDescriptor(" +
            "win.HTMLInputElement.prototype,'value').set;" +
            "setter.call(el, ${jsString(value)});" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "return 'ok';" +
            "} catch(e) { return 'error'; }})()"

    override suspend fun selectOptions(selector: String, values: List<String>) {
        beginAgentInput()
        val valuesJson = values.joinToString(",", "[", "]") { jsString(it) }
        val result = evaluateJs(
            "(function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});" +
                "if(!el || !el.options) return 'not-found';" +
                "if(el.disabled) return 'disabled';" +
                SensitiveFieldClassifier.jsFunction("__tovSensitive") +
                "if(__tovSensitive(el)!==null) return 'locked';" +
                "var want=$valuesJson;" +
                "var valid=[]; for(var i=0;i<el.options.length;i++){" +
                "valid.push(el.options[i].text||el.options[i].value);}" +
                "var missing=want.filter(function(w){" +
                "for(var i=0;i<el.options.length;i++){" +
                "if(el.options[i].value===w||el.options[i].text===w) return false;} return true;});" +
                "if(missing.length) return 'invalid:'+missing.join(', ')+'|'+valid.slice(0,30).join(', ');" +
                "for(var i=0;i<el.options.length;i++){" +
                "var o=el.options[i];" +
                "o.selected = want.indexOf(o.value)!==-1 || want.indexOf(o.text)!==-1;}" +
                "el.dispatchEvent(new Event('input',{bubbles:true}));" +
                "el.dispatchEvent(new Event('change',{bubbles:true}));" +
                "return 'ok';})()",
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

    /**
     * Scroll by simulated human motion (Duy, 19/12/2026): same
     * intent and parameters as before (direction + distance in
     * pixels, amount <= 0 = one screen; down = see content below,
     * up = see content above), but the movement is created by a
     * recorded-rhythm touch instead of mechanical code. The stroke
     * sequence is planned from recorded type distributions before
     * it runs; residual error is left as it falls. Edges are hard:
     * travel is
     * capped at the remaining distance, so scrolling up past the
     * top stops at the top and never becomes pull-to-refresh.
     * If an inner frame swallows the movement, other touch points
     * are tried (bounded) before a specific-cause error.
     */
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
        // The whole sequence is planned before it runs (Duy,
        // 23/12/2026): counts, block order, stroke parameters and
        // rest gaps. Execution measures nothing between strokes and
        // never re-plans, so no per-stroke delay is added. Residual
        // error is left as it falls; the real final position is
        // reported in the result.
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

    /**
     * Scroll to an absolute page y (Duy, 23/12/2026): the agent
     * names the target y, the app computes direction and distance
     * from the current y. Already there is a delivered no-move,
     * not an error; a target past the page end stops at the end.
     */
    override suspend fun scrollToY(targetY: Int): ScrollPosition {
        val position = readScrollPosition()
        val target = targetY.coerceIn(0, position.maxScrollY)
        val delta = target - position.scrollY
        if (delta == 0) return position
        return scroll(if (delta > 0) "down" else "up", kotlin.math.abs(delta))
    }

    /** Poll scroll position until two consecutive reads agree (real settle), capped ~2s. */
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

    /**
     * One planned scroll stroke: the finger travels [distanceCss]
     * CSS px and page inertia adds the rest. Touch movement is
     * opposite the viewing direction.
     */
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
        // Viewing down/right: touch moves up/left, and vice versa.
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

    /**
     * Dispatch one touch path with a simulated profile: hold,
     * eased movement with a slight thumb arc, optional still hold
     * before release. Endpoints are exact.
     */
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
                    // Per-step timing and path jitter (Duy, 20/12/2026):
                    // even sampling of a fixed easing repeated the same
                    // velocity series every stroke. Endpoints stay exact.
                    val stepDelay = (profile.durationMs.toDouble() / steps *
                        jitterRandom.nextDouble(0.65, 1.35)).toLong().coerceAtLeast(1)
                    delay(stepDelay)
                    val rawP = profile.progress(i.toDouble() / steps)
                    val p = if (i == steps) 1.0 else
                        (rawP + jitterRandom.nextDouble(-0.012, 0.012))
                            // lastP can already sit at the 0.999 cap
                            // after jitter; never build an empty range.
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
                    // Visible cursor follows the touch point through
                    // the whole motion (Duy, 19/12/2026), not a faint
                    // flash at the start.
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
        // Enter = Send (Duy, 22/12/2026): in a composer it must
        // submit the form or click the composer's Send button —
        // never merely insert a newline while reporting success
        // (Qwen/Duck.ai textareas did exactly that and the agent
        // believed the message was sent). If there is no form and
        // no Send button, fail with the real cause and leave the
        // text untouched.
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
                // Unknown probe result: fall through to the raw key
                // rather than claiming a send that may not happen.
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
            "(function(){var t=document.activeElement||document.body;" +
                "['keydown','keypress','keyup'].forEach(function(type){" +
                "t.dispatchEvent(new KeyboardEvent(type,{key:${jsString(keys)},bubbles:true,cancelable:true}));});" +
                "return 'ok';})()",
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

    /**
     * One Browser-log line per screenshot when the log is on
     * (Duy, 17/12/2026): capture method, sideways scroll,
     * document vs viewport width, viewport images still loading
     * and retakes spent — the numbers that separate "page sat
     * shifted" from "captured before thumbnails arrived".
     * Geometry and counts only, never page content.
     */


    /** Screenshot metrics; fail closed when the page cannot be checked. */
    private suspend fun screenshotMetrics(): org.json.JSONObject = try {
        org.json.JSONObject(unquoteJsResult(evaluateJs(SCREENSHOT_METRICS_JS, 2_000)))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException(
            "Could not check the page for sensitive fields, so no screenshot was taken (${e.message ?: e.javaClass.simpleName}).",
        )
    }

    /**
     * Why the viewed frame is mid-transition, or null when the
     * Browser screen has settled. Screen phase comes from the
     * nav-entry lifecycle ([BrowserScreenTransition]); the view
     * chain probe catches alpha/translation/layout that lifecycle
     * cannot see (keyboard, tab reclaim, parked restore).
     */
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

    /**
     * Keyboard-compressed viewport (Duy, 20/12/2026): never capture
     * the squashed page as if it were the real screen, and never
     * auto-restore it under a typing user. Stop and ask instead.
     */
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

    /**
     * C2: capture the viewport, then mask every visible sensitive
     * field that holds a value (password — including a shown
     * password — one-time code, payment) with an opaque box before
     * the image goes anywhere. If the page cannot be checked for
     * sensitive fields, no screenshot is taken at all (fail closed)
     * and the error says so. The user's own screenshot-to-Main path
     * goes through here too, so it gets the same masking.
     */
    override suspend fun screenshotChecked(allowRedraw: Boolean, drawGrid: Boolean): DriverScreenshot {
        ensureViewport()
        if (drawGrid) refuseCompressedViewport()
        val started = System.currentTimeMillis()
        var lastCause = "the page had not rendered a complete frame"
        var imageRetakes = 0
        var transitionRetakes = 0
        var transitionPhase = BrowserScreenTransition.phase.label
        // Wait longer inside the tool rather than return a partial
        // image: visual-state callback + repaint + redraw, bounded.
        // Readiness is judged by images inside the viewport still
        // loading, never by whiteness (many sites are white as
        // their main colour): while such images are incomplete,
        // wait and retake at most MAX_RETAKES times; a white page
        // with no loading images is captured immediately. After
        // the bound the frame is sent with the loading count
        // attached so the result can name the specific cause.
        val maxAttempts = SCREENSHOT_ATTEMPTS + ScreenshotImageReadiness.MAX_RETAKES +
            ScreenshotTransitionReadiness.MAX_RETAKES
        for (attempt in 1..maxAttempts) {
            awaitVisualFrame()
            val presentation = presentation()
            // Transition gate (Duy, 18/12/2026): PixelCopy during
            // the Chat <-> Browser crossfade captures both screens
            // blended, or blank before Browser draws. Wait bounded
            // retakes for the screen to settle — lifecycle resumed,
            // no alpha/translation, layout settled, stable frame
            // drawn (awaitVisualFrame above) — and never send a
            // blended frame: still unstable after the bound is a
            // specific-cause refusal, not an image.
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
                // PixelCopy is the real composited frame: a truly
                // blank page is truthful there. Only redrawn frames
                // need the blank/incomplete rejection.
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
                // Keep the masked full-resolution original BEFORE
                // standardising/gridding: zoom crops this, never a
                // recapture. Only agent screenshots (drawGrid) are
                // kept; the user's own screenshot replaces nothing.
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

    /**
     * Visible tab: PixelCopy the real composited window region the
     * WebView occupies. Redraw is only for the user's own
     * Screenshot to Main path ([allowRedraw]); the agent path
     * refuses redraw so a hidden or uncomposited tab can never
     * produce a black/distorted image presented as a screenshot.
     * Returns bitmap + honest capture method.
     */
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

    /**
     * Waits for the next visual frame when the view is attached, and
     * asks the page for two animation frames when it is not. Bounded:
     * a page that never paints must not hang the tool.
     */
    private suspend fun awaitVisualFrame() {
        // Stronger wait (Duy, 19/12/2026): invalidate, wait for the
        // visual-state callback, then a SECOND callback after
        // another invalidate — one callback can fire for the frame
        // before the repaint lands. Bounded throughout: a page
        // that never paints must not hang the tool.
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
                    "requestAnimationFrame(function(){requestAnimationFrame(function(){})}); 'scheduled'",
                    1_500,
                )
            }
        }
        // Settle: let the compositor present the frame just drawn.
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

    // ---------- Virtual screen (hidden-tab agent screenshot) ----------
    // Half-size VirtualDisplay + Presentation + ImageReader. The
    // WebView keeps its ORIGINAL layout size inside the half-size
    // presentation and is scaled down as one whole frame, so the
    // CSS viewport and 0-1000 coordinates stay exactly as on the
    // real tab and repeated screenshots cannot shrink cumulatively
    // or crop a corner (Duy, 15/12/2026). Only the page viewport is
    // captured — app chrome bars are never in the presentation, and
    // the display is OWN_CONTENT_ONLY.

    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var virtualPresentation: android.app.Presentation? = null
    private var virtualReader: android.media.ImageReader? = null
    private var virtualPlan: VirtualScreenGeometry.Plan? = null

    /** True while the WebView is hosted in the virtual Presentation. */
    @Volatile
    private var virtualHosted: Boolean = false

    override val virtualHostedNow: Boolean
        get() = virtualHosted && virtualPresentation?.isShowing == true

    // Original home restored on release: one WebView, one home.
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

            // Idempotent: a capture's finally-release may run after
            // Browser reclaimed the WebView mid-capture. Releasing
            // again must not detach it from the Browser screen
            // (blank page area, Duy 16/12/2026).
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
            // Detach from the dead presentation and restore the
            // original parent (when it is still on the real window),
            // scale, pivot and layout. A detached original home stays
            // detached; BrowserScreen re-attaches on reclaim.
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
                // Restore the original layout only when it is
                // still the home geometry: a parked fixed size
                // with margins is stale once parking has ended,
                // and restoring it into the Browser frame left
                // the page offset/clipped (Duy, 17/12/2026).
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
            // Restore parking order/state: the re-added parked view
            // lands on top of the decor (invisible but touchable),
            // so move it back behind Chat; if playback stopped
            // during the capture, unpark instead.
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
        // Original size is captured before the first move into the
        // presentation and reused while hosted; the halved surface
        // size is never fed back in as the next original.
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
        // A parked-for-playback WebView is invisible in the real
        // window; on the virtual screen it must render normally.
        wv.alpha = 1f
        // Original layout size, scaled as a whole frame into the
        // half-size surface: uniform scale, no crop, CSS viewport
        // unchanged because layout size and density are unchanged.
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
        // Short lifecycle (Duy, 15/12/2026): the virtual screen
        // exists only for this capture. Keeping it for the whole
        // task made BrowserScreen fight the Presentation for the
        // WebView (blank screen, overlay feel). Release on success,
        // failure and cancellation alike; same WebView, page, login
        // and scroll are preserved, nothing reloads.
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
        // Same image-readiness gate as the viewed tab: bounded
        // wait/retake while images inside the viewport are still
        // loading, judged by the images, never by whiteness.
        var imageRetakes = 0
        while (true) {
            awaitVisualFrame()
            val loading = screenshotMetrics().optInt("imgLoading", 0)
            if (!ScreenshotImageReadiness.shouldRetake(loading, imageRetakes)) break
            imageRetakes++
            delay(ScreenshotImageReadiness.retakeDelayMs(imageRetakes))
        }
        // Bounded wait for a real frame only. A real page image is
        // sent as-is, however much whitespace it has: no blank-band
        // or blank-frame rejection on the virtual path, and no
        // wording that locks later screenshots. Fail closed only
        // when no frame arrives or sensitive fields cannot be
        // checked.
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
            // Mask first, grid after: the grid can never reveal a
            // masked field. Mask geometry maps CSS px onto the
            // half-size bitmap by the bitmap/CSS ratio.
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

    /**
     * Full-page overview (Duy, 23/12/2026): no tall viewport. One
     * type 1 pass from the top of the page, capturing the visible
     * screen in each rest gap so lazy-loaded content appears as it
     * would for a reader and virtualized content is captured while
     * it is on screen. Tiles keep the phone-screen ratio, are
     * numbered with their page y range, and composite 6x3 into
     * images of at most 1568x1568 px. Capture stops at
     * [FullPageScreenshot.MAX_CAPTURE_CSS_PX] and says so. The
     * original scroll position is restored afterwards; the kept
     * viewport screenshot is never replaced by a tile.
     */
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
                // Composite incrementally: at most one 1568x1568
                // canvas plus the current tile are held at a time.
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
                // Number and y range on the tile itself, so the
                // image stands alone without the result text.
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
                // Advance one tile step with a type 1 stroke, then
                // capture again in the rest gap.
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

    /** Scale an agent screenshot to the one standard width. */
    private fun standardiseScreenshot(bitmap: Bitmap): Bitmap {
        if (bitmap.width == ScreenshotSize.WIDTH_PX) return bitmap
        return Bitmap.createScaledBitmap(
            bitmap, ScreenshotSize.WIDTH_PX,
            ScreenshotSize.heightPx(bitmap.width, bitmap.height), true,
        )
    }

    /**
     * Spreadsheet grid image (Duy, 19/12/2026): column letters in a
     * top gutter, row numbers in a left gutter, medium header font
     * (~30px at 1011px wide, scaled by width), thin faint inner
     * lines (alpha ~90, 1px), no per-cell labels, no crosshairs.
     * The gutters are added AROUND the page image; the page area
     * keeps its exact size and position offset only by the gutter,
     * so cell mapping for tap stays page-only — the gutter is
     * never part of a cell.
     */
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


    /**
     * Zoom crops the kept full-resolution original of the latest
     * agent screenshot (masked, no grid) — no recapture and no
     * virtual screen, so the zoomed cell is exactly what the model
     * saw. Nothing kept (no screenshot yet this session) is a specific-cause
     * error telling the model to screenshot first. The crop is
     * enlarged and drawn with only the selected region's own
     * main-grid labels (D3:H7 shows columns D-H, rows 3-7) —
     * no sub-grid, so the model names a plain main cell.
     */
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
            // Fit the standard screenshot width (784), cap height at
            // the 1568 long-edge ceiling so a tall narrow area stays
            // sendable without a second shrink in ImageStore.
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
        // Exact endpoints; speed on the way varies per attempt
        // inside the recorded range (Duy, 19/12/2026).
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

    /**
     * Poll for one real virtual-screen frame up to
     * [VIRTUAL_FRAME_WAIT_MS] (~6s, Duy 19/12/2026): the old
     * 10x100ms poll gave up before a slow first frame arrived.
     * Invalidates periodically to prompt the WebView to draw into
     * the presentation; returns null only at the cap.
     */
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

    /**
     * Save bounded tab state before discard (or for process
     * restart). Bounded saving first: WebViewCompat.saveState
     * with a size limit drops the history entries furthest
     * from the current one until the state fits. That API is
     * newer than the bundled androidx.webkit, so it is reached
     * reflectively and only when the platform reports the
     * SAVE_STATE feature; otherwise plain WebView.saveState
     * is size-checked after the fact and dropped whole when
     * over the cap. Either way the result is bounded, and a
     * tab whose state cannot be kept still restores from its
     * URL + scroll.
     */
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
                // Destroyed while capturing: evaluateJs may have
                // recreated a zombie WebView in this dead driver.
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
        // History is back; the current entry loads like a reload.
        // A load error here is the page's own error, reported in
        // place — never a reason to load the URL a second time.
        val load = awaitLoad(deferred, state.url)
        return TabRestoreOutcome(true, load.error)
    }

    /** Reflective WebViewCompat.saveState(wv, bundle, maxBytes, includeForward). */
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

    /** JS for [tapTargetAt]: relative point -> visual-viewport CSS point -> hit element's label. */
    private fun tapTargetJs(x: Int, y: Int): String = """
        (function() {
          var vv = window.visualViewport;
          var px = (vv ? vv.offsetLeft : 0) + $x / 1000 * (vv ? vv.width : window.innerWidth);
          var py = (vv ? vv.offsetTop : 0) + $y / 1000 * (vv ? vv.height : window.innerHeight);
          var el = document.elementFromPoint(px, py);
          var interactive = el ? el.closest('a,button,input,select,textarea,[role="button"],[role="link"],label') : null;
          if (!interactive) {
            var els = document.querySelectorAll('a,button,input,select,textarea,[role="button"],[role="link"],label');
            var best = null, bestD = 1e9, secondD = 1e9;
            for (var i = 0; i < els.length; i++) {
              var cand = els[i], r = cand.getBoundingClientRect();
              if (r.width <= 0 || r.height <= 0 || cand.disabled) continue;
              var cx = r.x + r.width / 2, cy = r.y + r.height / 2;
              var d = Math.hypot(px - cx, py - cy);
              if (d < bestD) { secondD = bestD; bestD = d; best = cand; }
              else if (d < secondD) { secondD = d; }
            }
            if (best && bestD <= 12 && (secondD > 12 || secondD >= bestD + 8)) {
              el = best; interactive = best;
            }
          }
          if (!el) return JSON.stringify({ label: '', locked: false });
          var hit = interactive || el;
          var control = hit;
          if (hit.tagName === 'LABEL') {
            control = hit.control ||
              hit.querySelector('input,select,textarea,[contenteditable]') || hit;
          }
          ${SensitiveFieldClassifier.jsFunction("__tovSensitive")}
          var label = hit.getAttribute('aria-label') || hit.getAttribute('title') || '';
          if (!label && hit.tagName === 'INPUT') {
            var t = (hit.getAttribute('type') || 'text').toLowerCase();
            if (t === 'submit' || t === 'button') label = hit.value || '';
            else label = __tovFieldLabel(hit);
          }
          // Only an interactive element's own text is its label; a
          // tap on plain page area must not inherit the whole block's
          // text and trip the sensitive checkpoint by accident.
          if (!label && interactive) label = (hit.innerText || hit.textContent || '');
          label = label.replace(/\s+/g, ' ').trim().slice(0, 200);
          // Chunk 3 action-safety context: role/type, form
          // destination (host + path only), money nearby, and
          // same-form field kinds. No field value leaves here.
          var form = control.form || (control.closest ? control.closest('form') : null);
          var formAction = '';
          if (form) {
            try {
              var u = new URL(form.action || location.href, location.href);
              formAction = u.host + u.pathname;
            } catch (e) {}
          }
          var kinds = [];
          if (form) {
            var fields = form.querySelectorAll('input,textarea,select');
            for (var fi = 0; fi < fields.length && fi < 100; fi++) {
              var f = fields[fi];
              var ft = (f.getAttribute('type') || '').toLowerCase();
              var fac = (f.getAttribute('autocomplete') || '').toLowerCase();
              var kind = __tovSensitive(f) || 'ordinary';
              if (kind === 'ordinary' &&
                  (ft === 'email' || ft === 'tel' ||
                   fac.split(/\s+/).indexOf('username') !== -1 ||
                   fac.split(/\s+/).indexOf('email') !== -1)) {
                kind = 'personal';
              }
              if (kinds.indexOf(kind) === -1) kinds.push(kind);
            }
          }
          var scopeText = '';
          try {
            scopeText = ((form || hit).innerText || '').slice(0, 2000);
          } catch (e) {}
          var amountMatch = scopeText.match(/(?:[$\u20ac\u00a3\u00a5]|USD|EUR|GBP|VND|VN\u0110|\u0111)\s?[\d][\d.,]*|[\d][\d.,]*\s?(?:[$\u20ac\u00a3\u00a5]|USD|EUR|GBP|VND|VN\u0110|\u0111)\b/i);
          var hitType = control.tagName === 'INPUT'
            ? (control.getAttribute('type') || 'text').toLowerCase()
            : control.tagName.toLowerCase();
          var hitRole = (control.getAttribute('role') || '').toLowerCase();
          if (!hitRole) {
            hitRole = control.tagName === 'A' ? 'link'
              : (control.tagName === 'BUTTON' || hitType === 'submit' ||
                 hitType === 'button') ? 'button' : '';
          }
          return JSON.stringify({ label: label, locked: __tovSensitive(control) !== null,
            sensitiveKind: __tovSensitive(control),
            placeholder: control.getAttribute('placeholder') || '',
            fieldName: control.getAttribute('name') || '',
            fieldId: control.id || '',
            ariaLabel: control.getAttribute('aria-label') || '',
            role: hitRole, type: hitType,
            autocomplete: (control.getAttribute('autocomplete') || '').toLowerCase(),
            formAction: formAction,
            nearbyAmount: amountMatch ? amountMatch[0].trim().slice(0, 40) : '',
            sameFormFieldKinds: kinds, inForm: !!form });
        })()
    """.trimIndent()

    private companion object {
        /**
         * Enter = Send (Duy, 22/12/2026). Dispatches the Enter
         * key events first (some composers send on keydown; a
         * cleared field means they did), then submits the form,
         * then clicks the composer's enabled Send button. Returns
         * 'no-send' instead of inserting a newline when neither
         * exists, so the caller can report the real cause.
         */
        const val ENTER_SEND_JS = """
            (function(){
              var t = document.activeElement;
              if (!t || t === document.body) return 'no-focus';
              var tag = (t.tagName || '').toLowerCase();
              var editable = t.isContentEditable || tag === 'textarea' ||
                (tag === 'input' && ['text','search','email','url','tel','password',''].indexOf((t.type||'').toLowerCase()) >= 0);
              if (!editable) return 'no-focus';
              function valueOf(el){
                if (el.isContentEditable) return (el.innerText || el.textContent || '').trim();
                return (el.value || '').trim();
              }
              var before = valueOf(t);
              ['keydown','keypress','keyup'].forEach(function(type){
                t.dispatchEvent(new KeyboardEvent(type,{
                  key:'Enter', code:'Enter', keyCode:13, which:13,
                  bubbles:true, cancelable:true
                }));
              });
              if (before && !valueOf(t)) return 'sent-by-enter';
              var form = t.form || (t.closest ? t.closest('form') : null);
              if (form) {
                if (form.requestSubmit) form.requestSubmit(); else form.submit();
                return 'submitted';
              }
              function labelOf(el){
                return ((el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title'))) ||
                  el.innerText || el.textContent || el.value || '')
                  .replace(/\s+/g,' ').trim().toLowerCase();
              }
              function isSend(el){
                if (!el || el.disabled) return false;
                if (el.getAttribute && el.getAttribute('aria-disabled') === 'true') return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var st = window.getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden') return false;
                if ((el.type || '').toLowerCase() === 'submit') return true;
                var label = labelOf(el);
                return label === 'send' || label === 'send message' ||
                  label === 'submit' || label.indexOf('send ') === 0 ||
                  label === 'gửi' || label === 'gửi tin nhắn';
              }
              var selector = 'button, [role="button"], input[type="submit"], input[type="button"]';
              var node = t;
              for (var depth = 0; depth < 8 && node; depth++) {
                node = node.parentElement;
                if (!node || !node.querySelectorAll) break;
                var near = node.querySelectorAll(selector);
                for (var i = 0; i < near.length; i++) {
                  if (isSend(near[i])) { near[i].click(); return 'clicked-send'; }
                }
              }
              var all = document.querySelectorAll(selector);
              var found = null, count = 0;
              for (var j = 0; j < all.length; j++) {
                if (isSend(all[j])) { found = all[j]; count++; }
              }
              if (count === 1 && found) { found.click(); return 'clicked-send'; }
              return 'no-send';
            })()
        """

        /**
         * Resolves a distiller selector: ' >>> ' segments cross open
         * shadow roots / same-origin iframes, a trailing
         * ::tov-nth(n) picks the nth identical selector (duplicate
         * cards). Returns the element or null.
         */

        /**
         * Main gated media at page open: playing-but-muted (the
         * tap-to-unmute gate), or a large paused-at-start player.
         * Tags it #__tov_auto_media for the tap chain. Small or
         * below-fold media and ended media are left alone.
         */
        const val FIND_GATED_MEDIA_JS = """
            (function(){
              var media = document.querySelectorAll('video,audio');
              var best = null, bestScore = -1, anyPlaying = false;
              for (var i = 0; i < media.length; i++) {
                var el = media[i];
                if (el.ended) continue;
                if (!el.paused && !el.muted) { anyPlaying = true; continue; }
                var r = el.getBoundingClientRect();
                var vw = window.innerWidth, vh = window.innerHeight;
                var visW = Math.max(0, Math.min(r.right, vw) - Math.max(r.left, 0));
                var visH = Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
                var visArea = visW * visH;
                if (visArea <= 0) continue;
                var gated = (!el.paused && el.muted) ||
                  (el.paused && el.currentTime < 2 &&
                   (el.currentSrc || el.src) &&
                   (el.tagName === 'AUDIO' || visArea >= vw * vh * 0.08));
                if (!gated) continue;
                var score = visArea + (!el.paused ? vw * vh : 0);
                if (score > bestScore) { bestScore = score; best = el; }
              }
              if (!best) return anyPlaying ? 'playing' : 'none';
              best.id = '__tov_auto_media';
              return 'gated';
            })()
        """

        const val RESOLVE_JS = """
            function __tovResolve(sel) {
              var parts = sel.split(' >>> ');
              var root = document;
              var el = null;
              for (var i = 0; i < parts.length; i++) {
                var part = parts[i];
                var nth = 0;
                var m = part.match(/::tov-nth\((\d+)\)$/);
                if (m) { nth = parseInt(m[1], 10); part = part.slice(0, m.index); }
                var found = root.querySelectorAll(part);
                el = found[nth] || null;
                if (!el) return null;
                if (i < parts.length - 1) {
                  root = el.shadowRoot || el.contentDocument || null;
                  if (!root) return null;
                }
              }
              return el;
            }
        """

        /**
         * Viewport metrics + visible sensitive fields holding a value,
         * for screenshot masking (C2), plus sideways scroll, document
         * width and the count of viewport images still loading for
         * screenshot readiness/diagnostics. Same sensitive detection
         * as the distiller; only geometry and counts leave the page,
         * never a value or page content.
         */
        val SCREENSHOT_METRICS_JS: String = """
            (function() {
              ${SensitiveFieldClassifier.jsFunction("sensitive")}
              function hasValue(el) {
                if (el.isContentEditable) return !!(el.innerText || '').trim();
                return !!el.value;
              }
              var rects = [];
              var uninspectable = 0;
              // Top document, open shadow roots and same-origin
              // iframes (rect offset by the frame's own rect).
              // Cross-origin frames and closed shadow roots cannot
              // be inspected; visible cross-origin frames are
              // counted so the caption can state the limit.
              function collect(root, offsetX, offsetY, depth) {
                if (!root || depth > 4) return;
                var fields;
                try {
                  fields = root.querySelectorAll(
                    'input,textarea,select,[contenteditable]:not([contenteditable="false"])');
                } catch (e) { return; }
                for (var i = 0; i < fields.length; i++) {
                  var el = fields[i];
                  if (sensitive(el) === null || !hasValue(el)) continue;
                  var r = el.getBoundingClientRect();
                  if (r.width <= 0 || r.height <= 0) continue;
                  var x = r.x + offsetX, y = r.y + offsetY;
                  if (y + r.height <= 0 || y >= window.innerHeight) continue;
                  if (x + r.width <= 0 || x >= window.innerWidth) continue;
                  var cs = window.getComputedStyle(el);
                  if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                  rects.push({ x: x, y: y, w: r.width, h: r.height });
                }
                var all;
                try { all = root.querySelectorAll('*'); } catch (e) { return; }
                for (var j = 0; j < all.length && j < 3000; j++) {
                  var host = all[j];
                  if (host.shadowRoot) collect(host.shadowRoot, offsetX, offsetY, depth + 1);
                  if (host.tagName === 'IFRAME') {
                    var fr = host.getBoundingClientRect();
                    var visible = fr.width > 0 && fr.height > 0 &&
                      fr.bottom > 0 && fr.top < window.innerHeight &&
                      fr.right > 0 && fr.left < window.innerWidth;
                    var doc = null;
                    try { doc = host.contentDocument; } catch (e) { doc = null; }
                    if (doc) {
                      collect(doc, offsetX + fr.x, offsetY + fr.y, depth + 1);
                    } else if (visible) {
                      uninspectable++;
                    }
                  }
                }
              }
              collect(document, 0, 0, 0);
              // Images inside the viewport still loading: the
              // screenshot readiness criterion (Duy, 17/12/2026).
              // Whiteness proves nothing — many sites are white —
              // but a thumbnail slot whose image has not arrived
              // is exactly the blank region in the defect. Broken
              // images (complete, no pixels) are settled: waiting
              // cannot fix them, so they do not count. A lazy
              // placeholder with a pending data-src counts.
              var imgLoading = 0;
              var imgs = document.images;
              for (var j = 0; j < imgs.length; j++) {
                var img = imgs[j];
                var pending = !img.complete &&
                  !!(img.currentSrc || img.getAttribute('src') ||
                     img.getAttribute('srcset'));
                if (!pending && !img.currentSrc &&
                    (img.getAttribute('data-src') ||
                     img.getAttribute('data-srcset'))) {
                  pending = true;
                }
                if (!pending) continue;
                var ir = img.getBoundingClientRect();
                if (ir.width <= 0 || ir.height <= 0) continue;
                if (ir.bottom <= 0 || ir.top >= window.innerHeight) continue;
                if (ir.right <= 0 || ir.left >= window.innerWidth) continue;
                imgLoading++;
              }
              var vv = window.visualViewport;
              var de = document.documentElement;
              return JSON.stringify({
                w: window.innerWidth, h: window.innerHeight,
                dpr: window.devicePixelRatio || 1,
                scale: vv ? vv.scale : 1,
                scrollX: window.scrollX || 0,
                scrollY: window.scrollY || 0,
                docW: de ? de.scrollWidth : window.innerWidth,
                imgLoading: imgLoading,
                uninspectableFrames: uninspectable,
                rects: rects
              });
            })()
        """

        /** Safe effect probe: no field values, no file names. */
        const val SCROLL_POSITION_JS = """
            (function() {
              var de = document.documentElement;
              return JSON.stringify({
                x: Math.round(window.scrollX || 0),
                y: Math.round(window.scrollY || 0),
                vw: window.innerWidth || 0,
                vh: window.innerHeight || 0,
                dw: Math.max(de ? de.scrollWidth : 0, document.body ? document.body.scrollWidth : 0),
                dh: Math.max(de ? de.scrollHeight : 0, document.body ? document.body.scrollHeight : 0)
              });
            })()
        """

        const val ACTION_PROBE_JS = """
            (function() {
              var media = document.querySelectorAll('video,audio');
              var playing = null;
              var mediaState = null;
              var muted = null;
              var volume = null;
              if (media.length) {
                playing = false;
                var primary = media[0], primaryArea = -1;
                for (var i = 0; i < media.length; i++) {
                  var r = media[i].getBoundingClientRect();
                  var area = Math.max(0, r.width) * Math.max(0, r.height);
                  if (!media[i].paused && !media[i].ended) { primary = media[i]; playing = true; break; }
                  if (area > primaryArea) { primaryArea = area; primary = media[i]; }
                }
                mediaState = primary.error ? 'error'
                  : (primary.networkState === 3 ||
                     (!primary.currentSrc && !primary.src && primary.readyState === 0)
                    ? 'not initialized'
                    : (primary.ended ? 'ended'
                      : (!primary.paused && primary.readyState >= 2 ? 'playing'
                        : (!primary.paused || primary.readyState < 2 ? 'loading' : 'paused'))));
                playing = mediaState === 'playing';
                muted = !!primary.muted;
                volume = (typeof primary.volume === 'number' && isFinite(primary.volume))
                  ? Math.round(primary.volume * 100) : null;
              }
              var a = document.activeElement;
              var focus = '';
              if (a && a !== document.body) {
                focus = (a.getAttribute('aria-label') || a.getAttribute('placeholder') ||
                  a.tagName || '').toString().slice(0, 60);
              }
              var files = 0;
              var inputs = document.querySelectorAll('input[type=file]');
              for (var j = 0; j < inputs.length; j++) {
                if (inputs[j].files) files += inputs[j].files.length;
              }
              return JSON.stringify({ playing: playing, mediaState: mediaState,
                muted: muted, volume: volume, fullscreen: !!document.fullscreenElement,
                focus: focus, files: files,
                scrollX: Math.round(window.scrollX || 0), scrollY: Math.round(window.scrollY || 0) });
            })()
        """

        /** Fresh viewport metrics for placing a real tap (C4). */
        const val VIEWPORT_METRICS_JS = """
            (function() {
              var vv = window.visualViewport;
              return JSON.stringify({
                w: window.innerWidth, h: window.innerHeight,
                dpr: window.devicePixelRatio || 1,
                scale: vv ? vv.scale : 1
              });
            })()
        """

        /** 1x1 transparent GIF returned for blocked images. */
        val TRANSPARENT_GIF: ByteArray = android.util.Base64.decode(
            "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",
            android.util.Base64.DEFAULT,
        )

        const val SCROLL_CAPTURE_JS =
            "(function(){return JSON.stringify({x:Math.round(window.scrollX||0)," +
                "y:Math.round(window.scrollY||0),fields:[]});})()"

        /**
         * Ordinary form values for discard/restore. A form
         * holding any sensitive field contributes nothing;
         * values are capped per field and in
         * count, and the whole JSON is size-bounded again in
         * Kotlin. In-memory only — never written to disk.
         */
        val FORM_AND_SCROLL_CAPTURE_JS: String = """
            (function(){try{
              ${SensitiveFieldClassifier.jsFunction("__tovSensitive")}
              function esc(id){return (window.CSS&&CSS.escape)?CSS.escape(id):id.replace(/[^a-zA-Z0-9_-]/g,'\\$&');}
              function path(el){var parts=[];var n=el;
                while(n&&n.nodeType===1&&parts.length<8){
                  var tag=n.tagName.toLowerCase();
                  if(n.id){parts.unshift(tag+'#'+esc(n.id));break;}
                  var p=n.parentElement;
                  if(!p){parts.unshift(tag);break;}
                  var i=1,s=n;
                  while((s=s.previousElementSibling)!=null){if(s.tagName===n.tagName)i++;}
                  parts.unshift(tag+':nth-of-type('+i+')');n=p;}
                return parts.join('>');}
              var els=document.querySelectorAll(
                'input,textarea,select,[contenteditable]:not([contenteditable="false"])');
              var groups=[];
              function groupFor(el){
                var f=el.form||(el.closest?el.closest('form'):null);
                for(var i=0;i<groups.length;i++){
                  if(groups[i].form===f)return groups[i];
                }
                var g={form:f,sensitive:false,items:[]};
                groups.push(g);return g;
              }
              for(var k=0;k<els.length;k++){
                var g=groupFor(els[k]);
                if(__tovSensitive(els[k])!==null)g.sensitive=true;
                g.items.push(els[k]);
              }
              var out=[];
              for(var gi=0;gi<groups.length&&out.length<100;gi++){
                if(groups[gi].sensitive)continue;
                var items=groups[gi].items;
                for(var j=0;j<items.length&&out.length<100;j++){
                  var el=items[j];
                  if(el.isContentEditable)continue;
                  var type=(el.type||'').toLowerCase();
                  if(type==='password'||type==='hidden'||type==='file'||
                     type==='submit'||type==='button'||type==='reset'||
                     type==='image')continue;
                  var item={s:path(el)};
                  if(type==='checkbox'||type==='radio'){item.c=!!el.checked;}
                  else if(el.tagName==='SELECT'){item.v=el.value;}
                  else{if(!el.value)continue;item.v=String(el.value).slice(0,2000);}
                  out.push(item);
                }
              }
              return JSON.stringify({x:Math.round(window.scrollX||0),
                y:Math.round(window.scrollY||0),fields:out});
            }catch(e){return JSON.stringify({
              x:Math.round(window.scrollX||0),
              y:Math.round(window.scrollY||0),fields:[]});}})()
        """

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
