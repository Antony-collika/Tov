package com.example.byokchat.tools

import com.example.byokchat.browser.SensitiveFieldClassifier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

@Serializable
data class DistilledElement(
    val selector: String = "",
    val role: String = "",
    val label: String = "",
    val type: String = "",
    val isPassword: Boolean = false,
    val isLocked: Boolean = false,
    val sensitiveKind: String? = null,
    val valuePresent: Boolean = false,
    val depth: Int = 0,
    val bounds: DistilledBounds = DistilledBounds(),
    val mediaState: String? = null,
    val mediaTimeSec: Int? = null,
    val mediaDurationSec: Int? = null,
    val mediaMuted: Boolean = false,
    val mediaVolumePercent: Int? = null,
    val inView: Boolean = true,
    val compact: Boolean = false,
    val value: String? = null,
    val checked: Boolean? = null,
    val selected: Boolean? = null,
    val disabled: Boolean = false,
    val href: String? = null,
    val context: String = "",
    val fullText: String? = null,
    val fullTextLength: Int = 0,
    val valueLength: Int = 0,
    val labelLength: Int = 0,
    val autocomplete: String = "",
    val formAction: String = "",
    val formKey: String = "",
    val nearbyAmount: String = "",
    val placeholder: String = "",
    val fieldName: String = "",
    val fieldId: String = "",
    val ariaLabel: String = "",
)

fun mediaBucketSeconds(seconds: Double?): Int? {
    if (seconds == null || !seconds.isFinite() || seconds < 0) return null
    return (seconds.toInt() / 10) * 10
}

@Serializable
data class DistilledBounds(
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
data class DistilledPage(
    val elements: List<DistilledElement> = emptyList(),
    val below: List<BelowCandidate> = emptyList(),
    val belowTotal: Int = 0,
    val viewportWidth: Int = 0,
    val viewportHeight: Int = 0,
    val readyState: String = "",
    val overlayCoverage: Double = 0.0,
    val overlayVideo: Boolean = false,
    val mediaPresent: Boolean = false,
    val mediaPaused: Boolean = true,
    val mediaEnded: Boolean = false,
    val mediaErrorCode: Int? = null,
    val mediaNetworkState: Int = 0,
    val mediaReadyState: Int = 0,
    val mediaHasSource: Boolean = false,
    val mediaTimeSec: Int? = null,
    val mediaDurationSec: Int? = null,
    val mediaUnavailableText: Boolean = false,
    val mediaMuted: Boolean = false,
    val mediaVolumePercent: Int? = null,
    val fullscreen: Boolean = false,
    val textBlocksCapped: Boolean = false,
    val loginFields: List<LoginFieldInfo> = emptyList(),
)

@Serializable
data class LoginFieldInfo(
    val selector: String = "",
    val type: String = "",
    val autocomplete: String = "",
    val label: String = "",
    val hidden: Boolean = false,
    val formKey: String = "",
    val order: Int = 0,
)

object MediaStatusLine {
    fun line(page: DistilledPage): String? {
        if (!page.mediaPresent) return null
        if (page.mediaUnavailableText && page.mediaPaused) {
            return "media: unavailable, the page reports this video cannot be played"
        }
        page.mediaErrorCode?.let { code ->
            val cause = when (code) {
                1 -> "playback was aborted"
                2 -> "a network error stopped the download"
                3 -> "the media could not be decoded"
                4 -> "the player reports no playable source"
                else -> "player error code $code"
            }
            return "media: error, $cause"
        }
        if (page.mediaNetworkState == 3 ||
            (!page.mediaHasSource && page.mediaReadyState == 0)
        ) {
            return "media: not initialized yet; no source is connected. " +
                "This idle state is not proof the stream is broken"
        }
        val times = times(page)
        val sound = when {
            page.mediaMuted -> ", muted"
            page.mediaVolumePercent != null -> ", volume ${page.mediaVolumePercent}%"
            else -> ""
        }
        return when {
            page.mediaEnded -> "media: ended$times$sound"
            !page.mediaPaused && page.mediaReadyState >= 2 -> "media: playing$times$sound"
            !page.mediaPaused -> "media: loading, not ready yet$sound"
            page.mediaReadyState < 2 -> "media: loading, not ready yet$sound"
            else -> "media: paused$times$sound"
        }
    }

    private fun times(page: DistilledPage): String {
        val time = mediaBucketSeconds(page.mediaTimeSec?.toDouble())
        val duration = mediaBucketSeconds(page.mediaDurationSec?.toDouble())
        return when {
            time != null && duration != null ->
                " ${SnapshotBuilder.formatMediaTime(time)} / ${SnapshotBuilder.formatMediaTime(duration)}"
            time != null -> " ${SnapshotBuilder.formatMediaTime(time)}"
            else -> ""
        }
    }
}

@Serializable
data class BelowCandidate(
    val selector: String = "",
    val role: String = "",
    val label: String = "",
    val cardKey: String = "",
    val cardHeading: String = "",
    val cardMeta: List<String> = emptyList(),
    val href: String? = null,
    val labelLength: Int = 0,
)

object BelowFoldMerger {
    const val MAX_BELOW_ITEMS = 30
    const val MAX_COMPACT_LABEL = 180

    fun merge(candidates: List<BelowCandidate>, cap: Int = MAX_BELOW_ITEMS): List<DistilledElement> =
        mergeWithTotal(candidates, cap).first

    fun mergeWithTotal(
        candidates: List<BelowCandidate>,
        cap: Int = MAX_BELOW_ITEMS,
    ): Pair<List<DistilledElement>, Int> {
        val groups = linkedMapOf<String, MutableList<BelowCandidate>>()
        for (c in candidates) {
            val key = c.cardKey.ifBlank { c.selector }
            groups.getOrPut(key) { mutableListOf() } += c
        }
        val items = ArrayList<DistilledElement>()
        var total = 0
        for ((_, group) in groups) {
            val heading = group.firstNotNullOfOrNull { it.cardHeading.takeIf { h -> h.isNotBlank() } } ?: ""
            val main = group.firstOrNull { it.role == "link" && heading.isNotBlank() && it.label == heading }
                ?: group.filter { it.role == "link" }.maxByOrNull { it.label.length }
                ?: group.maxByOrNull { it.label.length }
                ?: continue
            val title = heading.ifBlank { main.label }
            if (title.isBlank()) continue
            total++
            if (items.size >= cap) continue
            val meta = group.flatMap { it.cardMeta }
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != title && !title.contains(it) }
                .distinct()
                .take(3)
            val joined = (listOf(title) + meta).joinToString(" · ")
            val label = joined.take(MAX_COMPACT_LABEL)
            items += DistilledElement(
                selector = main.selector,
                role = main.role,
                label = label,
                type = main.role,
                inView = false,
                compact = true,
                href = main.href,
                context = title,
                labelLength = maxOf(joined.length, main.labelLength),
            )
        }
        return items to total
    }
}

data class PageStateInfo(
    val readyState: String,
    val quietMs: Long,
    val viewportWidth: Int,
    val viewportHeight: Int,
) {
    val loaded: Boolean get() = readyState == "complete"
    val hasViewport: Boolean get() = viewportWidth > 0 && viewportHeight > 0
}

object PageStateProbe {
    val PROBE_JS: String = """
        (function() {
          if (!window.__tovSettle) {
            window.__tovSettle = { last: Date.now() };
            try {
              new MutationObserver(function() { window.__tovSettle.last = Date.now(); })
                .observe(document.documentElement, { childList: true, subtree: true, attributes: true, characterData: true });
            } catch (e) {}
          }
          return JSON.stringify({
            ready: document.readyState,
            quietMs: Date.now() - window.__tovSettle.last,
            w: window.innerWidth, h: window.innerHeight
          });
        })()
    """.trimIndent()

    @Serializable
    private data class ProbeJson(
        val ready: String = "",
        val quietMs: Long = 0,
        val w: Int = 0,
        val h: Int = 0,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(resultJson: String?): PageStateInfo? {
        if (resultJson.isNullOrBlank()) return null
        val trimmed = resultJson.trim()
        val inner = try {
            Json.decodeFromString<JsonPrimitive>(trimmed).content
        } catch (e: Exception) {
            trimmed
        }
        if (inner.isBlank() || inner == "null") return null
        return try {
            val p = json.decodeFromString<ProbeJson>(inner)
            PageStateInfo(p.ready, p.quietMs, p.w, p.h)
        } catch (e: Exception) {
            null
        }
    }
}

object StateLine {
    fun build(
        loaded: Boolean,
        stillLoadingWaitedSec: Int? = null,
        presentation: String?,
        inViewCount: Int,
        belowTotal: Int,
    ): String {
        val loadPart = when {
            loaded -> "loaded"
            stillLoadingWaitedSec != null -> "still loading after waiting ${stillLoadingWaitedSec}s"
            else -> "still loading"
        }
        val presentationPart = presentation?.let { "presentation: $it" }
            ?: "presentation: unknown"
        return "state: $loadPart · $presentationPart · $inViewCount elements in view · $belowTotal more below"
    }

    fun emptyReason(
        loaded: Boolean,
        presentation: String?,
        inViewCount: Int,
        belowTotal: Int,
    ): String? {
        if (inViewCount > 0) return null
        val belowNote = if (belowTotal > 0) " $belowTotal item(s) below the viewport are listed." else ""
        return when {
            presentation == "detached" || presentation == "offscreen layout" ->
                "snapshot empty: the AI tab is $presentation, so no elements could be seen " +
                    "in the viewport. Next step: navigate to the page or read it again after " +
                    "the page has had time to render.$belowNote"
            !loaded ->
                "snapshot empty: the page is still loading, so its elements are not ready yet. " +
                    "Next step: wait, then read the page again; do not report done from this.$belowNote"
            else ->
                "snapshot empty: the page loaded but no elements were found in view. " +
                    "Next step: scroll, or take a screenshot to see what is actually shown.$belowNote"
        }
    }
}

object BrowserGlance {
    fun domainOf(url: String): String = try {
        URI(url).host?.lowercase()?.removePrefix("www.") ?: ""
    } catch (e: Exception) {
        ""
    }

    fun isBlank(url: String): Boolean = url.isBlank() || url == "about:blank"

    fun line(id: String, url: String, title: String, isActive: Boolean): String {
        val active = if (isActive) " [active]" else ""
        if (isBlank(url)) return "- Blank AI tab (no page open yet) [tab_id=$id]$active"
        val rawName = title.trim().ifBlank { domainOf(url).ifBlank { "Untitled" } }
        val name = if (rawName.length <= 200) rawName
        else rawName.take(200) + "… [title cut for length: ${rawName.length} characters in full]"
        val domain = domainOf(url)
        val where = if (domain.isNotBlank() && name != domain) " · $domain" else ""
        return "- \"$name\"$where [tab_id=$id]$active"
    }

    fun render(tabs: List<Triple<String, String, String>>, activeId: String?): String {
        if (tabs.isEmpty()) {
            return "No AI tabs are open. Tabs the user opened themselves are private " +
                "and are never listed or read. Next step: web_url (action 'current_tab' or 'new_tab') " +
                "to open an AI tab, or ask the user to enable With AI on their tab."
        }
        return buildString {
            append("AI tabs (${tabs.size}):")
            for ((id, url, title) in tabs) {
                append("\n").append(line(id, url, title, id == activeId))
            }
        }
    }
}

object SnapshotReadiness {
    fun settled(loaded: Boolean, quietMs: Long, quietNeededMs: Long, viewportWidth: Int, viewportHeight: Int): Boolean =
        loaded && quietMs >= quietNeededMs && viewportWidth > 0 && viewportHeight > 0

    fun loadedAcceptable(loaded: Boolean, waitedMs: Long, acceptMs: Long, viewportWidth: Int, viewportHeight: Int): Boolean =
        loaded && waitedMs >= acceptMs && viewportWidth > 0 && viewportHeight > 0

    fun notReady(viewportWidth: Int, viewportHeight: Int, inViewCount: Int): Boolean =
        (viewportWidth <= 0 || viewportHeight <= 0) && inViewCount == 0

    const val NOT_READY_ERROR: String =
        "The page loaded but the browser tab is not on screen yet, so its viewport " +
            "has no size and no elements could be seen. This is not an empty page. " +
            "Ask the user to open the browser screen, then read the page again; " +
            "do not report the task done from this snapshot."
}

object OverlayDetector {
    const val COVERAGE_THRESHOLD = 5.0 / 9.0

    fun covering(coverage: Double, hasVideo: Boolean): Boolean =
        !hasVideo && coverage >= COVERAGE_THRESHOLD

    fun line(coverage: Double, hasVideo: Boolean): String? =
        if (covering(coverage, hasVideo)) {
            "overlay: a full-screen overlay is covering the page " +
                "(take a screenshot and judge by its content: close only " +
                "ads/notices; leave navigation menus and login/payment " +
                "dialogs alone; never accept consent)"
        } else {
            null
        }
}

object WebDomDistiller {

    val DISTILLER_JS: String = """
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
          // Full text behind a cut label, bounded per element and
          // per scan. The snapshot shows an excerpt and holds this
          // copy behind a marker (audit item 4); when the budget
          // runs out the full length is still reported, so the cut
          // is never silent.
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
          // The card around a below-viewport link: climb ancestors
          // while the text stays card-sized; keep the highest one
          // holding a heading or several interactive elements. The
          // text in that card is what gives the link its meaning.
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
          ${SensitiveFieldClassifier.jsFunction("sensitive")}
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
              l = el.getAttribute('placeholder') || el.getAttribute('aria-placeholder') || '';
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
            // Editable content is a value, never a label: a
            // contenteditable/textarea label comes only from
            // aria/placeholder/label element above.
            if (!l && !el.isContentEditable && el.tagName !== 'TEXTAREA' &&
                el.tagName !== 'SELECT') l = (el.innerText || el.textContent || '');
            return l;
          }
          function labelOf(el, role, sens) {
            return clean(labelRawOf(el, role, sens));
          }
          // Chunk 3: form context for action classification.
          // Destination keeps host + path only (a query string
          // can carry tokens); amount is the first money text in
          // the enclosing form or card, never a field value.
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
              disabled: !!el.disabled || el.getAttribute('aria-disabled') === 'true',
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
              } else if (el.tagName === 'INPUT' && el.type !== 'checkbox' && el.type !== 'radio' && el.value) {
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
          // Collect from the top document, open shadow roots and
          // same-origin iframes. Selector prefixes use ' >>> ' so the
          // driver can resolve through the same boundary. Closed
          // shadow roots and cross-origin frames stay opaque; the
          // frame element itself is listed so the agent knows it is
          // there instead of seeing a silent gap.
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
            // Shadow hosts that are not themselves interactive.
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
            // Below the viewport: only actionable link/button items,
            // collected raw with their card context and merged into
            // one compact item per card on the Kotlin side. Headings
            // below are not choices by themselves; they travel as
            // card context instead.
            if (!isVisible(el) && !(media && media.state === 'playing')) {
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
            var long = sens ? null : longText(rawLabel);
            if (!label && role !== 'textbox' && role !== 'checkbox' && role !== 'radio' && role !== 'img' && role !== 'canvas' && role !== 'iframe' && !media) continue;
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
              ariaLabel: clean(el.getAttribute('aria-label') || '')
            });
          }
          // Identical selector paths (duplicate cards beyond the
          // path depth) get an occurrence marker the driver resolves
          // with querySelectorAll, so a ref click hits its own card.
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
          // Overlay covering the page? Sample a 3x3 grid: at each
          // point, climb from the topmost element to a large
          // fixed/absolute ancestor. Report coverage only; the
          // app never removes an unknown overlay (it may be a
          // login or consent dialog the user must see).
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
          // Primary media element, visible or not: a broken player
          // must still be reported (12/12/2026). Playing wins, then
          // the largest element, then the first.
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
          // Sign-in fields for the autofill policy, hidden ones
          // included; kinds and selectors only, never values.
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
    """.trimIndent()

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(resultJson: String?): DistilledPage {
        if (resultJson.isNullOrBlank()) return DistilledPage()
        val trimmed = resultJson.trim()
        val inner = try {
            Json.decodeFromString<JsonPrimitive>(trimmed).content
        } catch (e: Exception) {
            trimmed
        }
        return try {
            json.decodeFromString<DistilledPage>(inner)
        } catch (e: Exception) {
            DistilledPage()
        }
    }
}

data class RefEntry(val ref: Int, val element: DistilledElement)

object FindMatcher {
    fun matches(entries: List<RefEntry>, query: String): List<RefEntry> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        return entries.mapNotNull { entry ->
            val score = score(entry.element, q)
            if (score <= 0) null else entry to score
        }.sortedWith(
            compareByDescending<Pair<RefEntry, Int>> { it.second }
                .thenBy { it.first.element.compact }
                .thenBy { it.first.ref },
        ).map { it.first }
    }

    fun isActionable(element: DistilledElement): Boolean =
        !element.disabled && element.role.lowercase() in setOf(
            "link", "button", "textbox", "checkbox", "radio", "combobox", "option",
        )

    private fun score(element: DistilledElement, query: String): Int {
        val label = normalize(element.label)
        val context = normalize(element.context)
        val href = normalize(element.href.orEmpty())
        val value = normalize(element.value.orEmpty())
        var score = when {
            label == query -> 100
            label.startsWith(query) -> 90
            label.contains(query) -> 80
            context == query -> 70
            context.contains(query) -> 60
            value.contains(query) -> 50
            href.contains(query) -> 40
            else -> 0
        }
        if (score > 0 && isActionable(element)) score += 5
        if (score > 0 && !element.compact) score += 2
        return score
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()
}

class RefMap {
    private val byKey = linkedMapOf<String, Int>()
    private var nextRef = 1
    private var currentRefs = emptySet<Int>()
    private var latestByRef = emptyMap<Int, DistilledElement>()

    private fun keyOf(el: DistilledElement): String =
        el.selector + "\n" + el.role + "\n" + el.label

    fun snapshot(elements: List<DistilledElement>): List<RefEntry> {
        val seen = mutableMapOf<String, Int>()
        val entries = elements.map { el ->
            val base = keyOf(el)
            val occurrence = seen.getOrPut(base) { 0 }
            seen[base] = occurrence + 1
            val key = if (occurrence == 0) base else "$base#$occurrence"
            val ref = byKey.getOrPut(key) { nextRef++ }
            RefEntry(ref, el)
        }
        currentRefs = entries.map { it.ref }.toSet()
        latestByRef = entries.associate { it.ref to it.element }
        return entries
    }

    fun isStale(ref: Int): Boolean = ref !in currentRefs

    fun resolve(ref: Int): DistilledElement? =
        if (isStale(ref)) null else latestByRef[ref]

    fun reset() {
        byKey.clear()
        currentRefs = emptySet()
        latestByRef = emptyMap()
        nextRef = 1
    }
}

data class SnapshotLongBlock(
    val placeholder: String,
    val label: String,
    val text: String,
    val totalChars: Int,
    val notHeldNote: String? = null,
)

object SnapshotBuilder {
    const val SNAPSHOT_MAX_CHARS = 20_000
    const val TRUNCATION_NOTE =
        "…snapshot cut for length — the omitted elements are counted above; " +
            "scroll, use web_find, or read the page text with web_get_text"

    fun build(
        pageUrl: String,
        pageTitle: String,
        entries: List<RefEntry>,
        maxChars: Int = SNAPSHOT_MAX_CHARS,
        belowEntries: List<RefEntry> = emptyList(),
        belowTotal: Int = belowEntries.size,
        textBlocksCapped: Boolean = false,
    ): String = buildWithBlocks(
        pageUrl, pageTitle, entries, maxChars, belowEntries, belowTotal,
        textBlocksCapped, placeholders = false,
    ).first

    fun buildWithBlocks(
        pageUrl: String,
        pageTitle: String,
        entries: List<RefEntry>,
        maxChars: Int = SNAPSHOT_MAX_CHARS,
        belowEntries: List<RefEntry> = emptyList(),
        belowTotal: Int = belowEntries.size,
        textBlocksCapped: Boolean = false,
        placeholders: Boolean = true,
    ): Pair<String, List<SnapshotLongBlock>> {
        val renderer = Renderer(placeholders)
        val header = "Page: ${excerpt(pageTitle, 200)} (${excerpt(pageUrl, 300)})" +
            cutNote("title", pageTitle.length, 200) + cutNote("address", pageUrl.length, 300)
        val inViewLines = entries.map { (ref, el) ->
            "  ".repeat(el.depth.coerceIn(0, 10)) + renderer.renderLine(ref, el)
        }
        val belowLines = belowEntries.map { (ref, el) -> renderer.renderCompactLine(ref, el) }
        val belowRemaining = (belowTotal - belowEntries.size).coerceAtLeast(0)

        val belowText = if (belowLines.isEmpty()) "" else
            "Below (compact, click ref to open):\n" + belowLines.joinToString("\n") +
                if (belowRemaining > 0) "\n+$belowRemaining more below" else ""
        val reserve = minOf(belowText.length, 4_000) + 400
        val lines = mutableListOf(header)
        if (belowLines.isNotEmpty()) lines += "In view:"
        var used = lines.sumOf { it.length + 1 }
        fun effective(line: String): Int =
            line.length + 1 + if ("⟦long-block:" in line) 90 else 0
        var shownInView = 0
        for (line in inViewLines) {
            if (used + effective(line) > maxChars - reserve && shownInView > 0) break
            lines += line
            used += effective(line)
            shownInView++
        }
        val omittedInView = inViewLines.size - shownInView
        var shownBelow = 0
        if (belowLines.isNotEmpty()) {
            lines += "Below (compact, click ref to open):"
            used += lines.last().length + 1
            for (line in belowLines) {
                if (used + effective(line) > maxChars - 400 && shownBelow > 0) break
                lines += line
                used += effective(line)
                shownBelow++
            }
            val notShownBelow = belowRemaining + (belowLines.size - shownBelow)
            if (notShownBelow > 0) lines += "+$notShownBelow more below"
        }
        if (omittedInView > 0) {
            lines += "… $omittedInView more element(s) in view not shown " +
                "(snapshot budget of about $maxChars characters). " +
                "Scroll, use web_find, or read the page text with web_get_text."
        }
        if (textBlocksCapped) {
            lines += "… more visible text blocks exist than the scan collects; " +
                "read the page text with web_get_text for the full text."
        }
        var text = lines.joinToString("\n")
        if (text.length > maxChars) {
            val cut = text.lastIndexOf('\n', maxChars - TRUNCATION_NOTE.length - 1)
                .takeIf { it > 0 } ?: (maxChars - TRUNCATION_NOTE.length - 1).coerceAtLeast(0)
            val droppedLines = text.substring(cut).count { it == '\n' }
            text = text.substring(0, cut) +
                "\n… $droppedLines more snapshot line(s) not shown.\n" + TRUNCATION_NOTE
        }
        return text to renderer.blocks
    }

    private fun excerpt(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max) + "…"

    private fun cutNote(what: String, fullLength: Int, shown: Int): String =
        if (fullLength <= shown) ""
        else " [$what cut for length: $fullLength characters in full]"

    internal fun formatMediaTime(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        val hours = s / 3600
        val minutes = (s % 3600) / 60
        val seconds = s % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }

    internal fun renderCompactLine(ref: Int, el: DistilledElement): String =
        Renderer(placeholders = false).renderCompactLine(ref, el)

    internal fun renderLine(ref: Int, el: DistilledElement): String =
        Renderer(placeholders = false).renderLine(ref, el)

    private class Renderer(private val placeholders: Boolean) {
        val blocks = mutableListOf<SnapshotLongBlock>()

        private fun block(label: String, text: String, totalChars: Int): String {
            if (!placeholders) {
                return "[stored copy of the full $totalChars characters is held " +
                    "by the app when this snapshot reaches the agent]"
            }
            val placeholder = "⟦long-block:${blocks.size}:$totalChars:" +
                Integer.toHexString(text.hashCode()) + "⟧"
            blocks += SnapshotLongBlock(
                placeholder = placeholder,
                label = label,
                text = text,
                totalChars = totalChars,
                notHeldNote = if (totalChars > text.length) {
                    "The held copy is the first ${text.length} of $totalChars " +
                        "characters; read the live page with web_get_text for the rest."
                } else null,
            )
            return placeholder
        }

        fun renderCompactLine(ref: Int, el: DistilledElement): String {
            val cut = if (el.labelLength > el.label.length) {
                " …[label cut for length: ${el.labelLength} characters in full; " +
                    "read it with web_get_text ref=$ref]"
            } else ""
            return "- [ref=$ref] ${el.label.replace("\n", " ")}$cut"
        }

        fun renderLine(ref: Int, el: DistilledElement): String {
            if (el.isLocked) {
                val generic = when (el.sensitiveKind) {
                    "otp" -> "One-time code"
                    "payment" -> "Payment"
                    "identity" -> "Identity document"
                    else -> "Password"
                }
                return """- textbox "$generic" [ref=$ref] [locked]"""
            }
            if (el.role == "text") {
                val total = maxOf(el.fullTextLength, el.labelLength)
                if (total <= el.label.length) return "- text: ${el.label}"
                val held = el.fullText?.let {
                    " " + block("text block on the page", it, total)
                } ?: " [the full text was not held; read the page with web_get_text]"
                return "- text: ${el.label} …[text cut for length: $total " +
                    "characters in full.$held]"
            }
            if (el.mediaState != null || el.role == "video" || el.role == "audio") {
                val label = el.label.replace("\"", "'")
                val name = if (label.isEmpty()) "- ${el.role} [ref=$ref]"
                else "- ${el.role} \"$label\" [ref=$ref]"
                val state = el.mediaState ?: return name + longLabelNote(ref, el)
                val time = mediaBucketSeconds(el.mediaTimeSec?.toDouble())
                val duration = mediaBucketSeconds(el.mediaDurationSec?.toDouble())
                val times = when {
                    time != null && duration != null ->
                        " ${formatMediaTime(time)} / ${formatMediaTime(duration)}"
                    time != null -> " ${formatMediaTime(time)}"
                    else -> ""
                }
                val sound = when {
                    el.mediaMuted -> ", muted"
                    el.mediaVolumePercent != null -> ", volume ${el.mediaVolumePercent}%"
                    else -> ""
                }
                return "$name [$state$sound$times]" + longLabelNote(ref, el)
            }
            val label = el.label.replace("\"", "'")
            val base = if (label.isEmpty()) {
                "- ${el.role} [ref=$ref]"
            } else {
                """- ${el.role} "$label" [ref=$ref]"""
            }
            val state = buildString {
                if (el.context.isNotBlank() && el.context != el.label) {
                    val shownContext = el.context.replace("\"", "'").take(80)
                    append(" (in: $shownContext")
                    if (el.context.length > 80) {
                        append(" …[context cut for length: ${el.context.length} characters in full]")
                    }
                    append(")")
                }
                el.value?.takeIf { it.isNotEmpty() }?.let { value ->
                    val total = maxOf(el.valueLength, value.length)
                    append(" [value=\"${value.replace("\"", "'").take(80)}\"")
                    if (total > 80) {
                        append(
                            " cut for length: $total characters in full; " +
                                "read it with web_get_text ref=$ref",
                        )
                    }
                    append("]")
                }
                el.checked?.let { append(if (it) " [checked]" else " [unchecked]") }
                el.selected?.let { if (it) append(" [selected]") }
                if (el.disabled) append(" [disabled]")
                el.href?.takeIf { it.isNotBlank() }?.let { href ->
                    if (href.length <= 120) {
                        append(" [href=$href]")
                    } else {
                        append(
                            " [href=${href.take(120)}… cut for length: " +
                                "${href.length} characters in full. " +
                                block("link address", href, href.length) + "]",
                        )
                    }
                }
            }
            return base + state + longLabelNote(ref, el)
        }

        private fun longLabelNote(ref: Int, el: DistilledElement): String {
            val total = maxOf(el.fullTextLength, el.labelLength)
            if (total <= el.label.length) return ""
            val held = el.fullText?.let {
                " " + block("${el.role} element text", it, total)
            } ?: ""
            return " [label cut for length: $total characters in full; " +
                "read it in full with web_get_text ref=$ref.$held]"
        }
    }
}

sealed interface CheckpointResult {
    data object Allowed : CheckpointResult
    data class Blocked(val reason: String) : CheckpointResult
}

object ScriptCheckpoint {

    private val passwordSelector = Regex(
        """type\s*=\s*["']password["']|autocomplete\s*=\s*["'][^"']*\b(current-password|new-password|one-time-code|cc-[a-z-]+)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val passwordNameInQuery = Regex(
        """(querySelector(All)?|getElementById|getElementsByName|getElementsByTagName)\s*\([^)]*password[^)]*\)""",
        RegexOption.IGNORE_CASE,
    )
    private val domQuery = Regex(
        """(querySelector(All)?|getElementById|getElementsBy(Name|TagName|ClassName)|activeElement|forms\s*\[)""",
    )
    private val valueRead = Regex("""\.\s*value\b|\[\s*["']value["']\s*\]""")
    private val storageRead = Regex(
        """document\s*\.\s*cookie|localStorage|sessionStorage""",
    )
    private val fetchCall = Regex("""fetch\s*\(\s*(["'`])([^"'`]*)\1""")
    private val fetchCallNoLiteral = Regex("""fetch\s*\(""")
    private val xhrOpen = Regex(
        """\.open\s*\(\s*["'](?:GET|POST|PUT|PATCH|DELETE|HEAD)["']\s*,\s*(["'`])([^"'`]*)\1""",
        RegexOption.IGNORE_CASE,
    )
    private val xhrCtor = Regex("""new\s+XMLHttpRequest\s*\(""")
    private val wsCall = Regex("""new\s+WebSocket\s*\(\s*(["'`])([^"'`]*)\1""")
    private val wsCallNoLiteral = Regex("""new\s+WebSocket\s*\(""")
    private val beaconCall = Regex("""sendBeacon\s*\(\s*(["'`])([^"'`]*)\1""")
    private val beaconCallNoLiteral = Regex("""sendBeacon\s*\(""")
    private val ajaxCall = Regex("""\$\s*\.\s*ajax\s*\(\s*(["'`])([^"'`]*)\1""")
    private val ajaxCallNoLiteral = Regex("""\$\s*\.\s*ajax\s*\(""")
    private val eventSourceCall = Regex("""new\s+EventSource\s*\(\s*(["'`])([^"'`]*)\1""")
    private val eventSourceNoLiteral = Regex("""new\s+EventSource\s*\(""")
    private val navigation = Regex(
        """\blocation\s*(\.\s*(href|assign|replace)\b|=)|\b(window|document|top|parent|self)\s*\.\s*location\b|\[\s*["']location["']\s*\]""",
    )
    private val windowOpen = Regex("""\bwindow\s*\.\s*open\s*\(|\[\s*["']open["']\s*\]\s*\(""")
    private val formSubmit = Regex("""\.\s*(submit|requestSubmit)\s*\(""")
    private val codeGen = Regex("""\beval\s*\(|new\s+Function\s*\(|\bimport\s*\(""")
    private val clipboardAccess = Regex(
        """\.\s*clipboard\b|\bClipboardItem\b|execCommand\s*\(\s*["'`](copy|paste|cut)["'`]""",
        RegexOption.IGNORE_CASE,
    )
    private val codeGenIndirect = Regex(
        """\bFunction\s*\(|\(\s*0\s*,\s*eval\s*\)|\.\s*constructor\s*\.\s*constructor\b|\[\s*["'`]constructor["'`]\s*\]|String\s*\.\s*fromCharCode\s*\(|set(Timeout|Interval)\s*\(\s*["'`]""",
    )
    private val reflectAccess = Regex(
        """\bReflect\s*\.\s*(get|apply|construct)\s*\(""",
    )
    private val dynamicGlobalAccess = Regex(
        """\b(window|globalThis|self|navigator)\s*\[\s*(?!["'`][A-Za-z_$][A-Za-z0-9_$]*["'`]\s*\])""",
    )
    private val literalGlobalAccess = Regex(
        """\b(window|globalThis|self|navigator)\s*\[\s*["'`]([A-Za-z_$][A-Za-z0-9_$]*)["'`]\s*\]""",
    )
    private val SENSITIVE_API_NAMES = setOf(
        "fetch", "XMLHttpRequest", "sendBeacon", "clipboard",
        "eval", "Function", "WebSocket", "EventSource",
        "localStorage", "sessionStorage", "cookie", "location",
        "open",
    )
    private val apiAlias = Regex(
        """(?:=|:|,|\()\s*(?:window\s*\.\s*|globalThis\s*\.\s*|navigator\s*\.\s*)?(fetch|XMLHttpRequest|sendBeacon|WebSocket|EventSource)\b(?!\s*\()|\{[^}]*\b(fetch|XMLHttpRequest|sendBeacon|clipboard)\b[^}]*\}\s*=""",
    )
    private val clickCall = Regex("""\.\s*click\s*\(""")
    private val execCommandCall = Regex(
        """execCommand\s*\(\s*(?:(["'`])([^"'`]*)\1)?""",
        RegexOption.IGNORE_CASE,
    )
    private val SAFE_EXEC_COMMANDS = setOf(
        "bold", "italic", "underline", "strikethrough",
        "inserttext", "insertparagraph", "selectall", "undo",
        "redo", "removeformat",
    )
    private val sensitiveClickContext = Regex(
        """type\s*=\s*["']submit["']|\[type=["']?submit|\b(submit|send|pay|checkout|buy|purchase|transfer|delete|xoa)\b|place\s*order|remove\s*account|confirm\s*payment|thanh\s*toan|dat\s*hang|mua\s*ngay|chuyen\s*tien""",
        RegexOption.IGNORE_CASE,
    )
    private val stringJoin = Regex(
        """(["'`])[^"'`]*\1(?:\s*\+\s*(["'`])[^"'`]*\2)+""",
    )
    private val stringLiteral = Regex("""["'`]([^"'`]*)["'`]""")
    private val htmlRead = Regex("""\.\s*(innerHTML|outerHTML)\b""")
    private val srcAssign = Regex("""\.\s*src\s*=\s*(["'`])([^"'`]*)\1""")
    private val srcAssignAny = Regex("""\.\s*src\s*=""")
    private val actionAssign = Regex("""\.\s*action\s*=""")
    private val imageCtor = Regex("""new\s+Image\s*\(""")

    fun check(code: String, pageOrigin: String): CheckpointResult {
        if (passwordSelector.containsMatchIn(code) || passwordNameInQuery.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code selects a password, one-time-code or payment field. Those fields are locked and cannot be read by code.",
            )
        }
        if (storageRead.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code reads cookies or browser storage (document.cookie, localStorage or sessionStorage). That is not allowed.",
            )
        }
        if (navigation.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code tries to navigate the page away (location). Scripts may read and act on this page, not leave it — use the navigate tool instead.",
            )
        }
        if (windowOpen.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code tries to open a new window or tab (window.open). That is not allowed in a script.",
            )
        }
        if (formSubmit.containsMatchIn(code) || actionAssign.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code tries to submit a form or change where a form sends its data. Use the page tools so the user sees the step.",
            )
        }
        if (codeGen.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code generates or loads more code (eval, Function or import), which cannot be checked. Write the steps directly.",
            )
        }
        if (clipboardAccess.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code uses the clipboard (navigator.clipboard or execCommand copy/paste). Scripts may not read or write the clipboard.",
            )
        }
        for (m in execCommandCall.findAll(code)) {
            if (m.groupValues[2].lowercase() !in SAFE_EXEC_COMMANDS) {
                return CheckpointResult.Blocked(
                    "The code uses execCommand with a command that cannot be verified as plain formatting. Clipboard commands (copy/paste) are not allowed in a script.",
                )
            }
        }
        if (codeGenIndirect.containsMatchIn(code) ||
            reflectAccess.containsMatchIn(code)
        ) {
            return CheckpointResult.Blocked(
                "The code reaches code generation indirectly (Function, indirect eval, a constructor chain, Reflect, or a timer with code text), which cannot be checked. Write the steps directly.",
            )
        }
        if (dynamicGlobalAccess.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code looks up a browser feature by a computed name (window[...] with a variable or joined text), which cannot be checked. Name the feature directly.",
            )
        }
        for (m in literalGlobalAccess.findAll(code)) {
            if (m.groupValues[2] in SENSITIVE_API_NAMES) {
                return CheckpointResult.Blocked(
                    "The code reaches ${m.groupValues[2]} through bracket lookup (${m.groupValues[1]}['${m.groupValues[2]}']) instead of naming it directly, which cannot be checked.",
                )
            }
        }
        if (apiAlias.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code copies a network or clipboard feature (fetch, XMLHttpRequest, sendBeacon) into a variable, which hides later calls from this check. Call it by its own name.",
            )
        }
        for (m in stringJoin.findAll(code)) {
            val joined = stringLiteral.findAll(m.value)
                .joinToString("") { it.groupValues[1] }
            if (SENSITIVE_API_NAMES.any { it in joined }) {
                return CheckpointResult.Blocked(
                    "The code builds a sensitive feature name by joining text pieces, which cannot be checked. Name the feature directly.",
                )
            }
        }
        for (m in clickCall.findAll(code)) {
            val from = maxOf(0, m.range.first - 300)
            val to = minOf(code.length, m.range.last + 60)
            if (sensitiveClickContext.containsMatchIn(code.substring(from, to))) {
                return CheckpointResult.Blocked(
                    "The code clicks a send, submit or sensitive control with click(). Use the page tools so the user sees and approves that step.",
                )
            }
        }
        if (htmlRead.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code reads raw page HTML (innerHTML/outerHTML), which can carry hidden field values. Read visible text instead.",
            )
        }
        if (imageCtor.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code creates an image element, a classic way to send data out in a URL. That is not allowed in a script.",
            )
        }
        for (m in srcAssign.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (srcAssignAny.findAll(code).count() > srcAssign.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code sets an element source (src) to a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        if (valueRead.containsMatchIn(code) && domQuery.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code reads an input value (.value) from the page. Use the page tools to read field content instead.",
            )
        }
        for (m in fetchCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (fetchCallNoLiteral.findAll(code).count() > fetchCall.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code calls fetch() with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in xhrOpen.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (xhrCtor.findAll(code).count() > xhrOpen.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code opens a network request (XMLHttpRequest) with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in wsCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (wsCallNoLiteral.findAll(code).count() > wsCall.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code opens a WebSocket with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in beaconCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (beaconCallNoLiteral.findAll(code).count() > beaconCall.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code calls sendBeacon() with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in ajaxCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (ajaxCallNoLiteral.findAll(code).count() > ajaxCall.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code calls \$.ajax() with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in eventSourceCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (eventSourceNoLiteral.findAll(code).count() > eventSourceCall.findAll(code).count()) {
            return CheckpointResult.Blocked(
                "The code opens an EventSource stream with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        return CheckpointResult.Allowed
    }

    private fun checkUrl(url: String, pageOrigin: String): CheckpointResult.Blocked? {
        val trimmed = url.trim()
        if (trimmed.contains("\${") || trimmed.any { it.isWhitespace() } || trimmed.contains('\\')) {
            return CheckpointResult.Blocked(
                "The code contacts a destination built at runtime ($trimmed), which cannot be verified. Use a plain same-site URL.",
            )
        }
        if (trimmed.isEmpty() || trimmed.startsWith("/") && !trimmed.startsWith("//")) return null
        if (trimmed.startsWith("//")) {
            return CheckpointResult.Blocked(
                "The code contacts an external site ($trimmed), outside the page you are on.",
            )
        }
        val origin = try {
            val uri = URI(trimmed)
            if (uri.scheme == null) return null
            val port = if (uri.port == -1) "" else ":${uri.port}"
            "${uri.scheme.lowercase()}://${uri.host?.lowercase()}$port"
        } catch (e: Exception) {
            return CheckpointResult.Blocked(
                "The code contacts a destination that cannot be verified ($trimmed).",
            )
        }
        val expected = normalizeOrigin(pageOrigin)
        return if (origin == expected) null else CheckpointResult.Blocked(
            "The code contacts an external site ($origin), outside the page you are on ($expected).",
        )
    }

    internal fun normalizeOrigin(origin: String): String = try {
        val uri = URI(origin.trim())
        val port = if (uri.port == -1) "" else ":${uri.port}"
        "${uri.scheme.lowercase()}://${uri.host?.lowercase()}$port"
    } catch (e: Exception) {
        origin.trim().lowercase()
    }
}

data class TouchedRef(
    val ref: Int,
    val role: String,
    val label: String,
    val description: String,
)

data class LockedRef(val ref: Int, val kind: String)

data class InterpreterContext(
    val code: String,
    val touchedRefs: List<TouchedRef>,
    val lockedRefs: List<LockedRef>,
    val task: String,
    val pageUrl: String,
    val pageTitle: String,
) {
    fun render(): String = buildString {
        appendLine("Task: $task")
        appendLine("Page: $pageTitle ($pageUrl)")
        appendLine()
        appendLine("Code to review:")
        appendLine(code)
        appendLine()
        if (touchedRefs.isEmpty()) {
            appendLine("Elements the code touches: none identified.")
        } else {
            appendLine("Elements the code touches:")
            for (t in touchedRefs) {
                appendLine("- [ref=${t.ref}] ${t.role} \"${t.label}\" — ${t.description}")
            }
        }
        appendLine()
        if (lockedRefs.isEmpty()) {
            appendLine("Locked fields on this page: none.")
        } else {
            appendLine("Locked fields on this page (the code must not read these):")
            for (l in lockedRefs) {
                appendLine("- [ref=${l.ref}] ${l.kind} [locked]")
            }
        }
    }
}

object InterpreterContextBuilder {
    const val SYSTEM_PROMPT: String =
        "You review a short JavaScript snippet a browsing agent wants to run on a web page. " +
            "Explain in plain language what the code will do, using only the element descriptions given. " +
            "Then give a verdict: clean if it only reads or acts on the listed elements and stays on this page, " +
            "flagged if it touches a locked field, reads stored data, or contacts another site. " +
            "Answer in plain language a non-technical user can understand. Do not repeat the code."

    fun build(
        code: String,
        touchedRefs: List<TouchedRef>,
        lockedRefs: List<LockedRef>,
        task: String,
        pageUrl: String,
        pageTitle: String,
    ): InterpreterContext = InterpreterContext(
        code = code,
        touchedRefs = touchedRefs,
        lockedRefs = lockedRefs,
        task = task,
        pageUrl = pageUrl,
        pageTitle = pageTitle,
    )
}
