package com.example.byokchat.tools

import com.example.byokchat.browser.AutoScreenshotAfterMotionConfig
import com.example.byokchat.browser.AutoScreenshotAfterMotionPolicy
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject


internal fun WebTools.isVerificationMotion(uid: String, args: JsonObject): Boolean =
    when (uid) {
        "web.click" -> !args.str("cell").isNullOrBlank()
        "web.drag", "web.swipe", "web.scroll" -> true
        else -> false
    }

internal suspend fun WebTools.awaitVerificationPageQuiet(
    config: AutoScreenshotAfterMotionConfig,
    isQuiet: suspend () -> Boolean,
    delaySeconds: suspend (Double) -> Unit = { seconds ->
        delay((seconds * 1000).toLong())
    },
): WebTools.VerificationWaitOutcome {
    val interval = AutoScreenshotAfterMotionPolicy.normalizeIntervalSeconds(
        config.checkIntervalSeconds,
    )
    val rechecks = AutoScreenshotAfterMotionPolicy.normalizeRechecks(
        config.rechecks,
    )
    var waited = 0.0
    repeat(rechecks) { index ->
        delaySeconds(interval)
        waited += interval
        if (isQuiet()) {
            return WebTools.VerificationWaitOutcome(true, waited, index + 1)
        }
    }
    delaySeconds(AutoScreenshotAfterMotionPolicy.FINAL_AWAIT_SECONDS)
    waited += AutoScreenshotAfterMotionPolicy.FINAL_AWAIT_SECONDS
    return WebTools.VerificationWaitOutcome(isQuiet(), waited, rechecks)
}

internal fun WebTools.formatVerificationSeconds(seconds: Double): String =
    if (seconds % 1.0 == 0.0) {
        seconds.toInt().toString()
    } else {
        seconds.toString()
    }

internal suspend fun WebTools.appendVerificationScreenshot(
    session: BrowserSessionGateway,
    result: String,
    saveImage: suspend (ByteArray) -> String?,
    attach: suspend (String) -> Boolean,
    delaySeconds: suspend (Double) -> Unit = { seconds ->
        delay((seconds * 1000).toLong())
    },
): String {
    val config = session.autoScreenshotAfterMotionConfig()
    if (!config.enabled || !result.startsWith("ok=true")) return result
    val outcome = awaitVerificationPageQuiet(
        config = config,
        isQuiet = { session.verificationPageQuiet() },
        delaySeconds = delaySeconds,
    )
    val waited = formatVerificationSeconds(outcome.waitedSeconds)
    val capture = try {
        session.screenshot()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return result + "\nVerification screenshot could not be taken after " +
            "$waited seconds: ${e.message ?: e.javaClass.simpleName}. " +
            "Call web_screenshot if you still need to verify."
    }
    if (capture.bytes.isEmpty()) {
        return result + "\nVerification screenshot could not be taken after " +
            "$waited seconds: the page view returned an empty image. " +
            "Call web_screenshot if you still need to verify."
    }
    val path = saveImage(capture.bytes)
        ?: return result + "\nVerification screenshot could not be saved after " +
            "$waited seconds. Call web_screenshot if you still need to verify."
    if (!attach(path)) {
        return result + "\nVerification screenshot could not be attached after " +
            "$waited seconds. Call web_screenshot if you still need to verify."
    }
    val quietLine = if (outcome.quiet) {
        "page quiet after $waited seconds"
    } else {
        "page may still be changing after $waited seconds"
    }
    return result + "\nVerification screenshot attached ($quietLine; " +
        "columns A-O, rows 1-27). " + UntrustedContent.IMAGE_RULE +
        " Use it to verify this motion result " +
        "instead of calling web_screenshot again." +
        maskingNote(capture.maskedFieldCount, capture.uninspectableFrameCount)
}
