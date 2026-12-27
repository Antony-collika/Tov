
            (function(){
              var t = document.activeElement;
              if (!t || t === document.body) return 'no-focus';
              var tag = (t.tagName || '').toLowerCase();
              var editable = t.isContentEditable || tag === 'textarea' ||
                (tag === 'input' && ['text','search','email','url','tel','password',''].indexOf((t.type||'').toLowerCase()) >= 0);
              if (!editable) return 'no-focus';
              function valueOf(el){
                if (el.isContentEditable) return (el.innerText || el.textContent || '').trim();
                return (el.value || '').trim();
              }
              var before = valueOf(t);
              ['keydown','keypress','keyup'].forEach(function(type){
                t.dispatchEvent(new KeyboardEvent(type,{
                  key:'Enter', code:'Enter', keyCode:13, which:13,
                  bubbles:true, cancelable:true
                }));
              });
              if (before && !valueOf(t)) return 'sent-by-enter';
              var form = t.form || (t.closest ? t.closest('form') : null);
              if (form) {
                if (form.requestSubmit) form.requestSubmit(); else form.submit();
                return 'submitted';
              }
              function labelOf(el){
                return ((el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title'))) ||
                  el.innerText || el.textContent || el.value || '')
                  .replace(/\s+/g,' ').trim().toLowerCase();
              }
              function isSend(el){
                if (!el || el.disabled) return false;
                if (el.getAttribute && el.getAttribute('aria-disabled') === 'true') return false;
                var r = el.getBoundingClientRect();
                if (r.width <= 0 || r.height <= 0) return false;
                var st = window.getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden') return false;
                if ((el.type || '').toLowerCase() === 'submit') return true;
                var label = labelOf(el);
                return label === 'send' || label === 'send message' ||
                  label === 'submit' || label.indexOf('send ') === 0 ||
                  label === 'gửi' || label === 'gửi tin nhắn';
              }
              var selector = 'button, [role="button"], input[type="submit"], input[type="button"]';
              var node = t;
              for (var depth = 0; depth < 8 && node; depth++) {
                node = node.parentElement;
                if (!node || !node.querySelectorAll) break;
                var near = node.querySelectorAll(selector);
                for (var i = 0; i < near.length; i++) {
                  if (isSend(near[i])) { near[i].click(); return 'clicked-send'; }
                }
              }
              var all = document.querySelectorAll(selector);
              var found = null, count = 0;
              for (var j = 0; j < all.length; j++) {
                if (isSend(all[j])) { found = all[j]; count++; }
              }
              if (count === 1 && found) { found.click(); return 'clicked-send'; }
              return 'no-send';
            })()
        