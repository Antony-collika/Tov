package com.example.byokchat.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.example.byokchat.tools.RefEntry
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** One clipped wireframe box in viewport CSS pixels. */
data class WireframeBox(
    val ref: Int,
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
    val label: String,
    val kind: String,
    val placeholder: Boolean,
    val locked: Boolean,
    val disabled: Boolean,
) {
    val area: Double get() = max(0.0, right - left) * max(0.0, bottom - top)
}

object WireframePlanner {
    const val MAX_BOXES = 80

    /**
     * Viewport-only boxes from the same scan/refs the snapshot uses.
     * Sensitive fields keep only a generic label; values never enter
     * the wireframe. Media/image/canvas/iframe become placeholders.
     */
    fun plan(
        entries: List<RefEntry>,
        viewportWidth: Int,
        viewportHeight: Int,
        cap: Int = MAX_BOXES,
    ): List<WireframeBox> {
        if (viewportWidth <= 0 || viewportHeight <= 0) return emptyList()
        val boxes = entries.mapNotNull { entry ->
            val el = entry.element
            if (!el.inView || el.compact) return@mapNotNull null
            val b = el.bounds
            if (b.width <= 0 || b.height <= 0) return@mapNotNull null
            val left = b.x.toDouble().coerceIn(0.0, viewportWidth.toDouble())
            val top = b.y.toDouble().coerceIn(0.0, viewportHeight.toDouble())
            val right = (b.x + b.width).toDouble().coerceIn(0.0, viewportWidth.toDouble())
            val bottom = (b.y + b.height).toDouble().coerceIn(0.0, viewportHeight.toDouble())
            if (right - left < 2.0 || bottom - top < 2.0) return@mapNotNull null
            val kind = when {
                el.isLocked -> "locked"
                el.role in setOf("video", "audio", "img", "canvas", "iframe") -> el.role
                el.type in setOf("video", "audio", "img", "canvas", "iframe") -> el.type
                else -> el.role.ifBlank { el.type.ifBlank { "element" } }
            }
            val placeholder = kind in setOf("video", "audio", "img", "canvas", "iframe")
            val label = when {
                el.isLocked -> when (el.sensitiveKind) {
                    "otp" -> "One-time code"
                    "payment" -> "Payment"
                    else -> "Password"
                }
                placeholder && el.label.isBlank() -> kind.uppercase()
                else -> el.label.replace(Regex("\\s+"), " ").trim().take(80)
            }
            WireframeBox(
                ref = entry.ref,
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                label = label,
                kind = kind,
                placeholder = placeholder,
                locked = el.isLocked,
                disabled = el.disabled,
            )
        }
        if (boxes.size <= cap) return boxes
        // Keep the most useful boxes when crowded: placeholders and
        // interactive kinds first, then larger boxes; restore DOM
        // order afterwards so drawing stays predictable.
        val priority = boxes.withIndex().sortedWith(
            compareByDescending<IndexedValue<WireframeBox>> {
                when {
                    it.value.placeholder -> 3
                    it.value.kind in setOf("button", "link", "textbox", "combobox", "checkbox", "radio", "locked") -> 2
                    it.value.kind == "heading" -> 1
                    else -> 0
                }
            }.thenByDescending { it.value.area },
        ).take(cap).map { it.index }.toSet()
        return boxes.filterIndexed { index, _ -> index in priority }
    }

    /** Output size preserving viewport aspect, bounded for model reading. */
    fun outputSize(viewportWidth: Int, viewportHeight: Int): Pair<Int, Int> {
        val scale = min(720.0 / viewportWidth.coerceAtLeast(1), 1280.0 / viewportHeight.coerceAtLeast(1))
            .coerceAtMost(2.0)
        return max(1, (viewportWidth * scale).toInt()) to max(1, (viewportHeight * scale).toInt())
    }
}

/** Draws the wireframe bitmap. Light: boxes and text only, no page pixels. */
object WireframeRenderer {
    fun renderPng(
        entries: List<RefEntry>,
        viewportWidth: Int,
        viewportHeight: Int,
    ): ByteArray {
        val boxes = WireframePlanner.plan(entries, viewportWidth, viewportHeight)
        val (outW, outH) = WireframePlanner.outputSize(viewportWidth, viewportHeight)
        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val sx = outW.toDouble() / viewportWidth.coerceAtLeast(1)
            val sy = outH.toDouble() / viewportHeight.coerceAtLeast(1)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1.5f, (2.0 * sx).toFloat())
            }
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(31, 41, 55)
                textSize = max(11f, (13.0 * sx).toFloat())
            }
            val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = max(10f, (11.0 * sx).toFloat())
                isFakeBoldText = true
            }
            // Larger boxes first so small controls stay visible on top.
            for (box in boxes.sortedByDescending { it.area }) {
                val rect = RectF(
                    (box.left * sx).toFloat(),
                    (box.top * sy).toFloat(),
                    (box.right * sx).toFloat(),
                    (box.bottom * sy).toFloat(),
                )
                fill.color = when {
                    box.locked -> Color.rgb(254, 226, 226)
                    box.placeholder -> Color.rgb(229, 231, 235)
                    box.disabled -> Color.rgb(243, 244, 246)
                    else -> Color.rgb(239, 246, 255)
                }
                canvas.drawRoundRect(rect, 6f, 6f, fill)
                stroke.color = when {
                    box.locked -> Color.rgb(220, 38, 38)
                    box.placeholder -> Color.rgb(107, 114, 128)
                    else -> Color.rgb(37, 99, 235)
                }
                canvas.drawRoundRect(rect, 6f, 6f, stroke)
                if (box.placeholder) {
                    // Diagonal hatch: clearly not real image content.
                    stroke.color = Color.rgb(156, 163, 175)
                    stroke.strokeWidth = 1f
                    var x = rect.left - rect.height()
                    while (x < rect.right) {
                        canvas.save()
                        canvas.clipRect(rect)
                        canvas.drawLine(x, rect.bottom, x + rect.height(), rect.top, stroke)
                        canvas.restore()
                        x += 18f
                    }
                    stroke.strokeWidth = max(1.5f, (2.0 * sx).toFloat())
                }
                val label = listOf(box.kind.uppercase(), box.label)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(" · ")
                if (label.isNotBlank() && rect.width() > 36f && rect.height() > 16f) {
                    val maxChars = max(4, (rect.width() / (text.textSize * 0.55f)).toInt())
                    val shown = if (label.length > maxChars) label.take(maxChars - 1) + "…" else label
                    canvas.save()
                    canvas.clipRect(rect)
                    canvas.drawText(
                        shown,
                        rect.left + 5f,
                        min(rect.bottom - 4f, rect.top + text.textSize + 4f),
                        text,
                    )
                    canvas.restore()
                }
                // Ref badge matching the snapshot table.
                val badge = box.ref.toString()
                val badgeW = badgeText.measureText(badge) + 8f
                val badgeH = badgeText.textSize + 6f
                val badgeRect = RectF(rect.left, rect.top, rect.left + badgeW, rect.top + badgeH)
                fill.color = Color.rgb(37, 99, 235)
                canvas.drawRoundRect(badgeRect, 4f, 4f, fill)
                canvas.drawText(badge, rect.left + 4f, rect.top + badgeText.textSize + 2f, badgeText)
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
}
