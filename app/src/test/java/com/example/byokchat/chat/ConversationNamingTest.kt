package com.example.byokchat.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationNamingTest {

    @Test
    fun parseValidLineStripsItAndReturnsTitleAndIcon() {
        val reply = "Here is your playlist.\n[CHAT_NAME] Relaxing piano music | 🎹"
        val (cleaned, name) = parseAutoNameReply(reply)
        assertEquals("Here is your playlist.", cleaned)
        assertEquals(AutoName("Relaxing piano music", "🎹"), name)
    }

    @Test
    fun parseWithoutMarkerLeavesTextUntouched() {
        val reply = "Hello.\nThe [CHAT_NAME] tag is just text here, not at line start."
        val (cleaned, name) = parseAutoNameReply(reply)
        assertEquals(reply, cleaned)
        assertNull(name)
    }

    @Test
    fun parseInvalidIconKeepsTitle() {
        val (_, name) = parseAutoNameReply("Answer.\n[CHAT_NAME] Football news | abc")
        assertEquals(AutoName("Football news", null), name)
    }

    @Test
    fun parseEmptyTitleReturnsNullButStillStripsLine() {
        val (cleaned, name) = parseAutoNameReply("Answer.\n[CHAT_NAME] | 🎹")
        assertEquals("Answer.", cleaned)
        assertNull(name)
    }

    @Test
    fun parseStripsRepeatedMarkerLines() {
        val (cleaned, name) = parseAutoNameReply(
            "Answer.\n[CHAT_NAME] First title | 🎵\n[CHAT_NAME] Second title | ⚽",
        )
        assertEquals("Answer.", cleaned)
        assertEquals(AutoName("First title", "🎵"), name)
    }

    @Test
    fun parseTitleIsCappedAt60CodePoints() {
        val long = "a".repeat(100)
        val (_, name) = parseAutoNameReply("Answer.\n[CHAT_NAME] $long | 🎹")
        assertEquals("a".repeat(60), name?.title)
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
        assertFalse(isSingleEmoji("ab"))
        assertFalse(isSingleEmoji("🎹🎵"))
        assertFalse(isSingleEmoji("A"))
        assertFalse(isSingleEmoji(""))
    }
}
