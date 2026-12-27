package com.example.byokchat.browser

import android.os.Bundle
import android.os.Parcel
import android.view.ViewGroup
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun WebViewDriver.actionProbeImpl(): ActionProbe = try {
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

internal fun WebViewDriver.popupWebViewImpl(): WebView? =
    runCatching { getOrCreate() }.getOrNull()

internal suspend fun WebViewDriver.destroyImpl() {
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

internal fun WebViewDriver.downloadCookieHeaderImpl(url: String): String? =
    runCatching {
        IncognitoProfiles.cookieManager(profileName)?.getCookie(url)
    }.getOrNull()

internal fun WebViewDriver.storeDownloadCookiesImpl(url: String, setCookies: List<String>) {
    val manager = IncognitoProfiles.cookieManager(profileName) ?: return
    setCookies.forEach { header ->
        runCatching { manager.setCookie(url, header) }
    }
    runCatching { manager.flush() }
}

internal fun WebViewDriver.applyRestoredScrollAndFormImpl(state: SavedTabState) {
    pendingRestoredState = state
}

internal suspend fun WebViewDriver.saveTabStateImpl(includeForm: Boolean): SavedTabState? {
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

internal suspend fun WebViewDriver.restoreTabStateImpl(state: SavedTabState): TabRestoreOutcome {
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

internal fun WebViewDriver.saveStateBounded(wv: WebView, bundle: Bundle): Boolean {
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

internal fun WebViewDriver.marshalBundle(bundle: Bundle): ByteArray? {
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

internal fun WebViewDriver.unmarshalBundle(bytes: ByteArray): Bundle? {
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
