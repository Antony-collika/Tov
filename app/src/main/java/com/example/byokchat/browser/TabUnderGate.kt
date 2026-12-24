package com.example.byokchat.browser

import java.io.File
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tab-under protection (24/12/2026): one real user gesture buys
 * exactly one "outside" action — a pop-up, this tab moving to a
 * different host family, or an external app / intent link. A
 * second outside action from the same gesture (or inside the
 * short window after the first) is stopped at the navigation
 * gate, before it loads, and the user gets a short notice with
 * an Open action instead of a silently diverted tab.
 *
 * Pure and Android-free: the driver reports attempts, the
 * session owns one gate per source tab and applies the result
 * (notice, external-link queue, pop-up card). The agent has its
 * own ledger: agent touches never spend the user's right and
 * never raise a user ask card; an agent external link is stopped
 * silently and reported to the agent instead.
 *
 * Platform limits, stated plainly: shouldOverrideUrlLoading is
 * not called for POST navigations or server-side HTTP redirects,
 * so those cannot be held before loading and are never blocked
 * here (a form POST to a payment host must not be stopped by
 * mistake). Client-side redirect hops that do pass the gate are
 * recognised by chain continuity and do not spend the right
 * again.
 */

enum class TabUnderActionKind {
    POPUP,
    MAIN_NAVIGATION,
    IFRAME_NAVIGATION,
    EXTERNAL,
    /** Log-only: the pop-up tab's first destination became known. */
    POPUP_DESTINATION,
}

enum class GestureOrigin { USER, AGENT, NONE }

/** Login / payment / form signals read from the target URL. */
enum class FormSignal { NONE, LOGIN, PAYMENT, FORM }

enum class TabUnderDecision { ALLOW, BLOCK, ASK }

/**
 * One outside action a page tried to take from one source tab.
 * [targetUrl] is empty for a pop-up whose destination is not
 * known yet (onCreateWindow runs before the pop-up navigates).
 */
data class TabUnderAttempt(
    val kind: TabUnderActionKind,
    val sourceHost: String,
    val targetUrl: String = "",
    val targetHost: String = "",
    val hasGesture: Boolean = false,
    val isRedirect: Boolean = false,
    val isMainFrame: Boolean = true,
    val method: String = "",
    val origin: GestureOrigin = GestureOrigin.NONE,
    /** When the user's finger last touched the page, if known. */
    val gestureAtMs: Long? = null,
    /** The source site is on the user's always-allow pop-up list. */
    val popupAlwaysAllowed: Boolean = false,
    /** Block pop-ups would already stop this pop-up (no gesture). */
    val popupBlockedBySettings: Boolean = false,
    val nowMs: Long = System.currentTimeMillis(),
) {
    val formSignal: FormSignal get() = TabUnderPolicy.formSignalFor(targetUrl)
}

data class TabUnderResult(
    val decision: TabUnderDecision,
    /** Stable reason code for the log and tests. */
    val reason: String,
    /** This attempt spent the gesture's one outside right. */
    val spentRight: Boolean = false,
    /**
     * The gate is switched off and this attempt would have been
     * blocked with it on. The old behaviour runs; the log still
     * records the would-block decision for a replay.
     */
    val wouldBlock: Boolean = false,
)

object TabUnderPolicy {

    /** Second outside actions inside this window are one gesture. */
    const val WINDOW_MS: Long = 4_000L

    /**
     * A real touch this long after the first action is a new
     * gesture with its own right. A script cannot fake a touch
     * time, so this never reopens the same tap.
     */
    const val NEW_GESTURE_MIN_GAP_MS: Long = 250L

    /** Schemes that never leave the app and are always stopped. */
    val BLOCKED_SCHEMES = setOf("file", "content", "javascript")

    /** Second-level suffixes where the family is three labels. */
    private val SECOND_LEVEL_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk",
        "com.vn", "net.vn", "org.vn", "edu.vn", "gov.vn",
        "com.au", "net.au", "org.au", "edu.au",
        "co.jp", "or.jp", "ne.jp",
        "com.br", "com.cn", "com.tw", "com.hk", "com.sg",
        "co.kr", "co.in", "com.mx", "com.ar", "co.nz",
        "co.za", "com.tr", "com.pl", "com.co", "com.pe",
        "com.ph", "com.my", "com.pk", "com.bd", "com.ng",
        "com.eg", "com.ua", "com.ru", "co.id", "co.th",
        "co.il", "com.sa", "com.ae", "com.qa", "com.kw",
    )

    /**
     * Host family key: the registrable-ish domain. Subdomains of
     * one site share a family (www / login / accounts), while
     * bank.co.uk and evil.co.uk do not. IP addresses, localhost
     * and single labels are their own family.
     */
    fun familyKey(host: String): String {
        val bare = HostFamily.bare(host.trim().trim('[', ']'))
        if (bare.isBlank()) return ""
        if (bare == "localhost" || PrivacyPolicy.isIpLiteral(bare)) {
            return bare
        }
        val labels = bare.split('.').filter { it.isNotBlank() }
        if (labels.size <= 2) return bare
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in SECOND_LEVEL_SUFFIXES) {
            labels.takeLast(3).joinToString(".")
        } else {
            lastTwo
        }
    }

    /** True when both hosts belong to the same site family. */
    fun sameFamily(a: String, b: String): Boolean {
        val fa = familyKey(a)
        val fb = familyKey(b)
        return fa.isNotBlank() && fa == fb
    }

    private val LOGIN_TOKENS = setOf(
        "login", "signin", "signon", "auth", "oauth", "sso",
        "accounts", "account", "openid", "saml",
    )
    private val PAYMENT_TOKENS = setOf(
        "checkout", "payment", "payments", "pay", "billing",
        "3ds", "3dsecure", "securepay", "gateway",
    )
    private val FORM_TOKENS = setOf("form", "submit", "callback", "return")

    /**
     * Login / payment / form signal from the target URL's host
     * and path tokens. Token match only, so an ad path that
     * merely contains the letters does not claim the exception.
     */
    fun formSignalFor(url: String): FormSignal {
        if (url.isBlank()) return FormSignal.NONE
        val host = AddressInput.hostOf(url)
        val path = url.substringBefore('?').substringBefore('#')
            .substringAfter("://", url)
            .substringAfter('/', "")
        val tokens = (host + "/" + path).lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }
            .toSet()
        return when {
            tokens.any { it in PAYMENT_TOKENS } -> FormSignal.PAYMENT
            tokens.any { it in LOGIN_TOKENS } -> FormSignal.LOGIN
            tokens.any { it in FORM_TOKENS } -> FormSignal.FORM
            else -> FormSignal.NONE
        }
    }

    /** Lowercase scheme of [url], or "" when it has none. */
    fun schemeOf(url: String): String {
        val colon = url.indexOf(':')
        if (colon <= 0) return ""
        val scheme = url.substring(0, colon).lowercase()
        return if (scheme.all { it.isLetterOrDigit() || it in "+-." }) {
            scheme
        } else {
            ""
        }
    }

    /**
     * Host an external / intent URL points at: the intent host,
     * else the host of its browser fallback URL, else the plain
     * URL host. Empty for tel: / mailto: style links.
     */
    fun externalHostOf(url: String): String {
        val scheme = schemeOf(url)
        if (scheme == "intent") {
            val authority = url.substringAfter("://", "")
                .substringBefore('/').substringBefore('#')
                .substringAfter('@').substringBefore(':')
            if (authority.isNotBlank()) return authority.lowercase()
            val fallback = Regex("""S\.browser_fallback_url=([^;]+)""")
                .find(url)?.groupValues?.getOrNull(1)
            if (!fallback.isNullOrBlank()) {
                val decoded = runCatching {
                    URLDecoder.decode(fallback, "UTF-8")
                }.getOrDefault(fallback)
                return AddressInput.hostOf(decoded)
            }
            return ""
        }
        if (!url.contains("://")) return ""
        return AddressInput.hostOf(url)
    }
}

/**
 * One source tab's gate. [evaluate] is called synchronously for
 * every attempt in arrival order; state is the spent right of
 * the latest gesture plus redirect-chain continuity.
 */
class TabUnderGate {

    private data class Spent(
        val kind: TabUnderActionKind,
        val atMs: Long,
        val gestureAtMs: Long?,
        val sourceFamily: String,
        var destFamily: String?,
        val formSignal: FormSignal,
    )

    private var spent: Spent? = null

    /** Family this tab last navigated to (redirect-chain head). */
    private var chainFamily: String? = null

    /** The agent's separate ledger: recorded, never blocking. */
    private var agentLastKind: TabUnderActionKind? = null
    private var agentLastAtMs: Long = 0L

    fun reset() {
        spent = null
        chainFamily = null
        agentLastKind = null
        agentLastAtMs = 0L
    }

    /**
     * The pop-up tab's destination became known. A later source
     * navigation to that same family is the duplicate / return
     * leg, not a tab-under diversion; a different family stays
     * blocked. Noted only while the pop-up still holds the right.
     */
    fun notePopupDestination(host: String) {
        val current = spent ?: return
        if (current.kind == TabUnderActionKind.POPUP &&
            current.destFamily == null && host.isNotBlank()
        ) {
            current.destFamily = TabUnderPolicy.familyKey(host)
        }
    }

    /**
     * Decide one attempt. With [enabled] off the old behaviour
     * runs (ALLOW, or the external ask dialog), but state still
     * tracks as if the gate were on, so the log can record an
     * honest would-block for a replay with the switch off.
     */
    fun evaluate(attempt: TabUnderAttempt, enabled: Boolean): TabUnderResult {
        val result = evaluateInternal(attempt)
        if (enabled) return result
        return when (result.decision) {
            TabUnderDecision.BLOCK -> result.copy(
                decision = TabUnderDecision.ALLOW,
                reason = "would-block:" + result.reason,
                wouldBlock = true,
            )
            // The external ask dialog is the old behaviour too.
            else -> result
        }
    }

    private fun evaluateInternal(attempt: TabUnderAttempt): TabUnderResult {
        // The agent's ledger is separate: its pop-ups and
        // navigations keep working exactly as before and never
        // spend the user's right. An agent external link never
        // raises the user's ask card; it is stopped and the
        // session reports it to the agent.
        if (attempt.origin == GestureOrigin.AGENT) {
            agentLastKind = attempt.kind
            agentLastAtMs = attempt.nowMs
            return if (attempt.kind == TabUnderActionKind.EXTERNAL) {
                TabUnderResult(
                    TabUnderDecision.BLOCK, "agent-external",
                )
            } else {
                TabUnderResult(
                    TabUnderDecision.ALLOW, "agent-separate-ledger",
                )
            }
        }

        val scheme = TabUnderPolicy.schemeOf(attempt.targetUrl)
        if (attempt.kind == TabUnderActionKind.EXTERNAL &&
            scheme in TabUnderPolicy.BLOCKED_SCHEMES
        ) {
            return TabUnderResult(TabUnderDecision.BLOCK, "blocked-scheme")
        }

        // Iframe navigations never spend or lose the right: an
        // ad frame moving itself is not this tab being diverted.
        // An iframe external link is still an external attempt.
        if (attempt.kind == TabUnderActionKind.IFRAME_NAVIGATION) {
            return TabUnderResult(TabUnderDecision.ALLOW, "iframe-navigation")
        }

        // A fresh real touch after the first action is a new
        // gesture with its own right.
        val current = spent
        if (current != null && isNewGesture(attempt, current)) {
            spent = null
        } else if (current != null &&
            attempt.nowMs - current.atMs > TabUnderPolicy.WINDOW_MS
        ) {
            spent = null
        }
        val active = spent

        return when (attempt.kind) {
            TabUnderActionKind.POPUP -> evaluatePopup(attempt, active)
            TabUnderActionKind.EXTERNAL -> evaluateExternal(attempt, active)
            TabUnderActionKind.MAIN_NAVIGATION ->
                evaluateMainNavigation(attempt, active)
            else -> TabUnderResult(TabUnderDecision.ALLOW, "not-gated")
        }
    }

    private fun isNewGesture(attempt: TabUnderAttempt, current: Spent): Boolean {
        val gestureAt = attempt.gestureAtMs ?: return false
        if (!attempt.hasGesture) return false
        val spentGestureAt = current.gestureAtMs ?: current.atMs
        return gestureAt > current.atMs + TabUnderPolicy.NEW_GESTURE_MIN_GAP_MS &&
            gestureAt > spentGestureAt + TabUnderPolicy.NEW_GESTURE_MIN_GAP_MS
    }

    private fun spend(attempt: TabUnderAttempt, destHost: String) {
        spent = Spent(
            kind = attempt.kind,
            atMs = attempt.nowMs,
            gestureAtMs = attempt.gestureAtMs,
            sourceFamily = TabUnderPolicy.familyKey(attempt.sourceHost),
            destFamily = destHost.takeIf { it.isNotBlank() }
                ?.let { TabUnderPolicy.familyKey(it) },
            formSignal = attempt.formSignal,
        )
    }

    /**
     * Same login / payment / form flow on both actions of one
     * tap (pay pop-up + waiting page, form pop-up + submit):
     * the exception the survey asked for. Both sides must carry
     * the same signal and the second must come from the tap.
     */
    private fun formException(
        attempt: TabUnderAttempt,
        active: Spent?,
    ): Boolean {
        if (active == null) return false
        val signal = attempt.formSignal
        return signal != FormSignal.NONE &&
            signal == active.formSignal &&
            attempt.hasGesture
    }

    private fun evaluatePopup(
        attempt: TabUnderAttempt,
        active: Spent?,
    ): TabUnderResult {
        // Block pop-ups already stops a gesture-less pop-up;
        // it opens nothing, so it spends nothing. Always allow
        // is checked by the driver before this flag is set.
        if (attempt.popupBlockedBySettings) {
            return TabUnderResult(
                TabUnderDecision.BLOCK, "popup-blocked-no-gesture",
            )
        }
        if (active != null) {
            if (formException(attempt, active)) {
                return TabUnderResult(
                    TabUnderDecision.ALLOW, "form-exception",
                )
            }
            // Always allow waives the pop-up ask only; it never
            // buys a second outside action for one tap.
            return TabUnderResult(
                TabUnderDecision.BLOCK, "second-action-popup",
            )
        }
        spend(attempt, attempt.targetHost)
        return TabUnderResult(
            TabUnderDecision.ALLOW,
            if (attempt.hasGesture) "first-action-popup"
            else "auto-popup-first",
            spentRight = true,
        )
    }

    private fun evaluateExternal(
        attempt: TabUnderAttempt,
        active: Spent?,
    ): TabUnderResult {
        if (active != null) {
            // A second intent from the same tap never replaces
            // the ask box and never opens silently.
            return TabUnderResult(
                TabUnderDecision.BLOCK, "second-action-external",
            )
        }
        if (!attempt.hasGesture) {
            // Auto-running intent (script, iframe, timer): no
            // ask box, nothing opened, no right spent — the
            // tap's real destination may still follow.
            return TabUnderResult(
                TabUnderDecision.BLOCK, "auto-external",
            )
        }
        // Direct tap, first action: the one ask box.
        spend(attempt, attempt.targetHost)
        return TabUnderResult(
            TabUnderDecision.ASK, "first-action-external",
            spentRight = true,
        )
    }

    private fun evaluateMainNavigation(
        attempt: TabUnderAttempt,
        active: Spent?,
    ): TabUnderResult {
        // POST does not pass shouldOverrideUrlLoading on Android;
        // if one ever arrives here it is an active form submit
        // and is never blocked or charged.
        if (attempt.method.equals("POST", ignoreCase = true)) {
            return TabUnderResult(TabUnderDecision.ALLOW, "post-form")
        }
        val sourceFamily = TabUnderPolicy.familyKey(attempt.sourceHost)
        val targetFamily = TabUnderPolicy.familyKey(attempt.targetHost)
        if (targetFamily.isBlank() || sourceFamily == targetFamily) {
            return TabUnderResult(TabUnderDecision.ALLOW, "same-family")
        }

        // Redirect-chain continuity: this tab already arrived at
        // the chain head and is moving on (SSO hops, client
        // redirects). The chain never spends the right again.
        val chain = chainFamily
        if (chain != null && sourceFamily == chain &&
            (attempt.isRedirect || !attempt.hasGesture ||
                active?.kind == TabUnderActionKind.MAIN_NAVIGATION)
        ) {
            chainFamily = targetFamily
            if (active?.kind == TabUnderActionKind.MAIN_NAVIGATION) {
                active.destFamily = targetFamily
            }
            return TabUnderResult(
                TabUnderDecision.ALLOW, "redirect-chain",
            )
        }

        if (active != null) {
            // Source tab moving to the family the pop-up /
            // intent already opened: duplicate or return leg.
            val dest = active.destFamily
            if (dest != null && dest == targetFamily) {
                chainFamily = targetFamily
                return TabUnderResult(
                    TabUnderDecision.ALLOW, "matches-first-destination",
                )
            }
            if (formException(attempt, active)) {
                chainFamily = targetFamily
                return TabUnderResult(
                    TabUnderDecision.ALLOW, "form-exception",
                )
            }
            // The tab-under move itself: held before loading.
            return TabUnderResult(
                TabUnderDecision.BLOCK, "second-action-main-navigation",
            )
        }

        chainFamily = targetFamily
        if (!attempt.hasGesture) {
            // Auto redirect with no tap and no pop-up before it
            // is ordinary browsing (short links, SSO landing).
            return TabUnderResult(
                TabUnderDecision.ALLOW, "auto-navigation",
            )
        }
        spend(attempt, attempt.targetHost)
        return TabUnderResult(
            TabUnderDecision.ALLOW, "first-action-main-navigation",
            spentRight = true,
        )
    }
}

/**
 * External-link ask queue: a second intent never overwrites the
 * box already waiting; identical links are deduped. The head is
 * what the dialog shows; answering it reveals the next.
 */
class ExternalLinkQueue {
    private val queue = ArrayDeque<String>()

    val head: String? get() = queue.firstOrNull()
    val size: Int get() = queue.size

    /** True when [url] was queued (false: blank or duplicate). */
    fun enqueue(url: String): Boolean {
        if (url.isBlank() || url in queue) return false
        queue.addLast(url)
        return true
    }

    /** Answer the head; returns the next waiting link, if any. */
    fun popHead(): String? {
        if (queue.isNotEmpty()) queue.removeFirst()
        return head
    }

    fun clear() = queue.clear()
}

/**
 * Pop-up and redirect log: one line per gate attempt, written
 * only while its own switch is on. Hosts are shortened to the
 * family-facing host, query values are masked, and token-like
 * path segments are hidden, so a replay can be shared without
 * leaking session links.
 */
object PopupRedirectLog {

    const val MAX_LINES: Int = 500
    const val MAX_BYTES: Int = 256 * 1024

    private val timeFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    data class Entry(
        val atMs: Long,
        val kind: TabUnderActionKind,
        val origin: GestureOrigin,
        val hasGesture: Boolean,
        val isRedirect: Boolean,
        val isMainFrame: Boolean,
        val method: String = "",
        val sourceHost: String = "",
        val targetUrl: String = "",
        val targetHost: String = "",
        val decision: String,
        val reason: String,
        val popupAlwaysAllowed: Boolean = false,
        val blockTabUnderOn: Boolean = true,
        val blockPopupsOn: Boolean = true,
    )

    fun format(entry: Entry): String {
        val scheme = TabUnderPolicy.schemeOf(entry.targetUrl)
        val intentHost = if (entry.kind == TabUnderActionKind.EXTERNAL) {
            TabUnderPolicy.externalHostOf(entry.targetUrl)
        } else {
            ""
        }
        val fields = listOf(
            timeFormat.format(Date(entry.atMs)),
            "kind=" + entry.kind.name.lowercase(),
            "origin=" + entry.origin.name.lowercase(),
            "gesture=" + entry.hasGesture,
            "redirect=" + entry.isRedirect,
            "frame=" + if (entry.isMainFrame) "main" else "iframe",
            "method=" + entry.method.ifBlank { "-" },
            "src=" + entry.sourceHost.ifBlank { "-" },
            "dst=" + entry.targetHost.ifBlank { intentHost.ifBlank { "-" } },
            "decision=" + entry.decision,
            "reason=" + entry.reason,
            "alwaysAllow=" + entry.popupAlwaysAllowed,
            "blockTabUnder=" + if (entry.blockTabUnderOn) "on" else "off",
            "blockPopups=" + if (entry.blockPopupsOn) "on" else "off",
            "scheme=" + scheme.ifBlank { "-" },
            "url=" + redactUrl(entry.targetUrl).ifBlank { "-" },
        )
        return fields.joinToString(" | ")
    }

    /**
     * [url] with every query value masked (names kept, they say
     * what the link was doing), the fragment dropped, long
     * token-like path segments hidden, and the whole thing
     * capped. Intent extras after '#' are dropped the same way,
     * so a fallback URL or token inside an intent never lands
     * in the log.
     */
    fun redactUrl(url: String): String {
        if (url.isBlank()) return ""
        val noFragment = url.substringBefore('#')
        val queryStart = noFragment.indexOf('?')
        val base = if (queryStart >= 0) {
            noFragment.substring(0, queryStart)
        } else {
            noFragment
        }
        val maskedPath = base.split('/').joinToString("/") { segment ->
            if (isTokenLike(segment)) "***" else segment
        }
        val maskedQuery = if (queryStart >= 0) {
            val names = noFragment.substring(queryStart + 1)
                .split('&')
                .map { it.substringBefore('=') }
                .filter { it.isNotBlank() }
            if (names.isEmpty()) "" else "?" + names.joinToString("&") { "$it=***" }
        } else {
            ""
        }
        val out = maskedPath + maskedQuery
        return if (out.length > 160) out.take(160) + "…" else out
    }

    private fun isTokenLike(segment: String): Boolean {
        if (segment.length < 24) return false
        val tokenChars = segment.count {
            it.isLetterOrDigit() || it in "-_~.%"
        }
        return tokenChars == segment.length &&
            segment.any { it.isDigit() } &&
            segment.any { it.isLetter() }
    }

    /** Newest lines that fit both caps, oldest dropped first. */
    fun trimLines(
        lines: List<String>,
        maxLines: Int = MAX_LINES,
        maxBytes: Int = MAX_BYTES,
    ): List<String> {
        var kept = lines.takeLast(maxLines)
        while (kept.isNotEmpty() &&
            kept.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 } > maxBytes
        ) {
            kept = kept.drop(1)
        }
        return kept
    }
}

/**
 * The log on disk: one file in the app's private folder, capped
 * by [PopupRedirectLog.MAX_LINES] / [PopupRedirectLog.MAX_BYTES]
 * with the oldest lines rotated out. With no directory (unit
 * tests) it keeps the same bounded lines in memory. Writing is
 * gated by the log switch at record time; reading, copying,
 * exporting and clearing work whether the switch is on or off.
 */
class PopupRedirectLogFile(private val dir: File?) {

    private val memoryLines = mutableListOf<String>()

    private val file: File?
        get() = dir?.let { File(it, FILE_NAME) }

    /**
     * Record one entry. Returns false without writing anything
     * when the log switch is off; old lines stay readable.
     */
    @Synchronized
    fun record(enabled: Boolean, entry: PopupRedirectLog.Entry): Boolean {
        if (!enabled) return false
        appendLine(PopupRedirectLog.format(entry))
        return true
    }

    @Synchronized
    fun appendLine(line: String) {
        val f = file
        if (f == null) {
            memoryLines += line
            val trimmed = PopupRedirectLog.trimLines(memoryLines)
            memoryLines.clear()
            memoryLines += trimmed
            return
        }
        runCatching {
            f.parentFile?.mkdirs()
            val lines = readLinesLocked() + line
            val trimmed = PopupRedirectLog.trimLines(lines)
            f.writeText(
                if (trimmed.isEmpty()) "" else trimmed.joinToString("\n") + "\n",
            )
        }
    }

    @Synchronized
    fun readLines(): List<String> = readLinesLocked()

    private fun readLinesLocked(): List<String> {
        val f = file ?: return memoryLines.toList()
        return runCatching {
            if (f.isFile) f.readLines().filter { it.isNotBlank() }
            else emptyList()
        }.getOrDefault(emptyList())
    }

    /** Whole log as text, oldest first; empty when nothing logged. */
    fun readText(): String = readLines().joinToString("\n")

    fun lineCount(): Int = readLines().size

    fun totalBytes(): Long =
        file?.let { if (it.isFile) it.length() else 0L }
            ?: memoryLines.sumOf { it.toByteArray(Charsets.UTF_8).size + 1L }

    /** Delete every line. Works with the log switch on or off. */
    @Synchronized
    fun clear() {
        memoryLines.clear()
        runCatching { file?.delete() }
    }

    companion object {
        const val FILE_NAME: String = "popup_redirect.log"
        const val DIR_NAME: String = "popup_redirect_log"
    }
}
