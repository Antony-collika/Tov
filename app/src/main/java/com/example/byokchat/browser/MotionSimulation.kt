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
 * Behaviour is chosen per attempt by probability from the recorded
 * frequency (418 gestures, 19/12/2026): natural scrolling is fast
 * ~70-88% of the time, slow ~12-30%. No quota is enforced; every
 * parameter (duration, curve, contact, start offset) is randomised
 * inside its recorded range, like finger tap. Pure values so unit
 * tests can pin the ranges without Android MotionEvent stubs.
 */
object MotionSimulation {
    /** Fast share of natural scrolling, midpoint of the recorded 70-88%. */
    const val FAST_SCROLL_PROBABILITY = 0.79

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
    ) {
        /** Eased progress 0..1 at time fraction [t]; endpoints are exact. */
        fun progress(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return when (behaviour) {
                // Fast scroll / swipe: accelerates to release, page keeps gliding.
                ScrollBehaviour.FAST, null -> x.pow(1.6)
                // Slow scroll / drag: decelerates, near still at release, stops on target.
                ScrollBehaviour.SLOW -> 1.0 - (1.0 - x).pow(3.0)
            }
        }

        /** Sideways thumb-arc offset at progress [p]; zero at both endpoints. */
        fun curveOffset(p: Double): Double = sin(PI * p.coerceIn(0.0, 1.0)) * curvePx
    }

    fun chooseScrollBehaviour(random: Random): ScrollBehaviour =
        if (random.nextDouble() < FAST_SCROLL_PROBABILITY) ScrollBehaviour.FAST
        else ScrollBehaviour.SLOW

    /** Scroll profile: fast 90-200ms accelerating, slow 800-1400ms decelerating. */
    fun scrollProfile(random: Random): Profile =
        when (chooseScrollBehaviour(random)) {
            ScrollBehaviour.FAST -> Profile(
                durationMs = random.nextLong(90, 201),
                holdBeforeMs = random.nextLong(30, 61),
                settleHoldMs = 0,
                contactPx = contact(random),
                curvePx = random.nextDouble(10.0, 36.0).toFloat(),
                touchShare = random.nextDouble(0.92, 0.96),
                behaviour = ScrollBehaviour.FAST,
            )
            ScrollBehaviour.SLOW -> Profile(
                durationMs = random.nextLong(800, 1401),
                holdBeforeMs = random.nextLong(90, 156),
                settleHoldMs = random.nextLong(30, 81),
                contactPx = contact(random),
                curvePx = random.nextDouble(7.0, 30.0).toFloat(),
                touchShare = random.nextDouble(0.97, 1.0),
                behaviour = ScrollBehaviour.SLOW,
            )
        }

    /** Correction stroke: gentle, decelerating, travels the full remaining distance. */
    fun correctionProfile(random: Random): Profile = Profile(
        durationMs = random.nextLong(350, 701),
        holdBeforeMs = random.nextLong(40, 91),
        settleHoldMs = random.nextLong(30, 81),
        contactPx = contact(random),
        curvePx = random.nextDouble(5.0, 20.0).toFloat(),
        touchShare = 1.0,
        behaviour = ScrollBehaviour.SLOW,
    )

    /** Drag: hold 90-150ms, 900-1900ms decelerating, exact endpoints, still at release. */
    fun dragProfile(random: Random): Profile = Profile(
        durationMs = random.nextLong(900, 1901),
        holdBeforeMs = random.nextLong(90, 151),
        settleHoldMs = random.nextLong(30, 91),
        contactPx = contact(random),
        curvePx = random.nextDouble(14.0, 28.0).toFloat(),
        touchShare = 1.0,
        behaviour = ScrollBehaviour.SLOW,
    )

    /** Swipe: 100-160ms accelerating to release. */
    fun swipeProfile(random: Random): Profile = Profile(
        durationMs = random.nextLong(100, 161),
        holdBeforeMs = random.nextLong(20, 51),
        settleHoldMs = 0,
        contactPx = contact(random),
        curvePx = random.nextDouble(10.0, 36.0).toFloat(),
        touchShare = 1.0,
        behaviour = ScrollBehaviour.FAST,
    )

    private fun contact(random: Random): Float =
        random.nextInt(FingerTouchSpec.MIN_CONTACT_PX, FingerTouchSpec.MAX_CONTACT_PX + 1).toFloat()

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
