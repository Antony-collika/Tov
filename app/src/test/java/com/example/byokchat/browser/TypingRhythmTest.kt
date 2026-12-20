package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TypingRhythmTest {

    @Test
    fun keyboardGateSuppressesAgentFocusUntilUserTouchOrExpiry() {
        var now = 1_000L
        val gate = AgentKeyboardGate { now }
        assertFalse(gate.isSuppressed())
        gate.beginAgentAction(windowMs = 1_800)
        assertTrue(gate.isSuppressed())
        now += 1_000
        assertTrue(gate.isSuppressed())
        // The user's own touch clears it at once.
        assertTrue(gate.onUserTouch())
        assertFalse(gate.isSuppressed())
        assertFalse(gate.onUserTouch())
        // And it expires on its own after an agent action.
        gate.beginAgentAction(windowMs = 1_800)
        now += 1_801
        assertFalse(gate.isSuppressed())
    }

    @Test
    fun recorderKeepsTimingsOnlyAndClassifiesPauses() {
        val recorder = TypingRhythmRecorder()
        var at = 0L
        // 30 ordinary keystrokes, a space, then more typing.
        repeat(30) {
            at += 100
            recorder.onTextChange(at, insertedChars = 1, deletedChars = 0)
        }
        at += 120
        recorder.onTextChange(
            at, insertedChars = 1, deletedChars = 0,
            insertedKind = TypedCharKind.SPACE,
        )
        at += 450
        recorder.onTextChange(at, insertedChars = 1, deletedChars = 0)
        repeat(10) {
            at += 110
            recorder.onTextChange(at, insertedChars = 1, deletedChars = 0)
        }
        // Paste/suggestion is not a keystroke: no interval.
        val before = recorder.intervalCount
        at += 90
        recorder.onTextChange(at, insertedChars = 12, deletedChars = 0)
        assertEquals(before, recorder.intervalCount)

        val profile = recorder.profile(recordedAtMs = 42)
        assertTrue(profile != null)
        assertTrue(profile!!.isUsable)
        assertTrue(profile.pausesMs.any { it in 400..500 })
        assertEquals(42, profile.recordedAtMs)
    }

    @Test
    fun recorderNeedsEnoughKeystrokes() {
        val recorder = TypingRhythmRecorder()
        var at = 0L
        repeat(5) {
            at += 100
            recorder.onTextChange(at, insertedChars = 1, deletedChars = 0)
        }
        assertNull(recorder.profile(recordedAtMs = 1))
    }

    @Test
    fun plannerReleasesCharactersWithVaryingDelays() {
        val profile = TypingRhythmProfile(
            intervalsMs = listOf(70, 90, 110, 140, 180),
            pausesMs = listOf(300, 420, 560),
            sampleCount = 100,
        )
        val text = "hello world, this is a longer sentence to type."
        val first = TypingPlanner.plan(text, profile, Random(7))
        val second = TypingPlanner.plan(text, profile, Random(99))
        assertEquals(text.length, first.size)
        assertEquals(text, first.joinToString("") { it.text })
        // Not metronomic, and not identical between runs.
        assertTrue(first.map { it.delayBeforeMs }.distinct().size > 8)
        assertNotEquals(
            first.map { it.delayBeforeMs },
            second.map { it.delayBeforeMs },
        )
        // The pause after the space is longer than a typical gap.
        val spaceIndex = text.indexOf(' ')
        assertTrue(first[spaceIndex + 1].delayBeforeMs > 180)
    }

    @Test
    fun plannerWorksWithoutRecordedProfileAndCapsLongText() {
        val steps = TypingPlanner.plan("x".repeat(4_000), null, Random(3))
        assertEquals(4_000, steps.size)
        assertTrue(steps.sumOf { it.delayBeforeMs } <= TypingPlanner.MAX_TOTAL_MS + 4_000)
        assertTrue(steps.all { it.delayBeforeMs >= 8 })
    }

    @Test
    fun plannerKeepsCombiningMarksTogether() {
        val steps = TypingPlanner.plan("e\u0301a", null, Random(1))
        assertEquals(listOf("e\u0301", "a"), steps.map { it.text })
    }
}
