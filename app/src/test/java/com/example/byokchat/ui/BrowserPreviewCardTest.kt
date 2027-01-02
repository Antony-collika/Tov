package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserPreviewStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BrowserPreviewCardTest {

    @Test
    fun previewStatusLabelsStayLiveDoneStopped() {
        assertEquals(
            "LIVE",
            browserPreviewStatusLabel(BrowserPreviewStatus.WORKING),
        )
        assertEquals(
            "DONE",
            browserPreviewStatusLabel(BrowserPreviewStatus.DONE),
        )
        assertEquals(
            "Stopped",
            browserPreviewStatusLabel(BrowserPreviewStatus.STOPPED),
        )
    }

    @Test
    fun viewportAspectSubtractsBrowserChromeAndInsets() {
        val aspect = browserViewportAspect(
            screenWidthDp = 360f,
            screenHeightDp = 800f,
            statusBarDp = 24f,
            navigationBarDp = 0f,
        )
        assertTrue(abs(aspect - 360f / 636f) < 0.001f)
        val withNavigation = browserViewportAspect(
            screenWidthDp = 360f,
            screenHeightDp = 800f,
            statusBarDp = 24f,
            navigationBarDp = 48f,
        )
        assertTrue(abs(withNavigation - 360f / 588f) < 0.001f)
    }

    @Test
    fun defaultPipViewportIsQuarterOfContainerArea() {
        val aspect = 360f / 636f
        val width = browserPipDefaultWidthDp(360f, 620f, aspect)
        val area = width * (width / aspect)
        assertTrue(abs(area - 0.25f * 360f * 620f) < 1f)
    }

    @Test
    fun pipWidthClampsToMinAndContainerLimits() {
        val aspect = 360f / 636f
        assertEquals(
            BROWSER_PIP_MIN_WIDTH_DP,
            browserPipClampWidthDp(40f, 360f, 620f, aspect, 83f),
            0.001f,
        )
        val max = browserPipClampWidthDp(900f, 360f, 620f, aspect, 83f)
        assertTrue(max <= 360f * 0.86f)
        assertTrue(max / aspect + 83f <= 620f * 0.94f + 0.001f)
    }

    @Test
    fun cornerResizeKeepsViewportAspectFromEveryCorner() {
        val aspect = 0.5f
        assertEquals(
            220f,
            browserPipResizeWidthDp(180f, 40f, 80f, false, false, aspect),
            0.001f,
        )
        assertEquals(
            220f,
            browserPipResizeWidthDp(180f, -40f, -80f, true, true, aspect),
            0.001f,
        )
        assertEquals(
            140f,
            browserPipResizeWidthDp(180f, -40f, -80f, false, false, aspect),
            0.001f,
        )
    }

    @Test
    fun pipSnapsToNearestEdge() {
        assertEquals(12f, browserPipSnapXDpx(40f, 180f, 360f), 0.001f)
        assertEquals(168f, browserPipSnapXDpx(150f, 180f, 360f), 0.001f)
    }

    @Test
    fun controlScaleShrinksWithFrameWithinLimits() {
        assertEquals(0.72f, browserPipControlScale(100f), 0.001f)
        assertEquals(1f, browserPipControlScale(180f), 0.001f)
        assertEquals(1.25f, browserPipControlScale(400f), 0.001f)
    }

    @Test
    fun nearBottomAndArrowUseFirstVisibleItem() {
        assertTrue(browserPreviewNearBottom(0, 20, 64))
        assertFalse(browserPreviewNearBottom(0, 80, 64))
        assertFalse(browserPreviewNearBottom(1, 0, 64))
        assertFalse(browserPreviewShowScrollArrow(0, 20, 64))
        assertTrue(browserPreviewShowScrollArrow(0, 80, 64))
        assertTrue(browserPreviewShowScrollArrow(1, 0, 64))
    }

    @Test
    fun fabInArrowZoneIsPushedAboveArrow() {
        assertTrue(
            518f == browserFabPushedUpY(
                fabX = 288f,
                fabY = 568f,
                fabSizePx = 58f,
                containerWidthPx = 360f,
                containerHeightPx = 640f,
                arrowSizePx = 40f,
                arrowEndMarginPx = 14f,
                arrowBottomMarginPx = 12f,
                gapPx = 12f,
            ),
        )
    }

    @Test
    fun fabOutsideArrowZoneStaysPut() {
        assertNull(
            browserFabPushedUpY(
                fabX = 14f,
                fabY = 568f,
                fabSizePx = 58f,
                containerWidthPx = 360f,
                containerHeightPx = 640f,
                arrowSizePx = 40f,
                arrowEndMarginPx = 14f,
                arrowBottomMarginPx = 12f,
                gapPx = 12f,
            ),
        )
        assertNull(
            browserFabPushedUpY(
                fabX = 288f,
                fabY = 500f,
                fabSizePx = 58f,
                containerWidthPx = 360f,
                containerHeightPx = 640f,
                arrowSizePx = 40f,
                arrowEndMarginPx = 14f,
                arrowBottomMarginPx = 12f,
                gapPx = 12f,
            ),
        )
    }
}
