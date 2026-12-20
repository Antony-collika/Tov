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

/**
 * A recorded typing rhythm: only timings, never the typed text.
 * [intervalsMs] are gaps between ordinary keystrokes,
 * [pausesMs] gaps after a space/punctuation/newline, and
 * [deleteIntervalsMs] gaps around deletions. Simulated typing
 * samples real recorded values with small jitter, so the rhythm
 * varies every run inside the recorded ranges instead of
 * repeating one fixed speed.
 */
data class TypingRhythmProfile(
    val intervalsMs: List<Long> = emptyList(),
    val pausesMs: List<Long> = emptyList(),
    val deleteIntervalsMs: List<Long> = emptyList(),
    val sampleCount: Int = 0,
    val recordedAtMs: Long = 0L,
) {
    val isUsable: Boolean get() = intervalsMs.size >= MIN_INTERVALS

    /** Median ordinary gap, for the settings summary. */
    fun medianIntervalMs(): Long? =
        intervalsMs.sorted().takeIf { it.isNotEmpty() }?.let { it[it.size / 2] }

    companion object {
        const val MIN_INTERVALS = 20
    }
}

/**
 * Accumulates one recording session from text-change events.
 * Multi-character insertions (paste, suggestion, autocorrect
 * replacement) are not keystrokes and contribute no interval —
 * only their timing anchor moves. The text itself is never kept:
 * the caller passes only counts and the last character's kind.
 */
class TypingRhythmRecorder {
    private var lastAtMs: Long? = null
    private var lastKind: TypedCharKind = TypedCharKind.ORDINARY
    private var lastWasDelete: Boolean = false
    private val intervals = mutableListOf<Long>()
    private val pauses = mutableListOf<Long>()
    private val deletes = mutableListOf<Long>()
    var eventCount: Int = 0
        private set

    val intervalCount: Int get() = intervals.size + pauses.size

    fun onTextChange(
        atMs: Long,
        insertedChars: Int,
        deletedChars: Int,
        insertedKind: TypedCharKind = TypedCharKind.ORDINARY,
    ) {
        if (insertedChars <= 0 && deletedChars <= 0) return
        eventCount++
        val prev = lastAtMs
        val singleKeystroke = insertedChars == 1 && deletedChars == 0
        val singleDelete = deletedChars == 1 && insertedChars == 0
        if (prev != null && (singleKeystroke || singleDelete)) {
            val gap = atMs - prev
            if (gap in MIN_GAP_MS..MAX_GAP_MS) {
                when {
                    singleDelete || lastWasDelete -> deletes += gap
                    lastKind != TypedCharKind.ORDINARY -> pauses += gap
                    else -> intervals += gap
                }
            }
        }
        lastAtMs = atMs
        lastWasDelete = singleDelete
        if (insertedChars > 0) lastKind = insertedKind
    }

    /** The profile, or null when too few keystrokes were recorded. */
    fun profile(recordedAtMs: Long): TypingRhythmProfile? {
        if (intervals.size + pauses.size < TypingRhythmProfile.MIN_INTERVALS) return null
        return TypingRhythmProfile(
            intervalsMs = trimmed(intervals),
            pausesMs = trimmed(pauses),
            deleteIntervalsMs = trimmed(deletes),
            sampleCount = eventCount,
            recordedAtMs = recordedAtMs,
        )
    }

    /** Drop the fastest/slowest 5% so one stray gap never defines the range. */
    private fun trimmed(values: List<Long>): List<Long> {
        if (values.size < 10) return values.take(MAX_SAMPLES)
        val sorted = values.sorted()
        val cut = (sorted.size * 0.05).toInt()
        return sorted.subList(cut, sorted.size - cut).take(MAX_SAMPLES)
    }

    companion object {
        const val MIN_GAP_MS = 25L
        const val MAX_GAP_MS = 2_500L
        const val MAX_SAMPLES = 600
    }
}

/** One character to release, after [delayBeforeMs] of human-paced waiting. */
data class TypingStep(val text: String, val delayBeforeMs: Long)

/**
 * Plans simulated typing (Duy, 20/12/2026): characters are
 * released one by one at a human rhythm instead of pasting the
 * whole text. With a recorded profile every delay samples a
 * real recorded gap with jitter; without one, plausible human
 * ranges are used until the user records their own. Speed
 * drifts in bursts like a real typist, pauses land after
 * spaces and punctuation, and no two runs are identical.
 */
object TypingPlanner {

    /** Long fills stay bounded: delays scale down past this total. */
    const val MAX_TOTAL_MS = 45_000L

    fun plan(
        text: String,
        profile: TypingRhythmProfile?,
        random: Random = Random.Default,
    ): List<TypingStep> {
        val units = graphemes(text)
        if (units.isEmpty()) return emptyList()
        val usable = profile?.takeIf { it.isUsable }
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
                    samplePause(usable, random)
                else -> {
                    var d = sampleInterval(usable, random)
                    // Occasional thinking pause mid-word, like a person.
                    if (random.nextDouble() < 0.03) d += samplePause(usable, random)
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

    private fun sampleInterval(profile: TypingRhythmProfile?, random: Random): Long {
        val values = profile?.intervalsMs?.takeIf { it.isNotEmpty() }
            ?: return defaultInterval(random)
        return jitter(values[random.nextInt(values.size)], random)
    }

    private fun samplePause(profile: TypingRhythmProfile?, random: Random): Long {
        val values = profile?.pausesMs?.takeIf { it.isNotEmpty() }
        if (values != null) return jitter(values[random.nextInt(values.size)], random)
        // No recorded pauses: derive from the ordinary rhythm.
        return (sampleInterval(profile, random) * random.nextDouble(1.8, 3.4))
            .roundToLong().coerceIn(140, 1_800)
    }

    private fun jitter(value: Long, random: Random): Long =
        (value * random.nextDouble(0.85, 1.18)).roundToLong().coerceIn(20, 2_500)

    /** Plausible unrecorded rhythm: mostly 60–180ms, never metronomic. */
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
