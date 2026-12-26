package com.example.byokchat.browser

import java.text.BreakIterator
import java.text.Normalizer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

class AgentKeyboardGate {
    @Volatile
    private var suppressed: Boolean = false

    fun beginAgentAction() {
        suppressed = true
    }

    fun setAgentDriving(agentDriving: Boolean) {
        suppressed = agentDriving
    }

    fun isSuppressed(): Boolean = suppressed

    fun onUserTouch(): Boolean {
        val was = suppressed
        suppressed = false
        return was
    }
}

enum class TypingAction { INSERT, REPLACE_LAST, PASTE }

data class TypingStep(
    val text: String,
    val delayBeforeMs: Long,
    val action: TypingAction = TypingAction.INSERT,
    val replaces: String = "",
)

object TypingPlanner {

    const val PASTE_CAP_CHARS = 300

    const val SPEED_MIN = 1
    const val SPEED_MAX = 20

    fun normalizeSpeedMultiplier(value: Double): Double {
        if (value.isNaN()) return 1.0
        return value.roundToInt().coerceIn(SPEED_MIN, SPEED_MAX).toDouble()
    }

    fun plan(
        text: String,
        random: Random = Random.Default,
        gapSpeedMultiplier: Double = 1.0,
        hesitationSpeedMultiplier: Double = 1.0,
        simulationEnabled: Boolean = true,
    ): List<TypingStep> {
        if (!simulationEnabled) {
            return if (text.isEmpty()) {
                emptyList()
            } else {
                listOf(TypingStep(text, 0L, TypingAction.PASTE))
            }
        }
        val gapSpeed = normalizeSpeedMultiplier(gapSpeedMultiplier)
        val hesitationSpeed = normalizeSpeedMultiplier(hesitationSpeedMultiplier)
        val units = graphemes(text)
        if (units.isEmpty()) return emptyList()
        if (units.size > PASTE_CAP_CHARS) {
            return listOf(
                TypingStep(text, random.nextLong(150, 600), TypingAction.PASTE),
            )
        }
        val fillFactor = logNormal(random, median = 1.0, sigma = 0.12)
            .coerceIn(0.75, 1.35)
        var burstFactor = random.nextDouble(0.85, 1.18)
        var burstLeft = random.nextInt(5, 16)
        val steps = mutableListOf<TypingStep>()
        var prev: String? = null
        for ((index, unit) in units.withIndex()) {
            if (--burstLeft <= 0) {
                burstFactor = random.nextDouble(0.85, 1.18)
                burstLeft = random.nextInt(5, 16)
            }
            val delay: Double = if (index == 0) {
                random.nextLong(120, 380).toDouble() / gapSpeed
            } else {
                val parts = gapPartsMs(random, prev, unit)
                (parts.ordinaryMs / gapSpeed +
                    parts.hesitationMs / hesitationSpeed) *
                    fillFactor * burstFactor
            }
            val base = diacriticBase(unit)
            if (base != null && random.nextDouble() < 0.85) {
                steps += TypingStep(base, delay.roundToLong().coerceAtLeast((30 / gapSpeed).roundToLong()))
                val formDelay = logNormal(random, median = 174.0, sigma = 0.35)
                    .coerceIn(100.0, 300.0) / gapSpeed
                steps += TypingStep(
                    unit,
                    formDelay.roundToLong(),
                    TypingAction.REPLACE_LAST,
                    replaces = base,
                )
            } else {
                steps += TypingStep(unit, delay.roundToLong().coerceAtLeast((30 / gapSpeed).roundToLong()))
            }
            prev = unit
        }
        return steps
    }

    internal data class GapParts(val ordinaryMs: Double, val hesitationMs: Double)

    private fun gapPartsMs(random: Random, prev: String?, unit: String): GapParts {
        val prevCh = prev?.lastOrNull()
        val sentenceBoundary = prevCh != null && prevCh in ".!?…\n"
        var ordinaryMs = 0.0
        var hesitationMs = 0.0
        when (val roll = random.nextDouble()) {
            in 0.0..0.84 ->
                ordinaryMs = logNormal(random, median = 195.0, sigma = 0.42)
                    .coerceIn(55.0, 650.0)
            in 0.84..0.95 -> hesitationMs = random.nextDouble(350.0, 800.0)
            in 0.95..0.99 -> hesitationMs = random.nextDouble(800.0, 1_800.0)
            else ->
                hesitationMs =
                    if (sentenceBoundary) random.nextDouble(1_800.0, 3_500.0)
                    else random.nextDouble(800.0, 1_800.0)
        }
        if (prevCh != null && prevCh.isWhitespace() && prevCh != '\n') {
            val factor = logNormal(random, median = 1.4, sigma = 0.18)
                .coerceIn(1.15, 1.7)
            ordinaryMs *= factor
            hesitationMs *= factor
        }
        when {
            prevCh == ',' || prevCh == ';' || prevCh == ':' ->
                if (random.nextDouble() < 0.85) {
                    hesitationMs += random.nextDouble(250.0, 600.0)
                }
            prevCh != null && prevCh in ".!?…" ->
                if (random.nextDouble() < 0.9) {
                    hesitationMs += random.nextDouble(500.0, 1_200.0)
                }
            prevCh == '\n' ->
                if (random.nextDouble() < 0.9) {
                    hesitationMs += random.nextDouble(600.0, 1_500.0)
                }
        }
        val ch = unit.firstOrNull()
        if (ch != null && (ch.isDigit() || ch.isUpperCase() ||
                (!ch.isLetterOrDigit() && !ch.isWhitespace()))
        ) {
            if (random.nextDouble() < 0.6) {
                hesitationMs += random.nextDouble(150.0, 500.0)
            }
        }
        if (prev != null && prev == unit) {
            val factor = random.nextDouble(0.8, 1.0)
            ordinaryMs *= factor
            hesitationMs *= factor
        }
        return GapParts(ordinaryMs, hesitationMs)
    }

    internal fun diacriticBase(unit: String): String? {
        if (unit == "đ") return "d"
        if (unit == "Đ") return "D"
        val decomposed = Normalizer.normalize(unit, Normalizer.Form.NFD)
        if (decomposed.length < 2) return null
        val base = decomposed[0]
        if (!base.isLetter()) return null
        val marks = decomposed.drop(1)
        if (!marks.all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) {
            return null
        }
        return base.toString()
    }

    private fun logNormal(random: Random, median: Double, sigma: Double): Double =
        median * exp(sigma * gaussian(random))

    private fun gaussian(random: Random): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-12)
        val u2 = random.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
    }

    internal fun graphemes(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val it = BreakIterator.getCharacterInstance()
        it.setText(text)
        val out = mutableListOf<String>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            out += text.substring(start, end)
            start = end
            end = it.next()
        }
        return out.ifEmpty { listOf(text) }
    }
}
