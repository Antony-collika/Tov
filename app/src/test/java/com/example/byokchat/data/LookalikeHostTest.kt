package com.example.byokchat.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test cảnh báo lookalike (11/12/2026, web-session MVP, brief §5
 * layer 5): host giả mạo gần giống host đã duyệt thì phải cờ, host
 * khác hẳn thì không.
 */
class LookalikeHostTest {

    private val approved = setOf("example.com")

    @Test
    fun `one digit swapped for a letter is flagged`() {
        assertTrue(isLookalikeHost("examp1e.com", approved))
    }

    @Test
    fun `zero swapped for o is flagged`() {
        assertTrue(isLookalikeHost("examp1e.com", approved))
        assertTrue(isLookalikeHost("example.c0m", approved))
    }

    @Test
    fun `rn swapped for m is flagged`() {
        // "exarnple" đọc lên gần như "example" (rn ~ m).
        assertTrue(isLookalikeHost("exarnple.com", approved))
    }

    @Test
    fun `added hyphens are flagged`() {
        // Hai gạch ngang chèn thêm: khoảng cách thường là 2, nhưng bỏ
        // hết gạch ngang thì hai host giống hệt nhau.
        assertTrue(isLookalikeHost("ex-am-ple.com", approved))
    }

    @Test
    fun `removed hyphens are flagged`() {
        assertTrue(isLookalikeHost("example.com", setOf("ex-am-ple.com")))
    }

    @Test
    fun `single character difference is flagged`() {
        assertTrue(isLookalikeHost("examplf.com", approved))
        assertTrue(isLookalikeHost("exbmple.com", approved))
    }

    @Test
    fun `unrelated host is not flagged`() {
        assertFalse(isLookalikeHost("other.com", approved))
        assertFalse(isLookalikeHost("google.com", approved))
    }

    @Test
    fun `exact match is not a lookalike`() {
        assertFalse(isLookalikeHost("example.com", approved))
        assertFalse(isLookalikeHost("EXAMPLE.COM", approved))
    }

    @Test
    fun `subdomain of an approved host is not a lookalike`() {
        assertFalse(isLookalikeHost("mail.example.com", approved))
        assertFalse(isLookalikeHost("login.example.com", approved))
    }

    @Test
    fun `empty approved set flags nothing`() {
        assertFalse(isLookalikeHost("examp1e.com", emptySet()))
    }
}
