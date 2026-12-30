(function(){
  try{
    var selection=window.getSelection();
    if(selection&&document.body){
      selection.removeAllRanges();
      selection.selectAllChildren(document.body);
      return 'selected';
    }
  }catch(e){}
  return 'none';
})()
