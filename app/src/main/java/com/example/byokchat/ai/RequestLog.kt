package com.example.byokchat.ai

import com.example.byokchat.util.fmtTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

const val REQUEST_LOG_KIND_NAMING = "naming"

@Serializable
data class RequestLogEntry(
    val id: Long,
    val timeMillis: Long,
    val provider: String,
    val model: String,
    val httpStatus: Int? = null,
    val requestBody: String,
    val responseText: String? = null,
    val usage: Usage? = null,
    val error: String? = null,
    val sessionId: String? = null,
    val turnNo: Int? = null,
    val kind: String? = null,
    val note: String? = null,
)

fun RequestLogEntry.toMarkdown(): String = buildString {
    append("## ")
    if (kind == REQUEST_LOG_KIND_NAMING) append("Naming — ")
    if (turnNo != null) append("Turn $turnNo — ")
    append("${fmtTime(timeMillis)} · $provider · $model\n\n")
    append("HTTP ${httpStatus ?: "?"}")
    usage?.let { append(" · ${it.summaryLine()}") }
    if (error != null) append("\nError: $error")
    if (note != null) append("\n$note")
    append("\n\n### Request\n\n```json\n$requestBody\n```\n\n### Response\n\n")
    append(responseText?.ifBlank { "(no response recorded)" } ?: "(no response recorded)")
    append("\n")
}

class RequestLog(
    private val dir: File,
    private val enabled: () -> Boolean = { true },
    private val maxEntries: Int = 50,
    private val maxBytes: Long = 20L * 1024 * 1024,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var lastId = 0L
    private val sessionOf = mutableMapOf<Long, String?>()

    companion object {
        const val MAX_RESPONSE_CHARS = 200_000
        const val MAX_INLINE_STRING_CHARS = 2_000
    }

    fun beginRequest(provider: String, model: String, body: JsonElement, sessionId: String? = null, turnNo: Int? = null, kind: String? = null): Long {
        if (!enabled()) return -1
        val now = System.currentTimeMillis()
        val id = synchronized(lock) {
            lastId = maxOf(now, lastId + 1)
            sessionOf[lastId] = sessionId
            lastId
        }
        val entry = RequestLogEntry(
            id = id,
            timeMillis = now,
            provider = provider,
            model = model,
            requestBody = json.encodeToString(JsonElement.serializer(), shortenForLog(body)),
            sessionId = sessionId,
            turnNo = turnNo,
            kind = kind,
        )
        writeEntry(entry)
        return id
    }

    fun setNote(id: Long, sessionId: String?, note: String) {
        synchronized(lock) {
            val file = entryFile(id, sessionId)
            if (!file.exists()) return
            val current = runCatching { json.decodeFromString<RequestLogEntry>(file.readText()) }.getOrNull() ?: return
            writeEntry(current.copy(note = note))
        }
    }

    fun finishRequest(id: Long, httpStatus: Int?, responseText: String?, usage: Usage?, error: String?) {
        if (id < 0) return
        synchronized(lock) {
            val sessionId = sessionOf.remove(id)
            val file = entryFile(id, sessionId)
            if (!file.exists()) return
            val entry = runCatching { json.decodeFromString<RequestLogEntry>(file.readText()) }.getOrNull() ?: return
            val capped = responseText?.let {
                if (it.length > MAX_RESPONSE_CHARS) {
                    it.take(MAX_RESPONSE_CHARS) + "\n…[response truncated, ${it.length - MAX_RESPONSE_CHARS} more characters]"
                } else it
            }
            writeEntry(entry.copy(httpStatus = httpStatus, responseText = capped, usage = usage, error = error))
            trimLocked(sessionDir(sessionId))
        }
    }

    fun entries(sessionId: String? = null): List<RequestLogEntry> {
        val folder = sessionDir(sessionId)
        val files = synchronized(lock) { folder.listFiles()?.filter { it.name.startsWith("entry-") } ?: emptyList() }
        return files.mapNotNull { runCatching { json.decodeFromString<RequestLogEntry>(it.readText()) }.getOrNull() }
            .sortedByDescending { it.id }
    }

    fun clear(sessionId: String? = null) {
        synchronized(lock) {
            sessionDir(sessionId).listFiles()?.filter { it.name.startsWith("entry-") }?.forEach { it.delete() }
        }
    }

    private fun sessionDir(sessionId: String?): File =
        if (sessionId == null) dir else File(dir, sessionId)

    private fun entryFile(id: Long, sessionId: String? = null): File = File(sessionDir(sessionId), "entry-$id.json")

    private fun writeEntry(entry: RequestLogEntry) {
        try {
            sessionDir(entry.sessionId).mkdirs()
            entryFile(entry.id, entry.sessionId).writeText(json.encodeToString(RequestLogEntry.serializer(), entry))
        } catch (_: Exception) {
        }
    }

    private fun trimLocked(folder: File) {
        val files = folder.listFiles()?.filter { it.name.startsWith("entry-") }?.sortedByDescending { it.name } ?: return
        var total = files.sumOf { it.length() }
        files.forEachIndexed { index, file ->
            if (index >= maxEntries || total > maxBytes) {
                total -= file.length()
                file.delete()
            }
        }
    }

    fun shortenForLog(el: JsonElement): JsonElement = when (el) {
        is JsonObject -> JsonObject(el.mapValues { shortenForLog(it.value) })
        is JsonArray -> JsonArray(el.map { shortenForLog(it) })
        is JsonPrimitive -> {
            val s = el.contentOrNull ?: return el
            val imageBytes = imageByteCount(s)
            if (s.length > MAX_INLINE_STRING_CHARS && imageBytes != null) {
                JsonPrimitive("[image ${imageBytes / 1024} KB]")
            } else el
        }
        else -> el
    }

    private fun imageByteCount(s: String): Long? {
        val b64 = when {
            s.startsWith("data:image/") -> s.substringAfter("base64,", "")
            else -> s
        }
        if (b64.length <= MAX_INLINE_STRING_CHARS) return null
        if (b64.length % 4 != 0) return null
        if (!b64.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '=' }) return null
        val padding = b64.takeLast(2).count { it == '=' }
        return b64.length * 3L / 4 - padding
    }
}
