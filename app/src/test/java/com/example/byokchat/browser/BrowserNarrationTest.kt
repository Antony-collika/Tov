package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Narration pop timing: previous round stays while the next streams,
 * hides immediately before a tool, current round shows only after
 * the action is executed (navigate) or the tool finishes (the rest,
 * screenshot included).
 */
class BrowserNarrationTest {

    private var now = 1_000L
    private val gate = BrowserNarrationGate { now }
    private val cid = "conv-1"

    private fun visibleText(): String? = gate.visible.value[cid]?.text

    @Test
    fun `previous pop stays while next round streams, hides before tool, current shows on navigate`() {
        // Round 1 finishes its tool: its text is up.
        gate.roundText(cid, "main", "m1", "Opening the page.")
        gate.toolStarting(cid)
        assertNull(visibleText())
        now = 2_000L
        gate.actionExecuted(cid) // navigate issued, page still settling
        assertEquals("Opening the page.", visibleText())
        assertEquals(2_000L, gate.visible.value[cid]?.at)
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Opening the page.", visibleText())

        // Round 2 streams: previous pop stays, new text held back.
        gate.roundText(cid, "main", "m2", "Now tapping ")
        gate.roundText(cid, "main", "m2", "Now tapping the video.")
        assertEquals("Opening the page.", visibleText())

        // Immediately before the tool runs the pop comes down…
        gate.toolStarting(cid)
        assertNull(visibleText())
        // …and the current round shows once the action is executed,
        // without waiting for the tool (settle + snapshot) to finish.
        gate.actionExecuted(cid)
        assertEquals("Now tapping the video.", visibleText())
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Now tapping the video.", visibleText())
    }

    @Test
    fun `screenshot tool keeps pop down for the whole capture`() {
        gate.roundFinished(cid, "main", "m1", "Let me look.")
        assertEquals("Let me look.", visibleText())
        gate.roundText(cid, "main", "m2", "Taking a screenshot.")
        gate.toolStarting(cid)
        assertNull(visibleText())
        // No actionExecuted signal on the screenshot path: nothing
        // shows until the capture is done.
        assertNull(visibleText())
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Taking a screenshot.", visibleText())
    }

    @Test
    fun `final round shows at once, blank round shows nothing`() {
        gate.roundText(cid, "main", "m1", "Working on it.")
        gate.toolStarting(cid)
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Working on it.", visibleText())

        // Tool-only round: no text of its own, older text not re-shown.
        gate.roundText(cid, "main", "m2", "")
        gate.toolStarting(cid)
        gate.actionExecuted(cid)
        assertNull(visibleText())
        gate.toolFinished(cid, "main", completed = true)
        assertNull(visibleText())

        // Final answer round.
        gate.roundFinished(cid, "main", "m3", "Done — the video is playing.")
        assertEquals("Done — the video is playing.", visibleText())
    }

    @Test
    fun `cancelled tool never shows its round text`() {
        gate.roundText(cid, "main", "m1", "Opening the page.")
        gate.toolStarting(cid)
        gate.toolFinished(cid, "main", completed = false)
        assertNull(visibleText())
        // And a late action signal cannot resurrect it.
        gate.actionExecuted(cid)
        assertNull(visibleText())
    }

    @Test
    fun `delegated sub does not overwrite main pending text`() {
        // Main delegates; its text is pending while the delegate tool runs.
        gate.roundText(cid, "main", "m1", "Asking Web to check.")
        gate.toolStarting(cid)
        // The sub narrates and acts: its text shows on its action.
        gate.roundText(cid, "web", "s1", "Opening YouTube.")
        gate.toolStarting(cid)
        gate.actionExecuted(cid)
        assertEquals("Opening YouTube.", visibleText())
        gate.toolFinished(cid, "web", completed = true)
        assertEquals("Opening YouTube.", visibleText())
        // Delegate returns: Main's own pending text, not the sub's.
        gate.toolFinished(cid, "main", completed = true)
        assertEquals("Asking Web to check.", visibleText())
    }

    @Test
    fun `conversations do not leak into each other`() {
        gate.roundFinished(cid, "main", "m1", "Here.")
        gate.roundText("conv-2", "main", "m2", "Elsewhere.")
        gate.toolStarting("conv-2")
        assertEquals("Here.", visibleText())
        assertNull(gate.visible.value["conv-2"])
    }
}
