package com.example.byokchat.browser

/**
 * Chrome-like muted autoplay (audit 16/12/2026).
 *
 * WebView's mediaPlaybackRequiresUserGesture cannot express
 * Chrome's rule (muted may start, sound needs a gesture), so the
 * flag stays off and this light, event-based script enforces
 * [MediaAutoplayPolicy.MUTED_ONLY] in the page:
 *
 *  - HTMLMediaElement.play() is wrapped so an audible element is
 *    muted BEFORE playback starts (also catches detached
 *    `new Audio()` elements no document listener would see), and
 *    capture-phase play/playing listeners cover the autoplay
 *    attribute and play() calls that bypass the wrapper.
 *  - A page that unmutes a playing element before any gesture is
 *    re-muted (volumechange), so "start muted, unmute a tick
 *    later" cannot blast sound either.
 *  - The first real gesture (pointer/touch/mouse/key, or the
 *    document already having user activation) ends the guard for
 *    that document. Nothing is unmuted for the user: from there
 *    the page's own controls own the sound, like Chrome.
 *  - Notification / media-key resume counts as a gesture:
 *    [GESTURE_JS] is evaluated before those play() calls.
 *
 * No polling, no layout reads, no observers: a handful of
 * capture listeners and one prototype wrap, installed once per
 * document at document start. Turning the policy to
 * SOUND_ALLOWED (Video autoplay on, or an AI-collab tab) flips
 * the in-page flag off, removes the document-start handler and
 * unmutes exactly the elements the guard itself forced muted —
 * flipping the flag alone left an already-muted video muted
 * forever (Duy, 16/12/2026: AI opens YouTube while he watches
 * the Browser and it stays muted). Elements the page or the
 * user muted on their own are never touched.
 * Known limit: WebAudio (AudioContext) is not guarded — wrapping
 * it risks breaking players/games, and media elements are where
 * page sound overwhelmingly lives.
 */
object MutedAutoplay {

    /** Install (or re-enable) the guard in the current document. */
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

    /**
     * Policy switched to sound-allowed: guard off in this document
     * and every element the guard forced muted gets its sound
     * back. Only those elements — a mute the page or user chose
     * is not ours to undo.
     */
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

    /** A user gesture happened outside the page (notification, media key). */
    const val GESTURE_JS = """
(function(){
  try{
    if(window.__tovMutedAutoplay)window.__tovMutedAutoplay.gestured=true;
  }catch(e){}
})()
"""

    /** Script to evaluate on a live page when the policy changes. */
    fun scriptFor(policy: MediaAutoplayPolicy): String = when (policy) {
        MediaAutoplayPolicy.MUTED_ONLY -> INSTALL_JS
        MediaAutoplayPolicy.SOUND_ALLOWED -> DISABLE_JS
    }
}
