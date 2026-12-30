package com.example.byokchat.browser

object AdBlock {

    val NEVER_BLOCK: Set<String> = setOf(
        "accounts.google.com",
        "recaptcha.net",
        "hcaptcha.com",
        "challenges.cloudflare.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "paypal.com",
        "stripe.com",
        "connect.facebook.net",
    )

    fun hostMatches(host: String, domain: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        val d = domain.lowercase().trimEnd('.')
        return h.isNotEmpty() && d.isNotEmpty() && (h == d || h.endsWith(".$d"))
    }

    fun isNeverBlock(host: String): Boolean =
        NEVER_BLOCK.any { hostMatches(host, it) }

    fun sameSiteFamily(a: String, b: String): Boolean {
        val x = HostFamily.bare(a)
        val y = HostFamily.bare(b)
        if (x.isBlank() || y.isBlank()) return false
        return x == y || x.endsWith(".$y") || y.endsWith(".$x")
    }

    fun isAllowlisted(pageHost: String, allowlist: Set<String>): Boolean =
        allowlist.any { sameSiteFamily(pageHost, it) }
}

object CloudflareChallenge {
    fun isChallengeHost(host: String): Boolean =
        AdBlock.hostMatches(host, "challenges.cloudflare.com")

    fun isChallengeUrl(url: String): Boolean {
        val host = AddressInput.hostOf(url)
        if (isChallengeHost(host)) return true
        val low = url.lowercase()
        return "/cdn-cgi/challenge-platform/" in low ||
            "__cf_chl" in low ||
            "cf-turnstile" in low && "challenges.cloudflare.com" in low
    }

    fun guarded(script: String): String =
        "if(!(location.hostname==='challenges.cloudflare.com'||" +
            "location.pathname.indexOf('/cdn-cgi/challenge-platform/')>=0)){" +
            script + "}"

        val JS_CHECK: String by lazy {
        JsAssets.load("js/cloudflare-check.js")
    }

        val JS_GUARD: String by lazy {
        JsAssets.fill(
            "js/cloudflare-guard.js",
            "cloudflareCheck" to (JS_CHECK).toString(),
        ).trimIndent()
    }
}
