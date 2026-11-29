package com.example.byokchat.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.BreakIterator

/**
 * Đặt tên + icon tự động cho hội thoại (28/11/2026, học từ Agora
 * newo-ether v2.3.2, commit 57bf1f58 — xem
 * ~/workspace/dat-ten-tu-dong-hoi-thoai-agora.md).
 *
 * Cách làm (29/11/2026, Duy chốt, thay cho cách inject vào lượt trả
 * lời chính ở head 6dd6325): một request PHỤ riêng, chạy song song với
 * lượt trả lời chính, chỉ dùng tin user đầu tiên, chỉ sinh 1 lần cho
 * mỗi hội thoại mới. Cách cũ hên xui vì khi lượt có tool call / giao
 * việc cho sub thì AI không trả nội dung nên không có phần đặt tên, và
 * icon parse lúc được lúc không.
 *
 * Request phụ có sole purpose là đặt tên, nên format tách rõ ra bằng
 * JSON (Duy chốt 29/11/2026 — KHÔNG dùng dấu |, mỏng manh). Model chỉ
 * trả đúng một JSON object, không thêm chữ nào khác.
 *
 * Wording prompt JSON cuối cùng Duy chốt 29/11/2026 (xem 2 hằng dưới);
 * tin user bọc trong cặp thẻ XML <content>...</content>.
 *
 * Mọi hàm ở đây đều thuần (không đọc DB, không gọi mạng) để test được.
 */

/**
 * System prompt của request phụ đặt tên (Duy chốt 29/11/2026).
 */
const val NAMING_SYSTEM_PROMPT =
    "You are a title generator. Output only a JSON object with a short title and one emoji icon, in the same language as the conversation."

/**
 * User prompt của request phụ đặt tên (Duy chốt 29/11/2026). Chỉ dùng
 * tin user đầu tiên, không dùng câu trả lời AI hay tin sau. Tin user
 * bọc trong cặp thẻ XML <content>...</content>.
 */
fun namingUserPrompt(firstUserText: String): String =
    "Generate a short title (5 words maximum) and one emoji icon for this conversation:\n" +
        "<content>" + firstUserText + "</content>\n" +
        "Respond with ONLY a JSON object in exactly this format: {\"title\": \"...\", \"icon\": \"...\"} — no code fence, no explanation, no extra text."

/** Tên + icon đã parse được từ request phụ đặt tên. */
data class AutoName(val title: String, val iconEmoji: String?)

/** Tên LLM tối đa 60 code point sau khi dọn (như Agora: take(60)). */
const val AUTO_NAME_MAX_CODE_POINTS = 60

/** Tên tạm: tối đa 32 code point như Agora (không phải 32 ký tự Java). */
const val TEMPORARY_TITLE_MAX_CODE_POINTS = 32

/** JSON object model trả về trong request phụ đặt tên. */
@Serializable
private data class NamingJson(val title: String? = null, val icon: String? = null)

private val namingJson = Json { ignoreUnknownKeys = true }

/**
 * Nội dung đặt tên tối đa 500 code point (29/11/2026): khi tin đầu
 * không có text, fallback lấy câu trả lời chính làm nội dung đặt tên,
 * nhưng chỉ lấy 500 ký tự đầu — AI thường overview ở phần đầu trước
 * khi đi sâu nên đoạn đầu là đủ để đặt tên, lại đỡ tốn token input.
 * Đếm theo code point để không cắt dở emoji, như [temporaryTitle]. */
const val NAMING_CONTENT_MAX_CODE_POINTS = 500

/** Cắt nội dung đặt tên ở 500 code point, bỏ khoảng trắng đầu/cuối. */
fun namingContentFromReply(replyText: String): String {
    val text = replyText.trim()
    if (text.codePointCount(0, text.length) <= NAMING_CONTENT_MAX_CODE_POINTS) return text
    val end = text.offsetByCodePoints(0, NAMING_CONTENT_MAX_CODE_POINTS)
    return text.substring(0, end).trimEnd()
}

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

/** Một code point có nằm trong các dải emoji không (kể cả cờ khu vực). */
private fun isEmojiCodePoint(cp: Int): Boolean = cp in 0x00A9..0x00A9 || cp in 0x00AE..0x00AE ||
    cp in 0x203C..0x203C || cp in 0x2049..0x2049 ||
    cp in 0x2194..0x21AA || cp in 0x2300..0x23FF ||
    cp in 0x2600..0x26FF || cp in 0x2700..0x27BF ||
    cp in 0x2B00..0x2BFF || cp in 0x3030..0x3030 || cp in 0x303D..0x303D ||
    cp in 0x3297..0x3297 || cp in 0x3299..0x3299 ||
    cp in 0x1F000..0x1F0FF || cp in 0x1F100..0x1F1FF ||
    cp in 0x1F200..0x1F2FF || cp in 0x1F300..0x1F5FF ||
    cp in 0x1F600..0x1F64F || cp in 0x1F650..0x1F67F ||
    cp in 0x1F680..0x1F6FF || cp in 0x1F700..0x1F77F ||
    cp in 0x1F780..0x1F7FF || cp in 0x1F800..0x1F8FF ||
    cp in 0x1F900..0x1F9FF || cp in 0x1FA00..0x1FAFF

/**
 * Chuỗi có phải đúng MỘT emoji không — tính theo cụm grapheme, không
 * ép đúng 1 code point. Các emoji ☢️ (U+2622 + biến thể FE0F) và 🎙️
 * (U+1F399 + FE0F) trước đây bị rớt vì ép 1 code point, giờ parse được:
 * dấu biến thể, ZWJ, modifier màu da và keycap đều tính là một phần
 * của cùng một emoji. Cờ 2 ký tự khu vực cũng là một emoji.
 */
fun isSingleEmoji(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty()) return false
    val it = BreakIterator.getCharacterInstance()
    it.setText(t)
    var clusters = 0
    var end = it.next()
    while (end != BreakIterator.DONE) {
        clusters++
        if (clusters > 1) return false
        end = it.next()
    }
    if (clusters != 1) return false
    var hasEmoji = false
    var i = 0
    while (i < t.length) {
        val cp = t.codePointAt(i)
        if (isEmojiCodePoint(cp)) {
            hasEmoji = true
        } else if (cp != 0x200D && cp != 0xFE0F && cp !in 0x1F3FB..0x1F3FF && cp != 0x20E3) {
            return false
        }
        i += Character.charCount(cp)
    }
    return hasEmoji
}

/** Dọn tên model trả về: gộp whitespace, bỏ ngoặc kép bao ngoài, cắt ở 60 code point. Null khi không dùng được. */
fun cleanAutoTitle(raw: String): String? {
    var title = raw.replace(Regex("\\s+"), " ").trim()
    if (title.length >= 2 && title.first() == '"' && title.last() == '"') {
        title = title.substring(1, title.length - 1).trim()
    }
    if (title.isBlank()) return null
    if (title.codePointCount(0, title.length) > AUTO_NAME_MAX_CODE_POINTS) {
        val end = title.offsetByCodePoints(0, AUTO_NAME_MAX_CODE_POINTS)
        title = title.substring(0, end).trimEnd()
    }
    return title.ifBlank { null }
}

/**
 * Parse JSON đặt tên từ request phụ. Dung sai tối thiểu: lột code
 * fence nếu model vẫn trả fence, và chỉ lấy phần từ '{' đầu tới '}'
 * cuối nếu có chữ thừa xung quanh. Title rỗng/sai thì trả null (giữ
 * tên tạm); icon không phải emoji hợp lệ thì chỉ bỏ icon, vẫn giữ tên.
 */
fun parseAutoNameJson(text: String): AutoName? {
    var raw = text.trim()
    if (raw.isEmpty()) return null
    // Lột code fence ```json ... ``` nếu model vẫn trả fence.
    if (raw.startsWith("```")) {
        raw = raw.removePrefix("```")
            .removePrefix("json").removePrefix("JSON")
            .trim()
            .removeSuffix("```").trim()
    }
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val parsed = runCatching {
        namingJson.decodeFromString<NamingJson>(raw.substring(start, end + 1))
    }.getOrNull() ?: return null
    val title = parsed.title?.let { cleanAutoTitle(it) } ?: return null
    val icon = parsed.icon?.trim()?.takeIf { it.isNotEmpty() && isSingleEmoji(it) }
    return AutoName(title, icon)
}
