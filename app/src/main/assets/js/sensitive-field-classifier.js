
        function __tovFold(s) {
          return (s || '').toLowerCase().normalize('NFD').split('')
            .filter(function(c) { var n = c.charCodeAt(0); return n < 768 || n > 879; })
            .join('').replace(/đ/g, 'd');
        }
        function __tovFieldLabel(el) {
          var l = el.getAttribute('aria-label') || el.getAttribute('title') ||
            el.getAttribute('placeholder') ||
            el.getAttribute('aria-placeholder') || '';
          if (!l) {
            var ids = (el.getAttribute('aria-labelledby') || '').split(/\s+/);
            var parts = [];
            for (var i = 0; i < ids.length; i++) {
              if (!ids[i]) continue;
              var root = el.getRootNode ? el.getRootNode() : document;
              var ref = root.getElementById ? root.getElementById(ids[i]) : null;
              if (ref) parts.push(ref.innerText || ref.textContent || '');
            }
            l = parts.join(' ');
          }
          if (!l && el.id) {
            var root2 = el.getRootNode ? el.getRootNode() : document;
            var lab = root2.querySelector
              ? root2.querySelector('label[for="' + el.id + '"]') : null;
            if (lab) l = lab.textContent || '';
          }
          if (!l) {
            var wrap = el.closest ? el.closest('label') : null;
            if (wrap) l = wrap.innerText || wrap.textContent || '';
          }
          return l;
        }
        function __tovAnyIn(text, parts) {
          for (var i = 0; i < parts.length; i++) {
            if (text.indexOf(parts[i]) !== -1) return true;
          }
          return false;
        }
        function ${functionName}(el, label) {
          try {
            var tag = (el.tagName || '').toLowerCase();
            var type = (el.getAttribute('type') || '').toLowerCase();
            var editable = !!el.isContentEditable || tag === 'textarea' ||
              tag === 'select' || (tag === 'input' &&
                ${nonEditableTypes}.indexOf(type) === -1);
            if (!editable) return null;
            var ac = (el.getAttribute('autocomplete') || '')
              .toLowerCase().split(/\s+/);
            var nameId = __tovFold(
              (el.getAttribute('name') || '') + ' ' + (el.id || ''));
            var joined = nameId.replace(/[^a-z0-9]/g, '');
            var lab = __tovFold(
              label == null ? __tovFieldLabel(el) : label);
            if (type === 'password' ||
                ac.indexOf('current-password') !== -1 ||
                ac.indexOf('new-password') !== -1 ||
                joined.indexOf('password') !== -1 ||
                joined.indexOf('passwd') !== -1 ||
                lab.indexOf('password') !== -1 ||
                lab.indexOf('mat khau') !== -1) return 'password';
            if (ac.indexOf('one-time-code') !== -1) return 'otp';
            var im = (el.getAttribute('inputmode') || '').toLowerCase();
            if (im === 'numeric' &&
                __tovAnyIn(nameId, ${otpInputmodeNameParts})) {
              return 'otp';
            }
            if (__tovAnyIn(lab, ${otpPhrases}) ||
                /(^|[^a-z])otp([^a-z]|$)/.test(nameId)) return 'otp';
            for (var i = 0; i < ac.length; i++) {
              if (ac[i].indexOf('cc-') === 0) return 'payment';
            }
            if (__tovAnyIn(lab, ${paymentPhrases}) ||
                __tovAnyIn(joined, ${paymentTokens})) {
              return 'payment';
            }
            if (__tovAnyIn(lab, ${identityPhrases}) ||
                __tovAnyIn(joined, ${identityTokens})) {
              return 'identity';
            }
            return null;
          } catch (e) {
            return 'unknown';
          }
        }
    