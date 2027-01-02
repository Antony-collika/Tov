package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserPreviewStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun anchorStaysWhileReadingAbove() {
        assertFalse(
            browserPreviewShouldMoveAnchor(
                anchorMessageId = "old",
                latestAssistantMessageId = "new",
                followNewest = false,
                nearBottom = false,
                pendingSendMove = false,
                anchorVisible = true,
            ),
        )
    }

    @Test
    fun anchorMovesOnSendFollowNearBottomOrMissingAnchor() {
        assertTrue(
            browserPreviewShouldMoveAnchor(
                anchorMessageId = "old",
                latestAssistantMessageId = "new",
                followNewest = false,
                nearBottom = false,
                pendingSendMove = true,
                anchorVisible = true,
            ),
        )
        assertTrue(
            browserPreviewShouldMoveAnchor(
                anchorMessageId = "old",
                latestAssistantMessageId = "new",
                followNewest = true,
                nearBottom = false,
                pendingSendMove = false,
                anchorVisible = true,
            ),
        )
        assertTrue(
            browserPreviewShouldMoveAnchor(
                anchorMessageId = "old",
                latestAssistantMessageId = "new",
                followNewest = false,
                nearBottom = true,
                pendingSendMove = false,
                anchorVisible = true,
            ),
        )
        assertTrue(
            browserPreviewShouldMoveAnchor(
                anchorMessageId = "gone",
                latestAssistantMessageId = "new",
                followNewest = false,
                nearBottom = false,
                pendingSendMove = false,
                anchorVisible = false,
            ),
        )
        assertFalse(
            browserPreviewShouldMoveAnchor(
                anchorMessageId = "new",
                latestAssistantMessageId = "new",
                followNewest = true,
                nearBottom = true,
                pendingSendMove = true,
                anchorVisible = true,
            ),
        )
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
