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

    const val JS_CHECK: String =
        "(location.hostname==='challenges.cloudflare.com'" +
            "||location.pathname.indexOf('/cdn-cgi/challenge-platform/')>=0" +
            "||!!document.querySelector('#challenge-form,.cf-turnstile," +
            "input[name=\"cf-turnstile-response\"]," +
            "script[src*=\"challenges.cloudflare.com\"]'))"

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
