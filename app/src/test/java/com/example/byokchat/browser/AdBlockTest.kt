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
    fun filterWarmUpOnlyWhenMasterEnabled() {
        assertTrue(AdBlockManager.shouldWarmUp(adBlock = true))
        assertFalse(AdBlockManager.shouldWarmUp(adBlock = false))
        assertTrue(AdBlockManager.shouldWarmUp(BrowserSettings().adBlock))
    }

    @Test
    fun masterOffStopsListsAndNoticesButKeepsSelections() {
        val selectedLists = listOf(true, false, true)
        assertEquals(
            listOf(false, false, false),
            selectedLists.map {
                AdBlockingPolicy.listChecked(masterEnabled = false, it)
            },
        )
        assertEquals(
            selectedLists,
            selectedLists.map {
                AdBlockingPolicy.listChecked(masterEnabled = true, it)
            },
        )
        assertFalse(
            AdBlockingPolicy.effectiveHideNotices(
                masterEnabled = false, hideNoticesSelected = true,
            ),
        )
        assertTrue(
            AdBlockingPolicy.effectiveHideNotices(
                masterEnabled = true, hideNoticesSelected = true,
            ),
        )
        assertFalse(
            AdBlockingPolicy.effectiveHideNotices(
                masterEnabled = true, hideNoticesSelected = false,
            ),
        )
        assertEquals(
            "Off", AdBlockingPolicy.filterListsLabel(false, 11),
        )
        assertEquals(
            "11 lists on", AdBlockingPolicy.filterListsLabel(true, 11),
        )
        assertEquals(
            "0 lists on", AdBlockingPolicy.filterListsLabel(true, 0),
        )
    }

    @Test
    fun siteCardFollowsMasterAndAllowlist() {
        assertTrue(
            AdBlockingPolicy.siteCardChecked(
                masterEnabled = true, hasHost = true,
                siteAllowlisted = false,
            ),
        )
        assertFalse(
            AdBlockingPolicy.siteCardChecked(
                masterEnabled = true, hasHost = true,
                siteAllowlisted = true,
            ),
        )
        assertFalse(
            AdBlockingPolicy.siteCardChecked(
                masterEnabled = false, hasHost = true,
                siteAllowlisted = false,
            ),
        )
        assertFalse(
            AdBlockingPolicy.siteCardEnabled(
                masterEnabled = false, hasHost = true,
            ),
        )
        assertTrue(
            AdBlockingPolicy.siteCardEnabled(
                masterEnabled = true, hasHost = true,
            ),
        )
        assertFalse(
            AdBlockingPolicy.siteCardEnabled(
                masterEnabled = true, hasHost = false,
            ),
        )
    }

    @Test
    fun strictForcesBlockOtherSiteCookiesOn() {
        assertTrue(
            AdBlockingPolicy.blockOtherSiteCookiesChecked(
                strict = true, blockSelected = false,
            ),
        )
        assertTrue(
            AdBlockingPolicy.blockOtherSiteCookiesChecked(
                strict = true, blockSelected = true,
            ),
        )
        assertFalse(
            AdBlockingPolicy.blockOtherSiteCookiesChecked(
                strict = false, blockSelected = false,
            ),
        )
        assertTrue(
            AdBlockingPolicy.blockOtherSiteCookiesChecked(
                strict = false, blockSelected = true,
            ),
        )
    }
}
