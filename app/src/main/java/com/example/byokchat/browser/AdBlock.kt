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
     * whatever the lists say. Matched as host-or-subdomain.
     */
    val NEVER_BLOCK: Set<String> = setOf(
        "accounts.google.com",
        "recaptcha.net",
        "hcaptcha.com",
        "challenges.cloudflare.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "paypal.com",
        "stripe.com",
        // Facebook login embeds; the tracker side is not worth
        // breaking "Continue with Facebook".
        "connect.facebook.net",
    )

    /** True when [host] is [domain] or a subdomain of it. */
    fun hostMatches(host: String, domain: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        val d = domain.lowercase().trimEnd('.')
        return h.isNotEmpty() && d.isNotEmpty() && (h == d || h.endsWith(".$d"))
    }

    fun isNeverBlock(host: String): Boolean =
        NEVER_BLOCK.any { hostMatches(host, it) }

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

    fun isAllowlisted(pageHost: String, allowlist: Set<String>): Boolean =
        allowlist.any { sameSiteFamily(pageHost, it) }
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
        val low = url.lowercase()
        return "/cdn-cgi/challenge-platform/" in low ||
            "__cf_chl" in low ||
            "cf-turnstile" in low && "challenges.cloudflare.com" in low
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
