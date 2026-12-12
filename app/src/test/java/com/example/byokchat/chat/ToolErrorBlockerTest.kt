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

    @Test fun identicalErrorsAcrossWebToolsLockWebTools() {
        val blocker = ToolErrorBlocker(3)
        val err = "ok=false url= title=\"\" error=\"The user stopped this browsing task.\" changed=false"
        blocker.recordOutcome("web.navigate", true, err)
        blocker.recordOutcome("web.new_tab", true, err)
        assertNull(blocker.refusalFor("web.list_tabs", "web_list_tabs"))
        blocker.recordOutcome("web.list_tabs", true, err)
        val refusal = blocker.refusalFor("web.navigate", "web_navigate")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("same browsing error"))
        assertTrue(refusal.contains(ToolErrorBlocker.REFUSAL_MARKER))
        // Non-web tools are untouched by the identical-error lock.
        assertNull(blocker.refusalFor("fs.read", "read_file"))
    }

    @Test fun differentErrorsAndSuccessResetIdenticalCount() {
        val blocker = ToolErrorBlocker(3)
        blocker.recordOutcome("web.navigate", true, "ok=false error=\"A\"")
        blocker.recordOutcome("web.new_tab", true, "ok=false error=\"B\"")
        blocker.recordOutcome("web.list_tabs", true, "ok=false error=\"A\"")
        assertNull(blocker.refusalFor("web.navigate", "web_navigate"))
        blocker.recordOutcome("web.navigate", false, "ok=true")
        blocker.recordOutcome("web.navigate", true, "ok=false error=\"A\"")
        blocker.recordOutcome("web.new_tab", true, "ok=false error=\"A\"")
        assertNull(blocker.refusalFor("web.navigate", "web_navigate"))
    }
}
