package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdFilterListsTest {

    // ---------------------------------------------------------- catalogue

    @Test
    fun catalogueHasCoreAndNoticeListsWithUniqueIds() {
        val ids = AdFilterLists.ALL_LISTS.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(AdFilterLists.CORE_LISTS.any { it.id == "ubo-unbreak" })
        assertTrue(AdFilterLists.CORE_LISTS.any { it.id == "easylist" })
        assertTrue(AdFilterLists.NOTICE_LISTS.isNotEmpty())
        assertTrue(AdFilterLists.ALL_LISTS.all { it.url.startsWith("https://") })
    }

    @Test
    fun updateDueAfterThreeDaysOrWhenNeverDownloaded() {
        val day = 24L * 60 * 60 * 1000
        assertTrue(AdFilterLists.isUpdateDue(0L, 1_000_000L))
        assertFalse(AdFilterLists.isUpdateDue(1_000_000L, 1_000_000L + day))
        assertTrue(AdFilterLists.isUpdateDue(1_000_000L, 1_000_000L + 3 * day))
        // Clock moved backwards: no refresh loop.
        assertFalse(AdFilterLists.isUpdateDue(2_000_000L, 1_000_000L))
    }

    @Test
    fun downloadedTextSanityRejectsErrorPages() {
        val list = buildString {
            appendLine("[Adblock Plus 2.0]")
            appendLine("! Title: Example")
            repeat(30) { appendLine("||ads$it.example.com^") }
        }
        assertTrue(AdFilterLists.looksLikeFilterList(list))
        assertFalse(AdFilterLists.looksLikeFilterList("<html><body>404</body></html>"))
        assertFalse(AdFilterLists.looksLikeFilterList("||ads.example.com^"))
        assertFalse(AdFilterLists.looksLikeFilterList(""))
    }

    // ---------------------------------------------------------- host table

    @Test
    fun hostTableKeepsOnlyUnconditionalHostRules() {
        val table = HostFastTable.extract(
            listOf(
                """
                ! comment
                [Adblock Plus 2.0]
                ||doubleclick.net^
                ||ads.example.com^${'$'}third-party
                ||tracker.example.net^${'$'}important,third-party
                ||image-only.example.com^${'$'}image
                ||scoped.example.com^${'$'}domain=news.example.org
                ||path.example.com/ads/*
                ||sub.example.com^${'$'}~third-party
                example.com##.ad-banner
                /banner-ad.
                ||UPPER.example.com^
                """.trimIndent(),
            ),
        )
        assertEquals(
            setOf(
                "doubleclick.net",
                "ads.example.com",
                "tracker.example.net",
                "upper.example.com",
            ),
            table,
        )
    }

    @Test
    fun hostTableExcludesExceptionAndBadfilterHosts() {
        val table = HostFastTable.extract(
            listOf(
                """
                ||doubleclick.net^
                @@||doubleclick.net^${'$'}domain=news.example.org
                ||ads.example.com^
                @@||sub.ads.example.com^
                ||cdn.example.net^
                @@||example.net^
                ||bad.example.org^
                ||bad.example.org^${'$'}badfilter
                ||keep.example.io^
                """.trimIndent(),
            ),
        )
        assertEquals(setOf("keep.example.io"), table)
    }

    @Test
    fun hostTableMatchesSubdomainsOnly() {
        val table = setOf("doubleclick.net")
        assertTrue(HostFastTable.isBlocked("doubleclick.net", table))
        assertTrue(HostFastTable.isBlocked("ad.doubleclick.net", table))
        assertFalse(HostFastTable.isBlocked("notdoubleclick.net", table))
        assertFalse(HostFastTable.isBlocked("doubleclick.net.evil.example", table))
        assertFalse(HostFastTable.isBlocked("", table))
    }

    // ---------------------------------------------------------- decision cache

    @Test
    fun decisionCacheIsBoundedAndClearable() {
        val cache = DecisionCache(capacity = 3)
        cache.put("a", true)
        cache.put("b", false)
        cache.put("c", true)
        assertEquals(true, cache.get("a"))
        cache.put("d", false)
        assertEquals(3, cache.size())
        // "b" was least recently used after "a" was read.
        assertNull(cache.get("b"))
        cache.clear()
        assertEquals(0, cache.size())
        assertNull(cache.get("a"))
    }

    // ---------------------------------------------------------- request types

    @Test
    fun requestTypePrefersSecFetchDest() {
        assertEquals(
            "script",
            RequestTypeMapper.requestType(
                "https://cdn.example.com/x",
                mapOf("Sec-Fetch-Dest" to "script"),
                "GET",
            ),
        )
        assertEquals(
            "subdocument",
            RequestTypeMapper.requestType(
                "https://ads.example.com/frame.html",
                mapOf("sec-fetch-dest" to "iframe"),
                "GET",
            ),
        )
        assertEquals(
            "media",
            RequestTypeMapper.requestType(
                "https://cdn.example.com/stream",
                mapOf("Sec-Fetch-Dest" to "video"),
                "GET",
            ),
        )
    }

    @Test
    fun requestTypeFallsBackToPathAcceptAndMethod() {
        assertEquals(
            "image",
            RequestTypeMapper.requestType("https://x.example.com/a.png?v=1", emptyMap(), "GET"),
        )
        assertEquals(
            "stylesheet",
            RequestTypeMapper.requestType("https://x.example.com/a.css", emptyMap(), "GET"),
        )
        assertEquals(
            "font",
            RequestTypeMapper.requestType(
                "https://x.example.com/font",
                mapOf("Accept" to "font/woff2"),
                "GET",
            ),
        )
        assertEquals(
            "xmlhttprequest",
            RequestTypeMapper.requestType(
                "https://x.example.com/api",
                mapOf("Accept" to "application/json"),
                "GET",
            ),
        )
        assertEquals(
            "xmlhttprequest",
            RequestTypeMapper.requestType("https://x.example.com/beacon", emptyMap(), "POST"),
        )
        assertEquals(
            "websocket",
            RequestTypeMapper.requestType("wss://x.example.com/socket", emptyMap(), "GET"),
        )
        assertEquals(
            "other",
            RequestTypeMapper.requestType("https://x.example.com/thing", emptyMap(), "GET"),
        )
    }

    // ---------------------------------------------------------- cosmetic bridge

    @Test
    fun bridgeTokensAreValidatedAndCapped() {
        val tokens = CosmeticBridge.validateTokens(
            listOf("ad-banner", "ad-banner", "has space", ".dot", "", "ok_id1", "x".repeat(200)),
        )
        assertEquals(listOf("ad-banner", "ok_id1"), tokens)
        val many = CosmeticBridge.validateTokens((1..5000).map { "cls$it" })
        assertEquals(CosmeticBridge.MAX_TOKENS_PER_BATCH, many.size)
    }

    @Test
    fun hideCssDropsMalformedSelectors() {
        val css = CosmeticBridge.buildHideCss(
            listOf(".ad", "#banner", ".evil{display:block}", "<script>", ".ad"),
        )
        assertEquals(".ad,\n#banner{display:none!important}", css)
        assertEquals("", CosmeticBridge.buildHideCss(emptyList()))
    }

    @Test
    fun hideCssNeverTargetsPageRoot() {
        // A root-only selector would white out the whole page;
        // descendant rules under body stay legitimate.
        val css = CosmeticBridge.buildHideCss(
            listOf("body", "html", ":root", "*", "body.dark", "body > .ad", ".ad"),
        )
        assertEquals("body > .ad,\n.ad{display:none!important}", css)
        // Procedural actions guard the root in-page as well.
        val script = CosmeticScript.script(emptySet())
        assertTrue(script.contains("el===document.body"))
        assertTrue(script.contains("target.parentElement!==document.body"))
    }

    @Test
    fun proceduralFilterKeepsSupportedRulesOnly() {
        val kept = CosmeticBridge.filterProcedural(
            listOf(
                """{"selector":[{"type":"css-selector","arg":".ad"}],"action":null}""",
                """{"selector":[{"type":"css-selector","arg":".ad"},""" +
                    """{"type":"has-text","arg":"Sponsored"}],"action":{"type":"remove"}}""",
                """{"selector":[{"type":"css-selector","arg":".ad"},""" +
                    """{"type":"upward","arg":"2"}],"action":null}""",
                """{"selector":[{"type":"css-selector","arg":".ad"},""" +
                    """{"type":"xpath","arg":"//div"}],"action":null}""",
                """{"selector":[{"type":"css-selector","arg":".ad"}],""" +
                    """"action":{"type":"style","arg":"background:url(evil)"}}""",
                "not json",
            ),
        )
        assertEquals(3, kept.size)
    }
}
