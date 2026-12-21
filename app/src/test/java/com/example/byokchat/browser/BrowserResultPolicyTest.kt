package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class BrowserResultPolicyTest {
    @Test
    fun unchangedSnapshotIsShortAndSaysDoNotRepeat() {
        val page = "Page: Example\n- button \"Play\" [ref=1]"
        val delivery = SnapshotDelta.deliver(page, page)
        assertFalse(delivery.changed)
        assertTrue(delivery.delta)
        assertTrue(delivery.text.contains("No change"))
        assertFalse(delivery.text.contains("[ref=1]"))
    }

    @Test
    fun smallChangeReturnsOnlyDeltaLines() {
        val before = (1..20).joinToString("\n") { "- item $it [ref=$it]" }
        val after = before + "\n- link \"Vietsub #1\" [ref=79]"
        val delivery = SnapshotDelta.deliver(before, after)
        assertTrue(delivery.changed)
        assertTrue(delivery.delta)
        assertTrue(delivery.text.contains("+ - link \"Vietsub #1\" [ref=79]"))
        assertFalse(delivery.text.contains("item 1 [ref=1]"))
    }

    @Test
    fun largeChangeReturnsFullSnapshot() {
        val before = (1..20).joinToString("\n") { "old $it" }
        val after = (1..20).joinToString("\n") { "new $it" }
        val delivery = SnapshotDelta.deliver(before, after)
        assertFalse(delivery.delta)
        assertEquals(after, delivery.text)
    }

    @Test
    fun circuitBreakerRefusesThirdIdenticalAttempt() {
        assertFalse(BrowserCircuitBreaker.shouldRefuse(1))
        assertTrue(BrowserCircuitBreaker.shouldRefuse(2))
        assertTrue(
            BrowserCircuitBreaker.refusal("drag_point", "the start point was outside the page")
                .contains("same cause: the start point was outside the page"),
        )
    }

    @Test
    fun screenshotPolicyRejectsBlankBlackAndPartialFrames() {
        assertTrue(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(1.0, 0.0, 0.0, 1, 1.0),
            )!!.contains("blank white"),
        )
        assertTrue(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(0.0, 0.99, 0.0, 2, 0.0),
            )!!.contains("black"),
        )
        assertTrue(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(0.5, 0.0, 0.0, 40, 0.5),
            )!!.contains("blank band"),
        )
        assertNull(
            ScreenshotFramePolicy.rejectionCause(
                ScreenshotFrameStats(0.4, 0.05, 0.0, 80, 0.1),
            ),
        )
    }

    @Test
    fun screenshotReadinessWaitsOnLoadingImagesNotWhiteness() {
        // No loading images: capture immediately, however white
        // the page is (whiteness is not the criterion).
        assertFalse(ScreenshotImageReadiness.shouldRetake(0, 0))
        assertNull(ScreenshotImageReadiness.incompleteCause(0, 0))
        // Loading viewport images: retake, bounded at 2.
        assertTrue(ScreenshotImageReadiness.shouldRetake(3, 0))
        assertTrue(ScreenshotImageReadiness.shouldRetake(3, 1))
        assertFalse(ScreenshotImageReadiness.shouldRetake(3, 2))
        assertFalse(ScreenshotImageReadiness.shouldRetake(3, 5))
        // Still loading after the bound: specific cause, and only
        // then — a retake that fixed it says nothing.
        assertNull(ScreenshotImageReadiness.incompleteCause(3, 1))
        val cause = ScreenshotImageReadiness.incompleteCause(3, 2)
        assertTrue(cause!!.contains("3 image(s)"))
        assertTrue(cause.contains("still loading after 2 retakes"))
        assertTrue(ScreenshotImageReadiness.retakeDelayMs(1) > 0)
        assertTrue(
            ScreenshotImageReadiness.retakeDelayMs(2) >
                ScreenshotImageReadiness.retakeDelayMs(1),
        )
    }

    @Test
    fun transitionFrameIsNeverCaptured() {
        fun reason(
            phase: BrowserScreenTransition.Phase =
                BrowserScreenTransition.Phase.SETTLED,
            phaseAgeMs: Long = 5_000,
            alpha: Float = 1f,
            translated: Boolean = false,
            layoutRequested: Boolean = false,
            attached: Boolean = true,
            shown: Boolean = true,
            attachAgeMs: Long = 5_000,
        ) = ScreenshotTransitionReadiness.unstableReason(
            phase, phaseAgeMs, alpha, translated, layoutRequested,
            attached, shown, attachAgeMs,
        )
        // Settled screen, opaque, layout done, stable frame: capture.
        assertNull(reason())
        // Crossfade either way: blended Chat+Browser, never capture.
        assertTrue(
            reason(BrowserScreenTransition.Phase.ENTERING)!!
                .contains("still entering"),
        )
        assertTrue(
            reason(BrowserScreenTransition.Phase.EXITING)!!
                .contains("leaving"),
        )
        // Just closed: exit transition may still be running.
        assertTrue(
            reason(BrowserScreenTransition.Phase.ABSENT, phaseAgeMs = 100)!!
                .contains("just closed"),
        )
        // Never registered / long absent does not block.
        assertNull(
            reason(
                BrowserScreenTransition.Phase.ABSENT,
                phaseAgeMs = Long.MAX_VALUE,
            ),
        )
        // Alpha blending, translation, pending layout, fresh attach.
        assertTrue(reason(alpha = 0.5f)!!.contains("alpha-blended"))
        assertTrue(reason(translated = true)!!.contains("translated"))
        assertTrue(reason(layoutRequested = true)!!.contains("not settled"))
        assertTrue(reason(attachAgeMs = 10)!!.contains("just attached"))
        assertTrue(reason(attached = false)!!.contains("not attached"))
        assertTrue(reason(shown = false)!!.contains("not shown"))
        // Bounded retakes, then a specific-cause refusal.
        assertTrue(ScreenshotTransitionReadiness.shouldRetake("x", 0))
        assertTrue(ScreenshotTransitionReadiness.shouldRetake("x", 2))
        assertFalse(ScreenshotTransitionReadiness.shouldRetake("x", 3))
        assertFalse(ScreenshotTransitionReadiness.shouldRetake(null, 0))
        val cause = ScreenshotTransitionReadiness.unstableCause(
            "the Browser screen was still entering (transition not finished)", 3,
        )
        assertTrue(cause.contains("still entering"))
        assertTrue(cause.contains("after 3 retakes"))
        assertTrue(cause.contains("mix two screens"))
        // Total wait covers a full crossfade but stays bounded.
        val total = (1..ScreenshotTransitionReadiness.MAX_RETAKES)
            .sumOf { ScreenshotTransitionReadiness.retakeDelayMs(it) }
        assertTrue(total in 700..2_000)
    }

    @Test
    fun staleParkedGeometryNeedsFullFrameRestore() {
        val matchParent = -1
        fun needs(
            width: Int = matchParent,
            height: Int = matchParent,
            left: Int = 0,
            top: Int = 0,
            right: Int = 0,
            bottom: Int = 0,
            tx: Float = 0f,
            ty: Float = 0f,
        ) = WebViewFramePolicy.needsFullFrameRestore(
            width, height, left, top, right, bottom, tx, ty, matchParent,
        )
        // Already full-frame: no restore, no relayout churn.
        assertFalse(needs())
        // Parked fixed size / margins / translation: restore.
        assertTrue(needs(width = 1080, height = 1800))
        assertTrue(needs(left = 0, top = 240))
        assertTrue(needs(right = 12))
        assertTrue(needs(bottom = 8))
        assertTrue(needs(tx = -40f))
        assertTrue(needs(ty = 16f))
        // Missing params (0) also restore.
        assertTrue(needs(width = 0, height = 0))
    }

    @Test
    fun handbackOnlyWhileTaskAliveAfterTakeover() {
        assertTrue(
            HandbackPolicy.visible(
                TabMode.AI_COLLAB, BrowserOwnership.UserDriving,
                taskActive = true, takeoverActive = true, takeoverExpired = false,
            ),
        )
        assertFalse(
            HandbackPolicy.visible(
                TabMode.AI_COLLAB, BrowserOwnership.UserDriving,
                taskActive = false, takeoverActive = true, takeoverExpired = false,
            ),
        )
        assertFalse(
            HandbackPolicy.visible(
                TabMode.USER, BrowserOwnership.UserDriving,
                taskActive = true, takeoverActive = true, takeoverExpired = false,
            ),
        )
    }

    @Test
    fun virtualHostedNeverClassifiesAsFull() {
        // Shown + visible window inside the virtual Presentation is
        // still virtual, never FULL/PixelCopy.
        assertEquals(
            BrowserPresentation.VIRTUAL_SCREEN,
            PresentationClassifier.classify(
                virtualHosted = true, shown = true, windowVisible = true,
                widthPx = 1078, heightPx = 1947,
            ),
        )
        assertEquals(
            BrowserPresentation.FULL,
            PresentationClassifier.classify(
                virtualHosted = false, shown = true, windowVisible = true,
                widthPx = 1078, heightPx = 1947,
            ),
        )
    }

    @Test
    fun cellGridParse() {
        assertEquals("C10", CellGrid.name(2, 9))
        // center is the cell centre; top/bottom-left/right are
        // at 750/250 within the cell (Duy, 21/12/2026).
        val centre = CellGrid.parse("C10", 0) as CellGrid.Parsed.Ok
        assertEquals(250, centre.centreX)
        assertEquals(527, centre.centreY)
        val e11TopLeft = CellGrid.parse("E11", 2) as CellGrid.Parsed.Ok
        assertEquals(425, e11TopLeft.centreX)
        assertEquals(569, e11TopLeft.centreY)
        assertEquals(475, (CellGrid.parse("E11", 1) as CellGrid.Parsed.Ok).centreX)
        assertEquals(597, (CellGrid.parse("E11", 4) as CellGrid.Parsed.Ok).centreY)
        assertEquals(425, (CellGrid.parse("E11", 3) as CellGrid.Parsed.Ok).centreX)
        // Position is required, and the old cluster syntax is refused
        // with its specific cause and the replacement form.
        val missing = CellGrid.parse("E11", null) as CellGrid.Parsed.Error
        assertTrue(missing.cause.contains("without a position"))
        assertTrue(missing.cause.contains("Position is required"))
        val cluster = CellGrid.parse("A12+B12", 0) as CellGrid.Parsed.Error
        assertTrue(cluster.cause.contains("Cluster syntax"))
        assertTrue(cluster.cause.contains("no longer used"))
        assertTrue(cluster.cause.contains("(E11, top-left)"))
        assertTrue(CellGrid.parse("E11", 5) is CellGrid.Parsed.Error)
        // Zoom sub-grid is sparse 6x9 (A-F, 1-9), same in drawing
        // and tap parsing; the position applies inside the sub-cell.
        val sub = CellGrid.parse("A4.D2", 0) as CellGrid.Parsed.Ok
        assertEquals(58, sub.centreX)
        assertEquals(175, sub.centreY)
        val subTopRight = CellGrid.parse("A4.D2", 1) as CellGrid.Parsed.Ok
        assertTrue(subTopRight.centreX > sub.centreX)
        assertTrue(subTopRight.centreY < sub.centreY)
        assertTrue(CellGrid.parse("A4.G2", 0) is CellGrid.Parsed.Error)
        assertTrue(CellGrid.parse("A4.D10", 0) is CellGrid.Parsed.Error)
        assertTrue(CellGrid.parse("A4.D2+A4.E2", 0) is CellGrid.Parsed.Error)
        assertTrue(CellGrid.parse("Z99", 0) is CellGrid.Parsed.Error)
        // Spreadsheet header: ~30px at 1011px wide, scaled by width.
        val region = CellGrid.parseZoom("A1:F5")!!
        assertEquals(6, region.cols); assertEquals(5, region.rows)
        assertEquals("A1:F5", CellGrid.parseZoom("F5:A1")!!.label)
        assertEquals("A4", CellGrid.parseZoom("A4")!!.label)
        assertEquals(null, CellGrid.parseZoom("A1:K5"))
        assertTrue(CellGrid.parse("A1:F5.D2", 2) is CellGrid.Parsed.Ok)
        assertTrue(CellGrid.parse("A1:F5.D2+A1:F5.E2", 2) is CellGrid.Parsed.Error)
        assertEquals(30f, CellGrid.headerTextPx(1011), 0.01f)
        assertTrue(CellGrid.headerTextPx(588) in 17f..18f)
        assertTrue(CellGrid.gutterPx(588) > CellGrid.headerTextPx(588))
    }

    @Test
    fun scrollClickPolicyTouchesScrollsOrFallsBack() {
        // In viewport, unobscured: touch the real centre.
        assertEquals(ScrollClickPolicy.Decision.TOUCH,
            ScrollClickPolicy.decide(500, 120, false, false, afterScroll = false))
        // Outside: scroll centre toward y=500 first.
        assertEquals(ScrollClickPolicy.Decision.SCROLL_THEN_TOUCH,
            ScrollClickPolicy.decide(500, 1400, false, false, afterScroll = false))
        // After scroll, only the middle zone is touched.
        assertEquals(ScrollClickPolicy.Decision.TOUCH,
            ScrollClickPolicy.decide(500, 500, false, false, afterScroll = true))
        assertEquals(ScrollClickPolicy.Decision.TOUCH,
            ScrollClickPolicy.decide(500, 400, false, false, afterScroll = true))
        // Cannot centre (video at page top): code fallback, no near-middle touch.
        assertEquals(ScrollClickPolicy.Decision.FALLBACK_CODE,
            ScrollClickPolicy.decide(500, 180, false, false, afterScroll = true))
        // Obscured, sticky needing scroll, unmeasurable: silent fallback.
        assertEquals(ScrollClickPolicy.Decision.FALLBACK_CODE,
            ScrollClickPolicy.decide(500, 500, true, false, afterScroll = false))
        assertEquals(ScrollClickPolicy.Decision.FALLBACK_CODE,
            ScrollClickPolicy.decide(500, 1400, false, true, afterScroll = false))
        assertEquals(ScrollClickPolicy.Decision.FALLBACK_CODE,
            ScrollClickPolicy.decide(null, null, false, false, afterScroll = false))
        assertEquals(ScrollClickPolicy.Decision.FALLBACK_CODE,
            ScrollClickPolicy.decide(1200, 500, false, false, afterScroll = false))
    }

    @Test
    fun screenshotSizeStandardisesBothPathsToWidth588() {
        assertEquals(588, ScreenshotSize.WIDTH_PX)
        assertEquals(1062, ScreenshotSize.heightPx(868, 1568))
        assertEquals(1061, ScreenshotSize.heightPx(539, 973))
        assertEquals(1075, ScreenshotSize.heightPx(875, 1600))
    }

    @Test
    fun touchLockNeverShowsWhileVirtualHosted() {
        assertTrue(TouchLockPolicy.shouldShow(agentDriving = true, selecting = false, virtualHosted = false))
        assertFalse(TouchLockPolicy.shouldShow(agentDriving = true, selecting = false, virtualHosted = true))
        assertFalse(TouchLockPolicy.shouldShow(agentDriving = false, selecting = false, virtualHosted = false))
        assertFalse(TouchLockPolicy.shouldShow(agentDriving = true, selecting = true, virtualHosted = false))
    }

    @Test
    fun virtualScreenReleaseIsIdempotent() {
        // Nothing hosted, nothing left: a second release (capture
        // finally after Browser reclaimed mid-capture) is a no-op
        // and must not detach the WebView from the Browser screen.
        assertFalse(
            VirtualScreenReleasePolicy.needed(
                hosted = false, hasPresentation = false,
                hasDisplay = false, hasReader = false,
            ),
        )
        assertTrue(
            VirtualScreenReleasePolicy.needed(
                hosted = true, hasPresentation = false,
                hasDisplay = false, hasReader = false,
            ),
        )
        assertTrue(
            VirtualScreenReleasePolicy.needed(
                hosted = false, hasPresentation = true,
                hasDisplay = false, hasReader = false,
            ),
        )
    }

    @Test
    fun virtualScreenReleasedAfterCaptureSuccessFailureAndCancellation() = runBlocking {
        var releases = 0
        val ok = VirtualScreenLifecycle.capture(release = { releases++ }) { "shot" }
        assertEquals("shot", ok)
        assertEquals(1, releases)
        val failed = runCatching {
            VirtualScreenLifecycle.capture(release = { releases++ }) {
                throw IllegalStateException("no frame")
            }
        }.exceptionOrNull()
        assertTrue(failed is IllegalStateException)
        assertEquals(2, releases)
        val cancelled = runCatching {
            VirtualScreenLifecycle.capture(release = { releases++ }) {
                throw CancellationException("cancelled")
            }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertEquals(3, releases)
    }

    @Test
    fun scrollPositionReportsEdges() {
        val bottom = ScrollPosition(0, 1400, 360, 640, 360, 2040)
        assertTrue(bottom.atBottom)
        assertTrue(bottom.render("down").contains("bottom reached"))
        assertTrue(bottom.render("down").contains("y=1400"))
        val middle = ScrollPosition(0, 600, 360, 640, 360, 2040)
        assertFalse(middle.atBottom)
        assertFalse(middle.render("down").contains("bottom reached"))
        val top = ScrollPosition(0, 0, 360, 640, 360, 2040)
        assertTrue(top.render("up").contains("top reached"))
    }
}
