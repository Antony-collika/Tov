package com.example.byokchat.browser

/**
 * Light horizontal-overflow guard (Duy, 17/12/2026).
 *
 * The old containment that clamped wider-than-layout elements to
 * 100vw was removed with the Orbit-style ad core, and after that
 * one oversized element (chip strip, banner, embed) could make
 * the whole page wider than the screen. The page then sat
 * scrolled sideways — body text cut at the left edge, a white
 * gap at the right, the sticky header still looking right.
 *
 * This is the light version, deliberately unlike the old
 * whole-page scanner that caused scroll jank:
 *
 * - A page that fits the viewport is never touched: the cheap
 *   check is document scrollWidth vs innerWidth, and the element
 *   scan runs only while the document actually overflows.
 * - Checks are event/idle driven (load, resize, throttled DOM
 *   mutations through requestIdleCallback), never continuous,
 *   and the scan is capped in elements and clamps per run.
 * - Only elements wider than the viewport are clamped, to
 *   max-width:100vw. Elements inside a horizontally scrollable
 *   or clipped ancestor, transformed elements/ancestors
 *   (off-canvas drawers, carousels), elements parked fully
 *   off-canvas, and fixed/absolute overlays are left alone.
 * - If the document still overflows after clamping, the root
 *   gets overflow-x:clip (not hidden, so position:sticky keeps
 *   working) so the page cannot sit shifted sideways; the clip
 *   is removed again once the document fits. A sideways scroll
 *   left behind by a resolved overflow is reset to 0; a scroll
 *   the user made on a still-overflowing page is never yanked.
 *
 * Desktop-site tabs do not install it (the driver removes it):
 * a desktop layout is wider than the screen on purpose.
 * Cloudflare challenge pages are exempt, like every other
 * injected layer: a challenge page is left exactly as served.
 */
object HorizontalOverflowGuard {

    /** Document-start / live-page install script (idempotent). */
    val INSTALL_JS: String = """
        (function(){
          try{
            if(window.__tovOverflowGuard)return;
            if(${CloudflareChallenge.JS_CHECK})return;
            window.__tovOverflowGuard=true;
            var timer=null;
            var scans=0;
            var checks=0;
            var lastOverflow=-1;
            var clipStyle=null;

            function docOverflow(){
              var de=document.documentElement;
              if(!de)return 0;
              var w=Math.max(de.scrollWidth||0,
                document.body?(document.body.scrollWidth||0):0);
              return w-window.innerWidth;
            }
            function setRootClip(on){
              if(on&&!clipStyle){
                clipStyle=document.createElement('style');
                clipStyle.id='tov-overflow-clip';
                clipStyle.textContent=
                  'html{overflow-x:clip !important;}';
                (document.head||document.documentElement)
                  .appendChild(clipStyle);
              }else if(!on&&clipStyle){
                clipStyle.remove();
                clipStyle=null;
              }
            }
            function contained(el){
              // Scrollable, clipped or transformed ancestor (or a
              // transform on the element itself): the element is
              // contained or off-canvas by design — chip rows,
              // carousels, drawers. Never clamp those.
              var node=el;
              for(var depth=0;node&&depth<14;depth++){
                var cs;
                try{cs=window.getComputedStyle(node);}
                catch(e){return true;}
                if(cs.transform&&cs.transform!=='none')return true;
                if(node!==el){
                  var ox=cs.overflowX;
                  if(ox==='auto'||ox==='scroll'||
                     ox==='hidden'||ox==='clip')return true;
                }
                if(node===document.body||
                   node===document.documentElement)break;
                node=node.parentElement;
              }
              return false;
            }
            function clampWide(){
              var vw=window.innerWidth;
              if(!document.body||vw<=0)return 0;
              var els=document.body.querySelectorAll('*');
              var limit=Math.min(els.length,4000);
              var clamped=0;
              for(var i=0;i<limit&&clamped<50;i++){
                var el=els[i];
                if(el.getAttribute&&
                   el.getAttribute('data-tov-clamped'))continue;
                var r=el.getBoundingClientRect();
                if(r.width<=vw+2)continue;
                // Fully off-canvas on either side: not the cause
                // of a shifted page, leave it where it lives.
                if(r.left>=vw||r.right<=0)continue;
                var cs;
                try{cs=window.getComputedStyle(el);}
                catch(e){continue;}
                if(cs.display==='none'||cs.visibility==='hidden')
                  continue;
                // Fixed/absolute overlays size themselves against
                // the viewport already; clamping them breaks
                // modals and drawers, and they do not widen the
                // document.
                if(cs.position==='fixed'||cs.position==='absolute')
                  continue;
                if(contained(el))continue;
                el.setAttribute('data-tov-clamped','1');
                el.style.setProperty('max-width','100vw','important');
                el.style.setProperty('box-sizing','border-box',
                  'important');
                var minW=parseFloat(cs.minWidth);
                if(!isNaN(minW)&&minW>vw){
                  el.style.setProperty('min-width','0','important');
                }
                var tag=el.tagName;
                if(tag==='IMG'||tag==='VIDEO'){
                  el.style.setProperty('height','auto','important');
                }
                clamped++;
              }
              return clamped;
            }
            function check(){
              timer=null;
              checks++;
              try{
                if(${CloudflareChallenge.JS_CHECK}){
                  setRootClip(false);
                  return;
                }
                var overflow=docOverflow();
                if(overflow<=2){
                  setRootClip(false);
                  lastOverflow=overflow;
                  return;
                }
                // Scan only when the overflow is new or changed;
                // a page that stays wide the same way is not
                // rescanned on every mutation.
                if(overflow!==lastOverflow&&scans<40){
                  scans++;
                  clampWide();
                  overflow=docOverflow();
                }
                lastOverflow=overflow;
                if(overflow<=2){
                  setRootClip(false);
                  // The sideways shift outlived its cause: put
                  // the page back against the left edge.
                  if(window.scrollX>0){
                    window.scrollTo(0,window.scrollY);
                  }
                }else if(overflow>24){
                  // Still wider than the screen after clamping:
                  // clip at the root so the page cannot sit
                  // shifted with text cut at the edge. Small
                  // rounding overflows (a 100vw block plus the
                  // default body margin) are left alone.
                  setRootClip(true);
                  if(window.scrollX>0){
                    window.scrollTo(0,window.scrollY);
                  }
                }
              }catch(e){}
            }
            function schedule(){
              if(timer)return;
              // Reading scrollWidth forces layout, so the idle
              // check backs off hard on a page that keeps
              // mutating: a fitting page must not pay for this
              // guard every few hundred milliseconds forever.
              var wait=checks<6?700:(checks<16?2000:5000);
              timer=setTimeout(function(){
                if(window.requestIdleCallback){
                  requestIdleCallback(function(){check();},
                    {timeout:1200});
                }else{
                  check();
                }
              },wait);
            }
            try{
              var mo=new MutationObserver(function(){schedule();});
              mo.observe(document.documentElement,
                {subtree:true,childList:true});
              window.__tovOverflowGuardObserver=mo;
            }catch(e){}
            window.addEventListener('resize',function(){
              checks=0;lastOverflow=-1;schedule();
            });
            window.addEventListener('orientationchange',function(){
              checks=0;lastOverflow=-1;schedule();
            });
            if(document.readyState==='complete'){
              schedule();
            }else{
              window.addEventListener('load',function(){
                schedule();
                setTimeout(schedule,1500);
                setTimeout(schedule,3500);
              });
              document.addEventListener('DOMContentLoaded',schedule);
            }
            schedule();
          }catch(e){}
        })();
    """.trimIndent()

    /**
     * Remove the guard from the live page (desktop site turned
     * on): stop observing, drop the root clip, and undo clamps.
     */
    val REMOVE_JS: String = """
        (function(){
          try{
            window.__tovOverflowGuard=false;
            var mo=window.__tovOverflowGuardObserver;
            if(mo){mo.disconnect();
              window.__tovOverflowGuardObserver=null;}
            var clip=document.getElementById('tov-overflow-clip');
            if(clip)clip.remove();
            var clamped=document.querySelectorAll('[data-tov-clamped]');
            for(var i=0;i<clamped.length;i++){
              var el=clamped[i];
              el.removeAttribute('data-tov-clamped');
              el.style.removeProperty('max-width');
              el.style.removeProperty('box-sizing');
              el.style.removeProperty('min-width');
              el.style.removeProperty('height');
            }
          }catch(e){}
        })();
    """.trimIndent()
}
