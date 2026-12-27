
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
