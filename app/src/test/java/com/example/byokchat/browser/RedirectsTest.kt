package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedirectsTest {

    private fun chain(vararg urls: String): RedirectTracker {
        val tracker = RedirectTracker()
        urls.forEachIndexed { i, url -> tracker.record(url, nowMs = 1_000L + i) }
        return tracker
    }

    @Test
    fun countsRedirectsAndDomainJumps() {
        val tracker = chain(
            "https://news.example.com/a",
            "https://news.example.com/b", // same domain: redirect, no jump
            "https://www.news.example.com/c", // www pair: no jump
            "https://ads1.example.net/x",
            "https://ads2.example.org/y",
        )
        assertEquals(4, tracker.redirectCount)
        assertEquals(2, tracker.domainJumps)
        assertEquals(3, tracker.distinctDomains)
    }

    @Test
    fun sameUrlRecordedTwiceCountsOnce() {
        val tracker = chain("https://a.example.com/", "https://a.example.com/")
        assertEquals(0, tracker.redirectCount)
    }

    @Test
    fun popupTabClosedOnlyAfterAgeAndManyDomainJumps() {
        val tracker = chain(
            "https://a.example.com/",
            "https://b.example.net/",
            "https://c.example.org/",
            "https://d.example.net/",
            "https://e.example.org/",
            "https://f.example.net/",
        )
        assertEquals(5, tracker.domainJumps)
        val openedAt = 0L
        // Too young: never closed yet.
        assertFalse(
            RedirectVerdict.shouldClosePopupTab(
                isPopupTab = true, isActiveTab = false,
                openedAtMs = openedAt, nowMs = 10_000L,
                loading = true, tracker = tracker,
            ),
        )
        // Old enough and still loading: closed.
        assertTrue(
            RedirectVerdict.shouldClosePopupTab(
                isPopupTab = true, isActiveTab = false,
                openedAtMs = openedAt, nowMs = 16_000L,
                loading = true, tracker = tracker,
            ),
        )
        // Settled long ago (not loading, no recent redirect): kept.
        assertFalse(
            RedirectVerdict.shouldClosePopupTab(
                isPopupTab = true, isActiveTab = false,
                openedAtMs = openedAt, nowMs = 60_000L,
                loading = false, tracker = tracker,
            ),
        )
    }

    @Test
    fun userOrAgentTabAndActiveTabAreNeverAutoClosed() {
        val tracker = chain(
            "https://a.example.com/", "https://b.example.net/",
            "https://c.example.org/", "https://d.example.net/",
            "https://e.example.org/", "https://f.example.net/",
        )
        assertFalse(
            RedirectVerdict.shouldClosePopupTab(
                isPopupTab = false, isActiveTab = false,
                openedAtMs = 0L, nowMs = 60_000L,
                loading = true, tracker = tracker,
            ),
        )
        assertFalse(
            RedirectVerdict.shouldClosePopupTab(
                isPopupTab = true, isActiveTab = true,
                openedAtMs = 0L, nowMs = 60_000L,
                loading = true, tracker = tracker,
            ),
        )
    }

    @Test
    fun mainTabReportOnlyWhenUnsettledAcrossDomains() {
        val adChain = chain(
            "https://news.example.com/",
            "https://ads1.example.net/",
            "https://ads2.example.org/",
            "https://ads3.example.net/",
        )
        val report = RedirectVerdict.mainTabReport(adChain, settled = false)
        assertTrue(report!!.contains("3 redirects across 4 domains"))
        assertTrue(report.contains("ad redirect chain"))
        // Settled in the end: no report.
        assertNull(RedirectVerdict.mainTabReport(adChain, settled = true))
        // Slow but same-domain: still-loading only, no ad label.
        val slow = chain(
            "https://news.example.com/a",
            "https://news.example.com/b",
            "https://www.news.example.com/c",
        )
        assertNull(RedirectVerdict.mainTabReport(slow, settled = false))
    }

    @Test
    fun closedRedirectingPopupLine() {
        val queue = PopupEventQueue()
        queue.enqueue(
            PopupEvent(
                opened = false,
                url = "https://ads.example.net/final",
                closedRedirecting = true,
            ),
        )
        assertEquals(
            listOf("popup: closed background tab that kept redirecting https://ads.example.net/final"),
            queue.drainLines(),
        )
    }
}
