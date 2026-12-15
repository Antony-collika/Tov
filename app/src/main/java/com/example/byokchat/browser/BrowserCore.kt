package com.example.byokchat.browser

import android.content.Context
import java.net.URLEncoder

/** Three mutually exclusive tab modes (Duy, 12/12/2026). AI has no incognito. */
enum class TabMode { USER, INCOGNITO, AI_COLLAB }

/**
 * How an agent run ended (Duy, 12/12/2026): ONE run-end event from
 * the runner closes the browser task, whatever the path — normal
 * finish, user stop, round/token cap, timeout, or error. web_done
 * is an optional report, never the only way a task closes.
 */
enum class AgentRunEnd { NORMAL, USER_STOP, CAP, TIMEOUT, ERROR }

/** Pure run-end policy, unit-tested without Android. */
object AgentRunEndPolicy {
    /** Media follows intent: only a user stop silences it. Caps,
     *  timeouts and errors are not a request for silence, so media
     *  keeps playing exactly as after a normal finish. */
    fun stopsMedia(kind: AgentRunEnd): Boolean = kind == AgentRunEnd.USER_STOP

    /** Ownership after any run end is Paused (idle), unless the
     *  user had taken over — their hands stay on the wheel. */
    fun keepsUserDriving(currentIsUserDriving: Boolean): Boolean = currentIsUserDriving
}

/**
 * Whether media with sound needs a real finger tap before it may play
 * (C1, Duy 12/12/2026). An AI-collab tab drops the requirement: the
 * agent's click is a command sent into the page, not a real touch, so
 * with the requirement on a video the agent starts can never play.
 * User-only and incognito tabs keep the normal browser rule, so a
 * page the user opens by hand cannot start sound by itself.
 */
fun mediaPlaybackRequiresUserGesture(
    mode: TabMode,
    videoAutoplay: Boolean = false,
): Boolean = !videoAutoplay && mode != TabMode.AI_COLLAB

/** A rectangle in CSS pixels, as getBoundingClientRect reports it. */
data class CssRect(val x: Double, val y: Double, val width: Double, val height: Double)

/**
 * CSS pixels to view (device) pixels: one CSS pixel occupies
 * devicePixelRatio device pixels, and pinch zoom (visualViewport
 * scale) multiplies that again. Used to mask sensitive fields on a
 * screenshot (C2) and to place a real tap (C4).
 */
fun cssToViewPx(css: Double, devicePixelRatio: Double, visualScale: Double): Double {
    val dpr = if (devicePixelRatio > 0) devicePixelRatio else 1.0
    val scale = if (visualScale > 0) visualScale else 1.0
    return css * dpr * scale
}

/**
 * C4: a point on the viewport in relative coordinates — 0..1000
 * across the width and height, the same scale a screenshot image
 * uses, so a position read off the (shrunk) image points at the
 * same place on any screen size.
 */
fun isValidRelativePoint(x: Int, y: Int): Boolean = x in 0..1000 && y in 0..1000

/**
 * C4: relative point (0..1000) to view pixels along one axis.
 * A screenshot is the WebView bitmap itself, so the point is the
 * same fraction of the view size. Layout-viewport CSS size must
 * not enter this conversion: when an oversized ad widens the
 * document (layout 480 CSS px in a 392 CSS px screen, visual scale
 * 0.818), multiplying by innerWidth lands the tap a fraction of
 * the layout box instead of the fraction of the image the AI saw.
 */
fun relativePointToViewPx(relative: Int, viewSizePx: Double): Double =
    relative / 1000.0 * viewSizePx.coerceAtLeast(0.0)

/**
 * Relative point to the CSS coordinate elementFromPoint expects:
 * the visual viewport's own offset and size, not innerWidth/scale.
 * In the overflow case visualViewport.width is the 480 CSS px box
 * shown scaled into the screenshot, so its centre is 240 CSS px.
 */
fun relativePointToVisualCss(
    relative: Int,
    visualOffsetCss: Double,
    visualSizeCss: Double,
): Double = visualOffsetCss + relative / 1000.0 * visualSizeCss.coerceAtLeast(0.0)

/** What a point tap would land on (C4): its label for the sensitive-action checkpoint, and whether it is a locked field. Never a field value. */
data class TapTarget(val label: String, val locked: Boolean)

/**
 * Finger-touch parameters for a coordinate tap (15/12/2026).
 * Researched human ranges: a deliberate tap holds about
 * 90-160ms, drifts only a few CSS pixels, presses at roughly
 * half the normalised pressure range, and contacts the glass
 * over an 8-12mm fingertip patch. Pure values so unit tests can
 * pin the ranges without Android MotionEvent stubs.
 */
object FingerTouchSpec {
    const val MIN_HOLD_MS = 90L
    const val MAX_HOLD_MS = 160L
    const val PRESSURE = 0.5f
    const val CONTACT_MAJOR_MM = 10f
    const val CONTACT_MINOR_MM = 8f
    const val MAX_DRIFT_CSS_PX = 3f
    const val TOOL_TYPE = "finger"
    const val SOURCE = "touchscreen"
    val ACTIONS = listOf("ACTION_DOWN", "ACTION_MOVE", "ACTION_UP")

    /** Deterministic slight variation inside the human hold range. */
    fun holdMs(x: Int, y: Int): Long =
        MIN_HOLD_MS + ((x * 31 + y * 17) % (MAX_HOLD_MS - MIN_HOLD_MS + 1))

    /** Drift stays inside 2-4 CSS px and never reaches scroll slop. */
    fun driftCssPx(x: Int, y: Int): Pair<Float, Float> {
        val dx = 2f + ((x + y) % 2)
        val dy = 2f + ((x * 3 + y) % 2)
        return dx.coerceAtMost(MAX_DRIFT_CSS_PX) to dy.coerceAtMost(MAX_DRIFT_CSS_PX)
    }

    /** Millimetres to device pixels at the display's physical density. */
    fun contactPx(mm: Float, densityDpi: Int): Float {
        val dpi = if (densityDpi > 0) densityDpi else 160
        return mm / 25.4f * dpi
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

data class BrowserSettings(
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val restoreTabs: Boolean = true,
    val homePage: String = "",
    val textZoom: Int = 100,
    val desktopDefault: Boolean = false,
    val thirdPartyCookies: Boolean = false,
    val blockPopups: Boolean = true,
    /** Keep web media playing with the screen off / while multitasking. */
    val backgroundPlayback: Boolean = true,
    /** Remove ads from YouTube videos so playback is not interrupted. */
    val youtubeAdBlock: Boolean = true,
    /** Block known ad/tracker hosts on every site (network filter). */
    val adBlock: Boolean = true,
    /** Hide cookie / pop-up notices by rule list (Brave-style, never clicks). */
    val hideNotices: Boolean = true,
    /** Record touch behaviour (user vs agent) for comparison; metadata only, no page content. */
    val browserLog: Boolean = false,
    /** Let video with sound autoplay without a tap (normal tabs). */
    val videoAutoplay: Boolean = false,
)

data class PersistedTab(
    val id: String,
    val url: String,
    val title: String,
    val mode: TabMode,
    val order: Int,
    val lastUsedAt: Long,
    val desktopSite: Boolean = false,
    val isActive: Boolean = false,
    /** Chat that owns this AI-collab tab; null for user tabs / unclaimed AI tabs. */
    val ownerConversationId: String? = null,
)

data class HistoryEntry(val url: String, val title: String, val visitedAt: Long)
data class BookmarkEntry(val url: String, val title: String, val createdAt: Long)

enum class DownloadStatus { RUNNING, DONE, FAILED }

data class DownloadEntry(
    val id: String,
    val url: String,
    val fileName: String,
    val status: DownloadStatus,
    /** content:// uri or absolute file path once writing started. */
    val path: String,
    val createdAt: Long,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val mimeType: String = "",
    /** Real failure cause when status is FAILED; empty otherwise. */
    val error: String = "",
)

enum class SitePermissionKind { CAMERA, MICROPHONE, LOCATION, NOTIFICATIONS }

data class SitePermissionEntry(
    val host: String,
    val kind: SitePermissionKind,
    val allowed: Boolean,
    /** "normal" or "incognito" — permissions never cross profiles. */
    val profile: String,
)

/**
 * The full official IANA delegated-TLD list, bundled as
 * assets/tlds.txt and regenerated by tools/update_tlds.py — never a
 * hand-picked short list (Duy, 13/12/2026): with 1,400+ real TLDs a
 * short list would send real sites to search. Until loaded (unit
 * tests), [isTld] is false and only localhost/IP/explicit schemes
 * count as addresses; the app loads it at session start.
 */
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

    /** Pure for unit tests: header comments and blanks skipped. */
    fun parse(lines: Sequence<String>): Set<String> =
        lines.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()

    /** Test hook: install a parsed set without Android assets. */
    fun installForTest(set: Set<String>) { tlds = set }

    fun isTld(label: String): Boolean = label.lowercase() in tlds
    val size: Int get() = tlds.size
}

/**
 * Address-bar input resolution: a likely address becomes a URL, anything
 * else becomes a search with the user's chosen engine. Never glues
 * https:// onto a sentence. "Likely" means the last label is a real
 * delegated TLD from [TldList] — node.js / next.js / file.txt are
 * searches, google.com / example.photography are addresses. An
 * explicit http(s):// address is always honoured as typed.
 */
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

    /** The URL [input] would open if forced as an address, or null when it cannot be one. */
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

    /**
     * Host of [url] by manual authority parsing. java.net.URI returns
     * a null host for legal URLs whose query contains [] (B07), so it
     * cannot be trusted here.
     */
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

/**
 * Allowlist host families: approving a site covers the www + bare pair.
 * Subdomains are only covered when the user explicitly opted that site in.
 */
object HostFamily {
    fun bare(host: String): String = host.lowercase().trimEnd('.').removePrefix("www.")

    fun variants(host: String): Set<String> {
        val b = bare(host)
        return if (b.isBlank()) emptySet() else setOf(b, "www.$b")
    }

    fun matches(host: String, approved: Set<String>, subdomainOptIns: Set<String>): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.isBlank()) return false
        if (h in approved) return true
        if (variants(h).any { it in approved }) return true
        return subdomainOptIns.any { root ->
            val r = bare(root)
            h == r || h.endsWith(".$r")
        }
    }
}

/**
 * Deterministic sensitive-action detection (dumb code, Duy 12/12/2026):
 * clear labels / payment context stop for user approval even in Tool
 * Auto. Uncertain cases are NOT decided here — they fall to the agent's
 * instruction and, later, the advanced controlling agent.
 */
/**
 * Fill classification (Duy, 12/12/2026): typing into a field is not
 * submitting it. Ordinary fields (search included) fill with no
 * approval box on an approved site; locked password/OTP/payment
 * fields stay hard-blocked; personal-data fields fill freely too —
 * the checkpoint is the submit/send action, not the typing. Only a
 * field whose type cannot be recognised asks first.
 */
enum class FillFieldKind { ORDINARY, PERSONAL, LOCKED, UNKNOWN }

object FillFieldClassifier {
    private val ORDINARY_TYPES = setOf(
        "text", "search", "url", "number", "date", "time", "datetime-local",
        "month", "week", "color", "range", "textarea", "select", "checkbox",
        "radio", "hidden",
    )
    private val PERSONAL_TYPES = setOf("email", "tel")
    private val PERSONAL_LABELS = listOf(
        "email", "e-mail", "phone", "mobile", "address", "full name",
        "your name", "first name", "last name", "date of birth",
        "số điện thoại", "địa chỉ", "họ tên", "họ và tên", "ngày sinh",
    )

    fun classify(
        type: String,
        label: String,
        isLocked: Boolean,
        sensitiveKind: String?,
    ): FillFieldKind {
        val t = type.lowercase().trim()
        if (isLocked || sensitiveKind != null || t == "password") return FillFieldKind.LOCKED
        if (t in PERSONAL_TYPES) return FillFieldKind.PERSONAL
        val l = label.lowercase()
        if (PERSONAL_LABELS.any { it in l }) return FillFieldKind.PERSONAL
        if (t in ORDINARY_TYPES) return FillFieldKind.ORDINARY
        return FillFieldKind.UNKNOWN
    }
}

object SensitiveAction {
    private val KEYWORDS = listOf(
        // English
        "pay", "payment", "checkout", "place order", "buy now", "purchase",
        "delete", "remove account", "send", "publish", "post", "transfer",
        "confirm order", "subscribe", "book now", "reserve",
        // Vietnamese
        "thanh toán", "đặt hàng", "mua ngay", "xóa", "xoá", "gửi",
        "đăng bài", "chuyển tiền", "xác nhận đơn", "đăng ký trả phí", "đặt vé",
    )

    fun isSensitive(label: String, contextText: String = "", url: String = ""): Boolean {
        val l = label.lowercase().trim()
        if (l.isNotBlank() && KEYWORDS.any { kw -> containsWord(l, kw) }) return true
        val u = url.lowercase()
        if (listOf("/checkout", "/payment", "/pay/", "/order/confirm").any { it in u }) {
            // On a payment page, a submit-like button is sensitive even
            // when its label says only "Continue".
            if (l in setOf("continue", "tiếp tục", "confirm", "xác nhận", "next", "submit", "")) return true
        }
        val c = contextText.lowercase()
        if (("card number" in c || "số thẻ" in c || "cvv" in c) &&
            l in setOf("continue", "tiếp tục", "confirm", "xác nhận", "submit", "pay", "thanh toán")
        ) return true
        return false
    }

    private fun containsWord(text: String, keyword: String): Boolean {
        if (keyword.contains(' ')) return keyword in text
        return text.split(Regex("[^\\p{L}\\p{N}]+")).any { it == keyword }
    }
}

/**
 * Whitelist as plain text (Duy, 12/12/2026): one domain/address per
 * line, paste to import, copy out to back up or edit elsewhere.
 * A line starting with "*." also allows that site's subdomains.
 * Invalid lines are reported, never silently dropped.
 */
object HostListText {
    data class Parsed(
        /** Bare hosts to approve (www + bare pair applied by the caller). */
        val hosts: List<String>,
        /** Bare hosts whose subdomains are also allowed ("*." lines). */
        val subdomainRoots: List<String>,
        /** Original lines that could not be read as a site. */
        val invalid: List<String>,
    )

    fun parse(text: String): Parsed {
        val hosts = linkedSetOf<String>()
        val roots = linkedSetOf<String>()
        val invalid = mutableListOf<String>()
        for (rawLine in text.lines()) {
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            var subdomains = false
            if (line.startsWith("*.")) {
                subdomains = true
                line = line.removePrefix("*.").trim()
            }
            val host = normalizeLine(line)
            if (host == null) {
                invalid += rawLine.trim()
            } else {
                hosts += HostFamily.bare(host)
                if (subdomains) roots += HostFamily.bare(host)
            }
        }
        return Parsed(hosts.toList(), roots.toList(), invalid)
    }

    /** One line -> normalized host, or null when it is not a site. */
    fun normalizeLine(line: String): String? {
        var s = line.trim().lowercase()
        s = s.removePrefix("https://").removePrefix("http://")
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringBefore('@').ifBlank { return null }
        // Strip a port, but keep the host itself.
        val host = s.substringBefore(':').trimEnd('.')
        if (host.isBlank() || host.any { it.isWhitespace() }) return null
        if (host == "localhost") return host
        if (AddressInput.isLocalHost(host)) return host
        if (!host.contains('.')) return null
        val labels = host.split('.')
        if (labels.any { it.isBlank() || it.startsWith("-") || it.endsWith("-") }) return null
        if (!host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return null
        val tld = labels.last()
        if (tld.length < 2 || !tld.all { it.isLetter() }) return null
        return host
    }

    /** Current allowlist as text: bare hosts sorted, "*." for subdomain opt-ins. */
    fun format(approvedHosts: Set<String>, subdomainOptIns: Set<String>): String {
        val bare = approvedHosts.map { HostFamily.bare(it) }.filter { it.isNotBlank() }.toSortedSet()
        val roots = subdomainOptIns.map { HostFamily.bare(it) }.toSet()
        return bare.joinToString("\n") { host ->
            if (host in roots) "*.$host" else host
        }
    }
}
