package com.example.byokchat.browser

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

object MotionSimulation {

    const val MAX_SCROLL_TOUCH_POINTS = 3

    enum class ScrollBehaviour { FAST, SLOW }

    enum class ScrollType { TYPE_1, TYPE_2, TYPE_3, TYPE_4 }

    data class Profile(
        val durationMs: Long,
        val holdBeforeMs: Long,
        val settleHoldMs: Long,
        val contactPx: Float,
        val curvePx: Float,
        val touchShare: Double,
        val behaviour: ScrollBehaviour?,
        val scrollType: ScrollType? = null,
        val restMs: Long = 0,
        val strokeViewportShare: Double = 0.7,
        val jitterPx: Float = 2.0f,
        val curveExponent: Double = 1.6,
    ) {
        fun progress(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return when {
                scrollType == ScrollType.TYPE_3 || scrollType == ScrollType.TYPE_4 ->
                    1.0 - (1.0 - x).pow(curveExponent)
                scrollType != null -> x.pow(curveExponent)
                behaviour == ScrollBehaviour.FAST || behaviour == null -> x.pow(curveExponent)
                else -> 1.0 - (1.0 - x).pow(curveExponent)
            }
        }

        fun curveOffset(p: Double): Double = sin(PI * p.coerceIn(0.0, 1.0)) * curvePx
    }

    fun chooseScrollType(random: Random): ScrollType =
        ScrollType.entries[random.nextInt(ScrollType.entries.size)]

    private fun restMs(random: Random, base: LongRange): Long =
        if (random.nextDouble() < 0.12) random.nextLong(450, 1401)
        else random.nextLong(base.first, base.last + 1)

    fun medianTravelCss(type: ScrollType): Double = when (type) {
        ScrollType.TYPE_4 -> 67.0
        ScrollType.TYPE_3 -> 219.0
        ScrollType.TYPE_1 -> 584.0
        ScrollType.TYPE_2 -> 5366.0
    }

    data class PlannedStroke(
        val type: ScrollType,
        val fingerCss: Double,
        val profile: Profile,
        val releaseVelocityCss: Double,
        val gapAfterMs: Long,
        val crossFraction: Double,
    )

    data class ScrollPlan(
        val strokes: List<PlannedStroke>,
        val counts: Map<ScrollType, Int>,
        val expectedTravelCss: Double,
    )

    private fun gaussian(random: Random): Double =
        (random.nextDouble() + random.nextDouble() + random.nextDouble() - 1.5) * 2.0

    internal fun chooseType4Count(random: Random): Int {
        val roll = random.nextDouble()
        return when {
            roll < 0.40 -> 0
            roll < 0.70 -> 1
            roll < 0.90 -> 2
            else -> 3
        }
    }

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
}
