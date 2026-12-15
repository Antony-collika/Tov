package com.example.byokchat.browser

import android.content.Context

/**
 * General ad/tracker blocking for the browser (Duy, 12/12/2026),
 * alongside background playback and the YouTube-specific blocker:
 * media sites other than YouTube should be just as quiet.
 *
 * Mechanism: network filtering in shouldInterceptRequest. A request
 * to a known ad/tracker host (or a subdomain of one) gets an empty
 * response shaped by resource type, so the page layout survives.
 * A light cosmetic layer hides the usual ad containers. The domain
 * list ships as an asset (assets/adblock_domains.txt, extracted
 * 2026-12-12 from EasyList + EasyPrivacy; see the file header for
 * provenance) and can be replaced without code changes. It does
 * not auto-update yet.
 *
 * Deliberate choices, so pages do not break:
 * - The main frame is never blocked.
 * - First-party requests are never blocked, even if the host is in
 *   the list: a site serving its own assets from a listed subdomain
 *   keeps working. (Ads a site serves from its own subdomains are
 *   the price; the cosmetic layer still hides their containers.)
 * - Login / captcha / payment essentials are never blocked, even
 *   if a future list update includes them ([NEVER_BLOCK]).
 * - A site the user allowlisted is not filtered at all, network or
 *   cosmetic — the escape hatch for a page that breaks.
 */
object AdBlock {

    const val ASSET_NAME = "adblock_domains.txt"

    /**
     * Hosts that must keep working for sign-in, captcha and payment,
     * whatever the list says. Matched as host-or-subdomain.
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

    @Volatile
    private var cachedDomains: Set<String>? = null

    /** The bundled domain set, loaded once from assets. */
    fun domains(context: Context): Set<String> {
        cachedDomains?.let { return it }
        synchronized(this) {
            cachedDomains?.let { return it }
            val loaded = runCatching {
                context.applicationContext.assets.open(ASSET_NAME)
                    .bufferedReader().useLines { lines -> parseDomainList(lines) }
            }.getOrDefault(emptySet())
            cachedDomains = loaded
            return loaded
        }
    }

    /** One domain per line; blank lines and # comments are skipped. */
    fun parseDomainList(lines: Sequence<String>): Set<String> =
        lines.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()

    /** True when [host] is [domain] or a subdomain of it. */
    fun hostMatches(host: String, domain: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        val d = domain.lowercase().trimEnd('.')
        return h.isNotEmpty() && d.isNotEmpty() && (h == d || h.endsWith(".$d"))
    }

    /** True when [host] or any parent domain of it is in [domains]. */
    fun isListed(host: String, domains: Set<String>): Boolean {
        var h = host.lowercase().trimEnd('.')
        while (h.contains('.')) {
            if (h in domains) return true
            h = h.substringAfter('.')
        }
        return false
    }

    /**
     * Same site family: equal hosts, one a subdomain of the other,
     * or the www/bare pair. Used for first-party and allowlist
     * matching, so approving example.com covers www.example.com
     * and its subdomains.
     */
    fun sameSiteFamily(a: String, b: String): Boolean {
        val x = HostFamily.bare(a)
        val y = HostFamily.bare(b)
        if (x.isBlank() || y.isBlank()) return false
        return x == y || x.endsWith(".$y") || y.endsWith(".$x")
    }

    fun isAllowlisted(pageHost: String, allowlist: Set<String>): Boolean =
        allowlist.any { sameSiteFamily(pageHost, it) }

    /**
     * The whole decision, pure for unit tests. [pageHost] is the
     * host of the page making the request ("" when unknown, e.g.
     * before the first navigation commits).
     */
    fun shouldBlock(
        requestHost: String,
        pageHost: String,
        isMainFrame: Boolean,
        enabled: Boolean,
        domains: Set<String>,
        allowlist: Set<String>,
        pageUrl: String = "",
    ): Boolean {
        if (!enabled || isMainFrame) return false
        if (CloudflareChallenge.isChallengeHost(pageHost) ||
            CloudflareChallenge.isChallengeUrl(pageUrl)
        ) return false
        val host = requestHost.lowercase().trimEnd('.')
        if (host.isBlank() || !host.contains('.')) return false
        if (NEVER_BLOCK.any { hostMatches(host, it) }) return false
        if (pageHost.isNotBlank()) {
            if (isAllowlisted(pageHost, allowlist)) return false
            if (sameSiteFamily(host, pageHost)) return false
        }
        return isListed(host, domains)
    }

    /** Usual ad containers: conservative, well-known selectors only. */
    val COSMETIC_SELECTORS: List<String> = listOf(
        "ins.adsbygoogle", ".adsbygoogle",
        "[id^=\"google_ads_\"]", "[id^=\"div-gpt-ad\"]",
        "iframe[src*=\"doubleclick.net\"]",
        "iframe[src*=\"googlesyndication.com\"]",
        "iframe[src*=\"amazon-adsystem.com\"]",
        "[class*=\"taboola\"]", "[id^=\"taboola-\"]",
        ".OUTBRAIN", "[data-widget-id^=\"outbrain\"]",
    )

    /**
     * Cosmetic layer, one document-start script for both jobs:
     * hide ad containers ([includeAds]) and hide cookie / pop-up
     * notices by the generic annoyance rules ([noticeSelectors],
     * Brave-style: hide only, never click). [allowlist] is baked
     * in so an allowlisted site is left completely alone;
     * re-register when it or the toggles change. Scroll restore
     * rides along when notice rules are on.
     */
    fun cosmeticScript(
        allowlist: Set<String>,
        includeAds: Boolean = true,
        noticeSelectors: List<String> = emptyList(),
    ): String {
        val allowed = allowlist.joinToString(",") { "\"${it.lowercase()}\"" }
        val selectors = (if (includeAds) COSMETIC_SELECTORS else emptyList()) + noticeSelectors
        if (selectors.isEmpty() && !includeAds) return ""
        val containmentCss = if (includeAds) {
            "iframe,ins,object,embed{max-width:100%!important}" +
                // "_" and "-" are one vocabulary: ad_overlay and
                // promo-overlay spellings hide like ad-overlay.
                // Bare "overlay" stays out — legitimate player and
                // dialog overlays use it; the player-overlay
                // heuristic judges those by position and signals.
                ".ad-overlay,[class*=\"ad-overlay\" i],[id*=\"ad-overlay\" i]," +
                "[class*=\"ad_overlay\" i],[id*=\"ad_overlay\" i]," +
                "[class*=\"promo-overlay\" i],[class*=\"promo_overlay\" i]," +
                "[class*=\"overlay-promo\" i],[class*=\"overlay_promo\" i]," +
                "[class*=\"closable\"][class*=\"overlay\" i]," +
                "[class*=\"sponsor-overlay\" i],[class*=\"sponsor_overlay\" i]" +
                "{display:none!important}"
        } else {
            ""
        }
        val css = AnnoyanceBlock.cssRules(selectors) + containmentCss
        val adGuard = if (includeAds) AdGuardScript.JS else ""
        val scrollRestore = if (noticeSelectors.isNotEmpty()) {
            ScrollRestore.JS + "\n" + NavSafeguard.JS
        } else {
            ""
        }
        return """
            (function(){
              try{
                var host=location.hostname.toLowerCase();
                var allowed=[$allowed];
                for(var i=0;i<allowed.length;i++){
                  var a=allowed[i].replace(/^www\./,'');
                  var h=host.replace(/^www\./,'');
                  if(h===a||h.endsWith('.'+a)||a.endsWith('.'+h))return;
                }
                if(${CloudflareChallenge.JS_CHECK})return;
                if(document.getElementById('tov-cosmetic'))return;
                var s=document.createElement('style');
                s.id='tov-cosmetic';
                s.textContent=${AnnoyanceBlock.jsString(css)};
                (document.head||document.documentElement).appendChild(s);
                $scrollRestore
                $adGuard
                ${CloudflareChallenge.JS_GUARD}
              }catch(e){}
            })();
        """.trimIndent()
    }
}
