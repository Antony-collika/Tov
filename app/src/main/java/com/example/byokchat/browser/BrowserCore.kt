package com.example.byokchat.browser

import android.content.Context
import java.net.URLEncoder

/** Three mutually exclusive tab modes (Duy, 12/12/2026). AI has no incognito. */
enum class TabMode { USER, INCOGNITO, AI_COLLAB }

/**
 * How an agent run ended (Duy, 12/12/2026): ONE run-end event from
 * the runner closes the browser task, whatever the path — normal
 * finish, user stop, round/token cap, timeout, or error. The
 * model's final report is ordinary streamed text; no tool call
 * is needed to finish.
 */
enum class AgentRunEnd { NORMAL, USER_STOP, CAP, TIMEOUT, ERROR, SUPERSEDED }

/** Pure run-end policy, unit-tested without Android. */
object AgentRunEndPolicy {
    /** Media follows its own intent (Duy, 16/12/2026): stopping
     *  the agent ends the task only, never the music. No run end
     *  silences media — not user stop, cap, timeout, error, or a
     *  superseding brief. Only an explicit media pause/stop from
     *  the user (player tap, notification, media keys) does. */
    fun stopsMedia(kind: AgentRunEnd): Boolean = false

    /** Ownership after any run end is Paused (idle), unless the
     *  user had taken over — their hands stay on the wheel. */
    fun keepsUserDriving(currentIsUserDriving: Boolean): Boolean = currentIsUserDriving
}

/**
 * Whether media may start by itself, and with sound or not
 * (C1, Duy 12/12/2026; Chrome-like muted autoplay, audit 16/12/2026).
 *
 * WebView's mediaPlaybackRequiresUserGesture is all-or-nothing: on,
 * even a muted video cannot start (players spin forever); off, a
 * page can blast sound unasked. Chrome splits it: muted autoplay is
 * always allowed, sound needs a gesture. Tov mirrors that — the
 * WebView flag stays off and [MutedAutoplay] enforces MUTED_ONLY in
 * the page (mute before play until the first real gesture).
 *
 * An AI-collab tab allows sound: the agent's click is a command sent
 * into the page, not a real touch, so a video the agent starts could
 * never play with sound otherwise. The Video autoplay setting
 * allows sound on every tab, as its label says.
 */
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

/**
 * Via-style user-agent choices (audit 16/12/2026). DEFAULT is this
 * device's real Chrome-like mobile UA with the "; wv" WebView marker
 * stripped, so sites stop serving the reduced WebView player.
 * The named choices borrow the device's real Chrome major version
 * where they claim to be Chrome, so the string never goes stale.
 */
enum class UserAgentChoice(val label: String) {
    DEFAULT("Default"),
    ANDROID_PHONE("Android (Phone)"),
    ANDROID_TABLET("Android (Tablet)"),
    WINDOWS_CHROME("Windows (Chrome)"),
    MACOS("macOS"),
    IPHONE("iPhone"),
    IPAD("iPad");

    companion object {
        /** Stored name -> choice; unknown/absent (old settings) = Default. */
        fun fromName(name: String?): UserAgentChoice =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

object UserAgents {

    /** Chrome major version claimed by [defaultUserAgent], else a safe fallback. */
    fun chromeMajorVersion(defaultUserAgent: String?): String {
        val match = defaultUserAgent?.let { Regex("Chrome/(\\d+)").find(it) }
        return match?.groupValues?.get(1) ?: "120"
    }

    /** Remove the "; wv" WebView marker, keep everything else byte-identical. */
    fun stripWebViewMarker(userAgent: String): String =
        userAgent.replace(Regex(";\\s*wv(?=[;)])"), "")

    /**
     * The UA string for [choice] on a tab.
     *
     * Precedence, kept understandable in the UI: the per-tab Desktop
     * site toggle wins while it is on (Windows Chrome UA, whatever
     * the picker says); turning it off returns to the picker choice.
     * The picker is the standing identity, Desktop site is the
     * per-tab override — a picker that silently killed the Desktop
     * toggle would be the confusing direction.
     */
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

/**
 * Site permission asks (camera / microphone / DRM), decided purely
 * so the DRM rule is unit-tested. Resource strings are the values of
 * android.webkit.PermissionRequest.RESOURCE_* constants.
 *
 * Protected-media-id (DRM) is not a device feature the user can
 * judge: Chrome grants it as part of playing the video. Asking
 * "allow device features?" only produced a spinning player when
 * the dialog was missed or timed out (audit 16/12/2026), so a
 * DRM-only ask is granted at once (and remembered per site, so it
 * stays visible/revocable in site permissions). Camera/microphone
 * in the same ask still go through the normal approval dialog.
 */
object PermissionAskPolicy {
    const val RESOURCE_PROTECTED_MEDIA_ID =
        "android.webkit.resource.PROTECTED_MEDIA_ID"

    enum class Decision { GRANT_ALL, GRANT_PROTECTED_ONLY, DENY, ASK }

    /**
     * [remembered] maps each requested resource to the stored
     * per-site answer (null = never asked).
     */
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
            // The user already said no to camera/mic here; DRM for
            // playback is a separate, harmless grant.
            return if (hasProtected) Decision.GRANT_PROTECTED_ONLY else Decision.DENY
        }
        if (others.all { remembered[it] == true }) return Decision.GRANT_ALL
        return Decision.ASK
    }
}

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
/**
 * App-side media gate tap point as a relative 0-1000 point
 * (not a ref-click mechanism — ref clicks are plain clicks).
 * Random inside a circle around the player centre, radius
 * [radiusFraction] of the width (default a quarter: the inner
 * half, far from edges), capped by height — human tap scatter,
 * never the same point twice. Near-centre fallback passes a
 * 5-10% ring. Null when the rect is degenerate or offscreen.
 */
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

/** Live agent-tap indicator event: relative 0-1000 point on a tab. */
data class AgentTapIndicator(val tabId: String, val x: Int, val y: Int, val seq: Long, val atMs: Long)

/** What a point tap would land on (C4): its label for the sensitive-action checkpoint, and whether it is a locked field. Never a field value. */
/**
 * What a coordinate tap would hit. The extra fields are the
 * chunk 3 action-safety context (role/type, form destination
 * host + path, money nearby, same-form field kinds); they carry
 * no field value, ever.
 */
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
)

/**
 * Fresh targeted probe of one ref's element (quick batch,
 * audit item 5): while after-action snapshots are deferred, a
 * ref step still checks the element as it is now — it exists,
 * its current label/type, and whether it has become a locked
 * password / one-time-code / payment field — so approvals and
 * the locked-field block never run on a stale snapshot label.
 * Never carries a field value.
 */
data class RefElementProbe(
    val exists: Boolean,
    val label: String = "",
    val type: String = "",
    val locked: Boolean = false,
    val sensitiveKind: String? = null,
)

/**
 * Finger-touch parameters for a coordinate tap, taken from real
 * Browser logs on two devices (15/12/2026): real taps report
 * pressure 1.0 on both down and up, a small square contact patch
 * of a few device pixels, a hold of a few dozen milliseconds, no
 * drift and no MOVE event. Each tap randomises hold and contact
 * inside those human ranges instead of repeating one fixed
 * pattern. Pure values so unit tests can pin the ranges without
 * Android MotionEvent stubs.
 */
object FingerTouchSpec {
    const val MIN_HOLD_MS = 50L
    const val MAX_HOLD_MS = 110L
    const val PRESSURE = 1.0f
    const val MIN_CONTACT_DP = 6.0
    const val MAX_CONTACT_DP = 12.0
    const val TOOL_TYPE = "finger"
    const val SOURCE = "touchscreen"
    val ACTIONS = listOf("ACTION_DOWN", "ACTION_UP")

    /** One tap's randomised parameters, inside the logged human ranges. */
    data class Sample(val holdMs: Long, val contactPx: Float)

    /** Contact diameter random 6-12dp, converted by density (Duy, 21/12/2026). */
    fun contactPx(random: kotlin.random.Random, density: Double): Float =
        (random.nextDouble(MIN_CONTACT_DP, MAX_CONTACT_DP) *
            density.coerceAtLeast(0.5)).toFloat()
    fun sample(random: kotlin.random.Random, density: Double = 1.0): Sample = Sample(
        holdMs = random.nextLong(MIN_HOLD_MS, MAX_HOLD_MS + 1),
        contactPx = contactPx(random, density),
    )
}

/** A point in page CSS pixels. */
data class CssPoint(val x: Double, val y: Double)

/**
 * Where the human finger tap lands before typing into a text
 * field: a random point in the field's safe middle band
 * (25-75% across, 30-70% down), intersected with the visual
 * viewport. The band keeps the tap off edge icons (search
 * glyph, clear button) and off the field border, and the
 * randomness keeps it from being one fixed centre pattern.
 * Null when no part of the safe band is visible.
 */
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

data class BrowserSettings(
    val searchEngine: SearchEngine = SearchEngine.GOOGLE,
    val restoreTabs: Boolean = true,
    val homePage: String = "",
    val textZoom: Int = 100,
    val desktopDefault: Boolean = false,
    /** Force pages to allow pinch zoom, like Chrome/Firefox. */
    val forceEnableZoom: Boolean = true,
    /** Chrome-like default on: embedded players need their own cookies
     *  or they spin forever (audit 16/12/2026). Stored choices are kept. */
    val thirdPartyCookies: Boolean = true,
    /** Standing user-agent identity; Desktop site overrides per tab. */
    val userAgent: UserAgentChoice = UserAgentChoice.DEFAULT,
    val blockPopups: Boolean = true,
    /**
     * One tap buys one outside action (pop-up, this tab moving
     * to another site family, or an app link); a second one from
     * the same tap is stopped before it loads (tab-under).
     * On by default.
     */
    val blockTabUnderRedirects: Boolean = true,
    /** Keep web media playing with the screen off / while multitasking. */
    val backgroundPlayback: Boolean = true,
    /** Remove ads from YouTube videos so playback is not interrupted. */
    val youtubeAdBlock: Boolean = true,
    /** Block known ad/tracker hosts on every site (network filter). */
    val adBlock: Boolean = true,
    /** Hide cookie / pop-up notices by rule list (Brave-style, never clicks). */
    val hideNotices: Boolean = true,
    /** Let video with sound autoplay without a tap (normal tabs). */
    val videoAutoplay: Boolean = false,
    /**
     * How far every script may live (intent, ad-hoc, motion):
     * current page by default, or the whole current tab. The app
     * enforces it; script code carries no scope of its own.
     */
    val scriptScope: ScriptScopeLevel = ScriptScopeLevel.CURRENT_PAGE,
    /**
     * Simulated human typing rhythm when the agent fills a
     * field. On by default; off inserts the text at once.
     */
    val typingSimulationEnabled: Boolean = true,
    /** Auto-typing gap speed: x2 halves ordinary gaps between character releases. */
    val autoTypingGapSpeedMultiplier: Double = 1.0,
    /** Auto-typing hesitation speed: x2 halves hesitation pauses only. */
    val autoTypingHesitationSpeedMultiplier: Double = 1.0,
    /**
     * Verification screenshot after a motion tool whose previous
     * result sent an image (screenshot, zoom, or the verification
     * image of the motion before it). On by default for the trial;
     * the image rides in the motion result so the model does not
     * spend another tool round asking for one.
     */
    val autoScreenshotAfterMotionEnabled: Boolean = true,
    /** Wait before each page-quiet check, in seconds (0.5 steps). */
    val autoScreenshotCheckIntervalSeconds: Double = 2.0,
    /** How many interval waits + quiet checks before the final wait. */
    val autoScreenshotRechecks: Int = 1,
    /**
     * Quick batch action (audit item 5): web_batch steps run back
     * to back and the page settles / is checked once after the
     * last action, instead of after every step. Off by default —
     * a mid-batch page change can move later targets, so the
     * user opts in knowing that trade-off. Approvals and cheap
     * per-step checks (element exists, filled value) still run.
     */
    val quickBatchActionEnabled: Boolean = false,
    /**
     * Privacy mode: Normal by default. Strict (per-site whitelist
     * sites excepted) blocks third-party cookies and mixed
     * content, upgrades HTTP to HTTPS where possible, sends the
     * Global Privacy Control signal, and strips tracking
     * parameters from navigations.
     */
    val privacyMode: PrivacyMode = PrivacyMode.NORMAL,
    /**
     * AI action checker for gray send/submit/click actions
     * (chunk 3): on by default. Off sends every gray action
     * straight to the user approval box instead. The checker
     * never grants rights either way.
     */
    val actionCheckerEnabled: Boolean = true,
    val offerToSavePasswords: Boolean = true,
    val passwordAutofill: Boolean = true,
)

/** Normalized view of the verification-screenshot settings. */
data class AutoScreenshotAfterMotionConfig(
    val enabled: Boolean,
    val checkIntervalSeconds: Double,
    val rechecks: Int,
) {
    /** Longest wait before capture: interval x rechecks + final wait. */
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
    const val RECHECKS_DEFAULT = 1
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
    /** Chat that owns this AI-collab tab; null for user tabs / unclaimed AI tabs. */
    val ownerConversationId: String? = null,
    /**
     * Bounded WebView history state (base64) so back/forward
     * survives process restart. Normal tabs only — incognito
     * state is never persisted, and the store strips it
     * defensively. Form values are never persisted.
     */
    val stateBase64: String? = null,
    /** Page scroll (CSS px) at save time. */
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    /**
     * Tab that opened this one (popup, popup card, long-press
     * new tab), so system Back can close back to it after a
     * restart too. Null for root tabs. Incognito tabs are
     * never persisted, so an incognito opener never reaches
     * disk; a dangling id is dropped on restore.
     */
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
    /** content:// uri or absolute file path once writing started. */
    val path: String,
    val createdAt: Long,
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val mimeType: String = "",
    /** Real failure cause when status is FAILED; empty otherwise. */
    val error: String = "",
    /** Whose download this is; decides the save folder. */
    val owner: DownloadOwner = DownloadOwner.USER,
)

enum class SitePermissionKind { CAMERA, MICROPHONE, LOCATION, NOTIFICATIONS, PROTECTED_MEDIA }

data class SitePermissionEntry(
    val host: String,
    val kind: SitePermissionKind,
    val allowed: Boolean,
    /** "normal" or "incognito" — permissions never cross profiles. */
    val profile: String,
    /**
     * When the user approved this. An allowed decision expires
     * 90 days later and the site is asked again. 0 = saved
     * before expiry existed; counted from the migration time.
     */
    val grantedAt: Long = 0L,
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
/** Download grants: exact host (www/bare pair) or host + subdomains. */
object DownloadApprovalPolicy {
    fun isCovered(host: String, exactHosts: Set<String>, subdomainRoots: Set<String>): Boolean =
        HostFamily.matches(host, exactHosts, subdomainRoots)
}

/** Per-site pop-up exception (Chrome/Firefox site settings):
 *  allowing a site covers its www + bare pair, never subdomains. */
object PopupAllowlist {
    fun matches(host: String, allowedHosts: Set<String>): Boolean =
        HostFamily.matches(host, allowedHosts, emptySet())

    /** One row per site for settings, www/bare collapsed. */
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
    enum class Kind { NONE, SEND_SUBMIT, SENSITIVE }

    private val SENSITIVE_KEYWORDS = listOf(
        // English
        "pay", "payment", "checkout", "place order", "buy now", "purchase",
        "delete", "remove account", "transfer",
        "confirm order", "subscribe", "book now", "reserve",
        // Vietnamese
        "thanh toán", "đặt hàng", "mua ngay", "xóa", "xoá",
        "chuyển tiền", "xác nhận đơn", "đăng ký trả phí", "đặt vé",
    )

    private val SEND_SUBMIT_KEYWORDS = listOf(
        "send", "submit", "publish", "post", "gửi", "đăng bài",
    )

    /**
     * Send/submit may be always-allowed per site; truly sensitive
     * actions (pay, delete, transfer, checkout, ...) still ask every
     * time, even when the label also says send/submit.
     */
    fun classify(label: String, contextText: String = "", url: String = ""): Kind {
        if (isSensitive(label, contextText, url)) return Kind.SENSITIVE
        val l = label.lowercase().trim()
        if (l.isNotBlank() && SEND_SUBMIT_KEYWORDS.any { kw -> containsWord(l, kw) }) {
            return Kind.SEND_SUBMIT
        }
        return Kind.NONE
    }

    fun isSensitive(label: String, contextText: String = "", url: String = ""): Boolean {
        val l = label.lowercase().trim()
        if (l.isNotBlank() && SENSITIVE_KEYWORDS.any { kw -> containsWord(l, kw) }) return true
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
