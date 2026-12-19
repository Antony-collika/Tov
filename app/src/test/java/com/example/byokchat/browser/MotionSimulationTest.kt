package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MotionSimulationTest {
    @Test fun scrollBehaviourChosenByRecordedFrequency() {
        val random = Random(42)
        var fast = 0
        repeat(4000) {
            if (MotionSimulation.chooseScrollBehaviour(random) ==
                MotionSimulation.ScrollBehaviour.FAST
            ) fast++
        }
        val share = fast / 4000.0
        assertTrue("fast share $share", share in 0.70..0.88)
    }

    @Test fun profilesStayInRecordedRanges() {
        val random = Random(7)
        repeat(500) {
            val scroll = MotionSimulation.scrollProfile(random)
            when (scroll.behaviour) {
                MotionSimulation.ScrollBehaviour.FAST -> {
                    assertTrue(scroll.durationMs in 90..200)
                    assertTrue(scroll.touchShare in 0.92..0.96)
                }
                else -> {
                    assertTrue(scroll.durationMs in 800..1400)
                    assertTrue(scroll.touchShare in 0.97..1.0)
                }
            }
            val drag = MotionSimulation.dragProfile(random)
            assertTrue(drag.durationMs in 900..1900)
            assertTrue(drag.holdBeforeMs in 90..150)
            assertEquals(1.0, drag.touchShare, 0.0)
            val swipe = MotionSimulation.swipeProfile(random)
            assertTrue(swipe.durationMs in 100..160)
        }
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
