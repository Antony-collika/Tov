package com.example.byokchat.browser

import com.example.byokchat.tools.RefEntry

/**
 * One element the user tapped in the element picker (Duy,
 * 21/12/2026). The user chooses what to send before sending:
 * the element's identity (this record, resolved to a scan ref
 * when the tab is shared with AI), or its full text content.
 * [text] is the element's whole innerText, untrimmed and
 * unsliced, so Send text carries exactly what is on the page.
 */
data class PickedElement(
    val id: String,
    val tag: String,
    val role: String = "",
    /** aria-label / alt / title, when the element carries one. */
    val label: String = "",
    /** Full innerText, never trimmed or sliced at capture. */
    val text: String = "",
    /** Stable selector path, same shape the page scan produces. */
    val selector: String = "",
    /** Nth element matching [selector] on the page, for duplicates. */
    val occurrence: Int = 0,
    /** Structural pattern: ancestor tag/class chain, no ids or positions. */
    val pattern: String = "",
    val href: String = "",
)

object ElementPickerText {

    /** Selection bar, left to right: count, then the two send choices. */
    fun pickedBarLabels(count: Int): List<String> =
        listOf("$count picked", "Send text", "Send elements")

    /**
     * Send text: each picked element's full content, untrimmed,
     * joined by a blank line. An element with no text falls back
     * to its label, then its tag, so something always sends.
     */
    fun contentText(picked: List<PickedElement>): String =
        picked.joinToString("\n\n") { el ->
            when {
                el.text.isNotEmpty() -> el.text
                el.label.isNotEmpty() -> el.label
                else -> el.tag
            }
        }

    /**
     * Send elements: identity, scan ref (when resolved), structural
     * pattern and page URL for each picked element — teaching by
     * example, without dumping the element's whole content.
     */
    fun identityText(
        picked: List<PickedElement>,
        pageUrl: String,
        refs: Map<String, Int> = emptyMap(),
    ): String = buildString {
        append("Picked elements from this page")
        if (pageUrl.isNotBlank()) append(" ($pageUrl)")
        append(":\n")
        picked.forEachIndexed { index, el ->
            if (index > 0) append("\n")
            append("- ").append(el.tag.ifBlank { "element" })
            if (el.role.isNotBlank()) append(" role=").append(el.role)
            val name = el.label.ifBlank {
                el.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            }
            if (name.isNotBlank()) append(" \"").append(name.take(120)).append('"')
            val ref = refs[el.id]
            if (ref != null) append(" [ref=").append(ref).append(']')
            else append(" [ref=unresolved]")
            if (el.href.isNotBlank()) append("\n  href: ").append(el.href)
            if (el.pattern.isNotBlank()) append("\n  pattern: ").append(el.pattern)
            if (el.selector.isNotBlank()) append("\n  selector: ").append(el.selector)
        }
        if (pageUrl.isNotBlank()) append("\nPage URL: ").append(pageUrl)
    }

    /**
     * Resolve a tapped element to a scan ref: exact selector match
     * (the [occurrence]-th duplicate when several scan entries share
     * the selector), else the first scanned descendant of the tapped
     * element, else the nearest scanned ancestor. Null when the scan
     * holds nothing related — the identity still sends, with
     * ref=unresolved, never a guessed ref.
     */
    fun resolveRef(picked: PickedElement, entries: List<RefEntry>): Int? {
        val selector = picked.selector.trim()
        if (selector.isEmpty()) return null
        fun base(entry: RefEntry): String =
            entry.element.selector.substringBefore("::tov-nth(")
        val exact = entries.filter { base(it) == selector }
        if (exact.isNotEmpty()) {
            return exact.getOrNull(picked.occurrence.coerceAtLeast(0))?.ref
                ?: exact.first().ref
        }
        val descendant = entries.firstOrNull {
            base(it).startsWith("$selector > ")
        }
        if (descendant != null) return descendant.ref
        return entries
            .filter { selector.startsWith(base(it) + " > ") }
            .maxByOrNull { base(it).length }
            ?.ref
    }
}
