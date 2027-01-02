package com.example.byokchat.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal fun WebViewDriver.releaseVirtualScreenImpl() {
    val run: () -> Unit = run@{

        if (!VirtualScreenReleasePolicy.needed(
                hosted = virtualHosted,
                hasPresentation = virtualPresentation != null,
                hasDisplay = virtualDisplay != null,
                hasReader = virtualReader != null,
            )
        ) return@run
        virtualHosted = false
        runCatching { virtualPresentation?.dismiss() }
        runCatching { virtualDisplay?.release() }
        runCatching { virtualReader?.close() }
        virtualPresentation = null
        virtualDisplay = null
        virtualReader = null
        virtualPlan = null
        val originalParent = virtualOriginalParent
        val originalLayoutParams = virtualOriginalLayoutParams
        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.scaleX = virtualOriginalScaleX
            wv.scaleY = virtualOriginalScaleY
            wv.pivotX = virtualOriginalPivotX
            wv.pivotY = virtualOriginalPivotY
            wv.alpha = virtualOriginalAlpha
            wv.importantForAccessibility = virtualOriginalAccessibility
            val originalMargins =
                originalLayoutParams as? ViewGroup.MarginLayoutParams
            val staleParkedGeometry = !parkedForPlayback &&
                WebViewFramePolicy.needsFullFrameRestore(
                    width = originalLayoutParams?.width ?: 0,
                    height = originalLayoutParams?.height ?: 0,
                    leftMargin = originalMargins?.leftMargin ?: 0,
                    topMargin = originalMargins?.topMargin ?: 0,
                    rightMargin = originalMargins?.rightMargin ?: 0,
                    bottomMargin = originalMargins?.bottomMargin ?: 0,
                    translationX = 0f,
                    translationY = 0f,
                    matchParent = ViewGroup.LayoutParams.MATCH_PARENT,
                )
            wv.layoutParams = if (staleParkedGeometry) {
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            } else {
                originalLayoutParams ?: ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            if (originalParent != null && originalParent.isAttachedToWindow &&
                wv.parent == null
            ) {
                runCatching { originalParent.addView(wv) }
            }
        }
        webView?.let { wv ->
            if (parkedForPlayback && backgroundKeepVisible) {
                parkForPlayback(wv)
            } else if (parkedForPlayback) {
                unparkForPlayback()
            }
            applyKeyboardFocusability(wv)
        }
        virtualOriginalParent = null
        virtualOriginalLayoutParams = null
        virtualOriginalScaleX = 1f
        virtualOriginalScaleY = 1f
        virtualOriginalPivotX = 0f
        virtualOriginalPivotY = 0f
        virtualOriginalAlpha = 1f
        virtualOriginalAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        val released = onVirtualReleased
        onVirtualReleased = null
        released?.invoke()
    }
    if (Looper.myLooper() == Looper.getMainLooper()) run() else webView?.post(run)
        ?: Handler(Looper.getMainLooper()).post(run)
}

internal fun WebViewDriver.ensureVirtualScreen(wv: WebView): VirtualScreenGeometry.Plan {
    val hostedPlan = virtualPlan
    if (virtualHosted && virtualDisplay != null && hostedPlan != null &&
        virtualPresentation?.isShowing == true
    ) return hostedPlan
    val originalWidth = if (virtualHosted && hostedPlan != null) {
        hostedPlan.originalWidthPx
    } else {
        wv.width
    }
    val originalHeight = if (virtualHosted && hostedPlan != null) {
        hostedPlan.originalHeightPx
    } else {
        wv.height
    }
    val plan = VirtualScreenGeometry.plan(originalWidth, originalHeight)
    releaseVirtualScreen()
    val metrics = context.resources.displayMetrics
    val reader = android.media.ImageReader.newInstance(
        plan.surfaceWidthPx, plan.surfaceHeightPx,
        android.graphics.PixelFormat.RGBA_8888, 2,
    )
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE)
        as android.hardware.display.DisplayManager
    val display = displayManager.createVirtualDisplay(
        "tov-agent-virtual-screen", plan.surfaceWidthPx, plan.surfaceHeightPx,
        metrics.densityDpi,
        reader.surface,
        android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
    ) ?: throw IllegalStateException(
        "The virtual screen could not be created on this device, so no screenshot was taken.",
    )
    val presentation = android.app.Presentation(context, display.display)
    virtualOriginalParent = wv.parent as? ViewGroup
    virtualOriginalLayoutParams = wv.layoutParams
    virtualOriginalScaleX = wv.scaleX
    virtualOriginalScaleY = wv.scaleY
    virtualOriginalPivotX = wv.pivotX
    virtualOriginalPivotY = wv.pivotY
    virtualOriginalAlpha = wv.alpha
    virtualOriginalAccessibility = wv.importantForAccessibility
    (wv.parent as? ViewGroup)?.removeView(wv)
    wv.alpha = 1f
    wv.layoutParams = ViewGroup.LayoutParams(plan.originalWidthPx, plan.originalHeightPx)
    wv.pivotX = 0f
    wv.pivotY = 0f
    wv.scaleX = plan.scaleX
    wv.scaleY = plan.scaleY
    val host = android.widget.FrameLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        clipChildren = false
        clipToPadding = false
        addView(wv)
    }
    virtualReader = reader
    virtualDisplay = display
    virtualPresentation = presentation
    virtualPlan = plan
    virtualHosted = true
    presentation.setContentView(host)
    presentation.show()
    presentation.window?.setLayout(plan.surfaceWidthPx, plan.surfaceHeightPx)
    return plan
}

internal suspend fun WebViewDriver.screenshotVirtualImpl(maskSensitiveFields: Boolean = true, drawGrid: Boolean = true): DriverScreenshot =
    screenshotVirtualDrawn(drawGrid, maskSensitiveFields)

internal suspend fun WebViewDriver.screenshotVirtualDrawn(drawGrid: Boolean, maskSensitiveFields: Boolean = true): DriverScreenshot {
    return VirtualScreenLifecycle.capture(
        release = {
            withContext(Dispatchers.Main) { releaseVirtualScreen() }
        },
    ) { screenshotVirtualOnce(drawGrid, maskSensitiveFields) }
}

internal suspend fun WebViewDriver.screenshotVirtualOnce(drawGrid: Boolean = true, maskSensitiveFields: Boolean = true): DriverScreenshot {
    ensureViewport()
    val started = System.currentTimeMillis()
    val wv = withContext(Dispatchers.Main) { getOrCreate() }
    if (!virtualHosted && (wv.width <= 0 || wv.height <= 0)) {
        throw IllegalStateException(
            "The page view has no size even after giving it a viewport, so no screenshot could be taken.",
        )
    }
    val plan = withContext(Dispatchers.Main) { ensureVirtualScreen(wv) }
    var imageRetakes = 0
    while (true) {
        awaitVisualFrame()
        val loading = screenshotMetrics().optInt("imgLoading", 0)
        if (!ScreenshotImageReadiness.shouldRetake(loading, imageRetakes)) break
        imageRetakes++
        delay(ScreenshotImageReadiness.retakeDelayMs(imageRetakes))
    }
    awaitVisualFrame()
    delay(200)
    val bitmap = acquireVirtualFrame(plan.surfaceWidthPx, plan.surfaceHeightPx)
    val frame = bitmap ?: throw IllegalStateException(
        "The virtual screen produced no frame within ${VIRTUAL_FRAME_WAIT_MS}ms " +
            "(waited ${System.currentTimeMillis() - started}ms in total), so no screenshot was taken. " +
            "The page may still be rendering; wait a moment and screenshot again, or read the page snapshot.",
    )
    try {
        val metrics = screenshotMetrics()
        val cssWidth = metrics.optDouble("w", 0.0)
        val cssHeight = metrics.optDouble("h", 0.0)
        val dpr = metrics.optDouble("dpr", 1.0)
        val scale = metrics.optDouble("scale", 1.0)
        if (cssWidth <= 0 || cssHeight <= 0) {
            throw IllegalStateException(
                "Could not verify the page viewport for sensitive-field masking, so no screenshot was taken.",
            )
        }
        val rects = metrics.optJSONArray("rects")
        var masked = 0
        if (maskSensitiveFields && rects != null && rects.length() > 0) {
            val canvas = Canvas(frame)
            val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
            val effectiveDpr = dpr * (frame.width.toDouble() / (cssWidth * dpr * scale))
            for (i in 0 until rects.length()) {
                val r = rects.optJSONObject(i) ?: continue
                val m = VirtualScreenGeometry.maskRect(
                    r.optDouble("x", 0.0), r.optDouble("y", 0.0),
                    r.optDouble("w", 0.0), r.optDouble("h", 0.0),
                    effectiveDpr, scale,
                )
                canvas.drawRect(RectF(m[0], m[1], m[2], m[3]), paint)
                masked++
            }
        }
        if (drawGrid) keepScreenshotOriginal(
            frame, masked, metrics.optInt("uninspectableFrames", 0),
        )
        val shotFrame = if (drawGrid) {
            val page = standardiseScreenshot(frame)
            spreadsheetGridImage(page, CellGrid.COLS, CellGrid.ROWS)
                .also { if (page !== frame) page.recycle() }
        } else frame
        val out = ByteArrayOutputStream()
        if (!shotFrame.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IllegalStateException("The screenshot image could not be encoded.")
        }
        return DriverScreenshot(
            bytes = out.toByteArray(),
            viewportCssWidth = cssWidth.toInt(),
            viewportCssHeight = cssHeight.toInt(),
            maskedFieldCount = masked,
            presentation = BrowserPresentation.VIRTUAL_SCREEN,
            attempts = 1,
            waitedMs = System.currentTimeMillis() - started,
            captureMethod = "virtual",
            loadingImageCount = metrics.optInt("imgLoading", 0),
            uninspectableFrameCount =
                metrics.optInt("uninspectableFrames", 0),
            imageRetakes = imageRetakes,
            horizontalScrollCss = metrics.optInt("scrollX", 0),
        )
    } finally {
        frame.recycle()
    }
}

internal suspend fun WebViewDriver.screenshotFullPageImpl(): DriverFullPageScreenshot {
    ensureViewport()
    refuseCompressedViewport()
    val start = readScrollPosition()
    if (start.viewportHeight <= 0 || start.documentHeight <= 0) {
        throw IllegalStateException(
            "The page size could not be read, so no full-page screenshot was taken. " +
                "Read the page snapshot instead.",
        )
    }
    val originalY = start.scrollY
    val viewportCss = start.viewportHeight
    var pageHeight = start.documentHeight
    val tiles = mutableListOf<FullPageScreenshot.Tile>()
    val images = mutableListOf<ByteArray>()
    var maskedTotal = 0
    var uninspectableMax = 0
    var captureMethod = ""
    var composite: Bitmap? = null
    var compositeCanvas: Canvas? = null
    fun flushComposite() {
        val bmp = composite ?: return
        val out = ByteArrayOutputStream()
        if (!bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)) {
            bmp.recycle()
            throw IllegalStateException("A full-page composite image could not be encoded.")
        }
        images += out.toByteArray()
        bmp.recycle()
        composite = null
        compositeCanvas = null
    }
    try {
        if (originalY > 0) scroll("up", originalY)
        var position = awaitScrollSettle(vertical = true)
        pageHeight = maxOf(pageHeight, position.documentHeight)
        val captureLimit = minOf(pageHeight, FullPageScreenshot.MAX_CAPTURE_CSS_PX)
        val step = FullPageScreenshot.stepCss(viewportCss)
        val density = context.resources.displayMetrics.density.toDouble()
        while (tiles.size < 200) {
            val shot = if (presentation().isShownFrame) {
                screenshotChecked(allowRedraw = false, drawGrid = false)
            } else {
                screenshotVirtualDrawn(drawGrid = false)
            }
            if (captureMethod.isEmpty()) captureMethod = shot.captureMethod
            maskedTotal += shot.maskedFieldCount
            uninspectableMax = maxOf(uninspectableMax, shot.uninspectableFrameCount)
            val frame = BitmapFactory.decodeByteArray(shot.bytes, 0, shot.bytes.size)
                ?: throw IllegalStateException(
                    "A captured page segment could not be decoded, so the full-page " +
                        "screenshot stopped at tile ${tiles.size + 1}.",
                )
            val yStart = position.scrollY
            val yEnd = minOf(yStart + viewportCss, maxOf(pageHeight, yStart + viewportCss))
            val tile = FullPageScreenshot.Tile(tiles.size + 1, yStart, yEnd)
            tiles += tile
            if (composite == null) {
                composite = Bitmap.createBitmap(
                    FullPageScreenshot.IMAGE_MAX_PX,
                    FullPageScreenshot.IMAGE_MAX_PX,
                    Bitmap.Config.ARGB_8888,
                )
                compositeCanvas = Canvas(composite!!).apply { drawColor(Color.WHITE) }
            }
            val (tileW, tileH) = FullPageScreenshot.tileSizePx(frame.width, frame.height)
            val scaled = Bitmap.createScaledBitmap(frame, tileW, tileH, true)
            frame.recycle()
            val indexInImage = (tile.number - 1) % FullPageScreenshot.TILES_PER_IMAGE
            val cellW = FullPageScreenshot.IMAGE_MAX_PX / FullPageScreenshot.COLUMNS
            val cellH = FullPageScreenshot.IMAGE_MAX_PX / FullPageScreenshot.ROWS
            val left = (indexInImage % FullPageScreenshot.COLUMNS) * cellW +
                (cellW - tileW) / 2
            val top = (indexInImage / FullPageScreenshot.COLUMNS) * cellH +
                (cellH - tileH) / 2
            val canvas = compositeCanvas!!
            canvas.drawBitmap(scaled, left.toFloat(), top.toFloat(), null)
            scaled.recycle()
            val label = "#${tile.number} y${tile.yStart}-${tile.yEnd}"
            val textPaint = Paint().apply {
                color = Color.WHITE
                textSize = 26f
                isAntiAlias = true
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            val labelW = textPaint.measureText(label) + 16f
            canvas.drawRect(
                RectF(left.toFloat(), top.toFloat(), left + labelW, top + 38f),
                Paint().apply { color = Color.argb(200, 0, 0, 0) },
            )
            canvas.drawText(label, left + 8f, top + 29f, textPaint)
            if (indexInImage == FullPageScreenshot.TILES_PER_IMAGE - 1) {
                flushComposite()
            }
            if (yEnd >= captureLimit || position.atBottom) break
            val stroke = MotionSimulation.type1Stroke(kotlin.random.Random, density)
            val scaledFinger = stroke.fingerCss * step /
                MotionSimulation.medianTravelCss(MotionSimulation.ScrollType.TYPE_1)
            scrollStroke(
                "down", scaledFinger, stroke.profile,
                stroke.crossFraction, viewportCss.toDouble(),
            )
            delay(stroke.gapAfterMs)
            val next = awaitScrollSettle(vertical = true)
            pageHeight = maxOf(pageHeight, next.documentHeight)
            if (next.scrollY <= yStart + 1) {
                position = next
                break
            }
            position = next
        }
        flushComposite()
    } catch (e: Exception) {
        composite?.recycle()
        runCatching { scrollToY(originalY) }
        throw e
    }
    val restored = runCatching { scrollToY(originalY) }.getOrNull()
    return DriverFullPageScreenshot(
        images = images,
        pageHeightCss = pageHeight,
        tiles = tiles.toList(),
        capturedToYCss = tiles.lastOrNull()?.yEnd ?: 0,
        limitReached = FullPageScreenshot.limitReached(pageHeight) &&
            (tiles.lastOrNull()?.yEnd ?: 0) >= FullPageScreenshot.MAX_CAPTURE_CSS_PX,
        originalYCss = originalY,
        finalYCss = restored?.scrollY ?: readScrollPosition().scrollY,
        maskedFieldCount = maskedTotal,
        uninspectableFrameCount = uninspectableMax,
        captureMethod = captureMethod.ifBlank { "unknown" },
    )
}

internal suspend fun WebViewDriver.screenshotZoomRegionImpl(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
    val src = keptScreenshot ?: throw IllegalStateException(
        "No screenshot is kept to zoom into: no screenshot has been taken yet " +
            "in this session. Call web_screenshot first, then zoom a cell from it.",
    )
    if (src.isRecycled) {
        keptScreenshot = null
        throw IllegalStateException(
            "The kept screenshot is no longer available. Call web_screenshot first, then zoom a cell from it.",
        )
    }
    val x0 = col0 * src.width / CellGrid.COLS
    val x1 = (col1 + 1) * src.width / CellGrid.COLS
    val y0 = row0 * src.height / CellGrid.ROWS
    val y1 = (row1 + 1) * src.height / CellGrid.ROWS
    val crop = Bitmap.createBitmap(src, x0, y0, (x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1))
    try {
        val scale = minOf(
            ScreenshotSize.WIDTH_PX.toFloat() / crop.width.coerceAtLeast(1),
            1568f / crop.height.coerceAtLeast(1),
        )
        val scaled = Bitmap.createScaledBitmap(
            crop,
            (crop.width * scale).toInt().coerceAtLeast(1),
            (crop.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        val zoomed = spreadsheetGridImage(
            scaled,
            cols = col1 - col0 + 1,
            rows = row1 - row0 + 1,
            colOffset = col0,
            rowOffset = row0,
        )
        if (scaled !== crop) scaled.recycle()
        val out = ByteArrayOutputStream()
        if (!zoomed.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IllegalStateException("The zoomed image could not be encoded.")
        }
        return DriverScreenshot(
            bytes = out.toByteArray(),
            viewportCssWidth = 0,
            viewportCssHeight = 0,
            maskedFieldCount = keptMaskedFieldCount,
            captureMethod = "zoom",
            uninspectableFrameCount = keptUninspectableFrameCount,
        )
    } finally {
        crop.recycle()
    }
}

internal suspend fun WebViewDriver.acquireVirtualFrame(vw: Int, vh: Int): Bitmap? {
    val reader = virtualReader ?: return null
    val deadline = System.currentTimeMillis() + VIRTUAL_FRAME_WAIT_MS
    var lastNudge = 0L
    while (true) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull()
        if (image != null) {
            try {
                val plane = image.planes.firstOrNull() ?: return null
                val buffer = plane.buffer
                val rowStride = plane.rowStride
                val pixelStride = plane.pixelStride
                val rowPadding = rowStride - pixelStride * vw
                val padded = Bitmap.createBitmap(
                    vw + rowPadding / pixelStride, vh, Bitmap.Config.ARGB_8888,
                )
                padded.copyPixelsFromBuffer(buffer)
                return if (rowPadding == 0) padded
                else Bitmap.createBitmap(padded, 0, 0, vw, vh).also { padded.recycle() }
            } finally {
                image.close()
            }
        }
        val now = System.currentTimeMillis()
        if (now >= deadline) return null
        if (now - lastNudge >= 500) {
            lastNudge = now
            withContext(Dispatchers.Main) { webView?.invalidate() }
        }
        delay(80)
    }
}
