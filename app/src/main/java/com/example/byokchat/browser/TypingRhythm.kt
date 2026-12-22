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

/**
 * State gate for the soft keyboard (Duy, 22/12/2026).
 *
 * While the agent is driving, an agent click/fill that focuses a
 * text field must not raise the keyboard: the page reflows, the
 * composer can be rebuilt and the draft lost. This is a STATE,
 * not a timed window — the old 1.8s gate expired during long
 * typing hesitations or late focus and let the keyboard rise
 * mid-action. Suppression lasts for the whole agent-driving
 * state; a real user touch (or Take over, via the session)
 * clears it, so the user's own tap opens the keyboard normally.
 */
class AgentKeyboardGate {
    @Volatile
    private var suppressed: Boolean = false

    /** The agent is driving / about to touch or focus the page. */
    fun beginAgentAction() {
        suppressed = true
    }

    /** Session ownership sync: agent driving suppresses, user driving releases. */
    fun setAgentDriving(agentDriving: Boolean) {
        suppressed = agentDriving
    }

    /** True while an agent-caused focus must not raise the keyboard. */
    fun isSuppressed(): Boolean = suppressed

    /**
     * A real user touch is arriving. Returns true when it cleared
     * an active suppression (the caller may need to restore the
     * input connection for an already-focused field). The next
     * agent action re-arms the gate via [beginAgentAction].
     */
    fun onUserTouch(): Boolean {
        val was = suppressed
        suppressed = false
        return was
    }
}

/** What kind of character was just inserted, for pause classification. */
enum class TypedCharKind { ORDINARY, SPACE, PUNCTUATION, NEWLINE }

fun typedCharKind(text: String): TypedCharKind {
    val ch = text.lastOrNull() ?: return TypedCharKind.ORDINARY
    return when {
        ch == '\n' || ch == '\r' -> TypedCharKind.NEWLINE
        ch.isWhitespace() -> TypedCharKind.SPACE
        ch in ".,;:!?…。！？、" -> TypedCharKind.PUNCTUATION
        else -> TypedCharKind.ORDINARY
    }
}

/** How one planned unit reaches the field. */
enum class TypingAction { INSERT, REPLACE_LAST, PASTE }

/**
 * One unit to release, after [delayBeforeMs] of human-paced waiting.
 * For REPLACE_LAST, [text] is the final character and [replaces]
 * is the base character already inserted (Vietnamese diacritic
 * forming in place, as the log's replace events show).
 */
data class TypingStep(
    val text: String,
    val delayBeforeMs: Long,
    val action: TypingAction = TypingAction.INSERT,
    val replaces: String = "",
)

/**
 * Plans simulated typing (Duy, 20/12/2026), tuned from his real
 * chat Typing log (741 events) plus smartphone-typing research:
 * gaps are log-normal (median ~195ms in bursts), hesitation is a
 * probability mixture (never a quota), word starts run ~1.4x
 * slower, and every factor is redrawn — per fill, per burst and
 * per key — so no two runs share a rhythm. Vietnamese diacritics
 * form in place: base character first, replaced 100–300ms later.
 * No fake typos, no suggestion clusters. Past [PASTE_CAP_CHARS]
 * characters a person pastes instead of typing, so the whole
 * text goes in as one paste.
 */
object TypingPlanner {

    /** Above this many characters the text is pasted whole. */
    const val PASTE_CAP_CHARS = 300

    /**
     * Typing speed slider (Duy, 22/12/2026): whole steps of 1 from
     * x1 to x20. The old choice list (x0.5, x1.5, ...) migrates by
     * rounding to the nearest whole step and clamping into range,
     * so a stored x0.5 becomes x1 (the slowest the slider offers)
     * and x1.5 becomes x2.
     */
    const val SPEED_MIN = 1
    const val SPEED_MAX = 20

    /** Whole-step speed in range; legacy fractional values migrate. */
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
        // Simulation off: the whole text goes in at once, as
        // one paste with no rhythm delays.
        if (!simulationEnabled) {
            return if (text.isEmpty()) {
                emptyList()
            } else {
                listOf(TypingStep(text, 0L, TypingAction.PASTE))
            }
        }
        // Separate speeds (Duy, 21/12/2026): x2 gap speed halves
        // ordinary gaps between character releases; x2 hesitation
        // speed halves hesitation pauses only. Hesitations run
        // several times an ordinary gap, so one shared multiplier
        // could not tame them without rushing ordinary typing.
        val gapSpeed = normalizeSpeedMultiplier(gapSpeedMultiplier)
        val hesitationSpeed = normalizeSpeedMultiplier(hesitationSpeedMultiplier)
        val units = graphemes(text)
        if (units.isEmpty()) return emptyList()
        if (units.size > PASTE_CAP_CHARS) {
            return listOf(
                TypingStep(text, random.nextLong(150, 600), TypingAction.PASTE),
            )
        }
        // Layer 1: this fill's overall pace, redrawn every fill.
        val fillFactor = logNormal(random, median = 1.0, sigma = 0.12)
            .coerceIn(0.75, 1.35)
        // Layer 2: burst pace, redrawn every 5–15 characters.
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

    /**
     * Layer 3: one key's gap. Ordinary gaps are log-normal
     * (median ~195ms, sigma ~0.42, soft-clamped 55–650ms);
     * hesitation is a probability mixture taken from the log's
     * tail, trimmed of composing-thought time the agent does
     * not have: ~84% ordinary, ~11% short hesitation
     * 350–800ms, ~4% thinking pause 800–1800ms, ~1% long pause
     * 1800–3500ms at sentence boundaries only.
     */
    /** Ordinary gap and hesitation pause, sped up separately. */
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
        // Word start: the log's after-space median is ~1.4x the
        // in-word median; redraw the factor each time.
        if (prevCh != null && prevCh.isWhitespace() && prevCh != '\n') {
            val factor = logNormal(random, median = 1.4, sigma = 0.18)
                .coerceIn(1.15, 1.7)
            ordinaryMs *= factor
            hesitationMs *= factor
        }
        // Boundary pauses, by probability, not every time.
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
        // Digits, symbols and capitals need a layout/shift reach.
        val ch = unit.firstOrNull()
        if (ch != null && (ch.isDigit() || ch.isUpperCase() ||
                (!ch.isLetterOrDigit() && !ch.isWhitespace()))
        ) {
            if (random.nextDouble() < 0.6) {
                hesitationMs += random.nextDouble(150.0, 500.0)
            }
        }
        // A repeated character is a familiar, faster key.
        if (prev != null && prev == unit) {
            val factor = random.nextDouble(0.8, 1.0)
            ordinaryMs *= factor
            hesitationMs *= factor
        }
        return GapParts(ordinaryMs, hesitationMs)
    }

    /**
     * The base character a Vietnamese diacritic forms from
     * (ế -> e, đ -> d), or null when the unit types as itself.
     */
    internal fun diacriticBase(unit: String): String? {
        if (unit == "đ") return "d"
        if (unit == "Đ") return "D"
        val decomposed = Normalizer.normalize(unit, Normalizer.Form.NFD)
        if (decomposed.length < 2) return null
        val base = decomposed[0]
        if (!base.isLetter()) return null
        // Only Latin letters with combining marks form this way.
        val marks = decomposed.drop(1)
        if (!marks.all { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) {
            return null
        }
        return base.toString()
    }

    /** Log-normal draw with the given median and log-sigma. */
    private fun logNormal(random: Random, median: Double, sigma: Double): Double =
        median * exp(sigma * gaussian(random))

    /** Standard normal via Box–Muller, from the caller's Random. */
    private fun gaussian(random: Random): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-12)
        val u2 = random.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
    }

    /** User-perceived characters, so combining marks type as one unit. */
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
