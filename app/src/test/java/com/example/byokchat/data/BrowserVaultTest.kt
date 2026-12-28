package com.example.byokchat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

class BrowserVaultTest {

    private fun vault() = BrowserVault(FakeBrowserVaultStore())

    @Test
    fun `save then get returns the login`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "s3cr3t!")
        val login = v.getLogin("example.com", "alice")
        assertEquals("example.com", login?.host)
        assertEquals("alice", login?.username)
        assertEquals("s3cr3t!", login?.password)
    }

    @Test
    fun `get unknown host returns null`() {
        assertNull(vault().getLogins("example.com").firstOrNull())
    }

    @Test
    fun `delete removes the login`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        v.deleteLogin("example.com", "alice")
        assertNull(v.getLogin("example.com", "alice"))
        assertTrue(v.listHosts().isEmpty())
    }

    @Test
    fun `multiple accounts for the same host are kept`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "old")
        v.saveLogin("example.com", "bob", "new")
        v.saveLogin("example.com", "alice", "updated")
        assertEquals(
            listOf("alice", "bob"),
            v.getLogins("example.com").map { it.username },
        )
        assertEquals("updated", v.getLogin("example.com", "alice")?.password)
        assertEquals("new", v.getLogin("example.com", "bob")?.password)
        assertEquals(listOf("example.com"), v.listHosts())
        assertEquals(2, v.listSites().single().usernames.size)
    }

    @Test
    fun `legacy single login format still reads and migrates on save`() {
        val store = FakeBrowserVaultStore()
        store.putString(
            "login_example.com",
            "{\"username\":\"alice\",\"password\":\"legacy\"}",
        )
        val v = BrowserVault(store)
        assertEquals("legacy", v.getLogin("example.com", "alice")?.password)
        v.saveLogin("example.com", "bob", "new")
        assertEquals(
            listOf("alice", "bob"),
            v.getLogins("example.com").map { it.username },
        )
    }

    @Test
    fun `never save hosts are stored per site`() {
        val v = vault()
        assertFalse(v.isNeverSave("example.com"))
        v.setNeverSave("Example.com", true)
        assertTrue(v.isNeverSave("example.com"))
        assertEquals(listOf("example.com"), v.neverSaveHosts())
        v.setNeverSave("example.com", false)
        assertFalse(v.isNeverSave("example.com"))
        assertTrue(v.neverSaveHosts().isEmpty())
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
        assertEquals("alice", v.getLogins("https://example.com/").firstOrNull()?.username)
        assertEquals("alice", v.getLogins("EXAMPLE.com").firstOrNull()?.username)
    }

    @Test
    fun `suffix host never matches the saved host`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        assertTrue(v.getLogins("evil-example.com").isEmpty())
        assertTrue(v.getLogins("notexample.com").isEmpty())
        assertTrue(v.getLogins("example.com.evil.com").isEmpty())
    }

    @Test
    fun `subdomain does not match the saved host`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        assertTrue(v.getLogins("mail.example.com").isEmpty())
        assertTrue(v.getLogins("login.example.com").isEmpty())
    }

    @Test
    fun `blank host is ignored`() {
        val v = vault()
        v.saveLogin("   ", "alice", "pw")
        assertTrue(v.listHosts().isEmpty())
        assertTrue(v.getLogins("").isEmpty())
    }

    @Test
    fun `password never appears in toString`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "s3cr3t-password-123")
        val login = v.getLogin("example.com", "alice")!!
        assertFalse(login.toString().contains("s3cr3t-password-123"))
        assertTrue(login.toString().contains("***"))
        assertTrue(login.toString().contains("alice"))
    }

    @Test
    fun `usernames returns account names without passwords`() {
        val v = vault()
        v.saveLogin("example.com", "alice", "pw")
        v.saveLogin("example.com", "bob", "pw2")
        assertEquals(listOf("alice", "bob"), v.usernames("example.com"))
        assertTrue(v.usernames("other.com").isEmpty())
    }

    @Test
    fun `corrupt stored value returns null instead of crashing`() {
        val store = FakeBrowserVaultStore()
        store.putString("login_example.com", "{not json")
        assertTrue(BrowserVault(store).getLogins("example.com").isEmpty())
    }
}

class LazyBrowserVaultStoreTest {

    @Test
    fun `store opens on first use and only once`() {
        var opens = 0
        val backing = FakeBrowserVaultStore()
        val store = LazyBrowserVaultStore {
            opens++
            backing
        }
        assertEquals(0, opens)
        store.putString("login_example.com", "value")
        assertEquals(1, opens)
        assertEquals("value", store.getString("login_example.com"))
        assertEquals(setOf("login_example.com"), store.keys())
        store.remove("login_example.com")
        assertEquals(1, opens)
    }
}
