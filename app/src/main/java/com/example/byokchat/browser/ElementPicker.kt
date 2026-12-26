package com.example.byokchat.browser

import com.example.byokchat.tools.RefEntry

data class PickedElement(
    val id: String,
    val tag: String,
    val role: String = "",
    val label: String = "",
    val text: String = "",
    val selector: String = "",
    val occurrence: Int = 0,
    val pattern: String = "",
    val href: String = "",
)

object ElementPickerText {

    fun pickedBarLabels(count: Int): List<String> =
        listOf("$count picked", "Send text", "Send elements")

    fun contentText(picked: List<PickedElement>): String =
        picked.joinToString("\n\n") { el ->
            when {
                el.text.isNotEmpty() -> el.text
                el.label.isNotEmpty() -> el.label
                else -> el.tag
            }
        }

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
