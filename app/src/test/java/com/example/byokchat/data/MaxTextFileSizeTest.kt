package com.example.byokchat.data

import com.example.byokchat.chat.MAX_TEXT_FILE_BYTES
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Test cho "Max text file size" (08/12/2026, Duy): giới hạn file text
 * đính kèm trong chat từng fix cứng 100 KB, giờ user chỉnh được tới
 * 2 MB — nhiều model có context window tới hàng triệu token.
 * SettingsRepository cần Android Context nên không khởi tạo được trong
 * unit test thuần (không có Robolectric) — test ở đây bao phủ logic thuần
 * (mặc định + kẹp) mà setter dùng.
 */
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
