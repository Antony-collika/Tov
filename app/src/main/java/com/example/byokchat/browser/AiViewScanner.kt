package com.example.byokchat.browser

import com.example.byokchat.tools.DistilledBounds
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/**
 * One visible/actionable unit in the AI view (wireframe v2).
 *
 * This is deliberately not a ref/snapshot element: it is the surface
 * the model should read as a picture — visible text, its hit region,
 * heavy-media placeholders and layer order. No selector/ref is kept,
 * so nothing here can pull the model back to ref-clicking.
 */
@Serializable
data class AiViewElement(
    val bounds: DistilledBounds = DistilledBounds(),
    val text: String = "",
    /** text | action | icon | input | video | image | frame | canvas */
    val kind: String = "text",
    val actionable: Boolean = false,
    val selected: Boolean = false,
    val disabled: Boolean = false,
    val locked: Boolean = false,
    val sensitiveKind: String? = null,
    /** Paint-order approximation; larger draws later (on top). */
    val layer: Int = 0,
    /** Fraction of sampled points whose topmost hit is this unit. */
    val visibleFraction: Double = 1.0,
    val fontSize: Double = 13.0,
)

@Serializable
data class AiViewPage(
    val elements: List<AiViewElement> = emptyList(),
    val viewportWidth: Int = 0,
    val viewportHeight: Int = 0,
)

/**
 * AI-view scanner JS. The WebView only measures the real page:
 * geometry, visible text ranges, computed visibility, clipping,
 * occlusion/hit region (elementFromPoint sampling) and layer order.
 * The app draws the wireframe itself from these units; no page
 * pixels, backgrounds, shadows or animation are rendered.
 *
 * "Visible" is operational, not human-fidelity: inside the viewport,
 * not display/visibility/opacity hidden, not clipped away, not fully
 * covered by another element, and readable/actionable at its point.
 * Heavy content (video/iframe/canvas/image) is reported as a
 * same-size placeholder unit, never deleted and never rendered.
 */
object AiViewScanner {
    val SCAN_JS: String = """
        (function() {
          var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
          var out = [], order = 0;
          var MAX_UNITS = 900, MAX_TEXT = 500;
          function clean(s) {
            if (!s) return '';
            return String(s).replace(/\s+/g, ' ').trim().slice(0, MAX_TEXT);
          }
          function rectOf(r) {
            return { x: Math.round(r.left), y: Math.round(r.top),
              width: Math.round(r.width), height: Math.round(r.height) };
          }
          function intersect(a, b) {
            var x = Math.max(a.left, b.left), y = Math.max(a.top, b.top);
            var right = Math.min(a.right, b.right), bottom = Math.min(a.bottom, b.bottom);
            if (right - x < 2 || bottom - y < 2) return null;
            return { left: x, top: y, right: right, bottom: bottom,
              width: right - x, height: bottom - y };
          }
          function viewportRect() {
            return { left: 0, top: 0, right: vw, bottom: vh, width: vw, height: vh };
          }
          function styleVisible(el) {
            var n = el, hops = 0;
            while (n && n.nodeType === 1 && hops < 40) {
              if (n.getAttribute && n.getAttribute('aria-hidden') === 'true') return false;
              var cs = window.getComputedStyle(n);
              if (cs.display === 'none' || cs.visibility === 'hidden' ||
                  cs.visibility === 'collapse') return false;
              var op = parseFloat(cs.opacity);
              if (!isNaN(op) && op <= 0.02) return false;
              n = n.parentElement; hops++;
            }
            return true;
          }
          function clippedRect(el) {
            var r = el.getBoundingClientRect();
            var box = intersect(r, viewportRect());
            if (!box) return null;
            var n = el.parentElement, hops = 0;
            while (n && n !== document.body && n !== document.documentElement && hops < 40) {
              var cs = window.getComputedStyle(n);
              if (/(hidden|clip|auto|scroll)/.test(cs.overflow + ' ' + cs.overflowX + ' ' + cs.overflowY)) {
                box = intersect(box, n.getBoundingClientRect());
                if (!box) return null;
              }
              n = n.parentElement; hops++;
            }
            return box;
          }
          function related(hit, el, extra) {
            if (!hit) return false;
            if (hit === el || hit === extra) return true;
            try {
              if (el && el.contains && el.contains(hit)) return true;
              if (hit.contains && el && hit.contains(el)) return true;
              if (extra && extra.contains && extra.contains(hit)) return true;
              if (hit.contains && extra && hit.contains(extra)) return true;
            } catch (e) {}
            return false;
          }
          // Occlusion by hit sampling: a smaller element B over A
          // still leaves sample points hitting A; A covering B
          // leaves B with no hit point at all.
          function visibleFraction(el, box, extra) {
            var pts = [
              [0.5, 0.5], [0.25, 0.25], [0.75, 0.25],
              [0.25, 0.75], [0.75, 0.75], [0.5, 0.15], [0.5, 0.85]
            ];
            var hits = 0, tried = 0;
            for (var i = 0; i < pts.length; i++) {
              var x = box.left + box.width * pts[i][0];
              var y = box.top + box.height * pts[i][1];
              if (x < 1 || y < 1 || x >= vw - 1 || y >= vh - 1) continue;
              tried++;
              var hit = null;
              try { hit = document.elementFromPoint(x, y); } catch (e) {}
              if (related(hit, el, extra)) hits++;
            }
            return tried ? hits / tried : 0;
          }
          function layerOf(el) {
            var boost = 0, n = el, hops = 0;
            while (n && n.nodeType === 1 && hops < 12) {
              var cs = window.getComputedStyle(n);
              if (cs.position === 'fixed' || cs.position === 'sticky') boost += 100000;
              var z = parseInt(cs.zIndex, 10);
              if (!isNaN(z)) boost += Math.max(-50, Math.min(50, z)) * 1000;
              n = n.parentElement; hops++;
            }
            return boost + (order++);
          }
          function sensitive(el) {
            if (!el || el.tagName !== 'INPUT') return null;
            var type = (el.getAttribute('type') || '').toLowerCase();
            var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
            var nameId = ((el.getAttribute('name') || '') + ' ' + (el.id || '')).toLowerCase();
            if (type === 'password' || ac === 'current-password' || ac === 'new-password' ||
                nameId.indexOf('password') !== -1) return 'password';
            if (ac === 'one-time-code') return 'otp';
            var im = (el.getAttribute('inputmode') || '').toLowerCase();
            if (im === 'numeric' && /(otp|code|verify|pin)/.test(nameId)) return 'otp';
            if (ac === 'cc-number' || ac === 'cc-exp' || ac === 'cc-csc') return 'payment';
            return null;
          }
          function selectedOf(el) {
            var n = el, hops = 0;
            while (n && n.nodeType === 1 && hops < 6) {
              if (n.getAttribute && (n.getAttribute('aria-selected') === 'true' ||
                  n.getAttribute('aria-pressed') === 'true' ||
                  n.getAttribute('aria-current') === 'page' ||
                  n.getAttribute('aria-current') === 'true')) return true;
              if ((n.tagName === 'INPUT') && n.checked) return true;
              n = n.parentElement; hops++;
            }
            return false;
          }
          function isActionableEl(el) {
            if (!el || el.nodeType !== 1) return false;
            var tag = el.tagName.toLowerCase();
            if (tag === 'a' && el.getAttribute('href')) return true;
            if (tag === 'button' || tag === 'select' || tag === 'textarea') return true;
            if (tag === 'input' && (el.getAttribute('type') || 'text') !== 'hidden') return true;
            var role = (el.getAttribute('role') || '').toLowerCase();
            if (['button','link','checkbox','radio','tab','menuitem','option','switch'].indexOf(role) !== -1) return true;
            if (el.getAttribute('tabindex') !== null &&
                parseInt(el.getAttribute('tabindex'), 10) >= 0) return true;
            if (el.onclick) return true;
            try {
              if (window.getComputedStyle(el).cursor === 'pointer') return true;
            } catch (e) {}
            return false;
          }
          // The hit region around visible text/icon: climb to the
          // actionable ancestor (this is what catches role-less
          // chips and nav items), but never swallow a whole card.
          function actionAncestor(el) {
            var n = el, hops = 0;
            while (n && n.nodeType === 1 && hops < 7) {
              if (isActionableEl(n)) {
                var r = n.getBoundingClientRect();
                var area = Math.max(0, r.width) * Math.max(0, r.height);
                if (area <= vw * vh * 0.55 && r.height <= Math.max(220, vh * 0.4)) return n;
                return null;
              }
              n = n.parentElement; hops++;
            }
            return null;
          }
          function labelOf(el) {
            var l = el.getAttribute('aria-label') || el.getAttribute('title') || '';
            if (!l) {
              var ids = (el.getAttribute('aria-labelledby') || '').split(/\s+/);
              var parts = [];
              for (var i = 0; i < ids.length; i++) {
                if (!ids[i]) continue;
                var ref = document.getElementById(ids[i]);
                if (ref) parts.push(ref.innerText || ref.textContent || '');
              }
              l = parts.join(' ');
            }
            if (!l && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.isContentEditable)) {
              l = el.getAttribute('placeholder') || el.getAttribute('aria-placeholder') || '';
            }
            return clean(l);
          }
          function pushUnit(el, box, text, kind, actionable, extra) {
            if (out.length >= MAX_UNITS || !box) return;
            var frac = visibleFraction(el, box, extra || null);
            if (frac <= 0) return;
            var cs = null;
            try { cs = window.getComputedStyle(el); } catch (e) {}
            var fs = cs ? parseFloat(cs.fontSize) : 13;
            out.push({
              bounds: rectOf(box), text: clean(text), kind: kind,
              actionable: !!actionable, selected: selectedOf(extra || el),
              disabled: !!(el.disabled || (el.getAttribute && el.getAttribute('aria-disabled') === 'true')),
              locked: false, sensitiveKind: null,
              layer: layerOf(extra || el), visibleFraction: frac,
              fontSize: isNaN(fs) ? 13 : fs
            });
          }
          var roots = [document];
          try {
            var all = document.querySelectorAll('*');
            for (var ai = 0; ai < all.length && ai < 6000; ai++) {
              if (all[ai].shadowRoot) roots.push(all[ai].shadowRoot);
            }
          } catch (e) {}
          // 1) Every visible text range, with its hit region.
          for (var ri = 0; ri < roots.length; ri++) {
            var root = roots[ri];
            var walkerRoot = root.body || root;
            var walker;
            try {
              walker = document.createTreeWalker(walkerRoot, NodeFilter.SHOW_TEXT, null);
            } catch (e) { continue; }
            var seen = 0;
            while (walker.nextNode() && seen < 1400 && out.length < MAX_UNITS) {
              var t = walker.currentNode;
              var parent = t.parentElement;
              if (!parent) continue;
              if (parent.closest('script,style,noscript,template,svg')) continue;
              var txt = clean(t.textContent);
              if (txt.length < 1) continue;
              if (!styleVisible(parent)) continue;
              var pcs = window.getComputedStyle(parent);
              if (pcs.color === 'transparent' || pcs.color === 'rgba(0, 0, 0, 0)') continue;
              var range = document.createRange();
              try { range.selectNodeContents(t); } catch (e) { continue; }
              var rects = range.getClientRects();
              if (!rects.length) continue;
              var union = null;
              for (var qi = 0; qi < rects.length; qi++) {
                var part = intersect(rects[qi], viewportRect());
                if (!part) continue;
                if (!union) union = part;
                else {
                  var l = Math.min(union.left, part.left), tp = Math.min(union.top, part.top);
                  var rr = Math.max(union.right, part.right), bb = Math.max(union.bottom, part.bottom);
                  union = { left: l, top: tp, right: rr, bottom: bb, width: rr - l, height: bb - tp };
                }
              }
              if (!union) continue;
              // Ancestor clipping (overflow hidden/scroll containers).
              var clipBox = clippedRect(parent);
              if (!clipBox) continue;
              union = intersect(union, clipBox);
              if (!union) continue;
              seen++;
              var anc = actionAncestor(parent);
              var box = union, actionable = false;
              if (anc) {
                var ancBox = clippedRect(anc);
                if (ancBox) { box = ancBox; actionable = true; }
              }
              pushUnit(parent, box, txt, actionable ? 'action' : 'text', actionable, anc);
            }
          }
          // 2) Actionable / media / input / icon units, including
          //    ones with no visible text (icon buttons, placeholders).
          var SEL = 'a[href],button,input,select,textarea,video,audio,img,canvas,iframe,svg,' +
            '[role="button"],[role="link"],[role="checkbox"],[role="radio"],[role="tab"],' +
            '[role="menuitem"],[aria-label],[title]';
          for (var rj = 0; rj < roots.length; rj++) {
            var found;
            try { found = roots[rj].querySelectorAll(SEL); } catch (e) { continue; }
            for (var i = 0; i < found.length && out.length < MAX_UNITS; i++) {
              var el = found[i];
              if (el.closest('script,style,noscript,template')) continue;
              if (!styleVisible(el)) continue;
              var box2 = clippedRect(el);
              if (!box2) continue;
              var tag = el.tagName.toLowerCase();
              var sens = sensitive(el);
              var kind = null, text = '', actionable = isActionableEl(el);
              if (tag === 'video' || tag === 'audio') { kind = 'video'; text = 'Video'; actionable = true; }
              else if (tag === 'iframe') { kind = 'frame'; text = 'Frame'; }
              else if (tag === 'canvas') { kind = 'canvas'; text = 'Canvas'; }
              else if (tag === 'img') {
                var anc2 = actionAncestor(el.parentElement);
                if (anc2 && box2.width < 56 && box2.height < 56) continue;
                kind = 'image'; text = 'Image'; actionable = !!anc2;
              } else if (tag === 'input' || tag === 'select' || tag === 'textarea' || el.isContentEditable) {
                kind = 'input'; actionable = true;
                if (sens) {
                  text = sens === 'otp' ? 'One-time code' : (sens === 'payment' ? 'Payment' : 'Password');
                } else if (tag === 'select') {
                  var opts = [];
                  for (var oi = 0; oi < el.options.length; oi++) {
                    if (el.options[oi].selected) opts.push(el.options[oi].text || el.options[oi].value);
                  }
                  text = clean(opts.join(', ')) || labelOf(el);
                } else {
                  var v = el.isContentEditable ? (el.innerText || '') : (el.value || '');
                  text = clean(v) || labelOf(el);
                }
              } else if (tag === 'svg') {
                if (actionAncestor(el.parentElement)) continue;
                if (box2.width > 96 || box2.height > 96) continue;
                kind = 'icon'; text = labelOf(el);
              } else {
                // Interactive or labelled element. Visible text was
                // already collected as text ranges; only add units
                // whose meaning is not already on the surface:
                // icon-only controls and labelled small controls.
                var inner = clean(el.innerText || el.textContent || '');
                var lab = labelOf(el);
                if (inner && box2.width > 120) continue;
                if (inner && lab && inner === lab) continue;
                if (!inner && !lab && !(actionable && box2.width <= 110 && box2.height <= 110)) continue;
                kind = inner ? 'action' : 'icon';
                text = lab || inner;
              }
              if (!kind) continue;
              var before = out.length;
              pushUnit(el, box2, text, kind, actionable, null);
              if (out.length > before && sens) {
                out[out.length - 1].locked = true;
                out[out.length - 1].sensitiveKind = sens;
              }
            }
          }
          return JSON.stringify({
            elements: out, viewportWidth: vw, viewportHeight: vh
          });
        })()
    """.trimIndent()

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(resultJson: String?): AiViewPage {
        if (resultJson.isNullOrBlank()) return AiViewPage()
        val trimmed = resultJson.trim()
        val inner = try {
            Json.decodeFromString<JsonPrimitive>(trimmed).content
        } catch (e: Exception) {
            trimmed
        }
        return try {
            json.decodeFromString<AiViewPage>(inner)
        } catch (e: Exception) {
            AiViewPage()
        }
    }
}
