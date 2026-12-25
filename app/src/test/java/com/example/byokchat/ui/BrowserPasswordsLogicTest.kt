package com.example.byokchat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserPasswordsLogicTest {

    @Test
    fun searchFiltersHostsCaseInsensitively() {
        val hosts = listOf("example.com", "mail.example.org", "news.site")
        assertEquals(hosts, filterPasswordHosts(hosts, ""))
        assertEquals(hosts, filterPasswordHosts(hosts, "  "))
        assertEquals(
            listOf("example.com", "mail.example.org"),
            filterPasswordHosts(hosts, "EXAMPLE"),
        )
        assertEquals(
            listOf("news.site"),
            filterPasswordHosts(hosts, " news "),
        )
        assertEquals(emptyList<String>(), filterPasswordHosts(hosts, "bank"))
    }

    @Test
    fun countLabelPluralises() {
        assertEquals("None yet", passwordCountLabel(0))
        assertEquals("1 site", passwordCountLabel(1))
        assertEquals("3 sites", passwordCountLabel(3))
        assertEquals("1 account", accountCountLabel(1))
        assertEquals("2 accounts", accountCountLabel(2))
    }

    @Test
    fun newPasswordValidation() {
        assertNull(
            validateNewPassword("example.com", "alice", "pw", emptyList()),
        )
        assertNull(
            validateNewPassword(
                "https://Example.com/login", "alice", "pw", listOf("bob"),
            ),
        )
        assertNotNull(validateNewPassword("", "alice", "pw", emptyList()))
        assertNotNull(validateNewPassword("   ", "alice", "pw", emptyList()))
        assertNotNull(
            validateNewPassword("exa mple.com", "alice", "pw", emptyList()),
        )
        assertNotNull(validateNewPassword("example.com", "alice", "", emptyList()))
        assertNotNull(
            validateNewPassword("example.com", "alice", "   ", emptyList()),
        )
        assertNotNull(
            validateNewPassword(
                "https://example.com", "alice", "pw", listOf("alice"),
            ),
        )
    }

    @Test
    fun editedPasswordValidation() {
        assertNull(validateEditedPassword("alice", "pw", listOf("bob")))
        assertNotNull(validateEditedPassword("bob", "pw", listOf("bob")))
        assertNotNull(validateEditedPassword("alice", "", emptyList()))
        assertNotNull(validateEditedPassword("alice", "   ", emptyList()))
    }

    @Test
    fun backTargets() {
        assertEquals(
            PasswordsNav.List,
            passwordsBackTarget(PasswordsNav.List),
        )
        assertEquals(
            PasswordsNav.List,
            passwordsBackTarget(PasswordsNav.Add),
        )
        assertEquals(
            PasswordsNav.List,
            passwordsBackTarget(PasswordsNav.Detail("example.com")),
        )
        assertEquals(
            PasswordsNav.Detail("example.com"),
            passwordsBackTarget(PasswordsNav.Account("example.com", "alice")),
        )
        assertEquals(
            PasswordsNav.Account("example.com", "alice"),
            passwordsBackTarget(PasswordsNav.Edit("example.com", "alice")),
        )
        assertEquals(
            BrowserSettingsPage.PRIVACY,
            BrowserSettingsHierarchy.parentOf(BrowserSettingsPage.PASSWORDS),
        )
        assertEquals("Passwords", BrowserSettingsPage.PASSWORDS.title)
    }
}
