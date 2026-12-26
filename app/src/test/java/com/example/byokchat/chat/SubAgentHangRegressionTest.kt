package com.example.byokchat.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubAgentHangRegressionTest {

    @Test
    fun delegateWithContextReturnsWhenSubJobIsCompleted() = runBlocking {
        val result = withTimeout(10_000) {
            withContext(Dispatchers.Default) {
                val subJob = Job(parent = currentCoroutineContext()[Job])
                try {
                    withContext(subJob) { "sub-work-done" }
                } finally {
                    subJob.complete()
                }
                "delegate-result"
            }
        }
        assertEquals("delegate-result", result)
    }

    @Test
    fun delegateWithContextHangsWhenSubJobIsNeverCompleted() = runBlocking {
        val result = withTimeoutOrNull(2_000) {
            withContext(Dispatchers.Default) {
                val subJob = Job(parent = currentCoroutineContext()[Job])
                try {
                    withContext(subJob) { "sub-work-done" }
                } finally {
                }
                "delegate-result"
            }
        }
        assertNull(result)
    }
}
