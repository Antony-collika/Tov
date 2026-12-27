
            (function() {
              ${sensitiveFunction}
              function hasValue(el) {
                if (el.isContentEditable) return !!(el.innerText || '').trim();
                return !!el.value;
              }
              var rects = [];
              var uninspectable = 0;
              function collect(root, offsetX, offsetY, depth) {
                if (!root || depth > 4) return;
                var fields;
                try {
                  fields = root.querySelectorAll(
                    'input,textarea,select,[contenteditable]:not([contenteditable="false"])');
                } catch (e) { return; }
                for (var i = 0; i < fields.length; i++) {
                  var el = fields[i];
                  if (sensitive(el) === null || !hasValue(el)) continue;
                  var r = el.getBoundingClientRect();
                  if (r.width <= 0 || r.height <= 0) continue;
                  var x = r.x + offsetX, y = r.y + offsetY;
                  if (y + r.height <= 0 || y >= window.innerHeight) continue;
                  if (x + r.width <= 0 || x >= window.innerWidth) continue;
                  var cs = window.getComputedStyle(el);
                  if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                  rects.push({ x: x, y: y, w: r.width, h: r.height });
                }
                var all;
                try { all = root.querySelectorAll('*'); } catch (e) { return; }
                for (var j = 0; j < all.length && j < 3000; j++) {
                  var host = all[j];
                  if (host.shadowRoot) collect(host.shadowRoot, offsetX, offsetY, depth + 1);
                  if (host.tagName === 'IFRAME') {
                    var fr = host.getBoundingClientRect();
                    var visible = fr.width > 0 && fr.height > 0 &&
                      fr.bottom > 0 && fr.top < window.innerHeight &&
                      fr.right > 0 && fr.left < window.innerWidth;
                    var doc = null;
                    try { doc = host.contentDocument; } catch (e) { doc = null; }
                    if (doc) {
                      collect(doc, offsetX + fr.x, offsetY + fr.y, depth + 1);
                    } else if (visible) {
                      uninspectable++;
                    }
                  }
                }
              }
              collect(document, 0, 0, 0);
              var imgLoading = 0;
              var imgs = document.images;
              for (var j = 0; j < imgs.length; j++) {
                var img = imgs[j];
                var pending = !img.complete &&
                  !!(img.currentSrc || img.getAttribute('src') ||
                     img.getAttribute('srcset'));
                if (!pending && !img.currentSrc &&
                    (img.getAttribute('data-src') ||
                     img.getAttribute('data-srcset'))) {
                  pending = true;
                }
                if (!pending) continue;
                var ir = img.getBoundingClientRect();
                if (ir.width <= 0 || ir.height <= 0) continue;
                if (ir.bottom <= 0 || ir.top >= window.innerHeight) continue;
                if (ir.right <= 0 || ir.left >= window.innerWidth) continue;
                imgLoading++;
              }
              var vv = window.visualViewport;
              var de = document.documentElement;
              return JSON.stringify({
                w: window.innerWidth, h: window.innerHeight,
                dpr: window.devicePixelRatio || 1,
                scale: vv ? vv.scale : 1,
                scrollX: window.scrollX || 0,
                scrollY: window.scrollY || 0,
                docW: de ? de.scrollWidth : window.innerWidth,
                imgLoading: imgLoading,
                uninspectableFrames: uninspectable,
                rects: rects
              });
            })()
        