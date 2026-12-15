package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockTest {

    private val domains = setOf(
        "doubleclick.net",
        "google-analytics.com",
        "ads.example.org",
        "recaptcha.net", // even if a list update includes it
    )

    private fun block(
        requestHost: String,
        pageHost: String = "news.example.com",
        isMainFrame: Boolean = false,
        enabled: Boolean = true,
        allowlist: Set<String> = emptySet(),
    ): Boolean = AdBlock.shouldBlock(
        requestHost = requestHost,
        pageHost = pageHost,
        isMainFrame = isMainFrame,
        enabled = enabled,
        domains = domains,
        allowlist = allowlist,
    )

    @Test
    fun listedHostAndSubdomainsAreBlocked() {
        assertTrue(block("doubleclick.net"))
        assertTrue(block("ad.doubleclick.net"))
        assertTrue(block("deep.ad.doubleclick.net"))
        assertTrue(block("www.google-analytics.com"))
        assertTrue(block("ADS.Example.org."))
    }

    @Test
    fun unlistedHostsPass() {
        assertFalse(block("cdn.example.net"))
        assertFalse(block("notdoubleclick.net"))
        assertFalse(block("doubleclick.net.evil.example"))
        assertFalse(block(""))
        assertFalse(block("localhost"))
    }

    @Test
    fun mainFrameIsNeverBlocked() {
        assertFalse(block("doubleclick.net", isMainFrame = true))
    }

    @Test
    fun firstPartyIsNeverBlocked() {
        // The site's own host and subdomains keep working even when
        // listed; the www/bare pair counts as the same site.
        assertFalse(block("ads.example.org", pageHost = "example.org"))
        assertFalse(block("ads.example.org", pageHost = "www.example.org"))
        assertFalse(block("example.org", pageHost = "m.example.org"))
        // A different site loading the same listed host is blocked.
        assertTrue(block("ads.example.org", pageHost = "news.example.com"))
    }

    @Test
    fun allowlistWinsOverBlocklist() {
        assertFalse(block("doubleclick.net", allowlist = setOf("example.com")))
        assertFalse(
            block(
                "doubleclick.net",
                pageHost = "www.example.com",
                allowlist = setOf("example.com"),
            ),
        )
        assertFalse(
            block(
                "doubleclick.net",
                pageHost = "m.example.com",
                allowlist = setOf("example.com"),
            ),
        )
        // Another site is still filtered.
        assertTrue(
            block(
                "doubleclick.net",
                pageHost = "other.example.net",
                allowlist = setOf("example.com"),
            ),
        )
    }

    @Test
    fun switchOffBlocksNothing() {
        assertFalse(block("doubleclick.net", enabled = false))
    }

    @Test
    fun loginCaptchaPaymentEssentialsAreNeverBlocked() {
        assertFalse(block("www.recaptcha.net"))
        assertFalse(block("challenges.cloudflare.com"))
        assertFalse(block("accounts.google.com"))
        assertFalse(block("www.paypal.com"))
        assertFalse(block("js.stripe.com"))
        assertFalse(block("connect.facebook.net"))
    }

    @Test
    fun defaultSettingIsOn() {
        assertTrue(BrowserSettings().adBlock)
    }

    @Test
    fun domainListParsingSkipsCommentsAndBlanks() {
        val parsed = AdBlock.parseDomainList(
            sequenceOf("# header", "", "  DoubleClick.net ", "example.org"),
        )
        assertEquals(setOf("doubleclick.net", "example.org"), parsed)
    }

    @Test
    fun cosmeticScriptCarriesAllowlistAndSafeSelectors() {
        val script = AdBlock.cosmeticScript(setOf("example.com"))
        assertTrue(script.contains("\"example.com\""))
        assertTrue(script.contains("ins.adsbygoogle"))
        assertTrue(script.contains("display:none!important"))
    }

    @Test
    fun cloudflareChallengePagesAreFullyExempt() {
        assertTrue(CloudflareChallenge.isChallengeHost("challenges.cloudflare.com"))
        assertTrue(
            CloudflareChallenge.isChallengeUrl(
                "https://example.com/cdn-cgi/challenge-platform/h/b/orchestrate",
            ),
        )
        assertFalse(CloudflareChallenge.isChallengeUrl("https://example.com/article"))
        // Network layer: nothing blocked from a challenge page.
        assertFalse(
            AdBlock.shouldBlock(
                requestHost = "doubleclick.net",
                pageHost = "example.com",
                isMainFrame = false,
                enabled = true,
                domains = domains,
                allowlist = emptySet(),
                pageUrl = "https://example.com/cdn-cgi/challenge-platform/x",
            ),
        )
        // Cosmetic/host layers carry the challenge guard and the
        // style-cleanup observer.
        val cosmetic = AdBlock.cosmeticScript(emptySet())
        assertTrue(cosmetic.contains("challenges.cloudflare.com"))
        assertTrue(cosmetic.contains("tov-cosmetic"))
        val host = AnnoyanceBlock.hostScript(
            AnnoyanceBlock.selectorsForHost(
                AnnoyanceBlock.parseRules(sequenceOf("example.com##.cookie-banner")),
                "example.com",
            ),
        )
        assertTrue(host.contains("challenges.cloudflare.com"))
    }

    @Test
    fun perSiteCosmeticRulesApplyOnlyToTheirHost() {
        val rules = AnnoyanceBlock.parseRules(
            sequenceOf(
                "news.example.com##.sponsored-box",
                "example.com##.house-ad",
                "filecrypt.*##.banner-ad",
                "www.google.*##.promo",
            ),
        )
        val script = AdCosmeticRules.hostScript(rules, "news.example.com")
        assertTrue(script.contains(".sponsored-box"))
        assertTrue(script.contains(".house-ad"))
        assertTrue(script.contains("tov-ad-host"))
        assertEquals("", AdCosmeticRules.hostScript(rules, "other.example.net"))
        // Wildcard-TLD hosts match any TLD, not lookalike domains.
        assertTrue(
            AnnoyanceBlock.selectorsForHost(rules, "filecrypt.cc")
                .contains(".banner-ad"),
        )
        assertTrue(
            AnnoyanceBlock.selectorsForHost(rules, "www.google.co.uk")
                .contains(".promo"),
        )
        assertFalse(
            AnnoyanceBlock.selectorsForHost(rules, "notfilecrypt.cc")
                .contains(".banner-ad"),
        )
    }

    @Test
    fun adGuardContainsRemovesAndSkipsWithinBounds() {
        val script = AdBlock.cosmeticScript(setOf("allowed.example.com"))
        // Whitelist is baked in ahead of every ad layer.
        assertTrue(script.contains("\"allowed.example.com\""))
        assertTrue(
            script.indexOf("allowed.example.com") < script.indexOf("__tovAdGuard"),
        )
        // Containment: frames clipped, wide elements capped at the
        // viewport width instead of widening the document.
        assertTrue(script.contains("max-width:100%!important"))
        assertTrue(script.contains("data-tov-contained"))
        assertTrue(script.contains("100vw"))
        assertTrue(script.contains("overflow-x"))
        // Selective removal: certain ad frames only, hard caps.
        assertTrue(AdGuardScript.CERTAIN_AD_SELECTORS.contains("ins.adsbygoogle"))
        assertTrue(script.contains("removals>=100"))
        assertTrue(script.contains("signatures[sig]>5"))
        assertTrue(script.contains("checks>=5000"))
        // Pre-roll: skip detection, one click per control, mute
        // while present and restore afterwards.
        assertTrue(script.contains("skip"))
        assertTrue(script.contains("mutedSaved"))
        assertTrue(script.contains("clickedSkip"))
        assertTrue(script.contains("restoreMute"))
        // Ad overlays hidden.
        assertTrue(script.contains("ad-overlay"))
    }

    @Test
    fun playerOverlayHeuristicHidesPromoOverlayShape() {
        // Generic shape of tonight's case: positioned over the
        // video, overlay/closable vocabulary (underscore spelling),
        // link bar + small close box, clickable but unlabelled.
        val promo = PlayerOverlayGuard.Signals(
            overlaysVideo = true,
            positioned = true,
            adVocabulary = PlayerOverlayGuard.hasAdVocabulary(
                "x_overlayContainer x_overlayText x_link x_closable x_closeButton",
            ),
            linkPlusClosePair = true,
            clickableUnlabelled = true,
            inviteText = true,
            coversMuchOfVideo = false,
        )
        assertEquals(PlayerOverlayGuard.Action.HIDE, PlayerOverlayGuard.action(promo))
        // Underscore and hyphen spellings are the same vocabulary.
        assertTrue(PlayerOverlayGuard.hasAdVocabulary("mgp_overlayContainer"))
        assertTrue(PlayerOverlayGuard.hasAdVocabulary("promo-overlay"))
        assertFalse(PlayerOverlayGuard.hasAdVocabulary("player-controls"))
    }

    @Test
    fun playerOverlayHeuristicProtectsLegitimateUi() {
        val base = PlayerOverlayGuard.Signals(
            overlaysVideo = true,
            positioned = true,
            adVocabulary = true,
            linkPlusClosePair = true,
            clickableUnlabelled = true,
            inviteText = true,
            coversMuchOfVideo = true,
        )
        // Labelled controls / captions / dialogs are hard-excluded.
        assertEquals(
            PlayerOverlayGuard.Action.NONE,
            PlayerOverlayGuard.action(base.copy(protectedContent = true)),
        )
        // Not over a video, or not positioned: never acted on.
        assertEquals(
            PlayerOverlayGuard.Action.NONE,
            PlayerOverlayGuard.action(base.copy(overlaysVideo = false)),
        )
        assertEquals(
            PlayerOverlayGuard.Action.NONE,
            PlayerOverlayGuard.action(base.copy(positioned = false)),
        )
        // Vocabulary alone is not enough to hide or block touch.
        val vocabOnly = base.copy(
            linkPlusClosePair = false,
            clickableUnlabelled = false,
            inviteText = false,
            coversMuchOfVideo = false,
        )
        assertEquals(PlayerOverlayGuard.Action.NONE, PlayerOverlayGuard.action(vocabOnly))
        // Borderline: vocabulary + unlabelled clickable blocks
        // touch only, the element stays visible.
        val borderline = vocabOnly.copy(clickableUnlabelled = true)
        assertEquals(
            PlayerOverlayGuard.Action.BLOCK_TOUCH,
            PlayerOverlayGuard.action(borderline),
        )
    }

    @Test
    fun playerOverlayGuardAndTabNetRideTheAdGuardScript() {
        val script = AdBlock.cosmeticScript(setOf("allowed.example.com"))
        assertTrue(script.contains("guardPlayerOverlays"))
        assertTrue(script.contains("data-tov-suspicious-overlay"))
        assertTrue(script.contains("pointer-events"))
        // Background-tab safety net: suspicious origin + different
        // domain is blocked outright, same family passes.
        assertTrue(script.contains("installTabNet"))
        assertTrue(script.contains("suspiciousOrigin"))
        assertTrue(script.contains("sameFamily"))
        // Underscore vocabulary in the cosmetic layer.
        assertTrue(script.contains("ad_overlay"))
        assertTrue(script.contains("promo_overlay"))
        // Whitelist still gates everything, Cloudflare exempt.
        assertTrue(
            script.indexOf("allowed.example.com") < script.indexOf("guardPlayerOverlays"),
        )
        assertTrue(script.contains("challenges.cloudflare.com"))
        // Ads off: none of it runs.
        val off = AdBlock.cosmeticScript(
            emptySet(),
            includeAds = false,
            noticeSelectors = listOf(".cookie-banner"),
        )
        assertFalse(off.contains("guardPlayerOverlays"))
        assertFalse(off.contains("installTabNet"))
    }

    @Test
    fun adGuardOffWhenAdsOff() {
        val noticesOnly = AdBlock.cosmeticScript(
            emptySet(),
            includeAds = false,
            noticeSelectors = listOf(".cookie-banner"),
        )
        assertFalse(noticesOnly.contains("__tovAdGuard"))
        assertFalse(noticesOnly.contains("ad-overlay"))
        assertEquals(
            "",
            AdBlock.cosmeticScript(emptySet(), includeAds = false),
        )
    }
}
