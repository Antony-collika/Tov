package com.example.byokchat.browser

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

enum class BrowserPresentation(val label: String) {
    FULL("full screen"),
    VIRTUAL_SCREEN("virtual screen"),
    MINI("mini frame"),
    OFFSCREEN_LAYOUT("offscreen layout"),
    DETACHED("detached"),
    NOT_SHARED("not shared"),
}

enum class BrowserEffect(val label: String) {
    READ("read"),
    NAVIGATED("navigated"),
    PAGE_CHANGED("page changed"),
    EVENT("event"),
    DELIVERED("delivered"),
    REFUSED("refused"),
}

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

data class ScreenshotFrameStats(
    val whiteRatio: Double,
    val blackRatio: Double,
    val transparentRatio: Double,
    val distinctColors: Int,
    val blankBandRatio: Double,
)

object ScreenshotFramePolicy {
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

object ScreenshotImageReadiness {
    const val MAX_RETAKES = 2

    fun retakeDelayMs(retake: Int): Long = if (retake <= 1) 600L else 1_000L

    fun shouldRetake(loadingImages: Int, retakesUsed: Int): Boolean =
        loadingImages > 0 && retakesUsed < MAX_RETAKES

    fun incompleteCause(loadingImages: Int, retakesUsed: Int): String? =
        if (loadingImages > 0 && retakesUsed >= MAX_RETAKES) {
            "$loadingImages image(s) in the viewport were still loading " +
                "after $retakesUsed retakes, so parts of the image may be blank"
        } else {
            null
        }
}

object ScreenshotTransitionReadiness {
    const val MAX_RETAKES = 3

    const val MIN_ATTACH_AGE_MS = 120L

    const val ABSENT_GRACE_MS = 1_500L

    fun retakeDelayMs(retake: Int): Long = when (retake) {
        1 -> 300L
        2 -> 400L
        else -> 600L
    }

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

    fun unstableCause(reason: String, retakesUsed: Int): String =
        "No screenshot: $reason, still unstable after $retakesUsed " +
            "retakes, so the frame could mix two screens. " +
            "Next step: wait for the Browser screen to settle and retry."
}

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

val BrowserPresentation.isShownFrame: Boolean
    get() = this == BrowserPresentation.FULL || this == BrowserPresentation.MINI

object PresentationClassifier {
    fun classify(
        virtualHosted: Boolean,
        shown: Boolean,
        windowVisible: Boolean,
        widthPx: Int,
        heightPx: Int,
        previewHosted: Boolean = false,
        fullyVisible: Boolean = true,
    ): BrowserPresentation = when {
        virtualHosted -> BrowserPresentation.VIRTUAL_SCREEN
        previewHosted && shown && windowVisible && fullyVisible &&
            widthPx > 0 && heightPx > 0 -> BrowserPresentation.MINI
        previewHosted && widthPx > 0 && heightPx > 0 ->
            BrowserPresentation.OFFSCREEN_LAYOUT
        shown && windowVisible && widthPx > 0 && heightPx > 0 -> BrowserPresentation.FULL
        widthPx > 0 && heightPx > 0 -> BrowserPresentation.OFFSCREEN_LAYOUT
        else -> BrowserPresentation.DETACHED
    }
}

object CellGrid {
    const val COLS = 15
    const val ROWS = 27

    fun headerTextPx(pageWidthPx: Int): Float =
        (pageWidthPx * 30f / 1011f).coerceAtLeast(10f)

    fun gutterPx(pageWidthPx: Int): Int =
        (headerTextPx(pageWidthPx) * 1.7f).toInt().coerceAtLeast(18)

    data class Cell(val col: Int, val row: Int)
    sealed interface Parsed {
        data class Ok(val centreX: Int, val centreY: Int) : Parsed
        data class Error(val cause: String) : Parsed
    }
    fun name(col: Int, row: Int): String = "${'A' + col}${row + 1}"
    private fun parseCell(text: String): Cell? {
        val m = Regex("^([A-O])(2[0-7]|1[0-9]|[1-9])$").matchEntire(text.trim().uppercase()) ?: return null
        return Cell(m.groupValues[1][0] - 'A', m.groupValues[2].toInt() - 1)
    }
    fun parse(spec: String): Parsed {
        val name = spec.trim().uppercase().replace(" ", "")
        if (name.isEmpty()) {
            return Parsed.Error(
                "No cell was named. Name the cell containing the target " +
                    "object's centre, like E11.",
            )
        }
        if ('+' in name) {
            return Parsed.Error(
                "Cluster syntax \"$spec\" is no longer used. Give one " +
                    "cell containing the target object's centre instead, " +
                    "for example E11.",
            )
        }
        return if ('.' in name) {
            val parentText = name.substringBefore('.')
            val region = parseZoom(parentText)
            Parsed.Error(
                "Dotted sub-cell form \"$spec\" is no longer used: " +
                    "a zoomed image has no sub-grid and keeps the main " +
                    "grid labels. Give one plain cell from the labels " +
                    "shown" +
                    (if (region != null)
                        " (inside ${region.label}), for example " +
                            "\"${region.centreName}\" if that is the cell " +
                            "containing the target object's centre."
                    else
                        ", for example E11."),
            )
        } else {
            val cell = parseCell(name)
                ?: return Parsed.Error(
                    "Cell \"$name\" is outside the grid (columns A-O, " +
                        "rows 1-27). Name a cell like E11.",
                )
            Parsed.Ok(
                ((cell.col + 0.5) / COLS * 1000).toInt().coerceIn(0, 1000),
                ((cell.row + 0.5) / ROWS * 1000).toInt().coerceIn(0, 1000),
            )
        }
    }
    data class Region(val col0: Int, val row0: Int, val col1: Int, val row1: Int) {
        val cols: Int get() = col1 - col0 + 1
        val rows: Int get() = row1 - row0 + 1
        val label: String get() = if (cols == 1 && rows == 1) name(col0, row0)
            else "${name(col0, row0)}:${name(col1, row1)}"
        val colLabels: List<Char> get() = (col0..col1).map { 'A' + it }
        val rowLabels: List<Int> get() = (row0..row1).map { it + 1 }
        val centreName: String
            get() = name((col0 + col1) / 2, (row0 + row1) / 2)
    }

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

object TouchLockPolicy {
    fun shouldShow(agentDriving: Boolean, selecting: Boolean, virtualHosted: Boolean): Boolean =
        agentDriving && !selecting && !virtualHosted
}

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

object ScrollClickPolicy {
    enum class Decision { TOUCH, SCROLL_THEN_TOUCH, FALLBACK_CODE }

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

object ScreenshotSize {
    const val WIDTH_PX = 784

    fun heightPx(widthPx: Int, heightPx: Int): Int =
        if (widthPx <= 0 || heightPx <= 0) heightPx
        else maxOf(1, Math.round(heightPx.toDouble() * WIDTH_PX / widthPx).toInt())
}

object AutoCatch {
    const val RADIUS_DP = 12.0
    const val CLEAR_MARGIN_DP = 8.0
    fun shouldCatch(nearestDp: Double, secondDp: Double?): Boolean =
        nearestDp <= RADIUS_DP &&
            (secondDp == null || secondDp > RADIUS_DP ||
                secondDp >= nearestDp + CLEAR_MARGIN_DP)
}
