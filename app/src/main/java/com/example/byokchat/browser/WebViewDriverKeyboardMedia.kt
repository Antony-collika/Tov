package com.example.byokchat.browser

import android.content.Context
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView

internal fun WebViewDriver.beginAgentInput() {
    if (keyboardGate.isLocked()) hideKeyboardForAgent()
}

internal fun WebViewDriver.setKeyboardLockedImpl(locked: Boolean) {
    val wasLocked = keyboardGate.isLocked()
    if (keyboardGate.setLocked(locked)) hideKeyboardForAgent()
    if (wasLocked && !locked) restartInputAfterUnlock()
}

internal fun WebViewDriver.restartInputAfterUnlock() {
    mainHandler.post {
        runCatching {
            val wv = webView ?: return@post
            if (!wv.isFocused) return@post
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            imm?.restartInput(wv)
        }
    }
}

internal fun WebViewDriver.hideKeyboardForAgent() {
    mainHandler.post {
        runCatching {
            val wv = webView ?: return@post
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            imm?.hideSoftInputFromWindow(wv.windowToken, 0)
        }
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
