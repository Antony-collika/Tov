package com.example.byokchat.browser

import com.example.byokchat.tools.OverlayDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnoyanceBlockTest {

    private val rules = AnnoyanceBlock.parseRules(
        sequenceOf(
            "# provenance comment",
            "",
            "##.cookie-banner",
            "##.cookie-banner",
            "##[id^=\"consent-\"]",
            "news.example.com##.newsletter-popup",
            "example.com,www.other.org##.app-banner",
            "shop.example.net##.promo-overlay",
        ),
    )

    @Test
    fun parseSplitsGenericAndHostRules() {
        assertEquals(listOf(".cookie-banner", "[id^=\"consent-\"]"), rules.genericSelectors)
        assertEquals(listOf(".newsletter-popup"), rules.hostSelectors["news.example.com"])
        assertEquals(listOf(".app-banner"), rules.hostSelectors["example.com"])
        assertEquals(listOf(".app-banner"), rules.hostSelectors["www.other.org"])
        assertEquals(6, rules.ruleCount)
    }

    @Test
    fun hostRulesApplyOnlyToTheirHostAndSubdomains() {
        // Own host and subdomains of a ruled host get the rule.
        assertTrue(".newsletter-popup" in AnnoyanceBlock.selectorsForHost(rules, "news.example.com"))
        assertTrue(".app-banner" in AnnoyanceBlock.selectorsForHost(rules, "www.example.com"))
        assertTrue(".app-banner" in AnnoyanceBlock.selectorsForHost(rules, "deep.www.example.com"))
        // A parent of a ruled host does not, and neither do strangers.
        assertFalse(".newsletter-popup" in AnnoyanceBlock.selectorsForHost(rules, "example.com"))
        assertTrue(AnnoyanceBlock.selectorsForHost(rules, "unrelated.org").isEmpty())
        assertTrue(AnnoyanceBlock.selectorsForHost(rules, "").isEmpty())
    }

    @Test
    fun cosmeticScriptRespectsToggles() {
        val both = AdBlock.cosmeticScript(
            allowlist = emptySet(), includeAds = true,
            noticeSelectors = rules.genericSelectors,
        )
        assertTrue(both.contains(".cookie-banner"))
        assertTrue(both.contains(".adsbygoogle"))
        assertTrue(both.contains("tov-scroll-restore"))

        // Notices off: no notice selectors, no scroll restore,
        // ad hiding untouched.
        val adsOnly = AdBlock.cosmeticScript(
            allowlist = emptySet(), includeAds = true, noticeSelectors = emptyList(),
        )
        assertFalse(adsOnly.contains(".cookie-banner"))
        assertFalse(adsOnly.contains("tov-scroll-restore"))
        assertTrue(adsOnly.contains(".adsbygoogle"))

        // Ads off, notices on: notice rules still apply.
        val noticesOnly = AdBlock.cosmeticScript(
            allowlist = emptySet(), includeAds = false,
            noticeSelectors = rules.genericSelectors,
        )
        assertTrue(noticesOnly.contains(".cookie-banner"))
        assertFalse(noticesOnly.contains(".adsbygoogle"))

        // Both off: no script at all.
        assertEquals(
            "",
            AdBlock.cosmeticScript(emptySet(), includeAds = false, noticeSelectors = emptyList()),
        )
    }

    @Test
    fun allowlistWinsOverNoticeRules() {
        // The allowlist is baked into the script and checked
        // against the page host before anything is hidden.
        val script = AdBlock.cosmeticScript(
            allowlist = setOf("news.example.com"), includeAds = true,
            noticeSelectors = rules.genericSelectors,
        )
        assertTrue(script.contains("\"news.example.com\""))
        assertTrue(AdBlock.isAllowlisted("www.news.example.com", setOf("news.example.com")))
        assertFalse(AdBlock.isAllowlisted("other.org", setOf("news.example.com")))
    }

    @Test
    fun hostScriptHidesOnlyGivenSelectorsAndNeverClicks() {
        val script = AnnoyanceBlock.hostScript(listOf(".newsletter-popup"))
        assertTrue(script.contains(".newsletter-popup{display:none!important}"))
        assertFalse(script.contains(".click("))
        assertEquals("", AnnoyanceBlock.hostScript(emptyList()))
    }

    @Test
    fun overlayReportedOnlyWhenCoveringAndNotVideo() {
        assertTrue(OverlayDetector.covering(1.0, hasVideo = false))
        assertTrue(OverlayDetector.covering(5.0 / 9.0, hasVideo = false))
        assertFalse(OverlayDetector.covering(4.0 / 9.0, hasVideo = false))
        assertFalse(OverlayDetector.covering(0.0, hasVideo = false))
        // Fullscreen video is the content, not a cover.
        assertFalse(OverlayDetector.covering(1.0, hasVideo = true))
        assertNull(OverlayDetector.line(0.2, hasVideo = false))
        assertTrue(OverlayDetector.line(1.0, hasVideo = false)!!.startsWith("overlay:"))
    }

    @Test
    fun defaultOnLikeBrave() {
        assertTrue(BrowserSettings().hideNotices)
    }
}
