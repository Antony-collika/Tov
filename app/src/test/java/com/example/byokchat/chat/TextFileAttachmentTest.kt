package com.example.byokchat.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Add text file (08/12/2026): the app reads a text file and sends its
 * content straight to the model wrapped in <name.ext>...</name.ext> —
 * no tool calls. The file content travels inside the message's text,
 * so the UI strips it back out for display/editing and re-attaches it
 * on save/regenerate/branch.
 */
class TextFileAttachmentTest {

    @Test
    fun acceptsTextExtensionsAndRejectsOthers() {
        assertTrue(isTextFileName("notes.txt"))
        assertTrue(isTextFileName("README.md"))
        assertTrue(isTextFileName("config.json"))
        assertTrue(isTextFileName("MainActivity.kt"))
        assertTrue(isTextFileName("script.PY"))
        assertTrue(isTextFileName("style.css"))
        assertFalse(isTextFileName("report.pdf"))
        assertFalse(isTextFileName("doc.docx"))
        assertFalse(isTextFileName("photo.png"))
        assertFalse(isTextFileName("noextension"))
        assertFalse(isTextFileName("archive.tar.gz"))
    }

    @Test
    fun readTextFileAcceptsValidText() {
        val result = readTextFile("notes.txt", "hello world".toByteArray(Charsets.UTF_8))
        assertTrue(result.isSuccess)
        val file = result.getOrThrow()
        assertEquals("notes.txt", file.name)
        assertEquals(11, file.sizeBytes)
        assertEquals("hello world", file.content)
    }

    @Test
    fun readTextFileRejectsWrongTypeTooLargeBinaryAndBadUtf8() {
        assertTrue(readTextFile("report.pdf", "x".toByteArray()).isFailure)
        val big = ByteArray(MAX_TEXT_FILE_BYTES + 1) { 'a'.code.toByte() }
        val tooLarge = readTextFile("big.txt", big)
        assertTrue(tooLarge.isFailure)
        assertTrue(tooLarge.exceptionOrNull()!!.message!!.contains("too large"))
        assertTrue(readTextFile("bin.txt", byteArrayOf(0x68, 0x69, 0x00, 0x21)).isFailure)
        assertTrue(readTextFile("bad.txt", byteArrayOf(0xFF.toByte(), 0xFE.toByte())).isFailure)
    }

    @Test
    fun wrapTextFileContentUsesFileNameTag() {
        assertEquals("<notes.txt>\nhello\n</notes.txt>", wrapTextFileContent("notes.txt", "hello"))
    }

    @Test
    fun extractFileBlocksSplitsTextAndBlocks() {
        val text = "Please review this:\n\n<notes.txt>\nhello world\n</notes.txt>\n\nThanks!"
        val (clean, blocks) = extractFileBlocks(text)
        assertEquals("Please review this:\n\nThanks!", clean)
        assertEquals(1, blocks.size)
        assertEquals("notes.txt", blocks[0].name)
        assertEquals("hello world", blocks[0].content)
        assertEquals("<notes.txt>\nhello world\n</notes.txt>", blocks[0].raw)
    }

    @Test
    fun extractFileBlocksIgnoresNonTextTagsAndKeepsPlainText() {
        val (clean, blocks) = extractFileBlocks("Look at <b>this</b> and <data.pdf>\nxx\n</data.pdf>")
        assertEquals(0, blocks.size)
        assertEquals("Look at <b>this</b> and <data.pdf>\nxx\n</data.pdf>", clean)
    }

    @Test
    fun extractFileBlocksFindsMultipleBlocks() {
        val text = "<a.txt>\n1\n</a.txt>\n\n<b.md>\n2\n</b.md>"
        val (clean, blocks) = extractFileBlocks(text)
        assertEquals("", clean)
        assertEquals(listOf("a.txt", "b.md"), blocks.map { it.name })
    }

    @Test
    fun preserveFileBlocksReattachesOnEditAndLeavesPlainTextAlone() {
        val original = "Review this:\n\n<notes.txt>\nhello\n</notes.txt>"
        assertEquals("Fixed:\n\n<notes.txt>\nhello\n</notes.txt>", preserveFileBlocks(original, "Fixed:"))
        assertEquals("Same text", preserveFileBlocks("Same text", "Same text"))
        assertEquals("<notes.txt>\nhello\n</notes.txt>", preserveFileBlocks(original, ""))
    }

    @Test
    fun formatFileSize() {
        assertEquals("500 B", formatFileSize(500))
        assertEquals("1 KB", formatFileSize(1024))
        assertEquals("100 KB", formatFileSize(MAX_TEXT_FILE_BYTES))
    }
}
