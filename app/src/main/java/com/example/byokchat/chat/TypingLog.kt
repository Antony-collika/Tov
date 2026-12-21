package com.example.byokchat.chat

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Typing log (Duy, 20/12/2026): temporary diagnostic, like the
 * Browser log. The natural place to measure his real typing
 * rhythm is the chat input itself — messages he actually writes,
 * not a sample he retypes. The exported log is analysed together
 * before simulated typing is tuned from it; once the data is in,
 * this whole module (toggle, hook, file) is removed.
 *
 * HARD PRIVACY RULE: timing/metadata only. Never the typed text,
 * never individual characters. An event records when a change
 * happened, the gap since the previous event, how many characters
 * were inserted/deleted, the category of a single inserted
 * character (ordinary/space/punctuation/newline), the edit
 * position and the draft length. Stays on this device until Duy
 * exports it himself.
 *
 * Removal plan: delete this file, the two hook lines in
 * ChatInputBar, and the Typing log section + sheet in
 * BrowserScreen. Nothing else depends on it.
 */
object TypingLog {

    private const val PREFS = "typing_log"
    private const val KEY_ENABLED = "enabled"
    private const val MAX_BYTES = 512 * 1024

    @Volatile
    private var enabledCache: Boolean? = null

    /** Elapsed-realtime of the previous logged event, for gaps. */
    @Volatile
    private var lastEventAtMs: Long = 0L

    /** True once a session header has been written this process. */
    @Volatile
    private var headerWritten: Boolean = false

    fun isEnabled(context: Context): Boolean {
        enabledCache?.let { return it }
        val value = prefs(context).getBoolean(KEY_ENABLED, false)
        enabledCache = value
        return value
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        enabledCache = enabled
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) {
            // Next event starts a fresh session header + gap chain.
            headerWritten = false
            lastEventAtMs = 0L
        }
    }

    /**
     * One user edit in the chat input. [old] and [new] are only
     * diffed for counts/category/position; neither is stored.
     * Programmatic draft changes (send clears the box, edit loads
     * a message) never pass through here.
     */
    fun onDraftChange(context: Context, old: String, new: String) {
        if (!isEnabled(context)) return
        val event = TypingLogFormat.diff(old, new) ?: return
        append(context, event)
    }

    /** The user sent the message; marks the end of a typing burst. */
    fun onSend(context: Context, draftLength: Int) {
        if (!isEnabled(context)) return
        append(
            context,
            TypingLogFormat.Event(
                type = "send",
                inserted = 0,
                deleted = 0,
                kind = "-",
                position = draftLength,
                draftLength = draftLength,
            ),
        )
    }

    fun text(context: Context): String = synchronized(this) {
        val file = logFile(context)
        if (file.exists()) runCatching { file.readText() }.getOrDefault("") else ""
    }

    fun clear(context: Context) {
        synchronized(this) {
            runCatching { logFile(context).delete() }
            headerWritten = false
            lastEventAtMs = 0L
        }
    }

    private fun append(context: Context, event: TypingLogFormat.Event) {
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            runCatching {
                val file = logFile(context)
                file.parentFile?.mkdirs()
                val out = StringBuilder()
                if (!headerWritten) {
                    val wall = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(Date())
                    out.append("# typing-log session start wall=").append(wall)
                        .append(" (timings/metadata only, never text)\n")
                    headerWritten = true
                    lastEventAtMs = 0L
                }
                val gap = if (lastEventAtMs == 0L) -1L else now - lastEventAtMs
                lastEventAtMs = now
                out.append(TypingLogFormat.line(now, gap, event)).append('\n')
                file.appendText(out.toString())
                trimIfNeeded(file)
            }
        }
    }

    /** Keep the newest events once the file grows past the cap. */
    private fun trimIfNeeded(file: File) {
        if (file.length() <= MAX_BYTES) return
        val lines = file.readLines()
        val kept = ArrayDeque<String>()
        var bytes = 0
        for (line in lines.asReversed()) {
            bytes += line.length + 1
            if (bytes > MAX_BYTES / 2) break
            kept.addFirst(line)
        }
        file.writeText(kept.joinToString("\n", postfix = "\n"))
    }

    private fun logFile(context: Context): File =
        File(File(context.filesDir, "typing-log"), "typing-log.txt")

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Pure diff/format logic, unit-tested without Android. */
object TypingLogFormat {

    data class Event(
        val type: String,
        val inserted: Int,
        val deleted: Int,
        val kind: String,
        val position: Int,
        val draftLength: Int,
    )

    /**
     * Classify one draft edit by common prefix/suffix. Counts are
     * code points. The inserted text itself is never returned —
     * only its category when it is a single character.
     */
    fun diff(old: String, new: String): Event? {
        if (old == new) return null
        var prefix = 0
        val maxPrefix = minOf(old.length, new.length)
        while (prefix < maxPrefix && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (
            suffix < old.length - prefix &&
            suffix < new.length - prefix &&
            old[old.length - 1 - suffix] == new[new.length - 1 - suffix]
        ) {
            suffix++
        }
        val deletedText = old.substring(prefix, old.length - suffix)
        val insertedText = new.substring(prefix, new.length - suffix)
        val deleted = deletedText.codePointCount(0, deletedText.length)
        val inserted = insertedText.codePointCount(0, insertedText.length)
        val type = when {
            inserted > 0 && deleted > 0 -> "replace"
            inserted > 1 -> "insert_many"
            inserted == 1 -> "insert"
            deleted > 1 -> "delete_many"
            else -> "delete"
        }
        return Event(
            type = type,
            inserted = inserted,
            deleted = deleted,
            kind = if (inserted == 1) kindOf(insertedText) else "-",
            position = old.codePointCount(0, prefix),
            draftLength = new.codePointCount(0, new.length),
        )
    }

    /** Category of one inserted character; the character is dropped. */
    fun kindOf(text: String): String {
        val ch = text.firstOrNull() ?: return "-"
        return when {
            ch == '\n' || ch == '\r' -> "newline"
            ch.isWhitespace() -> "space"
            ch in ".,;:!?…。！？、" -> "punctuation"
            ch.isDigit() -> "digit"
            else -> "ordinary"
        }
    }

    fun line(atMs: Long, gapMs: Long, event: Event): String =
        "t=$atMs gap=${if (gapMs < 0) "-" else gapMs.toString()} " +
            "type=${event.type} ins=${event.inserted} del=${event.deleted} " +
            "kind=${event.kind} pos=${event.position} len=${event.draftLength}"
}
