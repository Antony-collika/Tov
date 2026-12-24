package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Part A rules (24/12/2026): Clear site data categories, the
 * per-site Strict exception, and Normal-rules quick search.
 */
class PrivacyPartATest {

    private fun entry(url: String, title: String = "") =
        HistoryEntry(url, title, visitedAt = 1L)

    @Test
    fun clearSitesAggregateHistoryAndExtraHosts() {
        val sites = SiteDataPolicy.sites(
            history = listOf(
                entry("https://www.lazada.vn/a", "A"),
                entry("https://lazada.vn/b", "B"),
                entry("https://github.com/x", "X"),
            ),
            extraHosts = listOf("venice.ai", "www.github.com"),
            currentHost = "github.com",
        )
        val lazada = sites.single { it.host == "lazada.vn" }
        assertEquals(2, lazada.visits)
        assertTrue(lazada.historyBytes > 0)
        assertTrue(sites.single { it.host == "github.com" }.isCurrentSite)
        assertEquals(0, sites.single { it.host == "venice.ai" }.visits)
        assertEquals(3, sites.size)
    }

    @Test
    fun clearCategorySizesArePerCategory() {
        val a = SiteDataSite(
            "a.example", cookiesBytes = 100, siteDataBytes = 200,
            historyBytes = 300,
        )
        val b = SiteDataSite(
            "b.example", cookiesBytes = 10, siteDataBytes = 20,
            historyBytes = 30,
        )
        val selected = listOf(a, b)
        assertEquals(
            110L,
            SiteDataPolicy.categoryBytes(
                ClearCategory.COOKIES, selected, sharedCacheBytes = 999,
            ),
        )
        assertEquals(
            220L,
            SiteDataPolicy.categoryBytes(
                ClearCategory.SITE_DATA, selected, sharedCacheBytes = 999,
            ),
        )
        assertEquals(
            330L,
            SiteDataPolicy.categoryBytes(
                ClearCategory.HISTORY, selected, sharedCacheBytes = 999,
            ),
        )
        // Cached files are one shared cache: counted once, however
        // many sites are selected.
        assertEquals(
            999L,
            SiteDataPolicy.categoryBytes(
                ClearCategory.CACHED_FILES, selected,
                sharedCacheBytes = 999,
            ),
        )
        assertEquals(
            listOf("Cookies", "Site data", "Cached files", "History"),
            ClearCategory.entries.map { it.label },
        )
    }

    @Test
    fun clearingHistoryHostsKeepsOtherSites() {
        val history = listOf(
            entry("https://www.lazada.vn/a"),
            entry("https://s.lazada.vn/b"),
            entry("https://github.com/x"),
        )
        val left = SiteDataPolicy.historyAfterClearingHosts(
            history, listOf("lazada.vn"),
        )
        // www/bare pair goes; the subdomain is its own site.
        assertEquals(
            listOf("https://s.lazada.vn/b", "https://github.com/x"),
            left.map { it.url },
        )
    }

    @Test
    fun clearSearchFiltersHosts() {
        val sites = listOf(
            SiteDataSite("lazada.vn"), SiteDataSite("github.com"),
        )
        assertEquals(
            listOf("lazada.vn"),
            SiteDataPolicy.search(sites, "LAZ").map { it.host },
        )
        assertEquals(2, SiteDataPolicy.search(sites, " ").size)
        assertTrue(SiteDataPolicy.search(sites, "zzz").isEmpty())
    }

    @Test
    fun strictSiteToggleAlwaysShowsForARealSite() {
        assertTrue(StrictSiteToggle.visible("example.com"))
        assertFalse(StrictSiteToggle.visible(""))
        // Flipping only works while Strict is on; in Normal mode
        // the row shows off and disabled.
        assertTrue(StrictSiteToggle.enabled(PrivacyMode.STRICT))
        assertFalse(StrictSiteToggle.enabled(PrivacyMode.NORMAL))
        assertFalse(
            StrictSiteToggle.checked(
                PrivacyMode.NORMAL, "news.example", emptySet(),
            ),
        )
    }

    @Test
    fun strictSiteToggleFlipsNormalRulesMembership() {
        val normal = setOf("example.com", "other.example")
        // On the Normal-rules list: switch off.
        assertFalse(StrictSiteToggle.checked(
                PrivacyMode.STRICT, "www.example.com", normal,
            ))
        assertTrue(StrictSiteToggle.checked(
                PrivacyMode.STRICT, "news.example", normal,
            ))
        // Turning Strict on removes the site (www/bare pair).
        assertEquals(
            setOf("other.example"),
            StrictSiteToggle.normalRulesAfter(
                "www.example.com", strictOn = true, normal,
            ),
        )
        // Turning Strict off adds the bare host.
        assertEquals(
            setOf("example.com", "other.example", "news.example"),
            StrictSiteToggle.normalRulesAfter(
                "www.news.example", strictOn = false, normal,
            ),
        )
    }

    @Test
    fun normalRulesSearchPicksKnownSitesOnly() {
        val known = listOf(
            "github.com", "www.lazada.vn", "lazada.vn", "venice.ai",
        )
        // Already-added sites and duplicates are out; query filters.
        assertEquals(
            listOf("github.com", "venice.ai"),
            NormalRulesSearch.candidates(
                known, alreadyAdded = listOf("lazada.vn"), query = "",
            ),
        )
        assertEquals(
            listOf("github.com"),
            NormalRulesSearch.candidates(known, emptyList(), "git"),
        )
        assertTrue(
            NormalRulesSearch.candidates(known, emptyList(), "typed-by-hand.example")
                .isEmpty(),
        )
    }
}
