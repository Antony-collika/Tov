package com.example.byokchat.ui

import com.example.byokchat.ai.AiToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkPillStatusTest {

    private var nextCall = 0
    private fun tool(uid: String, args: String) =
        WorkStep.Tool(AiToolCall("c${nextCall++}", "some_name", args, uid = uid), null)

    @Test fun lindaPatternRecoveredFailureIsDone() {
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
        assertEquals(
            StepStatus.INTERRUPTED,
            computeSegmentStatus(listOf(StepStatus.FAILED, StepStatus.INTERRUPTED), generating = false),
        )
    }

    @Test fun stoppedThenRecoveredReadsDone() {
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
        assertEquals(
            StepStatus.DONE,
            computeSegmentStatus(
                listOf(StepStatus.DONE), generating = true, liveSegment = false,
            ),
        )
        assertEquals(
            StepStatus.INTERRUPTED,
            computeSegmentStatus(
                listOf(StepStatus.INTERRUPTED),
                generating = true, liveSegment = true,
            ),
        )
        assertEquals(
            StepStatus.DONE,
            computeSegmentStatus(
                listOf(StepStatus.DONE), generating = false, liveSegment = true,
            ),
        )
    }

    @Test fun failedLabelNamesTheFailedStepNotTheLastStep() {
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
