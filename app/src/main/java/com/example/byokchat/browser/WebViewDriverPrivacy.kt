package com.example.byokchat.browser

import android.os.Looper
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewCompat

internal fun WebViewDriver.strictFor(url: String): Boolean = PrivacyPolicy.effectiveStrict(
    privacyMode, AddressInput.hostOf(url), strictWhitelistProvider(),
)

internal fun WebViewDriver.applySitePrivacy(wv: WebView, url: String) {
    val strict = strictFor(url)
    runCatching {
        wv.settings.mixedContentMode = if (strict) {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        } else {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
    }
    val challenge = CloudflareChallenge.isChallengeUrl(url)
    runCatching {
        val cookies = IncognitoProfiles.cookieManager(profileName)
        cookies?.setAcceptCookie(true)
        cookies?.setAcceptThirdPartyCookies(
            wv, challenge || (!blockThirdPartyCookies && !strict),
        )
    }
}

internal fun WebViewDriver.applyPrivacySettings() {
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        applyPrivacySettings(wv)
    } else {
        wv.post { applyPrivacySettings(wv) }
    }
}

internal fun WebViewDriver.applyPrivacySettings(wv: WebView) {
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
                wv,
                CloudflareChallenge.guarded(PrivacyPolicy.gpcScript(whitelist)),
                setOf("*"),
            )
        }.getOrNull()
        gpcKey = key
    } else if (key == null && gpcHandler != null) {
        runCatching { gpcHandler?.remove() }
        gpcHandler = null
        gpcKey = null
    }
}

internal fun WebViewDriver.clearHistory() {
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        runCatching { wv.clearHistory() }
    } else {
        wv.post { runCatching { wv.clearHistory() } }
    }
}

internal fun WebViewDriver.tabUnderOrigin(hasGesture: Boolean): GestureOrigin = when {
    agentTouchActive -> GestureOrigin.AGENT
    hasGesture -> GestureOrigin.USER
    else -> GestureOrigin.NONE
}

internal fun WebViewDriver.tabUnderGestureAtMs(): Long? =
    lastUserTouchAtMs.takeIf { it > 0L && !agentTouchActive }
