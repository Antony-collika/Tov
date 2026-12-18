package com.example.byokchat.browser

/**
 * Shared ad-blocking policy that sits in front of the engine
 * ([AdBlockManager], Brave's adblock-rust over community lists):
 *
 * - The main frame is never blocked (enforced by the driver).
 * - A site the user allowlisted is not filtered at all, network or
 *   cosmetic — the escape hatch for a page that breaks.
 * - Login / captcha / payment essentials are never blocked, even
 *   if a list update includes them ([NEVER_BLOCK]).
 * - Cloudflare challenge pages are fully exempt
 *   ([CloudflareChallenge]).
 *
 * Everything else — including first-party requests, which the old
 * domain-list blocker let through — is the engine's decision, with
 * list exceptions and the unbreak list respected.
 */
object AdBlock {

    /**
     * Hosts that must keep working for sign-in, captcha and payment,
     * whatever the lists say. Matched exactly (hardening 18/12/2026):
     * exempting every subdomain of a payment domain also exempted
     * any tracker or ad host under it. The two captcha domains are
     * the exception — their widgets really do load from varying
     * subdomains (www.recaptcha.net and friends) — so they keep
     * host-or-subdomain matching in [NEVER_BLOCK_SUBDOMAINS].
     * connect.facebook.net used to be here for Facebook login
     * embeds; it is also a tracker, and the lists carry their own
     * exceptions for the login flow, so it is the engine's call now.
     */
    val NEVER_BLOCK: Set<String> = setOf(
        "accounts.google.com",
        "challenges.cloudflare.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "www.paypal.com",
        "js.stripe.com",
        "checkout.stripe.com",
        "api.stripe.com",
    )

    /** Captcha domains matched as host-or-subdomain. */
    val NEVER_BLOCK_SUBDOMAINS: Set<String> = setOf(
        "recaptcha.net",
        "hcaptcha.com",
    )

    /** True when [host] is [domain] or a subdomain of it. */
    fun hostMatches(host: String, domain: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        val d = domain.lowercase().trimEnd('.')
        return h.isNotEmpty() && d.isNotEmpty() && (h == d || h.endsWith(".$d"))
    }

    fun isNeverBlock(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h in NEVER_BLOCK) return true
        return NEVER_BLOCK_SUBDOMAINS.any { hostMatches(h, it) }
    }

    /**
     * Same site family: equal hosts, one a subdomain of the other,
     * or the www/bare pair. Used for allowlist matching, so
     * approving example.com covers www.example.com and its
     * subdomains.
     */
    fun sameSiteFamily(a: String, b: String): Boolean {
        val x = HostFamily.bare(a)
        val y = HostFamily.bare(b)
        if (x.isBlank() || y.isBlank()) return false
        return x == y || x.endsWith(".$y") || y.endsWith(".$x")
    }

    /**
     * Allowlist matching (hardening 18/12/2026): the exact host the
     * user exempted, plus its www/bare twin — not parent or child
     * subdomains. Exempting example.com because it broke must not
     * silently exempt news.example.com and every other subdomain;
     * each site keeps its own escape hatch.
     */
    fun isAllowlisted(pageHost: String, allowlist: Set<String>): Boolean {
        val page = HostFamily.bare(pageHost)
        if (page.isBlank()) return false
        return allowlist.any { HostFamily.bare(it) == page }
    }
}

/**
 * Cloudflare challenge pages are exempt from every filtering
 * layer. The old hide-notices layer alone was enough to get Tov
 * stuck on the challenge (Duy, 14/12/2026); a challenge page must
 * be left exactly as served so the user can pass it.
 */
object CloudflareChallenge {
    fun isChallengeHost(host: String): Boolean =
        AdBlock.hostMatches(host, "challenges.cloudflare.com")

    fun isChallengeUrl(url: String): Boolean {
        val host = AddressInput.hostOf(url)
        if (isChallengeHost(host)) return true
        // Hardening 18/12/2026: judge the path and the query
        // parameter NAMES, never a substring anywhere in the URL —
        // an article URL merely containing "__cf_chl" in a value or
        // slug used to switch filtering off for the whole page.
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val path = (uri.path ?: "").lowercase()
        if (path.startsWith("/cdn-cgi/challenge-platform/")) return true
        val query = uri.query ?: return false
        return query.split('&').any { pair ->
            pair.substringBefore('=').lowercase().startsWith("__cf_chl")
        }
    }

    /** JS boolean expression: true on a challenge page. */
    const val JS_CHECK: String =
        "(location.hostname==='challenges.cloudflare.com'" +
            "||location.pathname.indexOf('/cdn-cgi/challenge-platform/')>=0" +
            "||!!document.querySelector('#challenge-form,.cf-turnstile," +
            "input[name=\"cf-turnstile-response\"]," +
            "script[src*=\"challenges.cloudflare.com\"]'))"

    /**
     * JS that removes our cosmetic style if challenge markers
     * appear after document start, bounded to 30 seconds.
     */
    val JS_GUARD: String = """
        (function(){
          var started=Date.now();
          function check(){
            try{
              if($JS_CHECK){
                var e=document.getElementById('tov-cosmetic');
                if(e)e.remove();
                return true;
              }
            }catch(e){}
            return false;
          }
          if(check())return;
          try{
            var mo=new MutationObserver(function(){
              if(check()||Date.now()-started>30000)mo.disconnect();
            });
            mo.observe(document.documentElement,{subtree:true,childList:true});
            setTimeout(function(){mo.disconnect();},30000);
          }catch(e){}
        })();
    """.trimIndent()
}
