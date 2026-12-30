package com.example.byokchat.browser

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView

internal fun WebViewDriver.beginAgentInput() {
    if (keyboardGate.beginAgentAction()) hideKeyboardForAgent()
}

internal fun WebViewDriver.setKeyboardLockedImpl(locked: Boolean) {
    if (keyboardGate.setLocked(locked)) hideKeyboardForAgent()
}

internal fun WebViewDriver.onForwardedTouchImpl() {
    keyboardGate.onForwardedTouch()
}

internal fun WebViewDriver.hideKeyboardForAgent() {
    mainHandler.post {
        runCatching {
            val wv = webView ?: return@post
            if (virtualHostedNow || !wv.isAttachedToWindow ||
                !wv.isShown || wv.windowVisibility != View.VISIBLE
            ) {
                return@post
            }
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? InputMethodManager
            imm?.hideSoftInputFromWindow(wv.windowToken, 0)
        }
    }
}

internal fun WebViewDriver.pasteFromClipboardImpl(): Boolean {
    val wv = webView ?: return false
    if (keyboardGate.isSuppressed()) return false
    return runCatching {
        wv.requestFocus()
        val now = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_CTRL_ON or
            KeyEvent.META_CTRL_LEFT_ON
        val down = KeyEvent(
            now, now, KeyEvent.ACTION_DOWN,
            KeyEvent.KEYCODE_V, 0, meta,
        )
        val up = KeyEvent(
            now, now, KeyEvent.ACTION_UP,
            KeyEvent.KEYCODE_V, 0, meta,
        )
        val downHandled = wv.dispatchKeyEvent(down)
        val upHandled = wv.dispatchKeyEvent(up)
        downHandled || upHandled
    }.getOrDefault(false)
}

internal fun WebViewDriver.onRealUserTapImpl(fx: Float, fy: Float) {
    if (!keyboardGate.onRealUserTouch()) return
    val wv = webView ?: return
    val generation = keyboardRestoreGeneration.incrementAndGet()
    restoreKeyboardAttempt(wv, fx, fy, generation, attempt = 0)
}

internal fun WebViewDriver.restoreKeyboardAttempt(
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
                if (EditableHit.shouldRestore(
                        unquoteJsResult(raw ?: ""),
                    )
                ) {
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
