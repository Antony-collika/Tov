package com.example.byokchat.browser

/**
 * Chrome/Firefox viewport conventions.
 *
 * Desktop site is not only a desktop user agent: both browsers
 * also force a 980 CSS px layout viewport, otherwise a responsive
 * page still reads a phone-width viewport and keeps its mobile
 * layout. Force-enable-zoom removes the page's own zoom ban
 * (`user-scalable=no`, a low `maximum-scale`) from its viewport
 * declaration, like Chrome's accessibility option and Firefox's
 * "Zoom on all web sites". Android WebView has no native
 * force-zoom switch in WebSettings, so the declaration itself is
 * the only place the ban can be lifted.
 *
 * One document-start script owns the meta viewport so the two
 * choices never fight. It keeps exactly ONE meta viewport in the
 * document — its own, marked data-tov-viewport — because a page
 * meta inserted by the parser after the document-start script
 * otherwise wins over the script's placeholder and the zoom ban
 * survives. It remembers the page's original declaration
 * (including one that only appears while parsing) and restores
 * it when both choices are off, and it watches for a
 * single-page app rewriting the declaration.
 */
object BrowserViewport {

    const val DESKTOP_WIDTH_PX = 980

    /** True when a document-start script is needed at all. */
    fun needsScript(desktopSite: Boolean, forceEnableZoom: Boolean): Boolean =
        desktopSite || forceEnableZoom

    /**
     * A new-tab link the user really tapped is theirs to open:
     * it loads in the background and the ask card offers it in
     * the foreground once laid out (Soul-style). Agent gestures
     * and non-gesture pop-ups never take the foreground by
     * themselves.
     */
    fun popupForeground(userGesture: Boolean, agentGesture: Boolean): Boolean =
        userGesture && !agentGesture

    /**
     * A pop-up the user explicitly chose with + / Always allow
     * (or a user-tapped link from an always-allowed site) must
     * come to the foreground once it has a layout. Terminal
     * states count as ready: an error page is still the page
     * the user asked to open, and stranding it in the
     * background because progress never reached the layout
     * threshold is the bug this guards.
     */
    fun popupLayoutReady(
        layoutReady: Boolean,
        loading: Boolean,
        url: String,
        hasError: Boolean,
    ): Boolean = layoutReady || hasError ||
        (!loading && url.isNotBlank() && url != "about:blank")

    /** Explicit user choice never waits forever for layout. */
    const val POPUP_FOREGROUND_WAIT_MS = 10_000L

    fun script(desktopSite: Boolean, forceEnableZoom: Boolean): String {
        if (!needsScript(desktopSite, forceEnableZoom)) return RESTORE_JS
        val desktop = if (desktopSite) "true" else "false"
        val forceZoom = if (forceEnableZoom) "true" else "false"
        return """
        (function(){
          try{
            var desktop=$desktop;
            var forceZoom=$forceZoom;
            function metas(){
              return Array.prototype.slice.call(
                document.querySelectorAll('meta[name="viewport"]'));
            }
            function ours(){
              return document.querySelector(
                'meta[name="viewport"][data-tov-viewport="1"]');
            }
            function desired(original){
              if(desktop){
                return 'width=$DESKTOP_WIDTH_PX' +
                  (forceZoom?', user-scalable=yes, maximum-scale=10':'');
              }
              var parts=(original||'width=device-width, initial-scale=1')
                .split(',').map(function(p){return p.trim();})
                .filter(function(p){
                  if(!p)return false;
                  var kv=p.split('=');
                  var key=(kv[0]||'').trim().toLowerCase();
                  var value=(kv[1]||'').trim().toLowerCase();
                  if(!forceZoom)return true;
                  if(key==='user-scalable')return false;
                  if(key==='maximum-scale'||key==='minimum-scale'){
                    var n=parseFloat(value);
                    if(!isNaN(n))return false;
                  }
                  return true;
                });
              if(forceZoom){
                parts.push('user-scalable=yes');
                parts.push('maximum-scale=10');
              }
              return parts.join(', ');
            }
            function apply(){
              var head=document.head||document.documentElement;
              if(!head)return;
              var mine=ours();
              metas().forEach(function(m){
                if(m===mine)return;
                if(window.__tovViewportOriginal===undefined){
                  window.__tovViewportOriginal=
                    m.getAttribute('content');
                }
                m.remove();
              });
              if(!mine){
                mine=document.createElement('meta');
                mine.setAttribute('name','viewport');
                mine.setAttribute('data-tov-viewport','1');
              }
              if(mine.parentNode!==head||head.lastChild!==mine){
                head.appendChild(mine);
              }
              var next=desired(window.__tovViewportOriginal);
              if(mine.getAttribute('content')!==next){
                mine.setAttribute('content',next);
              }
              if(forceZoom){
                var style=document.getElementById('tov-force-zoom');
                if(!style){
                  style=document.createElement('style');
                  style.id='tov-force-zoom';
                  style.textContent='html,body{touch-action:' +
                    'pan-x pan-y pinch-zoom !important;}';
                  head.appendChild(style);
                }
              }
            }
            apply();
            if(window.__tovViewportObserver){
              window.__tovViewportObserver.disconnect();
            }
            try{
              var observer=new MutationObserver(function(){apply();});
              observer.observe(document.documentElement,{
                subtree:true,childList:true,attributes:true,
                attributeFilter:['content','name']
              });
              window.__tovViewportObserver=observer;
            }catch(e){}
            if(document.readyState==='loading'){
              document.addEventListener('DOMContentLoaded',apply);
            }
          }catch(e){}
        })();
        """.trimIndent()
    }

    /** Undo the script on the live page and stop watching it. */
    val RESTORE_JS: String = """
        (function(){
          try{
            if(window.__tovViewportObserver){
              window.__tovViewportObserver.disconnect();
              window.__tovViewportObserver=null;
            }
            var style=document.getElementById('tov-force-zoom');
            if(style)style.remove();
            var mine=document.querySelector(
              'meta[name="viewport"][data-tov-viewport="1"]');
            if(mine){
              var original=window.__tovViewportOriginal;
              mine.remove();
              if(original!==undefined&&original!==null){
                var head=document.head||document.documentElement;
                if(head){
                  var m=document.createElement('meta');
                  m.setAttribute('name','viewport');
                  m.setAttribute('content',original);
                  head.appendChild(m);
                }
              }
            }
            delete window.__tovViewportOriginal;
          }catch(e){}
        })();
    """.trimIndent()
}
