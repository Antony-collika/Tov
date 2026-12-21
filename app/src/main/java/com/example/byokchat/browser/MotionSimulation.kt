package com.example.byokchat.browser

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * App-side human-motion simulation (Duy, 19/12/2026). Motion is NOT
 * an agent operation: agent intent and parameters are unchanged
 * (scroll direction + distance, drag start/end cells, swipe start
 * cell + direction). This layer only replaces how the app creates
 * the on-screen movement — recorded human rhythm instead of
 * mechanical code — travelling exactly the requested distance.
 *
 * Scroll types 1, 2 and 3 are equally likely (Duy, 20/12/2026),
 * redrawn for every stroke — never drawn once and copied down a
 * long scroll, which made every beat identical on frame analysis.
 * No quota is enforced; every parameter (type, duration, distance
 * share, rest, curve, contact, jitter) is randomised inside its
 * recorded range per stroke, like finger tap. Pure values so unit
 * tests can pin the ranges without Android MotionEvent stubs.
 */
object MotionSimulation {

    /** Travel deviation tolerated before the app corrects, as a share of the request. */
    const val DISTANCE_TOLERANCE = 0.05

    /** Absolute tolerance floor (CSS px): short scrolls are not corrected over a few dozen px. */
    const val TOLERANCE_FLOOR_PX = 80.0

    /** Reverse correction only for a large overshoot, as a share of the request. */
    const val REVERSE_TOLERANCE = 0.10
    const val REVERSE_FLOOR_PX = 240.0

    enum class Correction { NONE, FORWARD, REVERSE }

    /** Bounded retries at other touch points when an inner frame swallows a scroll. */
    const val MAX_SCROLL_TOUCH_POINTS = 3

    enum class ScrollBehaviour { FAST, SLOW }

    /** Recorded scroll types used for simulation; equally likely. */
    enum class ScrollType { TYPE_1, TYPE_2, TYPE_3 }

    data class Profile(
        val durationMs: Long,
        val holdBeforeMs: Long,
        val settleHoldMs: Long,
        val contactPx: Float,
        val curvePx: Float,
        /** Aim share: touch aims this share of the remaining distance (short, so
         *  inertia lands on target instead of overshooting into a reverse fix). */
        val touchShare: Double,
        val behaviour: ScrollBehaviour?,
        val scrollType: ScrollType? = null,
        /** Rest after this stroke, redrawn with the stroke. */
        val restMs: Long = 0,
        /** Stroke distance as a share of the viewport, redrawn per stroke. */
        val strokeViewportShare: Double = 0.7,
        /** Per-step path jitter amplitude in view px. */
        val jitterPx: Float = 2.0f,
        /** Easing exponent, redrawn so velocity series differ per stroke. */
        val curveExponent: Double = 1.6,
    ) {
        /** Eased progress 0..1 at time fraction [t]; endpoints are exact. */
        fun progress(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return when {
                scrollType != null -> x.pow(curveExponent)
                // Swipe: accelerates to release, page keeps gliding.
                behaviour == ScrollBehaviour.FAST || behaviour == null -> x.pow(curveExponent)
                // Slow correction / drag: decelerates, near still at release.
                else -> 1.0 - (1.0 - x).pow(curveExponent)
            }
        }

        /** Sideways thumb-arc offset at progress [p]; zero at both endpoints. */
        fun curveOffset(p: Double): Double = sin(PI * p.coerceIn(0.0, 1.0)) * curvePx
    }

    /** Equal probability: types 1, 2, 3, no fast weighting (Duy, 20/12/2026). */
    fun chooseScrollType(random: Random): ScrollType =
        ScrollType.entries[random.nextInt(ScrollType.entries.size)]

    /** Back-compat view of a drawn type (type 3 reads as slow). */
    fun chooseScrollBehaviour(random: Random): ScrollBehaviour =
        if (chooseScrollType(random) == ScrollType.TYPE_3) ScrollBehaviour.SLOW
        else ScrollBehaviour.FAST

    private fun restMs(random: Random, base: LongRange): Long =
        // Occasionally a longer reading pause, so rests are not a metronome.
        if (random.nextDouble() < 0.12) random.nextLong(450, 1401)
        else random.nextLong(base.first, base.last + 1)

    /**
     * One scroll stroke profile, drawn fresh every stroke from the
     * recorded ranges: type 1 ~170ms, type 2 ~90ms fling, type 3
     * ~900ms held scroll. Distance share and rest vary per stroke.
     */
    fun scrollProfile(random: Random, density: Double = 1.0): Profile =
        when (chooseScrollType(random)) {
            ScrollType.TYPE_1 -> Profile(
                durationMs = random.nextLong(120, 231),
                holdBeforeMs = random.nextLong(25, 71),
                settleHoldMs = 0,
                contactPx = contact(random, density),
                curvePx = random.nextDouble(8.0, 34.0).toFloat(),
                touchShare = random.nextDouble(0.90, 0.97),
                behaviour = ScrollBehaviour.FAST,
                scrollType = ScrollType.TYPE_1,
                restMs = restMs(random, 60L..320L),
                strokeViewportShare = random.nextDouble(0.38, 0.72),
                jitterPx = random.nextDouble(1.0, 4.0).toFloat(),
                curveExponent = random.nextDouble(1.30, 1.65),
            )
            ScrollType.TYPE_2 -> Profile(
                durationMs = random.nextLong(70, 141),
                holdBeforeMs = random.nextLong(20, 65),
                settleHoldMs = 0,
                contactPx = contact(random, density),
                curvePx = random.nextDouble(10.0, 38.0).toFloat(),
                touchShare = random.nextDouble(0.86, 0.95),
                behaviour = ScrollBehaviour.FAST,
                scrollType = ScrollType.TYPE_2,
                restMs = restMs(random, 80L..420L),
                strokeViewportShare = random.nextDouble(0.50, 0.85),
                jitterPx = random.nextDouble(1.5, 5.0).toFloat(),
                curveExponent = random.nextDouble(1.55, 2.0),
            )
            ScrollType.TYPE_3 -> Profile(
                durationMs = random.nextLong(650, 1201),
                holdBeforeMs = random.nextLong(70, 141),
                settleHoldMs = random.nextLong(0, 61),
                contactPx = contact(random, density),
                curvePx = random.nextDouble(6.0, 30.0).toFloat(),
                touchShare = random.nextDouble(0.96, 1.0),
                behaviour = ScrollBehaviour.SLOW,
                scrollType = ScrollType.TYPE_3,
                restMs = restMs(random, 50L..300L),
                strokeViewportShare = random.nextDouble(0.28, 0.62),
                jitterPx = random.nextDouble(0.7, 3.0).toFloat(),
                curveExponent = random.nextDouble(1.05, 1.30),
            )
        }

    /** Correction stroke: gentle, decelerating, travels the full remaining distance. */
    fun correctionProfile(random: Random, density: Double = 1.0): Profile = Profile(
        durationMs = random.nextLong(350, 701),
        holdBeforeMs = random.nextLong(40, 91),
        settleHoldMs = random.nextLong(30, 81),
        contactPx = contact(random, density),
        curvePx = random.nextDouble(5.0, 20.0).toFloat(),
        touchShare = 1.0,
        behaviour = ScrollBehaviour.SLOW,
        restMs = restMs(random, 60L..300L),
        jitterPx = random.nextDouble(0.7, 3.0).toFloat(),
        curveExponent = random.nextDouble(2.2, 3.4),
    )

    /** Drag: hold 90-150ms, 900-1900ms decelerating, exact endpoints, still at release. */
    fun dragProfile(random: Random, density: Double = 1.0): Profile = Profile(
        durationMs = random.nextLong(900, 1901),
        holdBeforeMs = random.nextLong(90, 151),
        settleHoldMs = random.nextLong(30, 91),
        contactPx = contact(random, density),
        curvePx = random.nextDouble(14.0, 28.0).toFloat(),
        touchShare = 1.0,
        behaviour = ScrollBehaviour.SLOW,
        jitterPx = random.nextDouble(0.7, 3.0).toFloat(),
        curveExponent = random.nextDouble(2.2, 3.4),
    )

    /** Swipe: 100-160ms accelerating to release. */
    fun swipeProfile(random: Random, density: Double = 1.0): Profile = Profile(
        durationMs = random.nextLong(100, 161),
        holdBeforeMs = random.nextLong(20, 51),
        settleHoldMs = 0,
        contactPx = contact(random, density),
        curvePx = random.nextDouble(10.0, 36.0).toFloat(),
        touchShare = 1.0,
        behaviour = ScrollBehaviour.FAST,
        jitterPx = random.nextDouble(1.0, 4.0).toFloat(),
        curveExponent = random.nextDouble(1.4, 1.9),
    )

    private fun contact(random: Random, density: Double): Float =
        FingerTouchSpec.contactPx(random, density)

    /** Tolerated deviation: max(5% of request, ~80px floor). */
    fun tolerance(requested: Double): Double =
        maxOf(requested * DISTANCE_TOLERANCE, TOLERANCE_FLOOR_PX)

    /** True when [actual] travel deviates from [requested] by more than the tolerance. */
    fun needsCorrection(requested: Double, actual: Double): Boolean {
        if (requested <= 0) return false
        return kotlin.math.abs(actual - requested) > tolerance(requested)
    }

    /**
     * Correction direction (Duy, 19/12/2026): aim short and correct
     * FORWARD (same direction, like a human scrolling on) whenever
     * short beyond tolerance; REVERSE only on a large overshoot
     * (>10% and >240px) — a small overshoot is accepted and the real
     * position reported, instead of a visible scroll-back.
     */
    fun correction(requested: Double, actual: Double): Correction {
        if (requested <= 0) return Correction.NONE
        val missing = requested - actual
        return when {
            missing > tolerance(requested) -> Correction.FORWARD
            -missing > maxOf(requested * REVERSE_TOLERANCE, REVERSE_FLOOR_PX) -> Correction.REVERSE
            else -> Correction.NONE
        }
    }
}
