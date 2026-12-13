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
        assertTrue(OverlayDetector.line(1.0, hasVideo = false)!!.contains("navigation menus"))
    }

    @Test
    fun defaultOnLikeBrave() {
        assertTrue(BrowserSettings().hideNotices)
    }

    @Test
    fun structuralSelectorsNeverHideSiteNavigation() {
        // Bare structure: dropped from generic rules.
        assertTrue(AnnoyanceBlock.isStructuralSelector(".drawer__header-container"))
        assertTrue(AnnoyanceBlock.isStructuralSelector("#main-menu"))
        assertTrue(AnnoyanceBlock.isStructuralSelector("nav"))
        assertTrue(AnnoyanceBlock.isStructuralSelector(".overlay-backdrop"))
        // Notice rules naming structure are kept.
        assertFalse(AnnoyanceBlock.isStructuralSelector(".cookie-banner"))
        assertFalse(AnnoyanceBlock.isStructuralSelector("#gdpr-modal"))
        assertFalse(AnnoyanceBlock.isStructuralSelector(".newsletter-popup"))
        val parsed = AnnoyanceBlock.parseRules(
            sequenceOf("##.drawer__header", "##.cookie-banner", "example.com##.drawer__header"),
        )
        assertFalse(".drawer__header" in parsed.genericSelectors)
        assertTrue(".cookie-banner" in parsed.genericSelectors)
        // Host-scoped rules were written for that site: kept.
        assertTrue(".drawer__header" in AnnoyanceBlock.selectorsForHost(parsed, "example.com"))
    }

    @Test
    fun compoundNavigationSelectorsAreDroppedToo() {
        // The nguonc.com drawer stayed broken after the bare
        // filter: compound selectors naming navigation slipped
        // through. Any class/id token carrying a navigation word
        // drops the generic rule now.
        assertTrue(AnnoyanceBlock.isStructuralSelector(".drawer.active"))
        assertTrue(AnnoyanceBlock.isStructuralSelector("body .mobile-menu"))
        assertTrue(AnnoyanceBlock.isStructuralSelector("#sidebar.open"))
        assertTrue(AnnoyanceBlock.isStructuralSelector(".nav-drawer .inner"))
        assertTrue(AnnoyanceBlock.isStructuralSelector(".facebook-sidebar"))
        // Notice containers keep their rules even when compound.
        assertFalse(AnnoyanceBlock.isStructuralSelector(".cookie-banner.active"))
        assertFalse(AnnoyanceBlock.isStructuralSelector("#gdpr-modal.open"))
        // Overlay/modal/popup words alone are notice containers,
        // not navigation: compound forms stay.
        assertFalse(AnnoyanceBlock.isStructuralSelector(".cmp-overlay.cmpoverlay"))
    }

    @Test
    fun openNavigationPanelIsNeverHidden() {
        // No CSS display safeguard any more: display:revert
        // clobbered the open nguonc panel's display:flex
        // (13/12/2026). NavSafeguard JS restores the site's own
        // computed display instead, only for open-state panels.
        val css = AnnoyanceBlock.cssRules(listOf(".cookie-banner"))
        assertEquals(".cookie-banner{display:none!important}", css)
        assertFalse(css.contains("revert"))
        assertEquals("", AnnoyanceBlock.cssRules(emptyList()))
        assertTrue(AnnoyanceBlock.NAV_OPEN_SELECTOR.contains("[class*=\"drawer\" i].active"))
        assertTrue(AnnoyanceBlock.NAV_OPEN_SELECTOR.contains("nav.open"))
        assertTrue(AnnoyanceBlock.NAV_OPEN_SELECTOR.contains(":not([class*=\"cookie\" i])"))
        assertTrue(NavSafeguard.JS.contains("siteDisplay"))
        assertTrue(NavSafeguard.JS.contains("data-tov-nav-restore"))
        assertTrue(NavSafeguard.JS.contains("MutationObserver"))
        assertFalse(NavSafeguard.JS.contains("revert"))
    }

    @Test
    fun scrollRestoreRunsOnceAndOnlyForHiddenNotices() {
        assertTrue(ScrollRestore.JS.contains("__tovScrollRestoreDone"))
        assertTrue(ScrollRestore.JS.contains("hiddenNotice"))
    }
}
