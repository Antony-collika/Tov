
        (function(){
          if (location.protocol !== 'https:') return;
          if (window.__tovPasswordCapture) return;
          try {
            Object.defineProperty(window, '__tovPasswordCapture', {value:true});
          } catch (e) { window.__tovPasswordCapture = true; }
          var token = '__TOKEN__';
          var captureSubmit = __CAPTURE_SUBMIT__;
          var docId = Math.random().toString(36).slice(2) + Date.now().toString(36);
          var lastSignature = '';
          var lastHasPassword = false;
          var lastCandidate = '';
          var lastCandidateAt = 0;
          var timer = null;
          function post(data) {
            try {
              data.token = token;
              data.doc = docId;
              data.url = location.href;
              window.tovPasswords.postMessage(JSON.stringify(data));
            } catch (e) {}
          }
          function escapeId(id) {
            if (window.CSS && CSS.escape) return CSS.escape(id);
            return id.replace(/[^a-zA-Z0-9_-]/g, function(ch) {
              return '\\' + ch;
            });
          }
          function selector(el) {
            if (el.id) return '#' + escapeId(el.id);
            var parts = [];
            var node = el;
            while (node && node.nodeType === 1 && node !== document.body) {
              var part = node.tagName.toLowerCase();
              var parent = node.parentElement;
              if (parent) {
                var same = [];
                for (var i = 0; i < parent.children.length; i++) {
                  if (parent.children[i].tagName === node.tagName) {
                    same.push(parent.children[i]);
                  }
                }
                if (same.length > 1) {
                  part += ':nth-of-type(' + (same.indexOf(node) + 1) + ')';
                }
              }
              parts.unshift(part);
              node = parent;
            }
            return parts.join(' > ');
          }
          function visible(el) {
            if (!el) return false;
            var style = window.getComputedStyle(el);
            if (style.display === 'none' || style.visibility === 'hidden') {
              return false;
            }
            var rect = el.getBoundingClientRect();
            return rect.width > 0 && rect.height > 0;
          }
          function labelOf(el) {
            var text = '';
            if (el.id) {
              var label = document.querySelector(
                'label[for="' + escapeId(el.id) + '"]'
              );
              if (label) text = label.textContent || '';
            }
            if (!text) text = el.getAttribute('aria-label') || '';
            if (!text) text = el.getAttribute('placeholder') || '';
            return text.trim().slice(0, 120);
          }
          function passwordInputs(scope) {
            var all = scope.querySelectorAll('input[type="password"]');
            var result = [];
            for (var i = 0; i < all.length; i++) {
              if (visible(all[i]) && !all[i].disabled) result.push(all[i]);
            }
            return result;
          }
          function hasError() {
            var nodes = document.querySelectorAll(
              '[role="alert"], [aria-invalid="true"]'
            );
            for (var i = 0; i < nodes.length; i++) {
              if (visible(nodes[i]) &&
                  (nodes[i].textContent || '').trim().length > 0) {
                return true;
              }
              if (nodes[i].getAttribute('aria-invalid') === 'true' &&
                  visible(nodes[i])) {
                return true;
              }
            }
            return false;
          }
          function scan() {
            if (!document.querySelector('input[type="password"]') &&
                !lastHasPassword) {
              if (lastSignature !== 'none') {
                lastSignature = 'none';
                post({
                  k: 'form', fields: [], hasPassword: false, error: false,
                  focused: null
                });
              }
              return;
            }
            var inputs = document.querySelectorAll('input');
            var fields = [];
            var hasPassword = false;
            for (var i = 0; i < inputs.length; i++) {
              var el = inputs[i];
              var type = (el.getAttribute('type') || 'text').toLowerCase();
              if (['hidden','button','submit','checkbox','radio','file',
                   'image','reset'].indexOf(type) >= 0) {
                continue;
              }
              var isPassword = type === 'password';
              var shown = visible(el);
              if (isPassword && shown) hasPassword = true;
              fields.push({
                selector: selector(el),
                type: type,
                autocomplete: el.getAttribute('autocomplete') || '',
                label: labelOf(el),
                hidden: !shown,
                formKey: el.form ? selector(el.form) : '',
                order: fields.length
              });
            }
            lastHasPassword = hasPassword;
            var error = hasError();
            var active = document.activeElement;
            var focused = (active && active.tagName === 'INPUT')
              ? selector(active) : null;
            var signature = JSON.stringify([fields, hasPassword, error,
              focused, location.href]);
            if (signature === lastSignature) return;
            lastSignature = signature;
            post({
              k: 'form',
              fields: fields,
              hasPassword: hasPassword,
              error: error,
              focused: focused
            });
          }
          function scheduleScan() {
            if (timer) clearTimeout(timer);
            timer = setTimeout(scan, 150);
          }
          function autocompleteTokens(el) {
            return (el.getAttribute('autocomplete') || '').toLowerCase()
              .split(/\s+/);
          }
          function usernameValue(scope, firstPassword) {
            var inputs = scope.querySelectorAll('input');
            var fallback = '';
            for (var i = 0; i < inputs.length; i++) {
              var el = inputs[i];
              var type = (el.getAttribute('type') || 'text').toLowerCase();
              if (type === 'password' || !visible(el)) continue;
              var tokens = autocompleteTokens(el);
              var value = (el.value || '').trim();
              if (!value) continue;
              if (tokens.indexOf('username') >= 0 ||
                  tokens.indexOf('email') >= 0 || type === 'email') {
                return value;
              }
              if (!fallback &&
                  ['text','tel','search'].indexOf(type) >= 0 &&
                  (!firstPassword ||
                   (el.compareDocumentPosition(firstPassword) &
                    Node.DOCUMENT_POSITION_FOLLOWING))) {
                fallback = value;
              }
            }
            return fallback;
          }
          function capture(scope) {
            if (!scope || !scope.querySelectorAll) scope = document;
            var passwords = passwordInputs(scope);
            if (!passwords.length && scope !== document) {
              passwords = passwordInputs(document);
              scope = document;
            }
            if (!passwords.length) return;
            var newPasswords = [];
            var currentPasswords = [];
            for (var i = 0; i < passwords.length; i++) {
              if (autocompleteTokens(passwords[i]).indexOf('new-password') >= 0) {
                newPasswords.push(passwords[i]);
              } else {
                currentPasswords.push(passwords[i]);
              }
            }
            var password = '';
            var formKind = 'login';
            if (newPasswords.length) {
              for (var j = newPasswords.length - 1; j >= 0; j--) {
                if (newPasswords[j].value) {
                  password = newPasswords[j].value;
                  break;
                }
              }
              formKind = currentPasswords.length ? 'change' : 'create';
            } else if (currentPasswords.length) {
              password = currentPasswords[0].value || '';
            }
            if (!password) return;
            var username = usernameValue(scope, passwords[0]);
            if (!username && scope !== document) {
              username = usernameValue(document, passwords[0]);
            }
            var key = username + '\n' + password + '\n' + formKind;
            var now = Date.now();
            if (key === lastCandidate && now - lastCandidateAt < 1500) return;
            lastCandidate = key;
            lastCandidateAt = now;
            post({
              k: 'submit',
              username: username,
              password: password,
              formKind: formKind
            });
          }
          if (captureSubmit) document.addEventListener('submit', function(event) {
            capture(event.target);
          }, true);
          if (captureSubmit) document.addEventListener('click', function(event) {
            var target = event.target;
            if (!target || !target.closest) return;
            var button = target.closest(
              'button, input[type="submit"], input[type="image"]'
            );
            if (!button) return;
            var type = (button.getAttribute('type') || '').toLowerCase();
            var form = button.form || button.closest('form');
            if (button.tagName === 'INPUT' || type === 'submit' ||
                (!type && form)) {
              capture(form || document);
            }
          }, true);
          if (captureSubmit) document.addEventListener('keydown', function(event) {
            if (event.key !== 'Enter') return;
            var target = event.target;
            if (target && target.tagName === 'INPUT' &&
                (target.getAttribute('type') || '').toLowerCase() ===
                  'password') {
              capture(target.form || document);
            }
          }, true);
          document.addEventListener('focusin', scheduleScan, true);
          document.addEventListener('focusout', scheduleScan, true);
          window.addEventListener('popstate', scheduleScan);
          window.addEventListener('hashchange', scheduleScan);
          if (window.MutationObserver && document.documentElement) {
            new MutationObserver(scheduleScan).observe(
              document.documentElement,
              {childList:true, subtree:true, attributes:true,
               attributeFilter:['type','autocomplete',
                 'aria-invalid','hidden']}
            );
          }
          if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', scan);
          } else {
            scan();
          }
          window.addEventListener('load', scan);
        })();
    