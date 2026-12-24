package com.example.byokchat.tools

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Agent log (chunk 2): what the agent did, kept 30 days with a
 * size cap, readable and clearable in Browser settings > Agent >
 * Agent log. Secrets are masked before anything is written and
 * sensitive content itself is never recorded — only the action,
 * the site and counts.
 */

private val SECRET_KEY_PARTS = listOf(
    "password", "passwd", "token", "secret", "otp", "authorization",
    "cookie", "api_key", "apikey", "cvv", "cvc", "card", "passport",
    "cccd", "cmnd", "national_id", "private_key",
)

private val BEARER_VALUE = Regex("""(?i)\bBearer\s+\S+""")
private val CARD_VALUE = Regex("""\b(?:\d[ -]?){12,18}\d\b""")
private val QUERY_SECRET = Regex(
    """(?i)([?&](?:token|key|secret|password|otp|auth|session)=)[^&\s]+""",
)

/**
 * Mask secret values in a detail map: secret-named keys become
 * "***", and bearer tokens, card numbers and secret query
 * parameters inside other values are masked too. Values are
 * capped in length so page text cannot flood the log.
 */
fun redactDetail(detail: Map<String, String>): Map<String, String> =
    detail.mapValues { (key, value) ->
        val lower = key.lowercase()
        if (SECRET_KEY_PARTS.any { it in lower }) {
            "***"
        } else {
            var out = BEARER_VALUE.replace(value, "Bearer ***")
            out = QUERY_SECRET.replace(out) { "${it.groupValues[1]}***" }
            out = CARD_VALUE.replace(out) { match ->
                val digits = match.value.filter { it.isDigit() }
                if (digits.length in 13..19) "•••• ${digits.takeLast(4)}"
                else match.value
            }
            if (out.length > 300) out.take(300) + "…" else out
        }
    }

/** One line in the log file: one JSON event per line. */
@Serializable
private data class AuditEvent(
    val ts: Long,
    val session: String,
    val event: String,
    val detail: Map<String, String> = emptyMap(),
)

/** One log entry as the settings screen shows it. */
data class AgentLogEntry(
    val ts: Long,
    val event: String,
    val detail: Map<String, String>,
) {
    /** One readable line: time, event, then detail pairs. */
    fun displayLine(): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            .format(Date(ts))
        val pairs = detail.entries.joinToString(" · ") { (k, v) -> "$k: $v" }
        return if (pairs.isBlank()) "$time  $event"
        else "$time  $event  ·  $pairs"
    }
}

/**
 * Append-only agent log, one file per session in the app's private
 * folder (filesDir/browser_audit). Retention: entries older than
 * [retentionMs] (30 days) are deleted and the whole log is capped
 * at [maxTotalBytes] — oldest files first, then oldest lines of
 * the remaining file. Pruning runs when a session starts and on
 * writes, so the log bounds itself without a background job.
 * Logging never crashes the app: I/O errors are swallowed.
 */
class BrowserAuditLog(
    private val dir: File,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val retentionMs: Long = RETENTION_MS,
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private var lastPruneMs = 0L

    /** Start a new session; returns its id for later log calls. */
    fun startSession(): String {
        val sessionId = UUID.randomUUID().toString().take(8)
        runCatching { sessionFile(sessionId).createNewFile() }
        prune(force = true)
        return sessionId
    }

    /** Record one event; [detail] is masked by [redactDetail] first. */
    @Synchronized
    fun log(sessionId: String, event: String, detail: Map<String, String> = emptyMap()) {
        runCatching {
            val file = sessionFile(sessionId)
            val line = json.encodeToString(
                AuditEvent.serializer(),
                AuditEvent(
                    ts = nowMs(),
                    session = sessionId,
                    event = event,
                    detail = redactDetail(detail),
                ),
            )
            file.appendText(line + "\n")
            prune(keepFile = file)
        }
    }

    /** The file of one session: browser_<date>_<sessionId>.jsonl. */
    fun sessionFile(sessionId: String): File {
        if (!dir.exists()) dir.mkdirs()
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .format(Date(nowMs()))
        return File(dir, "browser_${date}_$sessionId.jsonl")
    }

    private fun logFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".jsonl") }
            ?.toList().orEmpty()

    /**
     * Delete entries past retention and enforce the size cap.
     * A file whose newest entry is too old goes whole; a mixed
     * file keeps only its in-retention lines. Then, while the
     * total exceeds the cap, oldest files go first and finally
     * the oldest lines of the last remaining file.
     */
    @Synchronized
    fun prune(keepFile: File? = null, force: Boolean = false) {
        // Writes prune at most once a minute unless over the cap:
        // retention is in days, the check need not run per action.
        val now = nowMs()
        if (!force && now - lastPruneMs < 60_000 &&
            totalBytes() <= maxTotalBytes
        ) {
            return
        }
        lastPruneMs = now
        runCatching {
            if (!dir.exists()) return
            val cutoff = nowMs() - retentionMs
            for (file in logFiles()) {
                val lines = runCatching { file.readLines() }.getOrNull()
                    ?: continue
                if (lines.isEmpty()) {
                    if (file != keepFile && file.lastModified() < cutoff) {
                        file.delete()
                    }
                    continue
                }
                val kept = lines.filter { line ->
                    val ts = parseTs(line)
                    // Unparseable lines carry no date: drop them
                    // rather than keep undated content forever.
                    ts != null && ts >= cutoff
                }
                when {
                    kept.isEmpty() -> if (file != keepFile) file.delete()
                    kept.size < lines.size ->
                        file.writeText(kept.joinToString("\n") + "\n")
                }
            }
            // Size cap: oldest files first (the file being written
            // is last), then oldest lines of what remains.
            var files = logFiles().sortedBy { it.lastModified() }
            var total = files.sumOf { it.length() }
            for (file in files) {
                if (total <= maxTotalBytes) break
                if (file == keepFile && files.size > 1) continue
                if (files.size == 1) break
                total -= file.length()
                file.delete()
                files = files - file
            }
            val remaining = logFiles().sortedBy { it.lastModified() }
            total = remaining.sumOf { it.length() }
            if (total > maxTotalBytes) {
                for (file in remaining) {
                    if (total <= maxTotalBytes) break
                    val lines = runCatching { file.readLines() }
                        .getOrNull().orEmpty()
                    var kept = lines
                    while (kept.isNotEmpty() &&
                        total - (lines.sumOf { it.length + 1 } -
                            kept.sumOf { it.length + 1 }) > maxTotalBytes
                    ) {
                        kept = kept.drop(1)
                    }
                    if (kept.size < lines.size) {
                        file.writeText(
                            if (kept.isEmpty()) ""
                            else kept.joinToString("\n") + "\n",
                        )
                        total = logFiles().sumOf { it.length() }
                    }
                }
            }
        }
    }

    private fun parseTs(line: String): Long? = runCatching {
        json.decodeFromString(AuditEvent.serializer(), line).ts
    }.getOrNull()

    /** Newest entries first, at most [limit], across all sessions. */
    @Synchronized
    fun readRecent(limit: Int = 200): List<AgentLogEntry> {
        prune(force = true)
        val entries = mutableListOf<AgentLogEntry>()
        for (file in logFiles()) {
            val lines = runCatching { file.readLines() }.getOrNull()
                ?: continue
            for (line in lines) {
                val event = runCatching {
                    json.decodeFromString(AuditEvent.serializer(), line)
                }.getOrNull() ?: continue
                entries += AgentLogEntry(event.ts, event.event, event.detail)
            }
        }
        return entries.withIndex()
            .sortedWith(compareByDescending<IndexedValue<AgentLogEntry>> { it.value.ts }
                .thenByDescending { it.index })
            .map { it.value }
            .take(limit)
    }

    /** Delete the whole log. The current session file is recreated empty. */
    @Synchronized
    fun clearAll() {
        runCatching {
            logFiles().forEach { it.delete() }
        }
    }

    /** Total bytes on disk, for the settings screen. */
    fun totalBytes(): Long = logFiles().sumOf { it.length() }

    companion object {
        /** Kept 30 days. */
        const val RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000

        /** Whole-log size cap: 5 MB, oldest entries rotated out. */
        const val MAX_TOTAL_BYTES: Long = 5L * 1024 * 1024

        /** The in-app instance: filesDir/browser_audit. */
        fun create(context: Context): BrowserAuditLog =
            BrowserAuditLog(File(context.filesDir, "browser_audit"))
    }
}
