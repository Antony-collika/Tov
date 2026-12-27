package com.example.byokchat.ui

import com.example.byokchat.browser.PickedElement
import org.json.JSONArray
import org.json.JSONObject

internal data class BriefTarget(
    val preview: String,
    val imagePath: String?,
    val url: String,
    val tabIdentity: String = "",
    val fullContent: Boolean = false,
)

internal const val SELECT_INSTALL_JS = """(function(){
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
})()"""

internal const val SELECT_READ_JS = "(function(){return JSON.stringify(window.__tovPicked || []);})()"
internal const val SELECT_STOP_JS = "window.__tovSelect=false; 'ok'"
internal const val SELECT_CLEAR_JS = """(function(){
  var els=document.querySelectorAll('[data-tov-pick-id]');
  els.forEach(function(el){el.style.outline='';el.removeAttribute('data-tov-pick-id');});
  window.__tovPicked=[]; return 'ok';
})()"""

internal const val FOCUS_READ_JS = """(function(){
  var el = document.activeElement;
  function editable(e){
    if (!e || !e.tagName) return false;
    if (e.isContentEditable) return true;
    var t = e.tagName.toLowerCase();
    if (t === 'textarea') return !e.disabled && !e.readOnly;
    if (t !== 'input') return false;
    var type = (e.getAttribute('type') || 'text').toLowerCase();
    var ok = ['text','search','email','password','tel','url','number','date','time','datetime-local','month','week'];
    return ok.indexOf(type) >= 0 && !e.disabled && !e.readOnly;
  }
  if (!editable(el)) return JSON.stringify({focused:false});
  window.__tovPasteEl = el;
  return JSON.stringify({focused:true});
})()"""

internal fun pasteInsertJs(text: String): String =
    "(function(){var el=window.__tovPasteEl||document.activeElement;" +
        "if(!el)return 'no';" +
        "try{el.focus();}catch(e){}" +
        "var t=" + JSONObject.quote(text) + ";" +
        "var done=false;" +
        "try{done=document.execCommand('insertText',false,t);}catch(e){}" +
        "if(!done){" +
        "if(typeof el.setRangeText==='function'&&typeof el.selectionStart==='number'){" +
        "el.setRangeText(t,el.selectionStart,el.selectionEnd,'end');}" +
        "else if(el.isContentEditable){document.execCommand('insertText',false,t);}" +
        "else if('value' in el){el.value=(el.value||'')+t;}" +
        "}" +
        "try{el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertFromPaste',data:t}));}catch(e){" +
        "el.dispatchEvent(new Event('input',{bubbles:true}));}" +
        "el.dispatchEvent(new Event('change',{bubbles:true}));" +
        "return 'ok';})()"

internal fun parseFocusedField(json: String): Boolean = runCatching {
    JSONObject(json).optBoolean("focused")
}.getOrDefault(false)

internal fun parseSelected(json: String): List<PickedElement> {
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PickedElement(
                id = o.optString("id"),
                tag = o.optString("tag"),
                role = o.optString("role"),
                label = o.optString("label"),
                text = o.optString("text"),
                selector = o.optString("selector"),
                occurrence = o.optInt("occurrence", 0),
                pattern = o.optString("pattern"),
                href = o.optString("href"),
            )
        }
    }.getOrDefault(emptyList())
}
