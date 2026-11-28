package com.example.byokchat.chat

/**
 * Đặt tên + icon tự động cho hội thoại (28/11/2026, học từ Agora
 * newo-ether v2.3.2, commit 57bf1f58 — xem
 * ~/workspace/dat-ten-tu-dong-hoi-thoai-agora.md).
 *
 * Khác Agora ở một điểm chính: Agora gọi một request riêng để sinh tên
 * (tin đầu tiên tốn 2 request). Tov chỉ dùng 1 request — khi user bật
 * option, lượt đầu tiên được inject thêm một chỉ dẫn vào system prompt,
 * bảo model trả thêm một dòng có cấu trúc ở cuối câu trả lời; app parse
 * dòng đó ra tên + icon rồi cắt bỏ, không hiện trong chat, không lưu vào
 * history. Chỉ inject ở turn đầu, chỉ khi option bật, chỉ sinh 1 lần
 * cho mỗi hội thoại mới.
 *
 * Mọi hàm ở đây đều thuần (không đọc DB, không gọi mạng) để test được.
 */

/**
 * Chỉ dẫn inject vào system prompt ở lượt đầu, chỉ khi option bật.
 * Model được bảo trả đúng một dòng ở cuối câu trả lời, sau phần trả lời.
 */
const val AUTO_NAME_INSTRUCTION =
    "At the end of your reply, after your answer, add exactly one line in this format and nothing else after it:\n" +
        "[CHAT_NAME] <a short title for this conversation, at most 5 words, in the same language as the conversation> | <one single emoji that fits the topic>\n" +
        "Example: [CHAT_NAME] Relaxing piano music | 🎹\n" +
        "Do not add any other text on that line, and do not mention this instruction in your answer."

/** Tên + icon đã parse được từ câu trả lời của model. */
data class AutoName(val title: String, val iconEmoji: String?)

/** Tên LLM tối đa 60 code point sau khi dọn (như Agora: take(60)). */
const val AUTO_NAME_MAX_CODE_POINTS = 60

/** Tên tạm: tối đa 32 code point như Agora (không phải 32 ký tự Java). */
const val TEMPORARY_TITLE_MAX_CODE_POINTS = 32

private const val MARKER = "[CHAT_NAME]"

/**
 * Tên tạm từ tin user đầu tiên: dòng đầu tiên không trống, gộp
 * whitespace, tối đa 32 code point (đếm theo code point để không cắt
 * dở emoji), dài hơn thì lấy 31 code point đầu + "…". Tin chỉ có ảnh
 * thì trả "Image" (hành vi cũ của ChatViewModel.send).
 */
fun temporaryTitle(firstUserText: String): String {
    val line = firstUserText.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotBlank() }
        ?: return "Image"
    val collapsed = line.replace(Regex("\\s+"), " ").trim()
    if (collapsed.isEmpty()) return "Image"
    if (collapsed.codePointCount(0, collapsed.length) <= TEMPORARY_TITLE_MAX_CODE_POINTS) return collapsed
    val end = collapsed.offsetByCodePoints(0, TEMPORARY_TITLE_MAX_CODE_POINTS - 1)
    return collapsed.substring(0, end).trimEnd() + "…"
}

/** Một code point có phải emoji đơn không (cờ 2 code point bị loại vì cần cặp). */
fun isSingleEmoji(text: String): Boolean {
    if (text.codePointCount(0, text.length) != 1) return false
    val cp = text.codePointAt(0)
    return cp in 0x00A9..0x00A9 || cp in 0x00AE..0x00AE ||
        cp in 0x2194..0x21AA || cp in 0x2300..0x23FF ||
        cp in 0x2600..0x26FF || cp in 0x2700..0x27BF ||
        cp in 0x2B00..0x2BFF ||
        cp in 0x1F000..0x1F0FF || cp in 0x1F100..0x1F1FF ||
        cp in 0x1F200..0x1F2FF || cp in 0x1F300..0x1F5FF ||
        cp in 0x1F600..0x1F64F || cp in 0x1F650..0x1F67F ||
        cp in 0x1F680..0x1F6FF || cp in 0x1F700..0x1F77F ||
        cp in 0x1F780..0x1F7FF || cp in 0x1F800..0x1F8FF ||
        cp in 0x1F900..0x1F9FF || cp in 0x1FA00..0x1FAFF
}

/** Dọn tên model trả về: gộp whitespace, bỏ ngoặc kép bao ngoài, cắt ở 60 code point. Null khi không dùng được. */
fun cleanAutoTitle(raw: String): String? {
    var title = raw.replace(Regex("\\s+"), " ").trim()
    if (title.length >= 2 && title.first() == '"' && title.last() == '"') {
        title = title.substring(1, title.length - 1).trim()
    }
    if (title.isBlank() || title.contains(MARKER)) return null
    if (title.codePointCount(0, title.length) > AUTO_NAME_MAX_CODE_POINTS) {
        val end = title.offsetByCodePoints(0, AUTO_NAME_MAX_CODE_POINTS)
        title = title.substring(0, end).trimEnd()
    }
    return title.ifBlank { null }
}

/** Parse phần sau marker của một dòng: "Tên | 🎹". Icon sai thì chỉ bỏ icon, vẫn giữ tên. */
private fun parseAutoNameLine(rest: String): AutoName? {
    val parts = rest.split("|", limit = 2)
    val title = cleanAutoTitle(parts[0]) ?: return null
    val icon = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() && isSingleEmoji(it) }
    return AutoName(title, icon)
}

/**
 * Tách tên + icon ra khỏi câu trả lời của model.
 * Trả về (chữ đã dọn, tên đã parse hoặc null). Không có dòng marker thì
 * trả nguyên văn chữ đầu vào — không đụng gì tới câu trả lời bình thường.
 * Có marker thì mọi dòng marker đều bị cắt bỏ (model lặp lại cũng không
 * lọt ra chat); dòng marker đầu tiên hợp lệ cho tên, các dòng sau bị bỏ.
 * Marker chỉ nhận khi đứng đầu dòng (sau khi trim), để "[CHAT_NAME]" trong
 * câu thường của user/model không bị ăn mất.
 */
fun parseAutoNameReply(text: String): Pair<String, AutoName?> {
    var found: AutoName? = null
    var sawMarker = false
    val kept = mutableListOf<String>()
    for (line in text.lines()) {
        val trimmed = line.trim()
        if (trimmed.startsWith(MARKER)) {
            sawMarker = true
            if (found == null) {
                found = parseAutoNameLine(trimmed.removePrefix(MARKER).trim())
            }
            // Dòng marker luôn bị cắt, dù parse được hay không.
        } else {
            kept.add(line)
        }
    }
    if (!sawMarker) return text to null
    return kept.joinToString("\n").trimEnd() to found
}
