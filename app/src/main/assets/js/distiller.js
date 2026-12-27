
        (function() {
          var MAX_ELEMENTS = 2000;
          var MAX_LABEL = 200;
          var MAX_LONG_TEXT = 100000;
          var longTextBudget = 500000;
          var out = [];
          function clean(s) {
            if (!s) return '';
            return s.replace(/\s+/g, ' ').trim().slice(0, MAX_LABEL);
          }
          function cleanFull(s) {
            if (!s) return '';
            return s.replace(/\s+/g, ' ').trim();
          }
          function longText(raw) {
            var full = cleanFull(raw);
            if (full.length <= MAX_LABEL) return null;
            var take = Math.min(full.length, MAX_LONG_TEXT, longTextBudget);
            longTextBudget -= take;
            return { text: take > 0 ? full.slice(0, take) : null, length: full.length };
          }
          function isRendered(el) {
            var r = el.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0) return false;
            var cs = window.getComputedStyle(el);
            if (cs.display === 'none' || cs.visibility === 'hidden') return false;
            return true;
          }
          function isVisible(el) {
            if (!isRendered(el)) return false;
            var r = el.getBoundingClientRect();
            if (r.bottom <= 0 || r.top >= window.innerHeight) return false;
            if (r.right <= 0 || r.left >= window.innerWidth) return false;
            return true;
          }
          function isBelow(el) {
            if (!isRendered(el)) return false;
            var r = el.getBoundingClientRect();
            return r.top >= window.innerHeight && r.left < window.innerWidth && r.right > 0;
          }
          function cardOf(el) {
            var best = null, n = el.parentElement, hops = 0;
            while (n && n !== document.body && n !== document.documentElement && hops < 6) {
              var txt = (n.innerText || '');
              if (txt.length > 400) break;
              var hasHeading = !!n.querySelector('h1,h2,h3,h4,h5,h6');
              var interactiveCount = n.querySelectorAll('a[href],button,[role="button"],[role="link"]').length;
              if (hasHeading || interactiveCount >= 2) best = n;
              n = n.parentElement; hops++;
            }
            return best || el.parentElement || el;
          }
          function cardContext(card) {
            var headingEl = card.querySelector('h1,h2,h3,h4,h5,h6');
            var heading = headingEl ? clean(headingEl.innerText || headingEl.textContent || '') : '';
            if (!heading) {
              var links = card.querySelectorAll('a[href]');
              for (var i = 0; i < links.length; i++) {
                var l = clean(links[i].getAttribute('aria-label') || links[i].innerText || '');
                if (l.length > heading.length) heading = l;
              }
            }
            var meta = [];
            var lines = (card.innerText || '').split('\n');
            for (var j = 0; j < lines.length && meta.length < 4; j++) {
              var line = clean(lines[j]);
              if (line.length < 2 || line.length > 60) continue;
              if (line === heading) continue;
              if (meta.indexOf(line) !== -1) continue;
              meta.push(line);
            }
            return { heading: heading, meta: meta };
          }
          function selPath(el) {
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
          ${sensitiveFunction}
          function roleOf(el) {
            var tag = el.tagName.toLowerCase();
            if (el.getAttribute('role')) return el.getAttribute('role').toLowerCase();
            if (tag === 'a') return 'link';
            if (tag === 'button') return 'button';
            if (tag === 'video') return 'video';
            if (tag === 'audio') return 'audio';
            if (tag === 'select') return 'combobox';
            if (tag === 'textarea') return 'textbox';
            if (el.isContentEditable) return 'textbox';
            if (tag === 'iframe') return 'iframe';
            if (tag === 'img') return 'img';
            if (tag === 'canvas') return 'canvas';
            if (/^h[1-6]$/.test(tag)) return 'heading';
            if (tag === 'input') {
              var t = (el.getAttribute('type') || 'text').toLowerCase();
              if (t === 'checkbox') return 'checkbox';
              if (t === 'radio') return 'radio';
              if (t === 'range') return 'slider';
              if (t === 'file') return 'file';
              if (t === 'submit' || t === 'button') return 'button';
              return 'textbox';
            }
            return 'generic';
          }
          function labelRawOf(el, role, sens) {
            var l = el.getAttribute('aria-label') || el.getAttribute('title') || '';
            if (!l) {
              var ids = (el.getAttribute('aria-labelledby') || '').split(/\s+/);
              var parts = [];
              for (var i = 0; i < ids.length; i++) {
                if (!ids[i]) continue;
                var ref = (el.getRootNode && el.getRootNode().getElementById)
                  ? el.getRootNode().getElementById(ids[i]) : document.getElementById(ids[i]);
                if (ref) parts.push(ref.innerText || ref.textContent || '');
              }
              l = parts.join(' ');
            }
            if (!l && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable)) {
              if ((el.getAttribute('type') || '').toLowerCase() !== 'file') {
                l = el.getAttribute('placeholder') || el.getAttribute('aria-placeholder') || '';
              }
              if (!l && el.id) {
                var root = el.getRootNode ? el.getRootNode() : document;
                var lab = root.querySelector ? root.querySelector('label[for="' + el.id + '"]') : null;
                if (lab) l = lab.textContent || '';
              }
              if (!l) {
                var wrap = el.closest ? el.closest('label') : null;
                if (wrap) l = wrap.innerText || wrap.textContent || '';
              }
            }
            if (!l && el.tagName === 'INPUT' && !sens &&
                ['submit','button','reset','image'].indexOf(
                  (el.getAttribute('type') || '').toLowerCase()) !== -1) {
              l = el.value || '';
            }
            if (!l) {
              var img = el.querySelector ? el.querySelector('img[alt]') : null;
              if (img) l = img.getAttribute('alt') || '';
            }
            if (!l && el.tagName === 'IFRAME') l = el.getAttribute('title') || el.src || 'embedded frame';
            if (!l && !el.isContentEditable && el.tagName !== 'TEXTAREA' &&
                el.tagName !== 'SELECT') l = (el.innerText || el.textContent || '');
            return l;
          }
          function labelOf(el, role, sens) {
            return clean(labelRawOf(el, role, sens));
          }
          function formContextOf(el) {
            var form = el.form || (el.closest ? el.closest('form') : null);
            var action = '', key = '';
            if (form) {
              key = selPath(form);
              try {
                var u = new URL(form.action || location.href, location.href);
                action = u.host + u.pathname;
              } catch (e) { action = ''; }
            }
            var scope = form || cardOf(el);
            var text = '';
            try { text = (scope.innerText || '').slice(0, 2000); } catch (e) {}
            var m = text.match(/(?:[$\u20ac\u00a3\u00a5]|USD|EUR|GBP|VND|VN\u0110|\u0111)\s?[\d][\d.,]*|[\d][\d.,]*\s?(?:[$\u20ac\u00a3\u00a5]|USD|EUR|GBP|VND|VN\u0110|\u0111)\b/i);
            return { action: action, key: key,
              amount: m ? m[0].trim().slice(0, 40) : '' };
          }
          function fieldState(el, sens) {
            var st = { value: null, valueLength: 0, checked: null, selected: null,
              disabled: !!el.disabled || (el.matches && el.matches(':disabled')) || el.getAttribute('aria-disabled') === 'true',
              href: (el.tagName === 'A' && el.href) ? el.href : null, context: '' };
            if (el.tagName === 'INPUT' && (el.type === 'checkbox' || el.type === 'radio')) {
              st.checked = !!el.checked;
            }
            if (el.getAttribute('aria-checked') !== null) st.checked = el.getAttribute('aria-checked') === 'true';
            if (el.getAttribute('aria-selected') !== null) st.selected = el.getAttribute('aria-selected') === 'true';
            if (!sens) {
              if (el.tagName === 'SELECT') {
                var opts = [];
                for (var i = 0; i < el.options.length; i++) {
                  if (el.options[i].selected) opts.push(el.options[i].text || el.options[i].value);
                }
                if (opts.length) {
                  var joinedOpts = cleanFull(opts.join(', '));
                  st.value = joinedOpts.slice(0, 120);
                  st.valueLength = joinedOpts.length;
                  st.selected = true;
                }
              } else if (el.tagName === 'TEXTAREA' || el.isContentEditable) {
                var v = el.isContentEditable ? (el.innerText || '') : (el.value || '');
                if (v) {
                  var fullV = cleanFull(v);
                  st.value = fullV.slice(0, 120);
                  st.valueLength = fullV.length;
                }
              } else if (el.tagName === 'INPUT' && el.type !== 'checkbox' && el.type !== 'radio' && el.type !== 'file' && el.value) {
                var fullInput = cleanFull(el.value);
                st.value = fullInput.slice(0, 120);
                st.valueLength = fullInput.length;
              }
            }
            try {
              var card = cardOf(el);
              if (card && card !== el) st.context = cardContext(card).heading || '';
            } catch (e) {}
            return st;
          }
          var INTERACTIVE = 'a[href],button,input,select,textarea,[role="button"],[role="link"],[role="checkbox"],[role="radio"],[role="textbox"],[role="combobox"],[contenteditable="true"]';
          function depthOf(el) {
            var d = 0, n = el.parentElement;
            while (n && n !== document.body) { d++; n = n.parentElement; }
            return d;
          }
          function mediaStateOf(el) {
            if (el.tagName !== 'VIDEO' && el.tagName !== 'AUDIO') return null;
            function bucket(v) {
              if (typeof v !== 'number' || !isFinite(v) || v < 0) return null;
              return Math.floor(v / 10) * 10;
            }
            return {
              state: el.error ? 'error'
                : (el.networkState === 3 || (!el.currentSrc && !el.src && el.readyState === 0)
                  ? 'not initialized'
                  : (el.ended ? 'ended' : (el.paused ? 'paused' : 'playing'))),
              muted: !!el.muted,
              volume: (typeof el.volume === 'number' && isFinite(el.volume))
                ? Math.round(el.volume * 100) : null,
              time: bucket(el.currentTime),
              duration: bucket(el.duration)
            };
          }
          var below = [];
          var belowTotal = 0;
          var MAX_BELOW_RAW = 300;
          var collected = [];
          function collectFrom(root, prefix, depth) {
            if (!root || depth > 4) return;
            var found;
            try {
              found = root.querySelectorAll(INTERACTIVE + ',h1,h2,h3,h4,h5,h6,img,video,audio,iframe,canvas');
            } catch (e) { return; }
            for (var j = 0; j < found.length; j++) {
              collected.push({ el: found[j], prefix: prefix });
              if (found[j].shadowRoot) {
                collectFrom(found[j].shadowRoot, prefix + selPath(found[j]) + ' >>> ', depth + 1);
              }
              if (found[j].tagName === 'IFRAME') {
                try {
                  if (found[j].contentDocument) {
                    collectFrom(found[j].contentDocument, prefix + selPath(found[j]) + ' >>> ', depth + 1);
                  }
                } catch (e) {}
              }
            }
            try {
              var all = root.querySelectorAll('*');
              for (var k = 0; k < all.length && k < 3000; k++) {
                if (all[k].shadowRoot && found && Array.prototype.indexOf.call(found, all[k]) === -1) {
                  collectFrom(all[k].shadowRoot, prefix + selPath(all[k]) + ' >>> ', depth + 1);
                }
              }
            } catch (e) {}
          }
          collectFrom(document, '', 0);
          var nodes = collected;
          for (var i = 0; i < nodes.length && out.length < MAX_ELEMENTS; i++) {
            var el = nodes[i].el;
            var selPrefix = nodes[i].prefix;
            if (el.closest('script,style,svg,noscript,template')) continue;
            var media = mediaStateOf(el);
            var isFile = el.tagName === 'INPUT' &&
              (el.getAttribute('type') || '').toLowerCase() === 'file';
            if (!isFile && !isVisible(el) && !(media && media.state === 'playing')) {
              var tagB = el.tagName.toLowerCase();
              var roleB = roleOf(el);
              var actionable = (tagB === 'a' && el.getAttribute('href')) || tagB === 'button' ||
                roleB === 'button' || roleB === 'link';
              if (actionable && isBelow(el)) {
                belowTotal++;
                if (below.length < MAX_BELOW_RAW) {
                  var card = cardOf(el);
                  var ctx = cardContext(card);
                  below.push({
                    selector: selPrefix + selPath(el), role: roleB, label: labelOf(el, roleB),
                    labelLength: cleanFull(labelRawOf(el, roleB, sensitive(el))).length,
                    cardKey: selPrefix + selPath(card), cardHeading: ctx.heading, cardMeta: ctx.meta,
                    href: (el.tagName === 'A' && el.href) ? el.href : null
                  });
                }
              }
              continue;
            }
            var role = roleOf(el);
            var rawLabel = labelRawOf(el, role, 'pending');
            var sens = sensitive(el, rawLabel);
            if (!sens && !rawLabel && el.tagName === 'INPUT' &&
                ['submit','button','reset','image'].indexOf(
                  (el.getAttribute('type') || '').toLowerCase()) !== -1) {
              rawLabel = el.value || '';
            }
            var label = clean(rawLabel);
            if (isFile && !label) {
              label = clean(cardContext(cardOf(el)).heading || '');
            }
            if (isFile && !label) {
              label = clean(el.getAttribute('name') || el.id || '');
            }
            if (isFile && !label) {
              var accLabel = clean(el.getAttribute('accept') || '');
              label = accLabel ? ('File upload (' + accLabel + ')') : 'File upload';
            }
            var long = sens ? null : longText(rawLabel);
            if (!label && role !== 'textbox' && role !== 'checkbox' && role !== 'radio' && role !== 'file' && role !== 'img' && role !== 'canvas' && role !== 'iframe' && !media) continue;
            var r = el.getBoundingClientRect();
            var fst = fieldState(el, sens);
            var fctx = formContextOf(el);
            out.push({
              selector: selPrefix + selPath(el), role: role, label: label,
              type: (el.tagName === 'INPUT') ? ((el.getAttribute('type') || 'text').toLowerCase()) : el.tagName.toLowerCase(),
              isPassword: sens === 'password', isLocked: sens !== null, sensitiveKind: sens,
              valuePresent: (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT')
                ? !!el.value
                : (el.isContentEditable ? !!(el.innerText || '').trim() : false),
              depth: depthOf(el),
              bounds: { x: Math.round(r.x), y: Math.round(r.y), width: Math.round(r.width), height: Math.round(r.height) },
              mediaState: media ? media.state : null,
              mediaMuted: media ? media.muted : false,
              mediaVolumePercent: media ? media.volume : null,
              mediaTimeSec: media ? media.time : null,
              mediaDurationSec: media ? media.duration : null,
              value: fst.value, valueLength: fst.valueLength,
              checked: fst.checked, selected: fst.selected,
              disabled: fst.disabled, href: fst.href, context: fst.context,
              fullText: long ? long.text : null,
              fullTextLength: long ? long.length : 0,
              labelLength: cleanFull(rawLabel).length,
              autocomplete: (el.getAttribute('autocomplete') || '').toLowerCase(),
              formAction: fctx.action,
              formKey: fctx.key ? (selPrefix + fctx.key) : '',
              nearbyAmount: fctx.amount,
              placeholder: clean(el.getAttribute('placeholder') || el.getAttribute('aria-placeholder') || ''),
              fieldName: clean(el.getAttribute('name') || ''),
              fieldId: clean(el.id || ''),
              ariaLabel: clean(el.getAttribute('aria-label') || ''),
              accept: isFile ? cleanFull(el.getAttribute('accept') || '').slice(0, 500) : '',
              multiple: isFile ? !!el.multiple : false,
              hidden: isFile ? !isRendered(el) : false
            });
          }
          var selCounts = {};
          function markDuplicates(list) {
            for (var d = 0; d < list.length; d++) {
              var s = list[d].selector;
              var n = selCounts[s] || 0;
              selCounts[s] = n + 1;
              if (n > 0) list[d].selector = s + '::tov-nth(' + n + ')';
            }
          }
          markDuplicates(out);
          markDuplicates(below);
          var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
          var seenText = 0;
          var textBlocksCapped = false;
          while (walker.nextNode() && out.length < MAX_ELEMENTS) {
            var t = walker.currentNode;
            var parent = t.parentElement;
            if (!parent || parent.closest('script,style,svg,noscript,template')) continue;
            if (parent.closest(INTERACTIVE + ',h1,h2,h3,h4,h5,h6')) continue;
            if (!isVisible(parent)) continue;
            if (seenText >= 500) { textBlocksCapped = true; break; }
            var txt = clean(t.textContent);
            if (txt.length < 2) continue;
            seenText++;
            var longNode = longText(t.textContent);
            out.push({ selector: selPath(parent), role: 'text', label: txt, type: 'text',
              isPassword: false, isLocked: false, sensitiveKind: null, valuePresent: false,
              depth: depthOf(parent), bounds: { x: 0, y: 0, width: 0, height: 0 },
              fullText: longNode ? longNode.text : null,
              fullTextLength: longNode ? longNode.length : 0,
              labelLength: cleanFull(t.textContent).length });
          }
          var overlayHits = 0, overlayVideo = false;
          try {
            var vw = window.innerWidth, vh = window.innerHeight;
            if (vw > 0 && vh > 0) {
              for (var gx = 1; gx <= 3; gx++) for (var gy = 1; gy <= 3; gy++) {
                var el = document.elementFromPoint(vw * gx / 4, vh * gy / 4);
                if (!el || el === document.body || el === document.documentElement) continue;
                var n = el, hops = 0, hit = false;
                while (n && n !== document.body && n !== document.documentElement && hops < 8) {
                  var cs = window.getComputedStyle(n);
                  if (cs.position === 'fixed' || cs.position === 'absolute') {
                    var r = n.getBoundingClientRect();
                    if (r.width >= vw * 0.7 && r.height >= vh * 0.6) {
                      hit = true;
                      if (n.tagName === 'VIDEO' || n.querySelector('video')) overlayVideo = true;
                      break;
                    }
                  }
                  n = n.parentElement; hops++;
                }
                if (hit) overlayHits++;
              }
            }
          } catch (e) {}
          var mediaInfo = { mediaPresent: false };
          try {
            var mediaEls = document.querySelectorAll('video,audio');
            var primary = null, primaryArea = -1;
            for (var mi = 0; mi < mediaEls.length; mi++) {
              var mel = mediaEls[mi];
              var mr = mel.getBoundingClientRect();
              var area = Math.max(0, mr.width) * Math.max(0, mr.height);
              if (!mel.paused && !mel.ended) { primary = mel; break; }
              if (area > primaryArea) { primaryArea = area; primary = mel; }
            }
            var bodyText = '';
            try { bodyText = (document.body.innerText || '').slice(0, 20000).toLowerCase(); } catch (e) {}
            var unavailablePhrases = [
              'video unavailable', 'this video is unavailable',
              'this live stream recording is not available',
              'playback error', 'cannot be played', 'can\'t be played',
              'media unavailable', 'content unavailable'
            ];
            var unavailableText = false;
            for (var pi = 0; pi < unavailablePhrases.length; pi++) {
              if (bodyText.indexOf(unavailablePhrases[pi]) !== -1) { unavailableText = true; break; }
            }
            if (primary) {
              function mbucket(v) {
                if (typeof v !== 'number' || !isFinite(v) || v < 0) return null;
                return Math.floor(v / 10) * 10;
              }
              mediaInfo = {
                mediaPresent: true,
                mediaPaused: !!primary.paused,
                mediaEnded: !!primary.ended,
                mediaErrorCode: primary.error ? primary.error.code : null,
                mediaNetworkState: primary.networkState || 0,
                mediaReadyState: primary.readyState || 0,
                mediaHasSource: !!(primary.currentSrc || primary.src),
                mediaTimeSec: mbucket(primary.currentTime),
                mediaDurationSec: mbucket(primary.duration),
                mediaUnavailableText: unavailableText,
                mediaMuted: !!primary.muted,
                mediaVolumePercent: (typeof primary.volume === 'number' && isFinite(primary.volume))
                  ? Math.round(primary.volume * 100) : null
              };
            } else if (unavailableText) {
              mediaInfo = { mediaPresent: false, mediaUnavailableText: true };
            }
          } catch (e) {}
          var loginFields = [];
          for (var li = 0; li < collected.length && loginFields.length < 50; li++) {
            var lel = collected[li].el;
            if (lel.tagName !== 'INPUT') continue;
            var ltype = (lel.getAttribute('type') || 'text').toLowerCase();
            var lac = (lel.getAttribute('autocomplete') || '').toLowerCase();
            var llabel = clean(labelRawOf(lel, 'textbox', 'pending'));
            var isPw = sensitive(lel, llabel) === 'password';
            var isUser = lac.split(/\s+/).indexOf('username') !== -1 ||
              lac.split(/\s+/).indexOf('email') !== -1 || ltype === 'email';
            if (!isPw && !isUser) continue;
            loginFields.push({
              selector: collected[li].prefix + selPath(lel),
              type: ltype, autocomplete: lac,
              label: llabel,
              hidden: ltype === 'hidden' || !isRendered(lel),
              formKey: lel.form ? collected[li].prefix + selPath(lel.form) : '',
              order: li
            });
          }
          var result = {
            elements: out, below: below, belowTotal: belowTotal,
            loginFields: loginFields,
            viewportWidth: window.innerWidth, viewportHeight: window.innerHeight,
            readyState: document.readyState,
            overlayCoverage: overlayHits / 9, overlayVideo: overlayVideo,
            fullscreen: !!document.fullscreenElement,
            textBlocksCapped: textBlocksCapped
          };
          for (var mk in mediaInfo) result[mk] = mediaInfo[mk];
          return JSON.stringify(result);
        })()
    