(function(){
  var els=document.querySelectorAll('[data-tov-pick-id]');
  els.forEach(function(el){el.style.outline='';el.removeAttribute('data-tov-pick-id');});
  window.__tovPicked=[]; return 'ok';
})()