
        (function() {
          if (window.__tovFilePickHook) return 'already';
          window.__tovFilePickHook = true;
          function pathOf(el) {
            var parts = [];
            var n = el;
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
          document.addEventListener('click', function(e) {
            try {
              var t = (e.composedPath && e.composedPath()[0]) || e.target;
              var input = null;
              if (t && t.tagName === 'INPUT' &&
                  (t.getAttribute('type') || '').toLowerCase() === 'file') {
                input = t;
              } else if (t && t.closest) {
                var lab = t.closest('label');
                if (lab) {
                  input = lab.control ||
                    (lab.htmlFor ? document.getElementById(lab.htmlFor) : null);
                  if (input && (input.tagName !== 'INPUT' ||
                      (input.getAttribute('type') || '').toLowerCase() !== 'file')) {
                    input = null;
                  }
                }
              }
              if (input) window.__tovPendingFileInput = pathOf(input);
            } catch (err) {}
          }, true);
          return 'installed';
        })()
    