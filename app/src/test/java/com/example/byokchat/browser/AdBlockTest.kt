package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Policy in front of the engine: allowlist, NEVER_BLOCK and the
 * Cloudflare exemption. The blocking decision itself is
 * adblock-rust's and is covered by its own test suite; the pure
 * Kotlin pieces around it live in [AdFilterListsTest].
 */
class AdBlockTest {

    @Test
    fun allowlistCoversExactHostAndWwwTwinOnly() {
        val allowlist = setOf("example.com")
        assertTrue(AdBlock.isAllowlisted("example.com", allowlist))
        assertTrue(AdBlock.isAllowlisted("www.example.com", allowlist))
        // Hardening: exempting one site must not exempt its
        // subdomains, and exempting a subdomain must not exempt
        // the parent.
        assertFalse(AdBlock.isAllowlisted("news.example.com", allowlist))
        assertFalse(
            AdBlock.isAllowlisted("example.com", setOf("news.example.com")),
        )
        assertTrue(
            AdBlock.isAllowlisted("news.example.com", setOf("news.example.com")),
        )
        assertFalse(AdBlock.isAllowlisted("notexample.com", allowlist))
        assertFalse(AdBlock.isAllowlisted("example.com.evil.example", allowlist))
        assertFalse(AdBlock.isAllowlisted("", allowlist))
    }

    @Test
    fun loginCaptchaPaymentEssentialsAreNeverBlocked() {
        assertTrue(AdBlock.isNeverBlock("accounts.google.com"))
        assertTrue(AdBlock.isNeverBlock("www.recaptcha.net"))
        assertTrue(AdBlock.isNeverBlock("challenges.cloudflare.com"))
        assertTrue(AdBlock.isNeverBlock("js.stripe.com"))
        assertTrue(AdBlock.isNeverBlock("checkout.stripe.com"))
        // Hardening: exact hosts only outside the captcha domains;
        // a tracker under a payment domain is the engine's call,
        // and connect.facebook.net is no longer blanket-exempt.
        assertFalse(AdBlock.isNeverBlock("ads.stripe.com"))
        assertFalse(AdBlock.isNeverBlock("tracker.paypal.com"))
        assertFalse(AdBlock.isNeverBlock("connect.facebook.net"))
        assertFalse(AdBlock.isNeverBlock("doubleclick.net"))
        assertFalse(AdBlock.isNeverBlock("notstripe.com"))
    }

    @Test
    fun cloudflareChallengePagesAreFullyExempt() {
        assertTrue(CloudflareChallenge.isChallengeHost("challenges.cloudflare.com"))
        assertTrue(
            CloudflareChallenge.isChallengeUrl(
                "https://example.com/cdn-cgi/challenge-platform/h/b/orchestrate",
            ),
        )
        assertTrue(
            CloudflareChallenge.isChallengeUrl("https://example.com/?__cf_chl_tk=abc"),
        )
        assertFalse(CloudflareChallenge.isChallengeUrl("https://example.com/article"))
        // Hardening: the marker as a value or slug is not a
        // challenge page and must not switch filtering off.
        assertFalse(
            CloudflareChallenge.isChallengeUrl(
                "https://example.com/article?ref=__cf_chl",
            ),
        )
        assertFalse(
            CloudflareChallenge.isChallengeUrl(
                "https://example.com/__cf_chl-explained",
            ),
        )
        assertFalse(
            CloudflareChallenge.isChallengeUrl(
                "https://example.com/x/cdn-cgi/challenge-platform/y",
            ),
        )
        assertFalse(CloudflareChallenge.isChallengeHost("example.com"))
    }

    @Test
    fun cosmeticScriptCarriesAllowlistAndStaysLight() {
        val script = CosmeticScript.script(setOf("example.com"))
        assertTrue(script.contains("\"example.com\""))
        assertTrue(script.contains("tovCosmetic"))
        // The audit's jank sources must not come back: no layout
        // measurement, no attribute watching.
        assertFalse(script.contains("getBoundingClientRect"))
        assertFalse(script.contains("attributes:"))
        assertTrue(script.contains("childList:true"))
    }

    @Test
    fun cosmeticFallbackOnlyInjectsCss() {
        assertEquals("", CosmeticScript.fallbackScript(""))
        val script = CosmeticScript.fallbackScript(".ad{display:none!important}")
        assertTrue(script.contains("tov-cosmetic"))
        assertTrue(script.contains(".ad{display:none!important}"))
    }

    @Test
    fun filterWarmUpOnlyWhenFilteringEnabled() {
        // App-start warm-up downloads lists only when a filtering
        // toggle is on; both off means no network at startup.
        assertTrue(AdBlockManager.shouldWarmUp(adBlock = true, hideNotices = false))
        assertTrue(AdBlockManager.shouldWarmUp(adBlock = false, hideNotices = true))
        assertTrue(AdBlockManager.shouldWarmUp(adBlock = true, hideNotices = true))
        assertFalse(AdBlockManager.shouldWarmUp(adBlock = false, hideNotices = false))
        // Defaults: filtering on, so a fresh install warms up.
        assertTrue(
            AdBlockManager.shouldWarmUp(
                BrowserSettings().adBlock, BrowserSettings().hideNotices,
            ),
        )
    }
}
