package com.example.byokchat.browser

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer of page console lines (13/12/2026).
 *
 * The audit log file lives in the app's private folder, which the
 * user cannot read on the phone, so the browser screen offers
 * "Copy page log" backed by this buffer: the newest [capacity]
 * lines, plain text, ready to paste somewhere for diagnosis.
 */
class PageLogBuffer(private val capacity: Int = DEFAULT_CAPACITY) {

    private val lines = ArrayDeque<String>()

    /** Append one console line; returns the formatted line. */
    @Synchronized
    fun add(time: String, host: String, level: String, message: String): String {
        val line = format(time, host, level, message)
        lines.addLast(line)
        while (lines.size > capacity) lines.removeFirst()
        return line
    }

    /** The whole buffer as plain text, oldest line first. */
    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun size(): Int = lines.size

    companion object {
        const val DEFAULT_CAPACITY = 300
        const val MAX_MESSAGE_CHARS = 1000

        /** Cap one console message so a chatty page cannot flood the log. */
        fun truncate(message: String): String {
            val clean = message.replace("\r\n", "\n").replace('\r', '\n')
            return if (clean.length <= MAX_MESSAGE_CHARS) clean
            else clean.take(MAX_MESSAGE_CHARS) + "…[truncated]"
        }

        fun format(time: String, host: String, level: String, message: String): String {
            val h = host.ifBlank { "-" }
            val l = level.ifBlank { "LOG" }.uppercase()
            return "$time [$h] $l ${truncate(message)}"
        }

        /**
         * Console source URLs can carry query strings (tokens,
         * session ids); the log only needs to know which file
         * spoke, so query and fragment are dropped.
         */
        fun cleanSource(source: String): String =
            source.substringBefore('?').substringBefore('#').take(300)
    }
}


/**
 * Diagnostics gate (audit 16/12/2026): page console recording and
 * the PageProbe exist to diagnose broken pages, so they run only
 * while the Browser log setting is on. Off (the default) means
 * near-zero cost: no probe injected into pages, no console lines
 * formatted, buffered or written to file. On means the page log
 * copy/export feature works exactly as before.
 */
object PageDiagnostics {
    fun enabled(browserLog: Boolean): Boolean = browserLog
}

/**
 * One shared time formatter for log lines. Creating a
 * SimpleDateFormat per console line on the main thread was a
 * measurable cost on chatty pages; the formatter is not
 * thread-safe, so access is synchronized (still far cheaper than
 * constructing one per line).
 */
object SharedLogTime {
    private val format = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun now(): String = format.format(Date())

    @Synchronized
    fun of(date: Date): String = format.format(date)
}

/**
 * Batches page-console audit entries so a chatty page causes one
 * file write burst per batch instead of one launched IO task per
 * line. [add] returns the batch to write when it fills; the
 * caller also drains on a timer / on export via [drain].
 */
class PageConsoleBatcher(private val maxBatch: Int = DEFAULT_MAX_BATCH) {

    private val pending = ArrayDeque<Map<String, String>>()

    /** Queue one entry; non-null = write this batch now. */
    @Synchronized
    fun add(entry: Map<String, String>): List<Map<String, String>>? {
        pending.addLast(entry)
        return if (pending.size >= maxBatch) drainLocked() else null
    }

    /** Everything queued so far (timer flush / export / toggle off). */
    @Synchronized
    fun drain(): List<Map<String, String>> = drainLocked()

    @Synchronized
    fun pendingCount(): Int = pending.size

    private fun drainLocked(): List<Map<String, String>> {
        if (pending.isEmpty()) return emptyList()
        val batch = pending.toList()
        pending.clear()
        return batch
    }

    companion object {
        const val DEFAULT_MAX_BATCH = 50
    }
}

/**
 * Generic page-state probe (13/12/2026), injected when a page
 * finishes loading AND diagnostics are enabled (Browser log on;
 * see [PageDiagnostics]). It exists for pages that break silently —
 * no console error, just a drawer/menu that does not open — so
 * the state around a tap is still on record.
 *
 * Rules: same script for every site (nothing site-specific),
 * install-once guard, everything wrapped in try/catch so it can
 * never break the page, no network, and it never reads the value
 * of any input field. Everything it reports goes through
 * console.log with the "[tov-probe]" prefix, i.e. down the same
 * console path as the page's own messages.
 */
object PageProbe {

    /** Toggle-off: an installed probe goes quiet at once (no scan, no log). */
    const val DISABLE_SCRIPT: String =
        "(function(){try{window.__tovProbeEnabled=false;}catch(e){}})()"

    val SCRIPT: String = """
        (function () {
          try {
            window.__tovProbeEnabled = true;
            if (window.__tovProbeInstalled) return;
            window.__tovProbeInstalled = true;

            function clean(s, max) {
              try {
                s = String(s == null ? '' : s).replace(/\s+/g, ' ').trim();
                return s.length > max ? s.slice(0, max) + '…' : s;
              } catch (e) { return ''; }
            }
            function cls(el) {
              try { return clean(el.getAttribute && el.getAttribute('class'), 120); }
              catch (e) { return ''; }
            }
            function describe(el) {
              try {
                if (!el || !el.tagName) return '(unknown)';
                var out = String(el.tagName).toLowerCase();
                if (el.id) out += '#' + clean(el.id, 60);
                var c = cls(el);
                if (c) out += '.' + c.split(' ').join('.');
                var aria = el.getAttribute && el.getAttribute('aria-label');
                if (aria) out += ' aria-label="' + clean(aria, 60) + '"';
                var tag = String(el.tagName).toLowerCase();
                // Never read what the user typed: form fields get no text.
                if (tag !== 'input' && tag !== 'textarea' && tag !== 'select') {
                  var t = clean(el.innerText || el.textContent, 60);
                  if (t) out += ' "' + t + '"';
                }
                return out;
              } catch (e) { return '(describe failed)'; }
            }
            function log(msg) {
              try {
                if (window.__tovProbeEnabled === false) return;
                console.log('[tov-probe] ' + msg);
              } catch (e) {}
            }
            function describeShort(el) {
              try {
                if (!el || !el.tagName) return '(none)';
                var out = String(el.tagName).toLowerCase();
                if (el.id) out += '#' + clean(el.id, 60);
                var c = cls(el);
                if (c) out += '.' + c.split(' ').join('.');
                return out;
              } catch (e) { return '(describe failed)'; }
            }
            function measureViewportUnits() {
              // B31 trial: how tall 100vh/100dvh/100svh/100lvh really
              // compute in this WebView. One temporary element, kept
              // invisible and off-screen, removed in the same tick
              // before any paint, so the page never shows a trace.
              var units = ['vh', 'dvh', 'svh', 'lvh'];
              var out = [];
              var el = null;
              try {
                el = document.createElement('div');
                el.style.cssText = 'position:fixed;left:-10000px;top:0;' +
                  'width:1px;visibility:hidden;pointer-events:none;' +
                  'margin:0;padding:0;border:0;';
                (document.body || document.documentElement).appendChild(el);
                for (var i = 0; i < units.length; i++) {
                  el.style.height = '100' + units[i];
                  out.push(units[i] + '=' +
                    Math.round(el.getBoundingClientRect().height || 0));
                }
              } catch (e) {
                out.push('units-failed');
              } finally {
                try { if (el && el.parentNode) el.parentNode.removeChild(el); }
                catch (e2) {}
              }
              return out.join(' ');
            }
            function logEnv() {
              try {
                var vv = window.visualViewport;
                var scr = window.screen || {};
                log('env ua="' + clean(navigator.userAgent, 240) + '"' +
                    ' inner=' + Math.round(window.innerWidth || 0) + 'x' +
                    Math.round(window.innerHeight || 0) +
                    ' visual=' + (vv ? Math.round(vv.width || 0) + 'x' +
                      Math.round(vv.height || 0) : 'none') +
                    ' visualHeight=' + (vv ? Math.round(vv.height || 0) : 'none') +
                    ' dpr=' + (window.devicePixelRatio || '?') +
                    ' screen=' + Math.round(scr.width || 0) + 'x' +
                    Math.round(scr.height || 0) +
                    ' units ' + measureViewportUnits());
              } catch (e) { log('env (read failed)'); }
            }

            function scanPanels() {
              try {
                var body = document.body;
                var htmlStyle = document.documentElement ?
                  getComputedStyle(document.documentElement) : null;
                var bodyStyle = body ? getComputedStyle(body) : null;
                log('page html-class="' + cls(document.documentElement) +
                    '" body-class="' + (body ? cls(body) : '') +
                    '" html-height=' + (htmlStyle ? clean(htmlStyle.height, 40) : '?') +
                    ' body-height=' + (bodyStyle ? clean(bodyStyle.height, 40) : '?') +
                    ' body-overflow=' + (bodyStyle ? bodyStyle.overflow : '?') +
                    ' scrollY=' + Math.round(window.scrollY || 0));
                var groups = [
                  '[class*="drawer" i],[id*="drawer" i],[class*="sidebar" i],[id*="sidebar" i],' +
                    '[class*="sidenav" i],[id*="sidenav" i],[class*="offcanvas" i],[id*="offcanvas" i]',
                  '[role="navigation"],[role="dialog"],[role="menu"]',
                  '[class*="menu" i],[id*="menu" i],[class*="panel" i],[id*="panel" i]',
                  '[aria-hidden]',
                  'nav,[class*="nav" i],[id*="nav" i]'
                ];
                var seen = [];
                var pool = [];
                for (var g = 0; g < groups.length && pool.length < 60; g++) {
                  var found = document.querySelectorAll(groups[g]);
                  for (var i = 0; i < found.length && pool.length < 60; i++) {
                    if (seen.indexOf(found[i]) === -1) {
                      seen.push(found[i]);
                      pool.push({ el: found[i], rank: g });
                    }
                  }
                }
                function score(item) {
                  var el = item.el;
                  var s = (groups.length - item.rank) * 10;
                  try {
                    var st = getComputedStyle(el);
                    if (st.position === 'fixed' || st.position === 'absolute') s += 15;
                    var r = el.getBoundingClientRect();
                    if (r.width >= 150 && r.height >= 200) s += 10;
                    if (el.getAttribute && el.getAttribute('aria-hidden') !== null) s += 5;
                  } catch (e) {}
                  return s;
                }
                pool.sort(function (a, b) { return score(b) - score(a); });
                var top = pool.slice(0, 8);
                if (top.length === 0) log('panels: none found');
                for (var k = 0; k < top.length; k++) {
                  try {
                    var el2 = top[k].el;
                    var st2 = getComputedStyle(el2);
                    var r2 = el2.getBoundingClientRect();
                    var overflow = st2.overflowX === st2.overflowY ?
                      st2.overflowX : st2.overflowX + '/' + st2.overflowY;
                    log('panel ' + describe(el2) +
                        ' aria-hidden=' + (el2.getAttribute ? el2.getAttribute('aria-hidden') : null) +
                        ' display=' + st2.display +
                        ' visibility=' + st2.visibility +
                        ' opacity=' + st2.opacity +
                        ' transform=' + clean(st2.transform, 80) +
                        ' overflow=' + clean(overflow, 40) +
                        ' position=' + st2.position +
                        ' z-index=' + st2.zIndex +
                        ' background=' + clean(st2.backgroundColor, 40) +
                        ' height=' + clean(st2.height, 40) +
                        ' max-height=' + clean(st2.maxHeight, 40) +
                        ' rect=' + Math.round(r2.x) + ',' + Math.round(r2.y) + ',' +
                        Math.round(r2.width) + 'x' + Math.round(r2.height));
                  } catch (e) { log('panel (read failed)'); }
                }
                try {
                  if (top.length === 0) {
                    log('top none (no panel scanned)');
                  } else {
                    var firstRect = top[0].el.getBoundingClientRect();
                    var px = firstRect.x + firstRect.width / 2;
                    var py = firstRect.height === 0 ? 200 :
                      firstRect.y + firstRect.height / 2;
                    var hit = document.elementFromPoint(px, py);
                    log('top at ' + Math.round(px) + ',' + Math.round(py) +
                        ' panel=' + describeShort(top[0].el) +
                        ' hit=' + describeShort(hit));
                  }
                } catch (e) { log('top (read failed)'); }
              } catch (e) { log('scan failed: ' + clean(e && e.message, 120)); }
            }

            document.addEventListener('click', function (ev) {
              try {
                if (window.__tovProbeEnabled === false) return;
                log('click ' + describe(ev.target));
                setTimeout(scanPanels, 700);
              } catch (e) {}
            }, true);

            window.addEventListener('error', function (ev) {
              try {
                log('error: ' + clean(ev.message, 300) +
                    (ev.filename ? ' @ ' + clean(ev.filename, 160) + ':' + ev.lineno : ''));
              } catch (e) {}
            }, true);
            window.addEventListener('unhandledrejection', function (ev) {
              try {
                var reason = ev.reason;
                log('error: unhandled rejection: ' +
                    clean(reason && reason.message ? reason.message : reason, 300));
              } catch (e) {}
            });

            logEnv();
            log('installed on ' + clean(location.origin + location.pathname, 160));
          } catch (e) {}
        })();
    """.trimIndent()
}
