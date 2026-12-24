package com.example.byokchat.browser

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Privacy mode and the pure rules behind Chunk 1 privacy &
 * security (23/12/2026): Normal / Strict with a per-site
 * whitelist, tracking-parameter stripping, HTTP upgrade, the
 * 90-day expiry of every "Always allow" grant, incognito
 * allow-once permissions, and download warnings. Kept
 * Android-free so every rule is unit-tested; the driver, store,
 * session and settings UI only apply these decisions.
 */

enum class PrivacyMode(val label: String) {
    NORMAL("Normal"),
    STRICT("Strict"),
    ;

    companion object {
        fun fromName(name: String?): PrivacyMode =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}

object PrivacyPolicy {

    /**
     * Strict applies to [host] only in Strict mode and only when
     * the site is not on the whitelist. A whitelist site runs
     * with Normal rules. The whitelist matches the www + bare
     * pair, never subdomains.
     */
    fun effectiveStrict(
        mode: PrivacyMode,
        host: String,
        whitelist: Set<String>,
    ): Boolean {
        if (mode != PrivacyMode.STRICT) return false
        val bare = HostFamily.bare(host)
        if (bare.isBlank()) return false
        return whitelist.none { HostFamily.bare(it) == bare }
    }

    /** Query parameters that exist only to track the click. */
    private val TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid",
        "mc_cid", "mc_eid", "igshid", "yclid", "twclid", "ttclid",
        "li_fat_id", "epik", "rb_clickid", "s_cid", "vero_id",
        "wickedid", "oly_anon_id", "oly_enc_id", "hsctatracking",
        "mkt_tok", "_ga", "_gl", "pk_campaign", "pk_kwd",
        "matomo_campaign", "matomo_kwd",
    )

    fun isTrackingParam(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.startsWith("utm_") || n in TRACKING_PARAMS
    }

    /**
     * [url] with tracking parameters removed. Order and encoding
     * of the remaining parameters are kept exactly; a URL with no
     * tracking parameters comes back unchanged.
     */
    fun stripTrackingParams(url: String): String {
        val qStart = url.indexOf('?')
        if (qStart < 0) return url
        val fragStart = url.indexOf('#', qStart)
        val query = if (fragStart >= 0) {
            url.substring(qStart + 1, fragStart)
        } else {
            url.substring(qStart + 1)
        }
        if (query.isEmpty()) return url
        val kept = query.split('&').filter { part ->
            val name = part.substringBefore('=')
            name.isNotEmpty() && !isTrackingParam(name)
        }
        val base = url.substring(0, qStart)
        val fragment = if (fragStart >= 0) url.substring(fragStart) else ""
        return if (kept.isEmpty()) {
            base + fragment
        } else {
            base + "?" + kept.joinToString("&") + fragment
        }
    }

    fun isHttp(url: String): Boolean =
        url.trim().lowercase().startsWith("http://")

    fun isHttps(url: String): Boolean =
        url.trim().lowercase().startsWith("https://")

    /**
     * The HTTPS version of an HTTP [url], or null when upgrading
     * is not possible or not sensible: already HTTPS, not HTTP,
     * localhost, an IP address, or a .local name. Those stay
     * HTTP and the caller warns instead.
     */
    fun httpsUpgrade(url: String): String? {
        val trimmed = url.trim()
        if (!isHttp(trimmed)) return null
        val host = AddressInput.hostOf(trimmed)
        if (host.isBlank() || host == "localhost" ||
            host.endsWith(".local") || isIpLiteral(host)
        ) {
            return null
        }
        return "https://" + trimmed.substring("http://".length)
    }

    fun isIpLiteral(host: String): Boolean {
        val h = host.trim().trim('[', ']')
        if (h.contains(':')) return true // IPv6 literal
        val parts = h.split('.')
        return parts.size == 4 &&
            parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
    }

    /**
     * The URL a navigation should actually load under [mode]:
     * Strict strips tracking parameters and upgrades HTTP to
     * HTTPS where possible; Normal and whitelist sites load the
     * URL exactly as given.
     */
    fun navigationUrl(
        url: String,
        mode: PrivacyMode,
        whitelist: Set<String>,
    ): String {
        if (!effectiveStrict(mode, AddressInput.hostOf(url), whitelist)) {
            return url
        }
        val stripped = stripTrackingParams(url)
        return httpsUpgrade(stripped) ?: stripped
    }

    /** True when [url] stays on plain HTTP under Strict rules. */
    fun staysHttpInStrict(
        url: String,
        mode: PrivacyMode,
        whitelist: Set<String>,
    ): Boolean =
        isHttp(url) &&
            effectiveStrict(mode, AddressInput.hostOf(url), whitelist)

    /** Sec-GPC header for a main-frame load, Strict sites only. */
    fun gpcHeaders(
        url: String,
        mode: PrivacyMode,
        whitelist: Set<String>,
    ): Map<String, String> =
        if (effectiveStrict(mode, AddressInput.hostOf(url), whitelist)) {
            mapOf("Sec-GPC" to "1")
        } else {
            emptyMap()
        }

    /**
     * Document-start script exposing navigator.globalPrivacyControl
     * on Strict sites. The whitelist is baked in and re-checked
     * against the page's own hostname, so a whitelist site never
     * sees the signal. Registered only in Strict mode.
     */
    fun gpcScript(whitelist: Set<String>): String {
        val hosts = whitelist.map { HostFamily.bare(it) }
            .filter { it.isNotBlank() }.sorted()
            .joinToString(",") { "'${it.replace("'", "")}'" }
        return """
            (function(){
              try {
                var host = (location.hostname || '').toLowerCase()
                  .replace(/^www\./, '');
                var whitelist = [$hosts];
                if (whitelist.indexOf(host) >= 0) return;
                Object.defineProperty(navigator, 'globalPrivacyControl', {
                  value: true, configurable: true
                });
              } catch (e) {}
            })();
        """.trimIndent()
    }
}

/** Every kind of "Always allow" grant that expires after 90 days. */
enum class GrantKind(val key: String) {
    AGENT_USE("agent_use"),
    AGENT_USE_SUBDOMAINS("agent_use_subdomains"),
    FILL("fill"),
    FILL_SUBDOMAINS("fill_subdomains"),
    SEND("send"),
    SEND_SUBDOMAINS("send_subdomains"),
    DOWNLOAD("download"),
    DOWNLOAD_SUBDOMAINS("download_subdomains"),
    POPUP("popup"),
}

/** One remembered grant with the time it was (last) approved. */
data class TimedGrant(
    val host: String,
    val grantedAt: Long,
) {
    val expiresAt: Long get() = GrantExpiry.expiresAt(grantedAt)
    fun isExpired(now: Long): Boolean = GrantExpiry.isExpired(grantedAt, now)
    fun isExpiringSoon(now: Long): Boolean =
        GrantExpiry.isExpiringSoon(grantedAt, now)
}

object GrantExpiry {
    const val TTL_MS: Long = 90L * 24 * 60 * 60 * 1000
    const val EXPIRING_SOON_MS: Long = 7L * 24 * 60 * 60 * 1000

    fun expiresAt(grantedAt: Long): Long = grantedAt + TTL_MS

    /** Expired at or after grantedAt + 90 days: ask again. */
    fun isExpired(grantedAt: Long, now: Long): Boolean =
        now >= expiresAt(grantedAt)

    /** Still active, but 7 days or less remain. */
    fun isExpiringSoon(grantedAt: Long, now: Long): Boolean =
        !isExpired(grantedAt, now) && expiresAt(grantedAt) - now <= EXPIRING_SOON_MS

    /**
     * When a grant counts as approved: its stored time, or the
     * migration time for grants saved before expiry existed
     * (their 90 days run from the first run of this version).
     */
    fun effectiveGrantedAt(storedGrantedAt: Long?, migrationAt: Long): Long =
        storedGrantedAt?.takeIf { it > 0 } ?: migrationAt

    /**
     * The grants still in force at [now]. [grantedAtByHost] holds
     * stored approval times; hosts without one are legacy grants
     * counted from [migrationAt].
     */
    fun activeGrants(
        hosts: Set<String>,
        grantedAtByHost: Map<String, Long>,
        migrationAt: Long,
        now: Long,
    ): List<TimedGrant> = hosts
        .map { host ->
            TimedGrant(
                host,
                effectiveGrantedAt(grantedAtByHost[host], migrationAt),
            )
        }
        .filterNot { it.isExpired(now) }
        .sortedBy { it.host }

    fun activeHosts(
        hosts: Set<String>,
        grantedAtByHost: Map<String, Long>,
        migrationAt: Long,
        now: Long,
    ): Set<String> =
        activeGrants(hosts, grantedAtByHost, migrationAt, now)
            .map { it.host }.toSet()

    private val dateFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    /** "Expires 23 Mar 2027" — plus "soon" inside the last 7 days. */
    fun expiryLabel(grantedAt: Long, now: Long): String {
        val date = Instant.ofEpochMilli(expiresAt(grantedAt))
            .atZone(ZoneId.systemDefault()).toLocalDate()
        val base = "Expires ${date.format(dateFormat)}"
        return if (isExpiringSoon(grantedAt, now)) {
            "$base — expiring soon, you will be asked again"
        } else {
            base
        }
    }
}

/**
 * Incognito site permissions (camera, microphone, location) are
 * allow-once only: the dialog never offers Always allow, a
 * decision is never stored, and a decision stored by an older
 * version never applies inside incognito.
 */
object IncognitoPermissionPolicy {

    fun offerAlwaysAllow(incognito: Boolean): Boolean = !incognito

    fun shouldRemember(incognito: Boolean, remember: Boolean): Boolean =
        remember && !incognito

    /** Stored decision that may apply, or null to ask. */
    fun rememberedDecision(incognito: Boolean, stored: Boolean?): Boolean? =
        if (incognito) null else stored
}

/** Why a download needs a warning before it starts. */
enum class DownloadWarningReason(val message: String) {
    EXECUTABLE(
        "This file can run as a program or install an app. " +
            "Only download it if you trust this site.",
    ),
    HTML_OR_SVG(
        "This is a web page file. It can contain scripts that run " +
            "when the file is opened.",
    ),
    INSECURE_HTTP(
        "This download uses HTTP, not HTTPS. Other people on the " +
            "network could see or change the file.",
    ),
    DOWNGRADE(
        "This page is HTTPS, but the file would download over " +
            "plain HTTP. Other people on the network could see or " +
            "change the file.",
    ),
}

object DownloadWarning {

    private val EXECUTABLE_EXTENSIONS = setOf(
        "apk", "exe", "msi", "dmg", "bat", "sh", "jar",
    )
    private val HTML_EXTENSIONS = setOf("html", "htm", "svg")
    private val EXECUTABLE_MIME_TYPES = setOf(
        "application/vnd.android.package-archive",
        "application/x-msdownload",
        "application/x-msdos-program",
        "application/x-apple-diskimage",
        "application/x-sh",
        "application/x-shellscript",
        "application/java-archive",
        "application/x-java-archive",
    )

    /**
     * Every warning that applies to one download. [pageUrl] is
     * the page the download came from (empty for a retry from
     * the downloads list); an HTTPS page downloading over HTTP
     * is a downgrade, reported instead of plain HTTP.
     */
    fun classify(
        url: String,
        fileName: String,
        mimeType: String,
        pageUrl: String = "",
    ): List<DownloadWarningReason> {
        val reasons = mutableListOf<DownloadWarningReason>()
        val extension = extensionOf(fileName).ifBlank { extensionOf(url) }
        val mime = mimeType.substringBefore(';').trim().lowercase()
        if (extension in EXECUTABLE_EXTENSIONS ||
            mime in EXECUTABLE_MIME_TYPES
        ) {
            reasons += DownloadWarningReason.EXECUTABLE
        }
        if (extension in HTML_EXTENSIONS ||
            mime == "text/html" || mime == "image/svg+xml"
        ) {
            reasons += DownloadWarningReason.HTML_OR_SVG
        }
        if (PrivacyPolicy.isHttp(url)) {
            reasons += if (PrivacyPolicy.isHttps(pageUrl)) {
                DownloadWarningReason.DOWNGRADE
            } else {
                DownloadWarningReason.INSECURE_HTTP
            }
        }
        return reasons
    }

    fun needsWarning(
        url: String,
        fileName: String,
        mimeType: String,
        pageUrl: String = "",
    ): Boolean = classify(url, fileName, mimeType, pageUrl).isNotEmpty()

    /** Warning text for the confirmation box, or null when safe. */
    fun warningText(
        url: String,
        fileName: String,
        mimeType: String,
        pageUrl: String = "",
    ): String? {
        val reasons = classify(url, fileName, mimeType, pageUrl)
        if (reasons.isEmpty()) return null
        return reasons.joinToString("\n") { it.message }
    }

    /** Lowercase extension of a file name or URL path, no dot. */
    fun extensionOf(nameOrUrl: String): String {
        val path = nameOrUrl.substringBefore('?').substringBefore('#')
            .substringAfterLast('/')
        val dot = path.lastIndexOf('.')
        if (dot < 0 || dot == path.length - 1) return ""
        return path.substring(dot + 1).lowercase()
            .filter { it.isLetterOrDigit() }
    }
}

/** Plain words for a Safe Browsing threat type. */
object SafeBrowsingText {
    // Values of SafeBrowsingResponse.SAFE_BROWSING_THREAT_*.
    fun threatLabel(threatType: Int): String = when (threatType) {
        1 -> "malware"
        2 -> "phishing"
        3 -> "unwanted software"
        4 -> "a potentially harmful app"
        else -> "a security threat"
    }

    fun warningText(url: String, threatType: Int): String {
        val host = AddressInput.hostOf(url).ifBlank { "This site" }
        return "$host was reported for ${threatLabel(threatType)}. " +
            "Going back is the safe choice."
    }
}
