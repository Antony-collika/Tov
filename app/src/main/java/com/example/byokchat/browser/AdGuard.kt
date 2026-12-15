package com.example.byokchat.browser

import android.content.Context

/**
 * EasyList per-site cosmetic ad-hiding rules. The asset is the
 * plain-CSS subset of easylist_specific_hide.txt; procedural and
 * snippet rules are dropped at extraction time, and selectors with
 * an element-hiding exception are removed. Rules are data from the
 * community list, applied only to their own hosts.
 */
object AdCosmeticRules {
    const val ASSET_NAME = "easylist_specific_hide.txt"

    @Volatile
    private var cached: AnnoyanceBlock.Rules? = null

    fun rules(context: Context): AnnoyanceBlock.Rules {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val loaded = runCatching {
                context.applicationContext.assets.open(ASSET_NAME)
                    .bufferedReader().useLines { lines -> AnnoyanceBlock.parseRules(lines) }
            }.getOrDefault(AnnoyanceBlock.Rules())
            cached = loaded
            return loaded
        }
    }

    /** Host-scoped hide style for [host]; empty when no rule applies. */
    fun hostScript(rules: AnnoyanceBlock.Rules, host: String): String {
        val selectors = AnnoyanceBlock.selectorsForHost(rules, host)
        if (selectors.isEmpty()) return ""
        val css = AnnoyanceBlock.cssRules(selectors)
        return """
            (function(){
              try{
                if(${CloudflareChallenge.JS_CHECK})return;
                if(document.getElementById('tov-ad-host'))return;
                var s=document.createElement('style');
                s.id='tov-ad-host';
                s.textContent=${AnnoyanceBlock.jsString(css)};
                (document.head||document.documentElement).appendChild(s);
              }catch(e){}
            })();
        """.trimIndent()
    }
}

/**
 * Cloudflare challenge pages are exempt from every hide/remove/
 * annoyance layer. The hide-notices layer alone was enough to get
 * Tov stuck on the challenge (Duy, 14/12/2026); a challenge page
 * must be left exactly as served so the user can pass it.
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
     * JS that removes our cosmetic styles if challenge markers
     * appear after document start, bounded to 30 seconds.
     */
    val JS_GUARD: String = """
        (function(){
          var started=Date.now();
          function clean(){
            ['tov-cosmetic','tov-annoyance-host','tov-ad-host'].forEach(function(id){
              var e=document.getElementById(id); if(e)e.remove();
            });
          }
          function check(){
            try{
              if($JS_CHECK){clean();return true;}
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

/**
 * In-page ad guard: containment, selective node removal, and
 * pre-roll skip/mute. General rules only, no per-site code.
 *
 * - Containment: an element wider than the layout viewport must
 *   not push the document wider (a 640px ad span widened a 392px
 *   layout to 480px and drifted every coordinate tap). Wide
 *   non-semantic elements are clipped to the viewport width;
 *   elements inside a real scroll/clip container, off-canvas
 *   panels, and content elements (table/code/video/canvas) are
 *   left alone.
 * - Removal: only certain ad frames (known ad-network iframes,
 *   AdSense/GPT containers) are removed, capped per page and per
 *   signature so a page re-inserting them cannot loop forever.
 * - Pre-roll: when a Skip Ad control is present, media is muted;
 *   the control is clicked once it is enabled; the previous mute
 *   state is restored when the skip control disappears.
 *
 * The observer is debounced, check-capped and time-bounded.
 * Allowlisted sites and Cloudflare challenge pages never run it
 * (the cosmetic script returns before this code on those pages,
 * and the guard re-checks for challenge markers itself).
 */
object AdGuardScript {
    const val MAX_REMOVALS = 100
    const val MAX_REMOVALS_PER_SIGNATURE = 5
    const val MAX_CHECKS = 5000
    const val LIFETIME_MS = 30 * 60 * 1000L

    val CERTAIN_AD_SELECTORS: List<String> = listOf(
        "ins.adsbygoogle",
        "[id^=\"google_ads_\"]",
        "[id^=\"div-gpt-ad\"]",
        "iframe[src*=\"doubleclick.net\"]",
        "iframe[src*=\"googlesyndication.com\"]",
        "iframe[src*=\"amazon-adsystem.com\"]",
        "iframe[src*=\"taboola.com\"]",
        "iframe[src*=\"outbrain.com\"]",
    )

    val JS: String = """
        (function(){
          if(window.__tovAdGuard)return;
          window.__tovAdGuard=true;
          var started=Date.now();
          var removals=0, checks=0, signatures={};
          var mutedSaved=new Map();
          var clickedSkip=new WeakSet();
          var CERTAIN=${AnnoyanceBlock.jsString(CERTAIN_AD_SELECTORS.joinToString(","))};
          function challenge(){
            try{return __TOV_CF_CHECK__;}catch(e){return false;}
          }
          function cleanupStyles(){
            ['tov-cosmetic','tov-annoyance-host','tov-ad-host'].forEach(function(id){
              var e=document.getElementById(id); if(e)e.remove();
            });
          }
          function visible(el){
            var r=el.getBoundingClientRect();
            if(r.width<=0||r.height<=0)return false;
            var cs=getComputedStyle(el);
            return cs.display!=='none'&&cs.visibility!=='hidden';
          }
          function removeCertain(){
            if(removals>=$MAX_REMOVALS)return;
            var els;
            try{els=document.querySelectorAll(CERTAIN);}catch(e){return;}
            for(var i=0;i<els.length&&removals<$MAX_REMOVALS;i++){
              var el=els[i];
              var sig=el.tagName+':'+(el.id||el.className||el.getAttribute('src')||'');
              signatures[sig]=(signatures[sig]||0)+1;
              if(signatures[sig]>$MAX_REMOVALS_PER_SIGNATURE)continue;
              try{el.remove();removals++;}catch(e){}
            }
          }
          function clippedByAncestor(el){
            var n=el.parentElement,hops=0;
            while(n&&n!==document.body&&n!==document.documentElement&&hops<5){
              var cs=getComputedStyle(n);
              if(cs.overflowX==='auto'||cs.overflowX==='scroll'||
                 cs.overflowX==='hidden'||cs.overflowX==='clip')return true;
              n=n.parentElement;hops++;
            }
            return false;
          }
          function contain(){
            var clientW=document.documentElement.clientWidth||window.innerWidth;
            if(!clientW)return;
            var els=document.querySelectorAll(
              'iframe,ins,object,embed,img,div,span,section,aside');
            var limit=Math.min(els.length,1200);
            for(var i=0;i<limit;i++){
              var el=els[i];
              if(el.hasAttribute('data-tov-contained'))continue;
              var r=el.getBoundingClientRect();
              if(r.width<=clientW+2||r.right<=clientW+2)continue;
              // Off-canvas panels start off-screen on purpose.
              if(r.left<-2)continue;
              var cs=getComputedStyle(el);
              if(cs.transform&&cs.transform!=='none')continue;
              if(el.querySelector&&el.querySelector(
                   'table,pre,code,video,canvas,svg,main,article,nav,header'))continue;
              if(clippedByAncestor(el))continue;
              el.setAttribute('data-tov-contained','1');
              el.style.setProperty('max-width','100vw','important');
              el.style.setProperty('overflow-x','clip','important');
              el.style.setProperty('box-sizing','border-box','important');
            }
          }
          function skipCandidate(){
            var els=document.querySelectorAll(
              'button,[role="button"],a,[class*="skip" i],[id*="skip" i]');
            var limit=Math.min(els.length,1000);
            for(var i=0;i<limit;i++){
              var el=els[i];
              if(!visible(el))continue;
              var r=el.getBoundingClientRect();
              if(r.width>360||r.height>140)continue;
              var text=((el.innerText||el.textContent||'')+' '+
                (el.getAttribute('aria-label')||'')+' '+(el.id||'')+' '+
                (typeof el.className==='string'?el.className:'')).trim();
              if(text.length>80)continue;
              if(/skip\s*(ad|ads)?\b|bỏ qua quảng cáo/i.test(text))return el;
            }
            return null;
          }
          function muteForSkip(){
            var media=document.querySelectorAll('video,audio');
            for(var i=0;i<media.length;i++){
              if(!mutedSaved.has(media[i]))mutedSaved.set(media[i],media[i].muted);
              media[i].muted=true;
            }
          }
          function restoreMute(){
            mutedSaved.forEach(function(was,el){
              try{el.muted=was;}catch(e){}
            });
            mutedSaved.clear();
          }
          function handleSkip(){
            var skip=skipCandidate();
            if(!skip){
              if(mutedSaved.size)restoreMute();
              return;
            }
            muteForSkip();
            var disabled=skip.disabled||skip.getAttribute('aria-disabled')==='true';
            if(!disabled&&!clickedSkip.has(skip)){
              clickedSkip.add(skip);
              try{skip.click();}catch(e){}
              setTimeout(schedule,600);
            }
          }
          var timer=null, observer=null;
          function run(){
            checks++;
            if(challenge()){
              cleanupStyles();restoreMute();
              if(observer)observer.disconnect();
              return;
            }
            try{removeCertain();}catch(e){}
            try{contain();}catch(e){}
            try{handleSkip();}catch(e){}
            if(checks>=$MAX_CHECKS||Date.now()-started>$LIFETIME_MS){
              if(observer)observer.disconnect();
              restoreMute();
            }
          }
          function schedule(){
            if(timer)return;
            timer=setTimeout(function(){timer=null;run();},150);
          }
          try{
            observer=new MutationObserver(schedule);
            observer.observe(document.documentElement,{
              subtree:true,childList:true,
              attributes:true,attributeFilter:['class','style','src']
            });
          }catch(e){}
          document.addEventListener('playing',schedule,true);
          if(document.readyState==='loading'){
            document.addEventListener('DOMContentLoaded',schedule);
          }
          schedule();setTimeout(schedule,800);setTimeout(schedule,2500);
        })();
    """.trimIndent().replace("__TOV_CF_CHECK__", CloudflareChallenge.JS_CHECK)
}
