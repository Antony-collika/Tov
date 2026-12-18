package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptScopeTest {

    @Test
    fun `default scope is current page`() {
        assertEquals(ScriptScopeLevel.CURRENT_PAGE, BrowserSettings().scriptScope)
        assertEquals(
            ScriptScopeLevel.CURRENT_PAGE,
            ScriptScopeLevel.fromName(null),
        )
        assertEquals(
            ScriptScopeLevel.CURRENT_PAGE,
            ScriptScopeLevel.fromName("nonsense"),
        )
        assertEquals(
            ScriptScopeLevel.CURRENT_TAB,
            ScriptScopeLevel.fromName("CURRENT_TAB"),
        )
    }

    @Test
    fun `current page stops on leaving the page but not on anchor jump`() {
        val start = "https://example.com/shorts/1"
        assertNull(
            ScriptLifetime.violation(
                ScriptScopeLevel.CURRENT_PAGE, start, true, "$start#comments",
            ),
        )
        val cause = ScriptLifetime.violation(
            ScriptScopeLevel.CURRENT_PAGE, start, true,
            "https://example.com/shorts/2",
        )
        assertTrue(cause!!.contains("Current page"))
        assertTrue(cause.contains("example.com/shorts/1"))
    }

    @Test
    fun `current tab survives navigation in the same tab`() {
        assertNull(
            ScriptLifetime.violation(
                ScriptScopeLevel.CURRENT_TAB,
                "https://example.com/login", true,
                "https://example.com/home",
            ),
        )
    }

    @Test
    fun `closing the tab stops every level`() {
        for (level in ScriptScopeLevel.entries) {
            val cause = ScriptLifetime.violation(
                level, "https://example.com/", false, "",
            )
            assertTrue(cause!!.contains("tab"))
            assertTrue(cause.contains("closed"))
        }
    }

    @Test
    fun `guard registers timers and clears them on page change`() {
        val js = ScriptLifetime.installGuardJs(
            ScriptScopeLevel.CURRENT_PAGE,
            "https://example.com/shorts/1#x", "run-1",
        )
        assertTrue(js.contains("run-1"))
        assertTrue(js.contains("https://example.com/shorts/1"))
        assertTrue(js.contains("__tovScopeStop"))
        assertTrue(js.contains("location.href"))
        val tabJs = ScriptLifetime.installGuardJs(
            ScriptScopeLevel.CURRENT_TAB, "https://example.com/", "run-2",
        )
        assertTrue(tabJs.contains("CURRENT_TAB"))
        assertTrue(ScriptLifetime.stopGuardJs("run-1").contains("run-1"))
    }
}
