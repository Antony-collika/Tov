package com.example.byokchat.browser

/**
 * Full-page screenshot planning (Duy, 23/12/2026): one pass down
 * the page capturing one screen per tile, tiles numbered in
 * reading order and composited 6 columns x 3 rows into images of
 * at most 1568x1568 px. Each tile is one phone screen shrunk with
 * its portrait ratio kept, about 256x462 px. Pure values so the
 * tiling, numbering and limit are unit-tested without Android.
 */
object FullPageScreenshot {
    const val COLUMNS = 6
    const val ROWS = 3
    const val TILES_PER_IMAGE = COLUMNS * ROWS
    const val IMAGE_MAX_PX = 1568
    const val TILE_MAX_WIDTH_PX = 256
    const val TILE_MAX_HEIGHT_PX = 512

    /** Capture stops here; the result says so instead of running on. */
    const val MAX_CAPTURE_CSS_PX = 50_000

    /** Consecutive tiles overlap by this share of a screen. */
    const val OVERLAP_SHARE = 0.08

    /** One captured screen: its number and page y range, CSS px. */
    data class Tile(val number: Int, val yStart: Int, val yEnd: Int)

    /** Tile size inside the composite, ratio kept, fitted to the box. */
    fun tileSizePx(bitmapWidth: Int, bitmapHeight: Int): Pair<Int, Int> {
        if (bitmapWidth <= 0 || bitmapHeight <= 0) return TILE_MAX_WIDTH_PX to TILE_MAX_HEIGHT_PX
        val scale = minOf(
            TILE_MAX_WIDTH_PX.toDouble() / bitmapWidth,
            TILE_MAX_HEIGHT_PX.toDouble() / bitmapHeight,
        )
        return (bitmapWidth * scale).toInt().coerceAtLeast(1) to
            (bitmapHeight * scale).toInt().coerceAtLeast(1)
    }

    /** Step between tile starts: one screen minus the overlap. */
    fun stepCss(viewportCssHeight: Int): Int =
        (viewportCssHeight * (1.0 - OVERLAP_SHARE)).toInt().coerceAtLeast(1)

    /**
     * Expected tile ranges for a page of [pageHeightCss] seen
     * through a viewport [viewportCssHeight] tall, capped at
     * [MAX_CAPTURE_CSS_PX]. The live capture follows the real
     * scroll position, so these ranges are the plan; the result
     * reports the ranges actually captured.
     */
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

    /** True when the page is longer than the capture limit. */
    fun limitReached(pageHeightCss: Int): Boolean =
        pageHeightCss > MAX_CAPTURE_CSS_PX

    /** Composite images needed for [tileCount] tiles. */
    fun imageCount(tileCount: Int): Int =
        if (tileCount <= 0) 0 else (tileCount + TILES_PER_IMAGE - 1) / TILES_PER_IMAGE
}

/** One full-page capture: composited images plus tile metadata. */
data class DriverFullPageScreenshot(
    /** Composited images in order, each at most 1568x1568 px. */
    val images: List<ByteArray>,
    /** Total page height in CSS px when capture started. */
    val pageHeightCss: Int,
    /** Tiles actually captured, numbered from 1. */
    val tiles: List<FullPageScreenshot.Tile>,
    /** Deepest page y captured, CSS px. */
    val capturedToYCss: Int,
    /** True when capture stopped at the length limit. */
    val limitReached: Boolean,
    /** Scroll y before capture, CSS px. */
    val originalYCss: Int,
    /** Scroll y after capture; equals the original when restored. */
    val finalYCss: Int,
    val maskedFieldCount: Int,
    val captureMethod: String,
    /** Visible cross-origin frames whose fields could not be checked. */
    val uninspectableFrameCount: Int = 0,
)
