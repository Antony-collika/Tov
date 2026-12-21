package com.example.byokchat.browser

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * How the AI tab is presented right now. This is deliberately separate
 * from viewport size: an offscreen WebView can have a full-size layout
 * without being on screen. MINI is reserved for the later mini-frame
 * wave; this wave never creates it.
 */
enum class BrowserPresentation(val label: String) {
    FULL("full screen"),
    VIRTUAL_SCREEN("virtual screen"),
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
    EVENT("event"),
    DELIVERED("delivered"),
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
                "No change since the previous snapshot. The page, refs and state are unchanged.",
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
 * Circuit breaker for repeated identical real failures (timeout or
 * exception while dispatching). A delivered action whose page did
 * not change is a normal result, never a failure, and never feeds
 * this breaker (Duy, 20/12/2026).
 */
object BrowserCircuitBreaker {
    const val MAX_IDENTICAL_ATTEMPTS = 2

    fun shouldRefuse(previousIdenticalFailures: Int): Boolean =
        previousIdenticalFailures >= MAX_IDENTICAL_ATTEMPTS

    fun refusal(action: String, cause: String): String =
        "Circuit breaker: stopped repeating $action: it already failed " +
            "$MAX_IDENTICAL_ATTEMPTS times with the same cause: $cause " +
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

/**
 * Screenshot readiness by viewport images, not by whiteness
 * (Duy, 17/12/2026): many sites are white as their main colour,
 * so a white region proves nothing. What proved the YouTube
 * thumbnail defect was images inside the viewport still loading
 * when the frame was captured. The capture waits/retakes at most
 * [MAX_RETAKES] times while such images are incomplete; a white
 * page with no loading images is accepted immediately. After the
 * bound the screenshot is still sent (a page whose images never
 * finish must not become un-screenshotable) with the specific
 * cause attached, never a generic "incomplete".
 */
object ScreenshotImageReadiness {
    const val MAX_RETAKES = 2

    /** Wait before retake [retake] (1-based), bounded in total. */
    fun retakeDelayMs(retake: Int): Long = if (retake <= 1) 600L else 1_000L

    fun shouldRetake(loadingImages: Int, retakesUsed: Int): Boolean =
        loadingImages > 0 && retakesUsed < MAX_RETAKES

    /** Specific cause when images are still loading after the bound. */
    fun incompleteCause(loadingImages: Int, retakesUsed: Int): String? =
        if (loadingImages > 0 && retakesUsed >= MAX_RETAKES) {
            "$loadingImages image(s) in the viewport were still loading " +
                "after $retakesUsed retakes, so parts of the image may be blank"
        } else {
            null
        }
}

/**
 * Screenshot readiness by screen transition (Duy, 18/12/2026):
 * PixelCopy of the viewed tab during the Chat <-> Browser
 * crossfade captures both screens blended ~50% — chat content
 * baked into an image sent to the model — and a blank frame
 * when the Browser side has not drawn yet. The capture waits
 * (bounded retakes) until the Browser screen has settled:
 * nav lifecycle RESUMED, no alpha blending or translation on
 * the view chain, layout not pending, and the WebView attached
 * long enough to have drawn a stable frame. Still unstable
 * after the bound: no screenshot at all, with the specific
 * cause — a blended frame must never leave the device.
 */
object ScreenshotTransitionReadiness {
    const val MAX_RETAKES = 3

    /** A just-attached WebView has not drawn a stable frame yet. */
    const val MIN_ATTACH_AGE_MS = 120L

    /** Recently-disposed Browser screen: exit transition may run. */
    const val ABSENT_GRACE_MS = 1_500L

    /** Wait before retake [retake] (1-based), bounded in total. */
    fun retakeDelayMs(retake: Int): Long = when (retake) {
        1 -> 300L
        2 -> 400L
        else -> 600L
    }

    /**
     * Why the frame is not yet trustworthy, or null when stable.
     * [phaseAgeMs] is how long the screen has been in [phase];
     * a never-marked ABSENT (no Browser host registered) does
     * not block, a just-disposed one does.
     */
    fun unstableReason(
        phase: BrowserScreenTransition.Phase,
        phaseAgeMs: Long,
        minChainAlpha: Float,
        chainTranslated: Boolean,
        layoutRequested: Boolean,
        attached: Boolean,
        shown: Boolean,
        attachAgeMs: Long,
    ): String? = when {
        phase == BrowserScreenTransition.Phase.ENTERING ->
            "the Browser screen was still entering (transition not finished)"
        phase == BrowserScreenTransition.Phase.EXITING ->
            "the Browser screen was leaving (transition not finished)"
        phase == BrowserScreenTransition.Phase.ABSENT &&
            phaseAgeMs < ABSENT_GRACE_MS ->
            "the Browser screen had just closed (transition not finished)"
        !attached -> "the page view was not attached to the window"
        !shown -> "the page view was not shown"
        minChainAlpha < 0.999f ->
            "the page view was alpha-blended (alpha $minChainAlpha)"
        chainTranslated -> "the page view was translated mid-animation"
        layoutRequested -> "the page layout had not settled"
        attachAgeMs < MIN_ATTACH_AGE_MS ->
            "the page view had just attached and not drawn a stable frame"
        else -> null
    }

    fun shouldRetake(reason: String?, retakesUsed: Int): Boolean =
        reason != null && retakesUsed < MAX_RETAKES

    /** Specific cause when still unstable after the bound. */
    fun unstableCause(reason: String, retakesUsed: Int): String =
        "No screenshot: $reason, still unstable after $retakesUsed " +
            "retakes, so the frame could mix two screens. " +
            "Next step: wait for the Browser screen to settle and retry."
}

/**
 * Parked-WebView geometry must never survive the return to
 * Browser (Duy, 17/12/2026): parking assigns a fixed size and
 * margins from the old position, and reclaiming without restoring
 * full-frame layout left the page offset/clipped whenever the
 * frame had changed meanwhile (keyboard, rotation, tab switch).
 * Pure decision so it is unit-testable without Android views;
 * [matchParent] is ViewGroup.LayoutParams.MATCH_PARENT.
 */
object WebViewFramePolicy {
    fun needsFullFrameRestore(
        width: Int,
        height: Int,
        leftMargin: Int,
        topMargin: Int,
        rightMargin: Int,
        bottomMargin: Int,
        translationX: Float,
        translationY: Float,
        matchParent: Int,
    ): Boolean =
        width != matchParent || height != matchParent ||
            leftMargin != 0 || topMargin != 0 ||
            rightMargin != 0 || bottomMargin != 0 ||
            translationX != 0f || translationY != 0f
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

/**
 * Presentation classification. A WebView hosted in the virtual
 * Presentation window reports itself shown with a visible window,
 * exactly like a tab on the real display — classifying that as FULL
 * made the next screenshot PixelCopy the main app window (chat)
 * instead of the page (Duy, 15/12/2026). Virtual hosting is checked
 * first and can never classify as FULL.
 */
object PresentationClassifier {
    fun classify(
        virtualHosted: Boolean,
        shown: Boolean,
        windowVisible: Boolean,
        widthPx: Int,
        heightPx: Int,
    ): BrowserPresentation = when {
        virtualHosted -> BrowserPresentation.VIRTUAL_SCREEN
        shown && windowVisible && widthPx > 0 && heightPx > 0 -> BrowserPresentation.FULL
        widthPx > 0 && heightPx > 0 -> BrowserPresentation.OFFSCREEN_LAYOUT
        else -> BrowserPresentation.DETACHED
    }
}

/**
 * Cell grid on agent screenshots (Duy, 19/12/2026): spreadsheet
 * headers — column letters in a top gutter, row numbers in a left
 * gutter, thin faint inner lines, no per-cell labels and no
 * crosshairs. The gutters sit OUTSIDE the page image; cell mapping
 * stays page-only, so a tap centre is computed from the page area
 * alone and the gutter is never part of a cell. The model chooses
 * a cell plus an optional position naming one of nine sub-regions;
 * the app computes that position's point. No coordinate parameters.
 *
 * Zoom sub-grid: a sparse 6x9 inside one parent cell (A4.D2),
 * drawn with the same spreadsheet headers — never the whole 10x18
 * shrunk into the cell. Tap parsing below uses the same 6x9, so
 * the name the model reads is the centre the app taps.
 */
object CellGrid {
    const val COLS = 10
    const val ROWS = 18
    const val SUB_COLS = 6
    const val SUB_ROWS = 9

    /** Header font: ~30px on a 1011px-wide sample, scaled by width. */
    fun headerTextPx(pageWidthPx: Int): Float =
        (pageWidthPx * 30f / 1011f).coerceAtLeast(10f)

    /** Top gutter height / left gutter width for [pageWidthPx]. */
    fun gutterPx(pageWidthPx: Int): Int =
        (headerTextPx(pageWidthPx) * 1.7f).toInt().coerceAtLeast(18)

    data class Cell(val col: Int, val row: Int)
    sealed interface Parsed {
        data class Ok(val centreX: Int, val centreY: Int) : Parsed
        data class Error(val cause: String) : Parsed
    }
    fun name(col: Int, row: Int): String = "${'A' + col}${row + 1}"
    fun subName(col: Int, row: Int): String = "${'A' + col}${row + 1}"
    val POSITION_NAMES = listOf(
        "top-left", "top-mid", "top-right",
        "centre-left", "centre-mid", "centre-right",
        "bottom-left", "bottom-mid", "bottom-right",
    )
    fun positionName(position: Int?): String =
        position?.let { POSITION_NAMES.getOrNull(it) } ?: "centre-mid"
    fun positionIndex(name: String?): Int? = when (
        name?.trim()?.lowercase()?.replace('_', '-')
    ) {
        "top-left" -> 0; "top-mid" -> 1; "top-right" -> 2
        "centre-left", "center-left" -> 3
        "centre-mid", "center-mid", "centre", "center" -> 4
        "centre-right", "center-right" -> 5
        "bottom-left" -> 6; "bottom-mid" -> 7; "bottom-right" -> 8
        else -> null
    }
    private fun parseCell(text: String): Cell? {
        val m = Regex("^([A-J])(1[0-8]|[1-9])$").matchEntire(text.trim().uppercase()) ?: return null
        return Cell(m.groupValues[1][0] - 'A', m.groupValues[2].toInt() - 1)
    }
    private fun parseSubCell(text: String): Cell? {
        val m = Regex("^([A-F])([1-9])$").matchEntire(text.trim().uppercase()) ?: return null
        return Cell(m.groupValues[1][0] - 'A', m.groupValues[2].toInt() - 1)
    }
    /**
     * Point in 0-1000 page units for a cell/sub-cell plus its
     * optional sub-region position (Duy, 21/12/2026). Nine
     * sub-regions: rows top/centre/bottom, columns left/mid/right;
     * each point is that sub-region's centre (1/6, 1/2, 5/6 across
     * the cell). No position means the cell centre, for objects at
     * least as large as the cell. The old cluster syntax
     * (A12+B12) is refused with the specific cause and the
     * replacement form, never silently reinterpreted.
     */
    fun parse(spec: String, position: Int?): Parsed {
        val name = spec.trim().uppercase().replace(" ", "")
        if (name.isEmpty()) {
            return Parsed.Error(
                "No cell was named. Name the cell containing the target " +
                    "object's centre, like E11. If the object is smaller " +
                    "than the cell, also give its sub-region position, " +
                    "for example (E11, centre-left).",
            )
        }
        if ('+' in name) {
            return Parsed.Error(
                "Cluster syntax \"$spec\" is no longer used. Give one " +
                    "cell containing the target object's centre instead, " +
                    "plus its sub-region position when the object is " +
                    "smaller than the cell, for example (E11, centre-left).",
            )
        }
        val (positionX, positionY) = when (position ?: 4) {
            0 -> 167 to 167
            1 -> 500 to 167
            2 -> 833 to 167
            3 -> 167 to 500
            4 -> 500 to 500
            5 -> 833 to 500
            6 -> 167 to 833
            7 -> 500 to 833
            8 -> 833 to 833
            else -> return Parsed.Error(
                "Position value is not valid. Give one of the nine " +
                    "sub-regions: top-left, top-mid, top-right, " +
                    "centre-left, centre-mid, centre-right, " +
                    "bottom-left, bottom-mid, bottom-right.",
            )
        }
        val fractionX = positionX / 1000.0
        val fractionY = positionY / 1000.0
        return if ('.' in name) {
            val (parentText, subText) = name.split('.', limit = 2)
            val region = parseZoom(parentText)
                ?: return Parsed.Error(
                    "Cell \"$parentText\" is outside the grid " +
                        "(columns A-J, rows 1-18).",
                )
            val sub = parseSubCell(subText)
                ?: return Parsed.Error(
                    "Sub-cell \"$subText\" is outside the zoom grid " +
                        "(columns A-F, rows 1-9). Name a sub-cell like " +
                        "A4.D2 or A1:F5.D2, plus its sub-region position when the object is smaller than the sub-cell.",
                )
            Parsed.Ok(
                ((region.col0 + (sub.col + fractionX) / SUB_COLS * region.cols) /
                    COLS * 1000).toInt().coerceIn(0, 1000),
                ((region.row0 + (sub.row + fractionY) / SUB_ROWS * region.rows) /
                    ROWS * 1000).toInt().coerceIn(0, 1000),
            )
        } else {
            val cell = parseCell(name)
                ?: return Parsed.Error(
                    "Cell \"$name\" is outside the grid (columns A-J, " +
                        "rows 1-18). Name a cell like E11, plus its " +
                        "sub-region position when the object is smaller " +
                        "than the cell, for example (E11, centre-left).",
                )
            Parsed.Ok(
                ((cell.col + fractionX) / COLS * 1000).toInt().coerceIn(0, 1000),
                ((cell.row + fractionY) / ROWS * 1000).toInt().coerceIn(0, 1000),
            )
        }
    }
    /** One parent cell for zoom; null when invalid. */
    fun parseParent(spec: String): Cell? = parseCell(spec)

    /** Zoom region, spreadsheet area A1:F5: any rows/cols within the grid. */
    data class Region(val col0: Int, val row0: Int, val col1: Int, val row1: Int) {
        val cols: Int get() = col1 - col0 + 1
        val rows: Int get() = row1 - row0 + 1
        val label: String get() = if (cols == 1 && rows == 1) name(col0, row0)
            else "${name(col0, row0)}:${name(col1, row1)}"
    }

    /** Parse a zoom target: one cell A4 or an area A1:F5 (either corner order). */
    fun parseZoom(spec: String): Region? {
        val parts = spec.trim().uppercase().split(':').map { it.trim() }
        return when (parts.size) {
            1 -> parseCell(parts[0])?.let { Region(it.col, it.row, it.col, it.row) }
            2 -> {
                val a = parseCell(parts[0]) ?: return null
                val b = parseCell(parts[1]) ?: return null
                Region(minOf(a.col, b.col), minOf(a.row, b.row),
                    maxOf(a.col, b.col), maxOf(a.row, b.row))
            }
            else -> null
        }
    }
}

/**
 * Page scroll position after a scroll (CSS px), so the result can
 * say where the page now sits and whether an edge was reached —
 * "scrolled" alone leaves the model guessing whether more exists.
 */
data class ScrollPosition(
    val scrollX: Int,
    val scrollY: Int,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val documentWidth: Int,
    val documentHeight: Int,
) {
    val maxScrollX: Int get() = (documentWidth - viewportWidth).coerceAtLeast(0)
    val maxScrollY: Int get() = (documentHeight - viewportHeight).coerceAtLeast(0)
    val atTop: Boolean get() = scrollY <= 0
    val atBottom: Boolean get() = scrollY >= maxScrollY - 1
    val atLeft: Boolean get() = scrollX <= 0
    val atRight: Boolean get() = scrollX >= maxScrollX - 1

    fun render(direction: String): String {
        val edges = mutableListOf<String>()
        if (atBottom && maxScrollY > 0) edges += "bottom reached"
        if (atTop && direction == "up") edges += "top reached"
        if (atRight && maxScrollX > 0) edges += "right edge reached"
        if (atLeft && direction == "left") edges += "left edge reached"
        val edgeText = if (edges.isEmpty()) "" else "; " + edges.joinToString(", ")
        return "scroll: now at x=$scrollX, y=$scrollY of max x=$maxScrollX, y=$maxScrollY$edgeText."
    }
}

/**
 * Touch lock on the real BrowserScreen. It must never consume or
 * forward touches while the WebView is hosted in the virtual
 * Presentation: real-screen coordinates do not belong to that
 * half-scale window (Duy, 15/12/2026).
 */
object TouchLockPolicy {
    fun shouldShow(agentDriving: Boolean, selecting: Boolean, virtualHosted: Boolean): Boolean =
        agentDriving && !selecting && !virtualHosted
}

/**
 * Short virtual-screen lifecycle: capture, then always release —
 * success, failure or cancellation — so the WebView returns home
 * immediately instead of living in the Presentation for the task.
 */
/**
 * Releasing the virtual screen must be idempotent. A capture's
 * finally-release can run after Browser already reclaimed the
 * WebView (user switched back mid-capture): a second release that
 * still detaches the WebView from its parent steals it out of the
 * Browser screen and leaves a blank page area with nothing to
 * trigger a re-attach (Duy, 16/12/2026). Nothing hosted and no
 * presentation/display/reader left means nothing to release.
 */
object VirtualScreenReleasePolicy {
    fun needed(
        hosted: Boolean,
        hasPresentation: Boolean,
        hasDisplay: Boolean,
        hasReader: Boolean,
    ): Boolean = hosted || hasPresentation || hasDisplay || hasReader
}

object VirtualScreenLifecycle {
    suspend fun <T> capture(
        release: suspend () -> Unit,
        block: suspend () -> T,
    ): T = try {
        block()
    } finally {
        withContext(NonCancellable) { release() }
    }
}

/**
 * Scroll+click decision (Duy, 18/12/2026): a ref click measures the
 * element; in the viewport and unobscured it is finger-touched at
 * its real centre, outside it the page smooth-scrolls the centre
 * toward viewport y=500 (x unchanged) and only a centre that lands
 * safely in the middle zone is touched. Anything else — obscured,
 * sticky/fixed that would need scrolling, no measurable coordinates,
 * or a scroll that cannot bring the centre to the middle (a video
 * at the page top) — falls back to the old code click silently;
 * touching near the middle instead would risk a misclick. Only a
 * failing code click is reported, with its specific cause.
 */
object ScrollClickPolicy {
    enum class Decision { TOUCH, SCROLL_THEN_TOUCH, FALLBACK_CODE }

    /** Centre must land within this many 0-1000 units of y=500. */
    const val MIDDLE_ZONE_HALF = 100

    fun decide(
        centreX: Int?, centreY: Int?,
        obscured: Boolean, stickyOrFixed: Boolean,
        afterScroll: Boolean,
    ): Decision {
        if (centreX == null || centreY == null) return Decision.FALLBACK_CODE
        if (centreX !in 0..1000) return Decision.FALLBACK_CODE
        if (obscured) return Decision.FALLBACK_CODE
        val inViewport = centreY in 0..1000
        if (!afterScroll) {
            if (inViewport) return Decision.TOUCH
            if (stickyOrFixed) return Decision.FALLBACK_CODE
            return Decision.SCROLL_THEN_TOUCH
        }
        val inMiddle = centreY in (500 - MIDDLE_ZONE_HALF)..(500 + MIDDLE_ZONE_HALF)
        return if (inMiddle) Decision.TOUCH else Decision.FALLBACK_CODE
    }
}

/**
 * Agent screenshot size (Duy, 18/12/2026): both capture paths —
 * viewed tab PixelCopy and hidden-tab virtual screen — send the
 * same width, height by aspect, so the same page never reaches the
 * model at two different resolutions depending on tab visibility.
 */
object ScreenshotSize {
    const val WIDTH_PX = 588
    /** Square composite (screenshot + guide) max edge, provider-safe. */
    const val COMPOSITE_EDGE_PX = 1568

    fun heightPx(widthPx: Int, heightPx: Int): Int =
        if (widthPx <= 0 || heightPx <= 0) heightPx
        else maxOf(1, Math.round(heightPx.toDouble() * WIDTH_PX / widthPx).toInt())
}

/**
 * Auto-catch (Duy, 21/12/2026): a coordinate point within 12dp of
 * an element centre snaps to that centre only when it is the sole
 * candidate within 12dp and clearly nearer than the next element,
 * so intention cannot reasonably be another element.
 */
object AutoCatch {
    const val RADIUS_DP = 12.0
    const val CLEAR_MARGIN_DP = 8.0
    fun shouldCatch(nearestDp: Double, secondDp: Double?): Boolean =
        nearestDp <= RADIUS_DP &&
            (secondDp == null || secondDp > RADIUS_DP ||
                secondDp >= nearestDp + CLEAR_MARGIN_DP)
}
