package com.example.byokchat.tools

import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.BrowserVaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * API names the model sees (11/12/2026): every registered tool's name
 * must match the providers' function-name rule ^[a-zA-Z0-9_-]+$ — a
 * dotted name (web.navigate) made the whole request fail with a
 * provider 400 on the web agent's first turn. The list below mirrors
 * ToolRegistry.all (ToolRegistry.kt) so the test covers the same tools
 * the app actually offers; keep it in sync when a tool group is added.
 */
class ToolNamesTest {

    // ---------- Minimal fakes for the web tools ----------

    private class FakeVaultStore : BrowserVaultStore {
        private val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }

        override fun remove(key: String) {
            map.remove(key)
        }

        override fun keys(): Set<String> = map.keys
    }

    private class FakeGateway : BrowserSessionGateway {
        private fun snap() = Snapshot(ok = true, url = "https://example.com", title = "Example")
        override suspend fun navigate(url: String) = snap()
        override suspend fun readPage() = snap()
        override suspend fun find(query: String) = snap()
        override suspend fun getText(ref: Int?) = ""
        override suspend fun click(ref: Int) = snap()
        override suspend fun fill(ref: Int, text: String) = snap()
        override suspend fun select(ref: Int, values: List<String>) = snap()
        override suspend fun scroll(direction: String, amount: Int?) = snap()
        override suspend fun key(keys: String) = snap()
        override suspend fun wait(seconds: Int) = snap()
        override suspend fun screenshot(): ScreenshotCapture =
            ScreenshotCapture(byteArrayOf(1), 360, 640, 0)
        override suspend fun newTab(url: String?) = snap()
        override suspend fun listTabs() = snap().copy(tabs = listOf(TabInfo("t1", "https://example.com", "Example")))
        override suspend fun switchTab(id: String) = snap()
        override suspend fun closeTab(id: String) = snap()
        override suspend fun runScriptApproved(
        code: String,
        continuationSites: List<String>,
        continuationAllSites: Boolean,
        continuationIncludeSubdomains: Boolean,
        savedScriptId: String?,
    ) = ""
        override fun currentUrl() = "https://example.com"
        override fun currentTitle() = "Example"
        override fun currentRefs() = emptyList<RefEntry>()
        override fun auditSessionId() = "test-session"
        override suspend fun requestScriptApproval(
            explanation: String,
            verdictClean: Boolean,
            reason: String?,
            code: String,
        ) = ApprovalOutcome.Approved
    }

    private fun tempAudit(): BrowserAuditLog {
        val dir = Files.createTempDirectory("toolnames-test").toFile()
        dir.deleteOnExit()
        return BrowserAuditLog(dir)
    }

    /** Same assembly + offer order as ToolRegistry.all — no registry object needed. */
    private fun allTools(): List<Tool> {
        val web = WebTools.build(
            FakeGateway(),
            ScriptInterpreterDeps { _, _ -> "" },
            BrowserVault(FakeVaultStore()),
            tempAudit(),
        )
        return orderToolsForOffer(
            FsTools.build() + TextTools.build() + DataTools.build() + JsTools.build() +
                DailyTools.build() + WeatherTools.build() + YouTubeTools.build() + MediaTools.build() +
                SubAgentTools.build({ null }) + AskUserTools.build(AskUserBroker()) + web,
        )
    }

    // ---------- Tests ----------

    @Test
    fun everyRegisteredToolNameMatchesProviderPattern() {
        // Fails on the old dotted web names (web.navigate) and passes
        // on the underscored ones (web_navigate).
        val pattern = Regex("^[a-zA-Z0-9_-]+$")
        val bad = allTools().filterNot { pattern.matches(it.defaultName) }
        assertTrue(
            "Tool API names must match ^[a-zA-Z0-9_-]+$ or providers reject the request (400); bad: " +
                bad.joinToString { "${it.uid} -> ${it.defaultName}" },
            bad.isEmpty(),
        )
    }

    @Test
    fun webToolApiNamesAreUnderscoredUids() {
        val web = allTools().filter { it.group == ToolGroup.WEB }
        assertEquals(WebTools.WEB_TOOL_UIDS, web.map { it.uid })
        assertEquals(WebTools.WEB_TOOL_UIDS.map { it.replace('.', '_') }, web.map { it.defaultName })
        assertTrue(web.all { '.' !in it.defaultName })
    }

    @Test
    fun groupLabelsAndOfferOrder() {
        // Audit item 8: Media -> Internet access, Web -> Web
        // browser, Agents before Internet access, quick web tools
        // immediately before the Web browser family. Picker order
        // (ToolGroup.entries + registry order inside a group) and
        // model request order (registry order) are the same list.
        assertEquals("Internet access", ToolGroup.MEDIA.label)
        assertEquals("Web browser", ToolGroup.WEB.label)
        val tools = allTools()
        val ordinals = tools.map { it.group.ordinal }
        assertEquals(ordinals.sorted(), ordinals)
        val internet = tools.filter { it.group == ToolGroup.MEDIA }.map { it.uid }
        assertEquals(
            listOf(
                "local.media.play",
                "youtube_search", "youtube_comments", "youtube_download",
                "youtube.media.play",
                "web.search", "web.fetch",
            ),
            internet,
        )
        val fetchIndex = tools.indexOfFirst { it.uid == "web.fetch" }
        assertEquals(ToolGroup.WEB, tools[fetchIndex + 1].group)
        val agentsLast = tools.indexOfLast { it.group == ToolGroup.AGENTS }
        val internetFirst = tools.indexOfFirst { it.group == ToolGroup.MEDIA }
        assertTrue(agentsLast < internetFirst)
        // Saved selections are by uid: no uid changed.
        assertTrue(tools.any { it.uid == "web.search" && it.defaultName == "web_search" })
        assertTrue(tools.any { it.uid == "web.fetch" && it.defaultName == "fetch_url" })
    }

    @Test
    fun quickWebDescriptionsStateBoundary() {
        val tools = allTools()
        val search = tools.first { it.uid == "web.search" }
        // Audit item 6: "Use web fetch" -> fetch_url.
        assertTrue(search.defaultDescription.contains("Use fetch_url"))
        assertFalse(search.defaultDescription.contains("Use web fetch"))
        for (uid in listOf("web.search", "web.fetch")) {
            val desc = tools.first { it.uid == uid }.defaultDescription
            assertTrue("$uid boundary", desc.contains("outside the browser"))
            assertTrue("$uid boundary", desc.contains("no login"))
            assertTrue("$uid boundary", desc.contains("Web browser tools"))
        }
        val webUrl = tools.first { it.uid == "web.url" }
        assertTrue(webUrl.defaultDescription.contains("real page"))
        assertTrue(webUrl.defaultDescription.contains("web_search/fetch_url"))
    }

    @Test
    fun webGroupedSetsCarryExample() {
        val grouped = allTools().filter { it.isGrouped }
        assertEquals(13, grouped.size)
        for (tool in grouped) {
            assertTrue(
                "${tool.defaultName} example",
                tool.defaultDescription.contains(" Example: {\"action\":\""),
            )
            assertTrue(
                "${tool.defaultName} shape",
                tool.defaultDescription.contains("never nulls for other actions"),
            )
        }
    }
}
