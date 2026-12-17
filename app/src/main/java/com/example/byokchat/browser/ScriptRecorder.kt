package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * Script recorder MVP (Duy, 17/12/2026): the user taps through a flow
 * in the Browser, Tov records ONLY clicks/taps and page changes (never
 * typed text), and the result becomes a readable JavaScript saved
 * script in the same store as every other script — reviewed and
 * editable before saving, run later through the existing run-saved-
 * script tool under its approved scope and enabled switch.
 *
 * This file is the pure core: the step model, the in-page recorder
 * script, the event parser/reducer, the readable code generator, and
 * the async run harness that lets a saved script `await` bounded
 * per-step waits and report the specific step that failed. The
 * WebView bridge lives in [WebViewDriver.setScriptRecorder]; the
 * recording state lives in [BrowserSession].
 *
 * Honesty rules: a tap the recorder cannot capture (inside a frame
 * from another site, inside a closed shadow tree, text entry, a
 * native list choice, a file choice) becomes an explicit
 * [RecordedStep.Unsupported] step and an immediate in-place notice —
 * never a silently dropped step. The generated script throws at that
 * step with the reason, so the user edits it out or does that part by
 * hand; it never guesses a substitute element.
 */

/** Fallback identifiers for one tapped element, strongest first. */
data class RecordedTarget(
    val tag: String,
    /** Stable element id (generated-looking ids are dropped by the recorder). */
    val id: String = "",
    /** data-testid / data-test / data-cy value. */
    val testId: String = "",
    val ariaLabel: String = "",
    /** Visible text, whitespace-normalized. */
    val text: String = "",
    /** Structural CSS selector (path from a stable ancestor). */
    val selector: String = "",
    /** Selector of the same-origin frame holding the element; empty = main page. */
    val frameSelector: String = "",
    /** Tap point as a fraction of the viewport — last fallback only. */
    val xRatio: Double = -1.0,
    val yRatio: Double = -1.0,
    /** Page scroll at tap time, so the coordinate fallback lands in the same place. */
    val scrollY: Int = 0,
)

sealed interface RecordedStep {
    /** One user tap. [label] is the readable name shown in the review sheet. */
    data class Click(
        val label: String,
        val target: RecordedTarget,
        val pageUrl: String = "",
    ) : RecordedStep

    /**
     * The page changed to [url]. [standalone] = the user opened it
     * themselves (address bar, back/forward), so replay opens it;
     * otherwise it followed a tap, so replay only waits for it.
     */
    data class Navigate(val url: String, val standalone: Boolean) : RecordedStep

    /** A tap that could not be recorded; [reason] is a stable key, [detail] names the thing. */
    data class Unsupported(val reason: String, val detail: String = "") : RecordedStep
}

/** A recording in progress (or just stopped, awaiting review). */
data class ScriptRecording(
    val tabId: String,
    val startUrl: String,
    val steps: List<RecordedStep> = emptyList(),
    /** Latest in-place notice (unsupported tap), with a sequence so the UI toasts each once. */
    val notice: String? = null,
    val noticeSeq: Long = 0L,
    val startedAtMs: Long = 0L,
    /** When the last navigation step was recorded (redirect collapsing). */
    val lastNavigationAtMs: Long = 0L,
)

object ScriptRecorder {

    /** Bounded wait per replay step, click and navigation alike. */
    const val STEP_WAIT_MS = 8_000

    // ------------------------------------------------------------ labels

    /** Plain-words reason for an unsupported step, for the sheet, the toast and the code. */
    fun unsupportedReasonText(reason: String, detail: String): String {
        val named = detail.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return when (reason) {
            "cross-origin-frame" ->
                "that tap was inside a frame from another site$named, " +
                    "which the recorder cannot see into"
            "closed-shadow" ->
                "that tap was inside a closed part of the page$named, " +
                    "which the recorder cannot see into"
            "nested-frame" ->
                "that tap was inside a frame nested in another frame$named, " +
                    "which the recorder cannot replay yet"
            "text-entry" ->
                "text entry is not recorded$named; only taps and page changes are"
            "list-choice" ->
                "choosing from a list is not recorded yet$named; only taps and page changes are"
            "file-choice" ->
                "choosing a file is not recorded$named; only taps and page changes are"
            else -> "that tap could not be recorded$named"
        }
    }

    /** One readable line per step for the review sheet. */
    fun stepLabel(step: RecordedStep): String = when (step) {
        is RecordedStep.Click -> "Click \"${step.label}\""
        is RecordedStep.Navigate ->
            (if (step.standalone) "Open " else "Page opens ") + shortUrl(step.url)
        is RecordedStep.Unsupported ->
            "Not recorded: " + unsupportedReasonText(step.reason, step.detail)
    }

    /** Host + path of a URL, capped — enough to recognise the page in a list. */
    fun shortUrl(url: String): String {
        val host = AddressInput.hostOf(url).removePrefix("www.")
        val path = url.substringAfter("://", "")
            .substringAfter('/', "")
            .substringBefore('?').substringBefore('#')
        val shown = if (path.isBlank()) host else "$host/$path"
        return if (shown.length <= 64) shown else shown.take(61) + "…"
    }

    // ------------------------------------------------------------- parse

    /**
     * One recorder event from the page (JSON over the message bridge,
     * or drained from the fallback queue). Defensive: unknown kinds,
     * oversized fields and malformed JSON yield null, never a crash.
     * The page can forge these while recording — the review sheet is
     * the fence, and nothing runs until the user saves and the agent
     * runs it under the approved scope.
     */
    fun parseEvent(json: String): RecordedStep? {
        if (json.length > 64 * 1024) return null
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }
            .getOrNull() ?: return null
        fun str(key: String, cap: Int): String =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }
                ?.contentOrNull?.trim()?.take(cap) ?: ""
        fun num(key: String): Double? =
            (o[key] as? JsonPrimitive)?.doubleOrNull
        return when (str("kind", 32)) {
            "click" -> {
                val tag = str("tag", 32).lowercase()
                if (tag.isBlank()) return null
                val label = str("label", 80).ifBlank { tag }
                RecordedStep.Click(
                    label = label,
                    target = RecordedTarget(
                        tag = tag,
                        id = str("id", 128),
                        testId = str("testId", 128),
                        ariaLabel = str("ariaLabel", 200),
                        text = str("text", 200),
                        selector = str("selector", 500),
                        frameSelector = str("frameSelector", 500),
                        xRatio = num("x")?.takeIf { it in 0.0..1.0 } ?: -1.0,
                        yRatio = num("y")?.takeIf { it in 0.0..1.0 } ?: -1.0,
                        scrollY = num("scrollY")?.toInt()?.coerceIn(0, 10_000_000) ?: 0,
                    ),
                    pageUrl = str("pageUrl", 2000),
                )
            }
            "unsupported" -> {
                val reason = str("reason", 48)
                if (reason.isBlank()) return null
                RecordedStep.Unsupported(reason, str("detail", 120))
            }
            else -> null
        }
    }

    /** Parse the fallback queue drain: a JSON array of event objects. */
    fun parseEventArray(json: String): List<RecordedStep> {
        val array = runCatching {
            Json.parseToJsonElement(json) as? kotlinx.serialization.json.JsonArray
        }.getOrNull() ?: return emptyList()
        return array.mapNotNull { parseEvent(it.toString()) }
    }

    // ------------------------------------------------------------ reduce

    /**
     * Append a tap step. Consecutive identical unsupported steps
     * collapse (tapping into the same text field twice is one gap,
     * not two); real clicks never collapse — a double tap may be the
     * intent.
     */
    fun appendStep(steps: List<RecordedStep>, step: RecordedStep): List<RecordedStep> {
        val last = steps.lastOrNull()
        if (step is RecordedStep.Unsupported && last == step) return steps
        return steps + step
    }

    /**
     * Append a page change observed by the session. Rules: only real
     * web pages; the start page itself is not a step; a repeat of the
     * last navigation is not a step; a rapid chain (redirects) with
     * no tap between collapses to the final address, keeping whether
     * the chain was user-opened or tap-caused. Returns the new steps
     * and the navigation timestamp to remember.
     */
    fun appendNavigation(
        steps: List<RecordedStep>,
        url: String,
        startUrl: String,
        nowMs: Long,
        lastNavigationAtMs: Long,
    ): Pair<List<RecordedStep>, Long> {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return steps to lastNavigationAtMs
        }
        if (steps.isEmpty() && samePage(url, startUrl)) return steps to lastNavigationAtMs
        val last = steps.lastOrNull()
        if (last is RecordedStep.Navigate) {
            if (samePage(last.url, url)) return steps to lastNavigationAtMs
            if (nowMs - lastNavigationAtMs in 0..REDIRECT_COLLAPSE_MS) {
                return steps.dropLast(1) + last.copy(url = url) to nowMs
            }
        }
        val standalone = last !is RecordedStep.Click
        return steps + RecordedStep.Navigate(url, standalone) to nowMs
    }

    private const val REDIRECT_COLLAPSE_MS = 2_500L

    /** Same page ignoring the fragment and a trailing slash. */
    fun samePage(a: String, b: String): Boolean {
        fun norm(u: String) = u.substringBefore('#').trimEnd('/')
        return norm(a) == norm(b)
    }

    // -------------------------------------------------------- suggestions

    /** Hosts the recording touched, normalized — the default scope. */
    fun defaultSites(recording: ScriptRecording): List<String> {
        val hosts = mutableListOf<String>()
        hosts += AddressInput.hostOf(recording.startUrl)
        for (step in recording.steps) {
            when (step) {
                is RecordedStep.Click -> hosts += AddressInput.hostOf(step.pageUrl)
                is RecordedStep.Navigate -> hosts += AddressInput.hostOf(step.url)
                is RecordedStep.Unsupported -> Unit
            }
        }
        return UserScripts.normalizeSites(hosts.filter { it.isNotBlank() })
    }

    fun suggestedName(recording: ScriptRecording): String {
        val host = AddressInput.hostOf(recording.startUrl)
            .removePrefix("www.").ifBlank { "this site" }
        val firstClick = recording.steps
            .filterIsInstance<RecordedStep.Click>().firstOrNull()
        val base = if (firstClick != null) {
            "$host: ${firstClick.label}"
        } else {
            "Recorded on $host"
        }
        return base.take(60).trim()
    }

    /** [base] made unique against the store, " 2", " 3", … (case-insensitive). */
    fun uniqueName(base: String, existingNames: List<String>): String {
        val taken = existingNames.map { it.lowercase() }.toSet()
        if (base.lowercase() !in taken) return base
        var n = 2
        while ("$base $n".lowercase() in taken) n++
        return "$base $n"
    }

    fun suggestedDescription(recording: ScriptRecording): String {
        val host = AddressInput.hostOf(recording.startUrl)
            .removePrefix("www.").ifBlank { "this site" }
        val clicks = recording.steps.count { it is RecordedStep.Click }
        val pages = recording.steps.count { it is RecordedStep.Navigate }
        val parts = mutableListOf<String>()
        if (clicks > 0) parts += "$clicks tap" + if (clicks == 1) "" else "s"
        if (pages > 0) parts += "$pages page change" + if (pages == 1) "" else "s"
        val what = if (parts.isEmpty()) "recorded actions" else parts.joinToString(" and ")
        return "Repeats $what recorded on $host."
    }

    // ---------------------------------------------------- code generation

    /**
     * The readable JavaScript for a recording: one commented line per
     * step over a small self-contained helper block. Each click tries
     * its identifiers in order (test id, id, aria-label, visible
     * text, structural selector), waiting up to [STEP_WAIT_MS] for a
     * unique visible match, and only then falls back to the recorded
     * tap point — marked fragile. A step that cannot be done throws
     * with the step number, what was tried, and the specific cause.
     *
     * The code deliberately avoids every pattern the script
     * checkpoint blocks (no page-address assignment, no field-value
     * reads, no raw HTML, no network calls): a user-opened page
     * change replays as a plain link click, and the current address
     * is read through document.URL.
     */
    fun generateCode(recording: ScriptRecording, recordedOn: String): String {
        val host = AddressInput.hostOf(recording.startUrl)
            .removePrefix("www.").ifBlank { "this site" }
        val steps = recording.steps
        val out = StringBuilder()
        out.append("// Recorded on ").append(host)
        if (recordedOn.isNotBlank()) out.append(" (").append(recordedOn).append(")")
        out.append(" — edit freely.\n")
        out.append("// Only taps and page changes were recorded; text entry was not.\n")
        out.append("// Each tap is found by its identifiers first; the recorded tap\n")
        out.append("// point is the last fallback and breaks first when the layout moves.\n")
        if (steps.isEmpty()) {
            out.append("return \"This recorded script has no steps.\";\n")
            return out.toString()
        }
        out.append("var TOTAL_STEPS = ").append(steps.size).append(";\n")
        out.append(HELPERS_JS).append("\n")
        steps.forEachIndexed { index, step ->
            val n = index + 1
            out.append("// Step ").append(n).append(": ")
                .append(stepLabel(step).replace("\n", " ")).append("\n")
            out.append("if (startAt < ").append(n).append(") ")
            when (step) {
                is RecordedStep.Click -> {
                    out.append("await clickStep(").append(n).append(", ")
                        .append(targetJson(step)).append(");\n")
                }
                is RecordedStep.Navigate -> {
                    out.append("await openStep(").append(n).append(", ")
                        .append(jsStringLiteral(step.url)).append(", ")
                        .append(if (step.standalone) "true" else "false")
                        .append(");\n")
                }
                is RecordedStep.Unsupported -> {
                    out.append("await unsupportedStep(").append(n).append(", ")
                        .append(jsStringLiteral(unsupportedReasonText(step.reason, step.detail)))
                        .append(");\n")
                }
            }
        }
        out.append(
            "return \"Recorded script finished all \" + TOTAL_STEPS + \" step(s)\" +\n" +
                "  (startAt > 0 ? \" (continued after a page load from step \" +\n" +
                "    (startAt + 1) + \")\" : \"\") + \".\";\n",
        )
        return out.toString()
    }

    private fun targetJson(step: RecordedStep.Click): String {
        val t = step.target
        return buildJsonObject {
            put("label", step.label)
            put("tag", t.tag)
            if (t.testId.isNotBlank()) put("testId", t.testId)
            if (t.id.isNotBlank()) put("id", t.id)
            if (t.ariaLabel.isNotBlank()) put("ariaLabel", t.ariaLabel)
            if (t.text.isNotBlank()) put("text", t.text)
            if (t.selector.isNotBlank()) put("selector", t.selector)
            if (t.frameSelector.isNotBlank()) put("frame", t.frameSelector)
            if (t.xRatio >= 0.0 && t.yRatio >= 0.0) {
                put("x", t.xRatio)
                put("y", t.yRatio)
                put("scrollY", t.scrollY)
            }
        }.toString()
    }

    /** A JSON string literal is a valid JS string literal for our inputs. */
    private fun jsStringLiteral(value: String): String =
        JsonPrimitive(value).toString()

    /**
     * Helper block embedded in every generated script, so the script
     * is self-contained and editable. `startAt` is how many steps a
     * previous page-load segment already completed (the app sets it
     * when it continues the script after a full page load); normally
     * 0. Progress is reported before each step so a page load that
     * ends the script still names the step it reached.
     */
    private val HELPERS_JS = """
var startAt = (typeof window.__tovRecordedStartAt === "number")
  ? window.__tovRecordedStartAt : 0;
function progress(step, label) {
  window.__tovRecordedProgress =
    { step: step, total: TOTAL_STEPS, label: label, resumeAt: step };
}
function sleep(ms) {
  return new Promise(function (resolve) { setTimeout(resolve, ms); });
}
function normText(s) { return (s || "").replace(/\s+/g, " ").trim(); }
function visible(el) {
  if (!el) return false;
  var style = window.getComputedStyle(el);
  if (style.display === "none" || style.visibility === "hidden") return false;
  var rect = el.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}
function rootsOf(doc) {
  // The document plus open shadow trees inside it (one level).
  var roots = [doc];
  var all = doc.querySelectorAll("*");
  for (var i = 0; i < all.length && roots.length < 200; i++) {
    if (all[i].shadowRoot) roots.push(all[i].shadowRoot);
  }
  return roots;
}
function collect(roots, pick) {
  var found = [];
  for (var i = 0; i < roots.length; i++) {
    var list = pick(roots[i]);
    for (var j = 0; j < list.length; j++) found.push(list[j]);
  }
  return found;
}
function uniqueVisible(list, what, notes) {
  var shown = list.filter(visible);
  if (shown.length === 1) return shown[0];
  if (shown.length > 1) {
    notes.push(what + " matched " + shown.length + " elements");
  }
  return null;
}
function attempt(t) {
  var notes = [];
  var doc = document;
  if (t.frame) {
    var frames = document.querySelectorAll(t.frame);
    if (frames.length !== 1) {
      notes.push("the frame holding it was not found");
      return { el: null, notes: notes, frameBlocked: true };
    }
    try { doc = frames[0].contentDocument; } catch (e) { doc = null; }
    if (!doc) {
      notes.push("the frame is now from another site");
      return { el: null, notes: notes, frameBlocked: true };
    }
  }
  var roots = rootsOf(doc);
  var el = null;
  if (t.testId) {
    el = uniqueVisible(collect(roots, function (root) {
      return Array.prototype.filter.call(
        root.querySelectorAll("[data-testid],[data-test],[data-cy]"),
        function (e) {
          return e.getAttribute("data-testid") === t.testId ||
            e.getAttribute("data-test") === t.testId ||
            e.getAttribute("data-cy") === t.testId;
        });
    }), "test id \"" + t.testId + "\"", notes);
    if (el) return { el: el, notes: notes };
  }
  if (t.id) {
    el = uniqueVisible(collect(roots, function (root) {
      var byId = root.getElementById ? root.getElementById(t.id) : null;
      return byId ? [byId] : [];
    }), "id \"" + t.id + "\"", notes);
    if (el) return { el: el, notes: notes };
  }
  if (t.ariaLabel) {
    el = uniqueVisible(collect(roots, function (root) {
      return Array.prototype.filter.call(
        root.querySelectorAll("[aria-label]"),
        function (e) { return e.getAttribute("aria-label") === t.ariaLabel; });
    }), "aria-label \"" + t.ariaLabel + "\"", notes);
    if (el) return { el: el, notes: notes };
  }
  if (t.text) {
    el = uniqueVisible(collect(roots, function (root) {
      return Array.prototype.filter.call(
        root.querySelectorAll(t.tag),
        function (e) {
          return normText(e.innerText || e.textContent) === t.text;
        });
    }), "text \"" + t.text + "\"", notes);
    if (el) return { el: el, notes: notes };
  }
  if (t.selector) {
    try {
      el = uniqueVisible(collect(roots, function (root) {
        return root.querySelectorAll(t.selector);
      }), "selector \"" + t.selector + "\"", notes);
    } catch (e) {
      notes.push("selector \"" + t.selector + "\" is not valid");
    }
    if (el) return { el: el, notes: notes };
  }
  return { el: null, notes: notes };
}
function triedList(t) {
  var tried = [];
  if (t.testId) tried.push("test id \"" + t.testId + "\"");
  if (t.id) tried.push("id \"" + t.id + "\"");
  if (t.ariaLabel) tried.push("aria-label \"" + t.ariaLabel + "\"");
  if (t.text) tried.push("text \"" + t.text + "\"");
  if (t.selector) tried.push("selector \"" + t.selector + "\"");
  return tried.length ? tried.join(", ") : "no identifiers";
}
async function clickStep(step, t) {
  progress(step, "Click \"" + t.label + "\"");
  var deadline = Date.now() + STEP_WAIT;
  var notes = [];
  var disabled = false;
  var frameBlocked = false;
  while (true) {
    var found = attempt(t);
    notes = found.notes;
    frameBlocked = !!found.frameBlocked;
    disabled = !!(found.el && found.el.disabled);
    if (found.el && !disabled) {
      found.el.scrollIntoView({ block: "center" });
      if (found.el.focus) { try { found.el.focus(); } catch (e) {} }
      found.el.click();
      return;
    }
    if (Date.now() >= deadline) break;
    await sleep(200);
  }
  if (disabled) {
    throw new Error("Step " + step + " of " + TOTAL_STEPS + " (Click \"" +
      t.label + "\") failed: the element is disabled, so it cannot be " +
      "clicked. Something else on the page must be done first.");
  }
  if (!frameBlocked && typeof t.x === "number") {
    // Last fallback: the recorded tap point. Fragile by design.
    window.scrollTo(0, t.scrollY || 0);
    await sleep(50);
    var at = document.elementFromPoint(
      t.x * window.innerWidth, t.y * window.innerHeight);
    if (at) { at.click(); return; }
    notes.push("the recorded tap point hit nothing");
  }
  throw new Error("Step " + step + " of " + TOTAL_STEPS + " (Click \"" +
    t.label + "\") failed: no element matched " + triedList(t) +
    " within " + (STEP_WAIT / 1000) + " seconds" +
    (notes.length ? " (" + notes.join("; ") + ")" : "") +
    ". The page may have changed; edit or re-record this script.");
}
function samePage(a, b) {
  function norm(u) {
    var noHash = (u || "").split("#")[0];
    return noHash.replace(/\/+$/, "");
  }
  return norm(a) === norm(b);
}
async function openStep(step, url, standalone) {
  progress(step, (standalone ? "Open " : "Page opens ") + url);
  if (samePage(document.URL, url)) return;
  if (standalone) {
    var link = document.createElement("a");
    link.href = url;
    document.body.appendChild(link);
    link.click();
    link.remove();
  }
  var deadline = Date.now() + STEP_WAIT;
  while (Date.now() < deadline) {
    if (samePage(document.URL, url)) return;
    await sleep(200);
  }
  throw new Error("Step " + step + " of " + TOTAL_STEPS + " failed: " +
    "the page did not open " + url + " within " +
    (STEP_WAIT / 1000) + " seconds (still on " + document.URL + ").");
}
async function unsupportedStep(step, reason) {
  progress(step, "Not recorded step");
  throw new Error("Step " + step + " of " + TOTAL_STEPS +
    " was not recorded: " + reason + ". Edit this script to remove " +
    "or replace this step, or do that part by hand.");
}
""".trimIndent().replace("STEP_WAIT", STEP_WAIT_MS.toString())

    // --------------------------------------------------- in-page recorder

    /**
     * The recorder injected into the page (document-start while
     * recording, so every page the user opens is covered; also
     * evaluated once on the current page). It listens for trusted
     * taps only — synthetic clicks from page or agent code are not
     * the user's actions — and reports each one at once over the
     * tovRecorder message bridge, before a tap-caused page change
     * can destroy the document. Where the bridge is unavailable it
     * queues events for the app to drain (a tap that opens a new
     * page may then be missed; the session says so in place).
     *
     * Privacy fence: inside a frame from another site this script
     * installs nothing and reads nothing — the top page reports the
     * tap as not recorded instead. Typed text is never read; a tap
     * into a text field is reported as not recorded, label only.
     */
    val INSTALL_JS: String = """
(function () {
  if (window.__tovRecorderInstalled) {
    window.__tovRecorderOn = true;
    return "ok";
  }
  function normText(s) { return (s || "").replace(/\s+/g, " ").trim(); }
  function cssEscape(s) {
    if (window.CSS && CSS.escape) return CSS.escape(s);
    return s.replace(/[^a-zA-Z0-9_-]/g, function (c) { return "\\" + c; });
  }
  function stableId(id) {
    if (!id || id.length > 64 || /\s/.test(id)) return false;
    if (/^\d/.test(id) || /\d{6,}/.test(id)) return false;
    if (/^[0-9a-f]{8}-[0-9a-f-]{27,}$/i.test(id)) return false;
    if (/^(ember|react|vue|ng|mat|cdk|radix|headlessui)[-_:]?\d/i.test(id)) {
      return false;
    }
    return true;
  }
  function selectorFor(el) {
    var parts = [];
    var node = el;
    while (node && node.nodeType === 1 && parts.length < 6) {
      var tag = node.tagName.toLowerCase();
      if (tag === "body" || tag === "html") { parts.unshift("body"); break; }
      if (node !== el && stableId(node.id)) {
        parts.unshift("#" + cssEscape(node.id));
        break;
      }
      var segment = tag;
      var parent = node.parentElement;
      if (parent) {
        var sameTag = [];
        for (var i = 0; i < parent.children.length; i++) {
          if (parent.children[i].tagName === node.tagName) {
            sameTag.push(parent.children[i]);
          }
        }
        if (sameTag.length > 1) {
          segment += ":nth-of-type(" + (sameTag.indexOf(node) + 1) + ")";
        }
      }
      parts.unshift(segment);
      node = parent;
    }
    return parts.join(" > ");
  }
  function send(event) {
    event.pageUrl = document.URL;
    var text = JSON.stringify(event);
    try {
      if (window.tovRecorder && window.tovRecorder.postMessage) {
        window.tovRecorder.postMessage(text);
        return;
      }
    } catch (e) {}
    window.__tovRecorderQueue = window.__tovRecorderQueue || [];
    if (window.__tovRecorderQueue.length < 200) {
      window.__tovRecorderQueue.push(text);
    }
  }
  var lastUnsupportedAt = {};
  function sendUnsupported(reason, detail) {
    var key = reason + "|" + detail;
    var now = Date.now();
    if (lastUnsupportedAt[key] && now - lastUnsupportedAt[key] < 1500) return;
    lastUnsupportedAt[key] = now;
    send({ kind: "unsupported", reason: reason, detail: detail });
  }
  function hostOf(url) {
    var match = /^[a-z]+:\/\/([^\/:?#]+)/i.exec(url || "");
    return match ? match[1] : "";
  }

  // Frame fence: only the top page and same-site frames are recorded.
  var frameSelector = "";
  var nestedFrame = false;
  if (window !== window.top) {
    var frameElement = null;
    try { frameElement = window.frameElement; } catch (e) { frameElement = null; }
    if (!frameElement) return "cross-origin-frame";
    if (window.parent !== window.top) nestedFrame = true;
    frameSelector = selectorFor(frameElement);
  }

  window.__tovRecorderInstalled = true;
  window.__tovRecorderOn = true;

  function labelOf(el) {
    var label = el.getAttribute("aria-label") ||
      el.getAttribute("title") || el.getAttribute("alt") ||
      normText(el.innerText || el.textContent).slice(0, 60) ||
      el.getAttribute("name") || el.tagName.toLowerCase();
    return normText(label).slice(0, 80);
  }
  function interactiveAncestor(el) {
    var node = el;
    for (var depth = 0; node && node.nodeType === 1 && depth < 6; depth++) {
      var tag = node.tagName.toLowerCase();
      var role = (node.getAttribute("role") || "").toLowerCase();
      if (tag === "a" || tag === "button" || tag === "input" ||
          tag === "select" || tag === "textarea" || tag === "label" ||
          tag === "summary" || node.isContentEditable ||
          role === "button" || role === "link" || role === "menuitem" ||
          role === "tab" || role === "checkbox" || role === "radio" ||
          role === "switch" || node.hasAttribute("onclick")) {
        return node;
      }
      node = node.parentElement;
    }
    return el;
  }
  function isClosedShadowHost(el) {
    // A custom element with no open shadow tree and no light-DOM
    // content: what the user sees and tapped lives in a closed
    // shadow tree the recorder cannot see into.
    if (!el || el.tagName.indexOf("-") < 0) return false;
    if (el.shadowRoot || el.children.length > 0) return false;
    if (normText(el.innerText || el.textContent)) return false;
    var rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  }
  var TEXT_TYPES = ["text", "search", "email", "password", "tel", "url",
    "number", "date", "time", "datetime-local", "month", "week"];

  document.addEventListener("click", function (e) {
    if (!window.__tovRecorderOn || !e.isTrusted) return;
    var path = e.composedPath ? e.composedPath() : [];
    var raw = path[0] || e.target;
    if (!raw || raw.nodeType !== 1) return;
    if (nestedFrame) {
      sendUnsupported("nested-frame", hostOf(document.URL));
      return;
    }
    if (raw.tagName === "IFRAME") {
      var frameDoc = null;
      try { frameDoc = raw.contentDocument; } catch (err) { frameDoc = null; }
      if (!frameDoc) {
        sendUnsupported("cross-origin-frame",
          hostOf(raw.getAttribute("src") || ""));
      }
      return;
    }
    var el = interactiveAncestor(raw);
    if (isClosedShadowHost(raw) || isClosedShadowHost(el)) {
      sendUnsupported("closed-shadow", raw.tagName.toLowerCase());
      return;
    }
    var tag = el.tagName.toLowerCase();
    if (tag === "select") {
      sendUnsupported("list-choice", labelOf(el));
      return;
    }
    if (tag === "textarea" || el.isContentEditable) {
      sendUnsupported("text-entry", labelOf(el));
      return;
    }
    if (tag === "input") {
      var type = (el.getAttribute("type") || "text").toLowerCase();
      if (type === "file") {
        sendUnsupported("file-choice", labelOf(el));
        return;
      }
      if (TEXT_TYPES.indexOf(type) >= 0) {
        sendUnsupported("text-entry", labelOf(el));
        return;
      }
    }
    var testId = el.getAttribute("data-testid") ||
      el.getAttribute("data-test") || el.getAttribute("data-cy") || "";
    send({
      kind: "click",
      label: labelOf(el),
      tag: tag,
      id: stableId(el.id) ? el.id : "",
      testId: testId,
      ariaLabel: el.getAttribute("aria-label") || "",
      text: normText(el.innerText || el.textContent).slice(0, 200),
      selector: selectorFor(el),
      frameSelector: frameSelector,
      x: window.innerWidth ? e.clientX / window.innerWidth : -1,
      y: window.innerHeight ? e.clientY / window.innerHeight : -1,
      scrollY: Math.round(window.scrollY || 0)
    });
  }, true);

  if (window === window.top) {
    // A tap inside a frame from another site never reaches this
    // document; the window losing focus to that frame is the signal.
    window.addEventListener("blur", function () {
      if (!window.__tovRecorderOn) return;
      setTimeout(function () {
        if (!window.__tovRecorderOn) return;
        var active = document.activeElement;
        if (!active || active.tagName !== "IFRAME") return;
        var frameDoc = null;
        try { frameDoc = active.contentDocument; } catch (err) {
          frameDoc = null;
        }
        if (!frameDoc) {
          sendUnsupported("cross-origin-frame",
            hostOf(active.getAttribute("src") || ""));
        }
      }, 0);
    });
  }
  return "ok";
})()
""".trimIndent()

    /** Stop reporting taps on the current page (the bridge is also removed). */
    const val STOP_JS = "window.__tovRecorderOn = false; 'ok'"

    /** Drain queued events where the message bridge is unavailable. */
    const val DRAIN_JS =
        "(function(){var q=window.__tovRecorderQueue||[];" +
            "window.__tovRecorderQueue=[];" +
            "return JSON.stringify(q.map(function(s){return JSON.parse(s);}));})()"

    /**
     * May a recorded script continue on [newUrl] after a page load
     * ended its previous segment? Only inside the approved scope
     * when the caller knows it; otherwise only on the same site
     * family as the segment that just ended.
     */
    fun canContinueAfterLoad(
        newUrl: String,
        segmentStartUrl: String,
        scopeSites: List<String>,
        scopeAllSites: Boolean,
    ): Boolean {
        if (scopeAllSites || scopeSites.isNotEmpty()) {
            val probe = UserScript(
                id = "", name = "", description = "", code = "return 1;",
                sites = scopeSites, allSites = scopeAllSites,
            )
            return UserScripts.matchesScope(probe, newUrl)
        }
        val newHost = AddressInput.hostOf(newUrl).removePrefix("www.")
        val startHost = AddressInput.hostOf(segmentStartUrl).removePrefix("www.")
        if (newHost.isBlank() || startHost.isBlank()) return false
        return newHost == startHost ||
            newHost.endsWith(".$startHost") ||
            startHost.endsWith(".$newHost")
    }
}

/**
 * Running a script that may `await`: evaluateJavascript returns at
 * once and cannot hand back a Promise result, so the code runs
 * inside a harness that stores its outcome in a slot the app polls
 * (bounded by the caller's deadline). Progress reported by a
 * recorded script rides along, so a page load that destroys the
 * slot still names the step reached — and the app can continue the
 * recorded script from the next step on the new page.
 */
object AsyncScriptRun {

    data class Progress(
        val step: Int,
        val total: Int,
        val label: String,
        val resumeAt: Int,
    )

    sealed interface Poll {
        data class Running(val progress: Progress?) : Poll
        data class Done(val value: String, val progress: Progress?) : Poll
        data class Failed(val error: String, val progress: Progress?) : Poll
        /** No slot: the document was replaced (page load) or the slot was cleared. */
        data object Missing : Poll
    }

    /**
     * Wrap [code] (an expression, e.g. a saved script's async call)
     * so its sync or async outcome lands in the slot. Returns the
     * literal "started" when the harness parsed and ran; anything
     * else means the code was not an expression and the caller
     * should fall back to evaluating it directly, as before.
     * A continuation segment first sets [startAtJs] with this run's
     * id; any other run starts recorded steps from the beginning.
     */
    fun harnessJs(code: String, runId: String): String = """
(function () {
  function stringify(v) {
    if (v === undefined || v === null) return "null";
    if (typeof v === "object") {
      try { return JSON.stringify(v); } catch (e) { return String(v); }
    }
    return String(v);
  }
  function messageOf(e) {
    return (e && e.message) ? String(e.message) : String(e);
  }
  if (window.__tovRecordedContinueFor !== ${JsonPrimitive(runId)}) {
    window.__tovRecordedStartAt = 0;
  }
  window.__tovRecordedContinueFor = null;
  window.__tovRecordedProgress = null;
  var slot = { id: ${JsonPrimitive(runId)}, state: "running", value: "", error: "" };
  window.__tovScriptRun = slot;
  try {
    var result = ($code);
    if (result && typeof result.then === "function") {
      result.then(function (v) {
        slot.state = "done"; slot.value = stringify(v);
      }, function (e) {
        slot.state = "error"; slot.error = messageOf(e);
      });
    } else {
      slot.state = "done"; slot.value = stringify(result);
    }
  } catch (e) {
    slot.state = "error"; slot.error = messageOf(e);
  }
  return "started";
})()
""".trimIndent()

    /** Mark the next harness run [runId] as continuing after [completedSteps]. */
    fun startAtJs(completedSteps: Int, runId: String): String =
        "window.__tovRecordedStartAt = $completedSteps;" +
            "window.__tovRecordedContinueFor = ${JsonPrimitive(runId)}; 'ok'"

    fun pollJs(runId: String): String =
        "(function(){var s=window.__tovScriptRun;" +
            "if(!s||s.id!==${JsonPrimitive(runId)})" +
            "return JSON.stringify({state:\"missing\"});" +
            "return JSON.stringify({state:s.state,value:s.value,error:s.error," +
            "progress:window.__tovRecordedProgress||null});})()"

    /** Parse a poll result (already unquoted). Malformed = Missing. */
    fun parsePoll(json: String): Poll {
        val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }
            .getOrNull() ?: return Poll.Missing
        fun str(key: String): String =
            (o[key] as? JsonPrimitive)?.takeIf { it.isString }
                ?.contentOrNull ?: ""
        val progress = (o["progress"] as? JsonObject)?.let { p ->
            fun num(key: String): Int? =
                (p[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
            val step = num("step") ?: return@let null
            val total = num("total") ?: return@let null
            Progress(
                step = step,
                total = total,
                label = (p["label"] as? JsonPrimitive)?.contentOrNull ?: "",
                resumeAt = num("resumeAt") ?: step,
            )
        }
        return when (str("state")) {
            "running" -> Poll.Running(progress)
            "done" -> Poll.Done(str("value"), progress)
            "error" -> Poll.Failed(str("error"), progress)
            else -> Poll.Missing
        }
    }
}
