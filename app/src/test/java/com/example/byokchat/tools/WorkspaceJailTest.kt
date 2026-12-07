package com.example.byokchat.tools

import com.example.byokchat.chat.ModelFacingText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chroot cho sub-agent (12/2026): logic thuần, test được trên JVM. */
class WorkspaceJailTest {

    // ---------- Gắn / bỏ tên folder workspace ----------

    @Test
    fun jailSegmentsPrefixesRelativePath() {
        assertEquals(
            listOf("research", "notes", "x.md"),
            jailSegments("research", listOf("notes", "x.md")),
        )
        assertEquals(listOf("research"), jailSegments("research", emptyList()))
    }

    @Test
    fun jailSegmentsIsIdempotent() {
        // Đường dẫn đã có tên folder thì giữ nguyên — các hàm nhận đoạn
        // hiệu dụng (resolveTarget, find) không gắn trùng.
        assertEquals(
            listOf("research", "notes.md"),
            jailSegments("research", listOf("research", "notes.md")),
        )
        assertEquals(
            listOf("Research", "notes.md"),
            jailSegments("research", listOf("Research", "notes.md")),
        )
    }

    @Test
    fun stripJailPrefixRemovesRootNameOnly() {
        assertEquals(listOf("notes.md"), stripJailPrefix("research", listOf("research", "notes.md")))
        assertEquals(emptyList<String>(), stripJailPrefix("research", listOf("research")))
        assertEquals(
            listOf("notes.md"),
            stripJailPrefix("research", listOf("notes.md")),
        )
    }

    // ---------- Viết lại mô tả tool cho sub bị nhốt ----------

    @Test
    fun jailToolTextRewritesPathNote() {
        val out = ModelFacingText.jailToolText(
            "File or folder path. Path starting with a playground folder name (e.g. 'folder_01/reports/november.md').",
        )
        assertTrue(out.contains("Paths are relative to your workspace"))
        assertFalse(out.contains("folder_01"))
        assertFalse(out.contains("playground folder name"))
    }

    @Test
    fun jailToolTextRewritesListAndTreeDefaults() {
        assertEquals(
            "List the files and subfolders in your workspace. Leave path empty to list your workspace.",
            ModelFacingText.jailToolText(
                "List the files and subfolders inside a playground folder. Leave path empty to list the playground folders.",
            ),
        )
        assertEquals(
            "Folder to start searching from (default: your workspace).",
            ModelFacingText.jailToolText("Folder to start searching from (default: playground folders)."),
        )
    }

    @Test
    fun jailToolTextLeavesNeutralTextAlone() {
        assertEquals("File path.", ModelFacingText.jailToolText("File path."))
        assertEquals("Rename a file or folder (it stays in the same place).", ModelFacingText.jailToolText("Rename a file or folder (it stays in the same place)."))
    }

    @Test
    fun jailMessagesNeverNameTheFolder() {
        assertFalse(ModelFacingText.noWorkspaceFolder().contains("research"))
        assertFalse(ModelFacingText.workspaceFolderProtected().contains("research"))
        assertFalse(ModelFacingText.writeToWorkspaceFolder().contains("research"))
        assertFalse(ModelFacingText.topLevelChangeDeniedWorkspace().contains("research"))
    }
}
