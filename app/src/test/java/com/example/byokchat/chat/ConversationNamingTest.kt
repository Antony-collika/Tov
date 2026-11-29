package com.example.byokchat.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationNamingTest {

    @Test
    fun parseValidJsonReturnsTitleAndIcon() {
        val name = parseAutoNameJson("{\"title\": \"Relaxing piano music\", \"icon\": \"🎹\"}")
        assertEquals(AutoName("Relaxing piano music", "🎹"), name)
    }

    @Test
    fun parseJsonWithFenceReturnsTitleAndIcon() {
        val name = parseAutoNameJson("```json\n{\"title\": \"Tìm nhạc vui\", \"icon\": \"🎵\"}\n```")
        assertEquals(AutoName("Tìm nhạc vui", "🎵"), name)
    }

    @Test
    fun parseJsonIgnoresSurroundingText() {
        val name = parseAutoNameJson("Here is the name:\n{\"title\": \"Football news\", \"icon\": \"⚽\"}\nDone.")
        assertEquals(AutoName("Football news", "⚽"), name)
    }

    @Test
    fun parseInvalidIconKeepsTitle() {
        val name = parseAutoNameJson("{\"title\": \"Football news\", \"icon\": \"abc\"}")
        assertEquals(AutoName("Football news", null), name)
    }

    @Test
    fun parseEmptyTitleReturnsNull() {
        assertNull(parseAutoNameJson("{\"title\": \"\", \"icon\": \"🎹\"}"))
        assertNull(parseAutoNameJson("not json at all"))
        assertNull(parseAutoNameJson(""))
    }

    @Test
    fun parseTitleIsCappedAt60CodePoints() {
        val long = "a".repeat(100)
        val name = parseAutoNameJson("{\"title\": \"$long\", \"icon\": \"🎹\"}")
        assertEquals("a".repeat(60), name?.title)
    }

    @Test
    fun parseIconAcceptsVariationSelectorEmoji() {
        // ☢️ and 🎙️ were dropped before (29/11/2026) because the old
        // parser required exactly 1 code point; both carry U+FE0F.
        assertEquals(AutoName("Cuộc đua điện hạt nhân", "☢️"), parseAutoNameJson("{\"title\": \"Cuộc đua điện hạt nhân\", \"icon\": \"☢️\"}"))
        assertEquals(AutoName("Tìm phần mềm lồng tiếng", "🎙️"), parseAutoNameJson("{\"title\": \"Tìm phần mềm lồng tiếng\", \"icon\": \"🎙️\"}"))
    }

    @Test
    fun temporaryTitleTakesFirstLineUpTo32CodePoints() {
        assertEquals("bật nhạc gì vui đi trên yt", temporaryTitle("bật nhạc gì vui đi trên yt"))
        assertEquals("a".repeat(31) + "…", temporaryTitle("a".repeat(100)))
        assertEquals("Image", temporaryTitle("   \n  "))
        assertEquals("Image", temporaryTitle(""))
    }

    @Test
    fun temporaryTitleDoesNotSplitEmoji() {
        val text = "🎹".repeat(40)
        val title = temporaryTitle(text)
        assertEquals("🎹".repeat(31) + "…", title)
        assertTrue(title.codePointCount(0, title.length) <= 32)
    }

    @Test
    fun isSingleEmojiAcceptsOneEmojiOnly() {
        assertTrue(isSingleEmoji("🎹"))
        assertTrue(isSingleEmoji("⭐"))
        // One grapheme cluster with a variation selector is one emoji.
        assertTrue(isSingleEmoji("☢️"))
        assertTrue(isSingleEmoji("🎙️"))
        assertFalse(isSingleEmoji("ab"))
        assertFalse(isSingleEmoji("🎹🎵"))
        assertFalse(isSingleEmoji("A"))
        assertFalse(isSingleEmoji(""))
    }

    @Test
    fun namingContentFromReplyCapsAt500CodePoints() {
        // Fallback tin đầu không có text (29/11/2026): chỉ lấy 500 ký
        // tự đầu của câu trả lời chính — AI overview ở phần đầu nên đủ
        // để đặt tên, lại đỡ tốn token input.
        assertEquals("short reply", namingContentFromReply("  short reply\n"))
        val long = "a".repeat(600)
        val capped = namingContentFromReply(long)
        assertEquals("a".repeat(500), capped)
        assertEquals(500, capped.codePointCount(0, capped.length))
    }

    @Test
    fun namingContentFromReplyDoesNotSplitEmoji() {
        val text = "🎹".repeat(600)
        val capped = namingContentFromReply(text)
        assertEquals("🎹".repeat(500), capped)
        assertEquals(500, capped.codePointCount(0, capped.length))
    }
}
