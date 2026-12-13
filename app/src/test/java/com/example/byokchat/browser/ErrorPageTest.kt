package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorPageTest {

    @Test
    fun errorPageIsOneFriendlyMessageWithRetryAndSearch() {
        val html = ErrorPage.html(
            "The site could not be found. Check the address or your connection.",
            "https://node.js/",
        )
        assertTrue(html.contains("Could not open node.js"))
        assertTrue(html.contains("The site could not be found"))
        assertTrue(html.contains("href=\"${ErrorPage.RETRY_URL}\""))
        assertTrue(html.contains("href=\"${ErrorPage.SEARCH_URL}\""))
        assertTrue(html.contains("Search for node.js"))
        // No raw technical error text on the user's face (B07).
        assertFalse(html.contains("net::ERR"))
        assertFalse(html.contains("ERR_NAME_NOT_RESOLVED"))
    }

    @Test
    fun errorPageEscapesHostAndUrl() {
        val html = ErrorPage.html("<b>boom</b>", "https://example.com/?q=<script>")
        assertFalse(html.contains("<b>boom</b>"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;b&gt;boom&lt;/b&gt;"))
    }
}
