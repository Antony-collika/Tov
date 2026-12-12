package com.example.byokchat.util

import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Run timing rules (Duy, 12/12/2026):
 *
 * 1. The tool-round timeout budget counts MODEL time only — from the
 *    request being sent to the provider until the reply is fully
 *    received, accumulated across rounds. Tool execution (page loads,
 *    settle waits, tool network) and waiting for the user to approve
 *    or answer never drain the budget: a slow network must not punish
 *    the model. The provider network time inside a model segment
 *    stays counted — it cannot be separated from the model's own
 *    time from the phone, and that is accepted.
 * 2. The displayed "Worked for …" is the total elapsed time of the
 *    burst INCLUDING tool waiting (that is what "worked for" means),
 *    but EXCLUDING time spent waiting for the user to approve or
 *    answer — that is the agent legitimately resting, not working.
 */

/**
 * Accumulates the approval/answer waiting time of one tool call.
 * Installed as a coroutine-context element by the tool registry around
 * each tool execution; every user-wait gate (tool Ask confirmation,
 * ask_user, browser script/site/sensitive approval, login gate,
 * Android permission dialog) reports its wait through [awaitingUser].
 * A nested tracker (a sub-agent's tool inside Main's delegate call,
 * when the context propagates) also feeds its parent, so the outer
 * burst's worked time excludes the same rest.
 */
class ApprovalWaitTracker(
    private val parent: ApprovalWaitTracker? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ApprovalWaitTracker>

    private val total = AtomicLong(0)

    val totalMs: Long get() = total.get()

    fun add(ms: Long) {
        if (ms <= 0) return
        total.addAndGet(ms)
        parent?.add(ms)
    }
}

/**
 * Run [block] as a user-wait gate: however long it suspends waiting
 * for the user is recorded on the current [ApprovalWaitTracker] (if
 * any), even when the wait is cancelled or times out — the agent was
 * resting for that whole stretch either way.
 */
suspend fun <T> awaitingUser(block: suspend () -> T): T {
    val tracker = currentCoroutineContext()[ApprovalWaitTracker]
    val startedAt = System.currentTimeMillis()
    try {
        return block()
    } finally {
        tracker?.add(System.currentTimeMillis() - startedAt)
    }
}

/**
 * The model-time budget of one run (Main turn or sub run). Pure
 * accumulation, so it is unit-testable without Android: the caller
 * reports each model segment and each approval wait, and checks
 * between rounds like the round cap.
 *
 * [wallCapMs] is only an anti-hang safety net: a run whose non-rest
 * wall time (model + tools, approval waits excluded) passes it is
 * stopped even if the model budget remains — a tool hung forever
 * must not keep a run alive unnoticed. It is set far above the model
 * budget so it never bites in normal use.
 */
class ModelTimeBudget(
    val budgetMs: Long,
    private val startedAtMs: Long,
    val wallCapMs: Long = maxOf(budgetMs * WALL_CAP_MULTIPLIER, MIN_WALL_CAP_MS),
) {
    var modelMs: Long = 0
        private set
    var approvalWaitMs: Long = 0
        private set

    /** One model segment: request sent → reply fully received. */
    fun addModelSegment(startMs: Long, endMs: Long) {
        if (endMs > startMs) modelMs += endMs - startMs
    }

    /** Time spent waiting for the user to approve or answer. */
    fun addApprovalWait(ms: Long) {
        if (ms > 0) approvalWaitMs += ms
    }

    /** The model-time budget is used up. Tool and approval time never count here. */
    fun budgetExceeded(): Boolean = modelMs > budgetMs

    /** Anti-hang net: non-rest wall time (approval waits excluded) past the wide cap. */
    fun wallCapExceeded(nowMs: Long): Boolean =
        nowMs - startedAtMs - approvalWaitMs > wallCapMs

    companion object {
        const val WALL_CAP_MULTIPLIER = 20L
        const val MIN_WALL_CAP_MS = 60L * 60_000L
    }
}

/**
 * Displayed worked time of one burst: total elapsed (tool waiting
 * included) minus approval/answer waiting (the agent resting).
 */
fun workedElapsedMs(startedAtMs: Long, lastActivityAtMs: Long, approvalWaitMs: Long): Long =
    (lastActivityAtMs - startedAtMs - approvalWaitMs).coerceAtLeast(0)
