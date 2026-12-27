
            (function(){try{
              ${sensitiveFunction}
              function esc(id){return (window.CSS&&CSS.escape)?CSS.escape(id):id.replace(/[^a-zA-Z0-9_-]/g,'\\$&');}
              function path(el){var parts=[];var n=el;
                while(n&&n.nodeType===1&&parts.length<8){
                  var tag=n.tagName.toLowerCase();
                  if(n.id){parts.unshift(tag+'#'+esc(n.id));break;}
                  var p=n.parentElement;
                  if(!p){parts.unshift(tag);break;}
                  var i=1,s=n;
                  while((s=s.previousElementSibling)!=null){if(s.tagName===n.tagName)i++;}
                  parts.unshift(tag+':nth-of-type('+i+')');n=p;}
                return parts.join('>');}
              var els=document.querySelectorAll(
                'input,textarea,select,[contenteditable]:not([contenteditable="false"])');
              var groups=[];
              function groupFor(el){
                var f=el.form||(el.closest?el.closest('form'):null);
                for(var i=0;i<groups.length;i++){
                  if(groups[i].form===f)return groups[i];
                }
                var g={form:f,sensitive:false,items:[]};
                groups.push(g);return g;
              }
              for(var k=0;k<els.length;k++){
                var g=groupFor(els[k]);
                if(__tovSensitive(els[k])!==null)g.sensitive=true;
                g.items.push(els[k]);
              }
              var out=[];
              for(var gi=0;gi<groups.length&&out.length<100;gi++){
                if(groups[gi].sensitive)continue;
                var items=groups[gi].items;
                for(var j=0;j<items.length&&out.length<100;j++){
                  var el=items[j];
                  if(el.isContentEditable)continue;
                  var type=(el.type||'').toLowerCase();
                  if(type==='password'||type==='hidden'||type==='file'||
                     type==='submit'||type==='button'||type==='reset'||
                     type==='image')continue;
                  var item={s:path(el)};
                  if(type==='checkbox'||type==='radio'){item.c=!!el.checked;}
                  else if(el.tagName==='SELECT'){item.v=el.value;}
                  else{if(!el.value)continue;item.v=String(el.value).slice(0,2000);}
                  out.push(item);
                }
              }
              return JSON.stringify({x:Math.round(window.scrollX||0),
                y:Math.round(window.scrollY||0),fields:out});
            }catch(e){return JSON.stringify({
              x:Math.round(window.scrollX||0),
              y:Math.round(window.scrollY||0),fields:[]});}})()
        