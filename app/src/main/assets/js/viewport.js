
        (function(){
          try{
            var desktop=${desktop};
            var forceZoom=${forceZoom};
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
                return 'width=${desktopWidthPx}' +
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
        