
        (function(){
          var started=Date.now();
          function check(){
            try{
              if(${cloudflareCheck}){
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
    