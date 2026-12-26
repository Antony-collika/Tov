package com.example.byokchat.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.BreakIterator

const val NAMING_SYSTEM_PROMPT =
    "You are a title generator. Output only a JSON object with a short title and one emoji icon, in the same language as the conversation."

fun namingUserPrompt(firstUserText: String): String =
    "Generate a short title (5 words maximum) and one emoji icon for this conversation:\n" +
        "<content>" + firstUserText + "</content>\n" +
        "Respond with ONLY a JSON object in exactly this format: {\"title\": \"...\", \"icon\": \"...\"} — no code fence, no explanation, no extra text."

data class AutoName(val title: String, val iconEmoji: String?)

const val AUTO_NAME_MAX_CODE_POINTS = 60

const val TEMPORARY_TITLE_MAX_CODE_POINTS = 32

@Serializable
private data class NamingJson(val title: String? = null, val icon: String? = null)

private val namingJson = Json { ignoreUnknownKeys = true }

const val NAMING_CONTENT_MAX_CODE_POINTS = 500

fun namingContentFromReply(replyText: String): String {
    val text = replyText.trim()
    if (text.codePointCount(0, text.length) <= NAMING_CONTENT_MAX_CODE_POINTS) return text
    val end = text.offsetByCodePoints(0, NAMING_CONTENT_MAX_CODE_POINTS)
    return text.substring(0, end).trimEnd()
}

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

fun parseAutoNameJson(text: String): AutoName? {
    var raw = text.trim()
    if (raw.isEmpty()) return null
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
