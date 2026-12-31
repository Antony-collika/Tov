package com.example.byokchat.ui

import com.example.byokchat.browser.ApprovalPresentation
import com.example.byokchat.browser.PermissionLevel
import com.example.byokchat.browser.SiteAction
import com.example.byokchat.browser.SiteMode
import com.example.byokchat.browser.SiteModeTable
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionUiTest {

    @Test
    fun strictChipsGroupSameColoursInTwoRows() {
        val rows = modeChipRows(SiteMode.STRICT)
        assertEquals(2, rows.size)
        assertEquals(
            listOf(
                SiteAction.ACCESS,
                SiteAction.CLICK,
                SiteAction.FILL,
                SiteAction.SEND,
            ),
            rows[0],
        )
        assertEquals(
            listOf(
                SiteAction.CLOSE_TAB,
                SiteAction.UPLOAD,
                SiteAction.DOWNLOAD,
                SiteAction.SCRIPTS,
            ),
            rows[1],
        )
        val levels = SiteModeTable.levels(SiteMode.STRICT)
        assertEquals(
            listOf(
                PermissionLevel.THIS_TURN,
                PermissionLevel.ONCE,
                PermissionLevel.ONCE,
                PermissionLevel.ONCE,
            ),
            rows[1].map { levels.getValue(it) },
        )
    }

    @Test
    fun everyModeHasTwoRowsOfFourChips() {
        SiteMode.entries.forEach { mode ->
            val rows = modeChipRows(mode)
            assertEquals(2, rows.size)
            assertEquals(listOf(4, 4), rows.map { it.size })
            assertEquals(
                SiteAction.entries.toSet(),
                rows.flatten().toSet(),
            )
        }
    }

    @Test
    fun approvalDetailParsesIntoLabelledRows() {
        val rows = parseApprovalDetail(
            "Site: example.com\n" +
                "Agent task: Web — Buy a ticket\n" +
                "Action: Upload \"a.pdf\"\n" +
                "File: a.pdf\n" +
                "If you allow: The file is attached.\n" +
                "Why asking: Upload is set to Always ask.",
        )
        assertEquals(
            listOf(
                "Site",
                "Agent task",
                "Action",
                "File",
                "If you allow",
                "Why asking",
            ),
            rows.map { it.label },
        )
        assertEquals("example.com", rows[0].value)
    }

    @Test
    fun approvalTitlesFollowAction() {
        assertEquals(
            "Allow this payment?",
            approvalTitle(ApprovalPresentation.PAYMENT),
        )
        assertEquals(
            "Allow this upload?",
            approvalTitle(ApprovalPresentation.UPLOAD),
        )
        assertEquals(
            "Allow this-turn access again?",
            approvalTitle(ApprovalPresentation.THIS_TURN),
        )
        assertEquals(
            "Allow this step?",
            approvalTitle(ApprovalPresentation.STEP),
        )
    }

    @Test
    fun customBasedOnClosestMode() {
        val edited = SiteModeTable.levels(SiteMode.STRICT) +
            (SiteAction.UPLOAD to PermissionLevel.BLOCK)
        assertEquals(
            SiteMode.STRICT,
            SiteModeTable.closestMode(edited),
        )
    }
}
