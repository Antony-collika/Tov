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
    fun `added hyphen is flagged`() {
        assertTrue(isLookalikeHost("example-com.com", approved))
    }

    @Test
    fun `removed hyphen is flagged`() {
        assertTrue(isLookalikeHost("example.com", setOf("example-com.com")))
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
