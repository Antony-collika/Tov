package com.example.byokchat.tools

import java.security.SecureRandom

/**
 * Long content (audit item 4, 23/12/2026): about 20,000 characters
 * of content per send, counted in characters, never tokens (the app
 * cannot know each provider's tokenisation). When content is longer,
 * the app holds the full text, the result the model reads says
 * plainly which part was not sent, and the agent reads on from the
 * exact stopping point with a marker — one extra round, only when
 * it actually needs the rest. Nothing is ever cut silently: the
 * overall safety cap in ToolRegistry stores its overflow the same
 * way instead of dropping it.
 *
 * One shared store/pager for every long-text tool (files, fetch_url,
 * web_get_text, downloads, CSV/JSON, lists, script output, ...), so
 * the wording and the continuation call are the same everywhere.
 * Continuation goes through the same tool that produced the marker
 * (the agent certainly has that tool; a separate read-more tool
 * might not be in a sub-agent's selected set).
 *
 * Markers are 128-bit random and scoped to one conversation and one
 * agent: a marker copied into another chat, or handed to another
 * agent, reads nothing. The originating run is recorded, but the
 * same agent in the same conversation may read on in a later turn —
 * that is the same reader the content was first sent to. Storage is
 * bounded (entries, total characters, one entry's size) and entries
 * expire; an unknown or expired marker fails with that exact cause,
 * never with empty or wrong content. The store is in memory only:
 * after an app restart a marker is unknown and the agent re-reads
 * the source, which the error says.
 *
 * The tool-result panel shows exactly the text the model read; the
 * held, unread part lives only here and is never mixed into that
 * panel (Glassbox).
 */
object LongContentPolicy {
    /** Content characters per send. Headers/manifests ride on top. */
    const val PAGE_CHARS = 20_000

    /**
     * Last-resort cap on one whole tool result (script output and
     * its snapshot each have their own 20,000 budget, so a result
     * may legitimately approach twice the page size). Overflow is
     * stored behind a marker, never dropped.
     */
    const val RESULT_SAFETY_CHARS = 45_000

    const val MAX_ENTRIES = 64
    const val MAX_TOTAL_CHARS = 8_000_000
    const val MAX_ENTRY_CHARS = 2_000_000
    const val TTL_MS = 24L * 60 * 60 * 1000
}

/** Item offset for list/search pagination; negative is a specific error, never silently 0. */
internal fun itemOffset(args: kotlinx.serialization.json.JsonObject, name: String = "offset"): Int {
    val value = args.int(name) ?: 0
    if (value < 0) throw ToolException(
        "Parameter '$name' cannot be negative (got $value); it is how many items to skip.",
    )
    return value
}

/** Who may read a marker back: one conversation, one agent. */
data class LongContentScope(
    val conversationId: String,
    val agentId: String,
    /** Run that produced the marker (recorded, not a read gate). */
    val runKey: String? = null,
)

/** How the agent reads on: the same tool, plus its fixed arguments. */
data class ContinuationCall(
    val toolName: String,
    /** Fixed JSON fragment, e.g. `"action":"read",` — or empty. */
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
        /** Stored text; may be a prefix when [totalChars] is larger. */
        val text: String,
        /** Full length of the source content, stored or not. */
        val totalChars: Int,
        /** Why the tail is not held, when [text] is only a prefix. */
        val notHeldNote: String?,
        val continuation: ContinuationCall,
        var lastAccessMs: Long,
        /** Untrusted kind of the held text; read-on pages re-wrap. */
        val untrusted: UntrustedKind? = null,
    )

    sealed interface Lookup {
        data class Found(val entry: Entry) : Lookup
        /** No such marker (never existed, or the app restarted). */
        data object Unknown : Lookup
        /** Existed for this scope, but expired or was evicted. */
        data object Expired : Lookup
        /** Exists, but for another conversation or agent. */
        data object WrongScope : Lookup
    }

    private val entries = LinkedHashMap<String, Entry>()
    // Bounded memory of dead markers, so "expired" can be told apart
    // from "unknown" with the specific cause.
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
        // this.: the totalChars parameter shadows the store counter.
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
        // Refresh LRU order.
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

    /** Evict least-recently-used entries until the bounds hold. */
    private fun evictOverflow(keep: String) {
        val now = nowMs()
        // Expired entries go first.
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

/**
 * The pager every long-text tool shares. [page] sends the first
 * [LongContentPolicy.PAGE_CHARS] content characters (or fewer when
 * the caller asks for a smaller page) and holds the rest;
 * [continuePage] serves the exact next slice for a marker.
 */
object LongContent {
    val store = LongContentStore()

    /** Scope of the running tool call; null outside a conversation. */
    suspend fun currentScope(): LongContentScope? {
        val conversationId = currentConversationId() ?: return null
        return LongContentScope(
            conversationId = conversationId,
            agentId = currentCallerAgentId() ?: "main",
            runKey = currentRunKey() ?: currentTurnId()?.let { "main:$it" },
        )
    }

    /**
     * First send of [text]. Fits in one page: returned as-is (the
     * caller's probe header already states the totals). Longer: a
     * partial header, the exact first slice, and a footer naming
     * the marker call that reads on from the stopping point.
     * [pageChars] lets a caller honour a smaller requested page
     * (fetch_url max_chars); it never exceeds the policy page.
     */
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
            // Everything held fits in this send, so no marker is
            // needed. But when the source had more that was never
            // held (totalChars beyond the held text), that must
            // still be said, never silent.
            val note = notHeldNote ?: if (totalChars > text.length) {
                "Only the first ${text.length} of $totalChars characters " +
                    "were held and shown; the remainder was not held."
            } else null
            val body = if (untrusted != null) UntrustedContent.wrap(untrusted, text) else text
            return if (note == null) body else body + "\n[" + note + "]"
        }
        val end = sliceEnd(text, 0, size)
        if (scope == null) {
            // No conversation to scope a marker to: say so plainly
            // instead of holding content nobody may read back.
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

    /**
     * Read on from [offset] (0-based character offset, exactly where
     * the previous send stopped). Throws [ToolException] with the
     * specific cause for an unknown, expired or foreign marker, and
     * for an offset outside the held content.
     */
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

    /**
     * Marker continuation for a tool whose own run handles it:
     * returns the next page when the call carries a marker, null
     * when it does not (the tool then runs normally).
     */
    suspend fun markerPage(args: kotlinx.serialization.json.JsonObject): String? {
        val marker = args.str("marker")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return continuePage(marker, args.int("offset") ?: 0)
    }

    /** Store [text] without sending any of it (snapshot long blocks, batch excerpts). */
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

    /** End of a slice, never splitting a surrogate pair. */
    internal fun sliceEnd(text: String, start: Int, size: Int): Int {
        var end = minOf(text.length, start + size)
        if (end > start && end < text.length && text[end - 1].isHighSurrogate()) end--
        return end
    }
}
