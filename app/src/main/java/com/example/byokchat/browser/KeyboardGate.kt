package com.example.byokchat.browser

object KeyboardLockPolicy {
    fun isLocked(
        ownership: BrowserOwnership,
        tabId: String,
        agentTabId: String?,
    ): Boolean =
        tabId == agentTabId && (
            ownership == BrowserOwnership.AgentDriving ||
                ownership == BrowserOwnership.CheckingChanges
            )
}

class AgentKeyboardGate {
    @Volatile
    private var locked: Boolean = false

    @Volatile
    private var agentActionActive: Boolean = false

    @Synchronized
    fun setLocked(value: Boolean): Boolean {
        val wasSuppressed = isSuppressed()
        locked = value
        if (!value) agentActionActive = false
        return value && !wasSuppressed
    }

    @Synchronized
    fun beginAgentAction(): Boolean {
        val wasSuppressed = isSuppressed()
        agentActionActive = true
        return !wasSuppressed
    }

    fun isLocked(): Boolean = locked

    fun isSuppressed(): Boolean = locked || agentActionActive

    @Synchronized
    fun onRealUserTouch(): Boolean {
        if (locked) return false
        agentActionActive = false
        return true
    }

    fun onForwardedTouch(): Boolean = false
}

object EditableHit {
    fun js(fx: Float, fy: Float): String = """
        (function(){
          function editable(el){
            while(el){
              var tag=(el.tagName||'').toUpperCase();
              var role=((el.getAttribute&&el.getAttribute('role'))||'').toLowerCase();
              if(el.isContentEditable)return true;
              if(role==='searchbox'||role==='textbox')return true;
              if(tag==='TEXTAREA')return true;
              if(tag==='INPUT'){
                var t=(el.type||'text').toLowerCase();
                if(['text','search','url','email','tel','number','password','date','time','datetime-local','month','week'].indexOf(t)>=0)return true;
                return false;
              }
              el=el.parentElement||(el.getRootNode&&el.getRootNode().host)||null;
            }
            return false;
          }
          function deepActive(root){
            var el=root.activeElement;
            while(el&&el.shadowRoot&&el.shadowRoot.activeElement){
              el=el.shadowRoot.activeElement;
            }
            return el;
          }
          function hitAt(root,x,y,depth){
            if(depth>6||!root||!root.elementFromPoint)return null;
            var el=root.elementFromPoint(x,y);
            if(!el)return null;
            if(el.shadowRoot){
              var inner=hitAt(el.shadowRoot,x,y,depth+1);
              if(inner)return inner;
            }
            var tag=(el.tagName||'').toUpperCase();
            if(tag==='IFRAME'||tag==='FRAME'){
              try{
                var doc=el.contentDocument;
                if(doc){
                  var r=el.getBoundingClientRect();
                  var innerFrame=hitAt(doc,x-r.left,y-r.top,depth+1);
                  if(innerFrame)return innerFrame;
                  var frameActive=deepActive(doc);
                  if(frameActive&&editable(frameActive))return frameActive;
                }
              }catch(e){}
              return el;
            }
            return el;
          }
          try{
            var vv=window.visualViewport;
            var px=(vv?vv.offsetLeft:0)+$fx*(vv?vv.width:window.innerWidth);
            var py=(vv?vv.offsetTop:0)+$fy*(vv?vv.height:window.innerHeight);
            var hit=hitAt(document,px,py,0);
            if(hit&&editable(hit))return 'editable';
            return 'other';
          }catch(e){return 'other';}
        })()
    """.trimIndent()
}
