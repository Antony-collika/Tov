package com.example.byokchat.chat

import com.example.byokchat.data.clampMaxConsecutiveToolErrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for the consecutive-error block (24/11/2026). */
class ToolErrorBlockerTest {

    @Test fun twoErrorsDoNotDisableThirdOneDoes() {
        val blocker = ToolErrorBlocker(3)
        blocker.record("web.fetch", true)
        blocker.record("web.fetch", true)
        assertFalse(blocker.isDisabled("web.fetch"))
        assertNull(blocker.refusalFor("web.fetch", "fetch_url"))
        blocker.record("web.fetch", true)
        assertTrue(blocker.isDisabled("web.fetch"))
        val refusal = blocker.refusalFor("web.fetch", "fetch_url")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("fetch_url"))
        assertTrue(refusal.contains("3 times in a row"))
        assertTrue(refusal.contains("rest of this run"))
    }

    @Test fun successResetsTheCount() {
        val blocker = ToolErrorBlocker(3)
        blocker.record("web.fetch", true)
        blocker.record("web.fetch", true)
        blocker.record("web.fetch", false)
        blocker.record("web.fetch", true)
        blocker.record("web.fetch", true)
        assertFalse(blocker.isDisabled("web.fetch"))
        blocker.record("web.fetch", true)
        assertTrue(blocker.isDisabled("web.fetch"))
    }

    @Test fun otherToolsAreIndependent() {
        val blocker = ToolErrorBlocker(3)
        blocker.record("web.fetch", true)
        blocker.record("web.fetch", true)
        blocker.record("web.fetch", true)
        assertTrue(blocker.isDisabled("web.fetch"))
        assertFalse(blocker.isDisabled("web.search"))
        assertNull(blocker.refusalFor("web.search", "web_search"))
        blocker.record("web.search", false)
        assertFalse(blocker.isDisabled("web.search"))
    }

    @Test fun aNewBlockerStartsCountingAgain() {
        // A new run creates a fresh blocker: the same tool may fail
        // again from zero, exactly as Main re-delegating the sub does.
        val firstRun = ToolErrorBlocker(3)
        repeat(3) { firstRun.record("web.fetch", true) }
        assertTrue(firstRun.isDisabled("web.fetch"))
        val secondRun = ToolErrorBlocker(3)
        assertFalse(secondRun.isDisabled("web.fetch"))
        assertNull(secondRun.refusalFor("web.fetch", "fetch_url"))
    }

    @Test fun limitOneDisablesAfterTheFirstError() {
        val blocker = ToolErrorBlocker(1)
        blocker.record("web.fetch", true)
        assertTrue(blocker.isDisabled("web.fetch"))
    }

    @Test fun clampKeepsTheSettingInRange() {
        assertEquals(3, clampMaxConsecutiveToolErrors(3))
        assertEquals(1, clampMaxConsecutiveToolErrors(0))
        assertEquals(1, clampMaxConsecutiveToolErrors(-5))
        assertEquals(10, clampMaxConsecutiveToolErrors(99))
    }

    @Test fun refusalCarriesTheMarkerTheChatCardFilterUses() {
        // The file-card rule (07/12/2026) tells a refusal apart from a
        // real result by this phrase — it must stay in the refusal text.
        val blocker = ToolErrorBlocker(3)
        repeat(3) { blocker.record("txt.write", true) }
        val refusal = blocker.refusalFor("txt.write", "write_file")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains(ToolErrorBlocker.REFUSAL_MARKER))
    }

    @Test fun identicalErrorsAcrossBrowserToolsDoNotLockTheFamily() {
        // Audit item 1: no cross-tool identical-error lock. Three
        // alternating browser tools with the identical error lock
        // nothing — each tool is below its own limit.
        val blocker = ToolErrorBlocker(3)
        blocker.record("web.url", true, "current_tab")
        blocker.record("web.tab", true, "list")
        blocker.record("web.navigation", true, "back")
        assertNull(blocker.refusalFor("web.url", "web_url", "current_tab"))
        assertNull(blocker.refusalFor("web.tab", "web_tab", "list"))
        assertNull(blocker.refusalFor("web.click", "web_click"))
        // The same tool/action reaching its own limit still locks —
        // only itself.
        blocker.record("web.url", true, "current_tab")
        blocker.record("web.url", true, "current_tab")
        val refusal = blocker.refusalFor("web.url", "web_url", "current_tab")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("web_url"))
        assertTrue(refusal.contains("'current_tab'"))
        assertNull(blocker.refusalFor("web.url", "web_url", "new_tab"))
        assertNull(blocker.refusalFor("web.tab", "web_tab", "list"))
    }

    @Test fun nonWebErrorsDoNotLockWebTools() {
        val blocker = ToolErrorBlocker(3)
        repeat(3) { blocker.record("fs.manage", true, "delete") }
        assertTrue(blocker.isDisabled("fs.manage", "delete"))
        assertNull(blocker.refusalFor("web.click", "web_click"))
        assertNull(blocker.refusalFor("web.search", "web_search"))
        assertNull(blocker.refusalFor("web.fetch", "fetch_url"))
    }

    @Test fun deleteLockDoesNotBlockOtherActions() {
        val blocker = ToolErrorBlocker(3)
        repeat(3) { blocker.record("fs.manage", true, "delete") }
        val refusal = blocker.refusalFor("fs.manage", "file_manage", "delete")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("file_manage"))
        assertTrue(refusal.contains("'delete'"))
        for (action in listOf("copy", "move", "rename", "make_dir")) {
            assertFalse(blocker.isDisabled("fs.manage", action))
            assertNull(blocker.refusalFor("fs.manage", "file_manage", action))
        }
    }

    @Test fun otherActionSuccessDoesNotResetDeleteButDeleteSuccessDoes() {
        val blocker = ToolErrorBlocker(3)
        blocker.record("fs.manage", true, "delete")
        blocker.record("fs.manage", true, "delete")
        // Copy succeeding neither increments nor resets delete.
        blocker.record("fs.manage", false, "copy")
        blocker.record("fs.manage", true, "delete")
        assertTrue(blocker.isDisabled("fs.manage", "delete"))

        val blocker2 = ToolErrorBlocker(3)
        blocker2.record("fs.manage", true, "delete")
        blocker2.record("fs.manage", true, "delete")
        blocker2.record("fs.manage", false, "delete")
        blocker2.record("fs.manage", true, "delete")
        blocker2.record("fs.manage", true, "delete")
        assertFalse(blocker2.isDisabled("fs.manage", "delete"))
    }

    @Test fun denialAndTimeoutNeitherCountNorReset() {
        val blocker = ToolErrorBlocker(3)
        blocker.record("fs.manage", true, "delete")
        blocker.record("fs.manage", true, "delete")
        blocker.recordOutcome(
            "fs.manage", "delete",
            com.example.byokchat.tools.ToolResultClassification.DENIED,
        )
        blocker.recordOutcome(
            "fs.manage", "delete",
            com.example.byokchat.tools.ToolResultClassification.NEUTRAL,
        )
        // Not reset: one more error reaches the limit. Not counted:
        // the denial/timeout themselves did not lock it above.
        assertFalse(blocker.isDisabled("fs.manage", "delete"))
        blocker.record("fs.manage", true, "delete")
        assertTrue(blocker.isDisabled("fs.manage", "delete"))
    }

    @Test fun missingOrInvalidActionLocksOnlyThatShape() {
        val blocker = ToolErrorBlocker(3)
        repeat(3) { blocker.record("fs.manage", true, null) }
        repeat(3) { blocker.record("note", true, "archive") }
        assertTrue(blocker.isDisabled("fs.manage", null))
        assertTrue(blocker.isDisabled("note", "archive"))
        // Every valid action stays usable.
        assertNull(blocker.refusalFor("fs.manage", "file_manage", "copy"))
        assertNull(blocker.refusalFor("fs.manage", "file_manage", "delete"))
        assertNull(blocker.refusalFor("note", "note", "read"))
    }

    @Test fun actionOfParsesGroupedAction() {
        assertEquals(
            "delete",
            ToolErrorBlocker.actionOf("""{"action":" Delete ","path":"x"}"""),
        )
        assertEquals(null, ToolErrorBlocker.actionOf("""{"path":"x"}"""))
        assertEquals(null, ToolErrorBlocker.actionOf("""{"action":3}"""))
        assertEquals(null, ToolErrorBlocker.actionOf("not json"))
    }
}
