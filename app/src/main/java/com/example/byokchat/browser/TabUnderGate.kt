package com.example.byokchat.browser

import java.net.URLDecoder

enum class TabUnderActionKind {
    POPUP,
    MAIN_NAVIGATION,
    IFRAME_NAVIGATION,
    EXTERNAL,
}

enum class GestureOrigin { USER, AGENT, NONE }

enum class FormSignal { NONE, LOGIN, PAYMENT, FORM }

enum class TabUnderDecision { ALLOW, BLOCK, ASK }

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
    val gestureAtMs: Long? = null,
    val popupAlwaysAllowed: Boolean = false,
    val popupBlockedBySettings: Boolean = false,
    val nowMs: Long = System.currentTimeMillis(),
) {
    val formSignal: FormSignal get() = TabUnderPolicy.formSignalFor(targetUrl)
}

data class TabUnderResult(
    val decision: TabUnderDecision,
    val reason: String,
    val spentRight: Boolean = false,
    val wouldBlock: Boolean = false,
)

object TabUnderPolicy {

    const val WINDOW_MS: Long = 4_000L

    const val NEW_GESTURE_MIN_GAP_MS: Long = 250L

    val BLOCKED_SCHEMES = setOf("file", "content", "javascript")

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

    private var chainFamily: String? = null

    private var agentLastKind: TabUnderActionKind? = null
    private var agentLastAtMs: Long = 0L

    fun reset() {
        spent = null
        chainFamily = null
        agentLastKind = null
        agentLastAtMs = 0L
    }

    fun notePopupDestination(host: String) {
        val current = spent ?: return
        if (current.kind == TabUnderActionKind.POPUP &&
            current.destFamily == null && host.isNotBlank()
        ) {
            current.destFamily = TabUnderPolicy.familyKey(host)
        }
    }

    fun evaluate(attempt: TabUnderAttempt, enabled: Boolean): TabUnderResult {
        val result = evaluateInternal(attempt)
        if (enabled) return result
        return when (result.decision) {
            TabUnderDecision.BLOCK -> result.copy(
                decision = TabUnderDecision.ALLOW,
                reason = "would-block:" + result.reason,
                wouldBlock = true,
            )
            else -> result
        }
    }

    private fun evaluateInternal(attempt: TabUnderAttempt): TabUnderResult {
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

        if (attempt.kind == TabUnderActionKind.IFRAME_NAVIGATION) {
            return TabUnderResult(TabUnderDecision.ALLOW, "iframe-navigation")
        }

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
            return TabUnderResult(
                TabUnderDecision.BLOCK, "second-action-external",
            )
        }
        if (!attempt.hasGesture) {
            return TabUnderResult(
                TabUnderDecision.BLOCK, "auto-external",
            )
        }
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
        if (attempt.method.equals("POST", ignoreCase = true)) {
            return TabUnderResult(TabUnderDecision.ALLOW, "post-form")
        }
        val sourceFamily = TabUnderPolicy.familyKey(attempt.sourceHost)
        val targetFamily = TabUnderPolicy.familyKey(attempt.targetHost)
        if (targetFamily.isBlank() || sourceFamily == targetFamily) {
            return TabUnderResult(TabUnderDecision.ALLOW, "same-family")
        }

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
            return TabUnderResult(
                TabUnderDecision.BLOCK, "second-action-main-navigation",
            )
        }

        chainFamily = targetFamily
        if (!attempt.hasGesture) {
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

class ExternalLinkQueue {
    private val queue = ArrayDeque<String>()

    val head: String? get() = queue.firstOrNull()
    val size: Int get() = queue.size

    fun enqueue(url: String): Boolean {
        if (url.isBlank() || url in queue) return false
        queue.addLast(url)
        return true
    }

    fun popHead(): String? {
        if (queue.isNotEmpty()) queue.removeFirst()
        return head
    }

    fun clear() = queue.clear()
}
