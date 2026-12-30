package com.example.byokchat.browser

import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal suspend fun WebViewDriver.fillFieldImpl(selector: String, value: String): String? {
    hideKeyboardForAgentWebSession()
    suspend fun directFill(): String? {
        val direct = unquoteJsResult(evaluateJs(fillDirectJs(selector, value)))
        return when {
            direct.startsWith("{") -> runCatching {
                org.json.JSONObject(direct).optString("v")
            }.getOrNull()
            direct == "disabled" ->
                throw IllegalStateException("That field is disabled, so it cannot be filled.")
            direct == "not-found" ->
                throw IllegalStateException("Field not found on the page.")
            else -> throw IllegalStateException(
                "Could not fill the field on the page (${direct.removePrefix("error:")}).",
            )
        }
    }
    val measured = runCatching {
        org.json.JSONObject(
            unquoteJsResult(evaluateJs(fillMeasureJs(selector, scroll = true))),
        )
    }.getOrElse { e ->
        if (e is CancellationException) throw e
        throw IllegalStateException(
            "Could not measure that field on the page, so it was not " +
                "tapped or filled (${e.message ?: e.javaClass.simpleName}).",
        )
    }
    when (measured.optString("state")) {
        "direct" -> return directFill().also { hideKeyboardForAgentWebSession() }
        "disabled" ->
            throw IllegalStateException("That field is disabled, so it cannot be filled.")
        "locked" ->
            throw IllegalStateException("That field is locked, so it cannot be filled.")
        "not-found" ->
            throw IllegalStateException("Field not found on the page.")
        "ok" -> Unit
        else -> throw IllegalStateException(
            "Could not fill the field on the page " +
                "(${measured.optString("error").ifBlank { "measure failed" }}).",
        )
    }
    delay(60)
    tapTextFieldHuman(selector)
    delay(80)
    hideKeyboardForAgentWebSession()
    val prepared = unquoteJsResult(evaluateJs(fillPrepareJs(selector)))
    if (prepared == "direct") {
        return directFill().also { hideKeyboardForAgentWebSession() }
    }
    when {
        prepared == "disabled" ->
            throw IllegalStateException("That field is disabled, so it cannot be filled.")
        prepared == "not-found" ->
            throw IllegalStateException("Field not found on the page.")
        prepared.startsWith("error:") ->
            throw IllegalStateException(
                "Could not fill the field on the page (${prepared.removePrefix("error:")}).",
            )
    }
    val steps = TypingPlanner.plan(
        value,
        gapSpeedMultiplier = autoTypingGapSpeedMultiplier,
        hesitationSpeedMultiplier = autoTypingHesitationSpeedMultiplier,
        simulationEnabled = typingSimulationEnabled,
    )
    for (step in steps) {
        hideKeyboardForAgentWebSession()
        if (step.delayBeforeMs > 0) delay(step.delayBeforeMs)
        val js = when (step.action) {
            TypingAction.INSERT -> fillCharJs(selector, step.text)
            TypingAction.REPLACE_LAST ->
                fillReplaceJs(selector, step.replaces, step.text)
            TypingAction.PASTE -> fillPasteJs(selector, step.text)
        }
        val r = unquoteJsResult(evaluateJs(js))
        if (r == "not-found") {
            throw IllegalStateException(
                "The field left the page while typing, so the text was not finished. " +
                    "Re-read the page to get fresh references.",
            )
        }
        if (r.startsWith("error:")) {
            throw IllegalStateException(
                "Could not type into the field on the page (${r.removePrefix("error:")}).",
            )
        }
    }
    hideKeyboardForAgentWebSession()
    val done = unquoteJsResult(evaluateJs(fillFinishJs(selector)))
    return when {
        done.startsWith("{") -> runCatching {
            org.json.JSONObject(done).optString("v")
        }.getOrNull()
        done == "not-found" -> throw IllegalStateException("Field not found on the page.")
        else -> null
    }.also { hideKeyboardForAgentWebSession() }
}

internal suspend fun WebViewDriver.tapTextFieldHuman(selector: String) {
    hideKeyboardForAgentWebSession()
    val view = try {
        sizedWebViewOrThrow()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException(
            "The AI tab viewport has no size yet, so the text " +
                "field could not be tapped before typing. Open " +
                "the browser tab once, then try again.",
            e,
        )
    }
    repeat(3) { attempt ->
        val measured = runCatching {
            org.json.JSONObject(
                unquoteJsResult(
                    evaluateJs(fillMeasureJs(selector, scroll = false)),
                ),
            )
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            throw IllegalStateException(
                "Could not measure that text field, so it was not " +
                    "tapped before typing " +
                    "(${e.message ?: e.javaClass.simpleName}).",
            )
        }
        when (measured.optString("state")) {
            "ok" -> Unit
            "disabled" -> throw IllegalStateException(
                "That field is disabled, so it cannot be filled.",
            )
            "not-found" ->
                throw IllegalStateException("Field not found on the page.")
            else -> throw IllegalStateException(
                "That field is no longer a text field, so it was " +
                    "not tapped before typing. Re-read the page " +
                    "for fresh references.",
            )
        }
        val rect = CssRect(
            measured.optDouble("x", 0.0), measured.optDouble("y", 0.0),
            measured.optDouble("w", 0.0), measured.optDouble("h", 0.0),
        )
        val vox = measured.optDouble("vox", 0.0)
        val voy = measured.optDouble("voy", 0.0)
        val vw = measured.optDouble("vw", 0.0)
        val vh = measured.optDouble("vh", 0.0)
        val point = TextFieldTapSpec.randomSafePoint(
            rect, vox, voy, vw, vh, kotlin.random.Random,
        ) ?: throw IllegalStateException(
            "That text field is not visible in the viewport, so " +
                "it could not be tapped before typing. Scroll " +
                "it into view, then try again.",
        )
        val hit = unquoteJsResult(
            evaluateJs(fillHitJs(selector, point.x, point.y)),
        )
        if (hit != "hit") {
            if (attempt == 2) {
                throw IllegalStateException(
                    "Something on the page covers that text field, " +
                        "so a tap cannot land on it and the text " +
                        "was not typed. Dismiss what covers it, " +
                        "then try again.",
                )
            }
            return@repeat
        }
        val fx = (point.x - vox) / vw
        val fy = (point.y - voy) / vh
        agentTouchActive = true
        try {
            withContext(Dispatchers.Main) {
                if (view.width <= 0 || view.height <= 0) {
                    throw IllegalStateException(
                        "The AI tab viewport has no size yet, so " +
                            "the text field could not be tapped " +
                            "before typing.",
                    )
                }
                val px = (fx * view.width).toFloat()
                    .coerceIn(0f, (view.width - 1).toFloat())
                val py = (fy * view.height).toFloat()
                    .coerceIn(0f, (view.height - 1).toFloat())
                val sample = FingerTouchSpec.sample(
                    kotlin.random.Random,
                    view.resources.displayMetrics.density.toDouble(),
                )
                val downTime = SystemClock.uptimeMillis()
                val downAccepted = dispatchFingerTouch(
                    view, MotionEvent.ACTION_DOWN, downTime,
                    downTime, px, py, sample.contactPx,
                )
                if (downAccepted) {
                    onAgentTap?.invoke(
                        (fx * 1000).toInt().coerceIn(0, 1000),
                        (fy * 1000).toInt().coerceIn(0, 1000),
                    )
                }
                delay(sample.holdMs)
                dispatchFingerTouch(
                    view, MotionEvent.ACTION_UP, downTime,
                    SystemClock.uptimeMillis(), px, py,
                    sample.contactPx,
                )
                if (!downAccepted) {
                    throw IllegalStateException(
                        "The WebView did not accept the finger " +
                            "touch on that text field, so the " +
                            "text was not typed.",
                    )
                }
            }
        } finally {
            agentTouchActive = false
            hideKeyboardForAgentWebSession()
        }
        return
    }
}

internal fun WebViewDriver.fillMeasureJs(selector: String, scroll: Boolean): String =
    JsAssets.fill(
        "js/fill-measure.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        "scrollChunk" to if (scroll) {
            JsAssets.load("js/fill-measure-scroll.js")
        } else {
            ""
        },
    )

internal fun WebViewDriver.fillHitJs(selector: String, x: Double, y: Double): String =
    JsAssets.fill(
        "js/fill-hit.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "x" to (x).toString(),
        "y" to (y).toString(),
    )

internal fun WebViewDriver.fillPrepareJs(selector: String): String =
    JsAssets.fill(
        "js/fill-prepare.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
    )

internal fun WebViewDriver.fillDirectJs(selector: String, value: String): String =
    JsAssets.fill(
        "js/fill-direct.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
        "value" to (jsString(value)).toString(),
    )

internal fun WebViewDriver.fillCharJs(selector: String, ch: String): String =
    JsAssets.fill(
        "js/fill-char.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "ch" to (jsString(ch)).toString(),
    )

internal fun WebViewDriver.fillReplaceJs(selector: String, base: String, final: String): String =
    JsAssets.fill(
        "js/fill-replace.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "base" to (jsString(base)).toString(),
        "final" to (jsString(final)).toString(),
    )

internal fun WebViewDriver.fillPasteJs(selector: String, text: String): String =
    JsAssets.fill(
        "js/fill-paste.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "text" to (jsString(text)).toString(),
    )

internal fun WebViewDriver.fillFinishJs(selector: String): String =
    JsAssets.fill(
        "js/fill-finish.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
    )

internal suspend fun WebViewDriver.fillSavedLoginFieldImpl(selector: String, value: String) {
    val result = unquoteJsResult(
        evaluateJs(fillSavedLoginJs(selector, value)),
    )
    when (result) {
        "ok" -> Unit
        "not-found" -> throw IllegalStateException(
            "Field not found on the page.",
        )
        "disabled" -> throw IllegalStateException(
            "That field is disabled, so it cannot be filled.",
        )
        else -> throw IllegalStateException(
            "Could not fill the field on the page.",
        )
    }
}

internal fun WebViewDriver.fillSavedLoginJs(selector: String, value: String): String =
    JsAssets.fill(
        "js/fill-saved-login.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
        "value" to (jsString(value)).toString(),
    )

internal suspend fun WebViewDriver.selectOptionsImpl(selector: String, values: List<String>) {
    hideKeyboardForAgentWebSession()
    val valuesJson = values.joinToString(",", "[", "]") { jsString(it) }
    val result = evaluateJs(
        JsAssets.fill(
            "js/select-options.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            "valuesJson" to (valuesJson).toString(),
        ),
    )
    val r = unquoteJsResult(result)
    when {
        r == "ok" -> Unit
        r == "locked" -> throw IllegalStateException("That field is locked, so it cannot be changed.")
        r == "disabled" -> throw IllegalStateException("That dropdown is disabled, so it cannot be changed.")
        r.startsWith("invalid:") -> {
            val parts = r.removePrefix("invalid:").split("|", limit = 2)
            throw IllegalStateException(
                "Option \"${parts[0]}\" is not in this dropdown. " +
                    "Valid options: ${parts.getOrElse(1) { "" }}.",
            )
        }
        else -> throw IllegalStateException("Dropdown not found on the page.")
    }
    hideKeyboardForAgentWebSession()
}
