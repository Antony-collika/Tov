package com.example.byokchat.browser

import com.example.byokchat.tools.DistilledBounds
import com.example.byokchat.tools.DistilledElement
import com.example.byokchat.tools.RefEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WireframePlannerTest {
    private fun entry(
        ref: Int,
        role: String,
        label: String,
        bounds: DistilledBounds,
        locked: Boolean = false,
        sensitiveKind: String? = null,
        inView: Boolean = true,
    ) = RefEntry(
        ref,
        DistilledElement(
            role = role,
            label = label,
            type = role,
            isLocked = locked,
            sensitiveKind = sensitiveKind,
            bounds = bounds,
            inView = inView,
            value = if (locked) "secret-value" else null,
        ),
    )

    @Test
    fun clipsToViewportAndKeepsRefs() {
        val boxes = WireframePlanner.plan(
            listOf(
                entry(3, "button", "Search", DistilledBounds(-20, 10, 100, 40)),
                entry(4, "link", "Below", DistilledBounds(0, 900, 100, 40), inView = false),
            ),
            viewportWidth = 392,
            viewportHeight = 708,
        )
        assertEquals(1, boxes.size)
        assertEquals(3, boxes[0].ref)
        assertEquals(0.0, boxes[0].left, 0.001)
        assertEquals(80.0, boxes[0].right, 0.001)
    }

    @Test
    fun placeholdersForMediaImageCanvas() {
        val boxes = WireframePlanner.plan(
            listOf(
                entry(1, "video", "", DistilledBounds(0, 0, 392, 220)),
                entry(2, "img", "Cover", DistilledBounds(0, 230, 100, 60)),
                entry(3, "canvas", "", DistilledBounds(0, 300, 200, 100)),
            ),
            392, 708,
        )
        assertTrue(boxes.all { it.placeholder })
        assertEquals("VIDEO", boxes[0].label)
        assertEquals("CANVAS", boxes[2].label)
    }

    @Test
    fun lockedFieldShowsGenericLabelOnly() {
        val boxes = WireframePlanner.plan(
            listOf(
                entry(
                    7, "textbox", "My password field",
                    DistilledBounds(10, 10, 200, 40),
                    locked = true, sensitiveKind = "password",
                ),
            ),
            392, 708,
        )
        assertEquals("Password", boxes[0].label)
        assertFalse(boxes[0].label.contains("secret"))
        assertTrue(boxes[0].locked)
    }

    @Test
    fun capKeepsInteractiveAndPlaceholders() {
        val entries = (1..100).map { i ->
            entry(
                i,
                if (i > 95) "button" else "heading",
                "Item $i",
                DistilledBounds(0, i * 5, 100, 20),
            )
        }
        val boxes = WireframePlanner.plan(entries, 392, 708, cap = 10)
        assertEquals(10, boxes.size)
        assertTrue(boxes.any { it.kind == "button" })
    }

    @Test
    fun outputSizePreservesAspectAndBounds() {
        val (w, h) = WireframePlanner.outputSize(392, 708)
        assertTrue(w in 1..720)
        assertTrue(h in 1..1280)
        assertEquals(392.0 / 708.0, w.toDouble() / h.toDouble(), 0.01)
    }
}
