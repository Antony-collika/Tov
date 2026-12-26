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
    UPLOAD("upload"),
    UPLOAD_SUBDOMAINS("upload_subdomains"),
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

/**
 * Sensitive-field classification (chunk 2): which editable fields
 * are locked — value never shown to the model, never filled by it,
 * covered in screenshots. Covers password, one-time code, payment
 * (card number / CVV / expiry in an ordinary text field, by
 * autocomplete cc-* or by label/name) and identity documents
 * (national id, CCCD/CMND, passport), including a contenteditable
 * whose label says so. In-page JS is generated from this
 * same rule table.
 */
object SensitiveFieldClassifier {

    fun fold(text: String): String {
        val decomposed = java.text.Normalizer.normalize(
            text.lowercase(), java.text.Normalizer.Form.NFD,
        )
        return decomposed.replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd')
    }

    private fun tokensOf(vararg parts: String): Set<String> =
        parts.flatMap { part ->
            fold(part.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2"))
                .split(Regex("[^a-z0-9]+"))
                .filter { it.isNotEmpty() }
        }.toSet()

    private val NON_EDITABLE_TYPES = listOf(
        "button", "submit", "checkbox", "radio", "file", "image", "reset",
    )
    private val PAYMENT_PHRASES = listOf(
        "card number", "credit card", "debit card", "payment card",
        "so the", "the tin dung", "the ghi no", "the thanh toan",
        "cvv", "cvc", "security code", "ma bao mat the",
        "card expiry", "card expiration", "expiry date", "expiration date",
        "exp date", "han the", "ngay het han", "het han the",
    )
    private val IDENTITY_PHRASES = listOf(
        "national id", "identity card", "id card number",
        "identity number", "passport", "ho chieu",
        "can cuoc", "cccd", "cmnd", "chung minh nhan dan",
        "ma dinh danh ca nhan",
    )
    private val OTP_PHRASES = listOf(
        "one-time code", "one time code", "otp", "verification code",
        "ma xac thuc", "ma otp",
    )
    private val PAYMENT_TOKENS = listOf(
        "cardnumber", "ccnumber", "ccnum", "cardnum", "cvv", "cvc",
        "cvv2", "cvc2", "ccexp", "cardexpiry", "expiry", "expdate",
    )
    private val IDENTITY_TOKENS = listOf(
        "cccd", "cmnd", "passport", "passportnumber", "nationalid",
        "identitynumber",
    )
    private val OTP_INPUTMODE_NAME_PARTS = listOf(
        "otp", "code", "verify", "pin",
    )

    fun classify(
        tag: String,
        type: String,
        autocomplete: String,
        name: String,
        id: String,
        label: String,
        contentEditable: Boolean = false,
        inputMode: String = "",
    ): String? {
        val t = type.lowercase().trim()
        val tagLower = tag.lowercase().trim()
        val editable = contentEditable ||
            tagLower in setOf("textarea", "select") ||
            (tagLower == "input" && t !in NON_EDITABLE_TYPES)
        if (!editable) return null
        val acTokens = autocomplete.lowercase().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        val foldedLabel = fold(label)
        val foldedNameId = fold("$name $id")
        val nameTokens = tokensOf(name, id)
        val joinedName = foldedNameId.replace(Regex("[^a-z0-9]"), "")
        if (t == "password" || acTokens.any {
                it == "current-password" || it == "new-password"
            } || "password" in joinedName || "passwd" in joinedName ||
            "mat khau" in foldedLabel || "password" in foldedLabel
        ) return "password"
        if (acTokens.any { it == "one-time-code" }) return "otp"
        if (inputMode.lowercase().trim() == "numeric" &&
            OTP_INPUTMODE_NAME_PARTS.any { it in foldedNameId }
        ) return "otp"
        if (OTP_PHRASES.any { it in foldedLabel } || "otp" in nameTokens) {
            return "otp"
        }
        if (acTokens.any { it.startsWith("cc-") }) return "payment"
        if (PAYMENT_PHRASES.any { it in foldedLabel } ||
            PAYMENT_TOKENS.any { it in joinedName }
        ) return "payment"
        if (IDENTITY_PHRASES.any { it in foldedLabel } ||
            IDENTITY_TOKENS.any { it in joinedName }
        ) return "identity"
        return null
    }

    private fun jsArray(values: List<String>): String =
        values.joinToString(",", "[", "]") { "\"$it\"" }

    fun jsFunction(functionName: String): String = """
        function __tovFold(s) {
          return (s || '').toLowerCase().normalize('NFD').split('')
            .filter(function(c) { var n = c.charCodeAt(0); return n < 768 || n > 879; })
            .join('').replace(/đ/g, 'd');
        }
        function __tovFieldLabel(el) {
          var l = el.getAttribute('aria-label') || el.getAttribute('title') ||
            el.getAttribute('placeholder') ||
            el.getAttribute('aria-placeholder') || '';
          if (!l) {
            var ids = (el.getAttribute('aria-labelledby') || '').split(/\s+/);
            var parts = [];
            for (var i = 0; i < ids.length; i++) {
              if (!ids[i]) continue;
              var root = el.getRootNode ? el.getRootNode() : document;
              var ref = root.getElementById ? root.getElementById(ids[i]) : null;
              if (ref) parts.push(ref.innerText || ref.textContent || '');
            }
            l = parts.join(' ');
          }
          if (!l && el.id) {
            var root2 = el.getRootNode ? el.getRootNode() : document;
            var lab = root2.querySelector
              ? root2.querySelector('label[for="' + el.id + '"]') : null;
            if (lab) l = lab.textContent || '';
          }
          if (!l) {
            var wrap = el.closest ? el.closest('label') : null;
            if (wrap) l = wrap.innerText || wrap.textContent || '';
          }
          return l;
        }
        function __tovAnyIn(text, parts) {
          for (var i = 0; i < parts.length; i++) {
            if (text.indexOf(parts[i]) !== -1) return true;
          }
          return false;
        }
        function $functionName(el, label) {
          try {
            var tag = (el.tagName || '').toLowerCase();
            var type = (el.getAttribute('type') || '').toLowerCase();
            var editable = !!el.isContentEditable || tag === 'textarea' ||
              tag === 'select' || (tag === 'input' &&
                ${jsArray(NON_EDITABLE_TYPES)}.indexOf(type) === -1);
            if (!editable) return null;
            var ac = (el.getAttribute('autocomplete') || '')
              .toLowerCase().split(/\s+/);
            var nameId = __tovFold(
              (el.getAttribute('name') || '') + ' ' + (el.id || ''));
            var joined = nameId.replace(/[^a-z0-9]/g, '');
            var lab = __tovFold(
              label == null ? __tovFieldLabel(el) : label);
            if (type === 'password' ||
                ac.indexOf('current-password') !== -1 ||
                ac.indexOf('new-password') !== -1 ||
                joined.indexOf('password') !== -1 ||
                joined.indexOf('passwd') !== -1 ||
                lab.indexOf('password') !== -1 ||
                lab.indexOf('mat khau') !== -1) return 'password';
            if (ac.indexOf('one-time-code') !== -1) return 'otp';
            var im = (el.getAttribute('inputmode') || '').toLowerCase();
            if (im === 'numeric' &&
                __tovAnyIn(nameId, ${jsArray(OTP_INPUTMODE_NAME_PARTS)})) {
              return 'otp';
            }
            if (__tovAnyIn(lab, ${jsArray(OTP_PHRASES)}) ||
                /(^|[^a-z])otp([^a-z]|$)/.test(nameId)) return 'otp';
            for (var i = 0; i < ac.length; i++) {
              if (ac[i].indexOf('cc-') === 0) return 'payment';
            }
            if (__tovAnyIn(lab, ${jsArray(PAYMENT_PHRASES)}) ||
                __tovAnyIn(joined, ${jsArray(PAYMENT_TOKENS)})) {
              return 'payment';
            }
            if (__tovAnyIn(lab, ${jsArray(IDENTITY_PHRASES)}) ||
                __tovAnyIn(joined, ${jsArray(IDENTITY_TOKENS)})) {
              return 'identity';
            }
            return null;
          } catch (e) {
            return 'unknown';
          }
        }
    """.trimIndent()
}

/** One field of a possible sign-in form, as the scan reports it. */
data class AutofillFieldInfo(
    val selector: String,
    val type: String = "",
    val autocomplete: String = "",
    val label: String = "",
    val hidden: Boolean = false,
    /** Form identity (selector of the form), blank when formless. */
    val formKey: String = "",
    /** Document order among the reported fields. */
    val order: Int = 0,
)

/**
 * Saved-login autofill policy (chunk 2): fill only on the exact
 * HTTPS origin the login was saved for, port included; never guess
 * the username field is the first text box — only an autocomplete
 * username/email field or a type=email field near the password;
 * anything unusual (HTTP, a different origin, more than one
 * password form, hidden sign-in fields) asks the user instead of
 * filling. Pure, so every rule is unit-tested.
 */
object AutofillPolicy {

    sealed interface Decision {
        data class Fill(
            val usernameSelector: String?,
            val passwordSelector: String,
        ) : Decision

        /** Do not fill; show [reason] and let the user decide/type. */
        data class Ask(val reason: String) : Decision

        /** No sign-in password field on the page. */
        data object NoForm : Decision
    }

    /** host[:port] of an HTTPS URL, default port dropped; null otherwise. */
    fun httpsOriginHost(url: String): String? {
        val uri = try {
            java.net.URI(url.trim())
        } catch (e: Exception) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (host.isBlank()) return null
        val port = uri.port
        return if (port == -1 || port == 443) host else "$host:$port"
    }

    /** Saved host with a default :443 dropped, for exact comparison. */
    fun normalizeSavedHost(savedHost: String): String {
        var host = savedHost.trim().lowercase()
        host = host.removePrefix("https://").removePrefix("http://")
        host = host.substringBefore('/').trimEnd('.')
        if (host.endsWith(":443")) host = host.removeSuffix(":443")
        return host
    }

    fun decide(
        url: String,
        savedHost: String,
        fields: List<AutofillFieldInfo>,
    ): Decision {
        val passwords = fields.filter { isPasswordField(it) }
        if (passwords.isEmpty()) return Decision.NoForm
        val origin = httpsOriginHost(url)
            ?: return Decision.Ask(
                "This page is not on HTTPS, so the saved login was not filled.",
            )
        if (origin != normalizeSavedHost(savedHost)) {
            return Decision.Ask(
                "This page's origin ($origin) is not the origin the login " +
                    "was saved for (${normalizeSavedHost(savedHost)}), so " +
                    "the saved login was not filled.",
            )
        }
        if (passwords.any { it.hidden }) {
            return Decision.Ask(
                "This page has a hidden password field, so the saved " +
                    "login was not filled automatically.",
            )
        }
        val visiblePasswords = passwords.filter { !it.hidden }
        if (visiblePasswords.size > 1) {
            return Decision.Ask(
                "This page has more than one password field, so the " +
                    "saved login was not filled automatically.",
            )
        }
        val password = visiblePasswords.single()
        if (password.type.lowercase() != "password") {
            return Decision.Ask(
                "The password field on this page is shown as plain " +
                    "text, so the saved login was not filled automatically.",
            )
        }
        if (password.autocomplete.lowercase().split(Regex("\\s+"))
                .any { it == "new-password" }
        ) {
            return Decision.Ask(
                "This looks like a new-password form, not a sign-in " +
                    "form, so the saved login was not filled.",
            )
        }
        val usernameLike = fields.filter { isUsernameField(it) }
        if (usernameLike.any { it.hidden }) {
            return Decision.Ask(
                "This page has a hidden username field, so the saved " +
                    "login was not filled automatically.",
            )
        }
        val candidates = usernameLike.filter { field ->
            !field.hidden &&
                (field.formKey.isBlank() || password.formKey.isBlank() ||
                    field.formKey == password.formKey)
        }
        if (candidates.isEmpty()) {
            // Password only: the username is never guessed from the
            // first text box on the page.
            return Decision.Fill(null, password.selector)
        }
        val nearest = candidates.minByOrNull {
            kotlin.math.abs(it.order - password.order)
        }!!
        val nearestDistance = kotlin.math.abs(nearest.order - password.order)
        if (candidates.count {
                kotlin.math.abs(it.order - password.order) == nearestDistance
            } > 1
        ) {
            return Decision.Ask(
                "This page has more than one possible username field, " +
                    "so the saved login was not filled automatically.",
            )
        }
        return Decision.Fill(nearest.selector, password.selector)
    }

    private fun isPasswordField(field: AutofillFieldInfo): Boolean =
        SensitiveFieldClassifier.classify(
            "input", field.type, field.autocomplete, "", "", field.label,
        ) == "password"

    private fun isUsernameField(field: AutofillFieldInfo): Boolean =
        field.autocomplete.lowercase().split(Regex("\\s+"))
            .any { it == "username" || it == "email" } ||
            field.type.lowercase() == "email"
}

/**
 * One kind of data the Clear site data popup can clear. Each is
 * its own checkbox with its own size — never lumped into one
 * sentence (Duy, 24/12/2026).
 */
enum class ClearCategory(val label: String) {
    COOKIES("Cookies"),
    SITE_DATA("Site data"),
    CACHED_FILES("Cached files"),
    HISTORY("History"),
}

/** One site row on the Clear site data screen. */
data class SiteDataSite(
    val host: String,
    val visits: Int = 0,
    val cookiesBytes: Long = 0L,
    val siteDataBytes: Long = 0L,
    val historyBytes: Long = 0L,
    val isCurrentSite: Boolean = false,
) {
    /** Measured size, cached files excluded (shared, see below). */
    val totalBytes: Long get() = cookiesBytes + siteDataBytes + historyBytes

    fun bytesFor(category: ClearCategory): Long = when (category) {
        ClearCategory.COOKIES -> cookiesBytes
        ClearCategory.SITE_DATA -> siteDataBytes
        // Cached files live in one shared WebView cache; Android
        // gives no per-site size or per-site clear, so the popup
        // shows the whole cache size once, labelled for all sites.
        ClearCategory.CACHED_FILES -> 0L
        ClearCategory.HISTORY -> historyBytes
    }
}

object SiteDataPolicy {

    /**
     * Sites for Clear site data: every history host (with visit
     * count and the size its history entries take), plus hosts
     * known only from [extraHosts] (current site, permissions,
     * Normal-rules sites). Sorted by size, then host. Measured
     * cookie/site-data sizes are merged in by the caller.
     */
    fun sites(
        history: List<HistoryEntry>,
        extraHosts: Collection<String> = emptyList(),
        currentHost: String = "",
    ): List<SiteDataSite> {
        val byHost = LinkedHashMap<String, SiteDataSite>()
        for (entry in history) {
            val host = HostFamily.bare(AddressInput.hostOf(entry.url))
            if (host.isBlank()) continue
            val bytes = entry.url.toByteArray(Charsets.UTF_8).size +
                entry.title.toByteArray(Charsets.UTF_8).size + 16L
            val old = byHost[host]
            byHost[host] = if (old == null) {
                SiteDataSite(host, visits = 1, historyBytes = bytes)
            } else {
                old.copy(
                    visits = old.visits + 1,
                    historyBytes = old.historyBytes + bytes,
                )
            }
        }
        for (extra in extraHosts + currentHost) {
            val host = HostFamily.bare(extra)
            if (host.isNotBlank() && host !in byHost) {
                byHost[host] = SiteDataSite(host)
            }
        }
        val current = HostFamily.bare(currentHost)
        return byHost.values
            .map { it.copy(isCurrentSite = it.host == current) }
            .sortedWith(
                compareByDescending<SiteDataSite> { it.totalBytes }
                    .thenBy { it.host },
            )
    }

    /** Quick search over site hosts, case-insensitive. */
    fun search(sites: List<SiteDataSite>, query: String): List<SiteDataSite> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return sites
        return sites.filter { q in it.host.lowercase() }
    }

    /**
     * Size of one category for the selected sites. Cached files
     * are the shared cache total, counted once however many
     * sites are selected.
     */
    fun categoryBytes(
        category: ClearCategory,
        selected: List<SiteDataSite>,
        sharedCacheBytes: Long,
    ): Long = if (category == ClearCategory.CACHED_FILES) {
        sharedCacheBytes
    } else {
        selected.sumOf { it.bytesFor(category) }
    }

    /** History left after clearing [hosts] (www/bare pair). */
    fun historyAfterClearingHosts(
        history: List<HistoryEntry>,
        hosts: Collection<String>,
    ): List<HistoryEntry> {
        val bare = hosts.map { HostFamily.bare(it) }.toSet()
        return history.filterNot {
            HostFamily.bare(AddressInput.hostOf(it.url)) in bare
        }
    }
}

/**
 * The per-site Strict exception in the overflow menu (FOR THIS
 * SITE). The row always shows for a real site so the user can
 * see whether this site follows Strict or Normal rules. While
 * Strict is on for the whole browser, the switch is on when
 * this site uses Strict rules and off when it is on the
 * Normal-rules list; flipping it adds/removes the site and
 * reloads the page. In Normal mode the switch is off and
 * disabled: every site uses Normal rules until Strict is
 * turned on in Settings.
 */
object StrictSiteToggle {

    fun visible(host: String): Boolean =
        HostFamily.bare(host).isNotBlank()

    /** Flipping only means something while Strict is on. */
    fun enabled(mode: PrivacyMode): Boolean =
        mode == PrivacyMode.STRICT

    /** Switch position: true = Strict rules for this site. */
    fun checked(
        mode: PrivacyMode,
        host: String,
        normalRulesHosts: Set<String>,
    ): Boolean {
        if (mode != PrivacyMode.STRICT) return false
        val bare = HostFamily.bare(host)
        return normalRulesHosts.none { HostFamily.bare(it) == bare }
    }

    /**
     * Normal-rules membership after flipping the switch to
     * [strictOn]: Strict on removes the site, Strict off adds it.
     */
    fun normalRulesAfter(
        host: String,
        strictOn: Boolean,
        normalRulesHosts: Set<String>,
    ): Set<String> {
        val bare = HostFamily.bare(host)
        if (bare.isBlank()) return normalRulesHosts
        return if (strictOn) {
            normalRulesHosts.filterNot { HostFamily.bare(it) == bare }
                .toSet()
        } else {
            normalRulesHosts + bare
        }
    }
}

/**
 * Sites using Normal rules: quick search over sites the browser
 * already knows (history, current site, permissions). Tapping a
 * result adds it at once — there is no hand-typed site field.
 */
object NormalRulesSearch {

    fun candidates(
        knownHosts: Collection<String>,
        alreadyAdded: Collection<String>,
        query: String,
    ): List<String> {
        val added = alreadyAdded.map { HostFamily.bare(it) }.toSet()
        val q = query.trim().lowercase()
        return knownHosts
            .map { HostFamily.bare(it) }
            .filter { it.isNotBlank() && it !in added }
            .distinct()
            .filter { q.isEmpty() || q in it.lowercase() }
            .sorted()
    }
}
