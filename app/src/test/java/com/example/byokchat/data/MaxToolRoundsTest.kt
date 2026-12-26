package com.example.byokchat.data

import com.example.byokchat.chat.ChatEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class MaxToolRoundsTest {

    @Test
    fun `default is 12`() {
        assertEquals(12, MAX_TOOL_ROUNDS_DEFAULT)
    }

    @Test
    fun `default matches the engine constant`() {
        assertEquals(ChatEngine.MAX_TOOL_ROUNDS, MAX_TOOL_ROUNDS_DEFAULT)
    }

    @Test
    fun `clamp keeps in-range values`() {
        assertEquals(1, clampMaxToolRounds(1))
        assertEquals(12, clampMaxToolRounds(12))
        assertEquals(50, clampMaxToolRounds(50))
    }

    @Test
    fun `clamp floors below 1`() {
        assertEquals(1, clampMaxToolRounds(0))
        assertEquals(1, clampMaxToolRounds(-5))
    }

    @Test
    fun `clamp caps above 50`() {
        assertEquals(50, clampMaxToolRounds(51))
        assertEquals(50, clampMaxToolRounds(999))
    }
}
