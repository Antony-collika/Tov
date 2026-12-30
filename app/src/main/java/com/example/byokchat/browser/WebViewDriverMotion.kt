package com.example.byokchat.browser

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun WebViewDriver.captureMotionTouch(event: MotionEvent) {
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
            motionSamples = motionSamples.filterIndexed { i, _ -> i % 2 == 0 }
                .toMutableList()
        }
    }
}

internal fun WebViewDriver.sampleOf(event: MotionEvent, view: WebView): RawTouchSample {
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

internal suspend fun WebViewDriver.tapRelativePointImpl(x: Int, y: Int) {
    hideKeyboardForAgentWebSession()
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
        hideKeyboardForAgentWebSession()
    }
}

internal suspend fun WebViewDriver.replayMotionImpl(plan: PlannedMotion) {
    hideKeyboardForAgentWebSession()
    val view = sizedWebViewOrThrow()
    agentTouchActive = true
    try {
        withContext(Dispatchers.Main) {
            if (view.width <= 0 || view.height <= 0) throw noViewportSizeError()
            var downTime = SystemClock.uptimeMillis()
            val replayStart = SystemClock.uptimeMillis()
            plan.frames.forEach { frame ->
                val wait = replayStart + frame.atMs - SystemClock.uptimeMillis()
                if (wait > 0) delay(wait)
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
        hideKeyboardForAgentWebSession()
    }
}

internal fun WebViewDriver.dispatchMotionFrame(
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

internal fun WebViewDriver.dispatchFingerTouch(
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

internal suspend fun WebViewDriver.autoCatchPoint(x: Int, y: Int): Pair<Int, Int> = try {
    val r = org.json.JSONObject(unquoteJsResult(evaluateJs(autoCatchJs(x, y))))
    if (r.optBoolean("caught", false)) {
        r.optInt("x", x).coerceIn(0, 1000) to r.optInt("y", y).coerceIn(0, 1000)
    } else x to y
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    x to y
}

internal fun WebViewDriver.autoCatchJs(x: Int, y: Int): String =
    JsAssets.fill(
        "js/auto-catch.js",
        "x" to (x).toString(),
        "y" to (y).toString(),
        "radiusDp" to (AutoCatch.RADIUS_DP).toString(),
        "clearMarginDp" to (AutoCatch.CLEAR_MARGIN_DP).toString(),
    ).trimIndent()

internal suspend fun WebViewDriver.tapTargetAtImpl(x: Int, y: Int): TapTarget {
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

internal suspend fun WebViewDriver.probeRefElementImpl(selector: String): RefElementProbe {
    val js = JsAssets.fill(
        "js/probe-ref-element.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
    )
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

internal suspend fun WebViewDriver.focusedFieldImpl(): FieldIdentity? {
    val js = JsAssets.fill(
        "js/focused-field.js",
        "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
    )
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

internal fun WebViewDriver.noViewportSizeError() = IllegalStateException(
    "The AI tab viewport has no size yet, so the coordinate tap was not sent. " +
        "Click by ref instead; do not ask the user to open or switch tabs.",
)

internal suspend fun WebViewDriver.sizedWebViewOrThrow(): WebView {
    ensureViewport()
    return withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        if (wv.width <= 0 || wv.height <= 0) throw noViewportSizeError()
        wv
    }
}

internal suspend fun WebViewDriver.dragRelativePointImpl(fromX: Int, fromY: Int, toX: Int, toY: Int) {
    val view = sizedWebViewOrThrow()
    fun px(x: Int, size: Int) = relativePointToViewPx(x, size.toDouble()).coerceIn(0.0, (size - 1).toDouble()).toFloat()
    dispatchMotionPath(
        view,
        px(fromX, view.width), px(fromY, view.height),
        px(toX, view.width), px(toY, view.height),
        MotionSimulation.dragProfile(kotlin.random.Random, view.resources.displayMetrics.density.toDouble()),
    )
}

internal suspend fun WebViewDriver.swipeRelativePointImpl(x: Int, y: Int, direction: String) {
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

internal fun WebViewDriver.tapTargetJs(x: Int, y: Int): String =
    JsAssets.fill(
        "js/tap-target.js",
        "x" to (x).toString(),
        "y" to (y).toString(),
        "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
    ).trimIndent()
