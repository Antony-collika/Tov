package com.example.byokchat.browser

object MutedAutoplay {

    const val INSTALL_JS = """
(function(){
  try{
    var state=window.__tovMutedAutoplay;
    if(state){state.on=true;return;}
    state={on:true,gestured:false,forced:[]};
    window.__tovMutedAutoplay=state;
    var forced=state.forced;
    var watched=(typeof WeakSet!=='undefined')?new WeakSet():null;
    function isMedia(el){
      return !!el&&(el.tagName==='VIDEO'||el.tagName==='AUDIO');
    }
    function audible(el){return !el.muted&&el.volume>0;}
    function hasActivation(){
      try{
        return !!(navigator.userActivation&&navigator.userActivation.hasBeenActive);
      }catch(e){return false;}
    }
    function guard(el){
      if(!state.on||state.gestured||!isMedia(el))return;
      if(hasActivation()){state.gestured=true;return;}
      if(!audible(el))return;
      try{el.muted=true;}catch(e){}
      if(forced.indexOf(el)<0)forced.push(el);
      if(watched&&!watched.has(el)){
        watched.add(el);
        el.addEventListener('volumechange',function(){
          if(!state.on||state.gestured)return;
          if(hasActivation()){state.gestured=true;return;}
          if(!el.paused&&audible(el)){
            try{el.muted=true;}catch(e){}
          }
        });
      }
    }
    try{
      var proto=window.HTMLMediaElement&&window.HTMLMediaElement.prototype;
      if(proto&&proto.play&&!proto.__tovPlayWrapped){
        var originalPlay=proto.play;
        proto.play=function(){
          guard(this);
          return originalPlay.apply(this,arguments);
        };
        proto.__tovPlayWrapped=true;
      }
    }catch(e){}
    document.addEventListener('play',function(e){guard(e.target);},true);
    document.addEventListener('playing',function(e){guard(e.target);},true);
    document.addEventListener('volumechange',function(e){
      var el=e.target;
      if(isMedia(el)&&!el.paused)guard(el);
    },true);
    var gesture=function(){state.gestured=true;};
    ['pointerdown','touchstart','mousedown','keydown'].forEach(function(type){
      window.addEventListener(type,gesture,true);
    });
  }catch(e){}
})()
"""

    const val DISABLE_JS = """
(function(){
  try{
    var state=window.__tovMutedAutoplay;
    if(!state)return;
    state.on=false;
    var forced=state.forced||[];
    var restore=forced.slice();
    forced.length=0;
    for(var i=0;i<restore.length;i++){
      try{if(restore[i].muted)restore[i].muted=false;}catch(e){}
    }
  }catch(e){}
})()
"""

    const val GESTURE_JS = """
(function(){
  try{
    if(window.__tovMutedAutoplay)window.__tovMutedAutoplay.gestured=true;
  }catch(e){}
})()
"""

    fun scriptFor(policy: MediaAutoplayPolicy): String = when (policy) {
        MediaAutoplayPolicy.MUTED_ONLY -> INSTALL_JS
        MediaAutoplayPolicy.SOUND_ALLOWED -> DISABLE_JS
    }
}
