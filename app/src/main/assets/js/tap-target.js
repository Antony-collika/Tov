
        (function() {
          var vv = window.visualViewport;
          var px = (vv ? vv.offsetLeft : 0) + ${x} / 1000 * (vv ? vv.width : window.innerWidth);
          var py = (vv ? vv.offsetTop : 0) + ${y} / 1000 * (vv ? vv.height : window.innerHeight);
          var el = document.elementFromPoint(px, py);
          var interactive = el ? el.closest('a,button,input,select,textarea,[role="button"],[role="link"],label') : null;
          if (!interactive) {
            var els = document.querySelectorAll('a,button,input,select,textarea,[role="button"],[role="link"],label');
            var best = null, bestD = 1e9, secondD = 1e9;
            for (var i = 0; i < els.length; i++) {
              var cand = els[i], r = cand.getBoundingClientRect();
              if (r.width <= 0 || r.height <= 0 || cand.disabled) continue;
              var cx = r.x + r.width / 2, cy = r.y + r.height / 2;
              var d = Math.hypot(px - cx, py - cy);
              if (d < bestD) { secondD = bestD; bestD = d; best = cand; }
              else if (d < secondD) { secondD = d; }
            }
            if (best && bestD <= 12 && (secondD > 12 || secondD >= bestD + 8)) {
              el = best; interactive = best;
            }
          }
          if (!el) return JSON.stringify({ label: '', locked: false });
          var hit = interactive || el;
          var control = hit;
          if (hit.tagName === 'LABEL') {
            control = hit.control ||
              hit.querySelector('input,select,textarea,[contenteditable]') || hit;
          }
          ${sensitiveFunction}
          var label = hit.getAttribute('aria-label') || hit.getAttribute('title') || '';
          if (!label && hit.tagName === 'INPUT') {
            var t = (hit.getAttribute('type') || 'text').toLowerCase();
            if (t === 'submit' || t === 'button') label = hit.value || '';
            else label = __tovFieldLabel(hit);
          }
          if (!label && interactive) label = (hit.innerText || hit.textContent || '');
          label = label.replace(/\s+/g, ' ').trim().slice(0, 200);
          var form = control.form || (control.closest ? control.closest('form') : null);
          var formAction = '';
          if (form) {
            try {
              var u = new URL(form.action || location.href, location.href);
              formAction = u.host + u.pathname;
            } catch (e) {}
          }
          var kinds = [];
          if (form) {
            var fields = form.querySelectorAll('input,textarea,select');
            for (var fi = 0; fi < fields.length && fi < 100; fi++) {
              var f = fields[fi];
              var ft = (f.getAttribute('type') || '').toLowerCase();
              var fac = (f.getAttribute('autocomplete') || '').toLowerCase();
              var kind = __tovSensitive(f) || 'ordinary';
              if (kind === 'ordinary' &&
                  (ft === 'email' || ft === 'tel' ||
                   fac.split(/\s+/).indexOf('username') !== -1 ||
                   fac.split(/\s+/).indexOf('email') !== -1)) {
                kind = 'personal';
              }
              if (kinds.indexOf(kind) === -1) kinds.push(kind);
            }
          }
          var scopeText = '';
          try {
            scopeText = ((form || hit).innerText || '').slice(0, 2000);
          } catch (e) {}
          var amountMatch = scopeText.match(/(?:[$\u20ac\u00a3\u00a5]|USD|EUR|GBP|VND|VN\u0110|\u0111)\s?[\d][\d.,]*|[\d][\d.,]*\s?(?:[$\u20ac\u00a3\u00a5]|USD|EUR|GBP|VND|VN\u0110|\u0111)\b/i);
          var hitType = control.tagName === 'INPUT'
            ? (control.getAttribute('type') || 'text').toLowerCase()
            : control.tagName.toLowerCase();
          var hitRole = (control.getAttribute('role') || '').toLowerCase();
          if (!hitRole) {
            hitRole = control.tagName === 'A' ? 'link'
              : (control.tagName === 'BUTTON' || hitType === 'submit' ||
                 hitType === 'button') ? 'button' : '';
          }
          return JSON.stringify({ label: label, locked: __tovSensitive(control) !== null,
            sensitiveKind: __tovSensitive(control),
            placeholder: control.getAttribute('placeholder') || '',
            fieldName: control.getAttribute('name') || '',
            fieldId: control.id || '',
            ariaLabel: control.getAttribute('aria-label') || '',
            role: hitRole, type: hitType,
            autocomplete: (control.getAttribute('autocomplete') || '').toLowerCase(),
            formAction: formAction,
            nearbyAmount: amountMatch ? amountMatch[0].trim().slice(0, 40) : '',
            sameFormFieldKinds: kinds, inForm: !!form });
        })()
    