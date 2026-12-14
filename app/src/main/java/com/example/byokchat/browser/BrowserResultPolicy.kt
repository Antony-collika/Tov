package com.example.byokchat.browser

/**
 * How the AI tab is presented right now. This is deliberately separate
 * from viewport size: an offscreen WebView can have a full-size layout
 * without being on screen. MINI is reserved for the later mini-frame
 * wave; this wave never creates it.
 */
enum class BrowserPresentation(val label: String) {
    FULL("full screen"),
    MINI("mini frame"),
    OFFSCREEN_LAYOUT("offscreen layout"),
    DETACHED("detached"),
    NOT_SHARED("not shared"),
}

/** Observable effect of one web tool call, separate from dispatch success. */
enum class BrowserEffect(val label: String) {
    READ("read"),
    NAVIGATED("navigated"),
    PAGE_CHANGED("page changed"),
    NO_EFFECT("no effect"),
    UNVERIFIED("effect unverified"),
    REFUSED("refused"),
}

/**
 * Snapshot delivery policy: unchanged and small-change results are
 * short; navigation/large changes still carry the full snapshot.
 * The model already has the previous full snapshot in context, so
 * repeating it only burns rounds and tokens.
 */
object SnapshotDelta {
    data class Delivery(val text: String, val changed: Boolean, val delta: Boolean)

    fun deliver(previous: String?, current: String, forceFull: Boolean = false): Delivery {
        if (previous.isNullOrBlank() || forceFull) {
            return Delivery(current, changed = previous != current, delta = false)
        }
        if (previous == current) {
            return Delivery(
                "No change since the previous snapshot. The page, refs and state are unchanged; " +
                    "do not repeat the same action. Choose a different element/action, wait only if " +
                    "the state line says the page is still loading, or report the blocker.",
                changed = false,
                delta = true,
            )
        }
        val oldLines = previous.lines().filter { it.isNotBlank() }
        val newLines = current.lines().filter { it.isNotBlank() }
        val oldSet = oldLines.toSet()
        val newSet = newLines.toSet()
        val added = newLines.filter { it !in oldSet }.distinct()
        val removed = oldLines.filter { it !in newSet }.distinct()
        val changedLines = added.size + removed.size
        val total = maxOf(oldLines.size, newLines.size, 1)
        val small = changedLines <= 40 && changedLines.toDouble() / total <= 0.45
        if (!small) return Delivery(current, changed = true, delta = false)
        val text = buildString {
            append("Page delta since the previous snapshot (unchanged refs remain valid):")
            added.take(30).forEach { append("\n+ ").append(it) }
            removed.take(20).forEach { append("\n- ").append(it) }
            val omitted = (added.size - 30).coerceAtLeast(0) + (removed.size - 20).coerceAtLeast(0)
            if (omitted > 0) append("\n… $omitted more changed line(s); call web_read_page for the full page.")
        }
        return Delivery(text, changed = true, delta = true)
    }
}

/**
 * Circuit breaker for repeated identical failures / no-effect actions.
 * The first repeat gets a warning in the result; the next identical
 * attempt is refused before touching the page again.
 */
object BrowserCircuitBreaker {
    const val MAX_IDENTICAL_ATTEMPTS = 2

    fun shouldRefuse(previousIdenticalFailures: Int): Boolean =
        previousIdenticalFailures >= MAX_IDENTICAL_ATTEMPTS

    fun refusal(action: String, cause: String): String =
        "Circuit breaker: stopped repeating $action: it already failed or had no effect " +
            "$MAX_IDENTICAL_ATTEMPTS times with the same result ($cause). " +
            "Do not retry it unchanged. Choose a different element/action, read the page once " +
            "if its state may have changed, or report this blocker to the user."
}

/** Pure screenshot frame statistics; Android sampling lives in the driver. */
data class ScreenshotFrameStats(
    val whiteRatio: Double,
    val blackRatio: Double,
    val transparentRatio: Double,
    val distinctColors: Int,
    val blankBandRatio: Double,
)

object ScreenshotFramePolicy {
    /**
     * Returns a cause when a drawn frame is not trustworthy. A mostly
     * white/black/transparent frame, or a large blank band beside real
     * content, means the redraw caught the page mid-render. Genuinely
     * plain pages can be rejected after retries; the caller then reports
     * that honestly instead of sending a possibly partial image.
     */
    fun rejectionCause(stats: ScreenshotFrameStats): String? = when {
        stats.transparentRatio >= 0.95 ->
            "the drawn frame was almost entirely transparent"
        stats.whiteRatio >= 0.995 ->
            "the drawn frame was blank white"
        stats.blackRatio >= 0.98 ->
            "the drawn frame was almost entirely black"
        stats.blankBandRatio >= 0.38 && stats.distinctColors > 8 ->
            "the drawn frame had a large blank band, so part of the page had not rendered"
        else -> null
    }
}

/** Hand-back is meaningful only during a live task after takeover. */
object HandbackPolicy {
    fun visible(
        mode: TabMode,
        ownership: BrowserOwnership,
        taskActive: Boolean,
        takeoverActive: Boolean,
        takeoverExpired: Boolean,
    ): Boolean =
        mode == TabMode.AI_COLLAB && taskActive && takeoverActive &&
            (ownership == BrowserOwnership.UserDriving ||
                (ownership == BrowserOwnership.Paused && takeoverExpired))
}
