package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.Role
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.tools.ToolResultClassification
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopBehaviorTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    private fun row(
        id: String,
        seq: Long,
        role: String,
        text: String,
        turnId: String = "t1",
        status: String = "done",
        toolCalls: List<AiToolCall>? = null,
        toolCallId: String? = null,
        toolUid: String? = null,
        toolName: String? = null,
        toolIsError: Boolean = false,
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        turnId = turnId,
        turnNo = 1,
        seq = seq,
        role = role,
        text = text,
        toolCallsJson = toolCalls?.let { json.encodeToString(callsSer, it) },
        toolCallId = toolCallId,
        toolUid = toolUid,
        toolName = toolName,
        toolIsError = toolIsError,
        status = status,
        createdAt = seq,
    )

    private fun plan(rows: List<MessageEntity>, nameForUid: (String) -> String? = { null }) =
        ContextBuilder.plan(rows, budget = 100_000, nameForUid = nameForUid).messages

    @Test
    fun multipleCallsInOneRoundPairWithResultsInCallOrder() {
        val calls = listOf(
            AiToolCall("c1", "calculator", "{}", uid = "calc"),
            AiToolCall("c2", "clock", "{}", uid = "clock"),
            AiToolCall("c3", "weather", "{}", uid = "weather"),
        )
        val rows = listOf(
            row("u1", 1, "user", "làm ba việc"),
            row("a1", 2, "assistant", "", toolCalls = calls),
            row("r1", 3, "tool", "4", toolCallId = "c1", toolUid = "calc", toolName = "calculator"),
            row("r2", 4, "tool", "10:00", toolCallId = "c2", toolUid = "clock", toolName = "clock"),
            row("r3", 5, "tool", "nắng", toolCallId = "c3", toolUid = "weather", toolName = "weather"),
            row("a2", 6, "assistant", "xong cả ba"),
        )
        val msgs = plan(rows)
        assertEquals(
            listOf(Role.USER, Role.ASSISTANT, Role.TOOL, Role.TOOL, Role.TOOL, Role.ASSISTANT),
            msgs.map { it.role },
        )
        assertEquals(listOf("c1", "c2", "c3"), msgs[1].toolCalls.map { it.id })
        assertEquals(listOf("c1", "c2", "c3"), msgs.subList(2, 5).map { it.toolCallId })
        assertEquals(listOf("4", "10:00", "nắng"), msgs.subList(2, 5).map { it.text })
    }

    @Test
    fun resultsStoredOutOfCallOrderKeepStorageOrderNextToTheAssistantMessage() {
        val calls = listOf(
            AiToolCall("c1", "calculator", "{}", uid = "calc"),
            AiToolCall("c2", "clock", "{}", uid = "clock"),
        )
        val rows = listOf(
            row("u1", 1, "user", "làm hai việc"),
            row("a1", 2, "assistant", "", toolCalls = calls),
            row("r2", 3, "tool", "10:00", toolCallId = "c2", toolUid = "clock", toolName = "clock"),
            row("r1", 4, "tool", "4", toolCallId = "c1", toolUid = "calc", toolName = "calculator"),
        )
        val msgs = plan(rows)
        assertEquals(listOf("c1", "c2"), msgs[1].toolCalls.map { it.id })
        assertEquals(listOf("c2", "c1"), msgs.subList(2, 4).map { it.toolCallId })
    }

    @Test
    fun consecutiveToolRoundsKeepRoundOrder() {
        val rows = listOf(
            row("u1", 1, "user", "làm từng bước"),
            row("a1", 2, "assistant", "", toolCalls = listOf(AiToolCall("c1", "calculator", "{}", uid = "calc"))),
            row("r1", 3, "tool", "4", toolCallId = "c1", toolUid = "calc", toolName = "calculator"),
            row("a2", 4, "assistant", "", toolCalls = listOf(AiToolCall("c2", "clock", "{}", uid = "clock"))),
            row("r2", 5, "tool", "10:00", toolCallId = "c2", toolUid = "clock", toolName = "clock"),
            row("a3", 6, "assistant", "kết quả cuối"),
        )
        val msgs = plan(rows)
        assertEquals(
            listOf(Role.USER, Role.ASSISTANT, Role.TOOL, Role.ASSISTANT, Role.TOOL, Role.ASSISTANT),
            msgs.map { it.role },
        )
        assertEquals(listOf("c1"), msgs[1].toolCalls.map { it.id })
        assertEquals("c1", msgs[2].toolCallId)
        assertEquals(listOf("c2"), msgs[3].toolCalls.map { it.id })
        assertEquals("c2", msgs[4].toolCallId)
        assertEquals("kết quả cuối", msgs[5].text)
    }

    @Test
    fun callWithoutResultIsDroppedWithItsBlankAssistantMessage() {
        val rows = listOf(
            row("u1", 1, "user", "tính 2+2"),
            row("a1", 2, "assistant", "", toolCalls = listOf(AiToolCall("c1", "calculator", "{}", uid = "calc"))),
        )
        val msgs = plan(rows)
        assertEquals(listOf(Role.USER), msgs.map { it.role })
    }

    @Test
    fun assistantTextIsKeptWhenItsCallHasNoResult() {
        val rows = listOf(
            row("u1", 1, "user", "tính 2+2"),
            row(
                "a1", 2, "assistant", "để tớ tính",
                toolCalls = listOf(AiToolCall("c1", "calculator", "{}", uid = "calc")),
            ),
        )
        val msgs = plan(rows)
        assertEquals(listOf(Role.USER, Role.ASSISTANT), msgs.map { it.role })
        assertEquals("để tớ tính", msgs[1].text)
        assertTrue(msgs[1].toolCalls.isEmpty())
    }

    @Test
    fun partialResultsKeepOnlyTheAnsweredCalls() {
        val calls = listOf(
            AiToolCall("c1", "calculator", "{}", uid = "calc"),
            AiToolCall("c2", "clock", "{}", uid = "clock"),
        )
        val rows = listOf(
            row("u1", 1, "user", "làm hai việc"),
            row("a1", 2, "assistant", "", toolCalls = calls),
            row("r1", 3, "tool", "4", toolCallId = "c1", toolUid = "calc", toolName = "calculator"),
        )
        val msgs = plan(rows)
        assertEquals(listOf(Role.USER, Role.ASSISTANT, Role.TOOL), msgs.map { it.role })
        assertEquals(listOf("c1"), msgs[1].toolCalls.map { it.id })
        assertEquals("c1", msgs[2].toolCallId)
    }

    @Test
    fun toolResultWithoutMatchingCallIsDropped() {
        val rows = listOf(
            row("u1", 1, "user", "chào"),
            row("r1", 2, "tool", "kết quả mồ côi", toolCallId = "c9", toolUid = "calc", toolName = "calculator"),
            row("a1", 3, "assistant", "chào bạn"),
        )
        val msgs = plan(rows)
        assertEquals(listOf(Role.USER, Role.ASSISTANT), msgs.map { it.role })
        assertTrue(msgs.none { it.text.contains("mồ côi") })
    }

    @Test
    fun errorToolResultIsSentBackFlaggedWithItsTextVerbatim() {
        val rows = listOf(
            row("u1", 1, "user", "mở trang"),
            row("a1", 2, "assistant", "", toolCalls = listOf(AiToolCall("c1", "web_open", "{}", uid = "web.open"))),
            row(
                "r1", 3, "tool", "Error while running the tool: timeout",
                toolCallId = "c1", toolUid = "web.open", toolName = "web_open", toolIsError = true,
            ),
        )
        val msgs = plan(rows)
        assertEquals(Role.TOOL, msgs[2].role)
        assertTrue(msgs[2].isError)
        assertEquals("Error while running the tool: timeout", msgs[2].text)
    }

    @Test
    fun interruptedToolResultIsSentBackAsAnOrdinaryToolResult() {
        assertEquals("Interrupted by the user.", ModelFacingText.INTERRUPTED)
        val rows = listOf(
            row("u1", 1, "user", "mở trang"),
            row("a1", 2, "assistant", "", toolCalls = listOf(AiToolCall("c1", "web_open", "{}", uid = "web.open"))),
            row(
                "r1", 3, "tool", ModelFacingText.INTERRUPTED,
                toolCallId = "c1", toolUid = "web.open", toolName = "web_open", toolIsError = false,
            ),
        )
        val msgs = plan(rows)
        assertEquals(Role.TOOL, msgs[2].role)
        assertFalse(msgs[2].isError)
        assertEquals("Interrupted by the user.", msgs[2].text)
    }

    @Test
    fun streamingAssistantRowAndItsToolResultAreExcluded() {
        val rows = listOf(
            row("u1", 1, "user", "tính 2+2"),
            row(
                "a1", 2, "assistant", "", status = "streaming",
                toolCalls = listOf(AiToolCall("c1", "calculator", "{}", uid = "calc")),
            ),
            row("r1", 3, "tool", "4", toolCallId = "c1", toolUid = "calc", toolName = "calculator"),
        )
        val msgs = plan(rows)
        assertEquals(listOf(Role.USER), msgs.map { it.role })
    }

    @Test
    fun toolNamesAreResolvedByUidWithStoredNameAsFallback() {
        val calls = listOf(
            AiToolCall("c1", "old_calc_name", "{}", uid = "calc"),
            AiToolCall("c2", "clock", "{}", uid = "clock"),
        )
        val rows = listOf(
            row("u1", 1, "user", "làm hai việc"),
            row("a1", 2, "assistant", "", toolCalls = calls),
            row("r1", 3, "tool", "4", toolCallId = "c1", toolUid = "calc", toolName = "old_calc_name"),
            row("r2", 4, "tool", "10:00", toolCallId = "c2", toolUid = "clock", toolName = "clock"),
        )
        val msgs = plan(rows) { uid -> if (uid == "calc") "calculator" else null }
        assertEquals(listOf("calculator", "clock"), msgs[1].toolCalls.map { it.name })
        assertEquals("calculator", msgs[2].toolName)
        assertEquals("clock", msgs[3].toolName)
    }

    @Test
    fun modelInvisibleScreenshotDoesNotCountAsTheNewestKeptOne() {
        fun shot(path: String, visible: Boolean = true) = AiMessage(
            Role.USER, text = ModelFacingText.SCREENSHOT_FOLLOW_UP,
            imagePaths = listOf(path), isToolScreenshot = true, modelVisible = visible,
        )
        val messages = listOf(shot("/img/1.jpg"), shot("/img/2.jpg"), shot("/img/3.jpg", visible = false))
        val compacted = ContextBuilder.compactOldScreenshots(messages)
        assertTrue(compacted[0].imagePaths.isEmpty())
        assertEquals(ModelFacingText.SCREENSHOT_COMPACTED, compacted[0].text)
        assertEquals(listOf("/img/2.jpg"), compacted[1].imagePaths)
        assertEquals(listOf("/img/3.jpg"), compacted[2].imagePaths)
    }

    @Test
    fun alreadyCompactedScreenshotNoteIsLeftAlone() {
        val note = AiMessage(
            Role.USER, text = ModelFacingText.SCREENSHOT_COMPACTED,
            imagePaths = emptyList(), isToolScreenshot = true,
        )
        val shot = AiMessage(
            Role.USER, text = ModelFacingText.SCREENSHOT_FOLLOW_UP,
            imagePaths = listOf("/img/2.jpg"), isToolScreenshot = true,
        )
        val compacted = ContextBuilder.compactOldScreenshots(listOf(note, shot))
        assertEquals(ModelFacingText.SCREENSHOT_COMPACTED, compacted[0].text)
        assertEquals(listOf("/img/2.jpg"), compacted[1].imagePaths)
    }

    @Test
    fun outcomeClassificationDefaultsFromTheErrorFlag() {
        assertEquals(ToolResultClassification.SUCCESS, ToolOutcome("calc", "4").classification)
        assertFalse(ToolOutcome("calc", "4").isError)
        assertEquals(ToolResultClassification.ERROR, ToolOutcome("calc", "bad", true).classification)
        assertTrue(ToolOutcome("calc", "bad", true).isError)
    }

    @Test
    fun deniedOutcomeIsNotAnError() {
        val approval = ApprovalOutcome.Denied()
        val outcome = ToolOutcome(
            "web.open",
            approval.resultText()!!,
            false,
            classification = approval.classification,
        )
        assertFalse(outcome.isError)
        assertEquals(ToolResultClassification.DENIED, outcome.classification)
        assertEquals("User denied.", outcome.resultText)
    }

    @Test
    fun unknownOrOffToolWordingIsAnErrorTextForTheModel() {
        assertEquals(
            "There is no tool named 'nope', or it is turned off.",
            ModelFacingText.noSuchTool("nope"),
        )
        assertEquals(
            "The tool 'web_open' is turned off in the app settings, so it cannot run. " +
                "Tell the user they can turn it on in Settings → Manage tools.",
            ModelFacingText.toolTurnedOff("web_open"),
        )
        assertEquals("Error while running the tool: boom", ModelFacingText.toolError("boom"))
    }

    @Test
    fun shortenedToolResultWordingNamesToolSizeAndTurn() {
        assertEquals(
            "[Shortened result: web_open, 12345 characters, turn T7. Call the tool again for the full result.]",
            ModelFacingText.compactedToolResult("web_open", 12345, 7),
        )
    }

    @Test
    fun subStepResultTruncationCapsPerStepAndPerRunBudget() {
        val long = "x".repeat(5000)
        assertEquals(2000, truncateStepResult(long, RUN_STEP_RESULTS_MAX_CHARS).length)
        assertEquals(10, truncateStepResult(long, 10).length)
        assertEquals("", truncateStepResult(long, 0))
        assertEquals("", truncateStepResult(long, -5))
        assertEquals("ngắn", truncateStepResult("ngắn", RUN_STEP_RESULTS_MAX_CHARS))
    }

    @Test
    fun directOrderEventRowNeverEntersMainContext() {
        val msgs = plan(
            listOf(
                row("u1", 1, "user", "tìm vé rẻ nhất"),
                row(
                    "e1", 2, "event",
                    "You told Webby directly: only direct flights",
                ),
                row("a1", 3, "assistant", "đang tìm"),
            ),
        )
        assertEquals(listOf(Role.USER, Role.ASSISTANT), msgs.map { it.role })
        assertTrue(msgs.none { it.text.contains("only direct flights") })
    }

    @Test
    fun mainDirectNoteStaysInSameTurnAfterToolResults() {
        val calls = listOf(
            AiToolCall("c1", "web_click", "{}", uid = "web.click"),
            AiToolCall("c2", "web_click", "{}", uid = "web.click"),
        )
        val msgs = plan(
            listOf(
                row("u1", 1, "user", "mở trang giá"),
                row("a1", 2, "assistant", "", toolCalls = calls),
                row(
                    "r1", 3, "tool", "clicked", toolCallId = "c1",
                    toolUid = "web.click", toolName = "web_click",
                ),
                row(
                    "r2", 4, "tool",
                    com.example.byokchat.browser.DirectOrderText
                        .notRunResult("web_click"),
                    toolCallId = "c2", toolUid = "web.click",
                    toolName = "web_click",
                ),
                row("u2", 5, "user", "skip the green button"),
            ),
        )
        assertEquals(
            listOf(
                Role.USER, Role.ASSISTANT, Role.TOOL, Role.TOOL, Role.USER,
            ),
            msgs.map { it.role },
        )
        assertEquals(listOf("c1", "c2"), msgs[1].toolCalls.map { it.id })
        assertTrue(msgs[3].text.startsWith("Not run:"))
        assertEquals("skip the green button", msgs[4].text)
    }
}
