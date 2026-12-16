package com.example.byokchat.browser

/**
 * Browser log (Duy, 15/12/2026): records what actually happens
 * when Duy taps by hand vs when the agent taps, so finger-touch
 * simulation is compared against his real finger instead of
 * guessed parameters.
 *
 * HARD PRIVACY RULE: behaviour/event metadata only. No visible
 * page content of any kind — no text, images, typed content,
 * passwords, clipboard content or form values. Elements are
 * described by tag/type/role only; pages by host only.
 */
class BrowserLogBuffer(
    private val maxInteractions: Int = MAX_INTERACTIONS,
    private val maxChars: Int = MAX_CHARS,
) {
    private val blocks = ArrayDeque<String>()

    @Synchronized
    fun add(block: String) {
        if (block.isBlank()) return
        blocks.addLast(block.take(maxChars))
        while (blocks.size > maxInteractions) blocks.removeFirst()
        while (blocks.size > 1 && blocks.sumOf { it.length } > maxChars) {
            blocks.removeFirst()
        }
    }

    @Synchronized
    fun text(): String = blocks.joinToString("\n\n")

    @Synchronized
    fun clear() = blocks.clear()

    @Synchronized
    fun size(): Int = blocks.size

    companion object {
        const val MAX_INTERACTIONS = 100
        const val MAX_CHARS = 262_144
    }
}

object BrowserLogFormat {
    /** Host only: scheme, path, query and fragment never enter the log. */
    fun hostOnly(url: String): String =
        AddressInput.hostOf(url).ifBlank { "-" }

    /**
     * Element descriptor from tag/type/role only. Anything else
     * (text, id, class, label, value) is stripped here even if a
     * caller passes it, so visible content cannot leak by accident.
     */
    fun element(tag: String?, type: String?, role: String?): String {
        fun clean(s: String?): String {
            val v = (s ?: "").trim().lowercase()
            // Single token only: anything with spaces/punctuation is
            // treated as content and dropped entirely.
            return if (v.matches(Regex("[a-z][a-z0-9-]{0,31}"))) v else ""
        }
        val t = clean(tag).ifBlank { "unknown" }
        val ty = clean(type)
        val r = clean(role)
        return buildString {
            append(t)
            if (ty.isNotBlank()) append("[type=").append(ty).append(']')
            if (r.isNotBlank()) append("[role=").append(r).append(']')
        }
    }

    fun header(time: String, who: String, tabMode: String, host: String): String =
        "[$time] who=$who tab=$tabMode host=${host.ifBlank { "-" }}"
}

/**
 * Page-side observation for the browser log. Installed only while
 * the Browser log setting is ON; removed when toggled off and
 * re-installed after navigation. Listeners are passive and
 * capture-phase observation only: they never preventDefault,
 * never stop propagation, never read text/values/clipboard.
 * Events queue in-page (bounded) until Android drains them after
 * a touch sequence ends.
 */
object BrowserLogProbe {
    const val MAX_QUEUED_EVENTS = 500

    val INSTALL_JS: String = """
        (function () {
          try {
            if (window.__tovBrowserLogInstalled) return 'already';
            window.__tovBrowserLogInstalled = true;
            window.__tovBrowserLogQueue = [];
            function desc(el) {
              try {
                if (!el || !el.tagName) return {tag:'unknown',type:'',role:''};
                return {
                  tag: String(el.tagName).toLowerCase(),
                  type: String(el.getAttribute && el.getAttribute('type') || ''),
                  role: String(el.getAttribute && el.getAttribute('role') || '')
                };
              } catch (e) { return {tag:'unknown',type:'',role:''}; }
            }
            function viewport() {
              try {
                var vv = window.visualViewport;
                return {
                  innerW: window.innerWidth || 0,
                  innerH: window.innerHeight || 0,
                  docClientW: document.documentElement ? document.documentElement.clientWidth : 0,
                  docClientH: document.documentElement ? document.documentElement.clientHeight : 0,
                  vvScale: vv ? vv.scale : 1,
                  vvOffsetX: vv ? vv.offsetLeft : 0,
                  vvOffsetY: vv ? vv.offsetTop : 0,
                  scrollX: window.scrollX || 0,
                  scrollY: window.scrollY || 0
                };
              } catch (e) { return {}; }
            }
            function record(e) {
              try {
                var q = window.__tovBrowserLogQueue;
                if (!q || q.length >= $MAX_QUEUED_EVENTS) return;
                var cx = (typeof e.clientX === 'number') ? e.clientX : null;
                var cy = (typeof e.clientY === 'number') ? e.clientY : null;
                var touch = (e.changedTouches && e.changedTouches[0]) || null;
                if (cx === null && touch) { cx = touch.clientX; cy = touch.clientY; }
                var top = null;
                if (cx !== null && cy !== null && document.elementFromPoint) {
                  top = desc(document.elementFromPoint(cx, cy));
                }
                q.push({
                  type: String(e.type || ''),
                  t: Math.round(performance.now()),
                  clientX: cx, clientY: cy,
                  pageX: (typeof e.pageX === 'number') ? e.pageX : (touch ? touch.pageX : null),
                  pageY: (typeof e.pageY === 'number') ? e.pageY : (touch ? touch.pageY : null),
                  pointerType: String(e.pointerType || ''),
                  isTrusted: !!e.isTrusted,
                  pressure: (typeof e.pressure === 'number') ? e.pressure : null,
                  width: (typeof e.width === 'number') ? e.width : null,
                  height: (typeof e.height === 'number') ? e.height : null,
                  target: desc(e.target),
                  top: top,
                  viewport: viewport()
                });
              } catch (err) {}
            }
            var types = ['pointerover','pointerenter','pointerdown','pointermove',
              'pointerup','pointerout','pointerleave','pointercancel',
              'touchstart','touchmove','touchend','touchcancel',
              'mouseover','mouseenter','mousemove','mousedown','mouseup','click'];
            window.__tovBrowserLogRecord = record;
            window.__tovBrowserLogTypes = types;
            types.forEach(function (t) {
              window.addEventListener(t, record, {capture: true, passive: true});
            });
            ['play','pause'].forEach(function (t) {
              window.addEventListener(t, function (e) {
                try {
                  var q = window.__tovBrowserLogQueue;
                  if (!q || q.length >= $MAX_QUEUED_EVENTS) return;
                  q.push({type: 'media-' + t, t: Math.round(performance.now()),
                    target: desc(e.target), viewport: viewport()});
                } catch (err) {}
              }, {capture: true, passive: true});
            });
            return 'installed';
          } catch (e) { return 'error'; }
        })()
    """.trimIndent()

    val REMOVE_JS: String = """
        (function () {
          try {
            var record = window.__tovBrowserLogRecord;
            var types = window.__tovBrowserLogTypes || [];
            if (record) types.forEach(function (t) {
              window.removeEventListener(t, record, {capture: true, passive: true});
            });
            window.__tovBrowserLogInstalled = false;
            window.__tovBrowserLogQueue = [];
            window.__tovBrowserLogRecord = null;
            return 'removed';
          } catch (e) { return 'error'; }
        })()
    """.trimIndent()

    /** Drain queued page events as a JSON array string; clears the queue. */
    val DRAIN_JS: String = """
        (function () {
          try {
            var q = window.__tovBrowserLogQueue || [];
            window.__tovBrowserLogQueue = [];
            return JSON.stringify(q);
          } catch (e) { return '[]'; }
        })()
    """.trimIndent()
}
