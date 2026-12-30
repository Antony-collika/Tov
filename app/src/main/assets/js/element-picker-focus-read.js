(function(){
  var el = document.activeElement;
  function editable(e){
    if (!e || !e.tagName) return false;
    if (e.isContentEditable) return true;
    var role = ((e.getAttribute && e.getAttribute('role')) || '').toLowerCase();
    if (role === 'textbox' || role === 'searchbox') return true;
    var t = e.tagName.toLowerCase();
    if (t === 'textarea') return !e.disabled && !e.readOnly;
    if (t !== 'input') return false;
    var type = (e.getAttribute('type') || 'text').toLowerCase();
    var ok = ['text','search','email','password','tel','url','number','date','time','datetime-local','month','week'];
    return ok.indexOf(type) >= 0 && !e.disabled && !e.readOnly;
  }
  var tag = el && el.tagName ? el.tagName.toLowerCase() : '';
  if (tag === 'iframe' || tag === 'frame') {
    return JSON.stringify({focused:true});
  }
  if (!editable(el)) return JSON.stringify({focused:false});
  return JSON.stringify({focused:true});
})()