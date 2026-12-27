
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
    