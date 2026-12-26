package com.example.byokchat.browser

object BrowserViewport {

    const val DESKTOP_WIDTH_PX = 980

    fun needsScript(desktopSite: Boolean, forceEnableZoom: Boolean): Boolean =
        desktopSite || forceEnableZoom

    fun popupForeground(userGesture: Boolean, agentGesture: Boolean): Boolean =
        userGesture && !agentGesture

    fun popupLayoutReady(
        layoutReady: Boolean,
        loading: Boolean,
        url: String,
        hasError: Boolean,
    ): Boolean = layoutReady || hasError ||
        (!loading && url.isNotBlank() && url != "about:blank")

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
