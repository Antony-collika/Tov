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
 * Cell grid on agent screenshots (Duy, 19/12/2026): 10x18 labelled
 * cells, crosshair at each centre. The model chooses cells/clusters
 * by name; the app computes the centre. No coordinate parameters.
 */
object CellGrid {
    const val COLS = 10
    const val ROWS = 18
    data class Cell(val col: Int, val row: Int)
    sealed interface Parsed {
        data class Ok(val centreX: Int, val centreY: Int) : Parsed
        data class Error(val cause: String) : Parsed
    }
    fun name(col: Int, row: Int): String = "${'A' + col}${row + 1}"
    private fun parseCell(text: String): Cell? {
        val m = Regex("^([A-J])(1[0-8]|[1-9])$").matchEntire(text.trim().uppercase()) ?: return null
        return Cell(m.groupValues[1][0] - 'A', m.groupValues[2].toInt() - 1)
    }
    /** Centre in 0-1000 viewport units for a cell/cluster/sub-cell name. */
    fun parse(spec: String): Parsed {
        val parts = spec.split('+').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return Parsed.Error("No cell was named. Name a cell like C10, a cluster like A12+B12, or a zoomed sub-cell like A4.D2.")
        if (parts.size > 4) return Parsed.Error("Cluster \"$spec\" has ${parts.size} cells; clusters are at most 2 by 2 (four cells).")
        val centres = mutableListOf<Pair<Double, Double>>()
        val cells = mutableListOf<Cell>()
        for (part in parts) {
            if ('.' in part) {
                val (parentText, subText) = part.split('.', limit = 2)
                val parent = parseCell(parentText) ?: return Parsed.Error("Cell \"$parentText\" is outside the grid (columns A-J, rows 1-18).")
                val sub = parseCell(subText) ?: return Parsed.Error("Sub-cell \"$subText\" is outside the zoom grid (columns A-J, rows 1-18).")
                if (parts.size > 1 && cells.isNotEmpty()) { /* adjacency checked on parents below */ }
                cells += parent
                centres += ((parent.col + (sub.col + 0.5) / COLS) / COLS * 1000) to
                    ((parent.row + (sub.row + 0.5) / ROWS) / ROWS * 1000)
            } else {
                val cell = parseCell(part) ?: return Parsed.Error("Cell \"$part\" is outside the grid (columns A-J, rows 1-18). Name a cell like C10.")
                cells += cell
                centres += ((cell.col + 0.5) / COLS * 1000) to ((cell.row + 0.5) / ROWS * 1000)
            }
        }
        if (cells.distinct().size != cells.size && parts.none { '.' in it })
            return Parsed.Error("Cluster \"$spec\" names the same cell twice.")
        val cols = cells.map { it.col }; val rows = cells.map { it.row }
        if (cols.max() - cols.min() > 1 || rows.max() - rows.min() > 1)
            return Parsed.Error("Cluster \"$spec\" is not adjacent cells in at most a 2 by 2 block.")
        return Parsed.Ok(
            centres.map { it.first }.average().toInt().coerceIn(0, 1000),
            centres.map { it.second }.average().toInt().coerceIn(0, 1000),
        )
    }
    /** One parent cell for zoom; null + cause via [parse] when invalid. */
    fun parseParent(spec: String): Cell? = parseCell(spec)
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

    fun heightPx(widthPx: Int, heightPx: Int): Int =
        if (widthPx <= 0 || heightPx <= 0) heightPx
        else maxOf(1, Math.round(heightPx.toDouble() * WIDTH_PX / widthPx).toInt())
}
