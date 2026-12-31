package com.example.byokchat.browser

import android.content.Context
import java.net.URLEncoder

enum class TabMode { USER, INCOGNITO, AI_COLLAB }

enum class AgentRunEnd { NORMAL, USER_STOP, CAP, TIMEOUT, ERROR, SUPERSEDED }

enum class MediaAutoplayPolicy { SOUND_ALLOWED, MUTED_ONLY }

fun mediaAutoplayPolicy(
    mode: TabMode,
    videoAutoplay: Boolean = false,
): MediaAutoplayPolicy =
    if (videoAutoplay || mode == TabMode.AI_COLLAB) {
        MediaAutoplayPolicy.SOUND_ALLOWED
    } else {
        MediaAutoplayPolicy.MUTED_ONLY
    }

enum class UserAgentChoice(val label: String) {
    DEFAULT("Default"),
    ANDROID_PHONE("Android (Phone)"),
    ANDROID_TABLET("Android (Tablet)"),
    WINDOWS_CHROME("Windows (Chrome)"),
    MACOS("macOS"),
    IPHONE("iPhone"),
    IPAD("iPad");

    companion object {
        fun fromName(name: String?): UserAgentChoice =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

object UserAgents {

    fun chromeMajorVersion(defaultUserAgent: String?): String {
        val match = defaultUserAgent?.let { Regex("Chrome/(\\d+)").find(it) }
        return match?.groupValues?.get(1) ?: "120"
    }

    fun stripWebViewMarker(userAgent: String): String =
        userAgent.replace(Regex(";\\s*wv(?=[;)])"), "")

    fun resolve(
        choice: UserAgentChoice,
        desktopSite: Boolean,
        defaultUserAgent: String?,
    ): String {
        val chrome = chromeMajorVersion(defaultUserAgent)
        if (desktopSite) return windowsChrome(chrome)
        return when (choice) {
            UserAgentChoice.DEFAULT ->
                defaultUserAgent?.let { stripWebViewMarker(it) }
                    ?.takeIf { it.isNotBlank() }
                    ?: androidPhone(chrome)
            UserAgentChoice.ANDROID_PHONE -> androidPhone(chrome)
            UserAgentChoice.ANDROID_TABLET ->
                "Mozilla/5.0 (Linux; Android 14; SM-X710) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/$chrome.0.0.0 Safari/537.36"
            UserAgentChoice.WINDOWS_CHROME -> windowsChrome(chrome)
            UserAgentChoice.MACOS ->
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/$chrome.0.0.0 Safari/537.36"
            UserAgentChoice.IPHONE ->
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 " +
                    "Mobile/15E148 Safari/604.1"
            UserAgentChoice.IPAD ->
                "Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) " +
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 " +
                    "Mobile/15E148 Safari/604.1"
        }
    }

    private fun androidPhone(chrome: String): String =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$chrome.0.0.0 Mobile Safari/537.36"

    private fun windowsChrome(chrome: String): String =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$chrome.0.0.0 Safari/537.36"
}

object PermissionAskPolicy {
    const val RESOURCE_PROTECTED_MEDIA_ID =
        "android.webkit.resource.PROTECTED_MEDIA_ID"

    enum class Decision { GRANT_ALL, GRANT_PROTECTED_ONLY, DENY, ASK }

    fun decide(
        resources: List<String>,
        remembered: Map<String, Boolean?>,
    ): Decision {
        val others = resources.filter { it != RESOURCE_PROTECTED_MEDIA_ID }
        val hasProtected = resources.size != others.size
        if (others.isEmpty()) {
            return if (remembered[RESOURCE_PROTECTED_MEDIA_ID] == false) {
                Decision.DENY
            } else {
                Decision.GRANT_ALL
            }
        }
        if (others.any { remembered[it] == false }) {
            return if (hasProtected) Decision.GRANT_PROTECTED_ONLY else Decision.DENY
        }
        if (others.all { remembered[it] == true }) return Decision.GRANT_ALL
        return Decision.ASK
    }
}

data class CssRect(val x: Double, val y: Double, val width: Double, val height: Double)

fun cssToViewPx(css: Double, devicePixelRatio: Double, visualScale: Double): Double {
    val dpr = if (devicePixelRatio > 0) devicePixelRatio else 1.0
    val scale = if (visualScale > 0) visualScale else 1.0
    return css * dpr * scale
}

fun isValidRelativePoint(x: Int, y: Int): Boolean = x in 0..1000 && y in 0..1000

fun relativePointToViewPx(relative: Int, viewSizePx: Double): Double =
    relative / 1000.0 * viewSizePx.coerceAtLeast(0.0)

fun mediaTapRelativePoint(
    rect: CssRect,
    visualOffsetX: Double,
    visualOffsetY: Double,
    visualWidth: Double,
    visualHeight: Double,
    random: kotlin.random.Random = kotlin.random.Random,
    radiusFraction: ClosedFloatingPointRange<Double> = 0.0..0.25,
): Pair<Int, Int>? {
    if (rect.width <= 0 || rect.height <= 0) return null
    if (visualWidth <= 0 || visualHeight <= 0) return null
    val maxRadius = minOf(rect.width, rect.height) / 2 * 0.9
    val radius = (radiusFraction.start +
        random.nextDouble() * (radiusFraction.endInclusive - radiusFraction.start)) *
        rect.width
    val capped = minOf(radius, maxRadius)
    val angle = random.nextDouble() * 2 * Math.PI
    val cx = rect.x + rect.width / 2 + capped * kotlin.math.cos(angle)
    val cy = rect.y + rect.height / 2 + capped * kotlin.math.sin(angle)
    val rx = (cx - visualOffsetX) / visualWidth * 1000
    val ry = (cy - visualOffsetY) / visualHeight * 1000
    if (rx < 0 || rx > 1000 || ry < 0 || ry > 1000) return null
    return rx.toInt().coerceIn(0, 1000) to ry.toInt().coerceIn(0, 1000)
}

fun relativePointToVisualCss(
    relative: Int,
    visualOffsetCss: Double,
    visualSizeCss: Double,
): Double = visualOffsetCss + relative / 1000.0 * visualSizeCss.coerceAtLeast(0.0)

data class AgentTapIndicator(val tabId: String, val x: Int, val y: Int, val seq: Long, val atMs: Long)

data class TapTarget(
    val label: String,
    val locked: Boolean,
    val role: String = "",
    val type: String = "",
    val autocomplete: String = "",
    val formAction: String = "",
    val nearbyAmount: String = "",
    val sameFormFieldKinds: Set<String> = emptySet(),
    val inForm: Boolean = false,
    val identity: FieldIdentity = FieldIdentity(),
)

data class RefElementProbe(
    val exists: Boolean,
    val label: String = "",
    val type: String = "",
    val locked: Boolean = false,
    val sensitiveKind: String? = null,
    val identity: FieldIdentity = FieldIdentity(),
)

object FingerTouchSpec {
    const val MIN_HOLD_MS = 50L
    const val MAX_HOLD_MS = 110L
    const val PRESSURE = 1.0f
    const val MIN_CONTACT_DP = 6.0
    const val MAX_CONTACT_DP = 12.0
    const val TOOL_TYPE = "finger"
    const val SOURCE = "touchscreen"
    val ACTIONS = listOf("ACTION_DOWN", "ACTION_UP")

    data class Sample(val holdMs: Long, val contactPx: Float)

    fun contactPx(random: kotlin.random.Random, density: Double): Float =
        (random.nextDouble(MIN_CONTACT_DP, MAX_CONTACT_DP) *
            density.coerceAtLeast(0.5)).toFloat()
    fun sample(random: kotlin.random.Random, density: Double = 1.0): Sample = Sample(
        holdMs = random.nextLong(MIN_HOLD_MS, MAX_HOLD_MS + 1),
        contactPx = contactPx(random, density),
    )
}

data class CssPoint(val x: Double, val y: Double)

object TextFieldTapSpec {
    const val MIN_X_FRACTION = 0.25
    const val MAX_X_FRACTION = 0.75
    const val MIN_Y_FRACTION = 0.30
    const val MAX_Y_FRACTION = 0.70

    fun randomSafePoint(
        rect: CssRect,
        visualOffsetX: Double,
        visualOffsetY: Double,
        visualWidth: Double,
        visualHeight: Double,
        random: kotlin.random.Random = kotlin.random.Random,
    ): CssPoint? {
        if (rect.width <= 0 || rect.height <= 0) return null
        if (visualWidth <= 0 || visualHeight <= 0) return null
        val left = maxOf(rect.x + rect.width * MIN_X_FRACTION, visualOffsetX)
        val right = minOf(
            rect.x + rect.width * MAX_X_FRACTION,
            visualOffsetX + visualWidth,
        )
        val top = maxOf(rect.y + rect.height * MIN_Y_FRACTION, visualOffsetY)
        val bottom = minOf(
            rect.y + rect.height * MAX_Y_FRACTION,
            visualOffsetY + visualHeight,
        )
        if (right <= left || bottom <= top) return null
        return CssPoint(
            x = left + random.nextDouble() * (right - left),
            y = top + random.nextDouble() * (bottom - top),
        )
    }
}

enum class SearchEngine(val label: String) {
    GOOGLE("Google"),
    DUCKDUCKGO("DuckDuckGo");

    fun searchUrl(query: String): String {
        val q = URLEncoder.encode(query, "UTF-8")
        return when (this) {
            GOOGLE -> "https://www.google.com/search?q=$q"
            DUCKDUCKGO -> "https://duckduckgo.com/?q=$q"
        }
    }
}

object ThirdPartyCookieSetting {
    fun blockFromStored(
        storedBlock: Boolean?,
        storedAllow: Boolean?,
    ): Boolean = storedBlock ?: storedAllow?.not() ?: false
}

data class BrowserSettings(
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val restoreTabs: Boolean = true,
    val homePage: String = "",
    val textZoom: Int = 100,
    val desktopDefault: Boolean = false,
    val forceEnableZoom: Boolean = true,
    val blockThirdPartyCookies: Boolean = false,
    val userAgent: UserAgentChoice = UserAgentChoice.DEFAULT,
    val blockPopups: Boolean = true,
    val blockTabUnderRedirects: Boolean = true,
    val backgroundPlayback: Boolean = true,
    val youtubeAdBlock: Boolean = true,
    val adBlock: Boolean = true,
    val hideNotices: Boolean = true,
    val videoAutoplay: Boolean = false,
    val scriptScope: ScriptScopeLevel = ScriptScopeLevel.CURRENT_PAGE,
    val typingSimulationEnabled: Boolean = true,
    val autoTypingGapSpeedMultiplier: Double = 1.0,
    val autoTypingHesitationSpeedMultiplier: Double = 1.0,
    val autoScreenshotAfterMotionEnabled: Boolean = true,
    val autoScreenshotCheckIntervalSeconds: Double = 2.0,
    val autoScreenshotRechecks: Int = 1,
    val quickBatchActionEnabled: Boolean = false,
    val privacyMode: PrivacyMode = PrivacyMode.NORMAL,
    val sitePermissionDurationDays: Int = SitePermissionProfiles.DEFAULT_DURATION_DAYS,
    val agentWebOnboardingDone: Boolean = false,
    val offerToSavePasswords: Boolean = true,
    val passwordAutofill: Boolean = true,
    val diagnosticOverflowGuard: Boolean = true,
    val diagnosticOverflowLayoutFix: Boolean = true,
    val diagnosticOverflowWatchers: Boolean = true,
    val diagnosticAutoRunScripts: Boolean = true,
    val diagnosticPageScriptsAndBridges: Boolean = true,
    val diagnosticPasswordScriptBridge: Boolean = true,
    val diagnosticMediaPlaybackTracking: Boolean = true,
    val diagnosticMediaAutoplayControl: Boolean = true,
    val diagnosticDownloadBridge: Boolean = true,
    val diagnosticCosmeticScriptBridge: Boolean = true,
    val diagnosticPrivacyScript: Boolean = true,
    val diagnosticAutoRunReportBridge: Boolean = true,
    val diagnosticCleanPage: Boolean = false,
)

data class DiagnosticPageSettings(
    val adBlock: Boolean,
    val hideNotices: Boolean,
    val forceEnableZoom: Boolean,
    val youtubeAdBlock: Boolean,
    val overflowLayoutFix: Boolean,
    val overflowWatchers: Boolean,
    val autoRunScripts: Boolean,
    val passwordScriptBridge: Boolean,
    val mediaPlaybackTracking: Boolean,
    val mediaAutoplayControl: Boolean,
    val downloadBridge: Boolean,
    val cosmeticScriptBridge: Boolean,
    val privacyScript: Boolean,
    val autoRunReportBridge: Boolean,
)

object DiagnosticPagePolicy {
    fun effective(settings: BrowserSettings): DiagnosticPageSettings {
        val clean = settings.diagnosticCleanPage
        val overflow = !clean && settings.diagnosticOverflowGuard
        val bridges = !clean && settings.diagnosticPageScriptsAndBridges
        val cosmetic = bridges && settings.diagnosticCosmeticScriptBridge
        return DiagnosticPageSettings(
            adBlock = !clean && settings.adBlock,
            hideNotices = cosmetic &&
                AdBlockingPolicy.effectiveHideNotices(
                    settings.adBlock, settings.hideNotices,
                ),
            forceEnableZoom = !clean && settings.forceEnableZoom,
            youtubeAdBlock = !clean && settings.youtubeAdBlock,
            overflowLayoutFix = overflow &&
                settings.diagnosticOverflowLayoutFix,
            overflowWatchers = overflow &&
                settings.diagnosticOverflowWatchers,
            autoRunScripts = !clean && settings.diagnosticAutoRunScripts,
            passwordScriptBridge = bridges &&
                settings.diagnosticPasswordScriptBridge,
            mediaPlaybackTracking = bridges &&
                settings.diagnosticMediaPlaybackTracking,
            mediaAutoplayControl = bridges &&
                settings.diagnosticMediaAutoplayControl,
            downloadBridge = bridges && settings.diagnosticDownloadBridge,
            cosmeticScriptBridge = cosmetic,
            privacyScript = bridges && settings.diagnosticPrivacyScript,
            autoRunReportBridge = bridges &&
                settings.diagnosticAutoRunReportBridge,
        )
    }
}

data class AutoScreenshotAfterMotionConfig(
    val enabled: Boolean,
    val checkIntervalSeconds: Double,
    val rechecks: Int,
) {
    val timeoutSeconds: Double
        get() = AutoScreenshotAfterMotionPolicy.timeoutSeconds(
            checkIntervalSeconds, rechecks,
        )
}

object AutoScreenshotAfterMotionPolicy {
    const val INTERVAL_MIN_SECONDS = 0.5
    const val INTERVAL_MAX_SECONDS = 5.0
    const val INTERVAL_STEP_SECONDS = 0.5
    const val INTERVAL_DEFAULT_SECONDS = 2.0
    const val RECHECKS_MIN = 0
    const val RECHECKS_MAX = 5
    const val FINAL_AWAIT_SECONDS = 3.0

    fun normalizeIntervalSeconds(value: Double): Double {
        if (!value.isFinite()) return INTERVAL_DEFAULT_SECONDS
        val steps = kotlin.math.round(value / INTERVAL_STEP_SECONDS)
        return (steps * INTERVAL_STEP_SECONDS)
            .coerceIn(INTERVAL_MIN_SECONDS, INTERVAL_MAX_SECONDS)
    }

    fun normalizeRechecks(value: Int): Int =
        value.coerceIn(RECHECKS_MIN, RECHECKS_MAX)

    fun timeoutSeconds(intervalSeconds: Double, rechecks: Int): Double =
        normalizeIntervalSeconds(intervalSeconds) * normalizeRechecks(rechecks) +
            FINAL_AWAIT_SECONDS

    fun config(settings: BrowserSettings): AutoScreenshotAfterMotionConfig =
        AutoScreenshotAfterMotionConfig(
            enabled = settings.autoScreenshotAfterMotionEnabled,
            checkIntervalSeconds = normalizeIntervalSeconds(
                settings.autoScreenshotCheckIntervalSeconds,
            ),
            rechecks = normalizeRechecks(settings.autoScreenshotRechecks),
        )
}

data class PersistedTab(
    val id: String,
    val url: String,
    val title: String,
    val mode: TabMode,
    val order: Int,
    val lastUsedAt: Long,
    val desktopSite: Boolean = false,
    val isActive: Boolean = false,
    val ownerConversationId: String? = null,
    val stateBase64: String? = null,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val openerTabId: String? = null,
)

data class HistoryEntry(val url: String, val title: String, val visitedAt: Long)
data class BookmarkEntry(val url: String, val title: String, val createdAt: Long)

enum class DownloadStatus { RUNNING, DONE, FAILED, CANCELLED }

data class DownloadEntry(
    val id: String,
    val url: String,
    val fileName: String,
    val status: DownloadStatus,
    val path: String,
    val createdAt: Long,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val mimeType: String = "",
    val error: String = "",
    val owner: DownloadOwner = DownloadOwner.USER,
)

enum class SitePermissionKind { CAMERA, MICROPHONE, LOCATION, NOTIFICATIONS, PROTECTED_MEDIA }

data class SitePermissionEntry(
    val host: String,
    val kind: SitePermissionKind,
    val allowed: Boolean,
    val profile: String,
    val grantedAt: Long = 0L,
)

object TldList {
    @Volatile
    private var tlds: Set<String> = emptySet()

    fun load(context: Context) {
        if (tlds.isNotEmpty()) return
        synchronized(this) {
            if (tlds.isNotEmpty()) return
            tlds = runCatching {
                context.applicationContext.assets.open("tlds.txt")
                    .bufferedReader().useLines { parse(it) }
            }.getOrDefault(emptySet())
        }
    }

    fun parse(lines: Sequence<String>): Set<String> =
        lines.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()

    fun installForTest(set: Set<String>) { tlds = set }

    fun isTld(label: String): Boolean = label.lowercase() in tlds
    val size: Int get() = tlds.size
}

object AddressInput {
    fun resolve(raw: String, engine: SearchEngine): String? {
        val input = raw.trim()
        if (input.isEmpty()) return null
        val lower = input.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return if (hostOf(input).isNotBlank()) input else engine.searchUrl(input)
        }
        if (lower.startsWith("about:")) return input
        if (isLikelyAddress(input)) {
            val scheme = if (isLocalHost(input)) "http" else "https"
            return "$scheme://$input"
        }
        return engine.searchUrl(input)
    }

    fun forcedAddressUrl(input: String): String? {
        val s = input.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        val lower = s.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return s.takeIf { hostOf(it).isNotBlank() }
        }
        val hostPart = s.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = hostPart.substringAfter('@').substringBefore(':').trimEnd('.')
        if (host.isBlank() || host.startsWith(".") || host.contains("..")) return null
        if (!host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return null
        if (!host.contains('.') && !isLocalHost(s)) return null
        val scheme = if (isLocalHost(s)) "http" else "https"
        return "$scheme://$s"
    }

    fun isLikelyAddress(input: String): Boolean {
        if (input.any { it.isWhitespace() }) return false
        val hostPart = input.substringBefore('/').substringBefore('?').substringBefore('#')
        if (hostPart.isBlank()) return false
        if (isLocalHost(input)) return true
        val host = hostPart.substringAfter('@').substringBefore(':').trimEnd('.')
        if (!host.contains('.')) return false
        if (host.startsWith(".") || host.contains("..")) return false
        if (!host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return false
        val labels = host.split('.')
        if (labels.any { it.isBlank() || it.startsWith("-") || it.endsWith("-") }) return false
        return TldList.isTld(labels.last())
    }

    fun isLocalHost(input: String): Boolean {
        val host = input.substringBefore('/').substringBefore(':').lowercase()
        if (host == "localhost") return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }

    fun hostOf(url: String): String {
        var s = url.trim()
        val schemeEnd = s.indexOf("://")
        if (schemeEnd >= 0) s = s.substring(schemeEnd + 3)
        val authority = s.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfter('@')
        val host = if (hostPort.startsWith("[")) {
            hostPort.substringBefore(']').removePrefix("[")
        } else {
            hostPort.substringBefore(':')
        }
        val h = host.lowercase().trimEnd('.')
        if (h.isBlank() || h.any { it.isWhitespace() }) return ""
        return h
    }
}

object PopupAllowlist {
    fun matches(host: String, allowedHosts: Set<String>): Boolean =
        HostFamily.matches(host, allowedHosts, emptySet())

    fun displayHosts(allowedHosts: Set<String>): List<String> =
        allowedHosts.map { HostFamily.bare(it) }.filter { it.isNotBlank() }
            .toSortedSet().toList()
}

object HostFamily {
    fun bare(host: String): String =
        host.trim().lowercase().trimEnd('.').removePrefix("www.")

    fun variants(host: String): Set<String> {
        val b = bare(host)
        return if (b.isBlank()) emptySet() else setOf(b, "www.$b")
    }

    fun matches(host: String, approved: Set<String>, subdomainRoots: Set<String>): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.isBlank()) return false
        if (h in approved) return true
        if (variants(h).any { it in approved }) return true
        return subdomainRoots.any { root ->
            val r = bare(root)
            h == r || h.endsWith(".$r")
        }
    }
}
