package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Links shared into Tov: extraction from shared text and VIEW data. */
class SharedLinkTest {

    @Test
    fun `bare link and link inside shared text`() {
        assertEquals(
            "https://example.com/page",
            SharedLink.extractUrl("https://example.com/page"),
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc123",
            SharedLink.extractUrl("Look at this video\nhttps://www.youtube.com/watch?v=abc123\nvia YouTube"),
        )
        assertEquals(
            "http://example.com/a?b=1&c=2#top",
            SharedLink.extractUrl("title http://example.com/a?b=1&c=2#top end"),
        )
    }

    @Test
    fun `sentence punctuation is not part of the link`() {
        assertEquals(
            "https://example.com/page",
            SharedLink.extractUrl("See https://example.com/page."),
        )
        assertEquals(
            "https://example.com/page",
            SharedLink.extractUrl("(https://example.com/page)"),
        )
        assertEquals(
            "https://example.com/page",
            SharedLink.extractUrl("Really? https://example.com/page!"),
        )
        // A bracket the URL itself opened stays.
        assertEquals(
            "https://en.wikipedia.org/wiki/X_(disambiguation)",
            SharedLink.extractUrl("https://en.wikipedia.org/wiki/X_(disambiguation)"),
        )
    }

    @Test
    fun `first real web link wins, non-web schemes never do`() {
        assertEquals(
            "https://second.example.com/",
            SharedLink.extractUrl("https:// first https://second.example.com/"),
        )
        assertNull(SharedLink.extractUrl("no link here"))
        assertNull(SharedLink.extractUrl("ftp://example.com/file"))
        assertNull(SharedLink.extractUrl("javascript:alert(1)"))
        assertNull(SharedLink.extractUrl(""))
    }

    @Test
    fun `send intent reads text then subject, view intent reads data`() {
        assertEquals(
            "https://example.com/from-text",
            SharedLink.urlFromIntent(
                action = "android.intent.action.SEND",
                type = "text/plain",
                text = "Shared: https://example.com/from-text",
                subject = "https://example.com/from-subject",
                data = null,
            ),
        )
        assertEquals(
            "https://example.com/from-subject",
            SharedLink.urlFromIntent(
                action = "android.intent.action.SEND",
                type = "text/plain; charset=utf-8",
                text = "just a title",
                subject = "https://example.com/from-subject",
                data = null,
            ),
        )
        assertEquals(
            "https://example.com/viewed",
            SharedLink.urlFromIntent(
                action = "android.intent.action.VIEW",
                type = null,
                text = null,
                subject = null,
                data = "https://example.com/viewed",
            ),
        )
        // A shared image is not a link share; a launcher intent neither.
        assertNull(
            SharedLink.urlFromIntent(
                action = "android.intent.action.SEND",
                type = "image/png",
                text = "https://example.com/nope",
                subject = null,
                data = null,
            ),
        )
        assertNull(
            SharedLink.urlFromIntent(
                action = "android.intent.action.MAIN",
                type = null,
                text = "https://example.com/nope",
                subject = null,
                data = "https://example.com/nope",
            ),
        )
    }
}
