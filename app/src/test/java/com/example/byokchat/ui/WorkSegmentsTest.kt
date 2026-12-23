package com.example.byokchat.ui

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.chat.ToolErrorBlocker
import com.example.byokchat.data.MessageEntity
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Work grouping (28/11/2026 revision, Duy — supersedes the 19/11/2026
 * one-pill-per-speaker-per-turn rule): one segment per burst of
 * consecutive tool/reasoning rows by one speaker; a text row (any
 * sender) breaks the burst, so work renders under its own speaker's
 * Avatar + Name at the place it happened. Plain text messages never
 * become steps, and tool-result rows attach by call id.
 */
class WorkSegmentsTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    // Call ids must stay unique across rows (as in the DB), or results
    // would attach to the wrong step.
    private var nextCall = 0
    private fun calls(vararg names: String): String =
        json.encodeToString(callsSer, names.map { n -> AiToolCall("c${nextCall++}", n, "{}") })

    private fun row(
        id: String,
        turnId: String,
        seq: Long,
        role: String = "assistant",
        text: String = "",
        sender: String? = null,
        toolCallsJson: String? = null,
        reasoningText: String? = null,
        toolCallId: String? = null,
        toolIsError: Boolean = false,
        status: String = "done",
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        turnId = turnId,
        seq = seq,
        role = role,
        text = text,
        sender = sender,
        toolCallsJson = toolCallsJson,
        reasoningText = reasoningText,
        toolCallId = toolCallId,
        toolIsError = toolIsError,
        status = status,
        createdAt = seq,
    )

    private fun results(vararg toolRows: MessageEntity) =
        ToolResults(toolRows.filter { it.toolCallId != null }.associateBy { it.toolCallId!! })

    @Test fun segmentCarriesStartAndLastActivity() {
        val firstCalls = calls("web_search")
        val secondCalls = calls("web_fetch")
        val rows = listOf(
            row("a1", "t1", 100, toolCallsJson = firstCalls),
            row("r1", "t1", 150, role = "tool", toolCallId = "c0", text = "ok"),
            row("a2", "t1", 200, toolCallsJson = secondCalls),
        )
        val segments = groupWorkSegments(rows, results(rows[1]))
        assertEquals(1, segments.size)
        // Start = the first call row; last activity = the latest row or
        // result (the second call, still running, is the newest row).
        assertEquals(100, segments[0].startedAt)
        assertEquals(200, segments[0].lastActivityAt)
    }

    @Test fun mainTwoToolRoundsFormOneSegmentInOrder() {
        val rows = listOf(
            row("u1", "t1", 1, role = "user", text = "mở nhạc gì vui vui đi"),
            row("a1", "t1", 2, toolCallsJson = calls("read_note")),
            row("a2", "t1", 3, toolCallsJson = calls("delegate_to_subagent")),
            row("a3", "t1", 4, text = "Được thôi, để mình nhờ Monica…"),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(1, segments.size)
        assertEquals("a1", segments[0].anchorId)
        assertEquals(null, segments[0].sender)
        assertEquals(
            listOf("read_note", "delegate_to_subagent"),
            segments[0].toolSteps.map { it.call.name },
        )
    }

    @Test fun reasoningComesBeforeCallsOfSameRound() {
        val rows = listOf(
            row("a1", "t1", 1, toolCallsJson = calls("web_search"), reasoningText = "Tôi nên tìm tin mới nhất."),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(1, segments.size)
        assertEquals(2, segments[0].steps.size)
        assertTrue(segments[0].steps[0] is WorkStep.Reasoning)
        assertEquals("Tôi nên tìm tin mới nhất.", (segments[0].steps[0] as WorkStep.Reasoning).text)
        assertEquals("web_search", (segments[0].steps[1] as WorkStep.Tool).call.name)
    }

    @Test fun reasoningOnlyRowFormsSegment() {
        val rows = listOf(
            row("a1", "t1", 1, text = "Đây là đáp án.", reasoningText = "Tôi đã cân nhắc hai cách."),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(1, segments.size)
        assertEquals(1, segments[0].steps.size)
        assertTrue(segments[0].steps[0] is WorkStep.Reasoning)
    }

    @Test fun textRowBetweenRoundsSplitsSegment() {
        val rows = listOf(
            row("a1", "t1", 1, toolCallsJson = calls("web_search")),
            row("a2", "t1", 2, text = "Tôi tìm thấy vài tin, để tôi đọc thêm."),
            row("a3", "t1", 3, toolCallsJson = calls("web_fetch")),
        )
        val segments = groupWorkSegments(rows, results())
        // 28/11/2026 revision: a text message between two rounds splits
        // the burst — each burst renders under its own Avatar + Name,
        // at the place it happened.
        assertEquals(2, segments.size)
        assertEquals("a1", segments[0].anchorId)
        assertEquals(listOf("web_search"), segments[0].toolSteps.map { it.call.name })
        assertEquals("a3", segments[1].anchorId)
        assertEquals(listOf("web_fetch"), segments[1].toolSteps.map { it.call.name })
    }

    @Test fun interleavedSubsFormOneSegmentPerBurst() {
        // 28/11/2026 revision: two subs working in parallel in one Main
        // turn — their rounds interleave, and each burst is its own
        // segment, so each burst renders under its own Avatar + Name
        // at the place it happened instead of merging into one.
        val rows = listOf(
            row("u1", "t1", 1, role = "user", text = "xem tin bóng đá, mở nhạc du dương"),
            row("a1", "t1", 2, toolCallsJson = calls("delegate_to_subagent")),
            row("s0", "t1", 3, text = "Chào bạn, mình sẽ tìm nhạc ngay đây!", sender = "monica"),
            row("b1", "t1", 4, sender = "bob", toolCallsJson = calls("web_search")),
            row("m1", "t1", 5, sender = "monica", toolCallsJson = calls("youtube_search")),
            row("b2", "t1", 6, sender = "bob", toolCallsJson = calls("web_fetch")),
            row("m2", "t1", 7, sender = "monica", toolCallsJson = calls("youtube_media_play")),
            row("s1", "t1", 8, text = "Mình đã phát nhạc rồi nhé!", sender = "monica"),
            row("b3", "t1", 9, sender = "bob", toolCallsJson = calls("web_fetch")),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(6, segments.size)
        assertEquals(
            listOf("a1", "b1", "m1", "b2", "m2", "b3"),
            segments.map { it.anchorId },
        )
        assertEquals(
            listOf(null, "bob", "monica", "bob", "monica", "bob"),
            segments.map { it.sender },
        )
        assertEquals(
            listOf("delegate_to_subagent", "web_search", "youtube_search", "web_fetch", "youtube_media_play", "web_fetch"),
            segments.flatMap { it.toolSteps.map { step -> step.call.name } },
        )
    }

    @Test fun segmentAttachesToFollowingTextOfSameSender() {
        val rows = listOf(
            row("u1", "t1", 1, role = "user", text = "mở nhạc gì vui đi"),
            row("a1", "t1", 2, toolCallsJson = calls("delegate_to_subagent")),
            row("a2", "t1", 3, text = "Mình đã nhờ Monica bật nhạc rồi nhé!"),
            row("m1", "t1", 4, sender = "monica", toolCallsJson = calls("youtube_search")),
            row("m2", "t1", 5, sender = "monica", toolCallsJson = calls("youtube_media_play")),
        )
        val segments = groupWorkSegments(rows, results())
        val hosts = segmentHosts(segments, rows)
        // Main's burst attaches to Main's next text; Monica's burst has
        // no following text of her own, so it stays standalone.
        assertEquals("a2", hosts["a1"])
        assertEquals(null, hosts["m1"])
    }

    @Test fun segmentAttachesAcrossOtherAgentRows() {
        val rows = listOf(
            row("a1", "t1", 1, toolCallsJson = calls("delegate_to_subagent")),
            row("s0", "t1", 2, text = "Chào bạn!", sender = "monica"),
            row("a2", "t1", 3, text = "Mình đã nhờ Monica rồi nhé!"),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(1, segments.size)
        assertEquals("a2", segmentHosts(segments, rows)["a1"])
    }

    @Test fun subToolRowsGroupUnderSubSenderAndGreetingIsNotAStep() {
        val subCalls = calls("youtube_search", "youtube_media_play")
        val rows = listOf(
            row("u1", "t1", 1, role = "user", text = "mở nhạc gì vui vui đi"),
            row("a1", "t1", 2, toolCallsJson = calls("delegate_to_subagent")),
            row("s0", "t1", 3, text = "Chào bạn, mình sẽ tìm nhạc ngay đây!", sender = "monica"),
            row("st1", "t1", 4, sender = "monica", toolCallsJson = subCalls),
            row("rt1", "t1", 5, role = "tool", text = "Đang phát: Morning Coffee", toolCallId = "c0"),
            row("st2", "t1", 6, sender = "monica", toolCallsJson = calls("youtube_media_play")),
            row("s1", "t1", 7, text = "Mình đã phát nhạc rồi nhé!", sender = "monica"),
        )
        val segments = groupWorkSegments(rows, results(rows[4]))
        // Main's delegate row is its own segment; Monica's two tool rows
        // merge into one segment under her sender.
        assertEquals(2, segments.size)
        assertEquals(null, segments[0].sender)
        assertEquals("monica", segments[1].sender)
        assertEquals("st1", segments[1].anchorId)
        assertEquals(
            listOf("youtube_search", "youtube_media_play", "youtube_media_play"),
            segments[1].toolSteps.map { it.call.name },
        )
        // The first call's result attaches; the later calls have none yet.
        assertEquals("Đang phát: Morning Coffee", segments[1].toolSteps[0].result?.text)
        assertEquals(null, segments[1].toolSteps[1].result)
    }

    @Test fun toolResultRowsAreNotSteps() {
        val rows = listOf(
            row("a1", "t1", 1, toolCallsJson = calls("web_search")),
            row("r1", "t1", 2, role = "tool", text = "3 kết quả", toolCallId = "c0"),
        )
        val segments = groupWorkSegments(rows, results(rows[1]))
        assertEquals(1, segments.size)
        assertEquals(1, segments[0].steps.size)
    }

    @Test fun differentTurnsAndSendersSplit() {
        val rows = listOf(
            row("a1", "t1", 1, toolCallsJson = calls("web_search")),
            row("a2", "t2", 2, toolCallsJson = calls("web_search")),
            row("s1", "t2", 3, sender = "bob", toolCallsJson = calls("web_fetch")),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(3, segments.size)
        assertEquals(listOf("a1", "a2", "s1"), segments.map { it.anchorId })
    }

    @Test fun unparseableToolCallsAndBlankRowsAreSkipped() {
        val rows = listOf(
            row("a1", "t1", 1, toolCallsJson = "not json"),
            row("a2", "t1", 2, text = ""),
            row("a3", "t1", 3, toolCallsJson = calls("web_search")),
        )
        val segments = groupWorkSegments(rows, results())
        assertEquals(1, segments.size)
        assertEquals("a3", segments[0].anchorId)
    }

    @Test fun streamingPlaceholderIsNotAStep() {
        val rows = listOf(
            row("a1", "t1", 1, status = "streaming"),
        )
        assertEquals(emptyList<WorkSegment>(), groupWorkSegments(rows, results()))
    }

    @Test fun emptyListGivesNoSegments() {
        assertEquals(emptyList<WorkSegment>(), groupWorkSegments(emptyList(), results()))
    }

    // File cards (29/11/2026, Duy; hardened 07/12/2026): only a write
    // that really succeeded gets a card.
    @Test fun successfulWriteResultCountsForCard() {
        val ok = row("r1", "t1", 1, role = "tool", toolCallId = "c0", text = "Wrote 'weather.txt' (3 lines).")
        assertTrue(isSuccessfulWriteResult(ok))
    }

    @Test fun errorWriteResultHasNoCard() {
        val err = row("r1", "t1", 1, role = "tool", toolCallId = "c0", text = "No such file.", toolIsError = true)
        assertFalse(isSuccessfulWriteResult(err))
    }

    @Test fun missingWriteResultHasNoCard() {
        assertFalse(isSuccessfulWriteResult(null))
    }

    @Test fun interruptedWriteHasNoCard() {
        // The user stopped the turn before the tool answered: the marker
        // is not an error, but it proves no write completed.
        val stopped = row("r1", "t1", 1, role = "tool", toolCallId = "c0", text = ModelFacingText.INTERRUPTED)
        assertFalse(isSuccessfulWriteResult(stopped))
    }

    @Test fun blockedWriteRefusalHasNoCard() {
        // Bob failing the same wrong-path write over and over: the
        // blocker switches the tool off and the next call returns a
        // refusal — isError=false, but the tool never ran, so no file
        // was written.
        val blocker = ToolErrorBlocker(2)
        repeat(2) { blocker.record("txt.write", true) }
        val refusal = blocker.refusalFor("txt.write", "write_file")!!
        val refused = row("r1", "t1", 1, role = "tool", toolCallId = "c0", text = refusal)
        assertFalse(isSuccessfulWriteResult(refused))
    }
    @Test fun deniedWriteHasNoCardAndIsNotAnError() {
        // Audit item 2: denial carries isError=false (work card
        // never shows FAILED) but the write never ran, so no card.
        for (text in listOf(
            "User denied.",
            "User denied. Reason: \"Wrong folder\"",
            "System denied. Reason: \"Blocked.\"",
            "Approval timed out: no answer within 10 minutes, so this was not done. The user did not deny it.",
            ModelFacingText.DENIED_ACTION,
        )) {
            val denied = row(
                "r1", "t1", 1, role = "tool", toolCallId = "c0",
                text = text, toolIsError = false,
            )
            assertFalse(text, isSuccessfulWriteResult(denied))
        }
    }
}
