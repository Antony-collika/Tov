package com.example.byokchat.browser

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal suspend fun WebViewDriver.scrollImpl(direction: String, amount: Int): ScrollPosition {
    hideKeyboardForAgentWebSession()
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

internal suspend fun WebViewDriver.scrollToYImpl(targetY: Int): ScrollPosition {
    val position = readScrollPosition()
    val target = targetY.coerceIn(0, position.maxScrollY)
    val delta = target - position.scrollY
    if (delta == 0) return position
    return scroll(if (delta > 0) "down" else "up", kotlin.math.abs(delta))
}

internal suspend fun WebViewDriver.awaitScrollSettle(vertical: Boolean): ScrollPosition {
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

internal suspend fun WebViewDriver.readScrollPosition(): ScrollPosition {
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

internal suspend fun WebViewDriver.scrollStroke(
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

internal suspend fun WebViewDriver.dispatchMotionPath(
    view: WebView,
    sx: Float, sy: Float, ex: Float, ey: Float,
    profile: MotionSimulation.Profile,
) {
    hideKeyboardForAgentWebSession()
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
                val stepDelay = (profile.durationMs.toDouble() / steps *
                    jitterRandom.nextDouble(0.65, 1.35)).toLong().coerceAtLeast(1)
                delay(stepDelay)
                val rawP = profile.progress(i.toDouble() / steps)
                val p = if (i == steps) 1.0 else
                    (rawP + jitterRandom.nextDouble(-0.012, 0.012))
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
        hideKeyboardForAgentWebSession()
    }
}

internal suspend fun WebViewDriver.pressKeysImpl(keys: String) {
    hideKeyboardForAgentWebSession()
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
    if (keys.trim().equals("enter", ignoreCase = true)) {
        val result = runCatching {
            unquoteJsResult(evaluateJs(ENTER_SEND_JS))
        }.getOrNull()
        when (result) {
            "submitted", "clicked-send", "sent-by-enter" -> {
                hideKeyboardForAgentWebSession()
                return
            }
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
        }
    }
    val code = REAL_KEYS[keys.trim().lowercase()]
    if (code != null) {
        withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        hideKeyboardForAgentWebSession()
        return
    }
    evaluateJs(
        JsAssets.fill(
            "js/press-keys.js",
            "keys" to (jsString(keys)).toString(),
        ),
    )
    hideKeyboardForAgentWebSession()
}
