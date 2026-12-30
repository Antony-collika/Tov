package com.example.byokchat.browser

import com.example.byokchat.tools.DistilledPage
import com.example.byokchat.tools.WebDomDistiller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal suspend fun WebViewDriver.scanPageImpl(): DistilledPage =
    WebDomDistiller.parse(evaluateJs(WebDomDistiller.DISTILLER_JS))

internal suspend fun WebViewDriver.getPageTextImpl(): String =
    unquoteJsResult(evaluateJs(JsAssets.load("js/page-text.js")))

internal suspend fun WebViewDriver.getElementTextImpl(selector: String): String =
    unquoteJsResult(
        evaluateJs(
            JsAssets.fill(
                "js/element-text.js",
                "resolveJs" to (RESOLVE_JS).toString(),
                "selector" to (jsString(selector)).toString(),
            ),
        ),
    )

internal suspend fun WebViewDriver.clickElementImpl(selector: String) {
    hideKeyboardForAgentWebSession()
    val probe = probeElement(selector)
    when (probe.state) {
        "disabled" -> throw IllegalStateException(
            "That element is disabled, so it cannot be clicked. " +
                "Something else on the page must be done first.",
        )
        "media-playing" -> {
            hideKeyboardForAgentWebSession()
            return
        }
        "media-gated" -> {
            tapMediaToPlay(selector)
            hideKeyboardForAgentWebSession()
            return
        }
        "not-found" -> throw staleRefError()
    }
    var decision = ScrollClickPolicy.decide(
        probe.centreX, probe.centreY, probe.obscured, probe.stickyOrFixed,
        afterScroll = false,
    )
    var centreX = probe.centreX
    var centreY = probe.centreY
    if (decision == ScrollClickPolicy.Decision.SCROLL_THEN_TOUCH) {
        scrollCentreToMiddle(selector)
        delay(SCROLL_SETTLE_MS)
        val again = probeElement(selector)
        if (again.state == "not-found") throw staleRefError()
        if (again.state == "disabled") throw IllegalStateException(
            "That element is disabled, so it cannot be clicked. " +
                "Something else on the page must be done first.",
        )
        centreX = again.centreX; centreY = again.centreY
        decision = ScrollClickPolicy.decide(
            centreX, centreY, again.obscured, again.stickyOrFixed,
            afterScroll = true,
        )
    }
    if (decision == ScrollClickPolicy.Decision.TOUCH &&
        centreX != null && centreY != null
    ) {
        try {
            tapRelativePoint(centreX, centreY)
            hideKeyboardForAgentWebSession()
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }
    codeClick(selector)
    hideKeyboardForAgentWebSession()
}

internal fun WebViewDriver.staleRefError() = IllegalStateException(
    "That reference is stale: the element is no longer on the page. " +
        "Re-read the page to get fresh references.",
)

internal data class ElementProbe(
    val state: String,
    val centreX: Int?, val centreY: Int?,
    val obscured: Boolean, val stickyOrFixed: Boolean,
)

internal suspend fun WebViewDriver.probeElement(selector: String): ElementProbe {
    val json = try {
        org.json.JSONObject(unquoteJsResult(evaluateJs(probeElementJs(selector))))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return ElementProbe("unmeasurable", null, null, false, false)
    }
    val state = json.optString("state", "unmeasurable")
    if (state != "ok") return ElementProbe(state, null, null, false, false)
    val vw = json.optDouble("vw", 0.0); val vh = json.optDouble("vh", 0.0)
    val w = json.optDouble("w", 0.0); val h = json.optDouble("h", 0.0)
    if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) {
        return ElementProbe("unmeasurable", null, null, false, false)
    }
    val cx = ((json.optDouble("x", 0.0) + w / 2 - json.optDouble("vox", 0.0)) / vw * 1000)
    val cy = ((json.optDouble("y", 0.0) + h / 2 - json.optDouble("voy", 0.0)) / vh * 1000)
    return ElementProbe(
        state = "ok",
        centreX = Math.round(cx).toInt(), centreY = Math.round(cy).toInt(),
        obscured = json.optBoolean("obscured", false),
        stickyOrFixed = json.optBoolean("sticky", false),
    )
}

internal fun WebViewDriver.probeElementJs(selector: String): String =
    JsAssets.fill(
        "js/probe-element.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
    ).trimIndent()

internal suspend fun WebViewDriver.scrollCentreToMiddle(selector: String) {
    runCatching {
        evaluateJs(
            JsAssets.fill(
                "js/scroll-centre.js",
                "resolveJs" to (RESOLVE_JS).toString(),
                "selector" to (jsString(selector)).toString(),
            ),
        )
    }
}

internal suspend fun WebViewDriver.codeClick(selector: String) {
    hideKeyboardForAgentWebSession()
    val result = unquoteJsResult(evaluateJs(
        JsAssets.fill(
            "js/code-click.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        ),
    ))
    when (result) {
        "ok" -> Unit
        "disabled" -> throw IllegalStateException(
            "That element is disabled, so it cannot be clicked. " +
                "Something else on the page must be done first.",
        )
        else -> throw staleRefError()
    }
    hideKeyboardForAgentWebSession()
}

internal suspend fun WebViewDriver.tapMediaToPlay(selector: String) {
    if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) {
        throw IllegalStateException(
            "The user paused or muted this media themselves, so it was not " +
                "restarted. Ask the user before playing it again.",
        )
    }
    val measured = try {
        org.json.JSONObject(unquoteJsResult(evaluateJs(measureElementJs(selector))))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException(
            "Could not measure that media element on the page, so it was not tapped " +
                "(${e.message ?: e.javaClass.simpleName}). Re-read the page, or " +
                "screenshot and click by coordinates.",
        )
    }
    if (measured.optString("state") == "not-found") {
        throw IllegalStateException(
            "That reference is stale: the element is no longer on the page. " +
                "Re-read the page to get fresh references.",
        )
    }
    if (!measured.optBoolean("paused", true) && !measured.optBoolean("muted", true)) return
    fun pointIn(rect: CssRect, inner: Boolean = true): Pair<Int, Int> =
        mediaTapRelativePoint(
            rect,
            measured.optDouble("vox", 0.0), measured.optDouble("voy", 0.0),
            measured.optDouble("vw", 0.0), measured.optDouble("vh", 0.0),
            radiusFraction = if (inner) 0.0..0.25 else 0.05..0.10,
        ) ?: throw IllegalStateException(
            "That media element has no tappable area in the viewport, so it was not " +
                "tapped. Screenshot to see the page, then click by coordinates " +
                "or re-read the page for a fresh reference.",
        )
    val safeRect = CssRect(
        measured.optDouble("x", 0.0), measured.optDouble("y", 0.0),
        measured.optDouble("w", 0.0), measured.optDouble("h", 0.0),
    )
    val first = pointIn(safeRect)
    tapRelativePoint(first.first, first.second)
    delay(600)
    if (mediaPlayingWithSound(selector)) return
    if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) return
    val videoRect = CssRect(
        measured.optDouble("vx", 0.0), measured.optDouble("vy", 0.0),
        measured.optDouble("vwid", 0.0), measured.optDouble("vhei", 0.0),
    )
    val second = pointIn(videoRect, inner = false)
    tapRelativePoint(second.first, second.second)
    delay(600)
    if (mediaPlayingWithSound(selector)) return
    throw IllegalStateException(
        "The media is still paused or muted after two taps. " +
            "Screenshot to see the player, then click by coordinates " +
            "on its play or unmute control, or re-read the page.",
    )
}

internal suspend fun WebViewDriver.autoPlayGatedMediaImpl(): String? {
    if (userMediaPauseUrl != null && userMediaPauseUrl == currentPageUrl) return null
    repeat(6) { attempt ->
        val found = runCatching {
            unquoteJsResult(evaluateJs(FIND_GATED_MEDIA_JS, 3_000))
        }.getOrDefault("none")
        when (found) {
            "playing" -> return null
            "gated" -> {
                return try {
                    tapMediaToPlay("#__tov_auto_media")
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message
                }
            }
            else -> if (attempt < 5) delay(800)
        }
    }
    return null
}

internal fun WebViewDriver.noteExplicitUserMediaPauseImpl() {
    userMediaPauseUrl = currentPageUrl
}

internal suspend fun WebViewDriver.mediaPlayingWithSound(selector: String): Boolean = try {
    unquoteJsResult(evaluateJs(
        JsAssets.fill(
            "js/media-playing.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        ),
    )) == "playing"
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

internal fun WebViewDriver.measureElementJs(selector: String): String =
    JsAssets.fill(
        "js/measure-element.js",
        "resolveJs" to (RESOLVE_JS).toString(),
        "selector" to (jsString(selector)).toString(),
    ).trimIndent()
