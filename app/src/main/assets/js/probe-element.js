
        (function(){${resolveJs} var el=__tovResolve(${selector});
          if(!el) return JSON.stringify({state:'not-found'});
          if(el.disabled) return JSON.stringify({state:'disabled'});
          var isMedia=(el.tagName==='VIDEO'||el.tagName==='AUDIO');
          if(isMedia) return JSON.stringify({state:(!el.paused&&!el.muted)?'media-playing':'media-gated'});
          var r=el.getBoundingClientRect();
          var vv=window.visualViewport;
          var vw=vv?vv.width:window.innerWidth, vh=vv?vv.height:window.innerHeight;
          var vox=vv?vv.offsetLeft:0, voy=vv?vv.offsetTop:0;
          var cx=r.x+r.width/2, cy=r.y+r.height/2;
          var obscured=false;
          if(cx>=vox&&cx<vox+vw&&cy>=voy&&cy<voy+vh){
            var hit=document.elementFromPoint(cx,cy);
            obscured=!!hit&&hit!==el&&!el.contains(hit)&&!hit.contains(el);
          }
          var sticky=false, node=el;
          while(node&&node!==document.body){
            var pos=window.getComputedStyle(node).position;
            if(pos==='fixed'||pos==='sticky'){sticky=true;break;}
            node=node.parentElement;
          }
          return JSON.stringify({state:'ok',x:r.x,y:r.y,w:r.width,h:r.height,
            vox:vox,voy:voy,vw:vw,vh:vh,obscured:obscured,sticky:sticky});
        })()
    