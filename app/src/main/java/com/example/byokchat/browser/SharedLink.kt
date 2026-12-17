package com.example.byokchat.browser

import java.net.URI

/**
 * Links shared into Tov from other apps (17/12/2026): the user shares
 * text (ACTION_SEND, text/plain) or taps a link and picks Tov
 * (ACTION_VIEW, http/https), and the link opens in a new user tab —
 * private from the AI by default, never an AI-collab tab. Pure logic
 * here so extraction is unit-tested without Android intents;
 * MainActivity hands the intent's fields in and AppNav opens the tab.
 */
object SharedLink {

    private val urlPattern = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /**
     * The link to open for one incoming intent, or null when there is
     * none. [action] is Intent.ACTION_SEND / ACTION_VIEW as a string.
     * A VIEW intent carries the link as its data; a SEND intent
     * carries shared text, which usually wraps the link in a title or
     * a sentence ("Look at this https://…"), so the first real
     * http/https URL is extracted from it (subject as a fallback).
     */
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

    /**
     * The first http/https URL in [text] with a real host, or null.
     * Trailing sentence punctuation is not part of the link
     * ("see https://example.com/page."), and a closing bracket only
     * belongs to it when the URL itself opened one
     * ("https://en.wikipedia.org/wiki/X_(disambiguation)").
     */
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

    /** http/https with a host — the only schemes the Browser opens. */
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
