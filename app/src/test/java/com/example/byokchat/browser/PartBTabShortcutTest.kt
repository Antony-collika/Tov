package com.example.byokchat.browser

import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.BrowserVaultStore
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.DistilledPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * Part B (Duy, 24/12/2026): system Back / opener, tab grid
 * close, shortcuts CRUD + reorder, favicon cache bounds.
 */

class PartBTabShortcutTest {

    // ------------------------------------------------------ Back policy

    @Test
    fun `system back walks history first even for a child tab`() {
        assertEquals(
            SystemBackAction.HISTORY_BACK,
            SystemBackPolicy.decide(
                canGoBack = true, openerExists = true,
                agentDrivingWeb = false,
            ),
        )
    }

    @Test
    fun `child tab at history start closes to opener`() {
        assertEquals(
            SystemBackAction.CLOSE_TO_OPENER,
            SystemBackPolicy.decide(
                canGoBack = false, openerExists = true,
                agentDrivingWeb = false,
            ),
        )
    }

    @Test
    fun `root tab at history start goes to chat`() {
        assertEquals(
            SystemBackAction.GO_TO_CHAT,
            SystemBackPolicy.decide(
                canGoBack = false, openerExists = false,
                agentDrivingWeb = false,
            ),
        )
    }

    @Test
    fun `agent driving web blocks system back`() {
        assertEquals(
            SystemBackAction.BLOCKED_AGENT_DRIVING,
            SystemBackPolicy.decide(
                canGoBack = true, openerExists = true,
                agentDrivingWeb = true,
            ),
        )
    }

    @Test
    fun `bottom back is history only and dims at the start`() {
        assertTrue(SystemBackPolicy.bottomBackEnabled(true))
        assertFalse(SystemBackPolicy.bottomBackEnabled(false))
    }

    @Test
    fun `dangling or self opener becomes root`() {
        assertNull(OpenerPolicy.validOpener("gone", "me", setOf("me", "a")))
        assertNull(OpenerPolicy.validOpener("me", "me", setOf("me")))
        assertNull(OpenerPolicy.validOpener(null, "me", setOf("me")))
        assertEquals("a", OpenerPolicy.validOpener("a", "me", setOf("me", "a")))
    }

    @Test
    fun `persisted opener needs a persisted opener tab`() {
        val root = PersistedTab("root", "https://a.example", "A", TabMode.USER, 0, 1)
        val child = PersistedTab(
            "child", "https://b.example", "B", TabMode.USER, 1, 2,
            openerTabId = "root",
        )
        val orphan = PersistedTab(
            "orphan", "https://c.example", "C", TabMode.USER, 2, 3,
            openerTabId = "incognito-tab",
        )
        val incognito = PersistedTab(
            "incognito-tab", "https://d.example", "D",
            TabMode.INCOGNITO, 3, 4, openerTabId = "root",
        )
        val kept = BrowserStore.persistableTabs(
            listOf(root, child, orphan, incognito),
        )
        assertEquals(listOf("root", "child", "orphan"), kept.map { it.id })
        assertEquals("root", kept[1].openerTabId)
        // The incognito opener never reaches disk, so its child
        // is persisted as a root tab.
        assertNull(kept[2].openerTabId)
    }

    // ------------------------------------------------------ tab grid

    @Test
    fun `grid close picks opener then neighbour and stays usable`() {
        val ids = listOf("a", "b", "c")
        assertEquals(
            "a", TabGridPolicy.viewedAfterClose(ids, "b", preferredId = "a"),
        )
        assertEquals("c", TabGridPolicy.viewedAfterClose(ids, "b"))
        assertEquals("b", TabGridPolicy.viewedAfterClose(ids, "c"))
        assertNull(TabGridPolicy.viewedAfterClose(listOf("a"), "a"))
        // Closing a background card never moves the viewed tab:
        // the caller only reassigns when the closed tab was viewed,
        // and the neighbour rule above covers that case.
    }

    @Test
    fun `tab search matches title host and url`() {
        val tabs = listOf(
            TabInfo("1", "https://news.example/story", "Morning news", true),
            TabInfo("2", "https://shop.example", "Shop", false),
        )
        assertEquals(listOf("1"), TabGridPolicy.filterTabs(tabs, "news").map { it.id })
        assertEquals(listOf("2"), TabGridPolicy.filterTabs(tabs, "SHOP").map { it.id })
        assertEquals(2, TabGridPolicy.filterTabs(tabs, "  ").size)
        assertTrue(TabGridPolicy.filterTabs(tabs, "zzz").isEmpty())
    }

    // ------------------------------------------------------ shortcuts

    @Test
    fun `shortcut add normalizes and rejects search text`() {
        val (list, result) = Shortcuts.add(
            emptyList(), "s1", "News", "news.example", now = 1,
        )
        assertEquals(ShortcutAddResult.ADDED, result)
        assertEquals("https://news.example", list.single().url)
        val (same, invalid) = Shortcuts.add(
            list, "s2", "Search", "two words", now = 2,
        )
        assertEquals(ShortcutAddResult.INVALID, invalid)
        assertEquals(list, same)
    }

    @Test
    fun `duplicate shortcut url updates name in place`() {
        val first = Shortcuts.add(emptyList(), "s1", "Old", "a.example", 1).first
        val withOther = Shortcuts.add(first, "s2", "Other", "b.example", 2).first
        val (updated, result) = Shortcuts.add(
            withOther, "s3", "New name", "https://a.example", 3,
        )
        assertEquals(ShortcutAddResult.UPDATED_EXISTING, result)
        assertEquals(listOf("s1", "s2"), updated.map { it.id })
        assertEquals("New name", updated[0].name)
    }

    @Test
    fun `shortcut edit delete and reorder`() {
        var list = Shortcuts.add(emptyList(), "s1", "A", "a.example", 1).first
        list = Shortcuts.add(list, "s2", "B", "b.example", 2).first
        list = Shortcuts.add(list, "s3", "C", "c.example", 3).first
        list = Shortcuts.move(list, "s3", -1)
        assertEquals(listOf("s1", "s3", "s2"), list.map { it.id })
        list = Shortcuts.move(list, "s1", -1)
        assertEquals(listOf("s1", "s3", "s2"), list.map { it.id })
        val (edited, editResult) = Shortcuts.edit(list, "s3", "C2", "c2.example")
        assertEquals(ShortcutEditResult.UPDATED, editResult)
        assertEquals("https://c2.example", edited[1].url)
        // Editing onto another shortcut's URL merges: one entry left.
        val (merged, mergeResult) = Shortcuts.edit(
            edited, "s3", "A again", "a.example",
        )
        assertEquals(ShortcutEditResult.MERGED_DUPLICATE, mergeResult)
        assertEquals(listOf("s3", "s2"), merged.map { it.id })
        assertEquals(
            listOf("s2"), Shortcuts.remove(merged, "s3").map { it.id },
        )
        assertEquals(
            ShortcutEditResult.NOT_FOUND,
            Shortcuts.edit(merged, "nope", "X", "x.example").second,
        )
    }

    @Test
    fun `favicon cache is bounded and clears by host`() {
        var cache = FaviconCache.upsert(emptyList(), "www.a.example", "AAA", 1)
        cache = FaviconCache.upsert(cache, "b.example", "BBB", 2)
        cache = FaviconCache.upsert(cache, "www.a.example", "CCC", 3)
        assertEquals(2, cache.size)
        assertEquals("CCC", FaviconCache.forUrl(cache, "https://a.example/x")?.pngBase64)
        val oversized = FaviconCache.upsert(
            cache, "big.example", "x".repeat(FaviconCache.MAX_BASE64_CHARS + 1), 4,
        )
        assertEquals(cache, oversized)
        assertEquals(
            listOf("b.example"),
            FaviconCache.withoutHosts(cache, listOf("a.example")).map { it.host },
        )
    }

    // ------------------------------------------------------ session Back

    private class HistoryDriver : BrowserDriver {
        val stack = mutableListOf<String>()
        var index = -1
        override suspend fun loadUrl(url: String): LoadResult {
            while (stack.size > index + 1) stack.removeAt(stack.lastIndex)
            stack += url
            index = stack.lastIndex
            return LoadResult(url, "Title $url", true, null)
        }
        override suspend fun loadBlank() { loadUrl("about:blank") }
        override suspend fun currentUrl(): String = stack.getOrElse(index) { "" }
        override suspend fun currentTitle(): String = "Title ${currentUrl()}"
        override suspend fun evaluateJs(script: String, timeoutMs: Long) = "null"
        override suspend fun scanPage() = DistilledPage(emptyList())
        override suspend fun getPageText() = ""
        override suspend fun getElementText(selector: String) = ""
        override suspend fun clickElement(selector: String) {}
        override suspend fun fillField(selector: String, value: String): String? = null
        override suspend fun selectOptions(selector: String, values: List<String>) {}
        override suspend fun scroll(direction: String, amount: Int) =
            ScrollPosition(0, 0, 360, 640, 360, 640)
        override suspend fun pressKeys(keys: String) {}
        override suspend fun goBack(): Boolean =
            if (index > 0) { index--; true } else false
        override suspend fun goForward(): Boolean =
            if (index < stack.lastIndex) { index++; true } else false
        override suspend fun canGoBack(): Boolean = index > 0
        override suspend fun canGoForward(): Boolean = index < stack.lastIndex
        override suspend fun screenshot(): ByteArray? = byteArrayOf(1)
        override suspend fun destroy() {}
    }

    private class MapVaultStore : BrowserVaultStore {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private fun newSession(): BrowserSession {
        val dir = Files.createTempDirectory("partb-session-test").toFile()
        return BrowserSession(
            vault = BrowserVault(MapVaultStore()),
            auditLog = BrowserAuditLog(dir),
            hostPolicy = object : BrowserHostPolicy {
                override fun isApproved(host: String) = true
                override fun setApproved(host: String, approved: Boolean) {}
                override fun approvedHosts(): Set<String> = emptySet()
            },
            driverFactory = { HistoryDriver() },
            scope = CoroutineScope(Dispatchers.Default),
            autoTickTimer = false,
        )
    }

    @Test
    fun `system back closes child to opener and reopen restores it`() = runBlocking {
        val session = newSession()
        session.openUserTab(TabMode.USER, "https://root.example")
        val rootId = session.tabs.value.first { it.isActive }.id
        session.openUserTab(
            TabMode.USER, "https://child.example", openerTabId = rootId,
        )
        val child = session.tabs.value.first { it.isActive }
        assertEquals(rootId, child.openerTabId)
        // One more page in the child: Back walks its history first.
        session.navigate("https://child.example/two", agentDriven = false)
        assertEquals(SystemBackAction.HISTORY_BACK, session.systemBack())
        assertTrue(session.tabs.value.any { it.id == child.id })
        // History exhausted: the child closes, the opener shows,
        // and the closed child is reopenable with its opener kept.
        assertEquals(SystemBackAction.CLOSE_TO_OPENER, session.systemBack())
        assertFalse(session.tabs.value.any { it.id == child.id })
        assertEquals(rootId, session.tabs.value.first { it.isActive }.id)
        assertTrue(session.hasClosedTab())
        session.reopenClosedTab()
        val reopened = session.tabs.value.first { it.isActive }
        assertEquals("https://child.example", reopened.url)
        assertEquals(rootId, reopened.openerTabId)
    }

    @Test
    fun `root tab system back goes to chat and keeps the tab`() = runBlocking {
        val session = newSession()
        session.openUserTab(TabMode.USER, "https://root.example")
        val before = session.tabs.value.map { it.id }
        assertEquals(SystemBackAction.GO_TO_CHAT, session.systemBack())
        assertEquals(before, session.tabs.value.map { it.id })
        assertFalse(session.hasClosedTab())
    }

    @Test
    fun `grid undo reopen does not steal the viewed tab`() = runBlocking {
        val session = newSession()
        session.openUserTab(TabMode.USER, "https://a.example")
        session.openUserTab(TabMode.USER, "https://b.example")
        val viewedBefore = session.tabs.value.first { it.isActive }.id
        val other = session.tabs.value.first { it.url == "https://a.example" }
        session.closeTabByUser(other.id)
        assertTrue(session.hasClosedTab())
        session.reopenClosedTab(activate = false)
        assertEquals(viewedBefore, session.tabs.value.first { it.isActive }.id)
        assertTrue(session.tabs.value.any { it.url == "https://a.example" })
    }
}
