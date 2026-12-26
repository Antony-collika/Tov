package com.example.byokchat.browser

object FullPageScreenshot {
    const val COLUMNS = 6
    const val ROWS = 3
    const val TILES_PER_IMAGE = COLUMNS * ROWS
    const val IMAGE_MAX_PX = 1568
    const val TILE_MAX_WIDTH_PX = 256
    const val TILE_MAX_HEIGHT_PX = 512

    const val MAX_CAPTURE_CSS_PX = 50_000

    const val OVERLAP_SHARE = 0.08

    data class Tile(val number: Int, val yStart: Int, val yEnd: Int)

    fun tileSizePx(bitmapWidth: Int, bitmapHeight: Int): Pair<Int, Int> {
        if (bitmapWidth <= 0 || bitmapHeight <= 0) return TILE_MAX_WIDTH_PX to TILE_MAX_HEIGHT_PX
        val scale = minOf(
            TILE_MAX_WIDTH_PX.toDouble() / bitmapWidth,
            TILE_MAX_HEIGHT_PX.toDouble() / bitmapHeight,
        )
        return (bitmapWidth * scale).toInt().coerceAtLeast(1) to
            (bitmapHeight * scale).toInt().coerceAtLeast(1)
    }

    fun stepCss(viewportCssHeight: Int): Int =
        (viewportCssHeight * (1.0 - OVERLAP_SHARE)).toInt().coerceAtLeast(1)

    fun planTiles(pageHeightCss: Int, viewportCssHeight: Int): List<Tile> {
        if (pageHeightCss <= 0 || viewportCssHeight <= 0) return emptyList()
        val capturedHeight = minOf(pageHeightCss, MAX_CAPTURE_CSS_PX)
        val step = stepCss(viewportCssHeight)
        val tiles = mutableListOf<Tile>()
        var y = 0
        while (true) {
            tiles += Tile(tiles.size + 1, y, minOf(y + viewportCssHeight, capturedHeight))
            if (y + viewportCssHeight >= capturedHeight) break
            y += step
        }
        return tiles
    }

    fun limitReached(pageHeightCss: Int): Boolean =
        pageHeightCss > MAX_CAPTURE_CSS_PX

    fun imageCount(tileCount: Int): Int =
        if (tileCount <= 0) 0 else (tileCount + TILES_PER_IMAGE - 1) / TILES_PER_IMAGE
}

data class DriverFullPageScreenshot(
    val images: List<ByteArray>,
    val pageHeightCss: Int,
    val tiles: List<FullPageScreenshot.Tile>,
    val capturedToYCss: Int,
    val limitReached: Boolean,
    val originalYCss: Int,
    val finalYCss: Int,
    val maskedFieldCount: Int,
    val captureMethod: String,
    val uninspectableFrameCount: Int = 0,
)
