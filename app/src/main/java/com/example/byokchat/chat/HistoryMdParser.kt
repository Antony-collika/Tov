package com.example.byokchat.chat

import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Lỗi parse history.md / history.meta.json, kèm số dòng khi có. */
class HistoryParseException(message: String) : Exception(message)

/** Một tin nhắn đã parse từ history.md (sidecar). */
data class ParsedHistoryMessage(
    /** UUID của tin (dòng {"id":...} ngay sau heading). */
    val id: String,
    val turnNo: Int,
    /** "user" hoặc "assistant". */
    val role: String,
    val text: String,
    /** Nội dung lỗi của lượt lỗi (dòng "(error: ...)" cuối tin assistant). */
    val error: String? = null,
    /** Tên người gửi trong heading ("## Tn assistant (Research)") — null = Main. */
    val sender: String? = null,
    /** Tiêu đề việc của một tin muộn của sub-agent (dòng "↩ <title>" ngay sau dòng id) — null = không có. */
    val taskTitle: String? = null,
    /** Ghost turn (08/12/2026): lượt user tự chèn bằng tay, ghi trong dòng id ("ghost":true). */
    val ghost: Boolean = false,
)

/** Toàn bộ history.md đã parse (chỉ định dạng sidecar; không dùng format legacy). */
data class ParsedHistory(
    val session: String,
    val title: String,
    val created: String?,
    /** Số lượt tiếp theo, đã kẹp lên tối thiểu (số lượt lớn nhất + 1). */
    val nextTurn: Int,
    val messages: List<ParsedHistoryMessage>,
)

/**
 * Parser cho history.md + history.meta.json (Đợt E, format sidecar mượn FPilot).
 * Chỉ parse, không chạm Room — việc áp vào DB nằm ở HistorySync.
 * LƯU Ý: dòng "## " trong nội dung tin nhắn sẽ bị hiểu là heading mới (giới
 * hạn chung của format, FPilot cũng vậy); vòng tool trong .md ("## Tn round k")
 * thì parse lỗi — vòng tool phải nằm trong history.meta.json.
 */
object HistoryMdParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val headingRx = Regex("^## T(\\d+) (user|assistant)(?: \\(([^)]+)\\))?\\s*$")
    private val imagesLineRx = Regex("^\\(\\+ \\d+ image\\(s\\)\\)$")
    private val errorLineRx = Regex("^\\(error: (.*)\\)$")
    private val anchorLineRx = Regex("^↩ (.+)$")

    /** Parse history.md sidecar. */
    fun parseMd(text: String): ParsedHistory {
        val lines = text.lines()
        var i = 0
        while (i < lines.size && lines[i].isBlank()) i++
        if (i >= lines.size || lines[i].trim() != "---") {
            throw HistoryParseException("history.md must start with a frontmatter block (\"---\" on the first line).")
        }
        val fmStart = i + 1
        var fmEnd = -1
        for (j in fmStart until lines.size) {
            if (lines[j].trim() == "---") { fmEnd = j; break }
        }
        if (fmEnd < 0) throw HistoryParseException("history.md frontmatter is not closed (missing second \"---\").")
        var session: String? = null
        var title: String? = null
        var created: String? = null
        var nextTurn: Int? = null
        for (j in fmStart until fmEnd) {
            val line = lines[j]
            if (line.isBlank()) continue
            val key = line.substringBefore(':').trim()
            val value = line.substringAfter(':', "").trim()
            when (key) {
                "session" -> session = value
                "title" -> title = decodeTitle(value)
                "created" -> created = value.ifEmpty { null }
                "next_turn" -> nextTurn = value.toIntOrNull()
            }
        }
        val sessionId = session?.takeIf { it.isNotBlank() }
            ?: throw HistoryParseException("history.md frontmatter has no \"session:\".")

        val messages = mutableListOf<ParsedHistoryMessage>()
        val seenIds = mutableSetOf<String>()
        var currentTurn = 0
        var currentRole: String? = null
        var currentSender: String? = null
        var currentId: String? = null
        var currentGhost = false
        var currentLine = 0
        val currentText = mutableListOf<String>()
        fun flush() {
            val role = currentRole ?: return
            val id = currentId ?: throw HistoryParseException(
                "Message T$currentTurn $role (line $currentLine) has no {\"id\":...} line after its heading.",
            )
            if (!seenIds.add(id)) throw HistoryParseException("Message id \"$id\" appears twice (line $currentLine).")
            var body = currentText.joinToString("\n").trimEnd('\n')
            var error: String? = null
            var taskTitle: String? = null
            val bodyLines = body.lines()
            if (role == "user" && bodyLines.lastOrNull()?.let { imagesLineRx.matches(it) } == true) {
                body = bodyLines.dropLast(1).joinToString("\n").trimEnd('\n')
            }
            if (role == "assistant") {
                // Dòng neo (Phase 4): "↩ <title>" là dòng đầu tiên, ngay
                // sau dòng {"id":...} — lấy ra khỏi nội dung, giữ làm
                // taskTitle (tin muộn của sub-agent thuộc về việc nào).
                val first = body.lines().firstOrNull()
                val anchor = first?.let { anchorLineRx.matchEntire(it) }
                if (anchor != null) {
                    taskTitle = anchor.groupValues[1].trim()
                    body = body.lines().drop(1).joinToString("\n").trimEnd('\n')
                }
                val last = body.lines().lastOrNull()
                val m = last?.let { errorLineRx.matchEntire(it) }
                if (m != null) {
                    error = m.groupValues[1]
                    body = body.lines().dropLast(1).joinToString("\n").trimEnd('\n')
                }
            }
            messages += ParsedHistoryMessage(id, currentTurn, role, body, error, sender = currentSender, taskTitle = taskTitle, ghost = currentGhost)
            currentRole = null
            currentSender = null
            currentId = null
            currentGhost = false
            currentText.clear()
        }
        i = fmEnd + 1
        while (i < lines.size) {
            val line = lines[i]
            val lineNo = i + 1
            when {
                line.trim().startsWith("## ") -> {
                    val m = headingRx.matchEntire(line.trim())
                        ?: throw HistoryParseException(
                            "Unknown section heading (line $lineNo): \"${line.trim().take(60)}\". " +
                                "Only \"## Tn user\" / \"## Tn assistant\" are allowed — tool rounds belong in history.meta.json, not in history.md.",
                        )
                    flush()
                    currentTurn = m.groupValues[1].toInt()
                    currentRole = m.groupValues[2]
                    // Tên người gửi trong heading ("## Tn assistant
                    // (Research)") — chỉ tin assistant mới có.
                    currentSender = if (currentRole == "assistant") m.groupValues[3].takeIf { it.isNotBlank() } else null
                    currentLine = lineNo
                }
                currentRole != null && currentId == null -> {
                    // Dòng đầu tiên (không trống) sau heading phải là {"id":...}.
                    if (line.isBlank()) Unit
                    else {
                        val obj = runCatching { json.parseToJsonElement(line.trim()).jsonObject }.getOrNull()
                        val id = obj?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        if (id == null) {
                            throw HistoryParseException(
                                "Message T$currentTurn $currentRole (line $lineNo) has no {\"id\":...} line after its heading. " +
                                    "Expected a line like {\"id\":\"...\"}, got: \"${line.trim().take(60)}\".",
                            )
                        }
                        currentId = id
                        currentGhost = obj["ghost"]?.jsonPrimitive?.booleanOrNull ?: false
                    }
                }
                currentRole != null -> currentText += line
                line.isBlank() -> Unit
                else -> throw HistoryParseException(
                    "Text outside any message (line $lineNo): \"${line.trim().take(60)}\". " +
                        "Text must be inside a \"## Tn user\" / \"## Tn assistant\" section.",
                )
            }
            i++
        }
        flush()
        val maxTurn = messages.maxOfOrNull { it.turnNo } ?: 0
        val effectiveNext = maxOf(nextTurn ?: 0, maxTurn + 1)
        return ParsedHistory(sessionId, title.orEmpty(), created, effectiveNext, messages)
    }

    /**
     * Parse history.meta.json — cả hai format:
     * - v1 (cũ): một object JSON {version: 1, session, messages}.
     * - v2 JSONL (mới, từ 12/11/2026): dòng đầu là header {version: 2,
     *   session}, mỗi dòng sau là một [HistoryMetaEntry]; cùng id thì dòng
     *   sau thắng (để append cập nhật được một tin cũ).
     * File cũ v1 vẫn đọc được, không cần migrate.
     */
    fun parseMeta(text: String): HistoryMeta {
        // Thử format cũ trước: một object JSON duy nhất.
        runCatching { json.decodeFromString(HistoryMeta.serializer(), text) }.onSuccess { meta ->
            if (meta.version == 1) {
                if (meta.session.isBlank()) {
                    throw HistoryParseException("history.meta.json has no \"session\".")
                }
                return meta
            }
            throw HistoryParseException(
                "history.meta.json has unsupported version ${meta.version} (expected 1 or 2).",
            )
        }
        // Không phải một object JSON → thử JSONL.
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) throw HistoryParseException("history.meta.json is empty.")
        val header = runCatching { json.decodeFromString(HistoryMetaHeader.serializer(), lines[0]) }.getOrNull()
            ?: throw HistoryParseException("history.meta.json could not be read: the first line is not a valid header.")
        if (header.version != 2) {
            throw HistoryParseException(
                "history.meta.json has unsupported version ${header.version} (expected 1 or 2).",
            )
        }
        if (header.session.isBlank()) {
            throw HistoryParseException("history.meta.json has no \"session\".")
        }
        val messages = LinkedHashMap<String, HistoryMetaMessage>()
        for ((index, line) in lines.drop(1).withIndex()) {
            val entry = runCatching { json.decodeFromString(HistoryMetaEntry.serializer(), line) }.getOrNull()
                ?: throw HistoryParseException("history.meta.json line ${index + 2} is not a valid message entry.")
            messages[entry.id] = HistoryMetaMessage(
                attachments = entry.attachments,
                createdAt = entry.createdAt,
                extra_content = entry.extra_content,
                tool_rounds = entry.tool_rounds,
                reasoning_epoch = entry.reasoning_epoch,
            )
        }
        return HistoryMeta(
            version = 2,
            session = header.session,
            messages = messages,
            reasoning_epoch = header.reasoning_epoch,
            history_edit_warning_shown = header.history_edit_warning_shown,
            history_editing_enabled = header.history_editing_enabled,
            pending_history_edit_notice = header.pending_history_edit_notice,
            pending_history_edit_error = header.pending_history_edit_error,
        )
    }

    /** Title trong frontmatter ghi dạng chuỗi JSON có ngoặc kép; file cũ không có ngoặc thì lấy thô. */
    private fun decodeTitle(value: String): String {
        if (!value.startsWith("\"")) return value
        return runCatching { json.decodeFromString(String.serializer(), value) }.getOrDefault(value)
    }
}
