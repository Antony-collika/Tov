package com.example.byokchat.chat

import com.example.byokchat.data.ContextLimits
import com.example.byokchat.data.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ContextUsageTest {

    private fun row(
        id: String = "m1",
        turnId: String = "t1",
        turnNo: Int = 1,
        role: String = "user",
        text: String = "hello",
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        turnId = turnId,
        turnNo = turnNo,
        seq = 1,
        role = role,
        text = text,
        createdAt = 0,
    )

    @Test
    fun `no newer or dropped turns returns last total unchanged`() {
        val rows = listOf(
            row(id = "u1", turnNo = 1, role = "user", text = "hello"),
            row(id = "a1", turnNo = 1, role = "assistant", text = "hello world, this is a long reply"),
        )
        assertEquals(1000, realUsedTokens(1000, 1, rows, emptySet()))
    }

    @Test
    fun `newer turns are added by estimate`() {
        val rows = listOf(
            row(id = "u2", turnId = "t2", turnNo = 2, text = "hello"),
            row(id = "a2", turnId = "t2", turnNo = 2, role = "assistant", text = "hello world"),
        )
        assertEquals(1018, realUsedTokens(1000, 1, rows, emptySet()))
    }

    @Test
    fun `dropped turns are subtracted`() {
        val rows = listOf(row(id = "u1", turnId = "t1", turnNo = 1, text = "hello"))
        assertEquals(992, realUsedTokens(1000, 2, rows, setOf("t1")))
    }

    @Test
    fun `result never goes below zero`() {
        val rows = listOf(row(id = "u1", turnId = "t1", turnNo = 1, text = "hello"))
        assertEquals(0, realUsedTokens(5, 2, rows, setOf("t1")))
    }

    @Test
    fun `default global limit is one of the slider stops`() {
        assertEquals(100_000, ContextLimits.DEFAULT_GLOBAL)
        assertEquals(ContextLimits.DEFAULT_GLOBAL, ContextLimits.snapToStop(100_000))
        assertEquals(100_000, ContextLimits.snapToStop(90_000))
        assertEquals(128_000, ContextLimits.snapToStop(150_000))
    }
}
