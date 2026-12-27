
(function(){
  var els=[].slice.call(document.querySelectorAll('video,audio'));
  var best=null,bestScore=-1;
  els.forEach(function(el){
    if(el.ended) return;
    var started = el.currentTime>0 || !el.paused;
    if(!started) return;
    var score=(el.paused?0:100000)+((el.videoWidth||0)*(el.videoHeight||0))/1000;
    if(score>bestScore){bestScore=score;best=el;}
  });
  if(!best) return JSON.stringify(null);
  window.__tovBgMediaEl=best;
  if(!best.paused) window.__tovBgPlayError=null;
  var md=(navigator.mediaSession&&navigator.mediaSession.metadata)||null;
  return JSON.stringify({
    playing:!best.paused&&!best.ended,
    title:(md&&md.title)||document.title||'',
    artist:(md&&md.artist)||'',
    position:best.currentTime||0,
    duration:(best.duration&&isFinite(best.duration))?best.duration:null,
    hasMetadata:!!md,
    playError:window.__tovBgPlayError||null
  });
})()
