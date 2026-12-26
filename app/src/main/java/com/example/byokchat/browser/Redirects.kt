package com.example.byokchat.browser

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

    const val POPUP_CLOSE_AFTER_MS = 15_000L

    const val POPUP_CLOSE_DOMAIN_JUMPS = 5
    const val SUSPECT_DOMAIN_JUMPS = 3

    const val RECENT_REDIRECT_MS = 5_000L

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

    fun isSuspectedAdChain(tracker: RedirectTracker): Boolean =
        tracker.domainJumps >= SUSPECT_DOMAIN_JUMPS

    fun mainTabReport(tracker: RedirectTracker, settled: Boolean): String? {
        if (settled || !isSuspectedAdChain(tracker)) return null
        return "redirects: ${tracker.redirectCount} redirects across " +
            "${tracker.distinctDomains} domains, still not settled; loading stopped. " +
            "This looks like an ad redirect chain — consider going back or closing the tab."
    }
}
