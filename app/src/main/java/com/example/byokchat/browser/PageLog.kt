package com.example.byokchat.browser

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer of page console lines (13/12/2026).
 *
 * This is the page log behind "Copy/Export page log" in the
 * browser menu — the page's own console messages, nothing else.
 * It is not the removed Browser log (touch behaviour) or Typing
 * log; those diagnostics were deleted from the app entirely
 * (Duy, 22/12/2026), and the page log is no longer gated by any
 * setting. The newest [capacity] lines, plain text.
 */
class PageLogBuffer(private val capacity: Int = DEFAULT_CAPACITY) {

    private val lines = ArrayDeque<String>()

    /** Append one console line; returns the formatted line. */
    @Synchronized
    fun add(time: String, host: String, level: String, message: String): String {
        val line = format(time, host, level, message)
        lines.addLast(line)
        while (lines.size > capacity) lines.removeFirst()
        return line
    }

    /** The whole buffer as plain text, oldest line first. */
    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun size(): Int = lines.size

    companion object {
        const val DEFAULT_CAPACITY = 300
        const val MAX_MESSAGE_CHARS = 1000

        /** Cap one console message so a chatty page cannot flood the log. */
        fun truncate(message: String): String {
            val clean = message.replace("\r\n", "\n").replace('\r', '\n')
            return if (clean.length <= MAX_MESSAGE_CHARS) clean
            else clean.take(MAX_MESSAGE_CHARS) + "…[truncated]"
        }

        fun format(time: String, host: String, level: String, message: String): String {
            val h = host.ifBlank { "-" }
            val l = level.ifBlank { "LOG" }.uppercase()
            return "$time [$h] $l ${truncate(message)}"
        }

        /**
         * Console source URLs can carry query strings (tokens,
         * session ids); the log only needs to know which file
         * spoke, so query and fragment are dropped.
         */
        fun cleanSource(source: String): String =
            source.substringBefore('?').substringBefore('#').take(300)
    }
}


/**
 * One shared time formatter for log lines. Creating a
 * SimpleDateFormat per console line on the main thread was a
 * measurable cost on chatty pages; the formatter is not
 * thread-safe, so access is synchronized (still far cheaper than
 * constructing one per line).
 */
object SharedLogTime {
    private val format = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun now(): String = format.format(Date())

    @Synchronized
    fun of(date: Date): String = format.format(date)
}

/**
 * Batches page-console audit entries so a chatty page causes one
 * file write burst per batch instead of one launched IO task per
 * line. [add] returns the batch to write when it fills; the
 * caller also drains on a timer / on export via [drain].
 */
class PageConsoleBatcher(private val maxBatch: Int = DEFAULT_MAX_BATCH) {

    private val pending = ArrayDeque<Map<String, String>>()

    /** Queue one entry; non-null = write this batch now. */
    @Synchronized
    fun add(entry: Map<String, String>): List<Map<String, String>>? {
        pending.addLast(entry)
        return if (pending.size >= maxBatch) drainLocked() else null
    }

    /** Everything queued so far (timer flush / export). */
    @Synchronized
    fun drain(): List<Map<String, String>> = drainLocked()

    @Synchronized
    fun pendingCount(): Int = pending.size

    private fun drainLocked(): List<Map<String, String>> {
        if (pending.isEmpty()) return emptyList()
        val batch = pending.toList()
        pending.clear()
        return batch
    }

    companion object {
        const val DEFAULT_MAX_BATCH = 50
    }
}
