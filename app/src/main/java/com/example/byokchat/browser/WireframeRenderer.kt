package com.example.byokchat.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One drawn AI-view box in viewport CSS pixels (wireframe v2).
 * No ref, no kind label: content text is the label.
 */
data class WireframeBox(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
    val text: String,
    val kind: String,
    val actionable: Boolean,
    val selected: Boolean,
    val disabled: Boolean,
    val locked: Boolean,
    val layer: Int,
    val fontSize: Double,
) {
    val area: Double get() = max(0.0, right - left) * max(0.0, bottom - top)
    val placeholder: Boolean get() = kind in setOf("video", "image", "frame", "canvas")
}

object WireframePlanner {
    const val MAX_BOXES = 240

    /**
     * AI view -> drawn boxes. Viewport only; fully covered units
     * (visibleFraction 0) never enter the picture; a smaller unit
     * over a larger one keeps both; nested units with the same text
     * and overlapping hit region merge into one box (link wrapping
     * image/heading must not become three competing targets).
     * Text is kept whole — wrapping is the renderer's job.
     */
    fun plan(
        page: AiViewPage,
        cap: Int = MAX_BOXES,
    ): List<WireframeBox> {
        val vw = page.viewportWidth
        val vh = page.viewportHeight
        if (vw <= 0 || vh <= 0) return emptyList()
        val boxes = page.elements.mapNotNull { el ->
            if (el.visibleFraction <= 0.0) return@mapNotNull null
            val b = el.bounds
            if (b.width <= 0 || b.height <= 0) return@mapNotNull null
            val left = b.x.toDouble().coerceIn(0.0, vw.toDouble())
            val top = b.y.toDouble().coerceIn(0.0, vh.toDouble())
            val right = (b.x + b.width).toDouble().coerceIn(0.0, vw.toDouble())
            val bottom = (b.y + b.height).toDouble().coerceIn(0.0, vh.toDouble())
            if (right - left < 2.0 || bottom - top < 2.0) return@mapNotNull null
            val text = when {
                el.locked -> when (el.sensitiveKind) {
                    "otp" -> "One-time code"
                    "payment" -> "Payment"
                    else -> "Password"
                }
                else -> el.text.replace(Regex("\\s+"), " ").trim()
            }
            WireframeBox(
                left = left, top = top, right = right, bottom = bottom,
                text = text, kind = el.kind,
                actionable = el.actionable, selected = el.selected,
                disabled = el.disabled, locked = el.locked,
                layer = el.layer, fontSize = el.fontSize,
            )
        }
        val merged = mergeNested(boxes)
        if (merged.size <= cap) return merged
        // Dense page: keep visible text and hit regions first.
        // Small units (chips, metadata, nav) are not penalised for
        // being small — they are exactly what v1 dropped.
        val keep = merged.withIndex().sortedWith(
            compareByDescending<IndexedValue<WireframeBox>> { priority(it.value) }
                .thenBy { it.value.area },
        ).take(cap).map { it.index }.toSet()
        return merged.filterIndexed { index, _ -> index in keep }
    }

    private fun priority(box: WireframeBox): Int = when {
        box.selected -> 6
        box.actionable && box.text.isNotBlank() -> 5
        box.actionable -> 4
        box.placeholder -> 3
        box.text.isNotBlank() -> 2
        else -> 1
    }

    /**
     * Merge nested duplicates: same normalised text, one box mostly
     * inside the other or the two mostly overlapping. The survivor
     * keeps the actionable hit region and the fuller state; a plain
     * text box inside its own actionable ancestor is one target.
     */
    internal fun mergeNested(boxes: List<WireframeBox>): List<WireframeBox> {
        val kept = mutableListOf<WireframeBox>()
        // Actionable/richer units first so they absorb duplicates.
        val ordered = boxes.sortedWith(
            compareByDescending<WireframeBox> { priority(it) }
                .thenByDescending { it.layer },
        )
        for (box in ordered) {
            val dupIndex = kept.indexOfFirst { existing -> isDuplicate(existing, box) }
            if (dupIndex < 0) {
                kept += box
            } else {
                kept[dupIndex] = absorb(kept[dupIndex], box)
            }
        }
        return kept.sortedWith(compareBy<WireframeBox> { it.layer }.thenBy { it.top }.thenBy { it.left })
    }

    private fun isDuplicate(a: WireframeBox, b: WireframeBox): Boolean {
        val ta = normalize(a.text)
        val tb = normalize(b.text)
        if (ta.isEmpty() || tb.isEmpty()) {
            // Unlabelled placeholders/icons dedupe only on near-identical geometry.
            return ta == tb && a.kind == b.kind && overlapRatio(a, b) > 0.85
        }
        if (ta != tb) return false
        if (a.placeholder || b.placeholder) return overlapRatio(a, b) > 0.85
        return overlapRatio(a, b) > 0.6 || containment(a, b) > 0.85 || containment(b, a) > 0.85
    }

    private fun absorb(a: WireframeBox, b: WireframeBox): WireframeBox {
        // Keep the actionable hit region; if both/neither actionable,
        // keep the larger region so the tap target stays generous.
        val base = when {
            a.actionable && !b.actionable -> a
            b.actionable && !a.actionable -> b
            a.area >= b.area -> a
            else -> b
        }
        val other = if (base === a) b else a
        return base.copy(
            selected = a.selected || b.selected,
            disabled = a.disabled && b.disabled,
            locked = a.locked || b.locked,
            layer = max(a.layer, b.layer),
            fontSize = max(base.fontSize, other.fontSize),
        )
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()

    private fun intersection(a: WireframeBox, b: WireframeBox): Double {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return if (w <= 0 || h <= 0) 0.0 else w * h
    }

    private fun overlapRatio(a: WireframeBox, b: WireframeBox): Double {
        val inter = intersection(a, b)
        val union = a.area + b.area - inter
        return if (union <= 0) 0.0 else inter / union
    }

    /** Fraction of [inner] covered by [outer]. */
    private fun containment(outer: WireframeBox, inner: WireframeBox): Double =
        if (inner.area <= 0) 0.0 else intersection(outer, inner) / inner.area

    /**
     * Output size preserving viewport aspect. Scaled down uniformly
     * when the viewport is large, never so far that small text dies:
     * a phone viewport renders near 2x for model reading.
     */
    fun outputSize(viewportWidth: Int, viewportHeight: Int): Pair<Int, Int> {
        val scale = min(900.0 / viewportWidth.coerceAtLeast(1), 1600.0 / viewportHeight.coerceAtLeast(1))
            .coerceAtMost(2.3)
        return max(1, (viewportWidth * scale).roundToInt()) to
            max(1, (viewportHeight * scale).roundToInt())
    }

    /** Viewport CSS point -> 0-1000 coordinate scale, after any uniform scaling. */
    fun toCoordinate(xCss: Double, yCss: Double, viewportWidth: Int, viewportHeight: Int): Pair<Int, Int> {
        val x = if (viewportWidth > 0) (xCss / viewportWidth * 1000).roundToInt() else 0
        val y = if (viewportHeight > 0) (yCss / viewportHeight * 1000).roundToInt() else 0
        return x.coerceIn(0, 1000) to y.coerceIn(0, 1000)
    }
}

/**
 * Draws the AI view: boxes and full text only. No page pixels, no
 * backgrounds/shadows/animation, no ref badges, no kind labels.
 * Heavy content is a same-size hatched placeholder.
 */
object WireframeRenderer {
    fun renderPng(page: AiViewPage): ByteArray {
        val boxes = WireframePlanner.plan(page)
        val vw = page.viewportWidth.coerceAtLeast(1)
        val vh = page.viewportHeight.coerceAtLeast(1)
        val (outW, outH) = WireframePlanner.outputSize(vw, vh)
        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val sx = outW.toDouble() / vw
            val sy = outH.toDouble() / vh
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            val text = Paint(Paint.ANTI_ALIAS_FLAG)
            // Larger/lower boxes first; smaller units over them and
            // higher layers draw last, mirroring the page surface.
            val ordered = boxes.sortedWith(
                compareByDescending<WireframeBox> { it.area }.thenBy { it.layer },
            )
            for (box in ordered) {
                val rect = RectF(
                    (box.left * sx).toFloat(), (box.top * sy).toFloat(),
                    (box.right * sx).toFloat(), (box.bottom * sy).toFloat(),
                )
                if (rect.width() < 2f || rect.height() < 2f) continue
                when {
                    box.locked -> {
                        fill.color = Color.rgb(254, 226, 226)
                        canvas.drawRoundRect(rect, 6f, 6f, fill)
                    }
                    box.selected -> {
                        fill.color = Color.rgb(31, 41, 55)
                        canvas.drawRoundRect(rect, 8f, 8f, fill)
                    }
                    box.placeholder -> {
                        fill.color = Color.rgb(229, 231, 235)
                        canvas.drawRect(rect, fill)
                        stroke.color = Color.rgb(156, 163, 175)
                        stroke.strokeWidth = 1f
                        var x = rect.left - rect.height()
                        while (x < rect.right) {
                            canvas.save()
                            canvas.clipRect(rect)
                            canvas.drawLine(x, rect.bottom, x + rect.height(), rect.top, stroke)
                            canvas.restore()
                            x += 22f
                        }
                    }
                    box.actionable -> {
                        // Light tint only: a large actionable region
                        // must not paint over units inside it.
                        fill.color = Color.argb(28, 37, 99, 235)
                        canvas.drawRoundRect(rect, 8f, 8f, fill)
                    }
                }
                if (box.actionable || box.locked || box.placeholder) {
                    stroke.color = when {
                        box.locked -> Color.rgb(220, 38, 38)
                        box.placeholder -> Color.rgb(107, 114, 128)
                        box.disabled -> Color.rgb(156, 163, 175)
                        else -> Color.rgb(37, 99, 235)
                    }
                    stroke.strokeWidth = if (box.actionable) max(2f, (1.6 * sx).toFloat()) else 1.5f
                    canvas.drawRoundRect(rect, 8f, 8f, stroke)
                }
                if (box.text.isNotBlank()) {
                    drawWrappedText(canvas, text, box, rect, sx)
                }
            }
            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                "The wireframe image could not be encoded."
            }
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Full text, wrapped to the box. Shrinks the font before ever
     * clipping, because visible text is cheap and is the point.
     */
    private fun drawWrappedText(
        canvas: Canvas,
        paint: Paint,
        box: WireframeBox,
        rect: RectF,
        scale: Double,
    ) {
        val pad = max(3f, (4.0 * scale).toFloat())
        val availW = rect.width() - pad * 2
        val availH = rect.height() - pad * 2
        if (availW < 12f || availH < 8f) return
        var size = (box.fontSize * scale).toFloat().coerceIn(11f, 40f)
        if (box.placeholder) size = min(size, 22f)
        var lines: List<String> = emptyList()
        while (size >= 10f) {
            paint.textSize = size
            lines = wrap(paint, box.text, availW)
            if (lines.size * size * 1.18f <= availH || size <= 10.5f) break
            size -= 1.5f
        }
        paint.textSize = size
        paint.color = when {
            box.selected -> Color.WHITE
            box.disabled -> Color.rgb(107, 114, 128)
            box.actionable -> Color.rgb(17, 24, 39)
            else -> Color.rgb(55, 65, 81)
        }
        paint.isFakeBoldText = box.actionable || box.selected
        val lineH = size * 1.18f
        val maxLines = max(1, (availH / lineH).toInt())
        val shown = lines.take(maxLines)
        // Vertically centre short labels in their hit region;
        // multi-line text starts at the top like the page.
        var y = if (shown.size == 1) {
            rect.centerY() + size * 0.35f
        } else {
            rect.top + pad + size
        }
        canvas.save()
        canvas.clipRect(rect)
        for (line in shown) {
            if (y > rect.bottom) break
            canvas.drawText(line, rect.left + pad, y, paint)
            y += lineH
        }
        canvas.restore()
        paint.isFakeBoldText = false
    }

    private fun wrap(paint: Paint, text: String, availW: Float): List<String> {
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= availW || current.isEmpty()) {
                // A single over-wide word is hard-split, never dropped.
                if (paint.measureText(candidate) > availW && current.isEmpty()) {
                    var rest = candidate
                    while (rest.isNotEmpty() && paint.measureText(rest) > availW) {
                        var cut = rest.length - 1
                        while (cut > 1 && paint.measureText(rest.substring(0, cut)) > availW) cut--
                        lines += rest.substring(0, cut)
                        rest = rest.substring(cut)
                    }
                    current = rest
                } else {
                    current = candidate
                }
            } else {
                lines += current
                current = word
            }
        }
        if (current.isNotEmpty()) lines += current
        return lines
    }
}
