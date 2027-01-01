package com.example.byokchat.browser

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
        if (h.contains(':')) return true
        val parts = h.split('.')
        return parts.size == 4 &&
            parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
    }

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

    fun staysHttpInStrict(
        url: String,
        mode: PrivacyMode,
        whitelist: Set<String>,
    ): Boolean =
        isHttp(url) &&
            effectiveStrict(mode, AddressInput.hostOf(url), whitelist)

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

    fun gpcScript(whitelist: Set<String>): String {
        val hosts = whitelist.map { HostFamily.bare(it) }
            .filter { it.isNotBlank() }.sorted()
            .joinToString(",") { "'${it.replace("'", "")}'" }
        return JsAssets.fill(
            "js/gpc.js",
            "hosts" to (hosts).toString(),
        ).trimIndent()
    }
}

enum class GrantKind(val key: String) {
    POPUP("popup"),
}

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

    fun isExpired(grantedAt: Long, now: Long): Boolean =
        now >= expiresAt(grantedAt)

    fun isExpiringSoon(grantedAt: Long, now: Long): Boolean =
        !isExpired(grantedAt, now) && expiresAt(grantedAt) - now <= EXPIRING_SOON_MS

    fun effectiveGrantedAt(storedGrantedAt: Long?, migrationAt: Long): Long =
        storedGrantedAt?.takeIf { it > 0 } ?: migrationAt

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

object IncognitoPermissionPolicy {

    fun offerAlwaysAllow(incognito: Boolean): Boolean = !incognito

    fun shouldRemember(incognito: Boolean, remember: Boolean): Boolean =
        remember && !incognito

    fun rememberedDecision(incognito: Boolean, stored: Boolean?): Boolean? =
        if (incognito) null else stored
}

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

    fun extensionOf(nameOrUrl: String): String {
        val path = nameOrUrl.substringBefore('?').substringBefore('#')
            .substringAfterLast('/')
        val dot = path.lastIndexOf('.')
        if (dot < 0 || dot == path.length - 1) return ""
        return path.substring(dot + 1).lowercase()
            .filter { it.isLetterOrDigit() }
    }
}

object SafeBrowsingText {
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

    fun jsFunction(functionName: String): String =
        JsAssets.fill(
            "js/sensitive-field-classifier.js",
            "functionName" to (functionName).toString(),
            "nonEditableTypes" to (jsArray(NON_EDITABLE_TYPES)).toString(),
            "otpInputmodeNameParts" to (jsArray(OTP_INPUTMODE_NAME_PARTS)).toString(),
            "otpPhrases" to (jsArray(OTP_PHRASES)).toString(),
            "paymentPhrases" to (jsArray(PAYMENT_PHRASES)).toString(),
            "paymentTokens" to (jsArray(PAYMENT_TOKENS)).toString(),
            "identityPhrases" to (jsArray(IDENTITY_PHRASES)).toString(),
            "identityTokens" to (jsArray(IDENTITY_TOKENS)).toString(),
        ).trimIndent()
}

object SensitiveUrlQuery {

    private val SENSITIVE_TOKENS = setOf(
        "password", "passwd", "pwd", "otp", "pin", "token",
        "secret", "auth", "session", "cvv", "cvc", "card",
        "payment", "passport", "cccd", "cmnd", "ssn",
    )
    private val SENSITIVE_JOINED = setOf(
        "password", "passwd", "matkhau", "code", "authcode",
        "otpcode", "onetimecode", "verificationcode",
        "securitycode", "accesstoken", "authtoken",
        "refreshtoken", "idtoken", "apikey", "privatekey",
        "sessionid", "sessionkey", "cardnumber", "ccnumber",
        "creditcard", "debitcard", "nationalid",
        "identitynumber", "passportnumber",
    )

    private fun decode(text: String): String = try {
        java.net.URLDecoder.decode(text, "UTF-8")
    } catch (e: Exception) {
        text
    }

    fun isSensitiveName(name: String): Boolean {
        val decoded = decode(name)
        val tokens = SensitiveFieldClassifier.fold(
            decoded.replace(
                Regex("([a-z0-9])([A-Z])"), "$1 $2",
            ),
        ).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return false
        val joined = tokens.joinToString("")
        return joined in SENSITIVE_JOINED ||
            tokens.any { it in SENSITIVE_TOKENS }
    }

    private fun paramsOf(part: String): List<String> =
        part.split('&', ';').filter { it.isNotEmpty() }

    private fun paramName(param: String): String =
        decode(param.substringBefore('='))

    private fun queryAndFragment(url: String): Pair<String, String> {
        val hash = url.indexOf('#')
        val beforeHash = if (hash >= 0) url.substring(0, hash) else url
        val fragment = if (hash >= 0) url.substring(hash + 1) else ""
        val q = beforeHash.indexOf('?')
        val query = if (q >= 0) beforeHash.substring(q + 1) else ""
        return query to fragment
    }

    private fun userInfo(url: String): String? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return null
        val authorityStart = schemeEnd + 3
        val authorityEnd = url.indexOfAny(
            charArrayOf('/', '?', '#'), authorityStart,
        ).let { if (it < 0) url.length else it }
        val authority = url.substring(authorityStart, authorityEnd)
        val at = authority.lastIndexOf('@')
        return if (at > 0) authority.substring(0, at) else null
    }

    fun sensitiveNames(url: String): List<String> {
        val (query, fragment) = queryAndFragment(url)
        val names = mutableListOf<String>()
        if (userInfo(url)?.contains(':') == true) {
            names += "password"
        }
        for (param in paramsOf(query)) {
            val name = paramName(param)
            if (isSensitiveName(name)) names += name
        }
        if (fragment.contains('=')) {
            for (param in paramsOf(fragment)) {
                val name = paramName(param)
                if (isSensitiveName(name)) names += name
            }
        }
        return names.distinct()
    }

    private fun maskParams(part: String): String =
        paramsOf(part).joinToString("&") { param ->
            val name = param.substringBefore('=')
            if (isSensitiveName(name) && param.contains('=')) {
                "$name=•••"
            } else {
                param
            }
        }

    fun maskedUrl(url: String): String {
        var result = url
        val info = userInfo(result)
        if (info != null && info.contains(':')) {
            val user = info.substringBefore(':')
            result = result.replaceFirst("$info@", "$user:•••@")
        }
        val hash = result.indexOf('#')
        val beforeHash = if (hash >= 0) {
            result.substring(0, hash)
        } else {
            result
        }
        val fragment = if (hash >= 0) {
            result.substring(hash + 1)
        } else {
            null
        }
        val q = beforeHash.indexOf('?')
        val maskedBefore = if (q >= 0) {
            beforeHash.substring(0, q + 1) +
                maskParams(beforeHash.substring(q + 1))
        } else {
            beforeHash
        }
        return if (fragment == null) {
            maskedBefore
        } else if (fragment.contains('=')) {
            maskedBefore + "#" + maskParams(fragment)
        } else {
            maskedBefore + "#" + fragment
        }
    }
}

data class AutofillFieldInfo(
    val selector: String,
    val type: String = "",
    val autocomplete: String = "",
    val label: String = "",
    val hidden: Boolean = false,
    val formKey: String = "",
    val order: Int = 0,
)

object AutofillPolicy {

    sealed interface Decision {
        data class Fill(
            val usernameSelector: String?,
            val passwordSelector: String,
        ) : Decision

        data class Ask(val reason: String) : Decision

        data object NoForm : Decision
    }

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

enum class ClearCategory(val label: String) {
    COOKIES("Cookies"),
    SITE_DATA("Site data"),
    CACHED_FILES("Cached files"),
    HISTORY("History"),
}

data class SiteDataSite(
    val host: String,
    val visits: Int = 0,
    val cookiesBytes: Long = 0L,
    val siteDataBytes: Long = 0L,
    val historyBytes: Long = 0L,
    val isCurrentSite: Boolean = false,
) {
    val totalBytes: Long get() = cookiesBytes + siteDataBytes + historyBytes

    fun bytesFor(category: ClearCategory): Long = when (category) {
        ClearCategory.COOKIES -> cookiesBytes
        ClearCategory.SITE_DATA -> siteDataBytes
        ClearCategory.CACHED_FILES -> 0L
        ClearCategory.HISTORY -> historyBytes
    }
}

object SiteDataPolicy {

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

    fun search(sites: List<SiteDataSite>, query: String): List<SiteDataSite> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return sites
        return sites.filter { q in it.host.lowercase() }
    }

    fun categoryBytes(
        category: ClearCategory,
        selected: List<SiteDataSite>,
        sharedCacheBytes: Long,
    ): Long = if (category == ClearCategory.CACHED_FILES) {
        sharedCacheBytes
    } else {
        selected.sumOf { it.bytesFor(category) }
    }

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

object StrictSiteToggle {

    fun visible(host: String): Boolean =
        HostFamily.bare(host).isNotBlank()

    fun enabled(mode: PrivacyMode): Boolean =
        mode == PrivacyMode.STRICT

    fun checked(
        mode: PrivacyMode,
        host: String,
        normalRulesHosts: Set<String>,
    ): Boolean {
        if (mode != PrivacyMode.STRICT) return false
        val bare = HostFamily.bare(host)
        return normalRulesHosts.none { HostFamily.bare(it) == bare }
    }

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
