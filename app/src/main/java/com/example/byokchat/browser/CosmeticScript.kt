package com.example.byokchat.browser

/**
 * The in-page half of cosmetic filtering. Deliberately light —
 * this replaces a script that scanned the whole page up to 5,000
 * times and measured element sizes (the main scroll-jank source
 * in the 16/12/2026 browser audit):
 *
 * - Site-specific CSS and procedural rules come from the engine
 *   through the `tovCosmetic` bridge; generic rules are matched
 *   against the class/id tokens actually present in the DOM, so
 *   tens of thousands of generic selectors never enter the page.
 * - Only class/id strings cross to Kotlin; only CSS (and screened
 *   procedural rules) comes back. Caps on both sides.
 * - The MutationObserver watches childList only — never class,
 *   style or src attributes — queues newly added nodes, and the
 *   work runs idle/throttled (250 ms backing off to 2 s), scanning
 *   only the new subtrees. No element is ever measured
 *   (no getBoundingClientRect, no forced layout).
 * - Procedural support is minimal: :has-text, :upward and
 *   :min-text-length on a plain selector, with hide / :remove /
 *   :style / :remove-attr / :remove-class actions. Anything else
 *   was already screened out in [CosmeticBridge.filterProcedural]
 *   and is re-checked here after JSON.parse.
 *
 * Allowlisted sites and Cloudflare challenge pages return before
 * doing anything; the bridge re-checks both on the Kotlin side.
 */
object CosmeticScript {

    /** Document-start script for the current allowlist. */
    fun script(allowlist: Set<String>): String {
        val allowed = allowlist.joinToString(",") { host ->
            "\"" + host.lowercase().replace("\\", "").replace("\"", "") + "\""
        }
        return JS.replace("__TOV_ALLOWED__", allowed)
            .replace("__TOV_CF_CHECK__", CloudflareChallenge.JS_CHECK)
            .replace("__TOV_CF_GUARD__", CloudflareChallenge.JS_GUARD)
    }

    /**
     * Fallback for WebViews without the message-listener bridge:
     * inject the site-specific CSS only (no generic matching, no
     * procedural rules). [css] is engine output already screened by
     * [CosmeticBridge.buildHideCss].
     */
    fun fallbackScript(css: String): String {
        if (css.isEmpty()) return ""
        return """
            (function(){
              try{
                if(${CloudflareChallenge.JS_CHECK})return;
                var s=document.getElementById('tov-cosmetic');
                if(!s){
                  s=document.createElement('style');
                  s.id='tov-cosmetic';
                  (document.head||document.documentElement).appendChild(s);
                }
                s.textContent+=${jsString(css)};
              }catch(e){}
            })();
        """.trimIndent()
    }

    /** A JS string literal for [value]. */
    fun jsString(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '<' -> append("\\u003c")
                else -> append(c)
            }
        }
        append('"')
    }

    private val JS: String = """
        (function(){
          try{
            if(window.__tovCosmetic)return;
            window.__tovCosmetic=true;
            var host=location.hostname.toLowerCase();
            var allowed=[__TOV_ALLOWED__];
            for(var i=0;i<allowed.length;i++){
              var a=allowed[i].replace(/^www\./,'');
              var h=host.replace(/^www\./,'');
              if(h===a)return; // exact host (+www twin stripped), no subdomains
            }
            if(__TOV_CF_CHECK__)return;

            var bridge=null;
            var pageReady=false;
            var generichide=true;
            var procedural=[];
            var procSeen=[];
            var seenClass={};
            var seenId={};
            var seenCount=0;
            var queue=[];
            var queueOverflow=false;
            var timer=null;
            var delay=250;
            var cssLen=0;

            function styleEl(){
              var s=document.getElementById('tov-cosmetic');
              if(!s){
                s=document.createElement('style');
                s.id='tov-cosmetic';
                (document.head||document.documentElement).appendChild(s);
              }
              return s;
            }
            function addCss(css){
              if(!css||typeof css!=='string')return;
              if(cssLen+css.length>524288)return;
              cssLen+=css.length;
              styleEl().textContent+=css;
            }

            function collectFrom(root,outC,outI,budget){
              if(!root||root.nodeType!==1)return budget;
              var els=[root];
              try{
                var found=root.querySelectorAll('*');
                for(var j=0;j<found.length&&els.length<budget;j++)els.push(found[j]);
              }catch(e){}
              for(var k=0;k<els.length;k++){
                var el=els[k];
                if(seenCount>=20000)break;
                if(el.id&&!seenId[el.id]){
                  seenId[el.id]=1;seenCount++;outI.push(el.id);
                }
                var cl=el.classList;
                if(cl){
                  for(var m=0;m<cl.length;m++){
                    var token=cl[m];
                    if(token&&!seenClass[token]){
                      seenClass[token]=1;seenCount++;outC.push(token);
                    }
                  }
                }
              }
              return budget-els.length;
            }

            function sendGeneric(){
              if(generichide||!bridge)return false;
              var outC=[],outI=[];
              var budget=4000;
              if(queueOverflow){
                queueOverflow=false;
                budget=collectFrom(document.documentElement,outC,outI,budget);
              }
              var roots=queue.splice(0,48);
              for(var r=0;r<roots.length&&budget>0;r++){
                budget=collectFrom(roots[r],outC,outI,budget);
              }
              if(!outC.length&&!outI.length)return false;
              try{
                bridge.postMessage(JSON.stringify(
                  {k:'generic',u:location.href,c:outC,i:outI}));
              }catch(e){return false;}
              return true;
            }

            function hasText(el,arg){
              var text=(el.textContent||'');
              if(arg.length>2&&arg.charAt(0)==='/'){
                var last=arg.lastIndexOf('/');
                if(last>0){
                  try{
                    return new RegExp(arg.slice(1,last),arg.slice(last+1)).test(text);
                  }catch(e){return false;}
                }
              }
              return text.toLowerCase().indexOf(arg.toLowerCase())>=0;
            }

            function applyAction(el,action){
              // Never hide/remove/style the page root itself: a
              // procedural rule whose :upward climb (or plain match)
              // lands on html/body would white out the whole page
              // while the browser chrome stays visible (Duy,
              // 16/12/2026). Community rules target ad containers,
              // never the document root.
              if(!el||el===document.documentElement||el===document.body)return;
              if(!action){
                el.style.setProperty('display','none','important');
                return;
              }
              var arg=action.arg||'';
              if(action.type==='remove'){
                if(el.parentNode)el.parentNode.removeChild(el);
              }else if(action.type==='style'){
                var low=arg.toLowerCase();
                if(low.indexOf('url(')<0&&low.indexOf('expression(')<0&&
                   low.indexOf('javascript:')<0&&arg.indexOf('<')<0){
                  el.style.cssText+=';'+arg;
                }
              }else if(action.type==='remove-attr'){
                if(/^[A-Za-z0-9_-]+$/.test(arg))el.removeAttribute(arg);
              }else if(action.type==='remove-class'){
                if(/^[A-Za-z0-9_-]+$/.test(arg))el.classList.remove(arg);
              }
            }

            function runProcedural(){
              for(var idx=0;idx<procedural.length;idx++){
                var rule=procedural[idx];
                var seen=procSeen[idx];
                var matches;
                try{matches=document.querySelectorAll(rule.css);}
                catch(e){continue;}
                var count=Math.min(matches.length,200);
                for(var n=0;n<count;n++){
                  var el=matches[n];
                  if(seen.has(el))continue;
                  seen.add(el);
                  var target=el;
                  var ok=true;
                  for(var o=0;o<rule.ops.length;o++){
                    var op=rule.ops[o];
                    if(op.type==='has-text'){
                      if(!hasText(target,op.arg)){ok=false;break;}
                    }else if(op.type==='min-text-length'){
                      var min=parseInt(op.arg,10);
                      if(isNaN(min)||(target.textContent||'').length<min){
                        ok=false;break;
                      }
                    }else if(op.type==='upward'){
                      var levels=parseInt(op.arg,10);
                      if(!isNaN(levels)&&String(levels)===String(op.arg).trim()){
                        for(var up=0;up<levels&&target.parentElement&&
                            target.parentElement!==document.body&&
                            target.parentElement!==document.documentElement;up++){
                          target=target.parentElement;
                        }
                      }else if(target.parentElement){
                        var anc=null;
                        try{anc=target.parentElement.closest(op.arg);}
                        catch(e){anc=null;}
                        if(!anc){ok=false;break;}
                        target=anc;
                      }else{ok=false;break;}
                    }else{ok=false;break;}
                  }
                  if(ok&&target)applyAction(target,rule.action);
                }
              }
            }

            function flush(){
              timer=null;
              var hadNew=false;
              try{hadNew=sendGeneric();}catch(e){}
              try{runProcedural();}catch(e){}
              delay=hadNew?250:Math.min(delay*2,2000);
              if(queue.length)schedule();
            }
            function schedule(){
              if(timer||!pageReady)return;
              timer=setTimeout(function(){
                if(window.requestIdleCallback){
                  requestIdleCallback(function(){flush();},{timeout:1000});
                }else{
                  flush();
                }
              },delay);
            }

            try{
              var mo=new MutationObserver(function(records){
                for(var r=0;r<records.length;r++){
                  var added=records[r].addedNodes;
                  for(var a=0;a<added.length;a++){
                    if(added[a].nodeType===1){
                      if(queue.length<512)queue.push(added[a]);
                      else queueOverflow=true;
                    }
                  }
                }
                if(queue.length||queueOverflow)schedule();
              });
              mo.observe(document.documentElement,{subtree:true,childList:true});
            }catch(e){}

            function onReply(data){
              var msg;
              try{msg=JSON.parse(data);}catch(e){return;}
              if(!msg)return;
              if(msg.k==='generic'){
                addCss(msg.css);
                return;
              }
              if(msg.k!=='page')return;
              if(!msg.ready){
                retryPage();
                return;
              }
              pageReady=true;
              generichide=!!msg.generichide;
              addCss(msg.css);
              procedural=[];
              procSeen=[];
              var rules=msg.procedural||[];
              for(var p=0;p<rules.length&&p<800;p++){
                try{
                  var parsed=JSON.parse(rules[p]);
                  var ops=parsed.selector||[];
                  if(!ops.length||ops[0].type!=='css-selector')continue;
                  procedural.push({
                    css:ops[0].arg,
                    ops:ops.slice(1),
                    action:parsed.action||null
                  });
                  procSeen.push(new WeakSet());
                }catch(e){}
              }
              if(!generichide){
                queueOverflow=true;
              }
              delay=250;
              schedule();
              try{runProcedural();}catch(e){}
            }

            var attempts=0;
            function retryPage(){
              if(pageReady||attempts>=12)return;
              attempts++;
              setTimeout(requestPage,Math.min(250*Math.pow(2,attempts),4000));
            }
            function requestPage(){
              if(pageReady)return;
              if(!bridge){
                bridge=window.tovCosmetic||null;
                if(bridge){
                  try{
                    bridge.onmessage=function(event){onReply(event.data);};
                  }catch(e){}
                }
              }
              if(!bridge){
                retryPage();
                return;
              }
              try{
                bridge.postMessage(JSON.stringify({k:'page',u:location.href}));
              }catch(e){
                retryPage();
              }
            }
            requestPage();
            __TOV_CF_GUARD__
          }catch(e){}
        })();
    """.trimIndent()
}
