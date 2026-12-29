package com.example.byokchat.ui

import com.example.byokchat.chat.DirectOrderRecord
import com.example.byokchat.chat.encodeDirectOrderRecords
import com.example.byokchat.chat.encodeSubRunStrings
import com.example.byokchat.data.SubRunEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubConversationTest {

    private fun run(
        id: Long, turnNo: Int, startedAt: Long, finishedAt: Long,
        agent: String = "monica", agentName: String = "Monica",
        startedBy: String = "main", startedByName: String = "Main",
        brief: String = "Find cheerful morning music.",
        title: String = "Find music",
        outbox: List<String> = emptyList(),
        directOrders: List<DirectOrderRecord> = emptyList(),
        report: String = "Sub-agent Monica finished: done.\nTask: Find cheerful morning music.\nRounds: 2/10, estimated tokens: ~100/32000.\n\nFound it: Mùa xuân đầu tiên.",
    ) = SubRunEntity(
        id = id, conversationId = "conv-1", turnNo = turnNo, agent = agent, agentName = agentName,
        startedBy = startedBy, startedByName = startedByName,
        title = title, brief = brief, status = "done", rounds = 2, tokens = 100,
        toolCallsJson = "[]", messagesToMainJson = encodeSubRunStrings(outbox),
        directOrdersJson = encodeDirectOrderRecords(directOrders),
        fullReport = report, reasoning = "", startedAt = startedAt, finishedAt = finishedAt,
    )

    @Test
    fun turnsOneAndTenShareOneTimelineInOrder() {
        val items = buildSubConversation(
            runs = listOf(
                run(id = 1, turnNo = 1, startedAt = 1000, finishedAt = 2000),
                run(id = 2, turnNo = 10, startedAt = 5000, finishedAt = 6000, brief = "Find a calm song."),
            ),
        )
        assertEquals(
            listOf(
                "Find cheerful morning music." to "main",
                "Found it: Mùa xuân đầu tiên." to "monica",
                "Find a calm song." to "main",
                "Found it: Mùa xuân đầu tiên." to "monica",
            ),
            items.map { it.text to it.senderId },
        )
    }

    @Test
    fun reportHeaderAndOutboxSectionAreNotRepeated() {
        val report = "Sub-agent Monica finished: done.\n" +
            "Task: Find cheerful morning music.\n" +
            "Tools called: youtube_search\n" +
            "Rounds: 2/10, estimated tokens: ~100/32000.\n" +
            "\n" +
            "Messages from Monica to Main:\n" +
            "- Rõ ạ, em tìm ngay đây.\n" +
            "- Báo cáo: đã tìm xong.\n" +
            "\n" +
            "Found it: Mùa xuân đầu tiên."
        val items = buildSubConversation(
            runs = listOf(run(id = 1, turnNo = 1, startedAt = 1000, finishedAt = 2000, outbox = listOf("Rõ ạ, em tìm ngay đây.", "Báo cáo: đã tìm xong."), report = report)),
        )
        assertEquals(
            listOf(
                "Find cheerful morning music." to "main",
                "Rõ ạ, em tìm ngay đây." to "monica",
                "Báo cáo: đã tìm xong." to "monica",
                "Found it: Mùa xuân đầu tiên." to "monica",
            ),
            items.map { it.text to it.senderId },
        )
        assertTrue(items.none { it.text.contains("finished:") || it.text.contains("Rounds:") })
    }

    @Test
    fun multilineBriefDoesNotLeakIntoTheReport() {
        val report = "Sub-agent Monica finished: done.\n" +
            "Task: Find music.\n" +
            "Line two of the brief.\n" +
            "Rounds: 2/10, estimated tokens: ~100/32000.\n" +
            "\n" +
            "Found it."
        assertEquals("Found it.", stripReportHeader(report, "Monica"))
    }

    @Test
    fun runsBeforeTheTableExistedShowNothing() {
        val items = buildSubConversation(runs = emptyList())
        assertEquals(emptyList<Pair<String, String>>(), items.map { it.text to it.senderId })
    }

    @Test
    fun blankReportAddsNoBubble() {
        val items = buildSubConversation(
            runs = listOf(
                run(
                    id = 1, turnNo = 1, startedAt = 1000, finishedAt = 2000,
                    report = "Sub-agent Monica finished: failed.\nTask: Find music.\nRounds: 1/10, estimated tokens: ~10/32000.\n\n(no report text)",
                ),
            ),
        )
        assertEquals(listOf("Find cheerful morning music." to "main"), items.map { it.text to it.senderId })
    }

    @Test
    fun blankBriefFallsBackToTitle() {
        val items = buildSubConversation(
            runs = listOf(run(id = 1, turnNo = 1, startedAt = 1000, finishedAt = 2000, brief = "", title = "Find music")),
        )
        assertEquals("Find music", items.first().text)
        assertEquals("main", items.first().senderId)
    }

    @Test
    fun peerBriefShowsItsRealSenderNotMain() {
        val items = buildSubConversation(
            runs = listOf(
                run(
                    id = 1, turnNo = 1, startedAt = 1000, finishedAt = 2000,
                    agent = "danny", agentName = "Danny",
                    startedBy = "bob", startedByName = "Bob",
                    brief = "Make a table from the news.",
                    report = "Sub-agent Danny finished: done.\nTask: Make a table.\nRounds: 1/10, estimated tokens: ~10/32000.\n\nTable done.",
                ),
                run(
                    id = 2, turnNo = 1, startedAt = 3000, finishedAt = 4000,
                    agent = "bob", agentName = "Bob",
                    startedBy = "danny", startedByName = "Danny",
                    brief = "Message from Danny:\nTable done, here it is.",
                    report = "Sub-agent Bob finished: done.\nTask: Find news.\nRounds: 3/10, estimated tokens: ~30/32000.\n\nAll verified.",
                ),
            ),
        )
        assertEquals(
            listOf(
                "Make a table from the news." to "bob",
                "Table done." to "danny",
                "Message from Danny:\nTable done, here it is." to "danny",
                "All verified." to "bob",
            ),
            items.map { it.text to it.senderId },
        )
        assertEquals(listOf("Bob", "Danny", "Danny", "Bob"), items.map { it.senderName })
    }

    @Test
    fun mainInboxShowsOnlyMainExchangesWithRecipient() {
        val items = buildMainConversation(
            runs = listOf(
                run(
                    id = 1, turnNo = 1, startedAt = 1000, finishedAt = 2000,
                    agent = "bob", agentName = "Bob",
                    brief = "Find sports news.",
                    outbox = listOf("Found two sources."),
                    report = "Sub-agent Bob finished: done.\nTask: Find sports news.\nRounds: 2/10, estimated tokens: ~20/32000.\n\nTwo sources verified.",
                ),
                run(
                    id = 2, turnNo = 1, startedAt = 3000, finishedAt = 4000,
                    agent = "danny", agentName = "Danny",
                    startedBy = "bob", startedByName = "Bob",
                    brief = "Make a table from the news.",
                    report = "Sub-agent Danny finished: done.\nTask: Make a table.\nRounds: 1/10, estimated tokens: ~10/32000.\n\nTable done.",
                ),
                run(
                    id = 3, turnNo = 1, startedAt = 5000, finishedAt = 6000,
                    agent = "bob", agentName = "Bob",
                    startedBy = "danny", startedByName = "Danny",
                    brief = "Message from Danny:\nTable done, here it is.",
                    outbox = listOf("All checked, reporting back."),
                    report = "Sub-agent Bob finished: done.\nTask: Find news.\nRounds: 3/10, estimated tokens: ~30/32000.\n\nAll verified.",
                ),
            ),
        )
        assertTrue(items.none { it.text == "Make a table from the news." || it.text.startsWith("Message from Danny:") })
        assertEquals(
            listOf(
                Triple("Find sports news.", "main", "Bob"),
                Triple("Found two sources.", "bob", null),
                Triple("Two sources verified.", "bob", null),
                Triple("Table done.", "danny", null),
                Triple("All checked, reporting back.", "bob", null),
                Triple("All verified.", "bob", null),
            ),
            items.map { Triple(it.text, it.senderId, it.toName) },
        )
    }

    @Test
    fun runWithoutOriginReadsAsMain() {
        val row = SubRunEntity(
            id = 1, conversationId = "conv-1", turnNo = 1, agent = "monica", agentName = "Monica",
            title = "Find music", brief = "Find cheerful morning music.", status = "done", rounds = 2, tokens = 100,
            toolCallsJson = "[]", messagesToMainJson = "[]",
            fullReport = "", reasoning = "", startedAt = 1000, finishedAt = 2000,
        )
        assertEquals("main", row.startedBy)
        assertEquals("Main", row.startedByName)
    }

    @Test
    fun directUserOrdersShowInSubConversationInTimeOrder() {
        val items = buildSubConversation(
            runs = listOf(
                run(
                    id = 1, turnNo = 1, startedAt = 1000, finishedAt = 3000,
                    directOrders = listOf(
                        DirectOrderRecord(
                            at = 2000, kind = "HAND_BACK",
                            text = "skip the green button",
                            delivered = true,
                        ),
                        DirectOrderRecord(
                            at = 2500, kind = "BRIEF",
                            text = "too late", delivered = false,
                        ),
                    ),
                ),
            ),
        )
        assertEquals(
            listOf("main", "user", "user", "monica"),
            items.map { it.senderId },
        )
        assertEquals("skip the green button", items[1].text)
        assertEquals("You", items[1].senderName)
        assertTrue(items[2].text.contains("not delivered"))
    }
}
