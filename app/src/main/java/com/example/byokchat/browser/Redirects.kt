package com.example.byokchat.browser

/**
 * Ad redirect chains (Duy, 12/12/2026), two cases kept apart:
 *
 * 1. A background tab a popup opened by itself that keeps
 *    redirecting across domains without settling is closed
 *    automatically, and reported in the next tool result. A tab
 *    the user is looking at, or one the agent opened on purpose,
 *    is never closed by this rule.
 * 2. The main tab being driven is NEVER auto-closed. When the
 *    settle cap is reached and the page jumped across several
 *    unfamiliar domains, loading is stopped so the page stands
 *    still, and the result's state line reports the redirect
 *    count and domain count with a suspected-ad-chain note, so
 *    the agent decides whether to go back or close the tab. A
 *    slow page with few, same-domain redirects just reports
 *    still-loading as before, with no ad label.
 */
class RedirectTracker {

    var redirectCount: Int = 0
        private set
    var domainJumps: Int = 0
        private set
    var lastRedirectAtMs: Long = 0L
        private set

    private val hosts = linkedSetOf<String>()
    private var lastUrl: String = ""
    private var lastHost: String = ""

    val distinctDomains: Int get() = hosts.size

    fun reset() {
        redirectCount = 0
        domainJumps = 0
        lastRedirectAtMs = 0L
        hosts.clear()
        lastUrl = ""
        lastHost = ""
    }

    /** Record a navigation to [url]; repeats of the same URL do not count. */
    fun record(url: String, nowMs: Long = System.currentTimeMillis()) {
        if (url.isBlank() || url == lastUrl) return
        val host = AddressInput.hostOf(url)
        if (lastUrl.isNotBlank()) {
            redirectCount++
            lastRedirectAtMs = nowMs
            if (host.isNotBlank() && lastHost.isNotBlank() &&
                !AdBlock.sameSiteFamily(host, lastHost)
            ) {
                domainJumps++
            }
        }
        if (host.isNotBlank()) hosts += HostFamily.bare(host)
        lastUrl = url
        if (host.isNotBlank()) lastHost = host
    }
}

object RedirectVerdict {

    /** Popup tab age before the auto-close rule may fire. */
    const val POPUP_CLOSE_AFTER_MS = 15_000L

    /** Cross-domain jumps that mark a chain as ad-like. */
    const val POPUP_CLOSE_DOMAIN_JUMPS = 5
    const val SUSPECT_DOMAIN_JUMPS = 3

    /** A redirect this recent counts as "still redirecting". */
    const val RECENT_REDIRECT_MS = 5_000L

    /**
     * Case 1: close a self-opened popup background tab that is
     * still loading/redirecting across domains long after opening.
     * [isPopupTab] is false for user/agent-opened tabs and for a
     * popup tab the user has since opened themselves — those are
     * never closed here.
     */
    fun shouldClosePopupTab(
        isPopupTab: Boolean,
        isActiveTab: Boolean,
        openedAtMs: Long,
        nowMs: Long,
        loading: Boolean,
        tracker: RedirectTracker,
    ): Boolean {
        if (!isPopupTab || isActiveTab) return false
        if (nowMs - openedAtMs < POPUP_CLOSE_AFTER_MS) return false
        if (tracker.domainJumps < POPUP_CLOSE_DOMAIN_JUMPS) return false
        val stillRedirecting = loading ||
            (tracker.lastRedirectAtMs > 0 &&
                nowMs - tracker.lastRedirectAtMs <= RECENT_REDIRECT_MS)
        return stillRedirecting
    }

    /** Case 2 suspicion: unsettled after jumping several unfamiliar domains. */
    fun isSuspectedAdChain(tracker: RedirectTracker): Boolean =
        tracker.domainJumps >= SUSPECT_DOMAIN_JUMPS

    /**
     * Case 2 state line, or null when there is nothing ad-like to
     * report (settled, or slow but few/same-domain redirects).
     */
    fun mainTabReport(tracker: RedirectTracker, settled: Boolean): String? {
        if (settled || !isSuspectedAdChain(tracker)) return null
        return "redirects: ${tracker.redirectCount} redirects across " +
            "${tracker.distinctDomains} domains, still not settled; loading stopped. " +
            "This looks like an ad redirect chain — consider going back or closing the tab."
    }
}
