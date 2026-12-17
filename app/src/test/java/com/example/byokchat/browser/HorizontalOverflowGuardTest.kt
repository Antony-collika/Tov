package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizontalOverflowGuardTest {

    @Test
    fun guardOnlyScansWhenDocumentOverflows() {
        val js = HorizontalOverflowGuard.INSTALL_JS
        // Cheap gate first: a fitting page is never scanned or
        // shrunk.
        assertTrue(js.contains("docOverflow"))
        assertTrue(js.contains("scrollWidth"))
        assertTrue(js.contains("if(overflow<=2)"))
        // Clamp is to viewport width, only wider-than-viewport
        // elements.
        assertTrue(js.contains("r.width<=vw+2"))
        assertTrue(js.contains("'max-width','100vw'"))
    }

    @Test
    fun guardRespectsScrollableClippedTransformedAndOffCanvas() {
        val js = HorizontalOverflowGuard.INSTALL_JS
        // Scrollable / clipped ancestors are contained by design.
        assertTrue(js.contains("ox==='auto'"))
        assertTrue(js.contains("ox==='scroll'"))
        assertTrue(js.contains("ox==='hidden'"))
        assertTrue(js.contains("ox==='clip'"))
        // Transformed elements/ancestors: drawers, carousels.
        assertTrue(js.contains("cs.transform!=='none'"))
        // Fully off-canvas and fixed/absolute overlays untouched.
        assertTrue(js.contains("r.left>=vw||r.right<=0"))
        assertTrue(js.contains("cs.position==='fixed'"))
        assertTrue(js.contains("cs.position==='absolute'"))
    }

    @Test
    fun guardIsEventIdleThrottledAndCapped() {
        val js = HorizontalOverflowGuard.INSTALL_JS
        assertTrue(js.contains("requestIdleCallback"))
        assertTrue(js.contains("MutationObserver"))
        assertTrue(js.contains("addEventListener('resize'"))
        // No continuous full-page scanning: element and clamp caps,
        // scan count cap, backing-off check interval.
        assertTrue(js.contains("Math.min(els.length,4000)"))
        assertTrue(js.contains("clamped<50"))
        assertTrue(js.contains("scans<40"))
        assertTrue(js.contains("checks<6?700"))
        assertFalse(js.contains("setInterval"))
    }

    @Test
    fun guardClipsRootOnlyForRealOverflowAndResetsShift() {
        val js = HorizontalOverflowGuard.INSTALL_JS
        // overflow-x:clip, not hidden, so sticky keeps working;
        // only past a real-overflow threshold, removed when the
        // document fits again.
        assertTrue(js.contains("overflow-x:clip"))
        assertFalse(js.contains("overflow-x:hidden"))
        assertTrue(js.contains("overflow>24"))
        assertTrue(js.contains("setRootClip(false)"))
        assertTrue(js.contains("window.scrollTo(0,window.scrollY)"))
    }

    @Test
    fun guardExemptsCloudflareAndRemoveUndoesEverything() {
        assertTrue(
            HorizontalOverflowGuard.INSTALL_JS
                .contains("challenges.cloudflare.com"),
        )
        val remove = HorizontalOverflowGuard.REMOVE_JS
        assertTrue(remove.contains("__tovOverflowGuard=false"))
        assertTrue(remove.contains("disconnect()"))
        assertTrue(remove.contains("tov-overflow-clip"))
        assertTrue(remove.contains("data-tov-clamped"))
        assertTrue(remove.contains("removeProperty('max-width')"))
    }

    @Test
    fun screenshotMetricsCountLoadingViewportImagesAndSidewaysScroll() {
        val js = WebViewDriver.SCREENSHOT_METRICS_JS
        assertTrue(js.contains("imgLoading"))
        assertTrue(js.contains("!img.complete"))
        assertTrue(js.contains("data-src"))
        assertTrue(js.contains("scrollX"))
        assertTrue(js.contains("docW"))
        // Viewport-bounded: off-screen lazy images do not count.
        assertTrue(js.contains("ir.top >= window.innerHeight"))
        assertTrue(js.contains("ir.left >= window.innerWidth"))
    }
}
