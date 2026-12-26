package com.example.byokchat.browser

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PageLogBuffer(private val capacity: Int = DEFAULT_CAPACITY) {

    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(time: String, host: String, level: String, message: String): String {
        val line = format(time, host, level, message)
        lines.addLast(line)
        while (lines.size > capacity) lines.removeFirst()
        return line
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun size(): Int = lines.size

    companion object {
        const val DEFAULT_CAPACITY = 300
        const val MAX_MESSAGE_CHARS = 1000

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

        fun cleanSource(source: String): String =
            source.substringBefore('?').substringBefore('#').take(300)
    }
}

object SharedLogTime {
    private val format = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun now(): String = format.format(Date())

    @Synchronized
    fun of(date: Date): String = format.format(date)
}

class PageConsoleBatcher(private val maxBatch: Int = DEFAULT_MAX_BATCH) {

    private val pending = ArrayDeque<Map<String, String>>()

    @Synchronized
    fun add(entry: Map<String, String>): List<Map<String, String>>? {
        pending.addLast(entry)
        return if (pending.size >= maxBatch) drainLocked() else null
    }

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
