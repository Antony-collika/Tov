package com.example.byokchat.util

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        val budget = ModelTimeBudget(budgetMs = 180_000, startedAtMs = 0)
        budget.addModelSegment(0, 120_000)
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
        assertEquals(60L * 60_000L, budget.wallCapMs)
        assertFalse(budget.wallCapExceeded(59L * 60_000L))
        assertTrue(budget.wallCapExceeded(61L * 60_000L))
        budget.addApprovalWait(60L * 60_000L)
        assertFalse(budget.wallCapExceeded(61L * 60_000L))
        assertTrue(budget.wallCapExceeded(121L * 60_000L))
    }

    @Test
    fun `worked includes tool waiting and excludes approval waiting`() {
        assertEquals(600_000, workedElapsedMs(0, 660_000, 60_000))
        assertEquals(660_000, workedElapsedMs(0, 660_000, 0))
        assertEquals(0, workedElapsedMs(0, 10_000, 60_000))
    }

    @Test
    fun `awaitingUser records the wait on the tracker and its parent`() = runBlocking {
        val parent = ApprovalWaitTracker()
        val child = ApprovalWaitTracker(parent)
        withContext(child) {
            awaitingUser { }
        }
        child.add(5_000)
        assertEquals(5_000, child.totalMs)
        assertEquals(5_000, parent.totalMs)
    }

    @Test
    fun `awaitingUser without a tracker just runs the block`() = runBlocking {
        assertEquals(42, awaitingUser { 42 })
    }
}
