package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MotionSimulationTest {
    @Test fun scrollTypesEquallyLikely() {
        val random = Random(42)
        val counts = mutableMapOf<MotionSimulation.ScrollType, Int>()
        repeat(6000) {
            val type = MotionSimulation.chooseScrollType(random)
            counts[type] = (counts[type] ?: 0) + 1
        }
        // Equal probability, no fast weighting (Duy, 20/12/2026).
        for (type in MotionSimulation.ScrollType.entries) {
            val share = (counts[type] ?: 0) / 6000.0
            assertTrue("$type share $share", share in 0.29..0.38)
        }
    }

    @Test fun profilesStayInRecordedRangesAndVaryPerStroke() {
        val random = Random(7)
        val rests = mutableSetOf<Long>()
        val shares = mutableSetOf<Double>()
        val durations = mutableSetOf<Long>()
        repeat(900) {
            val scroll = MotionSimulation.scrollProfile(random)
            when (scroll.scrollType) {
                MotionSimulation.ScrollType.TYPE_1 ->
                    assertTrue(scroll.durationMs in 120..230)
                MotionSimulation.ScrollType.TYPE_2 ->
                    assertTrue(scroll.durationMs in 70..140)
                MotionSimulation.ScrollType.TYPE_3 ->
                    assertTrue(scroll.durationMs in 650..1200)
                null -> throw AssertionError("scroll profile must carry its type")
            }
            assertTrue(scroll.strokeViewportShare in 0.28..0.85)
            assertTrue(scroll.restMs in 50..1400)
            rests += scroll.restMs; shares += scroll.strokeViewportShare
            durations += scroll.durationMs
            val drag = MotionSimulation.dragProfile(random)
            assertTrue(drag.durationMs in 900..1900)
            assertTrue(drag.holdBeforeMs in 90..150)
            assertEquals(1.0, drag.touchShare, 0.0)
            val swipe = MotionSimulation.swipeProfile(random)
            assertTrue(swipe.durationMs in 100..160)
        }
        // Redrawn per stroke: rests, distances and durations all vary.
        assertTrue(rests.size > 100)
        assertTrue(shares.size > 100)
        assertTrue(durations.size > 100)
    }

    @Test fun endpointsExactAndCurveZeroAtEnds() {
        val random = Random(3)
        repeat(100) {
            val profile = MotionSimulation.dragProfile(random)
            assertEquals(0.0, profile.progress(0.0), 0.0)
            assertEquals(1.0, profile.progress(1.0), 0.0)
            assertEquals(0.0, profile.curveOffset(0.0), 0.0)
            assertEquals(0.0, profile.curveOffset(1.0), 1e-9)
        }
    }

    @Test fun correctionToleranceFloorAndDirection() {
        // Floor max(5%, 80px): short scroll not corrected over 40px.
        assertFalse(MotionSimulation.needsCorrection(600.0, 560.0))
        assertTrue(MotionSimulation.needsCorrection(600.0, 500.0))
        assertEquals(MotionSimulation.Correction.FORWARD,
            MotionSimulation.correction(10000.0, 9000.0))
        // Small overshoot accepted, no visible scroll-back.
        assertEquals(MotionSimulation.Correction.NONE,
            MotionSimulation.correction(10000.0, 10600.0))
        // Large overshoot only: reverse.
        assertEquals(MotionSimulation.Correction.REVERSE,
            MotionSimulation.correction(10000.0, 11500.0))
        assertFalse(MotionSimulation.needsCorrection(0.0, 100.0))
    }
}
