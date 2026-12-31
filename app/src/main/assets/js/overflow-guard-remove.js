
        (function(){
          try{
            window.__tovOverflowGuard=false;
            window.__tovOverflowGuardState=null;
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
    