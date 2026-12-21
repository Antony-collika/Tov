package com.example.byokchat.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TypingLogTest {

    @Test
    fun diffClassifiesEditsWithoutKeepingText() {
        val insert = TypingLogFormat.diff("hell", "hello")!!
        assertEquals("insert", insert.type)
        assertEquals(1, insert.inserted)
        assertEquals(0, insert.deleted)
        assertEquals("ordinary", insert.kind)
        assertEquals(4, insert.position)
        assertEquals(5, insert.draftLength)

        val space = TypingLogFormat.diff("hello", "hello ")!!
        assertEquals("space", space.kind)

        val punct = TypingLogFormat.diff("hello", "hello.")!!
        assertEquals("punctuation", punct.kind)

        val delete = TypingLogFormat.diff("hello", "hell")!!
        assertEquals("delete", delete.type)
        assertEquals(1, delete.deleted)

        // Paste / suggestion: many characters at once, no category.
        val paste = TypingLogFormat.diff("hi ", "hi there friend")!!
        assertEquals("insert_many", paste.type)
        assertEquals(12, paste.inserted)
        assertEquals("-", paste.kind)

        // Autocorrect-style replacement in the middle.
        val replace = TypingLogFormat.diff("teh cat", "the cat")!!
        assertEquals("replace", replace.type)
        assertEquals(1, replace.position)

        assertNull(TypingLogFormat.diff("same", "same"))
    }

    @Test
    fun lineCarriesMetadataOnly() {
        val event = TypingLogFormat.diff("secret draft", "secret draft!")!!
        val line = TypingLogFormat.line(atMs = 1_000, gapMs = 120, event = event)
        assertEquals(
            "t=1000 gap=120 type=insert ins=1 del=0 " +
                "kind=punctuation pos=12 len=13",
            line,
        )
        assertFalse(line.contains("secret"))
        assertFalse(line.contains("draft"))
    }

    @Test
    fun firstEventHasNoGap() {
        val event = TypingLogFormat.diff("", "a")!!
        val line = TypingLogFormat.line(atMs = 5, gapMs = -1, event = event)
        assertEquals("t=5 gap=- type=insert ins=1 del=0 kind=ordinary pos=0 len=1", line)
    }
}
