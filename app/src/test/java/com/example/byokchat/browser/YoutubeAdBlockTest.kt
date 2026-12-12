package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeAdBlockTest {

    @Test
    fun onlyYouTubeHostsMatch() {
        assertTrue(YoutubeAdBlock.isYouTubeHost("youtube.com"))
        assertTrue(YoutubeAdBlock.isYouTubeHost("www.youtube.com"))
        assertTrue(YoutubeAdBlock.isYouTubeHost("m.youtube.com"))
        assertTrue(YoutubeAdBlock.isYouTubeHost("music.youtube.com"))
        assertTrue(YoutubeAdBlock.isYouTubeHost("M.YouTube.com."))
        assertFalse(YoutubeAdBlock.isYouTubeHost("notyoutube.com"))
        assertFalse(YoutubeAdBlock.isYouTubeHost("youtube.com.evil.example"))
        assertFalse(YoutubeAdBlock.isYouTubeHost("api.youtube.com"))
        assertFalse(YoutubeAdBlock.isYouTubeHost(""))
    }

    @Test
    fun urlMatchingUsesTheHostOnly() {
        assertTrue(YoutubeAdBlock.isYouTubeUrl("https://m.youtube.com/watch?v=abc"))
        assertTrue(YoutubeAdBlock.isYouTubeUrl("https://www.youtube.com/results?search_query=x"))
        assertFalse(YoutubeAdBlock.isYouTubeUrl("https://example.com/youtube.com/watch"))
        assertFalse(YoutubeAdBlock.isYouTubeUrl("not a url"))
    }

    @Test
    fun originRulesAreHttpsYouTubeOnly() {
        assertEquals(
            setOf(
                "https://youtube.com",
                "https://www.youtube.com",
                "https://m.youtube.com",
                "https://music.youtube.com",
            ),
            YoutubeAdBlock.ORIGIN_RULES,
        )
    }

    @Test
    fun pruneRemovesAdFieldsAtAnyDepth() {
        val payload = mapOf(
            "videoDetails" to mapOf("title" to "Song", "lengthSeconds" to "200"),
            "adPlacements" to listOf(mapOf("adPlacementRenderer" to "x")),
            "playerAds" to listOf("ad"),
            "streamingData" to mapOf(
                "formats" to listOf(mapOf("itag" to 18, "adSlots" to listOf("slot"))),
            ),
        )
        val pruned = YoutubeAdBlock.pruneAdFields(payload) as Map<*, *>
        assertFalse(pruned.containsKey("adPlacements"))
        assertFalse(pruned.containsKey("playerAds"))
        val formats = (pruned["streamingData"] as Map<*, *>)["formats"] as List<*>
        assertFalse((formats[0] as Map<*, *>).containsKey("adSlots"))
        // Real content survives untouched.
        assertEquals("Song", (pruned["videoDetails"] as Map<*, *>)["title"])
        assertEquals(18, (formats[0] as Map<*, *>)["itag"])
    }

    @Test
    fun pruneLeavesCleanPayloadsAndPrimitivesAlone() {
        assertEquals("text", YoutubeAdBlock.pruneAdFields("text"))
        assertEquals(42, YoutubeAdBlock.pruneAdFields(42))
        assertEquals(null, YoutubeAdBlock.pruneAdFields(null))
        val clean = mapOf("a" to listOf(1, 2), "b" to mapOf("c" to true))
        assertEquals(clean, YoutubeAdBlock.pruneAdFields(clean))
    }

    @Test
    fun scriptCarriesEveryAdFieldName() {
        // The script is built from the same constant the pure logic
        // uses, so the two cannot drift apart.
        for (field in YoutubeAdBlock.AD_FIELD_NAMES) {
            assertTrue("script misses $field", field in YoutubeAdBlock.SCRIPT)
        }
        assertTrue("ytInitialPlayerResponse" in YoutubeAdBlock.SCRIPT)
        assertTrue("/youtubei/" in YoutubeAdBlock.SCRIPT)
    }

    @Test
    fun settingDefaultsOn() {
        assertTrue(BrowserSettings().youtubeAdBlock)
    }
}
