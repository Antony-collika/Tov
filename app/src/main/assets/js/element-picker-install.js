(function(){
  if (window.__tovPickInstalled) { window.__tovSelect = true; return 'ok'; }
  window.__tovPickInstalled = true;
  window.__tovSelect = true;
  window.__tovPicked = [];
  window.__tovPickSeq = 0;
  function selPath(el) {
    var parts = [], n = el;
    while (n && n.nodeType === 1 && parts.length < 12) {
      var tag = n.tagName.toLowerCase();
      if (n.id) { parts.unshift(tag + '#' + n.id); break; }
      var i = 1, sib = n.previousElementSibling;
      while (sib) { if (sib.tagName === n.tagName) i++; sib = sib.previousElementSibling; }
      parts.unshift(tag + ':nth-of-type(' + i + ')');
      n = n.parentElement;
    }
    return parts.join(' > ');
  }
  function patternOf(el) {
    var parts = [], n = el;
    while (n && n.nodeType === 1 && parts.length < 8) {
      var tag = n.tagName.toLowerCase();
      var cls = (typeof n.className === 'string' ? n.className : '').split(/\s+/)
        .filter(function(c){ return /^[A-Za-z_-][A-Za-z0-9_-]*$/.test(c); }).slice(0, 3);
      parts.unshift(cls.length ? tag + '.' + cls.join('.') : tag);
      n = n.parentElement;
    }
    return parts.join(' > ');
  }
  function roleOf(el) {
    if (el.getAttribute('role')) return el.getAttribute('role').toLowerCase();
    var tag = el.tagName.toLowerCase();
    if (tag === 'a') return 'link';
    if (tag === 'button') return 'button';
    if (tag === 'select') return 'combobox';
    if (tag === 'textarea' || el.isContentEditable) return 'textbox';
    if (tag === 'input') {
      var t = (el.getAttribute('type') || 'text').toLowerCase();
      if (t === 'checkbox' || t === 'radio') return t;
      if (t === 'submit' || t === 'button') return 'button';
      return 'textbox';
    }
    if (/^h[1-6]$/.test(tag)) return 'heading';
    if (tag === 'img') return 'img';
    return '';
  }
  document.addEventListener('click', function(e){
    if (!window.__tovSelect) return;
    e.preventDefault(); e.stopPropagation();
    var el = e.target;
    if (!el || !el.tagName) return;
    var id = el.getAttribute('data-tov-pick-id');
    if (id) {
      el.style.outline = '';
      el.removeAttribute('data-tov-pick-id');
      window.__tovPicked = window.__tovPicked.filter(function(p){ return p.id !== id; });
      return;
    }
    window.__tovPickSeq += 1;
    id = 'p' + window.__tovPickSeq;
    el.setAttribute('data-tov-pick-id', id);
    el.style.outline = '3px solid #1a73e8';
    var label = el.getAttribute('aria-label') || el.getAttribute('alt') || el.getAttribute('title') || '';
    var text = el.innerText || '';
    var selector = selPath(el);
    var occurrence = 0;
    try {
      var same = document.querySelectorAll(selector);
      for (var k = 0; k < same.length; k++) { if (same[k] === el) { occurrence = k; break; } }
    } catch (err) {}
    var link = el.closest ? el.closest('a[href]') : null;
    window.__tovPicked.push({id: id, tag: el.tagName.toLowerCase(), role: roleOf(el),
      label: label, text: text, selector: selector, occurrence: occurrence,
      pattern: patternOf(el), href: link ? link.href : ''});
  }, true);
  return 'ok';
})()