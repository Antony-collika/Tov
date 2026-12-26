package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizontalOverflowGuardTest {

    @Test
    fun guardOnlyScansWhenDocumentOverflows() {
        val js = HorizontalOverflowGuard.INSTALL_JS
        assertTrue(js.contains("docOverflow"))
        assertTrue(js.contains("scrollWidth"))
        assertTrue(js.contains("if(overflow<=2)"))
        assertTrue(js.contains("r.width<=vw+2"))
        assertTrue(js.contains("'max-width','100vw'"))
    }

    @Test
    fun guardRespectsScrollableClippedTransformedAndOffCanvas() {
        val js = HorizontalOverflowGuard.INSTALL_JS
        assertTrue(js.contains("ox==='auto'"))
        assertTrue(js.contains("ox==='scroll'"))
        assertTrue(js.contains("ox==='hidden'"))
        assertTrue(js.contains("ox==='clip'"))
        assertTrue(js.contains("cs.transform!=='none'"))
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
        assertTrue(js.contains("Math.min(els.length,4000)"))
        assertTrue(js.contains("clamped<50"))
        assertTrue(js.contains("scans<40"))
        assertTrue(js.contains("checks<6?700"))
        assertFalse(js.contains("setInterval"))
    }

    @Test
    fun guardClipsRootOnlyForRealOverflowAndResetsShift() {
        val js = HorizontalOverflowGuard.INSTALL_JS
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
}
