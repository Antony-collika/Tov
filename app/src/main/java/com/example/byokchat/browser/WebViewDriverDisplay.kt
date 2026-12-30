package com.example.byokchat.browser

import android.os.Looper
import android.view.KeyEvent
import android.webkit.WebView
import androidx.webkit.WebViewCompat

internal fun WebViewDriver.setMediaAutoplayPolicyImpl(policy: MediaAutoplayPolicy) {
    mediaAutoplayPolicy = policy
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        applyMutedAutoplay(wv)
    } else {
        wv.post { applyMutedAutoplay(wv) }
    }
}

internal fun WebViewDriver.applyMutedAutoplay(wv: WebView) {
    if (mutedAutoplayApplied == (wv to mediaAutoplayPolicy)) return
    mutedAutoplayApplied = wv to mediaAutoplayPolicy
    wv.settings.mediaPlaybackRequiresUserGesture = false
    if (mediaAutoplayPolicy == MediaAutoplayPolicy.MUTED_ONLY) {
        if (documentStartSupported && mutedAutoplayHandler == null) {
            mutedAutoplayHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv, CloudflareChallenge.guarded(MutedAutoplay.INSTALL_JS),
                    setOf("*"),
                )
            }.getOrNull()
        }
        runCatching {
            wv.evaluateJavascript(
                CloudflareChallenge.guarded(MutedAutoplay.INSTALL_JS), null,
            )
        }
    } else {
        runCatching { mutedAutoplayHandler?.remove() }
        mutedAutoplayHandler = null
        runCatching { wv.evaluateJavascript(MutedAutoplay.DISABLE_JS, null) }
    }
}

internal fun WebViewDriver.dispatchMediaKeyImpl(keyCode: Int) {
    val wv = webView ?: return
    val send = {
        runCatching { wv.evaluateJavascript(MutedAutoplay.GESTURE_JS, null) }
        wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) send()
    else wv.post { send() }
}

internal fun WebViewDriver.applyDisplaySettings() {
    webView?.let { applyDisplaySettings(it) }
}

internal fun WebViewDriver.applyOverflowGuard(wv: WebView) {
    if (overflowGuardApplied == (wv to desktopSite)) return
    overflowGuardApplied = wv to desktopSite
    if (!desktopSite) {
        if (documentStartSupported && overflowGuardHandler == null) {
            overflowGuardHandler = runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    CloudflareChallenge.guarded(
                        HorizontalOverflowGuard.INSTALL_JS,
                    ),
                    setOf("*"),
                )
            }.getOrNull()
        }
        runCatching {
            wv.evaluateJavascript(
                CloudflareChallenge.guarded(
                    HorizontalOverflowGuard.INSTALL_JS,
                ), null,
            )
        }
    } else {
        runCatching { overflowGuardHandler?.remove() }
        overflowGuardHandler = null
        runCatching {
            wv.evaluateJavascript(HorizontalOverflowGuard.REMOVE_JS, null)
        }
    }
}

internal fun WebViewDriver.applyViewportScript(wv: WebView) {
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
                    CloudflareChallenge.guarded(
                        BrowserViewport.script(desktopSite, forceEnableZoom),
                    ),
                    setOf("*"),
                )
            }.getOrNull()
        }
    }
    runCatching {
        wv.evaluateJavascript(
            CloudflareChallenge.guarded(
                BrowserViewport.script(desktopSite, forceEnableZoom),
            ), null,
        )
    }
}

internal fun WebViewDriver.applyDisplaySettings(wv: WebView) {
    wv.settings.textZoom = textZoom.coerceIn(50, 300)
    wv.settings.userAgentString =
        UserAgents.resolve(userAgentChoice, desktopSite, defaultUserAgent)
    wv.settings.loadWithOverviewMode = true
    wv.settings.useWideViewPort = true
    applyOverflowGuard(wv)
    applyViewportScript(wv)
}
