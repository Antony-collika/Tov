package com.example.byokchat.data

import com.example.byokchat.chat.MAX_TEXT_FILE_BYTES
import org.junit.Assert.assertEquals
import org.junit.Test

class MaxTextFileSizeTest {

    @Test
    fun `default is 100 KB`() {
        assertEquals(100 * 1024, MAX_TEXT_FILE_SIZE_DEFAULT)
        assertEquals(MAX_TEXT_FILE_BYTES, MAX_TEXT_FILE_SIZE_DEFAULT)
    }

    @Test
    fun `clamp keeps in-range values`() {
        assertEquals(1, clampMaxTextFileSizeBytes(1))
        assertEquals(100 * 1024, clampMaxTextFileSizeBytes(100 * 1024))
        assertEquals(2 * 1024 * 1024, clampMaxTextFileSizeBytes(2 * 1024 * 1024))
    }

    @Test
    fun `clamp floors below 1 byte`() {
        assertEquals(1, clampMaxTextFileSizeBytes(0))
        assertEquals(1, clampMaxTextFileSizeBytes(-100))
    }

    @Test
    fun `clamp caps above 2 MB`() {
        assertEquals(2 * 1024 * 1024, clampMaxTextFileSizeBytes(2 * 1024 * 1024 + 1))
        assertEquals(2 * 1024 * 1024, clampMaxTextFileSizeBytes(Int.MAX_VALUE))
    }
}
