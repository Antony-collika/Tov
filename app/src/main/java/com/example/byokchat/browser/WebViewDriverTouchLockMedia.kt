package com.example.byokchat.browser

import android.os.Looper
import android.view.MotionEvent
import android.webkit.WebView

internal fun WebView.restoreUserKeyboardFocusability() {
    isFocusable = true
    isFocusableInTouchMode = true
}

internal fun WebViewDriver.applyKeyboardFocusability(wv: WebView) {
    if (virtualHostedNow) return
    if (
        AgentWebSessionPolicy.shouldAllowKeyboardFocus(
            touchLocked = agentWebSessionTouchLocked,
            parkedForPlayback = parkedForPlayback,
            previewHosted = previewHosted,
            previewInteractive = previewInteractive,
        )
    ) {
        if (!wv.isFocusable || !wv.isFocusableInTouchMode) {
            wv.restoreUserKeyboardFocusability()
        }
    } else {
        if (wv.isFocusable) wv.isFocusable = false
        if (wv.isFocusableInTouchMode) wv.isFocusableInTouchMode = false
        if (wv.hasFocus()) wv.clearFocus()
    }
}

internal fun WebViewDriver.setAgentWebSessionTouchLockedImpl(locked: Boolean) {
    agentWebSessionTouchLocked = locked
    val wv = webView ?: return
    if (Looper.myLooper() == Looper.getMainLooper()) {
        applyKeyboardFocusability(wv)
    } else {
        mainHandler.post { webView?.let { applyKeyboardFocusability(it) } }
    }
}

internal fun WebViewDriver.onUserWebTouch(event: MotionEvent) {
    val wv = webView ?: return
    if (previewHosted && !previewInteractive) {
        applyKeyboardFocusability(wv)
        return
    }
    if (agentTouchActive || agentWebSessionTouchLocked) {
        if (agentWebSessionTouchLocked) applyKeyboardFocusability(wv)
        return
    }
    if (
        AgentWebSessionPolicy.shouldRequestUserKeyboardFocus(
            agentTouchActive = agentTouchActive,
            touchLocked = agentWebSessionTouchLocked,
            actionDown = event.actionMasked == MotionEvent.ACTION_DOWN,
            shown = wv.isShown,
            hasAndroidFocus = wv.hasFocus(),
        )
    ) {
        wv.restoreUserKeyboardFocusability()
        wv.requestFocus()
    }
}

internal fun WebViewDriver.trackUserMediaTouch(event: MotionEvent) {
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

internal fun WebViewDriver.userMediaTouchJs(fx: Float, fy: Float): String =
    JsAssets.fill(
        "js/user-media-touch.js",
        "fx" to (fx).toString(),
        "fy" to (fy).toString(),
    ).trimIndent()
