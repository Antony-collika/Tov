package com.example.byokchat.ui

import com.example.byokchat.ai.AiToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Collapsed work-line status (#6, Duy 06–07/12/2026): one failed tool
 * round must not fail the whole line when the agent recovered — the
 * segment is FAILED only when its last tool step failed, and the error
 * label names the last failed step, not the last step of the burst.
 */
class WorkPillStatusTest {

    private var nextCall = 0
    private fun tool(uid: String, args: String) =
        WorkStep.Tool(AiToolCall("c${nextCall++}", "some_name", args, uid = uid), null)

    @Test fun lindaPatternRecoveredFailureIsDone() {
        // Linda 07/12: [fs.list "svg" FAILED, fs.list DONE, fs.find DONE,
        // fs.tree DONE, txt.read DONE] — the agent recovered right after
        // the first failed step, so the line must read DONE, not FAILED.
        val statuses = listOf(
            StepStatus.FAILED,
            StepStatus.DONE,
            StepStatus.DONE,
            StepStatus.DONE,
            StepStatus.DONE,
        )
        assertEquals(StepStatus.DONE, computeSegmentStatus(statuses, generating = false))
    }

    @Test fun bobPatternLastStepFailedIsFailed() {
        // Bob 06/12: the last tool round failed — no recovery after it.
        val statuses = listOf(StepStatus.DONE, StepStatus.DONE, StepStatus.FAILED)
        assertEquals(StepStatus.FAILED, computeSegmentStatus(statuses, generating = false))
    }

    @Test fun allStepsFailedIsFailed() {
        assertEquals(
            StepStatus.FAILED,
            computeSegmentStatus(listOf(StepStatus.FAILED, StepStatus.FAILED), generating = false),
        )
    }

    @Test fun singleFailedStepIsFailed() {
        assertEquals(
            StepStatus.FAILED,
            computeSegmentStatus(listOf(StepStatus.FAILED), generating = false),
        )
    }

    @Test fun failedThenStoppedReadsInterrupted() {
        // A failed step followed by the stop marker: the line says
        // "Đã dừng", not "Lỗi" — the burst's last step is the marker.
        assertEquals(
            StepStatus.INTERRUPTED,
            computeSegmentStatus(listOf(StepStatus.FAILED, StepStatus.INTERRUPTED), generating = false),
        )
    }

    @Test fun stoppedThenRecoveredReadsDone() {
        // The stop marker sits mid-burst but the last step succeeded.
        assertEquals(
            StepStatus.DONE,
            computeSegmentStatus(
                listOf(StepStatus.FAILED, StepStatus.INTERRUPTED, StepStatus.DONE),
                generating = false,
            ),
        )
    }

    @Test fun runningAndWaitingOutrankFinishedStatuses() {
        assertEquals(
            StepStatus.RUNNING,
            computeSegmentStatus(listOf(StepStatus.FAILED, StepStatus.RUNNING), generating = false),
        )
        assertEquals(
            StepStatus.WAITING,
            computeSegmentStatus(listOf(StepStatus.FAILED, StepStatus.WAITING), generating = false),
        )
    }

    @Test fun deniedLastStepIsDeniedNotFailed() {
        // Audit item 2: a denial is its own outcome on the work card.
        assertEquals(
            StepStatus.DENIED,
            computeSegmentStatus(listOf(StepStatus.DONE, StepStatus.DENIED), generating = false),
        )
        assertEquals(
            StepStatus.DONE,
            computeSegmentStatus(listOf(StepStatus.DENIED, StepStatus.DONE), generating = false),
        )
    }

    @Test fun reasoningOnlySegmentIsRunningWhileGenerating() {
        assertEquals(StepStatus.RUNNING, computeSegmentStatus(emptyList(), generating = true))
        assertEquals(StepStatus.DONE, computeSegmentStatus(emptyList(), generating = false))
    }

    @Test fun liveSegmentStaysRunningUntilTurnEnds() {
        // Tools done but the final answer still streams: not yet
        // "Worked for …".
        assertEquals(
            StepStatus.RUNNING,
            computeSegmentStatus(
                listOf(StepStatus.DONE), generating = true, liveSegment = true,
            ),
        )
        assertEquals(
            StepStatus.RUNNING,
            computeSegmentStatus(
                listOf(StepStatus.FAILED), generating = true, liveSegment = true,
            ),
        )
        // An old segment in the same chat keeps its frozen outcome.
        assertEquals(
            StepStatus.DONE,
            computeSegmentStatus(
                listOf(StepStatus.DONE), generating = true, liveSegment = false,
            ),
        )
        // Interrupted is terminal even while generating.
        assertEquals(
            StepStatus.INTERRUPTED,
            computeSegmentStatus(
                listOf(StepStatus.INTERRUPTED),
                generating = true, liveSegment = true,
            ),
        )
        // Turn over: the live segment collapses as before.
        assertEquals(
            StepStatus.DONE,
            computeSegmentStatus(
                listOf(StepStatus.DONE), generating = false, liveSegment = true,
            ),
        )
    }

    @Test fun failedLabelNamesTheFailedStepNotTheLastStep() {
        // Linda's list step failed, the later steps succeeded: the label
        // must name the list step, never the successful last step.
        val steps = listOf(
            tool("fs.list", """{"path":"svg"}"""),
            tool("fs.list", "{}"),
            tool("txt.read", """{"path":"test.txt"}"""),
        )
        val statuses = listOf(StepStatus.FAILED, StepStatus.DONE, StepStatus.DONE)
        assertEquals(
            "Lỗi khi xem danh sách file trong thư mục svg",
            failedStepLabel(steps, statuses),
        )
    }

    @Test fun failedLabelNamesTheLastFailedStep() {
        // Bob: the search succeeded, the fetch at the end failed — the
        // label names the fetch, not the search.
        val steps = listOf(
            tool("web.search", """{"query":"tin mới"}"""),
            tool("web.fetch", """{"url":"https://example.com/tin"}"""),
        )
        val statuses = listOf(StepStatus.DONE, StepStatus.FAILED)
        assertEquals("Lỗi khi mở trang https://example.com/tin", failedStepLabel(steps, statuses))
    }

    @Test fun failedLabelIsNullWhenNothingFailed() {
        val steps = listOf(tool("txt.read", """{"path":"test.txt"}"""))
        assertNull(failedStepLabel(steps, listOf(StepStatus.DONE)))
    }
}
