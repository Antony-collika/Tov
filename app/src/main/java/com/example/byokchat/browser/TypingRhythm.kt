package com.example.byokchat.browser

import java.text.BreakIterator
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Origin gate for the soft keyboard (Duy, 20/12/2026).
 *
 * An agent click/fill that focuses a text field must not raise the
 * keyboard: the page reflows, then screenshot stops and asks the
 * user whether they are typing — automation broken by its own
 * action. A real user touch clears the gate before the WebView
 * handles it, so the user's own tap still opens the keyboard.
 * The gate also expires, so a focus change long after the agent
 * action is never suppressed.
 */
class AgentKeyboardGate(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    @Volatile
    private var suppressUntilMs: Long = 0L

    /** An agent-origin action is about to touch/focus the page. */
    fun beginAgentAction(windowMs: Long = DEFAULT_WINDOW_MS) {
        suppressUntilMs = nowMs() + windowMs.coerceAtLeast(0L)
    }

    /** True while an agent-caused focus must not raise the keyboard. */
    fun isSuppressed(): Boolean = nowMs() < suppressUntilMs

    /**
     * A real user touch is arriving. Returns true when it cleared
     * an active suppression (the caller may need to restore the
     * input connection for an already-focused field).
     */
    fun onUserTouch(): Boolean {
        val was = isSuppressed()
        suppressUntilMs = 0L
        return was
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 1_800L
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

/** One character to release, after [delayBeforeMs] of human-paced waiting. */
data class TypingStep(val text: String, val delayBeforeMs: Long)

/**
 * Plans simulated typing (Duy, 20/12/2026): characters are
 * released one by one at a human rhythm instead of pasting the
 * whole text. The ranges are the built-in default for now; they
 * will be tuned from the Typing log analysis (his real chat
 * rhythm, exported and examined together) rather than from a
 * retyped sample. Speed drifts in bursts like a real typist,
 * pauses land after spaces and punctuation, and no two runs
 * are identical.
 */
object TypingPlanner {

    /** Long fills stay bounded: delays scale down past this total. */
    const val MAX_TOTAL_MS = 45_000L

    fun plan(
        text: String,
        random: Random = Random.Default,
    ): List<TypingStep> {
        val units = graphemes(text)
        if (units.isEmpty()) return emptyList()
        var speedFactor = random.nextDouble(0.85, 1.18)
        var burstLeft = random.nextInt(4, 11)
        var prevKind: TypedCharKind? = null
        val steps = units.mapIndexed { index, unit ->
            if (--burstLeft <= 0) {
                speedFactor = (speedFactor * random.nextDouble(0.82, 1.22))
                    .coerceIn(0.65, 1.45)
                burstLeft = random.nextInt(4, 11)
            }
            val delay = when {
                index == 0 -> random.nextLong(120, 380)
                prevKind != null && prevKind != TypedCharKind.ORDINARY ->
                    samplePause(random)
                else -> {
                    var d = sampleInterval(random)
                    // Occasional thinking pause mid-word, like a person.
                    if (random.nextDouble() < 0.03) d += samplePause(random)
                    d
                }
            }
            prevKind = typedCharKind(unit)
            TypingStep(unit, (delay * speedFactor).roundToLong().coerceIn(20, 2_500))
        }
        val total = steps.sumOf { it.delayBeforeMs }
        if (total <= MAX_TOTAL_MS) return steps
        val scale = MAX_TOTAL_MS.toDouble() / total
        return steps.map {
            it.copy(delayBeforeMs = (it.delayBeforeMs * scale).roundToLong().coerceAtLeast(8))
        }
    }

    private fun sampleInterval(random: Random): Long = defaultInterval(random)

    private fun samplePause(random: Random): Long =
        (sampleInterval(random) * random.nextDouble(1.8, 3.4))
            .roundToLong().coerceIn(140, 1_800)

    /** Built-in default rhythm: mostly 60–180ms, never metronomic. */
    private fun defaultInterval(random: Random): Long {
        val base = random.nextDouble(55.0, 185.0)
        val tail = if (random.nextDouble() < 0.08) random.nextDouble(60.0, 220.0) else 0.0
        return (base + tail).roundToLong()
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
