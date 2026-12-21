package com.example.byokchat.browser

import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.BrowserVaultStore
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.DistilledPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * Discard/restore wiring with a fake driver per tab: opening
 * more tabs than the live limit discards the least recently
 * used inactive ones (never the viewed tab), and switching
 * back restores the saved state instead of a blank page.
 * Real WebView save/restore is device behaviour.
 */
private class DiscardFakeVaultStore : BrowserVaultStore {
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

private class DiscardFakeHostPolicy : BrowserHostPolicy {
    override fun isApproved(host: String): Boolean = true
    override fun setApproved(host: String, approved: Boolean) = Unit
    override fun approvedHosts(): Set<String> = emptySet()
}

private class DiscardFakeDriver : BrowserDriver {
    var pageUrl = ""
    var destroyed = false
    var saveCalls = 0
    var restoreCalls = 0
    val loads = mutableListOf<String>()

    override val hasLiveWebView: Boolean get() = !destroyed

    override suspend fun loadUrl(url: String): LoadResult {
        loads += url
        pageUrl = url
        return LoadResult(url, "Title $url", true, null)
    }

    override suspend fun loadBlank() {
        pageUrl = "about:blank"
    }

    override suspend fun currentUrl(): String = pageUrl
    override suspend fun currentTitle(): String = "Title $pageUrl"
    override suspend fun evaluateJs(script: String, timeoutMs: Long): String = "null"
    override suspend fun scanPage(): DistilledPage = DistilledPage(readyState = "complete")
    override suspend fun getPageText(): String = ""
    override suspend fun getElementText(selector: String): String = ""
    override suspend fun clickElement(selector: String) = Unit
    override suspend fun fillField(selector: String, value: String): String? = value
    override suspend fun selectOptions(selector: String, values: List<String>) = Unit
    override suspend fun scroll(direction: String, amount: Int): ScrollPosition =
        ScrollPosition(0, 0, 360, 640, 360, 640)

    override suspend fun pressKeys(keys: String) = Unit
    override suspend fun goBack(): Boolean = false
    override suspend fun goForward(): Boolean = false
    override suspend fun canGoBack(): Boolean = true
    override suspend fun canGoForward(): Boolean = false
    override suspend fun screenshot(): ByteArray? = byteArrayOf(1)

    override suspend fun saveTabState(includeForm: Boolean): SavedTabState? {
        saveCalls++
        if (pageUrl.isBlank()) return null
        return SavedTabState(
            stateBytes = byteArrayOf(7, 7, 7),
            scrollX = 0,
            scrollY = 420,
            formJson = if (includeForm) "[]" else null,
            url = pageUrl,
        )
    }

    override suspend fun restoreTabState(state: SavedTabState): TabRestoreOutcome {
        restoreCalls++
        pageUrl = state.url
        return TabRestoreOutcome(true)
    }

    override suspend fun destroy() {
        destroyed = true
    }
}

class TabDiscardSessionTest {

    @Test
    fun `tabs over the live limit discard LRU and restore on switch`() = runBlocking {
        val drivers = mutableListOf<DiscardFakeDriver>()
        val dir = Files.createTempDirectory("tab-discard-test").toFile()
        val session = BrowserSession(
            vault = BrowserVault(DiscardFakeVaultStore()),
            auditLog = BrowserAuditLog(dir),
            hostPolicy = DiscardFakeHostPolicy(),
            driverFactory = { DiscardFakeDriver().also { drivers += it } },
            scope = CoroutineScope(Dispatchers.Default),
            autoTickTimer = false,
            settleTimeoutMs = 2_000L,
            settlePollMs = 20L,
            settleQuietMs = 50L,
            settleUnknownMs = 100L,
            settleLoadedAcceptMs = 300L,
        )
        // Initial tab plus eight opened tabs, each navigated so
        // it holds a live driver. The viewed tab keeps moving to
        // the newest; the oldest inactive tabs must be discarded.
        session.navigate("https://example.com/0", agentDriven = false)
        for (i in 1..8) {
            session.openUserTab(url = "https://example.com/$i")
            delay(5)
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline &&
            session.tabs.value.count { it.discarded } < 3
        ) {
            delay(50)
        }
        val tabs = session.tabs.value
        assertEquals(9, tabs.size)
        val discarded = tabs.filter { it.discarded }
        assertTrue(
            "expected at least 3 discarded, got ${discarded.size}",
            discarded.size >= 3,
        )
        // The viewed tab is never discarded, metadata survives.
        val viewed = tabs.first { it.isActive }
        assertFalse(viewed.discarded)
        assertTrue(discarded.all { it.url.startsWith("https://example.com/") })
        assertTrue(drivers.any { it.destroyed && it.saveCalls > 0 })

        // Switching to a discarded tab restores its saved state.
        val target = discarded.first()
        val snapshot = session.switchTabByUser(target.id)
        assertTrue(snapshot.ok)
        val restored = session.tabs.value.first { it.id == target.id }
        assertFalse(restored.discarded)
        assertEquals(target.url, restored.url)
        assertTrue(drivers.any { it.restoreCalls > 0 })
    }
}
