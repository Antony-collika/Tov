
        (function(){${resolveJs} var el=__tovResolve(${selector});
          if (!el) return JSON.stringify({exists:false});
          var isFile = el.tagName === 'INPUT' &&
            (el.getAttribute('type') || '').toLowerCase() === 'file';
          var r = el.getBoundingClientRect();
          var cs = window.getComputedStyle(el);
          var hidden = r.width <= 0 || r.height <= 0 ||
            cs.display === 'none' || cs.visibility === 'hidden';
          var label = el.getAttribute('aria-label') || '';
          if (!label && el.id) {
            var root = el.getRootNode ? el.getRootNode() : document;
            var lab = root.querySelector
              ? root.querySelector('label[for="' + el.id + '"]') : null;
            if (lab) label = lab.textContent || '';
          }
          if (!label && el.closest) {
            var wrap = el.closest('label');
            if (wrap) label = wrap.innerText || wrap.textContent || '';
          }
          if (!label) label = el.getAttribute('name') || el.id || '';
          label = label.replace(/\s+/g, ' ').trim().slice(0, 120);
          return JSON.stringify({
            exists: true, isFile: isFile,
            disabled: !!el.disabled || (el.matches && el.matches(':disabled')),
            accept: el.getAttribute('accept') || '',
            multiple: !!el.multiple, hidden: hidden, label: label
          });
        })()
    