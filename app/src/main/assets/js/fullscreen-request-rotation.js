
        (function(){try{
          var vs=document.querySelectorAll('video');
          var v=null;var bestArea=0;
          for(var i=0;i<vs.length;i++){
            var c=vs[i];
            if(c.paused||c.ended)continue;
            var r=c.getBoundingClientRect();
            if(r.width<40||r.height<40)continue;
            if(r.bottom<0||r.top>window.innerHeight)continue;
            var area=r.width*r.height;
            if(area>bestArea){bestArea=area;v=c;}
          }
          if(!v)return JSON.stringify({kind:'none',w:0,h:0,playing:false,ended:false,requested:false});
          var target=v;
          var vr=v.getBoundingClientRect();
          var node=v.parentElement;
          while(node&&node!==document.body&&node!==document.documentElement){
            var nr=node.getBoundingClientRect();
            if(nr.width<=0||nr.height<=0)break;
            if(Math.abs(nr.width-vr.width)>vr.width*0.04)break;
            if(Math.abs(nr.height-vr.height)>vr.height*0.08)break;
            target=node;
            node=node.parentElement;
          }
          try{v.scrollIntoView({block:'start'});}catch(e4){}
          var requested=false;
          try{
            if(target.requestFullscreen){var p=target.requestFullscreen();if(p&&p.catch)p.catch(function(){});requested=true;}
            else if(target.webkitRequestFullscreen){target.webkitRequestFullscreen();requested=true;}
            else if(v.webkitEnterFullscreen){v.webkitEnterFullscreen();requested=true;}
          }catch(e2){requested=false;}
          return JSON.stringify({kind:'video',w:v.videoWidth||0,h:v.videoHeight||0,playing:true,ended:false,requested:requested});
        }catch(e){return JSON.stringify({kind:'none',w:0,h:0,playing:false,ended:false,requested:false});}})()
    