package com.example.byokchat.browser

import com.example.byokchat.tools.DistilledBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WireframePlannerTest {
    private fun el(
        text: String,
        bounds: DistilledBounds,
        kind: String = "text",
        actionable: Boolean = false,
        selected: Boolean = false,
        locked: Boolean = false,
        sensitiveKind: String? = null,
        layer: Int = 0,
        visibleFraction: Double = 1.0,
    ) = AiViewElement(
        bounds = bounds, text = text, kind = kind, actionable = actionable,
        selected = selected, locked = locked, sensitiveKind = sensitiveKind,
        layer = layer, visibleFraction = visibleFraction,
    )

    private fun page(elements: List<AiViewElement>, w: Int = 392, h: Int = 708) =
        AiViewPage(elements, viewportWidth = w, viewportHeight = h)

    @Test
    fun roleLessChipEntersAiView() {
        // YouTube-style chips: no button/link role, just visible text
        // with a hit region. They must not be dropped for being small.
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el("All", DistilledBounds(80, 90, 64, 36), kind = "action", actionable = true, selected = true),
                    el("Music", DistilledBounds(156, 90, 84, 36), kind = "action", actionable = true),
                    el("Youth music", DistilledBounds(252, 90, 120, 36), kind = "action", actionable = true),
                    el("12K views", DistilledBounds(120, 430, 80, 18)),
                    el("Home", DistilledBounds(40, 660, 64, 40), kind = "action", actionable = true),
                ),
            ),
        )
        assertEquals(
            listOf("All", "Music", "Youth music", "12K views", "Home"),
            boxes.map { it.text },
        )
        assertTrue(boxes.first().selected)
    }

    @Test
    fun fullTextIsKeptWhole() {
        val title = "Playlist 'một ngày trăm họ - một đời đôi ta' Những Bản Hits Nhạc Ballad Chill Hay Nhất"
        val boxes = WireframePlanner.plan(
            page(listOf(el(title, DistilledBounds(64, 400, 300, 52), kind = "action", actionable = true))),
        )
        assertEquals(1, boxes.size)
        assertEquals(title, boxes[0].text)
        assertFalse(boxes[0].text.contains("…"))
    }

    @Test
    fun smallerOverLargerKeepsBoth() {
        // B (duration badge) inside/over A (thumbnail): both visible.
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el("Image", DistilledBounds(0, 140, 392, 220), kind = "image", layer = 1),
                    el("1:05:31", DistilledBounds(320, 326, 64, 24), layer = 2),
                ),
            ),
        )
        assertEquals(2, boxes.size)
        assertTrue(boxes.any { it.text == "Image" })
        assertTrue(boxes.any { it.text == "1:05:31" })
    }

    @Test
    fun fullyCoveredElementIsDropped() {
        // A covers B completely: B has no hit point, so only A is drawn.
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el("Hidden under dialog", DistilledBounds(40, 200, 200, 40), visibleFraction = 0.0),
                    el("Sign in", DistilledBounds(0, 120, 392, 300), kind = "action", actionable = true, layer = 5),
                ),
            ),
        )
        assertEquals(1, boxes.size)
        assertEquals("Sign in", boxes[0].text)
    }

    @Test
    fun nestedSameMeaningMergesIntoOne() {
        // Link wrapping heading wrapping text, same title: one target.
        val title = "Gọi tôi là ..."
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el(title, DistilledBounds(16, 470, 170, 90), kind = "action", actionable = true, layer = 1),
                    el(title, DistilledBounds(24, 530, 154, 24), layer = 2),
                    el(title, DistilledBounds(24, 530, 154, 24), kind = "action", actionable = true, layer = 3),
                ),
            ),
        )
        assertEquals(1, boxes.size)
        assertTrue(boxes[0].actionable)
        assertEquals(title, boxes[0].text)
    }

    @Test
    fun heavyMediaBecomesSameSizePlaceholder() {
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el("Video", DistilledBounds(0, 0, 392, 220), kind = "video", actionable = true),
                    el("Frame", DistilledBounds(0, 230, 392, 200), kind = "frame"),
                    el("Image", DistilledBounds(0, 440, 180, 120), kind = "image"),
                    el("Canvas", DistilledBounds(190, 440, 180, 120), kind = "canvas"),
                ),
            ),
        )
        assertEquals(4, boxes.size)
        assertTrue(boxes.all { it.placeholder })
        assertEquals(392.0, boxes[0].right - boxes[0].left, 0.001)
        assertEquals(220.0, boxes[0].bottom - boxes[0].top, 0.001)
    }

    @Test
    fun lockedFieldShowsGenericLabelOnly() {
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el(
                        "secret-value", DistilledBounds(10, 10, 200, 40),
                        kind = "input", actionable = true,
                        locked = true, sensitiveKind = "password",
                    ),
                ),
            ),
        )
        assertEquals("Password", boxes[0].text)
        assertFalse(boxes[0].text.contains("secret"))
        assertTrue(boxes[0].locked)
    }

    @Test
    fun clipsToViewportAndDropsBelowFold() {
        val boxes = WireframePlanner.plan(
            page(
                listOf(
                    el("Search", DistilledBounds(-20, 10, 100, 40), kind = "action", actionable = true),
                    el("Below", DistilledBounds(0, 900, 100, 40)),
                ),
            ),
        )
        assertEquals(1, boxes.size)
        assertEquals(0.0, boxes[0].left, 0.001)
        assertEquals(80.0, boxes[0].right, 0.001)
    }

    @Test
    fun capKeepsActionableTextOverPlainText() {
        val elements = (1..100).map { i ->
            el(
                "Item $i", DistilledBounds(0, i * 5, 100, 20),
                kind = if (i > 95) "action" else "text",
                actionable = i > 95, layer = i,
            )
        }
        val boxes = WireframePlanner.plan(page(elements), cap = 10)
        assertEquals(10, boxes.size)
        assertTrue(boxes.any { it.actionable })
    }

    @Test
    fun outputSizePreservesAspectAndStaysReadable() {
        val (w, h) = WireframePlanner.outputSize(392, 621)
        assertTrue(w in 700..900)
        assertTrue(h in 1100..1600)
        assertEquals(392.0 / 621.0, w.toDouble() / h.toDouble(), 0.01)
    }

    @Test
    fun coordinateMappingAfterUniformScale() {
        // Centre of the viewport is 500,500 at any output scale.
        assertEquals(500 to 500, WireframePlanner.toCoordinate(196.0, 310.5, 392, 621))
        assertEquals(0 to 0, WireframePlanner.toCoordinate(0.0, 0.0, 392, 621))
        assertEquals(1000 to 1000, WireframePlanner.toCoordinate(392.0, 621.0, 392, 621))
        // A chip at x=156..240, y=90..126 maps inside its own region.
        val (cx, cy) = WireframePlanner.toCoordinate(198.0, 108.0, 392, 621)
        assertTrue(cx in 398..612)
        assertTrue(cy in 145..203)
    }

    @Test
    fun aiViewScannerJsMeasuresVisibilityAndHitRegion() {
        val js = AiViewScanner.SCAN_JS
        assertTrue(js.contains("elementFromPoint"))
        assertTrue(js.contains("getClientRects"))
        assertTrue(js.contains("cursor === 'pointer'"))
        assertFalse(js.contains("ref="))
    }
}
