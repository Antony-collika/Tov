package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullPageScreenshotTest {
    @Test fun eighteenTilesPerImageWithinSafeSize() {
        assertEquals(18, FullPageScreenshot.TILES_PER_IMAGE)
        assertEquals(6, FullPageScreenshot.COLUMNS)
        assertEquals(3, FullPageScreenshot.ROWS)
        assertTrue(FullPageScreenshot.IMAGE_MAX_PX <= 1568)
        // One phone screen shrunk, portrait ratio kept.
        val (w, h) = FullPageScreenshot.tileSizePx(1078, 1947)
        assertTrue(w <= 256)
        assertTrue(h <= 512)
        assertTrue(h > w)
        assertEquals(1, FullPageScreenshot.imageCount(18))
        assertEquals(2, FullPageScreenshot.imageCount(19))
        assertEquals(3, FullPageScreenshot.imageCount(54))
        assertEquals(0, FullPageScreenshot.imageCount(0))
    }

    @Test fun tilesNumberedWithYRangesAndOverlap() {
        val tiles = FullPageScreenshot.planTiles(pageHeightCss = 8400, viewportCssHeight = 466)
        assertTrue(tiles.isNotEmpty())
        assertEquals(1, tiles.first().number)
        assertEquals(0, tiles.first().yStart)
        assertEquals(466, tiles.first().yEnd)
        // Numbering is consecutive and ranges overlap slightly.
        for ((a, b) in tiles.zipWithNext()) {
            assertEquals(a.number + 1, b.number)
            assertTrue(b.yStart < a.yEnd)
            assertTrue(b.yStart > a.yStart)
        }
        assertEquals(8400, tiles.last().yEnd)
        assertFalse(FullPageScreenshot.limitReached(8400))
    }

    @Test fun longPageStopsAtLimit() {
        val tiles = FullPageScreenshot.planTiles(
            pageHeightCss = 120_000, viewportCssHeight = 466,
        )
        assertTrue(FullPageScreenshot.limitReached(120_000))
        assertEquals(FullPageScreenshot.MAX_CAPTURE_CSS_PX, tiles.last().yEnd)
        assertTrue(tiles.all { it.yEnd <= FullPageScreenshot.MAX_CAPTURE_CSS_PX })
    }

    @Test fun shortPageIsOneTile() {
        val tiles = FullPageScreenshot.planTiles(pageHeightCss = 300, viewportCssHeight = 466)
        assertEquals(1, tiles.size)
        assertEquals(0, tiles[0].yStart)
        assertEquals(300, tiles[0].yEnd)
        assertTrue(FullPageScreenshot.planTiles(0, 466).isEmpty())
    }
}
