package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserCoreTest {

    @Test
    fun mediaGestureRuleOnlyRelaxedOnAiCollabTabs() {
        // C1: the agent's click is not a real touch, so an AI-collab
        // tab must not require one for media with sound; the user's
        // own tabs keep the normal browser rule.
        assertFalse(mediaPlaybackRequiresUserGesture(TabMode.AI_COLLAB))
        assertTrue(mediaPlaybackRequiresUserGesture(TabMode.USER))
        assertTrue(mediaPlaybackRequiresUserGesture(TabMode.INCOGNITO))
        // Autoplay setting defaults off; on relaxes every tab type.
        assertFalse(BrowserSettings().videoAutoplay)
        assertFalse(mediaPlaybackRequiresUserGesture(TabMode.USER, videoAutoplay = true))
        assertFalse(mediaPlaybackRequiresUserGesture(TabMode.INCOGNITO, videoAutoplay = true))
        assertFalse(mediaPlaybackRequiresUserGesture(TabMode.AI_COLLAB, videoAutoplay = true))
    }

    @Test
    fun cssToViewPxAppliesDensityAndPinchZoom() {
        // C2 masking / C4 tap: CSS px -> device px is density times
        // visual-viewport scale; degenerate values fall back to 1.
        assertEquals(200.0, cssToViewPx(100.0, devicePixelRatio = 2.0, visualScale = 1.0), 0.001)
        assertEquals(300.0, cssToViewPx(100.0, devicePixelRatio = 2.0, visualScale = 1.5), 0.001)
        assertEquals(100.0, cssToViewPx(100.0, devicePixelRatio = 0.0, visualScale = 0.0), 0.001)
    }

    @Test
    fun relativePointScaleMatchesScreenshotAtAnyZoom() {
        // C4: 0..1000 across the viewport, the screenshot scale.
        assertTrue(isValidRelativePoint(0, 0))
        assertTrue(isValidRelativePoint(1000, 1000))
        assertTrue(isValidRelativePoint(500, 250))
        assertFalse(isValidRelativePoint(-1, 500))
        assertFalse(isValidRelativePoint(500, 1001))
        // The point is the same fraction of the view bitmap the
        // screenshot showed: centre of a 720px-wide view is 360px.
        assertEquals(360.0, relativePointToViewPx(500, 720.0), 0.001)
        assertEquals(0.0, relativePointToViewPx(0, 720.0), 0.001)
        assertEquals(720.0, relativePointToViewPx(1000, 720.0), 0.001)
        // Ad-overflow evidence: 640px ad pushed the document to
        // 480 CSS px in a 392 CSS px layout, visual scale 0.818.
        // The screenshot centre must tap the view centre (not 61%
        // across, as innerWidth mapping did) and hit-test at the
        // visual-viewport centre, 240 CSS px.
        val viewWidthPx = 392.0 * 2.75
        assertEquals(viewWidthPx / 2, relativePointToViewPx(500, viewWidthPx), 0.001)
        assertEquals(
            240.0,
            relativePointToVisualCss(500, visualOffsetCss = 0.0, visualSizeCss = 480.0),
            0.001,
        )
        // Scrolled visual viewport: offset shifts the CSS point.
        assertEquals(
            340.0,
            relativePointToVisualCss(500, visualOffsetCss = 100.0, visualSizeCss = 480.0),
            0.001,
        )
    }

    @Test
    fun fingerTouchParametersStayInResearchedHumanRanges() {
        assertEquals("finger", FingerTouchSpec.TOOL_TYPE)
        assertEquals("touchscreen", FingerTouchSpec.SOURCE)
        assertEquals(listOf("ACTION_DOWN", "ACTION_MOVE", "ACTION_UP"), FingerTouchSpec.ACTIONS)
        for (x in listOf(0, 123, 500, 999, 1000)) {
            for (y in listOf(0, 250, 777, 1000)) {
                assertTrue(FingerTouchSpec.holdMs(x, y) in 90L..160L)
                val (dx, dy) = FingerTouchSpec.driftCssPx(x, y)
                assertTrue(dx in 2f..4f)
                assertTrue(dy in 2f..4f)
            }
        }
        assertEquals(0.5f, FingerTouchSpec.PRESSURE, 0.001f)
        assertTrue(FingerTouchSpec.CONTACT_MAJOR_MM in 8f..12f)
        assertTrue(FingerTouchSpec.CONTACT_MINOR_MM in 8f..12f)
        // 10mm at 440dpi is about 173 device px; density converts, not a fixed px count.
        assertEquals(173.2f, FingerTouchSpec.contactPx(10f, 440), 1f)
        assertEquals(63f, FingerTouchSpec.contactPx(10f, 160), 1f)
    }

    @Test
    fun addressInputResolvesAddressesAndSearches() {
        TldList.installForTest(setOf("com", "vn", "io", "photography", "museum", "org"))
        assertEquals("https://example.com", AddressInput.resolve("example.com", SearchEngine.GOOGLE))
        assertEquals("https://www.example.com/path", AddressInput.resolve("www.example.com/path", SearchEngine.GOOGLE))
        assertEquals("http://example.com", AddressInput.resolve("http://example.com", SearchEngine.GOOGLE))
        assertEquals("http://localhost:8080/x", AddressInput.resolve("localhost:8080/x", SearchEngine.GOOGLE))
        assertNull(AddressInput.resolve("   ", SearchEngine.GOOGLE))
        val search = AddressInput.resolve("triển lãm quốc phòng 2026", SearchEngine.GOOGLE)!!
        assertTrue(search.startsWith("https://www.google.com/search?q="))
        val ddg = AddressInput.resolve("hello world", SearchEngine.DUCKDUCKGO)!!
        assertTrue(ddg.startsWith("https://duckduckgo.com/?q="))
        // A single word is a search, not a broken address.
        assertTrue(AddressInput.resolve("wikipedia", SearchEngine.GOOGLE)!!.contains("/search?q="))
    }

    @Test
    fun addressInputUsesRealTldListNotDotHeuristic() {
        // B07: .js/.txt are not delegated TLDs, so these are searches;
        // a rare real TLD is an address. Explicit https is honoured
        // even with [] in the query (java.net.URI lost that host).
        TldList.installForTest(
            TldList.parse(sequenceOf("# header", "COM", "vn", "photography", "", "museum")),
        )
        assertTrue(AddressInput.resolve("node.js", SearchEngine.GOOGLE)!!.contains("/search?q=node.js"))
        assertTrue(AddressInput.resolve("next.js", SearchEngine.GOOGLE)!!.contains("/search?q="))
        assertTrue(AddressInput.resolve("file.txt", SearchEngine.GOOGLE)!!.contains("/search?q="))
        assertEquals(
            "https://example.photography",
            AddressInput.resolve("example.photography", SearchEngine.GOOGLE),
        )
        assertEquals(
            "https://example.com/?a[]=1",
            AddressInput.resolve("https://example.com/?a[]=1", SearchEngine.GOOGLE),
        )
        assertEquals("example.com", AddressInput.hostOf("https://example.com/?a[]=1"))
        assertEquals("https://node.js", AddressInput.resolve("https://node.js", SearchEngine.GOOGLE))
        assertEquals("http://192.168.1.1:8080/x", AddressInput.resolve("192.168.1.1:8080/x", SearchEngine.GOOGLE))
        // The explicit "Open <input>" suggestion can still force it.
        assertEquals("https://node.js", AddressInput.forcedAddressUrl("node.js"))
        assertNull(AddressInput.forcedAddressUrl("two words"))
    }

    @Test
    fun hostFamilyCoversWwwPairAndOptInSubdomains() {
        val approved = setOf("example.com", "www.example.com")
        assertTrue(HostFamily.matches("example.com", approved, emptySet()))
        assertTrue(HostFamily.matches("www.example.com", approved, emptySet()))
        assertFalse(HostFamily.matches("accounts.example.com", approved, emptySet()))
        assertTrue(HostFamily.matches("accounts.example.com", approved, setOf("example.com")))
        assertFalse(HostFamily.matches("example.com.evil.com", approved, setOf("example.com")))
        assertFalse(HostFamily.matches("notexample.com", approved, setOf("example.com")))
    }

    @Test
    fun hostListTextParsesAndReportsInvalid() {
        val parsed = HostListText.parse(
            "example.com\nhttps://www.wikipedia.org/wiki/X\n*.google.com\nnot a site\n\n# comment\nbad..host\nlocalhost:8080",
        )
        assertEquals(listOf("example.com", "wikipedia.org", "google.com", "localhost"), parsed.hosts)
        assertEquals(listOf("google.com"), parsed.subdomainRoots)
        assertEquals(listOf("not a site", "bad..host"), parsed.invalid)
        val text = HostListText.format(
            setOf("example.com", "www.example.com", "google.com", "www.google.com"),
            setOf("google.com"),
        )
        assertEquals("example.com\n*.google.com", text)
    }

    @Test
    fun sensitiveActionDetection() {
        assertTrue(SensitiveAction.isSensitive("Pay now"))
        assertTrue(SensitiveAction.isSensitive("Thanh toán"))
        assertTrue(SensitiveAction.isSensitive("Delete account"))
        assertTrue(SensitiveAction.isSensitive("Continue", url = "https://shop.example/checkout"))
        assertFalse(SensitiveAction.isSensitive("Continue", url = "https://example.com/article"))
        assertFalse(SensitiveAction.isSensitive("Read more"))
        assertFalse(SensitiveAction.isSensitive("Search"))
    }

    @Test
    fun fillFieldClassification() {
        // Ordinary: search and plain text fill without asking.
        assertEquals(FillFieldKind.ORDINARY,
            FillFieldClassifier.classify("search", "Search", false, null))
        assertEquals(FillFieldKind.ORDINARY,
            FillFieldClassifier.classify("text", "Keyword", false, null))
        // Personal data fills freely; submit carries the checkpoint.
        assertEquals(FillFieldKind.PERSONAL,
            FillFieldClassifier.classify("email", "Email", false, null))
        assertEquals(FillFieldKind.PERSONAL,
            FillFieldClassifier.classify("text", "Số điện thoại", false, null))
        // Locked stays hard-blocked.
        assertEquals(FillFieldKind.LOCKED,
            FillFieldClassifier.classify("password", "Password", true, "password"))
        assertEquals(FillFieldKind.LOCKED,
            FillFieldClassifier.classify("text", "Code", true, "otp"))
        // Unrecognised type asks instead of guessing.
        assertEquals(FillFieldKind.UNKNOWN,
            FillFieldClassifier.classify("weird-widget", "Thing", false, null))
        // Submit/send stays sensitive; typing is not submitting.
        assertTrue(SensitiveAction.isSensitive("Send"))
        assertFalse(SensitiveAction.isSensitive("Search"))
    }
}
