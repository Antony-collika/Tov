package com.example.byokchat.util

import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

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

suspend fun <T> awaitingUser(block: suspend () -> T): T {
    val tracker = currentCoroutineContext()[ApprovalWaitTracker]
    val startedAt = System.currentTimeMillis()
    try {
        return block()
    } finally {
        tracker?.add(System.currentTimeMillis() - startedAt)
    }
}

class ModelTimeBudget(
    val budgetMs: Long,
    private val startedAtMs: Long,
    val wallCapMs: Long = maxOf(budgetMs * WALL_CAP_MULTIPLIER, MIN_WALL_CAP_MS),
) {
    var modelMs: Long = 0
        private set
    var approvalWaitMs: Long = 0
        private set

    fun addModelSegment(startMs: Long, endMs: Long) {
        if (endMs > startMs) modelMs += endMs - startMs
    }

    fun addApprovalWait(ms: Long) {
        if (ms > 0) approvalWaitMs += ms
    }

    fun budgetExceeded(): Boolean = modelMs > budgetMs

    fun wallCapExceeded(nowMs: Long): Boolean =
        nowMs - startedAtMs - approvalWaitMs > wallCapMs

    companion object {
        const val WALL_CAP_MULTIPLIER = 20L
        const val MIN_WALL_CAP_MS = 60L * 60_000L
    }
}

fun workedElapsedMs(startedAtMs: Long, lastActivityAtMs: Long, approvalWaitMs: Long): Long =
    (lastActivityAtMs - startedAtMs - approvalWaitMs).coerceAtLeast(0)
