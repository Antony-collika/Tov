package com.example.byokchat.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Denial wording and classification (audit item 2, 23/12/2026). */
class ApprovalOutcomeTest {

    @Test fun userDeniedWording() {
        assertEquals("User denied.", ApprovalText.userDenied(null))
        assertEquals("User denied.", ApprovalText.userDenied(""))
        assertEquals("User denied.", ApprovalText.userDenied("  "))
        assertEquals(
            "User denied. Reason: \"Wrong folder\"",
            ApprovalText.userDenied("Wrong folder"),
        )
        assertEquals(
            "User denied. Reason: \"Use \\\"a.txt\\\" instead\"",
            ApprovalText.userDenied("Use \"a.txt\" instead"),
        )
    }

    @Test fun systemDeniedWording() {
        assertEquals("System denied.", ApprovalText.systemDenied(null))
        assertEquals(
            "System denied. Reason: \"It reads stored data.\"",
            ApprovalText.systemDenied("It reads stored data."),
        )
    }

    @Test fun timeoutNeverPretendsUserDenied() {
        val text = ApprovalText.timedOut(600_000)
        assertEquals(
            "Approval timed out: no answer within 10 minutes, so this was not done. " +
                "The user did not deny it.",
            text,
        )
        assertEquals(
            ToolResultClassification.NEUTRAL,
            ApprovalText.classificationOf(text),
        )
    }

    @Test fun cancelledWording() {
        val text = ApprovalText.cancelled()
        assertEquals(
            "Approval cancelled: the task ended or was superseded before an answer, " +
                "so this was not done. The user did not deny it.",
            text,
        )
        assertEquals(
            ToolResultClassification.NEUTRAL,
            ApprovalText.classificationOf(text),
        )
    }

    @Test fun classificationOfResultText() {
        assertEquals(
            ToolResultClassification.DENIED,
            ApprovalText.classificationOf("User denied. Reason: \"x\""),
        )
        assertEquals(
            ToolResultClassification.DENIED,
            ApprovalText.classificationOf("System denied."),
        )
        assertNull(ApprovalText.classificationOf("ok=true effect=read"))
        assertNull(ApprovalText.classificationOf("ok=false effect=refused"))
        assertNull(ApprovalText.classificationOf("Saved script \"x\"."))
    }

    @Test fun outcomeClassification() {
        assertEquals(
            ToolResultClassification.SUCCESS,
            ApprovalOutcome.Approved.classification,
        )
        assertEquals(
            ToolResultClassification.DENIED,
            ApprovalOutcome.Denied("x").classification,
        )
        assertEquals(
            ToolResultClassification.DENIED,
            ApprovalOutcome.SystemDenied("x").classification,
        )
        assertEquals(
            ToolResultClassification.NEUTRAL,
            ApprovalOutcome.TimedOut(1).classification,
        )
        assertEquals(
            ToolResultClassification.NEUTRAL,
            ApprovalOutcome.Cancelled.classification,
        )
        assertNull(ApprovalOutcome.Approved.resultText())
    }
}
