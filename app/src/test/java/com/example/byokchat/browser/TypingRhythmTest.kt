package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TypingRhythmTest {

    @Test
    fun keyboardGateSuppressesForWholeAgentDrivingStateUntilUserTouch() {
        val gate = AgentKeyboardGate()
        assertFalse(gate.isSuppressed())
        gate.beginAgentAction()
        assertTrue(gate.isSuppressed())
        // No expiry: late focus and long typing hesitations stay
        // suppressed for as long as the agent drives.
        gate.setAgentDriving(true)
        assertTrue(gate.isSuppressed())
        // The user's own touch clears it at once.
        assertTrue(gate.onUserTouch())
        assertFalse(gate.isSuppressed())
        assertFalse(gate.onUserTouch())
        // Take over / user driving releases; agent driving re-arms.
        gate.setAgentDriving(true)
        assertTrue(gate.isSuppressed())
        gate.setAgentDriving(false)
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun plannerReleasesCharactersWithVaryingDelays() {
        val text = "hello world, this is a longer sentence to type."
        val first = TypingPlanner.plan(text, Random(7))
        val second = TypingPlanner.plan(text, Random(99))
        assertEquals(text.length, first.size)
        assertEquals(text, first.joinToString("") { it.text })
        // Not metronomic, and not identical between runs.
        assertTrue(first.map { it.delayBeforeMs }.distinct().size > 8)
        assertNotEquals(
            first.map { it.delayBeforeMs },
            second.map { it.delayBeforeMs },
        )
    }

    @Test
    fun typingSimulationDefaultsOnAndOffInsertsAtOnce() {
        assertTrue(BrowserSettings().typingSimulationEnabled)
        val text = "hello world, typed all at once."
        val off = TypingPlanner.plan(text, Random(7), simulationEnabled = false)
        assertEquals(1, off.size)
        assertEquals(text, off.single().text)
        assertEquals(0L, off.single().delayBeforeMs)
        assertEquals(TypingAction.PASTE, off.single().action)
        assertTrue(
            TypingPlanner.plan("", Random(7), simulationEnabled = false)
                .isEmpty(),
        )
        // On (the default) still releases character by character.
        assertEquals(text.length, TypingPlanner.plan(text, Random(7)).size)
    }

    @Test
    fun plannerGapsMatchLogShape() {
        // Many fills of plain in-word text: median near the log's
        // 198ms, right-skewed tail from the hesitation mixture.
        val gaps = mutableListOf<Long>()
        for (seed in 1..60) {
            val steps = TypingPlanner.plan("abcdefghij".repeat(20), Random(seed))
            gaps += steps.drop(1).map { it.delayBeforeMs }
        }
        val sorted = gaps.sorted()
        val median = sorted[sorted.size / 2]
        assertTrue("median $median", median in 140..280)
        val over400 = gaps.count { it > 400 }.toDouble() / gaps.size
        val over800 = gaps.count { it > 800 }.toDouble() / gaps.size
        assertTrue("over400 $over400", over400 in 0.05..0.30)
        assertTrue("over800 $over800", over800 in 0.01..0.15)
        // Ordinary gaps never collapse to a paste-like stream.
        assertTrue(sorted[sorted.size / 10] >= 55)
    }

    @Test
    fun plannerGapAndHesitationSpeedsAreSeparate() {
        val text = "hello world, this is a sentence to type."
        val normal = TypingPlanner.plan(text, Random(7))
        val bothDouble = TypingPlanner.plan(
            text, Random(7),
            gapSpeedMultiplier = 2.0, hesitationSpeedMultiplier = 2.0,
        )
        assertEquals(normal.size, bothDouble.size)
        for (i in normal.indices) {
            assertTrue(
                "step $i ${normal[i].delayBeforeMs} vs ${bothDouble[i].delayBeforeMs}",
                kotlin.math.abs(normal[i].delayBeforeMs - 2 * bothDouble[i].delayBeforeMs) <= 1,
            )
        }
        // Slider steps are whole numbers x1..x20 (22/12/2026);
        // legacy fractional choices migrate by rounding + clamp.
        assertEquals(1, TypingPlanner.SPEED_MIN)
        assertEquals(20, TypingPlanner.SPEED_MAX)
        assertEquals(1.0, TypingPlanner.normalizeSpeedMultiplier(0.5), 0.0)
        assertEquals(2.0, TypingPlanner.normalizeSpeedMultiplier(1.5), 0.0)
        assertEquals(2.0, TypingPlanner.normalizeSpeedMultiplier(2.4), 0.0)
        assertEquals(9.0, TypingPlanner.normalizeSpeedMultiplier(9.0), 0.0)
        assertEquals(20.0, TypingPlanner.normalizeSpeedMultiplier(99.0), 0.0)
        assertEquals(1.0, TypingPlanner.normalizeSpeedMultiplier(Double.NaN), 0.0)
        // Defaults are x1 for both settings.
        assertEquals(1.0, BrowserSettings().autoTypingGapSpeedMultiplier, 0.0)
        assertEquals(1.0, BrowserSettings().autoTypingHesitationSpeedMultiplier, 0.0)
    }

    @Test
    fun plannerHesitationSpeedTamesPausesNotOrdinaryGaps() {
        fun gaps(gapSpeed: Double, hesitationSpeed: Double): List<Long> {
            val out = mutableListOf<Long>()
            for (seed in 1..60) {
                val steps = TypingPlanner.plan(
                    "abcdefghij".repeat(20), Random(seed),
                    gapSpeedMultiplier = gapSpeed,
                    hesitationSpeedMultiplier = hesitationSpeed,
                )
                out += steps.drop(1).map { it.delayBeforeMs }
            }
            return out
        }
        fun median(values: List<Long>): Long = values.sorted()[values.size / 2]
        val normal = gaps(1.0, 1.0)
        val hesitationFast = gaps(1.0, 20.0)
        val gapFast = gaps(20.0, 1.0)
        // Hesitation x20: ordinary median barely moves, long tail collapses.
        assertTrue(
            "median ${median(normal)} vs ${median(hesitationFast)}",
            median(hesitationFast) > median(normal) / 2,
        )
        assertTrue(
            "over800 normal ${normal.count { it > 800 }} " +
                "hesitationFast ${hesitationFast.count { it > 800 }}",
            hesitationFast.count { it > 800 } < normal.count { it > 800 } / 4,
        )
        // Gap x20: ordinary median collapses, hesitation tail remains.
        assertTrue(
            "median ${median(normal)} vs ${median(gapFast)}",
            median(gapFast) < median(normal) / 3,
        )
        assertTrue(
            "over800 normal ${normal.count { it > 800 }} " +
                "gapFast ${gapFast.count { it > 800 }}",
            gapFast.count { it > 800 } > normal.count { it > 800 } / 2,
        )
    }

    @Test
    fun plannerWordStartsRunSlower() {
        var wordStart = 0L
        var wordCount = 0
        var inWord = 0L
        var inCount = 0
        val text = "one two three four five six seven eight nine ten ".repeat(4)
        for (seed in 1..40) {
            val steps = TypingPlanner.plan(text, Random(seed))
            for (i in 1 until steps.size) {
                if (text[i - 1] == ' ') {
                    wordStart += steps[i].delayBeforeMs; wordCount++
                } else if (text[i] != ' ') {
                    inWord += steps[i].delayBeforeMs; inCount++
                }
            }
        }
        assertTrue(
            "word start ${wordStart / wordCount} vs in-word ${inWord / inCount}",
            wordStart.toDouble() / wordCount > 1.15 * (inWord.toDouble() / inCount),
        )
    }

    @Test
    fun plannerPastesPastCap() {
        val atCap = TypingPlanner.plan("x".repeat(TypingPlanner.PASTE_CAP_CHARS), Random(3))
        assertTrue(atCap.size > 1)
        assertTrue(atCap.none { it.action == TypingAction.PASTE })
        val long = "y".repeat(TypingPlanner.PASTE_CAP_CHARS + 1)
        val pasted = TypingPlanner.plan(long, Random(3))
        assertEquals(1, pasted.size)
        assertEquals(TypingAction.PASTE, pasted[0].action)
        assertEquals(long, pasted[0].text)
    }

    @Test
    fun plannerFormsDiacriticsInPlace() {
        assertEquals("e", TypingPlanner.diacriticBase("ế"))
        assertEquals("d", TypingPlanner.diacriticBase("đ"))
        assertEquals("O", TypingPlanner.diacriticBase("Ồ"))
        assertEquals(null, TypingPlanner.diacriticBase("a"))
        val text = "tiếng việt đầy đủ dấu"
        var formed = 0
        for (seed in 1..30) {
            val steps = TypingPlanner.plan(text, Random(seed))
            // Replaying the steps rebuilds the exact target text.
            val out = StringBuilder()
            for (step in steps) {
                when (step.action) {
                    TypingAction.INSERT, TypingAction.PASTE -> out.append(step.text)
                    TypingAction.REPLACE_LAST -> {
                        assertTrue(out.endsWith(step.replaces))
                        out.setLength(out.length - step.replaces.length)
                        out.append(step.text)
                        assertTrue(step.delayBeforeMs in 100..300)
                        formed++
                    }
                }
            }
            assertEquals(text, out.toString())
        }
        // Most diacritics form in place, not appearing whole.
        assertTrue("formed $formed", formed > 100)
    }

    @Test
    fun plannerKeepsCombiningMarksTogether() {
        val steps = TypingPlanner.plan("e\u0301a", Random(1))
        val out = StringBuilder()
        for (step in steps) {
            if (step.action == TypingAction.REPLACE_LAST) {
                out.setLength(out.length - step.replaces.length)
            }
            out.append(step.text)
        }
        assertEquals("e\u0301a", out.toString())
    }
}
