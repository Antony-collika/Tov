package com.example.byokchat.browser

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure Group A policy: discard selection (LRU, protection),
 * saved-state bounding/fallback, blob chunking, and download
 * cookie-profile selection. The real WebView save/restore and
 * profile cookie managers are device behaviour, not unit-tested.
 */
class TabDiscardTest {

    private fun candidate(
        id: String,
        lastUsedAt: Long,
        live: Boolean = true,
        reason: TabProtectReason? = null,
    ) = TabDiscardCandidate(id, lastUsedAt, live, reason)

    @Test
    fun `nothing is discarded at or under the live limit`() {
        val tabs = (1..6).map { candidate("t$it", it.toLong()) }
        assertTrue(TabDiscardPolicy.selectToDiscard(tabs).isEmpty())
        assertTrue(TabDiscardPolicy.selectToDiscard(emptyList()).isEmpty())
    }

    @Test
    fun `least recently used inactive tabs are discarded first`() {
        val tabs = (1..9).map { candidate("t$it", it.toLong()) }
        assertEquals(
            listOf("t1", "t2", "t3"),
            TabDiscardPolicy.selectToDiscard(tabs),
        )
    }

    @Test
    fun `protected tabs are never discarded, limit stays soft`() {
        val tabs = listOf(
            candidate("viewed", 1, reason = TabProtectReason.VIEWED),
            candidate("agent", 2, reason = TabProtectReason.AGENT_TASK),
            candidate("media", 3, reason = TabProtectReason.MEDIA_PLAYING),
            candidate("recording", 4, reason = TabProtectReason.RECORDING),
            candidate("ask", 5, reason = TabProtectReason.PENDING_ASK),
            candidate("download", 6, reason = TabProtectReason.TRANSFER),
            candidate("virtual", 7, reason = TabProtectReason.VIRTUAL_SCREEN),
            candidate("old", 8),
        )
        // 8 live, limit 6, but only one tab may go.
        assertEquals(listOf("old"), TabDiscardPolicy.selectToDiscard(tabs))
    }

    @Test
    fun `tabs without a live webview do not count or get chosen`() {
        val tabs = (1..6).map { candidate("t$it", it.toLong()) } +
            candidate("discarded", 0, live = false) +
            candidate("never-loaded", 0, live = false)
        assertTrue(TabDiscardPolicy.selectToDiscard(tabs).isEmpty())
    }

    @Test
    fun `state bytes are accepted only when bounded`() {
        assertNull(TabStateBounds.acceptStateBytes(null))
        assertNull(TabStateBounds.acceptStateBytes(ByteArray(0)))
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            TabStateBounds.acceptStateBytes(byteArrayOf(1, 2, 3)),
        )
        assertNull(
            TabStateBounds.acceptStateBytes(
                ByteArray(TabStateBounds.MAX_STATE_BYTES + 1),
            ),
        )
    }

    @Test
    fun `plain save is only attempted for short histories`() {
        assertTrue(TabStateBounds.shouldAttemptPlainSave(1))
        assertTrue(
            TabStateBounds.shouldAttemptPlainSave(
                TabStateBounds.MAX_PLAIN_SAVE_HISTORY_ENTRIES,
            ),
        )
        assertEquals(false, TabStateBounds.shouldAttemptPlainSave(0))
        assertEquals(
            false,
            TabStateBounds.shouldAttemptPlainSave(
                TabStateBounds.MAX_PLAIN_SAVE_HISTORY_ENTRIES + 1,
            ),
        )
    }

    @Test
    fun `restore plan falls back to the url without usable state`() {
        assertEquals(
            TabStateBounds.RestorePlan.LOAD_URL_NO_STATE,
            TabStateBounds.restorePlan(null),
        )
        assertEquals(
            TabStateBounds.RestorePlan.LOAD_URL_NO_STATE,
            TabStateBounds.restorePlan(ByteArray(0)),
        )
        assertEquals(
            TabStateBounds.RestorePlan.LOAD_URL_STATE_TOO_LARGE,
            TabStateBounds.restorePlan(
                ByteArray(TabStateBounds.MAX_STATE_BYTES + 1),
            ),
        )
        assertEquals(
            TabStateBounds.RestorePlan.RESTORE_STATE,
            TabStateBounds.restorePlan(byteArrayOf(9)),
        )
    }

    @Test
    fun `stored state round trips and corrupt text is dropped`() {
        val bytes = byteArrayOf(0, 1, 2, 127, -1)
        val encoded = TabStateBounds.encodeStateBytes(bytes)
        assertArrayEquals(bytes, TabStateBounds.decodeStateBytes(encoded))
        assertNull(TabStateBounds.decodeStateBytes(null))
        assertNull(TabStateBounds.decodeStateBytes(""))
        assertNull(TabStateBounds.decodeStateBytes("not!base64!"))
        assertNull(
            TabStateBounds.decodeStateBytes(
                "A".repeat(TabStateBounds.MAX_STATE_BYTES * 2),
            ),
        )
        assertNull(
            TabStateBounds.encodeStateBytes(
                ByteArray(TabStateBounds.MAX_STATE_BYTES + 1),
            ),
        )
    }

    @Test
    fun `form json is bounded`() {
        assertEquals("[]", TabStateBounds.boundFormJson("[]"))
        assertNull(TabStateBounds.boundFormJson(null))
        assertNull(TabStateBounds.boundFormJson("  "))
        assertNull(
            TabStateBounds.boundFormJson(
                "x".repeat(TabStateBounds.MAX_FORM_JSON_CHARS + 1),
            ),
        )
    }

    @Test
    fun `blob chunks cover the file exactly`() {
        assertEquals(0L, BlobDownloadChunks.chunkCount(0))
        assertEquals(1L, BlobDownloadChunks.chunkCount(1))
        assertEquals(
            3L,
            BlobDownloadChunks.chunkCount(
                BlobDownloadChunks.CHUNK_BYTES * 2L + 1L,
            ),
        )
        val size = BlobDownloadChunks.CHUNK_BYTES * 2L + 5L
        var offset = 0L
        var chunks = 0
        while (true) {
            val range = BlobDownloadChunks.chunkRange(offset, size) ?: break
            assertEquals(offset, range.first)
            assertTrue(range.second - range.first <= BlobDownloadChunks.CHUNK_BYTES)
            offset = range.second
            chunks++
        }
        assertEquals(size, offset)
        assertEquals(3, chunks)
        assertNull(BlobDownloadChunks.chunkRange(size, size))
        assertNull(BlobDownloadChunks.chunkRange(-1, size))
        assertTrue(BlobDownloadChunks.isComplete(size, size))
        assertEquals(false, BlobDownloadChunks.isComplete(size - 1, size))
    }

    @Test
    fun `blob chunk decoding is size checked`() {
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            BlobDownloadChunks.decodeChunk("AQID"),
        )
        assertArrayEquals(ByteArray(0), BlobDownloadChunks.decodeChunk(""))
        assertNull(BlobDownloadChunks.decodeChunk("not!base64!"))
        val tooBig = java.util.Base64.getEncoder().encodeToString(
            ByteArray(BlobDownloadChunks.CHUNK_BYTES + 1),
        )
        assertNull(BlobDownloadChunks.decodeChunk(tooBig))
    }

    @Test
    fun `download cookies follow the tab profile`() {
        assertEquals(
            DownloadCookieProfile.INCOGNITO,
            DownloadCookiePolicy.profileFor(TabMode.INCOGNITO),
        )
        assertEquals(
            DownloadCookieProfile.NORMAL,
            DownloadCookiePolicy.profileFor(TabMode.USER),
        )
        assertEquals(
            DownloadCookieProfile.NORMAL,
            DownloadCookiePolicy.profileFor(TabMode.AI_COLLAB),
        )
        // Retry from the list: no tab, and incognito records
        // keep no URL, so this is always the normal profile.
        assertEquals(
            DownloadCookieProfile.NORMAL,
            DownloadCookiePolicy.profileFor(null),
        )
    }

    @Test
    fun `form values apply only on the exact saved URL and clear after restore`() {
        val state = SavedTabState(
            stateBytes = byteArrayOf(1), scrollX = 3, scrollY = 4,
            formJson = "[{\"s\":\"#q\",\"v\":\"x\"}]",
            url = "https://example.com/form?a=1#top",
        )
        assertTrue(state.formAppliesTo("https://example.com/form?a=1"))
        assertTrue(state.formAppliesTo("https://example.com/form?a=1#other"))
        assertFalse(state.formAppliesTo("https://example.com/form?a=2"))
        assertFalse(state.formAppliesTo("https://example.com/other?a=1"))
        assertFalse(state.formAppliesTo("https://other.example/form?a=1"))
        val cleared = state.withoutForm()
        assertNull(cleared.formJson)
        assertEquals(3, cleared.scrollX)
        assertEquals(state.url, cleared.url)
        assertFalse(cleared.formAppliesTo(state.url))
    }
}
