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
        assertTrue(isSingleEmoji("☢️"))
        assertTrue(isSingleEmoji("🎙️"))
        assertFalse(isSingleEmoji("ab"))
        assertFalse(isSingleEmoji("🎹🎵"))
        assertFalse(isSingleEmoji("A"))
        assertFalse(isSingleEmoji(""))
    }

    @Test
    fun namingContentFromReplyCapsAt500CodePoints() {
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
