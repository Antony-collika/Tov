package com.example.byokchat.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.webkit.WebView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

internal suspend fun WebViewDriver.screenshotImpl(): ByteArray? =
    runCatching { screenshotChecked().bytes }.getOrNull()

internal suspend fun WebViewDriver.screenshotMetrics(): org.json.JSONObject = try {
    org.json.JSONObject(unquoteJsResult(evaluateJs(SCREENSHOT_METRICS_JS, 2_000)))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    throw IllegalStateException(
        "Could not check the page for sensitive fields, so no screenshot was taken (${e.message ?: e.javaClass.simpleName}).",
    )
}

internal suspend fun WebViewDriver.transitionUnstableReason(): String? =
    withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        var minAlpha = wv.alpha
        var translated = wv.translationX != 0f || wv.translationY != 0f
        var layoutRequested = wv.isLayoutRequested
        var parent = wv.parent as? View
        while (parent != null) {
            if (parent.alpha < minAlpha) minAlpha = parent.alpha
            if (parent.translationX != 0f || parent.translationY != 0f) {
                translated = true
            }
            if (parent.isLayoutRequested) layoutRequested = true
            parent = parent.parent as? View
        }
        val now = System.currentTimeMillis()
        ScreenshotTransitionReadiness.unstableReason(
            phase = if (previewHosted) {
                BrowserScreenTransition.Phase.SETTLED
            } else {
                BrowserScreenTransition.phase
            },
            phaseAgeMs = BrowserScreenTransition.phaseAgeMs(now),
            minChainAlpha = minAlpha,
            chainTranslated = translated,
            layoutRequested = layoutRequested,
            attached = wv.isAttachedToWindow,
            shown = wv.isShown && wv.windowVisibility == View.VISIBLE,
            attachAgeMs = if (lastAttachAtMs == 0L) {
                Long.MAX_VALUE
            } else {
                now - lastAttachAtMs
            },
        )
    }

internal suspend fun WebViewDriver.refuseCompressedViewport() {
    if (previewHosted) return
    val imeBottom = withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        val insets = ViewCompat.getRootWindowInsets(wv)
        val ime = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        val visible = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
        if (visible) ime else 0
    }
    val displayHeight = context.resources.displayMetrics.heightPixels.coerceAtLeast(1)
    if (imeBottom > displayHeight * 0.15) {
        throw IllegalStateException(
            "Screenshot stopped: the keyboard is open and compresses the page " +
                "viewport, so a capture would not show the real screen. Stop and " +
                "ask the user: if they are typing, they should wait until the " +
                "screenshot is done, then continue typing. Retry only after the " +
                "user confirms the keyboard is closed.",
        )
    }
}

internal suspend fun WebViewDriver.screenshotCheckedImpl(allowRedraw: Boolean, drawGrid: Boolean, maskSensitiveFields: Boolean = true): DriverScreenshot {
    ensureViewport()
    if (drawGrid) refuseCompressedViewport()
    val started = System.currentTimeMillis()
    var lastCause = "the page had not rendered a complete frame"
    var imageRetakes = 0
    var transitionRetakes = 0
    var transitionPhase = BrowserScreenTransition.phase.label
    val maxAttempts = SCREENSHOT_ATTEMPTS + ScreenshotImageReadiness.MAX_RETAKES +
        ScreenshotTransitionReadiness.MAX_RETAKES
    for (attempt in 1..maxAttempts) {
        awaitVisualFrame()
        val presentation = presentation()
        if (presentation.isShownFrame) {
            transitionPhase = BrowserScreenTransition.phase.label
            val unstable = transitionUnstableReason()
            if (unstable != null) {
                if (!ScreenshotTransitionReadiness.shouldRetake(
                        unstable, transitionRetakes,
                    )
                ) {
                    throw IllegalStateException(
                        ScreenshotTransitionReadiness.unstableCause(
                            unstable, transitionRetakes,
                        ),
                    )
                }
                transitionRetakes++
                delay(
                    ScreenshotTransitionReadiness.retakeDelayMs(transitionRetakes),
                )
                continue
            }
        }
        val metrics = screenshotMetrics()
        val loadingImages = metrics.optInt("imgLoading", 0)
        if (ScreenshotImageReadiness.shouldRetake(loadingImages, imageRetakes)) {
            imageRetakes++
            delay(ScreenshotImageReadiness.retakeDelayMs(imageRetakes))
            continue
        }
        val (bitmap, captureMethod) = captureViewportBitmap(presentation, allowRedraw)
        try {
            val cause = if (captureMethod == "pixelcopy") null
            else ScreenshotFramePolicy.rejectionCause(frameStats(bitmap))
            if (cause != null) {
                lastCause = cause
                if (attempt < maxAttempts) {
                    delay(SCREENSHOT_RETRY_MS * attempt)
                    continue
                }
                throw IllegalStateException(
                    "No screenshot after $attempt attempts over " +
                        "${System.currentTimeMillis() - started}ms: $lastCause. " +
                        "The AI tab presentation is ${presentation.label}.",
                )
            }
            val cssWidth = metrics.optDouble("w", 0.0)
            val cssHeight = metrics.optDouble("h", 0.0)
            val dpr = metrics.optDouble("dpr", 1.0)
            val scale = metrics.optDouble("scale", 1.0)
            val rects = metrics.optJSONArray("rects")
            var masked = 0
            if (maskSensitiveFields && rects != null && rects.length() > 0) {
                val canvas = Canvas(bitmap)
                val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                for (i in 0 until rects.length()) {
                    val r = rects.optJSONObject(i) ?: continue
                    val left = cssToViewPx(r.optDouble("x", 0.0), dpr, scale).toFloat()
                    val top = cssToViewPx(r.optDouble("y", 0.0), dpr, scale).toFloat()
                    val right = left + cssToViewPx(r.optDouble("w", 0.0), dpr, scale).toFloat()
                    val bottom = top + cssToViewPx(r.optDouble("h", 0.0), dpr, scale).toFloat()
                    canvas.drawRect(RectF(left, top, right, bottom), paint)
                    masked++
                }
            }
            if (drawGrid) keepScreenshotOriginal(
                bitmap, masked, metrics.optInt("uninspectableFrames", 0),
            )
            val shotBitmap = if (drawGrid) {
                val page = standardiseScreenshot(bitmap)
                spreadsheetGridImage(page, CellGrid.COLS, CellGrid.ROWS)
                    .also { if (page !== bitmap) page.recycle() }
            } else bitmap
            val out = ByteArrayOutputStream()
            if (!shotBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IllegalStateException("The screenshot image could not be encoded.")
            }
            return DriverScreenshot(
                bytes = out.toByteArray(),
                viewportCssWidth = cssWidth.toInt(),
                viewportCssHeight = cssHeight.toInt(),
                maskedFieldCount = masked,
                presentation = presentation,
                attempts = attempt,
                waitedMs = System.currentTimeMillis() - started,
                captureMethod = captureMethod,
                loadingImageCount = loadingImages,
                imageRetakes = imageRetakes,
                horizontalScrollCss = metrics.optInt("scrollX", 0),
                transitionRetakes = transitionRetakes,
                transitionPhase = transitionPhase,
                uninspectableFrameCount =
                    metrics.optInt("uninspectableFrames", 0),
            )
        } finally {
            bitmap.recycle()
        }
    }
    throw IllegalStateException("No trustworthy screenshot: $lastCause.")
}

internal suspend fun WebViewDriver.captureViewportBitmap(
    presentation: BrowserPresentation,
    allowRedraw: Boolean,
): Pair<Bitmap, String> {
    val wv = withContext(Dispatchers.Main) { getOrCreate() }
    if (wv.width <= 0 || wv.height <= 0) {
        throw IllegalStateException(
            "The page view has no size even after giving it a viewport, so no screenshot could be taken. " +
                "Next step: navigate to the page or read the page snapshot instead.",
        )
    }
    if (presentation.isShownFrame) {
        repeat(3) { attempt ->
            pixelCopyViewport(wv)?.let { return it to "pixelcopy" }
            if (attempt < 2) delay(150)
        }
        if (!allowRedraw) {
            throw IllegalStateException(
                "PixelCopy could not capture the visible AI tab after 3 attempts.",
            )
        }
    } else if (!allowRedraw) {
        throw IllegalStateException(
            "The AI tab is ${presentation.label}, so PixelCopy cannot capture it.",
        )
    }
    val bitmap = withContext(Dispatchers.Main) {
        Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888).also { bmp ->
            wv.draw(Canvas(bmp))
        }
    }
    return bitmap to "redraw"
}

internal suspend fun WebViewDriver.pixelCopyViewport(wv: WebView): Bitmap? {
    val setup = withContext(Dispatchers.Main) {
        if (virtualHosted) return@withContext null
        if (!wv.isShown || wv.windowVisibility != View.VISIBLE) return@withContext null
        var ctx: Context? = wv.context
        var activity: Activity? = null
        while (ctx != null) {
            if (ctx is Activity) { activity = ctx; break }
            ctx = (ctx as? ContextWrapper)?.baseContext
        }
        val window = activity?.window ?: return@withContext null
        val loc = IntArray(2)
        wv.getLocationInWindow(loc)
        val src = Rect(loc[0], loc[1], loc[0] + wv.width, loc[1] + wv.height)
        Triple(window, src, Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888))
    } ?: return null
    val (window, src, bitmap) = setup
    val result = withTimeoutOrNull(2_000) {
        suspendCancellableCoroutine<Int> { cont ->
            PixelCopy.request(window, src, bitmap, { copyResult ->
                if (cont.isActive) cont.resume(copyResult)
            }, Handler(Looper.getMainLooper()))
        }
    }
    if (result != PixelCopy.SUCCESS) {
        bitmap.recycle()
        return null
    }
    return bitmap
}

internal suspend fun WebViewDriver.awaitVisualFrame() {
    repeat(2) {
        withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            wv.invalidate()
            if (wv.isAttachedToWindow) {
                withTimeoutOrNull(2_500) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        wv.postVisualStateCallback(
                            System.nanoTime(),
                            object : WebView.VisualStateCallback() {
                                override fun onComplete(requestId: Long) {
                                    if (cont.isActive) cont.resume(Unit)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    runCatching {
        withTimeoutOrNull(1_500) {
            evaluateJs(
                JsAssets.load("js/await-visual-frame.js"),
                1_500,
            )
        }
    }
    delay(150)
}

internal fun WebViewDriver.frameStats(bitmap: Bitmap): ScreenshotFrameStats {
    val stepX = (bitmap.width / 48).coerceAtLeast(1)
    val stepY = (bitmap.height / 64).coerceAtLeast(1)
    var total = 0
    var white = 0
    var black = 0
    var transparent = 0
    val colors = HashSet<Int>()
    var blankRows = 0
    var rows = 0
    var y = 0
    while (y < bitmap.height) {
        var rowTotal = 0
        var rowBlank = 0
        var x = 0
        while (x < bitmap.width) {
            val pixel = bitmap.getPixel(x, y)
            total++
            rowTotal++
            if (colors.size < 512) colors += pixel
            when {
                Color.alpha(pixel) < 16 -> { transparent++; rowBlank++ }
                pixel == Color.WHITE -> { white++; rowBlank++ }
                pixel == Color.BLACK -> { black++; rowBlank++ }
            }
            x += stepX
        }
        rows++
        if (rowTotal > 0 && rowBlank.toDouble() / rowTotal >= 0.98) blankRows++
        y += stepY
    }
    if (total == 0) return ScreenshotFrameStats(1.0, 0.0, 0.0, 0, 1.0)
    return ScreenshotFrameStats(
        whiteRatio = white.toDouble() / total,
        blackRatio = black.toDouble() / total,
        transparentRatio = transparent.toDouble() / total,
        distinctColors = colors.size,
        blankBandRatio = if (rows == 0) 1.0 else blankRows.toDouble() / rows,
    )
}

internal fun WebViewDriver.standardiseScreenshot(bitmap: Bitmap): Bitmap {
    if (bitmap.width == ScreenshotSize.WIDTH_PX) return bitmap
    return Bitmap.createScaledBitmap(
        bitmap, ScreenshotSize.WIDTH_PX,
        ScreenshotSize.heightPx(bitmap.width, bitmap.height), true,
    )
}

internal fun WebViewDriver.spreadsheetGridImage(
    page: Bitmap,
    cols: Int,
    rows: Int,
    colOffset: Int = 0,
    rowOffset: Int = 0,
): Bitmap {
    val gutter = CellGrid.gutterPx(page.width)
    val out = Bitmap.createBitmap(
        page.width + gutter, page.height + gutter, Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(out)
    canvas.drawColor(Color.rgb(240, 240, 240))
    canvas.drawBitmap(page, gutter.toFloat(), gutter.toFloat(), null)
    val line = Paint().apply {
        color = Color.argb(90, 255, 0, 0)
        strokeWidth = 1f
        style = Paint.Style.STROKE
        isAntiAlias = false
    }
    val cellW = page.width / cols.toFloat()
    val cellH = page.height / rows.toFloat()
    for (i in 0..cols) {
        val x = gutter + i * cellW
        canvas.drawLine(x, gutter.toFloat(), x, (gutter + page.height).toFloat(), line)
    }
    for (j in 0..rows) {
        val y = gutter + j * cellH
        canvas.drawLine(gutter.toFloat(), y, (gutter + page.width).toFloat(), y, line)
    }
    val header = Paint().apply {
        color = Color.rgb(51, 51, 51)
        textSize = CellGrid.headerTextPx(page.width)
        isAntiAlias = true
        textAlign = Paint.Align.CENTER
        typeface = runCatching {
            android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }.getOrDefault(android.graphics.Typeface.DEFAULT)
    }
    val fm = header.fontMetrics
    val baselineOffset = -(fm.ascent + fm.descent) / 2f
    for (i in 0 until cols) {
        canvas.drawText(
            "${'A' + colOffset + i}",
            gutter + (i + 0.5f) * cellW,
            gutter / 2f + baselineOffset,
            header,
        )
    }
    for (j in 0 until rows) {
        canvas.drawText(
            "${rowOffset + j + 1}",
            gutter / 2f,
            gutter + (j + 0.5f) * cellH + baselineOffset,
            header,
        )
    }
    return out
}
