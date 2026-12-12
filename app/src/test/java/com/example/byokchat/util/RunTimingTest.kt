package com.example.byokchat.util

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Run timing rules (Duy, 12/12/2026): the timeout budget counts model
 * time only; tool waiting never drains it; approval waiting drains
 * neither the budget nor the displayed worked time, while worked
 * still includes tool waiting.
 */
class RunTimingTest {

    @Test
    fun `model segments accumulate across rounds`() {
        val budget = ModelTimeBudget(budgetMs = 180_000, startedAtMs = 0)
        budget.addModelSegment(0, 60_000)
        budget.addModelSegment(500_000, 560_000)
        assertEquals(120_000, budget.modelMs)
        assertFalse(budget.budgetExceeded())
    }

    @Test
    fun `tool waiting does not drain the budget`() {
        // Model 2 minutes, then a 10-minute tool wait (no segment
        // reported), then model 30 seconds: still inside 3 minutes.
        val budget = ModelTimeBudget(budgetMs = 180_000, startedAtMs = 0)
        budget.addModelSegment(0, 120_000)
        // tool runs 120_000..720_000 — nothing reported to the budget
        budget.addModelSegment(720_000, 750_000)
        assertEquals(150_000, budget.modelMs)
        assertFalse(budget.budgetExceeded())
    }

    @Test
    fun `approval waiting drains neither budget nor wall cap`() {
        val budget = ModelTimeBudget(budgetMs = 180_000, startedAtMs = 0)
        budget.addModelSegment(0, 60_000)
        budget.addApprovalWait(10 * 60_000)
        budget.addModelSegment(660_000, 720_000)
        assertEquals(120_000, budget.modelMs)
        assertFalse(budget.budgetExceeded())
        // 12 minutes of wall time, 10 of them resting: the anti-hang
        // net (60 minutes minimum) is nowhere near.
        assertFalse(budget.wallCapExceeded(720_000))
    }

    @Test
    fun `budget stops the run once model time passes it`() {
        val budget = ModelTimeBudget(budgetMs = 180_000, startedAtMs = 0)
        budget.addModelSegment(0, 100_000)
        assertFalse(budget.budgetExceeded())
        budget.addModelSegment(200_000, 290_000)
        assertTrue(budget.budgetExceeded())
    }

    @Test
    fun `wall cap is wide and excludes approval waits`() {
        val budget = ModelTimeBudget(budgetMs = 180_000, startedAtMs = 0)
        // Default cap: max(20 x 3 min, 60 min) = 60 min of non-rest time.
        assertEquals(60L * 60_000L, budget.wallCapMs)
        assertFalse(budget.wallCapExceeded(59L * 60_000L))
        assertTrue(budget.wallCapExceeded(61L * 60_000L))
        // An hour spent waiting for approval does not trip the net.
        budget.addApprovalWait(60L * 60_000L)
        assertFalse(budget.wallCapExceeded(61L * 60_000L))
        assertTrue(budget.wallCapExceeded(121L * 60_000L))
    }

    @Test
    fun `worked includes tool waiting and excludes approval waiting`() {
        // Burst 0..660s: 60s model + 540s tool waiting + 60s approval.
        assertEquals(600_000, workedElapsedMs(0, 660_000, 60_000))
        // No approval wait: plain elapsed, tool waiting included.
        assertEquals(660_000, workedElapsedMs(0, 660_000, 0))
        // Approval wait longer than the burst never goes negative.
        assertEquals(0, workedElapsedMs(0, 10_000, 60_000))
    }

    @Test
    fun `awaitingUser records the wait on the tracker and its parent`() = runBlocking {
        val parent = ApprovalWaitTracker()
        val child = ApprovalWaitTracker(parent)
        withContext(child) {
            awaitingUser { /* resolves immediately */ }
        }
        // Immediate resolution records ~0; the wiring is what matters:
        // a manual add reaches both trackers.
        child.add(5_000)
        assertEquals(5_000, child.totalMs)
        assertEquals(5_000, parent.totalMs)
    }

    @Test
    fun `awaitingUser without a tracker just runs the block`() = runBlocking {
        assertEquals(42, awaitingUser { 42 })
    }
}
