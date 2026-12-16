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
    fun allowlistCoversWwwBareAndSubdomains() {
        val allowlist = setOf("example.com")
        assertTrue(AdBlock.isAllowlisted("example.com", allowlist))
        assertTrue(AdBlock.isAllowlisted("www.example.com", allowlist))
        assertTrue(AdBlock.isAllowlisted("news.example.com", allowlist))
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
