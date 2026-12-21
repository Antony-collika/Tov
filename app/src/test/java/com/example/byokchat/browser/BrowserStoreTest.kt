package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BrowserStore pure-logic tests. The store itself needs Android
 * (SharedPreferences) and org.json, which is stubbed in JVM unit tests
 * (no org.json test dependency in this project), so JSON round-trips are
 * not covered here. The list transforms behind the store are factored
 * into pure companion functions and tested directly.
 */
class BrowserStoreTest {

    private fun tab(id: String, mode: TabMode) = PersistedTab(
        id = id,
        url = "https://example.com/$id",
        title = id,
        mode = mode,
        order = 0,
        lastUsedAt = 0L,
    )

    private fun historyEntry(url: String, title: String = "", visitedAt: Long = 0L) =
        HistoryEntry(url = url, title = title, visitedAt = visitedAt)

    // ------------------------------------------------------------ tabs

    @Test
    fun `persistableTabs drops incognito and keeps user and ai tabs`() {
        val tabs = listOf(
            tab("a", TabMode.USER),
            tab("b", TabMode.INCOGNITO),
            tab("c", TabMode.AI_COLLAB),
            tab("d", TabMode.INCOGNITO),
        )
        assertEquals(listOf("a", "c"), BrowserStore.persistableTabs(tabs).map { it.id })
    }

    @Test
    fun `persistableTabs never keeps incognito or oversized saved state`() {
        val state = TabStateBounds.encodeStateBytes(byteArrayOf(1, 2, 3))
        val tabs = listOf(
            tab("a", TabMode.USER).copy(stateBase64 = state, scrollY = 42),
            tab("b", TabMode.INCOGNITO).copy(stateBase64 = state, scrollY = 42),
            tab("c", TabMode.USER).copy(
                stateBase64 = "A".repeat(TabStateBounds.MAX_STATE_BYTES * 2),
                scrollY = 42,
            ),
        )
        val kept = BrowserStore.persistableTabs(tabs)
        assertEquals(listOf("a", "c"), kept.map { it.id })
        assertEquals(state, kept[0].stateBase64)
        assertEquals(42, kept[0].scrollY)
        // Oversized state is stripped, tab itself kept.
        assertEquals(null, kept[1].stateBase64)
        assertEquals(0, kept[1].scrollY)
    }

    @Test
    fun `persistableTabs of only incognito is empty`() {
        assertTrue(BrowserStore.persistableTabs(listOf(tab("x", TabMode.INCOGNITO))).isEmpty())
        assertTrue(BrowserStore.persistableTabs(emptyList()).isEmpty())
    }

    // ---------------------------------------------------------- history

    @Test
    fun `mergeHistory prepends a new visit, newest first`() {
        val existing = listOf(historyEntry("https://a.example", visitedAt = 10L))
        val merged = BrowserStore.mergeHistory(existing, "https://b.example", "B", now = 20L)
        assertEquals(listOf("https://b.example", "https://a.example"), merged.map { it.url })
        assertEquals(20L, merged.first().visitedAt)
        assertEquals("B", merged.first().title)
    }

    @Test
    fun `mergeHistory dedupes a consecutive repeat of the newest url`() {
        val existing = listOf(
            historyEntry("https://a.example", title = "Old title", visitedAt = 10L),
            historyEntry("https://b.example", visitedAt = 5L),
        )
        val merged = BrowserStore.mergeHistory(existing, "https://a.example", "New title", now = 30L)
        assertEquals(2, merged.size)
        assertEquals("New title", merged.first().title)
        assertEquals(30L, merged.first().visitedAt)
        assertEquals("https://b.example", merged[1].url)
    }

    @Test
    fun `mergeHistory keeps the old title when the repeat has a blank title`() {
        val existing = listOf(historyEntry("https://a.example", title = "Kept", visitedAt = 10L))
        val merged = BrowserStore.mergeHistory(existing, "https://a.example", "", now = 30L)
        assertEquals(1, merged.size)
        assertEquals("Kept", merged.first().title)
        assertEquals(30L, merged.first().visitedAt)
    }

    @Test
    fun `mergeHistory does not dedupe a non-consecutive repeat`() {
        val existing = listOf(
            historyEntry("https://b.example", visitedAt = 20L),
            historyEntry("https://a.example", visitedAt = 10L),
        )
        val merged = BrowserStore.mergeHistory(existing, "https://a.example", "A again", now = 30L)
        assertEquals(
            listOf("https://a.example", "https://b.example", "https://a.example"),
            merged.map { it.url },
        )
    }

    @Test
    fun `mergeHistory caps the list and drops the oldest`() {
        val existing = (1..5).map { historyEntry("https://$it.example", visitedAt = it.toLong()) }
        val merged = BrowserStore.mergeHistory(existing, "https://new.example", "", now = 99L, cap = 3)
        assertEquals(
            listOf("https://new.example", "https://1.example", "https://2.example"),
            merged.map { it.url },
        )
    }

    @Test
    fun `filterHistory matches url and title case-insensitively, blank returns all`() {
        val entries = listOf(
            historyEntry("https://news.example/story", title = "Morning News", visitedAt = 3L),
            historyEntry("https://docs.example/guide", title = "User Guide", visitedAt = 2L),
            historyEntry("https://video.example/watch", title = "Cooking show", visitedAt = 1L),
        )
        assertEquals(entries, BrowserStore.filterHistory(entries, ""))
        assertEquals(entries, BrowserStore.filterHistory(entries, "   "))
        assertEquals(
            listOf("https://news.example/story"),
            BrowserStore.filterHistory(entries, "NEWS").map { it.url },
        )
        assertEquals(
            listOf("https://docs.example/guide"),
            BrowserStore.filterHistory(entries, "guide").map { it.url },
        )
        assertTrue(BrowserStore.filterHistory(entries, "nothing-matches-this").isEmpty())
    }

    @Test
    fun `historyAfterClear with zero clears everything`() {
        val entries = listOf(historyEntry("https://a.example", visitedAt = 10L))
        assertTrue(BrowserStore.historyAfterClear(entries, 0L).isEmpty())
        assertTrue(BrowserStore.historyAfterClear(entries, -5L).isEmpty())
    }

    @Test
    fun `historyAfterClear keeps entries older than the cutoff`() {
        val entries = listOf(
            historyEntry("https://new.example", visitedAt = 300L),
            historyEntry("https://edge.example", visitedAt = 200L),
            historyEntry("https://old.example", visitedAt = 100L),
        )
        // At-or-after the cutoff goes; strictly older stays.
        assertEquals(
            listOf("https://old.example"),
            BrowserStore.historyAfterClear(entries, 200L).map { it.url },
        )
    }

    // -------------------------------------------------------- bookmarks

    @Test
    fun `upsertBookmark prepends a new bookmark`() {
        val existing = listOf(BookmarkEntry("https://a.example", "A", createdAt = 10L))
        val result = BrowserStore.upsertBookmark(existing, "https://b.example", "B", now = 20L)
        assertEquals(listOf("https://b.example", "https://a.example"), result.map { it.url })
        assertEquals(20L, result.first().createdAt)
    }

    @Test
    fun `upsertBookmark updates title of an existing bookmark without duplicating`() {
        val existing = listOf(
            BookmarkEntry("https://b.example", "B", createdAt = 20L),
            BookmarkEntry("https://a.example", "A old", createdAt = 10L),
        )
        val result = BrowserStore.upsertBookmark(existing, "https://a.example", "A new", now = 99L)
        assertEquals(2, result.size)
        // Position and creation time are kept; only the title changes.
        assertEquals("https://b.example", result[0].url)
        assertEquals("A new", result[1].title)
        assertEquals(10L, result[1].createdAt)
    }

    @Test
    fun `upsertBookmark with blank title keeps the existing title`() {
        val existing = listOf(BookmarkEntry("https://a.example", "Kept", createdAt = 10L))
        val result = BrowserStore.upsertBookmark(existing, "https://a.example", "", now = 99L)
        assertEquals(listOf(existing.first()), result)
    }

    // -------------------------------------------------------- downloads

    private fun download(id: String, status: DownloadStatus, downloaded: Long = 0L) =
        DownloadEntry(
            id = id,
            url = "https://files.example/$id",
            fileName = "$id.bin",
            status = status,
            path = "/downloads/$id.bin",
            createdAt = 0L,
            totalBytes = 100L,
            downloadedBytes = downloaded,
        )

    @Test
    fun `upsertDownloadEntry prepends a new download`() {
        val existing = listOf(download("a", DownloadStatus.DONE, downloaded = 100L))
        val result = BrowserStore.upsertDownloadEntry(existing, download("b", DownloadStatus.RUNNING))
        assertEquals(listOf("b", "a"), result.map { it.id })
    }

    @Test
    fun `upsertDownloadEntry replaces by id in place`() {
        val existing = listOf(
            download("b", DownloadStatus.RUNNING, downloaded = 10L),
            download("a", DownloadStatus.DONE, downloaded = 100L),
        )
        val result = BrowserStore.upsertDownloadEntry(
            existing,
            download("b", DownloadStatus.DONE, downloaded = 100L),
        )
        assertEquals(listOf("b", "a"), result.map { it.id })
        assertEquals(DownloadStatus.DONE, result.first().status)
        assertEquals(100L, result.first().downloadedBytes)
    }

    @Test
    fun `clear finished keeps only running downloads`() {
        val existing = listOf(
            download("run", DownloadStatus.RUNNING, downloaded = 10L),
            download("done", DownloadStatus.DONE, downloaded = 100L),
            download("bad", DownloadStatus.FAILED),
            download("stop", DownloadStatus.CANCELLED, downloaded = 40L),
        )
        val result = BrowserStore.downloadsAfterClearFinished(existing)
        assertEquals(listOf("run"), result.map { it.id })
        assertEquals(
            emptyList<String>(),
            BrowserStore.downloadsAfterClearFinished(existing.drop(1)).map { it.id },
        )
    }

    // ------------------------------------------------------ permissions

    @Test
    fun `normalizeHost lowercases, trims, and drops the trailing dot but keeps www`() {
        assertEquals("www.example.com", BrowserStore.normalizeHost("  WWW.Example.COM. "))
        assertEquals("example.com", BrowserStore.normalizeHost("example.com"))
        assertEquals("", BrowserStore.normalizeHost("  "))
    }

    @Test
    fun `clearing one host permissions keeps other sites`() {
        // B04: clearSiteData used to wipe every site's permissions.
        val existing = listOf(
            SitePermissionEntry("example.com", SitePermissionKind.CAMERA, true, "normal"),
            SitePermissionEntry("www.example.com", SitePermissionKind.LOCATION, true, "normal"),
            SitePermissionEntry("other.com", SitePermissionKind.CAMERA, true, "normal"),
            SitePermissionEntry("sub.example.com", SitePermissionKind.CAMERA, true, "normal"),
        )
        val left = BrowserStore.permissionsAfterHostClear(
            existing, HostFamily.variants("example.com"),
        )
        assertEquals(listOf("other.com", "sub.example.com"), left.map { it.host })
    }

    @Test
    fun `normalizeProfile lowercases and defaults blank to normal`() {
        assertEquals("incognito", BrowserStore.normalizeProfile(" Incognito "))
        assertEquals("normal", BrowserStore.normalizeProfile(""))
    }

    @Test
    fun `upsertPermission replaces the same host kind and profile`() {
        val existing = listOf(
            SitePermissionEntry("example.com", SitePermissionKind.CAMERA, allowed = true, profile = "normal"),
        )
        val result = BrowserStore.upsertPermission(
            existing,
            SitePermissionEntry("EXAMPLE.com.", SitePermissionKind.CAMERA, allowed = false, profile = "normal"),
        )
        assertEquals(1, result.size)
        assertEquals(false, result.first().allowed)
        assertEquals("example.com", result.first().host)
    }

    @Test
    fun `upsertPermission keeps other kinds and other profiles separate`() {
        val existing = listOf(
            SitePermissionEntry("example.com", SitePermissionKind.CAMERA, allowed = true, profile = "normal"),
            SitePermissionEntry("example.com", SitePermissionKind.CAMERA, allowed = false, profile = "incognito"),
        )
        val result = BrowserStore.upsertPermission(
            existing,
            SitePermissionEntry("example.com", SitePermissionKind.LOCATION, allowed = true, profile = "normal"),
        )
        assertEquals(3, result.size)
        // The incognito decision is untouched by a normal-profile change.
        val incognito = result.first { it.profile == "incognito" }
        assertEquals(false, incognito.allowed)
    }
}
