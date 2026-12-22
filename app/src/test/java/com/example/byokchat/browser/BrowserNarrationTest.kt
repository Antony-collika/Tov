package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Speak-before-action heads-up timing (Duy, 20/12/2026). */
class BrowserNarrationTest {

    private var now = 1_000L
    private val gate = BrowserNarrationGate { now }
    private val cid = "conv-1"

    private fun pop() = gate.visible.value[cid]

    @Test
    fun `speech shows before tool and stays through it`() {
        gate.roundText(cid, "main", "m1", "Opening the page.")
        assertEquals("Opening the page.", pop()?.text)
        assertEquals(1_000L, pop()?.at)
        assertEquals("main", pop()?.owner)
        now = 4_500L
        gate.toolStarting(cid)
        assertEquals("Opening the page.", pop()?.text)
        // Dismiss clock refreshes at tool start, so speech made
        // before the action is still up when it happens.
        assertEquals(4_500L, pop()?.at)
        gate.actionExecuted(cid)
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Opening the page.", pop()?.text)
    }

    @Test
    fun `streaming updates preserve first shown time`() {
        gate.roundText(cid, "main", "m1", "Now tapping ")
        now = 4_000L
        gate.roundText(cid, "main", "m1", "Now tapping the video.")
        assertEquals("Now tapping the video.", pop()?.text)
        assertEquals(1_000L, pop()?.at)
        now = 6_000L
        gate.roundText(cid, "main", "m2", "Next round.")
        assertEquals(6_000L, pop()?.at)
    }

    @Test
    fun `sub speech overwrites and delegate finish does not resurrect main`() {
        gate.roundText(cid, "main", "m1", "Asking Web to check.")
        gate.toolStarting(cid)
        gate.roundText(cid, "web", "s1", "Opening YouTube.")
        assertEquals("Opening YouTube.", pop()?.text)
        assertEquals("web", pop()?.owner)
        gate.toolFinished(cid, "web", completed = true)
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Opening YouTube.", pop()?.text)
    }

    @Test
    fun `final round shows, blank and cancelled never resurrect`() {
        gate.roundFinished(cid, "main", "m1", "Done.")
        assertEquals("Done.", pop()?.text)
        gate.roundText(cid, "main", "m2", "")
        gate.toolStarting(cid)
        gate.actionExecuted(cid)
        gate.toolFinished(cid, "main", completed = false)
        assertEquals("Done.", pop()?.text)
    }

    @Test
    fun `dismissed or expired heads-up never reappears`() {
        gate.roundText(cid, "main", "m1", "Opening the page.")
        // User taps it away: removed for good, leaving and returning
        // to the Browser screen cannot resurrect it.
        gate.dismiss(cid, "m1", 1_000L)
        assertNull(pop())
        // A stale dismiss never removes a newer pop.
        gate.roundText(cid, "main", "m2", "Next round.")
        gate.dismiss(cid, "m1", 1_000L)
        assertEquals("Next round.", pop()?.text)
        // Expiry is judged from first shown / last tool-start refresh.
        assertTrue(!gate.isExpired(pop()!!))
        now = 1_000L + BrowserNarrationGate.AUTO_DISMISS_MS
        assertTrue(gate.isExpired(pop()!!))
        gate.dismiss(cid, "m2", 1_000L)
        assertNull(pop())
    }

    @Test
    fun `conversations do not leak into each other`() {
        gate.roundFinished(cid, "main", "m1", "Here.")
        gate.roundText("conv-2", "main", "m2", "Elsewhere.")
        assertEquals("Here.", pop()?.text)
        assertEquals("Elsewhere.", gate.visible.value["conv-2"]?.text)
    }
}
