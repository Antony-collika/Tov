package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserCoreTest {

    @Test
    fun mediaAutoplayPolicyIsMutedOnlyForUserTabsAndSoundForAgent() {
        assertEquals(
            MediaAutoplayPolicy.SOUND_ALLOWED, mediaAutoplayPolicy(TabMode.AI_COLLAB),
        )
        assertEquals(
            MediaAutoplayPolicy.MUTED_ONLY, mediaAutoplayPolicy(TabMode.USER),
        )
        assertEquals(
            MediaAutoplayPolicy.MUTED_ONLY, mediaAutoplayPolicy(TabMode.INCOGNITO),
        )
        assertFalse(BrowserSettings().videoAutoplay)
        assertEquals(
            MediaAutoplayPolicy.SOUND_ALLOWED,
            mediaAutoplayPolicy(TabMode.USER, videoAutoplay = true),
        )
        assertEquals(
            MediaAutoplayPolicy.SOUND_ALLOWED,
            mediaAutoplayPolicy(TabMode.INCOGNITO, videoAutoplay = true),
        )
    }

    @Test
    fun chromeLikeSettingsDefaults() {
        assertFalse(BrowserSettings().blockThirdPartyCookies)
        assertEquals(UserAgentChoice.DEFAULT, BrowserSettings().userAgent)
    }

    @Test
    fun blockOtherSiteCookiesMigratesFromAllowSetting() {
        assertFalse(
            ThirdPartyCookieSetting.blockFromStored(
                storedBlock = null, storedAllow = true,
            ),
        )
        assertTrue(
            ThirdPartyCookieSetting.blockFromStored(
                storedBlock = null, storedAllow = false,
            ),
        )
        assertTrue(
            ThirdPartyCookieSetting.blockFromStored(
                storedBlock = true, storedAllow = true,
            ),
        )
        assertFalse(
            ThirdPartyCookieSetting.blockFromStored(
                storedBlock = false, storedAllow = false,
            ),
        )
        assertFalse(
            ThirdPartyCookieSetting.blockFromStored(
                storedBlock = null, storedAllow = null,
            ),
        )
    }

    @Test
    fun userAgentDefaultStripsWebViewMarkerKeepingRealVersion() {
        val webViewUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 " +
            "Chrome/131.0.6778.39 Mobile Safari/537.36"
        val resolved = UserAgents.resolve(
            UserAgentChoice.DEFAULT, desktopSite = false, defaultUserAgent = webViewUa,
        )
        assertFalse(resolved.contains("wv"))
        assertTrue(resolved.contains("Chrome/131.0.6778.39"))
        assertTrue(resolved.contains("Mobile Safari"))
        assertEquals(
            webViewUa.replace("; wv", ""),
            UserAgents.stripWebViewMarker(webViewUa),
        )
        val fallback = UserAgents.resolve(
            UserAgentChoice.DEFAULT, desktopSite = false, defaultUserAgent = null,
        )
        assertTrue(fallback.contains("Android"))
        assertTrue(fallback.contains("Mobile"))
    }

    @Test
    fun userAgentChoicesAndDesktopPrecedence() {
        val deviceUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) " +
            "AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
        fun resolve(choice: UserAgentChoice, desktop: Boolean = false) =
            UserAgents.resolve(choice, desktop, deviceUa)
        assertTrue(resolve(UserAgentChoice.ANDROID_PHONE).contains("Chrome/131."))
        assertTrue(resolve(UserAgentChoice.ANDROID_PHONE).contains("Mobile"))
        assertFalse(resolve(UserAgentChoice.ANDROID_TABLET).contains("Mobile"))
        assertTrue(resolve(UserAgentChoice.WINDOWS_CHROME).contains("Windows NT 10.0"))
        assertTrue(resolve(UserAgentChoice.MACOS).contains("Macintosh"))
        assertTrue(resolve(UserAgentChoice.IPHONE).contains("iPhone"))
        assertTrue(resolve(UserAgentChoice.IPAD).contains("iPad"))
        assertTrue(resolve(UserAgentChoice.IPHONE, desktop = true).contains("Windows"))
        assertTrue(resolve(UserAgentChoice.DEFAULT, desktop = true).contains("Windows"))
        assertTrue(resolve(UserAgentChoice.IPHONE).contains("iPhone"))
        assertEquals(
            UserAgentChoice.IPAD, UserAgentChoice.fromName(UserAgentChoice.IPAD.name),
        )
        assertEquals(UserAgentChoice.DEFAULT, UserAgentChoice.fromName(null))
        assertEquals(UserAgentChoice.DEFAULT, UserAgentChoice.fromName("gone"))
        assertEquals(
            listOf(
                "Default", "Android (Phone)", "Android (Tablet)",
                "Windows (Chrome)", "macOS", "iPhone", "iPad",
            ),
            UserAgentChoice.entries.map { it.label },
        )
    }

    @Test
    fun protectedMediaIdGrantedWithoutDialog() {
        val drm = PermissionAskPolicy.RESOURCE_PROTECTED_MEDIA_ID
        val camera = "android.webkit.resource.VIDEO_CAPTURE"
        assertEquals(
            PermissionAskPolicy.Decision.GRANT_ALL,
            PermissionAskPolicy.decide(listOf(drm), mapOf(drm to null)),
        )
        assertEquals(
            PermissionAskPolicy.Decision.DENY,
            PermissionAskPolicy.decide(listOf(drm), mapOf(drm to false)),
        )
        assertEquals(
            PermissionAskPolicy.Decision.ASK,
            PermissionAskPolicy.decide(listOf(camera, drm), mapOf(camera to null, drm to null)),
        )
        assertEquals(
            PermissionAskPolicy.Decision.GRANT_ALL,
            PermissionAskPolicy.decide(listOf(camera, drm), mapOf(camera to true, drm to null)),
        )
        assertEquals(
            PermissionAskPolicy.Decision.GRANT_PROTECTED_ONLY,
            PermissionAskPolicy.decide(listOf(camera, drm), mapOf(camera to false, drm to null)),
        )
        assertEquals(
            PermissionAskPolicy.Decision.DENY,
            PermissionAskPolicy.decide(listOf(camera), mapOf(camera to false)),
        )
        assertEquals(
            PermissionAskPolicy.Decision.ASK,
            PermissionAskPolicy.decide(listOf("mystery"), mapOf("mystery" to null)),
        )
    }

    @Test
    fun mutedAutoplayGuardIsEventBasedAndToggleable() {
        val js = MutedAutoplay.INSTALL_JS
        assertTrue(js.contains("__tovMutedAutoplay"))
        assertTrue(js.contains("HTMLMediaElement"))
        assertTrue(js.contains("addEventListener('play'"))
        assertTrue(js.contains("volumechange"))
        assertTrue(js.contains("pointerdown"))
        assertFalse(js.contains("setInterval"))
        assertFalse(js.contains("MutationObserver"))
        assertFalse(js.contains("getBoundingClientRect"))
        assertEquals(
            MutedAutoplay.INSTALL_JS,
            MutedAutoplay.scriptFor(MediaAutoplayPolicy.MUTED_ONLY),
        )
        assertEquals(
            MutedAutoplay.DISABLE_JS,
            MutedAutoplay.scriptFor(MediaAutoplayPolicy.SOUND_ALLOWED),
        )
        assertTrue(js.contains("forced"))
        assertTrue(MutedAutoplay.DISABLE_JS.contains("forced"))
        assertTrue(MutedAutoplay.DISABLE_JS.contains("muted=false"))
        assertTrue(MutedAutoplay.GESTURE_JS.contains("gestured=true"))
        assertTrue(mediaControlJs(MediaControl.PLAY).contains("__tovMutedAutoplay"))
    }

    @Test
    fun cssToViewPxAppliesDensityAndPinchZoom() {
        assertEquals(200.0, cssToViewPx(100.0, devicePixelRatio = 2.0, visualScale = 1.0), 0.001)
        assertEquals(300.0, cssToViewPx(100.0, devicePixelRatio = 2.0, visualScale = 1.5), 0.001)
        assertEquals(100.0, cssToViewPx(100.0, devicePixelRatio = 0.0, visualScale = 0.0), 0.001)
    }

    @Test
    fun relativePointScaleMatchesScreenshotAtAnyZoom() {
        assertTrue(isValidRelativePoint(0, 0))
        assertTrue(isValidRelativePoint(1000, 1000))
        assertTrue(isValidRelativePoint(500, 250))
        assertFalse(isValidRelativePoint(-1, 500))
        assertFalse(isValidRelativePoint(500, 1001))
        assertEquals(360.0, relativePointToViewPx(500, 720.0), 0.001)
        assertEquals(0.0, relativePointToViewPx(0, 720.0), 0.001)
        assertEquals(720.0, relativePointToViewPx(1000, 720.0), 0.001)
        val viewWidthPx = 392.0 * 2.75
        assertEquals(viewWidthPx / 2, relativePointToViewPx(500, viewWidthPx), 0.001)
        assertEquals(
            240.0,
            relativePointToVisualCss(500, visualOffsetCss = 0.0, visualSizeCss = 480.0),
            0.001,
        )
        assertEquals(
            340.0,
            relativePointToVisualCss(500, visualOffsetCss = 100.0, visualSizeCss = 480.0),
            0.001,
        )
    }

    @Test
    fun fingerTouchParametersStayInLoggedHumanRanges() {
        assertEquals("finger", FingerTouchSpec.TOOL_TYPE)
        assertEquals("touchscreen", FingerTouchSpec.SOURCE)
        assertEquals(listOf("ACTION_DOWN", "ACTION_UP"), FingerTouchSpec.ACTIONS)
        assertEquals(1.0f, FingerTouchSpec.PRESSURE, 0.001f)
        val random = kotlin.random.Random(20261215)
        val holds = mutableSetOf<Long>()
        val contacts = mutableSetOf<Float>()
        repeat(500) {
            val sample = FingerTouchSpec.sample(random, density = 3.0)
            assertTrue(sample.holdMs in 50L..110L)
            assertTrue(sample.contactPx in 18f..36f)
            holds += sample.holdMs
            contacts += sample.contactPx
        }
        assertTrue(holds.size > 20)
        assertTrue(contacts.size > 3)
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
        assertTrue(AddressInput.resolve("wikipedia", SearchEngine.GOOGLE)!!.contains("/search?q="))
    }

    @Test
    fun addressInputUsesRealTldListNotDotHeuristic() {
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
    fun downloadApprovalScopesExactVsSubdomains() {
        val exact = setOf("example.com", "www.example.com")
        assertTrue(DownloadApprovalPolicy.isCovered("example.com", exact, emptySet()))
        assertTrue(DownloadApprovalPolicy.isCovered("www.example.com", exact, emptySet()))
        assertFalse(DownloadApprovalPolicy.isCovered("files.example.com", exact, emptySet()))
        assertTrue(
            DownloadApprovalPolicy.isCovered("files.example.com", exact, setOf("example.com")),
        )
        assertTrue(
            DownloadApprovalPolicy.isCovered("deep.files.example.com", exact, setOf("example.com")),
        )
        assertFalse(
            DownloadApprovalPolicy.isCovered("example.com.evil.com", exact, setOf("example.com")),
        )
        assertFalse(DownloadApprovalPolicy.isCovered("example.com", emptySet(), emptySet()))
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
    fun mediaTapRelativePointVariesInsideElement() {
        val points = (1..50).map {
            mediaTapRelativePoint(
                CssRect(146.0, 304.0, 100.0, 100.0), 0.0, 0.0, 392.0, 708.0,
                kotlin.random.Random(it),
            )!!
        }
        assertTrue(points.all { it.first in 436..563 && it.second in 464..535 })
        assertTrue(points.distinct().size > 10)
        val shifted = mediaTapRelativePoint(
            CssRect(246.0, 304.0, 100.0, 100.0), 100.0, 0.0, 392.0, 708.0,
            kotlin.random.Random(7),
        )!!
        assertTrue(shifted.first in 436..563)
    }

    @Test
    fun textFieldTapPointStaysInRandomSafeBand() {
        val rect = CssRect(20.0, 100.0, 320.0, 48.0)
        val points = (1..200).map {
            TextFieldTapSpec.randomSafePoint(
                rect, 0.0, 0.0, 360.0, 708.0, kotlin.random.Random(it),
            )!!
        }
        assertTrue(points.all { it.x in 100.0..260.0 })
        assertTrue(points.all { it.y in 114.4..133.6 })
        assertTrue(points.distinct().size > 50)
        val tall = (1..50).map {
            TextFieldTapSpec.randomSafePoint(
                CssRect(0.0, -400.0, 360.0, 1200.0),
                0.0, 0.0, 360.0, 708.0, kotlin.random.Random(it),
            )!!
        }
        assertTrue(tall.all { it.y in 0.0..708.0 })
        assertNull(TextFieldTapSpec.randomSafePoint(
            CssRect(10.0, 900.0, 200.0, 40.0), 0.0, 0.0, 360.0, 708.0))
        assertNull(TextFieldTapSpec.randomSafePoint(
            CssRect(10.0, 10.0, 0.0, 40.0), 0.0, 0.0, 360.0, 708.0))
    }

    @Test
    fun mediaTapRelativePointRejectsDegenerateAndOffscreen() {
        assertNull(mediaTapRelativePoint(CssRect(10.0, 10.0, 0.0, 40.0), 0.0, 0.0, 392.0, 708.0))
        assertNull(mediaTapRelativePoint(CssRect(10.0, 900.0, 40.0, 40.0), 0.0, 0.0, 392.0, 708.0))
        assertNull(mediaTapRelativePoint(CssRect(10.0, 10.0, 40.0, 40.0), 0.0, 0.0, 0.0, 708.0))
    }
}
