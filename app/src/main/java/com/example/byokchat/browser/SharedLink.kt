package com.example.byokchat.browser

import java.net.URI

object SharedLink {

    private val urlPattern = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    fun urlFromIntent(
        action: String?,
        type: String?,
        text: String?,
        subject: String?,
        data: String?,
    ): String? = when (action) {
        "android.intent.action.VIEW" -> data?.let { extractUrl(it) }
        "android.intent.action.SEND" ->
            if (type == null || type.startsWith("text/plain")) {
                text?.let { extractUrl(it) } ?: subject?.let { extractUrl(it) }
            } else {
                null
            }
        else -> null
    }

    fun extractUrl(text: String): String? {
        for (match in urlPattern.findAll(text)) {
            val candidate = trimTrailingPunctuation(match.value)
            if (isWebUrl(candidate)) return candidate
        }
        return null
    }

    private fun trimTrailingPunctuation(raw: String): String {
        var s = raw
        while (s.isNotEmpty()) {
            val last = s.last()
            val drop = when (last) {
                '.', ',', ';', ':', '!', '?', '…', '»', '”', '’' -> true
                ')' -> s.count { it == ')' } > s.count { it == '(' }
                ']' -> s.count { it == ']' } > s.count { it == '[' }
                '}' -> s.count { it == '}' } > s.count { it == '{' }
                else -> false
            }
            if (!drop) break
            s = s.dropLast(1)
        }
        return s
    }

    private fun isWebUrl(candidate: String): Boolean {
        val uri = try {
            URI(candidate)
        } catch (e: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase()
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }
}
