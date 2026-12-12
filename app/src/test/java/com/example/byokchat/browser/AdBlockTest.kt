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
}
