package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(null, kept[1].stateBase64)
        assertEquals(0, kept[1].scrollY)
    }

    @Test
    fun `persistableTabs of only incognito is empty`() {
        assertTrue(BrowserStore.persistableTabs(listOf(tab("x", TabMode.INCOGNITO))).isEmpty())
        assertTrue(BrowserStore.persistableTabs(emptyList()).isEmpty())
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

    @Test
    fun `normalizeHost lowercases, trims, and drops the trailing dot but keeps www`() {
        assertEquals("www.example.com", BrowserStore.normalizeHost("  WWW.Example.COM. "))
        assertEquals("example.com", BrowserStore.normalizeHost("example.com"))
        assertEquals("", BrowserStore.normalizeHost("  "))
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
        val incognito = result.first { it.profile == "incognito" }
        assertEquals(false, incognito.allowed)
    }
}
