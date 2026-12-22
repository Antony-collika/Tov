package com.example.byokchat.browser

/**
 * Chrome/Firefox viewport conventions (22/12/2026).
 *
 * Desktop site is not only a desktop user agent: both browsers
 * also force a 980 CSS px layout viewport, otherwise a responsive
 * page still reads a phone-width viewport and keeps its mobile
 * layout. Force-enable-zoom removes the page's own zoom ban
 * (`user-scalable=no`, a low `maximum-scale`) from its viewport
 * declaration, like Chrome's accessibility option and Firefox's
 * "Zoom on all web sites".
 *
 * One document-start script owns the meta viewport so the two
 * choices never fight. It remembers the page's original
 * declaration and restores it when both choices are off, and it
 * watches for a single-page app rewriting the declaration.
 */
object BrowserViewport {

    const val DESKTOP_WIDTH_PX = 980

    /** True when a document-start script is needed at all. */
    fun needsScript(desktopSite: Boolean, forceEnableZoom: Boolean): Boolean =
        desktopSite || forceEnableZoom

    /**
     * A new-tab link the user really tapped opens in front, on
     * every tab kind including With AI. Only agent gestures and
     * non-gesture pop-ups stay in the background.
     */
    fun popupForeground(userGesture: Boolean, agentGesture: Boolean): Boolean =
        userGesture && !agentGesture

    fun script(desktopSite: Boolean, forceEnableZoom: Boolean): String {
        if (!needsScript(desktopSite, forceEnableZoom)) return RESTORE_JS
        val desktop = if (desktopSite) "true" else "false"
        val forceZoom = if (forceEnableZoom) "true" else "false"
        return """
        (function(){
          try{
            var desktop=$desktop;
            var forceZoom=$forceZoom;
            function meta(){
              return document.querySelector('meta[name="viewport"]');
            }
            function remember(m){
              if(window.__tovViewportOriginal===undefined){
                window.__tovViewportOriginal=m?m.getAttribute('content'):null;
                window.__tovViewportCreated=!m;
              }
            }
            function desired(original){
              if(desktop)return 'width=$DESKTOP_WIDTH_PX';
              var parts=(original||'width=device-width, initial-scale=1')
                .split(',').map(function(p){return p.trim();})
                .filter(function(p){
                  if(!p)return false;
                  var kv=p.split('=');
                  var key=(kv[0]||'').trim().toLowerCase();
                  var value=(kv[1]||'').trim().toLowerCase();
                  if(key==='user-scalable'&&
                     (value==='no'||value==='0'))return false;
                  if(key==='maximum-scale'){
                    var n=parseFloat(value);
                    if(!isNaN(n)&&n<5)return false;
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
              var m=meta();
              remember(m);
              if(!m){
                m=document.createElement('meta');
                m.setAttribute('name','viewport');
                head.appendChild(m);
              }
              var next=desired(window.__tovViewportOriginal);
              if(m.getAttribute('content')!==next){
                m.setAttribute('content',next);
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
            var m=document.querySelector('meta[name="viewport"]');
            if(m&&window.__tovViewportOriginal!==undefined){
              if(window.__tovViewportCreated){
                m.remove();
              }else if(window.__tovViewportOriginal===null){
                m.removeAttribute('content');
              }else{
                m.setAttribute('content',window.__tovViewportOriginal);
              }
            }
            delete window.__tovViewportOriginal;
            delete window.__tovViewportCreated;
          }catch(e){}
        })();
    """.trimIndent()
}
