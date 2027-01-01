package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacySecurityTest {

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun `normal mode is never strict`() {
        assertFalse(
            PrivacyPolicy.effectiveStrict(
                PrivacyMode.NORMAL, "example.com", emptySet(),
            ),
        )
    }

    @Test
    fun `strict applies except whitelist www bare pair`() {
        val whitelist = setOf("bank.example")
        assertTrue(
            PrivacyPolicy.effectiveStrict(
                PrivacyMode.STRICT, "example.com", whitelist,
            ),
        )
        assertFalse(
            PrivacyPolicy.effectiveStrict(
                PrivacyMode.STRICT, "bank.example", whitelist,
            ),
        )
        assertFalse(
            PrivacyPolicy.effectiveStrict(
                PrivacyMode.STRICT, "www.bank.example", whitelist,
            ),
        )
        assertTrue(
            PrivacyPolicy.effectiveStrict(
                PrivacyMode.STRICT, "login.bank.example", whitelist,
            ),
        )
    }

    @Test
    fun `strict navigation upgrades http and strips tracking`() {
        assertEquals(
            "https://example.com/page?id=3",
            PrivacyPolicy.navigationUrl(
                "http://example.com/page?utm_source=x&id=3&fbclid=abc",
                PrivacyMode.STRICT, emptySet(),
            ),
        )
    }

    @Test
    fun `whitelist and normal navigation are unchanged`() {
        val url = "http://example.com/page?utm_source=x"
        assertEquals(
            url,
            PrivacyPolicy.navigationUrl(
                url, PrivacyMode.STRICT, setOf("example.com"),
            ),
        )
        assertEquals(
            url,
            PrivacyPolicy.navigationUrl(url, PrivacyMode.NORMAL, emptySet()),
        )
    }

    @Test
    fun `http upgrade skips localhost and ip addresses`() {
        assertNull(PrivacyPolicy.httpsUpgrade("http://localhost:8080/a"))
        assertNull(PrivacyPolicy.httpsUpgrade("http://192.168.1.5/a"))
        assertNull(PrivacyPolicy.httpsUpgrade("https://example.com/a"))
        assertEquals(
            "https://example.com/a",
            PrivacyPolicy.httpsUpgrade("http://example.com/a"),
        )
        assertTrue(
            PrivacyPolicy.staysHttpInStrict(
                "http://localhost/a", PrivacyMode.STRICT, emptySet(),
            ),
        )
    }

    @Test
    fun `gpc header only for strict sites`() {
        assertEquals(
            mapOf("Sec-GPC" to "1"),
            PrivacyPolicy.gpcHeaders(
                "https://example.com/", PrivacyMode.STRICT, emptySet(),
            ),
        )
        assertTrue(
            PrivacyPolicy.gpcHeaders(
                "https://example.com/", PrivacyMode.NORMAL, emptySet(),
            ).isEmpty(),
        )
        assertTrue(
            PrivacyPolicy.gpcHeaders(
                "https://example.com/", PrivacyMode.STRICT,
                setOf("example.com"),
            ).isEmpty(),
        )
        assertTrue(
            PrivacyPolicy.gpcScript(setOf("example.com"))
                .contains("globalPrivacyControl"),
        )
    }

    @Test
    fun `tracking parameters are stripped, others kept in order`() {
        assertEquals(
            "https://shop.example/item?color=red&size=9#reviews",
            PrivacyPolicy.stripTrackingParams(
                "https://shop.example/item?utm_medium=email&color=red" +
                    "&gclid=xyz&size=9&mc_cid=1&igshid=2#reviews",
            ),
        )
        assertEquals(
            "https://example.com/",
            PrivacyPolicy.stripTrackingParams(
                "https://example.com/?utm_source=x&fbclid=y&msclkid=z",
            ),
        )
        val clean = "https://example.com/?q=utm_source"
        assertEquals(clean, PrivacyPolicy.stripTrackingParams(clean))
    }

    @Test
    fun `always allow expires after 90 days`() {
        val granted = 1_000_000L
        assertFalse(GrantExpiry.isExpired(granted, granted + 89 * day))
        assertTrue(GrantExpiry.isExpired(granted, granted + 90 * day))
        assertTrue(GrantExpiry.isExpired(granted, granted + 91 * day))
    }

    @Test
    fun `expiring soon inside last 7 days only`() {
        val granted = 1_000_000L
        assertFalse(GrantExpiry.isExpiringSoon(granted, granted + 82 * day))
        assertTrue(GrantExpiry.isExpiringSoon(granted, granted + 83 * day))
        assertTrue(GrantExpiry.isExpiringSoon(granted, granted + 89 * day))
        assertFalse(GrantExpiry.isExpiringSoon(granted, granted + 90 * day))
    }

    @Test
    fun `legacy grants count from migration time`() {
        val migration = 5_000_000L
        assertEquals(
            migration,
            GrantExpiry.effectiveGrantedAt(null, migration),
        )
        assertEquals(
            migration,
            GrantExpiry.effectiveGrantedAt(0L, migration),
        )
        assertEquals(
            42L,
            GrantExpiry.effectiveGrantedAt(42L, migration),
        )
        val hosts = setOf("example.com")
        assertEquals(
            hosts,
            GrantExpiry.activeHosts(
                hosts, emptyMap(), migration, migration + 89 * day,
            ),
        )
        assertTrue(
            GrantExpiry.activeHosts(
                hosts, emptyMap(), migration, migration + 90 * day,
            ).isEmpty(),
        )
    }

    @Test
    fun `active grants filter expired and keep renewal`() {
        val now = 200 * day
        val active = GrantExpiry.activeGrants(
            setOf("old.example", "new.example"),
            mapOf(
                "old.example" to now - 100 * day,
                "new.example" to now - day,
            ),
            migrationAt = 0L,
            now = now,
        )
        assertEquals(listOf("new.example"), active.map { it.host })
        assertTrue(active.single().expiresAt > now + 88 * day)
    }

    @Test
    fun `incognito permissions are allow once only`() {
        assertFalse(IncognitoPermissionPolicy.offerAlwaysAllow(true))
        assertTrue(IncognitoPermissionPolicy.offerAlwaysAllow(false))
        assertFalse(
            IncognitoPermissionPolicy.shouldRemember(
                incognito = true, remember = true,
            ),
        )
        assertTrue(
            IncognitoPermissionPolicy.shouldRemember(
                incognito = false, remember = true,
            ),
        )
        assertNull(
            IncognitoPermissionPolicy.rememberedDecision(true, true),
        )
        assertNull(
            IncognitoPermissionPolicy.rememberedDecision(true, false),
        )
        assertEquals(
            true,
            IncognitoPermissionPolicy.rememberedDecision(false, true),
        )
    }

    @Test
    fun `executable and app downloads warn`() {
        for (name in listOf(
            "app.apk", "setup.exe", "setup.msi", "disk.dmg",
            "run.bat", "run.sh", "lib.jar",
        )) {
            assertEquals(
                name,
                listOf(DownloadWarningReason.EXECUTABLE),
                DownloadWarning.classify(
                    "https://example.com/$name", name, "",
                ),
            )
        }
        assertTrue(
            DownloadWarning.needsWarning(
                "https://example.com/files/app.apk?token=1",
                "download", "",
            ),
        )
        assertTrue(
            DownloadWarning.needsWarning(
                "https://example.com/download", "download",
                "application/vnd.android.package-archive",
            ),
        )
    }

    @Test
    fun `html and svg downloads warn`() {
        assertEquals(
            listOf(DownloadWarningReason.HTML_OR_SVG),
            DownloadWarning.classify(
                "https://example.com/page.html", "page.html", "text/html",
            ),
        )
        assertTrue(
            DownloadWarning.needsWarning(
                "https://example.com/pic", "pic.svg", "image/svg+xml",
            ),
        )
    }

    @Test
    fun `http download warns and https page downgrade is named`() {
        assertEquals(
            listOf(DownloadWarningReason.INSECURE_HTTP),
            DownloadWarning.classify(
                "http://example.com/file.pdf", "file.pdf",
                "application/pdf",
            ),
        )
        assertEquals(
            listOf(DownloadWarningReason.DOWNGRADE),
            DownloadWarning.classify(
                "http://example.com/file.pdf", "file.pdf",
                "application/pdf",
                pageUrl = "https://example.com/page",
            ),
        )
    }

    @Test
    fun `ordinary https download does not warn`() {
        assertFalse(
            DownloadWarning.needsWarning(
                "https://example.com/report.pdf", "report.pdf",
                "application/pdf",
                pageUrl = "https://example.com/page",
            ),
        )
        assertNull(
            DownloadWarning.warningText(
                "https://example.com/photo.jpg", "photo.jpg", "image/jpeg",
            ),
        )
    }

    @Test
    fun `risky http executable carries both warnings`() {
        assertEquals(
            listOf(
                DownloadWarningReason.EXECUTABLE,
                DownloadWarningReason.DOWNGRADE,
            ),
            DownloadWarning.classify(
                "http://example.com/app.apk", "app.apk", "",
                pageUrl = "https://example.com/",
            ),
        )
    }

    @Test
    fun `sensitive query names are detected and masked`() {
        val url = "https://example.com/reset?token=abc123" +
            "&password=hunter2&q=shoes&otp=123456"
        assertEquals(
            listOf("token", "password", "otp"),
            SensitiveUrlQuery.sensitiveNames(url),
        )
        val masked = SensitiveUrlQuery.maskedUrl(url)
        assertTrue(masked.contains("token=•••"))
        assertTrue(masked.contains("password=•••"))
        assertTrue(masked.contains("otp=•••"))
        assertTrue(masked.contains("q=shoes"))
        assertFalse(masked.contains("abc123"))
        assertFalse(masked.contains("hunter2"))
        assertFalse(masked.contains("123456"))
        assertEquals(
            listOf("access_token", "cardNumber", "code"),
            SensitiveUrlQuery.sensitiveNames(
                "https://example.com/cb?access_token=x" +
                    "&cardNumber=4111&code=authcode",
            ),
        )
        assertEquals(
            listOf("password", "access_token"),
            SensitiveUrlQuery.sensitiveNames(
                "https://alice:secret@example.com/" +
                    "#access_token=xyz",
            ),
        )
        assertFalse(
            SensitiveUrlQuery.maskedUrl(
                "https://alice:secret@example.com/",
            ).contains("secret"),
        )
    }

    @Test
    fun `ordinary query params pass`() {
        val url = "https://example.com/search?q=tokenizer" +
            "&author=ann&filter=cardboard&sort=price" +
            "&page=2&utm_source=news&promo_code=SAVE10"
        assertEquals(
            emptyList<String>(),
            SensitiveUrlQuery.sensitiveNames(url),
        )
        assertEquals(url, SensitiveUrlQuery.maskedUrl(url))
    }

    @Test
    fun `safe browsing threat labels are plain`() {
        assertEquals("malware", SafeBrowsingText.threatLabel(1))
        assertEquals("phishing", SafeBrowsingText.threatLabel(2))
        assertTrue(
            SafeBrowsingText.warningText("https://bad.example/x", 2)
                .contains("bad.example"),
        )
    }
}
