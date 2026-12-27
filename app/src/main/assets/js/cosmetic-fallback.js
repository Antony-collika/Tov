
            (function(){
              try{
                if(${cloudflareCheck})return;
                var s=document.getElementById('tov-cosmetic');
                if(!s){
                  s=document.createElement('style');
                  s.id='tov-cosmetic';
                  (document.head||document.documentElement).appendChild(s);
                }
                s.textContent+=${css};
              }catch(e){}
            })();
        