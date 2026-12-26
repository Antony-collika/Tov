package com.example.byokchat.tools

import java.security.SecureRandom

object LongContentPolicy {
    const val PAGE_CHARS = 20_000

    const val RESULT_SAFETY_CHARS = 45_000

    const val MAX_ENTRIES = 64
    const val MAX_TOTAL_CHARS = 8_000_000
    const val MAX_ENTRY_CHARS = 2_000_000
    const val TTL_MS = 24L * 60 * 60 * 1000
}

internal fun itemOffset(args: kotlinx.serialization.json.JsonObject, name: String = "offset"): Int {
    val value = args.int(name) ?: 0
    if (value < 0) throw ToolException(
        "Parameter '$name' cannot be negative (got $value); it is how many items to skip.",
    )
    return value
}

data class LongContentScope(
    val conversationId: String,
    val agentId: String,
    val runKey: String? = null,
)

data class ContinuationCall(
    val toolName: String,
    val fixedArgsJson: String = "",
) {
    fun render(marker: String, offset: Int): String =
        "call $toolName with {${fixedArgsJson}\"marker\":\"$marker\",\"offset\":$offset}"
}

class LongContentStore(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val ttlMs: Long = LongContentPolicy.TTL_MS,
    private val maxEntries: Int = LongContentPolicy.MAX_ENTRIES,
    private val maxTotalChars: Int = LongContentPolicy.MAX_TOTAL_CHARS,
    private val maxEntryChars: Int = LongContentPolicy.MAX_ENTRY_CHARS,
    private val newMarker: () -> String = ::randomMarker,
) {
    class Entry(
        val marker: String,
        val scope: LongContentScope,
        val label: String,
        val text: String,
        val totalChars: Int,
        val notHeldNote: String?,
        val continuation: ContinuationCall,
        var lastAccessMs: Long,
        val untrusted: UntrustedKind? = null,
    )

    sealed interface Lookup {
        data class Found(val entry: Entry) : Lookup
        data object Unknown : Lookup
        data object Expired : Lookup
        data object WrongScope : Lookup
    }

    private val entries = LinkedHashMap<String, Entry>()
    private val tombstones = LinkedHashMap<String, Pair<LongContentScope, Long>>()
    private var totalChars = 0

    @Synchronized
    fun put(
        scope: LongContentScope,
        label: String,
        text: String,
        totalChars: Int = text.length,
        notHeldNote: String? = null,
        continuation: ContinuationCall,
        untrusted: UntrustedKind? = null,
    ): Entry {
        val stored = if (text.length > maxEntryChars) text.substring(0, maxEntryChars) else text
        val note = when {
            text.length > maxEntryChars ->
                "The app holds only the first ${stored.length} of $totalChars characters; " +
                    "the rest was too large to hold. Read the source again in a narrower " +
                    "range for the remainder."
            else -> notHeldNote
        }
        var marker = newMarker()
        while (entries.containsKey(marker) || tombstones.containsKey(marker)) marker = newMarker()
        val entry = Entry(
            marker, scope, label, stored, maxOf(totalChars, stored.length),
            note, continuation, nowMs(), untrusted,
        )
        entries[marker] = entry
        this.totalChars += stored.length
        evictOverflow(keep = marker)
        return entry
    }

    @Synchronized
    fun lookup(marker: String, scope: LongContentScope): Lookup {
        val entry = entries[marker]
        if (entry == null) {
            val dead = tombstones[marker]
            return if (dead != null && sameReader(dead.first, scope)) Lookup.Expired
            else Lookup.Unknown
        }
        if (!sameReader(entry.scope, scope)) return Lookup.WrongScope
        if (nowMs() - entry.lastAccessMs > ttlMs) {
            remove(entry)
            return Lookup.Expired
        }
        entry.lastAccessMs = nowMs()
        entries.remove(marker)
        entries[marker] = entry
        return Lookup.Found(entry)
    }

    private fun sameReader(a: LongContentScope, b: LongContentScope): Boolean =
        a.conversationId == b.conversationId && a.agentId == b.agentId

    private fun remove(entry: Entry) {
        if (entries.remove(entry.marker) != null) {
            totalChars -= entry.text.length
            tombstones[entry.marker] = entry.scope to nowMs()
            while (tombstones.size > 256) {
                tombstones.remove(tombstones.keys.first())
            }
        }
    }

    private fun evictOverflow(keep: String) {
        val now = nowMs()
        entries.values.filter { now - it.lastAccessMs > ttlMs && it.marker != keep }
            .forEach { remove(it) }
        while (entries.size > maxEntries || totalChars > maxTotalChars) {
            val victim = entries.values.firstOrNull { it.marker != keep } ?: break
            remove(victim)
        }
    }

    companion object {
        private val random = SecureRandom()

        fun randomMarker(): String {
            val bytes = ByteArray(16)
            random.nextBytes(bytes)
            return "lc_" + bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

object LongContent {
    val store = LongContentStore()

    suspend fun currentScope(): LongContentScope? {
        val conversationId = currentConversationId() ?: return null
        return LongContentScope(
            conversationId = conversationId,
            agentId = currentCallerAgentId() ?: "main",
            runKey = currentRunKey() ?: currentTurnId()?.let { "main:$it" },
        )
    }

    suspend fun page(
        label: String,
        text: String,
        continuation: ContinuationCall,
        pageChars: Int = LongContentPolicy.PAGE_CHARS,
        totalChars: Int = text.length,
        notHeldNote: String? = null,
        noScopeNote: String =
            "Re-run this read with a narrower range to see the rest.",
        untrusted: UntrustedKind? = null,
    ): String = pageWithScope(
        currentScope(), label, text, continuation, pageChars, totalChars,
        notHeldNote, noScopeNote, untrusted = untrusted,
    )

    fun pageWithScope(
        scope: LongContentScope?,
        label: String,
        text: String,
        continuation: ContinuationCall,
        pageChars: Int = LongContentPolicy.PAGE_CHARS,
        totalChars: Int = text.length,
        notHeldNote: String? = null,
        noScopeNote: String =
            "Re-run this read with a narrower range to see the rest.",
        store: LongContentStore = this.store,
        untrusted: UntrustedKind? = null,
    ): String {
        val size = pageChars.coerceIn(1, LongContentPolicy.PAGE_CHARS)
        if (text.length <= size) {
            val note = notHeldNote ?: if (totalChars > text.length) {
                "Only the first ${text.length} of $totalChars characters " +
                    "were held and shown; the remainder was not held."
            } else null
            val body = if (untrusted != null) UntrustedContent.wrap(untrusted, text) else text
            return if (note == null) body else body + "\n[" + note + "]"
        }
        val end = sliceEnd(text, 0, size)
        if (scope == null) {
            val slice = text.substring(0, end)
            return "[Partial content: characters 1–$end of $totalChars shown; " +
                "${totalChars - end} not shown. The app could not hold the rest " +
                "because this call has no conversation scope. $noScopeNote]\n" +
                (if (untrusted != null) UntrustedContent.wrap(untrusted, slice) else slice) +
                "\n[End of partial content: characters 1–$end of $totalChars.]"
        }
        val entry = store.put(scope, label, text, totalChars, notHeldNote, continuation, untrusted)
        return renderSlice(entry, 0, end, first = true)
    }

    suspend fun continuePage(marker: String, offset: Int): String {
        val scope = currentScope()
            ?: throw ToolException(
                "Marker \"$marker\" cannot be read here: this call has no conversation " +
                    "scope, so the app cannot tell whose held content it is. " +
                    "Re-read the source instead.",
            )
        return continuePageWithScope(scope, marker, offset)
    }

    fun continuePageWithScope(
        scope: LongContentScope,
        marker: String,
        offset: Int,
        store: LongContentStore = this.store,
    ): String {
        val entry = when (val found = store.lookup(marker, scope)) {
            is LongContentStore.Lookup.Found -> found.entry
            LongContentStore.Lookup.Unknown -> throw ToolException(
                "Unknown marker \"$marker\": the app holds no content under it " +
                    "(it may be mistyped, or the app restarted since it was issued). " +
                    "Re-read the source to get a fresh marker.",
            )
            LongContentStore.Lookup.Expired -> throw ToolException(
                "Marker \"$marker\" has expired: the held copy was dropped to bound " +
                    "storage. Re-read the source to get a fresh marker.",
            )
            LongContentStore.Lookup.WrongScope -> throw ToolException(
                "Marker \"$marker\" belongs to a different conversation or agent, " +
                    "so its content is not readable here. Re-read the source in " +
                    "this conversation instead.",
            )
        }
        if (offset < 0) {
            throw ToolException(
                "Offset $offset is invalid: it is the 0-based character position " +
                    "where the previous send stopped, so it cannot be negative.",
            )
        }
        if (offset > entry.text.length) {
            throw ToolException(
                "Offset $offset is beyond the held content \"${entry.label}\" " +
                    "(${entry.text.length} of ${entry.totalChars} characters held). " +
                    "Use the offset from the previous partial result.",
            )
        }
        if (offset == entry.text.length) {
            return if (entry.totalChars > entry.text.length) {
                "[End of the held copy of \"${entry.label}\": all ${entry.text.length} held " +
                    "characters have been shown, of ${entry.totalChars} in total. " +
                    (entry.notHeldNote ?: "The remainder was not held.") + "]"
            } else {
                "[End of held content \"${entry.label}\": all ${entry.totalChars} " +
                    "characters have now been shown; nothing remains.]"
            }
        }
        val end = sliceEnd(entry.text, offset, LongContentPolicy.PAGE_CHARS)
        return renderSlice(entry, offset, end, first = false)
    }

    suspend fun markerPage(args: kotlinx.serialization.json.JsonObject): String? {
        val marker = args.str("marker")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return continuePage(marker, args.int("offset") ?: 0)
    }

    suspend fun hold(
        label: String,
        text: String,
        continuation: ContinuationCall,
        totalChars: Int = text.length,
        notHeldNote: String? = null,
        untrusted: UntrustedKind? = null,
    ): LongContentStore.Entry? {
        val scope = currentScope() ?: return null
        return store.put(scope, label, text, totalChars, notHeldNote, continuation, untrusted)
    }

    private fun renderSlice(
        entry: LongContentStore.Entry,
        start: Int,
        end: Int,
        first: Boolean,
    ): String {
        val total = entry.totalChars
        val remaining = total - end
        val head = if (first) {
            "[Partial content: characters ${start + 1}–$end of $total shown; " +
                "$remaining not shown yet. " +
                (if (entry.text.length >= total) "The app holds the full text. "
                 else "The app holds the first ${entry.text.length} characters. ") +
                "To read on from character ${end + 1}, " +
                entry.continuation.render(entry.marker, end) + ".]"
        } else {
            "[Held content \"${entry.label}\": characters ${start + 1}–$end of $total. " +
                "This is the app's stored copy from when it was first read; " +
                "the source may have changed since.]"
        }
        val tail = when {
            end < entry.text.length ->
                "[End of partial content: characters ${start + 1}–$end of $total. " +
                    "Next, " + entry.continuation.render(entry.marker, end) + ".]"
            total > entry.text.length ->
                "[End of the held copy: characters ${start + 1}–$end of $total shown. " +
                    (entry.notHeldNote ?: "The remainder was not held.") + "]"
            else ->
                "[End of held content: characters ${start + 1}–$end of $total; " +
                    "nothing remains.]"
        }
        val slice = entry.text.substring(start, end)
        val body = entry.untrusted?.let { UntrustedContent.wrap(it, slice) } ?: slice
        return head + "\n" + body + "\n" + tail
    }

    internal fun sliceEnd(text: String, start: Int, size: Int): Int {
        var end = minOf(text.length, start + size)
        if (end > start && end < text.length && text[end - 1].isHighSurrogate()) end--
        return end
    }
}
