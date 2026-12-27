
        (function(){try{
          var fs=document.fullscreenElement||document.webkitFullscreenElement||null;
          var v=null;
          if(fs){v=(fs.tagName==='VIDEO')?fs:(fs.querySelector?fs.querySelector('video'):null);}
          if(fs&&!v)return JSON.stringify({kind:'other',w:0,h:0,playing:false,ended:false,requested:false});
          if(!v){
            var vs=document.querySelectorAll('video');
            var bestArea=0;
            for(var i=0;i<vs.length;i++){
              var c=vs[i];
              var r=c.getBoundingClientRect();
              if(r.width<40||r.height<40)continue;
              if(r.bottom<0||r.top>window.innerHeight)continue;
              var area=r.width*r.height;
              if(!c.paused&&!c.ended)area=area*4;
              if(area>bestArea){bestArea=area;v=c;}
            }
          }
          if(!v)return JSON.stringify({kind:fs?'other':'none',w:0,h:0,playing:false,ended:false,requested:false});
          return JSON.stringify({kind:'video',w:v.videoWidth||0,h:v.videoHeight||0,playing:!v.paused&&!v.ended,ended:!!v.ended,requested:false});
        }catch(e){return JSON.stringify({kind:'none',w:0,h:0,playing:false,ended:false,requested:false});}})()
    