
(function(){
  var el=window.__tovBgMediaEl;
  if(!el||!document.contains(el)){
    el=[].slice.call(document.querySelectorAll('video,audio'))
      .filter(function(e){return !e.ended&&(e.currentTime>0||!e.paused);})[0]||null;
    window.__tovBgMediaEl=el;
  }
  if(!el) return 'no-media';
  ${seek}${action}
  return 'ok';
})()
