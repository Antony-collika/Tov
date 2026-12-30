package com.example.byokchat.browser

import android.view.MotionEvent
import android.webkit.WebView

internal fun WebView.restoreUserKeyboardFocusability() {
    isFocusable = true
    isFocusableInTouchMode = true
}

internal fun WebViewDriver.setAgentWebSessionTouchLockedImpl(locked: Boolean) {
    val wasLocked = agentWebSessionTouchLocked
    agentWebSessionTouchLocked = locked
    if (locked == wasLocked) return
    mainHandler.post {
        val wv = webView ?: return@post
        if (locked) {
            clearAndroidFocusForAgentWebSession(wv)
        } else if (
            !agentWebSessionTouchLocked && wv.isShown &&
            !parkedForPlayback && !virtualHostedNow
        ) {
            wv.restoreUserKeyboardFocusability()
        }
    }
}

internal fun WebViewDriver.hideKeyboardForAgentWebSession() {
    if (!agentWebSessionTouchLocked) return
    mainHandler.post {
        if (!agentWebSessionTouchLocked) return@post
        val wv = webView ?: return@post
        clearAndroidFocusForAgentWebSession(wv)
    }
}

internal fun WebViewDriver.clearAndroidFocusForAgentWebSession(wv: WebView) {
    if (
        AgentWebSessionPolicy.shouldClearAndroidFocusForAgent(
            touchLocked = agentWebSessionTouchLocked,
            hasAndroidFocus = wv.hasFocus(),
        )
    ) {
        wv.clearFocus()
    }
}

internal fun WebViewDriver.onUserWebTouch(event: MotionEvent) {
    val wv = webView ?: return
    val actionDownOrUp =
        event.actionMasked == MotionEvent.ACTION_DOWN ||
            event.actionMasked == MotionEvent.ACTION_UP
    if (actionDownOrUp && (agentTouchActive || agentWebSessionTouchLocked)) {
        val capturedAgentTouch = agentTouchActive
        val capturedTouchLocked = agentWebSessionTouchLocked
        mainHandler.post {
            if (
                AgentWebSessionPolicy.shouldClearAndroidFocusAfterTouch(
                    agentTouchActive = capturedAgentTouch,
                    touchLocked = capturedTouchLocked,
                    actionDownOrUp = true,
                    hasAndroidFocus = wv.hasFocus(),
                )
            ) {
                wv.clearFocus()
            }
        }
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
