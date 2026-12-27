
(function(){
  if(window.__tovMediaSignal) return;
  window.__tovMediaSignal=true;
  var send=function(v){try{if(window.tovMedia)window.tovMedia.postMessage(v);}catch(e){}};
  document.addEventListener('playing',function(){send('playing');},true);
  document.addEventListener('play',function(){send('playing');},true);
  document.addEventListener('pause',function(){send('stopped');},true);
  document.addEventListener('ended',function(){send('stopped');},true);
  document.addEventListener('emptied',function(){send('stopped');},true);
  document.addEventListener('loadedmetadata',function(e){
    if(e.target&&!e.target.paused)send('metadata');
  },true);
})()
