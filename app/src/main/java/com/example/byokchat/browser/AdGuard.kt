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
 * Generic first-party player-overlay heuristic (Duy, 15/12/2026):
 * an element positioned over the video region that carries ad
 * signals is hidden and made untouchable; a borderline score only
 * loses pointer events. No per-site selectors: vocabulary treats
 * "_" and "-" alike, so a class like "x_overlayContainer" with a
 * link bar and a small unlabelled close box scores the same as
 * any other site's promo overlay. Legitimate controls, captions,
 * end screens and labelled dialogs are hard-excluded in the JS
 * mirror of this scoring; the per-site whitelist and the
 * Cloudflare exemption gate the whole script before it runs.
 */
object PlayerOverlayGuard {
    const val HIDE_SCORE = 6
    const val TOUCH_BLOCK_SCORE = 4
    const val MAX_ACTIONS = 20

    enum class Action { NONE, BLOCK_TOUCH, HIDE }

    data class Signals(
        val overlaysVideo: Boolean,
        val positioned: Boolean,
        val adVocabulary: Boolean,
        val linkPlusClosePair: Boolean,
        val clickableUnlabelled: Boolean,
        val inviteText: Boolean,
        val coversMuchOfVideo: Boolean,
        val protectedContent: Boolean = false,
    )

    fun score(s: Signals): Int {
        if (!s.overlaysVideo || !s.positioned || s.protectedContent) return 0
        var score = 0
        if (s.adVocabulary) score += 3
        if (s.linkPlusClosePair) score += 4
        if (s.clickableUnlabelled) score += 2
        if (s.inviteText) score += 2
        if (s.coversMuchOfVideo) score += 1
        return score
    }

    fun action(s: Signals): Action = when {
        score(s) >= HIDE_SCORE -> Action.HIDE
        score(s) >= TOUCH_BLOCK_SCORE -> Action.BLOCK_TOUCH
        else -> Action.NONE
    }

    /** Class/id vocabulary with "_" and "-" treated as one. */
    fun hasAdVocabulary(raw: String): Boolean {
        val norm = raw.lowercase().replace('_', '-')
        return listOf(
            "overlay", "promo", "closable", "sponsor", "banner",
            "popup", "interstitial", "advert",
        ).any { it in norm }
    }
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
          var overlayActions=0;
          var suspiciousClickAt=0;
          function normVocab(el){
            var s=((typeof el.className==='string'?el.className:'')+' '+(el.id||''));
            return s.toLowerCase().replace(/_/g,'-');
          }
          function hasVocab(s){
            return /(overlay|promo|closable|sponsor|banner|popup|interstitial|advert)/.test(s);
          }
          function rectOverlap(a,b){
            var w=Math.min(a.right,b.right)-Math.max(a.left,b.left);
            var h=Math.min(a.bottom,b.bottom)-Math.max(a.top,b.top);
            return (w>0&&h>0)?w*h:0;
          }
          function protectedOverlay(el,video){
            if(video.ended)return true;
            if(el.querySelector('video,canvas,input,select,textarea'))return true;
            // Labelled real controls / dialogs: buttons or roles
            // carrying a name are player UI, age gates, cookie
            // notices — never promo overlays.
            var ctrls=el.querySelectorAll('button,[role="button"],[role="dialog"],[role="alertdialog"]');
            for(var i=0;i<ctrls.length;i++){
              var c=ctrls[i];
              var label=((c.getAttribute('aria-label')||'')+' '+(c.title||'')+' '+
                (c.innerText||c.textContent||'')).trim();
              if(label.length>1)return true;
            }
            var text=(el.innerText||el.textContent||'').trim();
            // Long prose is captions or a notice, not a promo bar.
            if(text.length>160)return true;
            return false;
          }
          function overlayScore(el,video,vr){
            var r=el.getBoundingClientRect();
            if(r.width<24||r.height<14)return 0;
            var overlap=rectOverlap(r,vr);
            if(overlap<=0)return 0;
            var cs=getComputedStyle(el);
            if(cs.position!=='absolute'&&cs.position!=='fixed')return 0;
            if(cs.display==='none'||cs.visibility==='hidden')return 0;
            if(el.contains(video)||video.contains(el))return 0;
            if(protectedOverlay(el,video))return 0;
            var score=0;
            var vocab=hasVocab(normVocab(el));
            var kids=el.querySelectorAll('div,span,a,button,svg');
            var hasClose=false,hasLink=false,clickable=false;
            var limit=Math.min(kids.length,80);
            for(var i=0;i<limit;i++){
              var k=kids[i],kv=normVocab(k);
              if(hasVocab(kv))vocab=true;
              var kr=k.getBoundingClientRect();
              if(/(close|exit|dismiss)/.test(kv)&&kr.width>=12&&kr.width<=56&&
                 kr.height>=12&&kr.height<=56&&
                 Math.abs(kr.width-kr.height)<=18)hasClose=true;
              if((k.tagName==='A'&&k.href)||/(^|[- ])link([- ]|$)|closable/.test(kv))hasLink=true;
              try{
                if(getComputedStyle(k).cursor==='pointer'&&
                   !k.getAttribute('role')&&!k.getAttribute('aria-label')&&!k.title)
                  clickable=true;
              }catch(e){}
            }
            if(vocab)score+=3;
            if(hasLink&&hasClose)score+=4;
            if(clickable)score+=2;
            var text=(el.innerText||el.textContent||'').trim().toLowerCase();
            if(text.length<=80&&/(tap here|click here|promo|sponsored|quảng cáo)/.test(text))score+=2;
            if(overlap>=(vr.width*vr.height)*0.15)score+=1;
            return score;
          }
          function guardPlayerOverlays(){
            if(overlayActions>=${PlayerOverlayGuard.MAX_ACTIONS})return;
            var videos=document.querySelectorAll('video');
            if(!videos.length)return;
            var cands=document.querySelectorAll('div,section,aside');
            var limit=Math.min(cands.length,1500);
            for(var v=0;v<videos.length;v++){
              var video=videos[v],vr=video.getBoundingClientRect();
              if(vr.width<120||vr.height<68)continue;
              var scored=[];
              for(var i=0;i<limit;i++){
                var el=cands[i];
                if(el.hasAttribute('data-tov-overlay-guarded'))continue;
                var sc=overlayScore(el,video,vr);
                if(sc>=${PlayerOverlayGuard.TOUCH_BLOCK_SCORE}){
                  var r=el.getBoundingClientRect();
                  scored.push({el:el,score:sc,area:r.width*r.height});
                }
              }
              // Highest score first; among equals the outermost
              // (largest) box wins so a link bar is not hidden
              // while its close button survives.
              scored.sort(function(a,b){
                return b.score-a.score||b.area-a.area;
              });
              for(var j=0;j<scored.length&&
                   overlayActions<${PlayerOverlayGuard.MAX_ACTIONS};j++){
                var item=scored[j];
                if(item.el.hasAttribute('data-tov-overlay-guarded'))continue;
                // Skip descendants of an already-actioned box.
                var covered=false;
                for(var k=0;k<j;k++){
                  if(scored[k].el.contains(item.el)){covered=true;break;}
                }
                if(covered)continue;
                item.el.setAttribute('data-tov-overlay-guarded','1');
                item.el.setAttribute('data-tov-suspicious-overlay','1');
                item.el.style.setProperty('pointer-events','none','important');
                if(item.score>=${PlayerOverlayGuard.HIDE_SCORE}){
                  item.el.style.setProperty('display','none','important');
                }
                overlayActions++;
              }
            }
          }
          function sameFamily(host){
            var h=(host||'').toLowerCase().replace(/^www\./,'');
            var p=location.hostname.toLowerCase().replace(/^www\./,'');
            return h===p||h.endsWith('.'+p)||p.endsWith('.'+h);
          }
          function suspiciousOrigin(node){
            var n=node,hops=0;
            while(n&&n!==document.body&&hops<8){
              if(n.hasAttribute&&n.hasAttribute('data-tov-suspicious-overlay'))return true;
              n=n.parentElement;hops++;
            }
            // Heuristic may not have scanned yet: vocabulary over
            // a video is enough to arm the net for this click.
            var videos=document.querySelectorAll('video');
            if(!videos.length)return false;
            n=node;hops=0;
            while(n&&n!==document.body&&hops<8){
              if(n.getBoundingClientRect&&hasVocab(normVocab(n))){
                var r=n.getBoundingClientRect();
                for(var i=0;i<videos.length;i++){
                  if(rectOverlap(r,videos[i].getBoundingClientRect())>0)return true;
                }
              }
              n=n.parentElement;hops++;
            }
            return false;
          }
          function installTabNet(){
            if(window.__tovTabNet)return;
            window.__tovTabNet=true;
            document.addEventListener('click',function(ev){
              try{
                if(challenge())return;
                if(!suspiciousOrigin(ev.target))return;
                suspiciousClickAt=Date.now();
                var a=ev.target.closest?ev.target.closest('a[href]'):null;
                if(a&&a.target==='_blank'){
                  var u=new URL(a.href,location.href);
                  if(!sameFamily(u.hostname)){
                    ev.preventDefault();ev.stopPropagation();
                  }
                }
              }catch(e){}
            },true);
            var origOpen=window.open;
            window.open=function(url){
              try{
                if(!challenge()&&Date.now()-suspiciousClickAt<1500&&url){
                  var u=new URL(String(url),location.href);
                  if(!sameFamily(u.hostname))return null;
                }
              }catch(e){}
              return origOpen.apply(window,arguments);
            };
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
            try{guardPlayerOverlays();}catch(e){}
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
          try{installTabNet();}catch(e){}
          document.addEventListener('playing',schedule,true);
          if(document.readyState==='loading'){
            document.addEventListener('DOMContentLoaded',schedule);
          }
          schedule();setTimeout(schedule,800);setTimeout(schedule,2500);
        })();
    """.trimIndent().replace("__TOV_CF_CHECK__", CloudflareChallenge.JS_CHECK)
}
