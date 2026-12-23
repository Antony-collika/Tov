package com.example.byokchat.browser

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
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

    /** Recorded scroll types used for simulation. */
    enum class ScrollType { TYPE_1, TYPE_2, TYPE_3, TYPE_4 }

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
                // Held scroll types decelerate before release.
                scrollType == ScrollType.TYPE_3 || scrollType == ScrollType.TYPE_4 ->
                    1.0 - (1.0 - x).pow(curveExponent)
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
            ScrollType.TYPE_4 -> Profile(
                durationMs = random.nextLong(800, 1301),
                holdBeforeMs = random.nextLong(70, 141),
                settleHoldMs = random.nextLong(30, 91),
                contactPx = contact(random, density),
                curvePx = random.nextDouble(5.0, 24.0).toFloat(),
                touchShare = 1.0,
                behaviour = ScrollBehaviour.SLOW,
                scrollType = ScrollType.TYPE_4,
                restMs = restMs(random, 50L..300L),
                strokeViewportShare = random.nextDouble(0.08, 0.18),
                jitterPx = random.nextDouble(0.7, 2.5).toFloat(),
                curveExponent = random.nextDouble(1.8, 2.8),
            )
        }

    /** Median page travel per recorded scroll type, CSS px. */
    fun medianTravelCss(type: ScrollType): Double = when (type) {
        ScrollType.TYPE_4 -> 67.0
        ScrollType.TYPE_3 -> 219.0
        ScrollType.TYPE_1 -> 584.0
        ScrollType.TYPE_2 -> 5366.0
    }

    /** One fully planned scroll stroke; nothing is decided while it runs. */
    data class PlannedStroke(
        val type: ScrollType,
        /** Finger travel in CSS px; page travel adds type-specific inertia. */
        val fingerCss: Double,
        val profile: Profile,
        /** Release velocity in CSS px/s, used for the following rest gap. */
        val releaseVelocityCss: Double,
        /** Rest after this stroke, planned before the sequence starts. */
        val gapAfterMs: Long,
        /** Touch point across the viewport, 0..1. */
        val crossFraction: Double,
    )

    data class ScrollPlan(
        val strokes: List<PlannedStroke>,
        val counts: Map<ScrollType, Int>,
        /** Sum of median travel for the planned counts, CSS px. */
        val expectedTravelCss: Double,
    )

    private fun gaussian(random: Random): Double =
        (random.nextDouble() + random.nextDouble() + random.nextDouble() - 1.5) * 2.0

    /**
     * Type 4 stroke count: 0-3, weighted toward fewer strokes
     * (Duy, 23/12/2026) — 40% / 30% / 20% / 10% for 0, 1, 2, 3.
     * Type 4 is the slow reading pace, so three of them in one
     * scroll must stay rare.
     */
    internal fun chooseType4Count(random: Random): Int {
        val roll = random.nextDouble()
        return when {
            roll < 0.40 -> 0
            roll < 0.70 -> 1
            roll < 0.90 -> 2
            else -> 3
        }
    }

    /**
     * One type 1 stroke planned on its own, for the full-page
     * screenshot pass: the page advances about one screen per
     * stroke and the segment is captured in the rest gap.
     */
    fun type1Stroke(random: Random, density: Double = 1.0): PlannedStroke {
        val median = medianTravelCss(ScrollType.TYPE_1)
        val fingerShare = random.nextDouble(0.20, 0.26)
        val fingerCss = median * fingerShare
        val exponent = random.nextDouble(1.30, 1.65)
        val releaseVelocity = (1450.0 * exp(0.22 * gaussian(random)))
            .coerceAtMost(1700.0)
        val durationMs = (exponent * fingerCss / releaseVelocity * 1000.0)
            .roundToInt().coerceIn(90, 260).toLong()
        val gapAfter = random.nextLong(640, 936)
        val profile = Profile(
            durationMs = durationMs,
            holdBeforeMs = random.nextLong(25, 71),
            settleHoldMs = 0,
            contactPx = contact(random, density),
            curvePx = random.nextDouble(5.0, 34.0).toFloat(),
            touchShare = fingerShare,
            behaviour = ScrollBehaviour.FAST,
            scrollType = ScrollType.TYPE_1,
            restMs = gapAfter,
            jitterPx = random.nextDouble(0.7, 4.0).toFloat(),
            curveExponent = exponent,
        )
        return PlannedStroke(
            ScrollType.TYPE_1, fingerCss, profile, releaseVelocity,
            gapAfter, random.nextDouble(0.3, 0.7),
        )
    }

    /**
     * Plan a whole scroll before it runs (Duy, 23/12/2026).
     *
     * Participation by distance: up to 1000 CSS px only type 4 and
     * type 3 take part, above 1000 type 1 joins, above 10000 type 2
     * joins. With n participating types, the n-1 slower types get a
     * random stroke count (type 4 capped at 0-3 and weighted
     * 40/30/20/10 toward fewer, because it is slow);
     * the fastest participating type compensates the remaining room,
     * count = room / its median travel, rounded. Residual error,
     * expected and actual, is left as it falls.
     *
     * Strokes run in same-type blocks in random block order, except
     * the type 2 block goes first. Type 3 and type 4 blocks merge
     * into an interleaved run about half the time. Every stroke
     * parameter and rest gap is drawn here, up front: execution
     * never measures or re-plans between strokes.
     */
    fun planScroll(distanceCss: Double, random: Random, density: Double = 1.0): ScrollPlan {
        val distance = distanceCss.coerceAtLeast(0.0)
        val participating = when {
            distance > 10_000.0 -> listOf(
                ScrollType.TYPE_4, ScrollType.TYPE_3, ScrollType.TYPE_1, ScrollType.TYPE_2)
            distance > 1_000.0 -> listOf(
                ScrollType.TYPE_4, ScrollType.TYPE_3, ScrollType.TYPE_1)
            else -> listOf(ScrollType.TYPE_4, ScrollType.TYPE_3)
        }
        val fastest = participating.last()
        val counts = linkedMapOf<ScrollType, Int>()
        var expected = 0.0
        if (distance <= 120.0) {
            // Very short scroll: one held stroke, no random counts.
            counts[ScrollType.TYPE_4] = 1
            expected = medianTravelCss(ScrollType.TYPE_4)
        } else {
            for (type in participating.dropLast(1)) {
                val cap = when (type) {
                    ScrollType.TYPE_4 -> 3
                    ScrollType.TYPE_3 -> 4
                    ScrollType.TYPE_1 -> 6
                    ScrollType.TYPE_2 -> 0
                }
                var count = if (type == ScrollType.TYPE_4) {
                    chooseType4Count(random)
                } else {
                    random.nextInt(cap + 1)
                }
                // Random counts never consume the whole room: the
                // compensating type must keep a non-negative room.
                while (count > 0 && expected + count * medianTravelCss(type) > distance) count--
                counts[type] = count
                expected += count * medianTravelCss(type)
            }
            val room = (distance - expected).coerceAtLeast(0.0)
            counts[fastest] = (room / medianTravelCss(fastest)).roundToInt()
            expected += counts.getValue(fastest) * medianTravelCss(fastest)
            if (counts.values.sum() == 0) {
                counts[fastest] = 1
                expected = medianTravelCss(fastest)
            }
        }

        // Block order: type 2 first, other blocks shuffled. Type 3
        // and type 4 interleave about half the time instead of
        // running as separate blocks.
        val blocks = mutableListOf<List<ScrollType>>()
        val slowBlocks = mutableListOf<List<ScrollType>>()
        val n3 = counts[ScrollType.TYPE_3] ?: 0
        val n4 = counts[ScrollType.TYPE_4] ?: 0
        if (n3 > 0 && n4 > 0 && random.nextBoolean()) {
            val merged = mutableListOf<ScrollType>()
            var a = n3; var b = n4
            while (a > 0 || b > 0) {
                if (a > 0 && (b == 0 || random.nextDouble() < a.toDouble() / (a + b))) {
                    merged += ScrollType.TYPE_3; a--
                } else {
                    merged += ScrollType.TYPE_4; b--
                }
            }
            slowBlocks += merged
        } else {
            if (n3 > 0) slowBlocks += List(n3) { ScrollType.TYPE_3 }
            if (n4 > 0) slowBlocks += List(n4) { ScrollType.TYPE_4 }
        }
        val n1 = counts[ScrollType.TYPE_1] ?: 0
        if (n1 > 0) slowBlocks += List(n1) { ScrollType.TYPE_1 }
        slowBlocks.shuffle(random)
        val n2 = counts[ScrollType.TYPE_2] ?: 0
        if (n2 > 0) blocks += List(n2) { ScrollType.TYPE_2 }
        blocks += slowBlocks
        val sequence = blocks.flatten()

        // Stroke parameters with velocity auto-correlation inside a
        // block: each stroke keeps part of the previous deviation
        // instead of drawing independently (recorded lag-1 ~0.47).
        val strokes = mutableListOf<PlannedStroke>()
        var velocityDeviation = 0.0
        var gapDeviation = 0.0
        var cross = random.nextDouble(0.3, 0.7)
        var previousType: ScrollType? = null
        for ((index, type) in sequence.withIndex()) {
            val carry = if (type == previousType) 0.47 else 0.15
            velocityDeviation = carry * velocityDeviation +
                sqrt(1.0 - carry * carry) * 0.22 * gaussian(random)
            val velocityFactor = exp(velocityDeviation)
            val median = medianTravelCss(type)
            val fingerShare = when (type) {
                ScrollType.TYPE_1 -> random.nextDouble(0.20, 0.26)
                ScrollType.TYPE_2 -> random.nextDouble(0.03, 0.06)
                ScrollType.TYPE_3 -> random.nextDouble(0.70, 0.82)
                ScrollType.TYPE_4 -> random.nextDouble(0.85, 0.96)
            }
            val fingerCss = median * fingerShare
            val exponent = when (type) {
                ScrollType.TYPE_1 -> random.nextDouble(1.30, 1.65)
                ScrollType.TYPE_2 -> random.nextDouble(1.55, 2.0)
                ScrollType.TYPE_3 -> random.nextDouble(1.8, 2.8)
                ScrollType.TYPE_4 -> random.nextDouble(1.8, 2.8)
            }
            val releaseVelocity: Double
            val durationMs: Long
            when (type) {
                ScrollType.TYPE_1 -> {
                    releaseVelocity = (1450.0 * velocityFactor).coerceAtMost(1700.0)
                    durationMs = (exponent * fingerCss / releaseVelocity * 1000.0)
                        .roundToInt().coerceIn(90, 260).toLong()
                }
                ScrollType.TYPE_2 -> {
                    releaseVelocity = 2800.0 * velocityFactor
                    durationMs = (exponent * fingerCss / releaseVelocity * 1000.0)
                        .roundToInt().coerceIn(60, 180).toLong()
                }
                ScrollType.TYPE_3 -> {
                    durationMs = (random.nextDouble(650.0, 1200.0) / velocityFactor)
                        .roundToInt().coerceIn(450, 1600).toLong()
                    releaseVelocity = fingerCss / (durationMs / 1000.0) * 0.35
                }
                ScrollType.TYPE_4 -> {
                    durationMs = (random.nextDouble(800.0, 1300.0) / velocityFactor)
                        .roundToInt().coerceIn(550, 1800).toLong()
                    releaseVelocity = fingerCss / (durationMs / 1000.0) * 0.25
                }
            }
            // Rest gap follows the previous stroke speed: median gap
            // rises from ~640ms after a slow stroke to ~935ms after a
            // fast one, with light auto-correlation between gaps.
            gapDeviation = 0.17 * gapDeviation +
                sqrt(1.0 - 0.17 * 0.17) * 0.18 * gaussian(random)
            val speedShare = ((ln(releaseVelocity.coerceAtLeast(20.0)) - ln(80.0)) /
                (ln(3000.0) - ln(80.0))).coerceIn(0.0, 1.0)
            val medianGap = 640.0 + 295.0 * speedShare
            val gapAfter = if (index == sequence.lastIndex) 0L
                else (medianGap * exp(gapDeviation)).roundToInt()
                    .coerceIn(300, 1600).toLong()
            cross = (cross + random.nextDouble(-0.12, 0.12)).coerceIn(0.18, 0.82)
            val profile = Profile(
                durationMs = durationMs,
                holdBeforeMs = when (type) {
                    ScrollType.TYPE_1 -> random.nextLong(25, 71)
                    ScrollType.TYPE_2 -> random.nextLong(20, 65)
                    else -> random.nextLong(70, 141)
                },
                settleHoldMs = when (type) {
                    ScrollType.TYPE_3 -> random.nextLong(20, 71)
                    ScrollType.TYPE_4 -> random.nextLong(30, 91)
                    else -> 0
                },
                contactPx = contact(random, density),
                curvePx = random.nextDouble(5.0, 34.0).toFloat(),
                touchShare = fingerShare,
                behaviour = if (type == ScrollType.TYPE_1 || type == ScrollType.TYPE_2)
                    ScrollBehaviour.FAST else ScrollBehaviour.SLOW,
                scrollType = type,
                restMs = gapAfter,
                jitterPx = random.nextDouble(0.7, 4.0).toFloat(),
                curveExponent = exponent,
            )
            strokes += PlannedStroke(type, fingerCss, profile, releaseVelocity, gapAfter, cross)
            previousType = type
        }
        return ScrollPlan(strokes, counts.toMap(), expected)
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
