package com.example.byokchat.browser

import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

const val LOAD_TIMEOUT_MS = 30_000L
internal const val SCREENSHOT_ATTEMPTS = 6
internal const val VIRTUAL_FRAME_WAIT_MS = 6_000L
internal const val SCREENSHOT_RETRY_MS = 350L
internal const val SCROLL_SETTLE_MS = 500L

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
