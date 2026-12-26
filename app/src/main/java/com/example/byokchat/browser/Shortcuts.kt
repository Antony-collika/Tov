package com.example.byokchat.browser

data class ShortcutEntry(
    val id: String,
    val name: String,
    val url: String,
    val createdAt: Long,
)

enum class ShortcutAddResult { ADDED, UPDATED_EXISTING, INVALID }
enum class ShortcutEditResult { UPDATED, MERGED_DUPLICATE, NOT_FOUND, INVALID }

object Shortcuts {

    fun normalizeUrl(raw: String): String? =
        AddressInput.forcedAddressUrl(raw.trim())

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
