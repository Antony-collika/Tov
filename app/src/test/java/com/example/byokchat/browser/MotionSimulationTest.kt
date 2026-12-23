package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MotionSimulationTest {
    @Test fun planParticipationByDistance() {
        val random = Random(11)
        repeat(200) {
            val small = MotionSimulation.planScroll(620.0, random)
            assertTrue(small.strokes.all {
                it.type == MotionSimulation.ScrollType.TYPE_3 ||
                    it.type == MotionSimulation.ScrollType.TYPE_4
            })
            val medium = MotionSimulation.planScroll(5000.0, random)
            assertTrue(medium.strokes.none {
                it.type == MotionSimulation.ScrollType.TYPE_2
            })
            val large = MotionSimulation.planScroll(20000.0, random)
            // Type 2 block runs first when it participates.
            val firstNon2 = large.strokes.indexOfFirst {
                it.type != MotionSimulation.ScrollType.TYPE_2
            }
            assertTrue(firstNon2 < 0 || large.strokes.drop(firstNon2).none {
                it.type == MotionSimulation.ScrollType.TYPE_2
            })
        }
    }

    @Test fun planFastestTypeCompensatesRoom() {
        val random = Random(23)
        for (distance in listOf(300.0, 620.0, 1000.0, 2000.0, 5000.0, 10000.0, 20000.0)) {
            repeat(200) {
                val plan = MotionSimulation.planScroll(distance, random)
                assertTrue(plan.strokes.isNotEmpty())
                // Type 4 random count is capped at 0-3.
                assertTrue((plan.counts[MotionSimulation.ScrollType.TYPE_4] ?: 0) in 0..3)
                // Expected travel stays near the request: residual is
                // at most half the compensating type median plus the
                // small-distance edge case.
                val fastestMedian = when {
                    distance > 10000.0 -> 5366.0
                    distance > 1000.0 -> 584.0
                    else -> 219.0
                }
                assertTrue(
                    "distance $distance expected ${plan.expectedTravelCss}",
                    kotlin.math.abs(plan.expectedTravelCss - distance) <= fastestMedian / 2 + 1,
                )
                // Planned counts match the stroke sequence.
                for ((type, count) in plan.counts) {
                    assertEquals(count, plan.strokes.count { it.type == type })
                }
            }
        }
    }

    @Test fun type4CountWeightedTowardFewer() {
        // 0-3 weighted 40/30/20/10 (Duy, 23/12/2026).
        val random = Random(42)
        val counts = IntArray(4)
        repeat(20_000) { counts[MotionSimulation.chooseType4Count(random)]++ }
        val shares = counts.map { it / 20_000.0 }
        assertTrue("0 share ${shares[0]}", shares[0] in 0.37..0.43)
        assertTrue("1 share ${shares[1]}", shares[1] in 0.27..0.33)
        assertTrue("2 share ${shares[2]}", shares[2] in 0.17..0.23)
        assertTrue("3 share ${shares[3]}", shares[3] in 0.07..0.13)
    }

    @Test fun planVeryShortDistanceAndGaps() {
        val random = Random(5)
        val tiny = MotionSimulation.planScroll(60.0, random)
        assertEquals(1, tiny.strokes.size)
        assertEquals(MotionSimulation.ScrollType.TYPE_4, tiny.strokes[0].type)
        // Rest gaps rise with release velocity on average.
        var slowGap = 0.0; var slowN = 0
        var fastGap = 0.0; var fastN = 0
        repeat(300) {
            val plan = MotionSimulation.planScroll(8000.0, random)
            for (stroke in plan.strokes.dropLast(1)) {
                assertTrue(stroke.gapAfterMs in 300..1600)
                if (stroke.releaseVelocityCss < 300.0) {
                    slowGap += stroke.gapAfterMs; slowN++
                } else if (stroke.releaseVelocityCss > 1200.0) {
                    fastGap += stroke.gapAfterMs; fastN++
                }
            }
            assertEquals(0L, plan.strokes.last().gapAfterMs)
        }
        assertTrue(slowN > 0 && fastN > 0)
        assertTrue(fastGap / fastN > slowGap / slowN)
    }

    @Test fun planFingerShareAndVelocityCaps() {
        val random = Random(9)
        repeat(300) {
            val plan = MotionSimulation.planScroll(20000.0, random)
            for (stroke in plan.strokes) {
                val share = stroke.fingerCss /
                    MotionSimulation.medianTravelCss(stroke.type)
                when (stroke.type) {
                    MotionSimulation.ScrollType.TYPE_1 -> {
                        assertTrue(share in 0.20..0.26)
                        assertTrue(stroke.releaseVelocityCss <= 1700.0)
                    }
                    MotionSimulation.ScrollType.TYPE_2 ->
                        assertTrue(share in 0.03..0.06)
                    MotionSimulation.ScrollType.TYPE_3 ->
                        assertTrue(share in 0.70..0.82)
                    MotionSimulation.ScrollType.TYPE_4 ->
                        assertTrue(share in 0.85..0.96)
                }
            }
        }
    }

    @Test fun dragAndSwipeProfilesStayInRecordedRanges() {
        val random = Random(7)
        val durations = mutableSetOf<Long>()
        repeat(900) {
            val drag = MotionSimulation.dragProfile(random)
            assertTrue(drag.durationMs in 900..1900)
            assertTrue(drag.holdBeforeMs in 90..150)
            assertEquals(1.0, drag.touchShare, 0.0)
            val swipe = MotionSimulation.swipeProfile(random)
            assertTrue(swipe.durationMs in 100..160)
            durations += drag.durationMs
        }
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
