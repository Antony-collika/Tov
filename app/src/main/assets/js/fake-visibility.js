
(function(on){
  if(!window.__tovFakeVis){
    var state={on:false};
    window.__tovFakeVis=state;
    var proto=Object.getPrototypeOf(document);
    var hiddenDesc=Object.getOwnPropertyDescriptor(proto,'hidden');
    var visDesc=Object.getOwnPropertyDescriptor(proto,'visibilityState');
    var realHasFocus=document.hasFocus.bind(document);
    try{Object.defineProperty(document,'hidden',{configurable:true,get:function(){
      return state.on?false:(hiddenDesc&&hiddenDesc.get?hiddenDesc.get.call(document):false);
    }});}catch(e){}
    try{Object.defineProperty(document,'visibilityState',{configurable:true,get:function(){
      return state.on?'visible':(visDesc&&visDesc.get?visDesc.get.call(document):'visible');
    }});}catch(e){}
    try{document.hasFocus=function(){return state.on?true:realHasFocus();};}catch(e){}
    var swallow=function(e){if(state.on){e.stopImmediatePropagation();}};
    document.addEventListener('visibilitychange',swallow,true);
    window.addEventListener('visibilitychange',swallow,true);
  }
  window.__tovFakeVis.on=on;
  if(on){try{document.dispatchEvent(new Event('visibilitychange'));}catch(e){}}
  return 'ok';
})(${on})
