package com.example.byokchat.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Long content (audit item 4, 23/12/2026): about 20,000 characters
 * per send, the app holds the rest behind a scoped marker, and the
 * agent reads on from the exact stopping point. Nothing is cut
 * silently.
 */
class LongContentTest {

    private val scope = LongContentScope("chat-1", "main", "run-1")
    private val call = ContinuationCall("fetch_url")

    private fun markerOf(text: String): String =
        Regex(""""marker":"(lc_[0-9a-f]{32})"""").find(text)!!.groupValues[1]

    // ---------- Pager boundaries ----------

    @Test
    fun exactlyOnePageFitsWithoutPartialHeader() {
        val text = "a".repeat(LongContentPolicy.PAGE_CHARS)
        val out = LongContent.pageWithScope(scope, "page", text, call, store = LongContentStore())
        assertEquals(text, out)
    }

    @Test
    fun oneCharOverPagesWithExactOffset() {
        val store = LongContentStore()
        val text = "a".repeat(LongContentPolicy.PAGE_CHARS) + "Z"
        val first = LongContent.pageWithScope(scope, "page", text, call, store = store)
        assertTrue(first.contains("characters 1–20000 of 20001 shown; 1 not shown yet"))
        assertTrue(first.contains(""""offset":20000"""))
        val rest = LongContent.continuePageWithScope(scope, markerOf(first), 20_000, store)
        assertTrue(rest.contains("characters 20001–20001 of 20001"))
        assertTrue(rest.contains("\nZ\n"))
        assertTrue(rest.contains("nothing remains"))
        assertTrue(rest.contains("stored copy"))
    }

    @Test
    fun smallerRequestedPageIsHonoured() {
        val store = LongContentStore()
        val first = LongContent.pageWithScope(
            scope, "page", "x".repeat(1_500), call, pageChars = 500, store = store,
        )
        assertTrue(first.contains("characters 1–500 of 1500"))
        assertTrue(first.contains(""""offset":500"""))
    }

    @Test
    fun surrogatePairIsNeverSplit() {
        val store = LongContentStore()
        // Emoji (a surrogate pair) straddles the page boundary.
        val text = "a".repeat(LongContentPolicy.PAGE_CHARS - 1) + "😀" + "b"
        val first = LongContent.pageWithScope(scope, "page", text, call, store = store)
        assertTrue(first.contains(""""offset":19999"""))
        val rest = LongContent.continuePageWithScope(scope, markerOf(first), 19_999, store)
        assertTrue(rest.contains("😀b"))
    }

    @Test
    fun noScopeSaysSoAndIssuesNoMarker() {
        val out = LongContent.pageWithScope(
            null, "page", "a".repeat(30_000), call, store = LongContentStore(),
        )
        assertTrue(out.contains("could not hold the rest"))
        assertTrue(out.contains("no conversation scope"))
        assertFalse(out.contains("lc_"))
    }

    @Test
    fun notHeldTailIsStatedEvenWhenHeldTextFits() {
        val out = LongContent.pageWithScope(
            scope, "page", "short", call,
            totalChars = 900_000,
            notHeldNote = "The rest was not held.",
            store = LongContentStore(),
        )
        assertTrue(out.startsWith("short"))
        assertTrue(out.contains("The rest was not held."))
    }

    // ---------- Marker scope, expiry, errors ----------

    @Test
    fun sameAgentSameChatReadsOnInALaterRun() {
        val store = LongContentStore()
        val first = LongContent.pageWithScope(
            scope, "page", "a".repeat(25_000), call, store = store,
        )
        val laterRun = LongContentScope("chat-1", "main", "run-99")
        val rest = LongContent.continuePageWithScope(laterRun, markerOf(first), 20_000, store)
        assertTrue(rest.contains("characters 20001–25000 of 25000"))
    }

    @Test
    fun anotherChatOrAgentReadsNothing() {
        val store = LongContentStore()
        val first = LongContent.pageWithScope(
            scope, "page", "a".repeat(25_000), call, store = store,
        )
        val marker = markerOf(first)
        for (foreign in listOf(
            LongContentScope("chat-2", "main"),
            LongContentScope("chat-1", "bob"),
        )) {
            try {
                LongContent.continuePageWithScope(foreign, marker, 20_000, store)
                fail("foreign scope must not read the marker")
            } catch (e: ToolException) {
                assertTrue(e.message!!.contains("different conversation or agent"))
            }
        }
    }

    @Test
    fun unknownMarkerFailsWithThatCause() {
        try {
            LongContent.continuePageWithScope(scope, "lc_" + "0".repeat(32), 0, LongContentStore())
            fail("unknown marker must fail")
        } catch (e: ToolException) {
            assertTrue(e.message!!.contains("Unknown marker"))
            assertTrue(e.message!!.contains("Re-read the source"))
        }
    }

    @Test
    fun expiredMarkerFailsWithThatCause() {
        var now = 1_000L
        val store = LongContentStore(nowMs = { now }, ttlMs = 1_000)
        val first = LongContent.pageWithScope(
            scope, "page", "a".repeat(25_000), call, store = store,
        )
        now += 2_000
        try {
            LongContent.continuePageWithScope(scope, markerOf(first), 20_000, store)
            fail("expired marker must fail")
        } catch (e: ToolException) {
            assertTrue(e.message!!.contains("has expired"))
        }
    }

    @Test
    fun evictionBoundsStorageAndReportsExpired() {
        val store = LongContentStore(maxEntries = 2)
        val markers = (1..3).map { i ->
            store.put(scope, "item $i", "x".repeat(10), continuation = call).marker
        }
        assertEquals(32 + 3, markers.first().length) // lc_ + 128-bit hex
        try {
            LongContent.continuePageWithScope(scope, markers.first(), 0, store)
            fail("evicted marker must fail")
        } catch (e: ToolException) {
            assertTrue(e.message!!.contains("has expired"))
        }
        // The newest still reads.
        assertTrue(
            LongContent.continuePageWithScope(scope, markers.last(), 0, store)
                .contains("item 3"),
        )
    }

    @Test
    fun totalCharsBoundEvictsOldestByStoredLength() {
        // The store counter must grow on put (the put parameter of
        // the same name must not swallow it), and it counts stored
        // characters, not the source totalChars a caller reports.
        val store = LongContentStore(maxTotalChars = 25)
        val markers = (1..3).map { i ->
            store.put(
                scope, "item $i", "x".repeat(10),
                totalChars = 1_000_000, continuation = call,
            ).marker
        }
        try {
            LongContent.continuePageWithScope(scope, markers.first(), 0, store)
            fail("entry evicted by the total-chars bound must fail")
        } catch (e: ToolException) {
            assertTrue(e.message!!.contains("has expired"))
        }
        assertTrue(
            LongContent.continuePageWithScope(scope, markers[1], 0, store)
                .contains("item 2"),
        )
        assertTrue(
            LongContent.continuePageWithScope(scope, markers.last(), 0, store)
                .contains("item 3"),
        )
    }

    @Test
    fun offsetBeyondHeldContentFailsWithThatCause() {
        val store = LongContentStore()
        val first = LongContent.pageWithScope(
            scope, "page", "a".repeat(25_000), call, store = store,
        )
        try {
            LongContent.continuePageWithScope(scope, markerOf(first), 99_999, store)
            fail("offset beyond the held content must fail")
        } catch (e: ToolException) {
            assertTrue(e.message!!.contains("beyond the held content"))
        }
    }

    // ---------- read_many allocation ----------

    @Test
    fun readManySharesBudgetSoSmallFilesComplete() {
        // One huge file must not crowd out the small ones.
        assertEquals(
            listOf(100, 19_900),
            TextTools.allocateReadMany(listOf(100, 100_000), 20_000),
        )
        assertEquals(
            listOf(10_000, 10_000),
            TextTools.allocateReadMany(listOf(50_000, 50_000), 20_000),
        )
        assertEquals(
            listOf(5, 5, 5),
            TextTools.allocateReadMany(listOf(5, 5, 5), 20_000),
        )
        assertEquals(
            listOf(0, 0),
            TextTools.allocateReadMany(listOf(0, 0), 20_000),
        )
        // Budget smaller than the file count: the rest are simply
        // not delivered (the manifest says so), never dropped.
        assertEquals(
            listOf(1, 1, 0),
            TextTools.allocateReadMany(listOf(10, 10, 10), 2),
        )
    }

    // ---------- Snapshot long elements ----------

    private fun refEntry(ref: Int, el: DistilledElement) = RefEntry(ref, el)

    @Test
    fun snapshotLongTextBlockIsExcerptPlusHeldBlock() {
        val full = "word ".repeat(2_000).trim() // 9,999 chars
        val entries = listOf(
            refEntry(
                1,
                DistilledElement(
                    selector = "p", role = "text", label = full.take(200), type = "text",
                    fullText = full, fullTextLength = full.length, labelLength = full.length,
                ),
            ),
            refEntry(
                2,
                DistilledElement(selector = "button", role = "button", label = "Next", type = "button"),
            ),
        )
        val (text, blocks) = SnapshotBuilder.buildWithBlocks(
            "https://example.com", "Story", entries,
        )
        assertTrue(text.contains("text cut for length: ${full.length} characters in full"))
        // The long block does not crowd out the following element.
        assertTrue(text.contains("- button \"Next\" [ref=2]"))
        assertEquals(1, blocks.size)
        assertEquals(full, blocks.single().text)
        assertTrue(text.contains(blocks.single().placeholder))
    }

    @Test
    fun snapshotLongRefElementPointsToFullReadAndHeldCopy() {
        val full = "label ".repeat(500).trim()
        val entries = listOf(
            refEntry(
                7,
                DistilledElement(
                    selector = "a", role = "link", label = full.take(200), type = "a",
                    fullText = full, fullTextLength = full.length, labelLength = full.length,
                ),
            ),
        )
        val (text, blocks) = SnapshotBuilder.buildWithBlocks(
            "https://example.com", "Page", entries,
        )
        assertTrue(text.contains("label cut for length: ${full.length} characters in full"))
        assertTrue(text.contains("web_get_text ref=7"))
        assertEquals(full, blocks.single().text)
    }

    @Test
    fun snapshotBudgetCountsOmittedElements() {
        val entries = (1..2_000).map { i ->
            refEntry(
                i,
                DistilledElement(
                    selector = "e$i", role = "text",
                    label = "Some visible text line number $i ".repeat(5), type = "text",
                ),
            )
        }
        val text = SnapshotBuilder.build("https://example.com", "Big", entries)
        assertTrue(text.length <= SnapshotBuilder.SNAPSHOT_MAX_CHARS)
        assertEquals(20_000, SnapshotBuilder.SNAPSHOT_MAX_CHARS)
        assertTrue(text.contains("more element(s) in view not shown"))
        assertTrue(text.contains("web_get_text"))
    }

    @Test
    fun snapshotLockedFieldNeverCarriesFullText() {
        val entries = listOf(
            refEntry(
                1,
                DistilledElement(
                    selector = "p", role = "textbox", label = "Password", type = "password",
                    isPassword = true, isLocked = true, sensitiveKind = "password",
                    valuePresent = true,
                ),
            ),
        )
        val (text, blocks) = SnapshotBuilder.buildWithBlocks(
            "https://example.com", "Login", entries,
        )
        assertTrue(text.contains("[locked]"))
        assertTrue(blocks.isEmpty())
        // The distiller must not use a locked value as label/full text.
        assertTrue(WebDomDistiller.DISTILLER_JS.contains("!sens"))
        assertTrue(WebDomDistiller.DISTILLER_JS.contains("sens ? null : longText"))
    }

    // ---------- Schema promises ----------

    @Test
    fun fetchUrlSchemaPromisesOnlyWhatIsDelivered() {
        val fetch = DailyTools.build().first { it.uid == "web.fetch" }
        val schemaText = fetch.schema.toString()
        assertTrue(schemaText.contains("20000"))
        assertFalse(schemaText.contains("40000"))
        assertFalse(fetch.defaultDescription.contains("40000"))
        assertTrue(fetch.defaultDescription.contains("20,000"))
        assertTrue(schemaText.contains("marker"))
    }

    @Test
    fun listAndDataToolsOfferPagination() {
        val fs = FsTools.build().associateBy { it.uid }
        for (uid in listOf("fs.list", "fs.tree", "fs.find", "fs.grep")) {
            val schemaText = fs.getValue(uid).schema.toString()
            assertTrue(uid, schemaText.contains("offset"))
            assertTrue(uid, schemaText.contains("marker"))
        }
        val data = DataTools.build()
        val csv = data.first { it.defaultName == "csv_analyze" }
        assertTrue(csv.schema.toString().contains("marker"))
        assertTrue(csv.defaultDescription.contains("20,000"))
        val json = data.first { it.defaultName == "json_read" }
        assertTrue(json.schema.toString().contains("marker"))
    }
}
