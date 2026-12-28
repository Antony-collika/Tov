package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLibraryDbTest {

    private fun historyEntry(url: String, title: String = "", visitedAt: Long = 0L) =
        HistoryEntry(url = url, title = title, visitedAt = visitedAt)

    @Test
    fun `legacy insertion order is oldest first and keeps duplicates`() {
        val newest = historyEntry("https://a.example", visitedAt = 30L)
        val middle = historyEntry("https://b.example", visitedAt = 20L)
        val oldest = historyEntry("https://a.example", visitedAt = 30L)
        val legacy = listOf(newest, middle, oldest)
        assertEquals(
            listOf(oldest, middle, newest),
            BrowserLibraryPlan.legacyInsertionOrder(legacy),
        )
        assertEquals(
            legacy,
            BrowserLibraryPlan.legacyInsertionOrder(
                BrowserLibraryPlan.legacyInsertionOrder(legacy),
            ),
        )
        assertTrue(BrowserLibraryPlan.legacyInsertionOrder(emptyList<HistoryEntry>()).isEmpty())
    }

    @Test
    fun `history title after a consecutive repeat keeps the old title when blank`() {
        assertEquals("Kept", BrowserLibraryPlan.historyTitleAfterRepeat("", "Kept"))
        assertEquals("Kept", BrowserLibraryPlan.historyTitleAfterRepeat("   ", "Kept"))
        assertEquals("New", BrowserLibraryPlan.historyTitleAfterRepeat("New", "Kept"))
        assertEquals("", BrowserLibraryPlan.historyTitleAfterRepeat("", ""))
    }

    @Test
    fun `row ids to delete removes only rows the host policy dropped`() {
        val rows = listOf(
            3L to historyEntry("https://www.a.example/page", visitedAt = 30L),
            2L to historyEntry("https://b.example/page", visitedAt = 20L),
            1L to historyEntry("https://a.example/other", visitedAt = 10L),
        )
        val kept = SiteDataPolicy.historyAfterClearingHosts(
            rows.map { it.second },
            listOf("a.example"),
        )
        assertEquals(listOf(3L, 1L), BrowserLibraryPlan.rowIdsToDelete(rows, kept))
    }

    @Test
    fun `row ids to delete keeps one of two identical entries when one is kept`() {
        val entry = historyEntry("https://a.example/page", title = "A", visitedAt = 10L)
        val rows = listOf(2L to entry, 1L to entry)
        assertEquals(
            listOf(1L),
            BrowserLibraryPlan.rowIdsToDelete(rows, listOf(entry)),
        )
        assertEquals(
            emptyList<Long>(),
            BrowserLibraryPlan.rowIdsToDelete(rows, listOf(entry, entry)),
        )
        assertEquals(
            listOf(2L, 1L),
            BrowserLibraryPlan.rowIdsToDelete(rows, emptyList()),
        )
    }

    @Test
    fun `filterHistory still matches unicode case-insensitively`() {
        val entries = listOf(
            historyEntry("https://example.com/Đường", title = "Tiếng Việt", visitedAt = 2L),
            historyEntry("https://example.com/other", title = "Other", visitedAt = 1L),
        )
        assertEquals(
            listOf(entries.first()),
            BrowserStore.filterHistory(entries, "TIẾNG"),
        )
        assertEquals(
            listOf(entries.first()),
            BrowserStore.filterHistory(entries, "đường"),
        )
    }
}
