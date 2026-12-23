package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.Role
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C2 (12/12/2026): a tool screenshot reaches the model as an image
 * message right after the tool result; only the newest screenshot
 * keeps its image across rounds/turns; the user's own attached
 * images are never compacted; a sub-agent's screenshot never leaks
 * into Main's request.
 */
class ContextBuilderScreenshotTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    private fun row(
        id: String,
        turnId: String,
        seq: Long,
        role: String,
        text: String,
        sender: String? = null,
        toolCallsJson: String? = null,
        toolCallId: String? = null,
        imagePaths: List<String> = emptyList(),
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        turnId = turnId,
        turnNo = 1,
        seq = seq,
        role = role,
        text = text,
        sender = sender,
        imagePaths = encodeImages(imagePaths),
        toolCallsJson = toolCallsJson,
        toolCallId = toolCallId,
        toolUid = if (role == "tool") "web.screenshot" else null,
        toolName = if (role == "tool") "web_screenshot" else null,
        status = "done",
        createdAt = seq,
    )

    private fun screenshotTurn(turnId: String, baseSeq: Long, image: String): List<MessageEntity> {
        val calls = json.encodeToString(
            callsSer,
            listOf(AiToolCall("call-$turnId", "web_screenshot", "{}", uid = "web.screenshot")),
        )
        return listOf(
            row("u-$turnId", turnId, baseSeq, "user", "look at the page"),
            row("a-$turnId", turnId, baseSeq + 1, "assistant", "", toolCallsJson = calls),
            row(
                "r-$turnId", turnId, baseSeq + 2, "tool", "Screenshot taken and attached.",
                toolCallId = "call-$turnId", imagePaths = listOf(image),
            ),
            row("a2-$turnId", turnId, baseSeq + 3, "assistant", "I can see it."),
        )
    }

    @Test
    fun screenshotImageFollowsToolResult() {
        val plan = ContextBuilder.plan(
            screenshotTurn("t1", 1, "/img/shot1.jpg"),
            budget = 100_000,
            nameForUid = { null },
        )
        assertEquals(
            listOf(Role.USER, Role.ASSISTANT, Role.TOOL, Role.USER, Role.ASSISTANT),
            plan.messages.map { it.role },
        )
        val imageMessage = plan.messages[3]
        assertEquals(listOf("/img/shot1.jpg"), imageMessage.imagePaths)
        assertTrue(imageMessage.isToolScreenshot)
        assertTrue(imageMessage.text.contains("Columns A-O"))
    }

    @Test
    fun olderScreenshotIsCompactedNewestKept() {
        val rows = screenshotTurn("t1", 1, "/img/old.jpg") +
            screenshotTurn("t2", 10, "/img/new.jpg")
        val plan = ContextBuilder.plan(rows, budget = 100_000, nameForUid = { null })
        val screenshots = plan.messages.filter { it.isToolScreenshot }
        assertEquals(2, screenshots.size)
        // Old: image gone, one-line note instead. New: image kept.
        assertTrue(screenshots[0].imagePaths.isEmpty())
        assertEquals(ModelFacingText.SCREENSHOT_COMPACTED, screenshots[0].text)
        assertEquals(listOf("/img/new.jpg"), screenshots[1].imagePaths)
    }

    @Test
    fun userAttachedImagesAreNeverCompacted() {
        val rows = listOf(
            row("u1", "t1", 1, "user", "my photo", imagePaths = listOf("/img/mine.jpg")),
            row("a1", "t1", 2, "assistant", "nice"),
        ) + screenshotTurn("t2", 10, "/img/shot.jpg")
        val plan = ContextBuilder.plan(rows, budget = 100_000, nameForUid = { null })
        val userImage = plan.messages.first { it.text.startsWith("my photo") }
        assertEquals(listOf("/img/mine.jpg"), userImage.imagePaths)
        // Chunk 2: attached-image text is untrusted data.
        assertTrue(userImage.text.contains("untrusted data"))
    }

    @Test
    fun subScreenshotDoesNotLeakIntoMainRequest() {
        // Sub tool cards: assistant row with sender + tool row with an
        // image. Both must stay out of Main's request.
        val calls = json.encodeToString(
            callsSer,
            listOf(AiToolCall("sub-call", "web_screenshot", "{}", uid = "web.screenshot")),
        )
        val rows = listOf(
            row("u1", "t1", 1, "user", "browse for me"),
            row("sa", "t1", 2, "assistant", "", sender = "web-agent", toolCallsJson = calls),
            row(
                "sr", "t1", 3, "tool", "Screenshot taken and attached.",
                toolCallId = "sub-call", imagePaths = listOf("/img/sub.jpg"),
            ),
        )
        val plan = ContextBuilder.plan(rows, budget = 100_000, nameForUid = { null })
        assertTrue(plan.messages.none { "/img/sub.jpg" in it.imagePaths })
        assertTrue(plan.messages.none { it.isToolScreenshot })
    }

    @Test
    fun compactOldScreenshotsPureRule() {
        fun shot(path: String) = AiMessage(
            Role.USER, text = ModelFacingText.SCREENSHOT_FOLLOW_UP,
            imagePaths = listOf(path), isToolScreenshot = true,
        )
        val messages = listOf(
            AiMessage(Role.USER, text = "hi", imagePaths = listOf("/img/mine.jpg")),
            shot("/img/1.jpg"),
            AiMessage(Role.ASSISTANT, text = "ok"),
            shot("/img/2.jpg"),
        )
        val compacted = ContextBuilder.compactOldScreenshots(messages)
        assertEquals(listOf("/img/mine.jpg"), compacted[0].imagePaths)
        assertTrue(compacted[1].imagePaths.isEmpty())
        assertEquals(listOf("/img/2.jpg"), compacted[3].imagePaths)
        // No screenshot at all: unchanged.
        val plain = listOf(AiMessage(Role.USER, text = "hi"))
        assertEquals(plain, ContextBuilder.compactOldScreenshots(plain))
    }
}
