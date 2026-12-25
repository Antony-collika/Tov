package com.example.byokchat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake backend cho vault: map trong bộ nhớ, chạy được trên JVM thuần. */
private class FakeBrowserVaultStore : BrowserVaultStore {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }

    override fun keys(): Set<String> = map.keys.toSet()
}

/**
 * Test vault (11/12/2026, web-session MVP, brief §5 layer 1 + §9):
 * round-trip qua fake backend, exact-host matching, mật khẩu không
 * bao giờ lộ trong toString/log. Backend mã hóa thật
 * (EncryptedSharedPreferences) không chạy được trên JVM nên không
 * test ở đây — chỉ test logic qua interface.
 */
class BrowserVaultTest {

    private fun vault() = BrowserVault(FakeBrowserVaultStore())

    @Test
    fun `save then get returns the login`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "s3cr3t!")
        val login = v.getLogin("example.com")
        assertEquals("example.com", login?.host)
        assertEquals("alice", login?.username)
        assertEquals("s3cr3t!", login?.password)
    }

    @Test
    fun `get unknown host returns null`() {
        assertNull(vault().getLogin("example.com"))
    }

    @Test
    fun `delete removes the login`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        v.deleteLogin("example.com")
        assertNull(v.getLogin("example.com"))
        assertTrue(v.listHosts().isEmpty())
    }

    @Test
    fun `save overwrites the previous login for the same host`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "old")
        v.saveLogin("example.com", "bob", "new")
        val login = v.getLogin("example.com")
        assertEquals("bob", login?.username)
        assertEquals("new", login?.password)
        assertEquals(listOf("example.com"), v.listHosts())
    }

    @Test
    fun `listHosts returns sorted normalized hosts`() {
        val v = vault()
        v.saveLogin("zeta.com", "a", "1")
        v.saveLogin("Alpha.com", "b", "2")
        assertEquals(listOf("alpha.com", "zeta.com"), v.listHosts())
    }

    @Test
    fun `host normalization matches scheme case and trailing dot`() {
        val v = vault()
        v.saveLogin("Example.COM.", "alice", "pw")
        assertEquals("alice", v.getLogin("https://example.com/")?.username)
        assertEquals("alice", v.getLogin("EXAMPLE.com")?.username)
    }

    @Test
    fun `suffix host never matches the saved host`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        // Tên miền giả mạo chỉ khác hậu tố — không được khớp.
        assertNull(v.getLogin("evil-example.com"))
        assertNull(v.getLogin("notexample.com"))
        assertNull(v.getLogin("example.com.evil.com"))
    }

    @Test
    fun `subdomain does not match the saved host`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        assertNull(v.getLogin("mail.example.com"))
        assertNull(v.getLogin("login.example.com"))
    }

    @Test
    fun `blank host is ignored`() {
        val v = vault()
        v.saveLogin("   ", "alice", "pw")
        assertTrue(v.listHosts().isEmpty())
        assertNull(v.getLogin(""))
    }

    @Test
    fun `password never appears in toString`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "s3cr3t-password-123")
        val login = v.getLogin("example.com")!!
        assertFalse(login.toString().contains("s3cr3t-password-123"))
        assertTrue(login.toString().contains("***"))
        assertTrue(login.toString().contains("alice"))
    }

    @Test
    fun `getUsername returns only the username`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        assertEquals("alice", v.getUsername("example.com"))
        assertNull(v.getUsername("other.com"))
    }

    @Test
    fun `corrupt stored value returns null instead of crashing`() {
        val store = FakeBrowserVaultStore()
        store.putString("login_example.com", "{not json")
        assertNull(BrowserVault(store).getLogin("example.com"))
    }
}
