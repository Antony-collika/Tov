package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserActionEventsTest {

    @Test
    fun `clipboard change inside action window is reported without content`() {
        val events = ActionEventDiff.diff(
            ActionEventBaseline(clipboardToken = "hash-a"),
            ActionEventBaseline(clipboardToken = "hash-b"),
        )
        assertEquals(listOf(BrowserEventType.CLIPBOARD_CHANGED), events.map { it.type })
        assertEquals(
            "effect: click delivered; clipboard changed; snapshot unchanged.",
            ActionEventDiff.renderEffect("click", events, pageChanged = false, navigated = false),
        )
    }

    @Test
    fun `change before baseline is not attributed to the action`() {
        // Clipboard already changed before the action started: the
        // baseline already holds the new token, so no event.
        val events = ActionEventDiff.diff(
            ActionEventBaseline(clipboardToken = "hash-b", mediaPlaying = true),
            ActionEventBaseline(clipboardToken = "hash-b", mediaPlaying = true),
        )
        assertTrue(events.isEmpty())
        assertEquals(
            "effect: click delivered; the page did not change.",
            ActionEventDiff.renderEffect("click", events, pageChanged = false, navigated = false),
        )
    }

    @Test
    fun `muted fullscreen and permission pending events diff`() {
        val events = ActionEventDiff.diff(
            ActionEventBaseline(mediaMuted = true, fullscreen = false),
            ActionEventBaseline(
                mediaMuted = false, fullscreen = true, permissionPending = true,
            ),
        )
        val types = events.map { it.type }
        assertTrue(BrowserEventType.MEDIA_UNMUTED in types)
        assertTrue(BrowserEventType.FULLSCREEN_ENTERED in types)
        assertTrue(BrowserEventType.PERMISSION_PENDING in types)
    }

    @Test
    fun `media download tab dialog focus and file events diff`() {
        val events = ActionEventDiff.diff(
            ActionEventBaseline(
                mediaPlaying = false,
                downloads = mapOf("d1" to "RUNNING"),
                tabIds = setOf("t1"),
                focusedLabel = "Search",
                chosenFileCount = 0,
            ),
            ActionEventBaseline(
                mediaPlaying = true,
                downloads = mapOf("d1" to "DONE", "d2" to "RUNNING"),
                tabIds = setOf("t1", "t2"),
                dialogOpen = true,
                focusedLabel = "Reply",
                chosenFileCount = 1,
            ),
        )
        val types = events.map { it.type }
        assertTrue(BrowserEventType.MEDIA_PLAYING in types)
        assertTrue(BrowserEventType.DOWNLOAD_FINISHED in types)
        assertTrue(BrowserEventType.DOWNLOAD_STARTED in types)
        assertTrue(BrowserEventType.TAB_OPENED in types)
        assertTrue(BrowserEventType.DIALOG_OPENED in types)
        assertTrue(BrowserEventType.FOCUS_CHANGED in types)
        assertTrue(BrowserEventType.FILE_CHOSEN in types)
    }

    @Test
    fun `page movement alone is not proof the click hit`() {
        assertEquals(
            "effect: click delivered; snapshot changed; " +
                "no destination-state change observed.",
            ActionEventDiff.renderEffect(
                "click", emptyList(), pageChanged = true, navigated = false,
            ),
        )
    }

    @Test
    fun `media idle to loading and playing are destination events`() {
        val loading = ActionEventDiff.diff(
            ActionEventBaseline(mediaState = "not initialized"),
            ActionEventBaseline(mediaState = "loading"),
        )
        assertEquals(listOf(BrowserEventType.MEDIA_LOADING), loading.map { it.type })
        assertEquals(
            "effect: click delivered; media loading; page changed.",
            ActionEventDiff.renderEffect(
                "click", loading, pageChanged = true, navigated = false,
            ),
        )
        val playing = ActionEventDiff.diff(
            ActionEventBaseline(mediaState = "loading"),
            ActionEventBaseline(mediaState = "playing"),
        )
        assertEquals(listOf(BrowserEventType.MEDIA_PLAYING), playing.map { it.type })
    }

    @Test
    fun `scroll movement is a visual page change event`() {
        val events = ActionEventDiff.diff(
            ActionEventBaseline(scrollX = 0, scrollY = 0),
            ActionEventBaseline(scrollX = 0, scrollY = 600),
        )
        assertEquals(listOf(BrowserEventType.PAGE_CHANGED), events.map { it.type })
        assertTrue(events.single().render().contains("scrolled to x=0, y=600"))
    }

    @Test
    fun `virtual screen plan is idempotent from original size`() {
        // 392x708 CSS at dpr 2.75 = 1078x1947 view px. Planning
        // repeatedly from the ORIGINAL size gives the same half
        // surface and scale every time — no cumulative shrink.
        val first = VirtualScreenGeometry.plan(1078, 1947)
        val second = VirtualScreenGeometry.plan(first.originalWidthPx, first.originalHeightPx)
        val third = VirtualScreenGeometry.plan(second.originalWidthPx, second.originalHeightPx)
        assertEquals(first, second)
        assertEquals(second, third)
        assertEquals(539, first.surfaceWidthPx)
        assertEquals(973, first.surfaceHeightPx)
        assertEquals(0.5f, first.scaleX, 0.01f)
        assertEquals(0.5f, first.scaleY, 0.01f)
    }

    @Test
    fun `virtual screen halves surface and density keeping css viewport`() {
        assertEquals(540 to 1200, VirtualScreenGeometry.surfaceSize(1080, 2400))
        assertEquals(220, VirtualScreenGeometry.densityDpi(440))
        // Sensitive rect at CSS (100,200) size 80x40 with half-scale
        // dpr 1.375: mask lands at half the real-screen pixels.
        val m = VirtualScreenGeometry.maskRect(100.0, 200.0, 80.0, 40.0, 1.375, 1.0)
        assertEquals(137.5f, m[0], 0.01f)
        assertEquals(275f, m[1], 0.01f)
        assertEquals(247.5f, m[2], 0.01f)
        assertEquals(330f, m[3], 0.01f)
    }
}
