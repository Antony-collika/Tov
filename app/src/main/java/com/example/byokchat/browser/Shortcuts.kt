package com.example.byokchat.browser

/**
 * User shortcuts (Duy, 24/12/2026): the grid on the new-tab
 * page and in the address editor. One shortcut per URL —
 * adding a URL that is already there updates its name in
 * place instead of creating a duplicate, and editing a
 * shortcut onto another shortcut's URL merges the two (the
 * edited one keeps its position, the other goes away).
 * Order is the list order; the user rearranges by hand.
 */

data class ShortcutEntry(
    val id: String,
    val name: String,
    val url: String,
    val createdAt: Long,
)

enum class ShortcutAddResult { ADDED, UPDATED_EXISTING, INVALID }
enum class ShortcutEditResult { UPDATED, MERGED_DUPLICATE, NOT_FOUND, INVALID }

object Shortcuts {

    /**
     * The URL a shortcut would open, or null when the input
     * cannot be a web address. A bare host gets https (http
     * for localhost/IP); search text is not a shortcut.
     */
    fun normalizeUrl(raw: String): String? =
        AddressInput.forcedAddressUrl(raw.trim())

    /** Name shown under the icon: the user's name, else the host. */
    fun displayName(name: String, url: String): String =
        name.trim().ifBlank {
            AddressInput.hostOf(url).ifBlank { url }
        }

    fun add(
        existing: List<ShortcutEntry>,
        id: String,
        name: String,
        rawUrl: String,
        now: Long,
    ): Pair<List<ShortcutEntry>, ShortcutAddResult> {
        val url = normalizeUrl(rawUrl)
            ?: return existing to ShortcutAddResult.INVALID
        val shown = displayName(name, url)
        val duplicate = existing.firstOrNull { it.url == url }
        return if (duplicate == null) {
            (existing + ShortcutEntry(id, shown, url, now)) to
                ShortcutAddResult.ADDED
        } else {
            existing.map {
                if (it.id == duplicate.id) it.copy(name = shown) else it
            } to ShortcutAddResult.UPDATED_EXISTING
        }
    }

    fun edit(
        existing: List<ShortcutEntry>,
        id: String,
        name: String,
        rawUrl: String,
    ): Pair<List<ShortcutEntry>, ShortcutEditResult> {
        val target = existing.firstOrNull { it.id == id }
            ?: return existing to ShortcutEditResult.NOT_FOUND
        val url = normalizeUrl(rawUrl)
            ?: return existing to ShortcutEditResult.INVALID
        val shown = displayName(name, url)
        val duplicate = existing.firstOrNull { it.url == url && it.id != id }
        val edited = existing.map {
            if (it.id == target.id) it.copy(name = shown, url = url) else it
        }
        return if (duplicate == null) {
            edited to ShortcutEditResult.UPDATED
        } else {
            edited.filterNot { it.id == duplicate.id } to
                ShortcutEditResult.MERGED_DUPLICATE
        }
    }

    fun remove(
        existing: List<ShortcutEntry>,
        id: String,
    ): List<ShortcutEntry> = existing.filterNot { it.id == id }

    /** Move one step earlier/later; clamped at both ends. */
    fun move(
        existing: List<ShortcutEntry>,
        id: String,
        delta: Int,
    ): List<ShortcutEntry> {
        val index = existing.indexOfFirst { it.id == id }
        if (index < 0 || delta == 0) return existing
        val target = (index + delta).coerceIn(0, existing.lastIndex)
        if (target == index) return existing
        val mutable = existing.toMutableList()
        val entry = mutable.removeAt(index)
        mutable.add(target, entry)
        return mutable
    }

    fun byUrl(
        existing: List<ShortcutEntry>,
        url: String,
    ): ShortcutEntry? {
        val normalized = normalizeUrl(url) ?: return null
        return existing.firstOrNull { it.url == normalized }
    }
}

/**
 * Saved favicons, keyed by host, newest first. A favicon is
 * captured when its site is visited in a normal tab and
 * refreshed on later visits, so shortcut and tab icons work
 * without a network fetch. Bounded: at most [CAP] hosts and
 * [MAX_BASE64_CHARS] per icon; incognito never saves one,
 * and clearing a site's data deletes its icon.
 */
data class FaviconEntry(
    val host: String,
    val pngBase64: String,
    val updatedAt: Long,
)

object FaviconCache {
    const val CAP = 100
    const val MAX_BASE64_CHARS = 45_000

    fun upsert(
        existing: List<FaviconEntry>,
        host: String,
        pngBase64: String,
        now: Long,
    ): List<FaviconEntry> {
        val h = host.trim().lowercase().trimEnd('.')
        if (h.isBlank() || pngBase64.isBlank() ||
            pngBase64.length > MAX_BASE64_CHARS
        ) {
            return existing
        }
        return (listOf(FaviconEntry(h, pngBase64, now)) +
            existing.filterNot { it.host == h }).take(CAP)
    }

    fun forUrl(existing: List<FaviconEntry>, url: String): FaviconEntry? {
        val host = AddressInput.hostOf(url)
        if (host.isBlank()) return null
        return existing.firstOrNull { it.host == host }
            ?: existing.firstOrNull {
                HostFamily.bare(it.host) == HostFamily.bare(host)
            }
    }

    fun withoutHosts(
        existing: List<FaviconEntry>,
        hosts: Collection<String>,
    ): List<FaviconEntry> {
        val bare = hosts.map { HostFamily.bare(it) }.toSet()
        return existing.filterNot { HostFamily.bare(it.host) in bare }
    }
}
