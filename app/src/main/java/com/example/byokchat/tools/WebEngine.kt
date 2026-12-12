package com.example.byokchat.tools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/**
 * Engine duyệt web thuần Kotlin cho web-session MVP (brief 2026-12-11).
 *
 * KHÔNG có dependency Android nào trong file này — để test được trên JVM
 * (CI là compiler, không chạy ./gradlew ở VM này). WebView thật
 * (evaluateJavascript, tab, điều hướng) nằm ở lớp harness khác; file này
 * chỉ chứa: distiller JS, gán ref, dựng snapshot cho model, checkpoint
 * chặn script nguy hiểm, và dựng context cho interpreter.
 *
 * Quy tắc an toàn xuyên suốt (brief §3/§5): giá trị của input KHÔNG BAO
 * GIỜ vào snapshot/context/log — chỉ label/type; field mật khẩu/OTP/
 * thanh toán chỉ xuất hiện dưới dạng entry [locked], không giá trị.
 */

/** Một phần tử trang web sau khi distiller quét — đã lược, không có value. */
@Serializable
data class DistilledElement(
    /** Đường selector ổn định để app nhận diện lại phần tử (id > nth-of-type). */
    val selector: String = "",
    val role: String = "",
    val label: String = "",
    /** Loại phần tử: text/button/link/checkbox/...; input password → "password". */
    val type: String = "",
    val isPassword: Boolean = false,
    /** Mật khẩu / OTP / thanh toán — model không được đọc/điền. */
    val isLocked: Boolean = false,
    /** Loại nhạy cảm: "password" | "otp" | "payment" | null. */
    val sensitiveKind: String? = null,
    /** Chỉ báo có giá trị hay không — KHÔNG BAO GIỜ là giá trị thật. */
    val valuePresent: Boolean = false,
    /** Độ sâu lồng nhau trong DOM, để snapshot thụt dòng theo. */
    val depth: Int = 0,
    val bounds: DistilledBounds = DistilledBounds(),
    /**
     * C3: media playback state for video/audio — "playing", "paused"
     * or "ended"; null for everything else. Asked straight from the
     * element, so the agent never has to guess from a Play button's
     * label. Deliberately NOT part of the ref key: the same element
     * keeps its ref as its state changes.
     */
    val mediaState: String? = null,
    /** C3: playback position, coarsely rounded (see [mediaBucketSeconds]); null when unknown. */
    val mediaTimeSec: Int? = null,
    /** C3: media duration, coarsely rounded; null when unknown, NaN or Infinity (live streams). */
    val mediaDurationSec: Int? = null,
)

/**
 * C3: round a media time down to a coarse 10-second bucket. Exact
 * seconds would make every scan of a playing video look like a page
 * change and break no-change detection; a bucket stays stable
 * between scans seconds apart. Non-finite (NaN/Infinity duration on
 * live streams) and negative values become null.
 */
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

/** Kết quả distiller trả về (JSON.stringify trong trang). */
@Serializable
data class DistilledPage(
    val elements: List<DistilledElement> = emptyList(),
)

/**
 * Distiller JS chạy trong trang (11/12/2026, theo research browser-use §3):
 * lược script/style/SVG/ẩn/ngoài viewport, chỉ giữ phần tử tương tác +
 * heading + text nhìn thấy. Trả về JSON chuỗi qua evaluateJavascript.
 *
 * Giữ dưới dạng raw string Kotlin — KHÔNG đưa vào string resource Android
 * (aapt2 thay resource > ~32.767 ký tự bằng STRING_TOO_LARGE, bài học
 * Forest 03/12/2026). JS này nhỏ (~4 KB) nên không cần tách.
 *
 * BẮT BUỘC: không bao giờ đưa el.value vào output — chỉ valuePresent.
 */
object WebDomDistiller {

    val DISTILLER_JS: String = """
        (function() {
          var MAX_ELEMENTS = 2000;
          var MAX_LABEL = 200;
          var out = [];
          function clean(s) {
            if (!s) return '';
            return s.replace(/\s+/g, ' ').trim().slice(0, MAX_LABEL);
          }
          function isVisible(el) {
            var r = el.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0) return false;
            if (r.bottom <= 0 || r.top >= window.innerHeight) return false;
            if (r.right <= 0 || r.left >= window.innerWidth) return false;
            var cs = window.getComputedStyle(el);
            if (cs.display === 'none' || cs.visibility === 'hidden') return false;
            return true;
          }
          function selPath(el) {
            var parts = [];
            var n = el;
            while (n && n.nodeType === 1 && parts.length < 6) {
              var tag = n.tagName.toLowerCase();
              if (n.id) { parts.unshift(tag + '#' + n.id); break; }
              var i = 1, sib = n.previousElementSibling;
              while (sib) { if (sib.tagName === n.tagName) i++; sib = sib.previousElementSibling; }
              parts.unshift(tag + ':nth-of-type(' + i + ')');
              n = n.parentElement;
            }
            return parts.join(' > ');
          }
          function sensitive(el) {
            if (el.tagName !== 'INPUT') return null;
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
          function roleOf(el) {
            var tag = el.tagName.toLowerCase();
            if (el.getAttribute('role')) return el.getAttribute('role').toLowerCase();
            if (tag === 'a') return 'link';
            if (tag === 'button') return 'button';
            if (tag === 'video') return 'video';
            if (tag === 'audio') return 'audio';
            if (tag === 'select') return 'combobox';
            if (tag === 'textarea') return 'textbox';
            if (tag === 'img') return 'img';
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
          function labelOf(el, role) {
            var l = el.getAttribute('aria-label') || el.getAttribute('title') || '';
            if (!l && el.tagName === 'INPUT') {
              l = el.getAttribute('placeholder') || el.getAttribute('aria-labelledby') || '';
              if (!l && el.id) {
                var lab = document.querySelector('label[for="' + el.id + '"]');
                if (lab) l = lab.textContent || '';
              }
            }
            if (!l) l = (el.innerText || el.textContent || '');
            return clean(l);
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
              state: el.ended ? 'ended' : (el.paused ? 'paused' : 'playing'),
              time: bucket(el.currentTime),
              duration: bucket(el.duration)
            };
          }
          var nodes = document.querySelectorAll(INTERACTIVE + ',h1,h2,h3,h4,h5,h6,img[alt],video,audio');
          for (var i = 0; i < nodes.length && out.length < MAX_ELEMENTS; i++) {
            var el = nodes[i];
            if (el.closest('script,style,svg,noscript,template')) continue;
            var media = mediaStateOf(el);
            // A playing media element is reported even when it has no
            // visible box (hidden audio); a paused hidden one is not.
            if (!isVisible(el) && !(media && media.state === 'playing')) continue;
            var sens = sensitive(el);
            var role = roleOf(el);
            var label = labelOf(el, role);
            if (!label && role !== 'textbox' && role !== 'checkbox' && role !== 'radio' && !media) continue;
            var r = el.getBoundingClientRect();
            out.push({
              selector: selPath(el), role: role, label: label,
              type: (el.tagName === 'INPUT') ? ((el.getAttribute('type') || 'text').toLowerCase()) : el.tagName.toLowerCase(),
              isPassword: sens === 'password', isLocked: sens !== null, sensitiveKind: sens,
              valuePresent: (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT') ? !!el.value : false,
              depth: depthOf(el),
              bounds: { x: Math.round(r.x), y: Math.round(r.y), width: Math.round(r.width), height: Math.round(r.height) },
              mediaState: media ? media.state : null,
              mediaTimeSec: media ? media.time : null,
              mediaDurationSec: media ? media.duration : null
            });
          }
          var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
          var seenText = 0;
          while (walker.nextNode() && out.length < MAX_ELEMENTS && seenText < 500) {
            var t = walker.currentNode;
            var parent = t.parentElement;
            if (!parent || parent.closest('script,style,svg,noscript,template')) continue;
            if (parent.closest(INTERACTIVE + ',h1,h2,h3,h4,h5,h6')) continue;
            if (!isVisible(parent)) continue;
            var txt = clean(t.textContent);
            if (txt.length < 2) continue;
            seenText++;
            out.push({ selector: selPath(parent), role: 'text', label: txt, type: 'text',
              isPassword: false, isLocked: false, sensitiveKind: null, valuePresent: false,
              depth: depthOf(parent), bounds: { x: 0, y: 0, width: 0, height: 0 } });
          }
          return JSON.stringify({ elements: out });
        })()
    """.trimIndent()

    private val json = Json { ignoreUnknownKeys = true }

    /** Parse chuỗi JSON distiller trả về; chuỗi rỗng/lỗi → trang rỗng, không crash. */
    fun parse(resultJson: String?): DistilledPage {
        if (resultJson.isNullOrBlank()) return DistilledPage()
        val trimmed = resultJson.trim()
        // evaluateJavascript trả về chuỗi JSON đã encode một lớp ("{...}");
        // decode một lớp để lấy JSON thật; decode lỗi thì coi như JSON thô.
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

/** Một phần tử đã có ref do app gán — ref là thứ duy nhất model được thấy. */
data class RefEntry(val ref: Int, val element: DistilledElement)

/**
 * Gán ref số nguyên ổn định cho mỗi snapshot (theo Anthropic Browser Use
 * §2b: ref do executor gán, không renumber trong một page state, reset
 * khi điều hướng). Nhận diện phần tử bằng selector + role + label.
 */
class RefMap {
    private val byKey = linkedMapOf<String, Int>()
    private var nextRef = 1
    private var currentRefs = emptySet<Int>()
    /** Phần tử đầy đủ của snapshot mới nhất, tra theo ref. */
    private var latestByRef = emptyMap<Int, DistilledElement>()

    private fun keyOf(el: DistilledElement): String =
        el.selector + "\n" + el.role + "\n" + el.label

    /**
     * Gán ref cho snapshot mới: phần tử đã thấy giữ ref cũ, phần tử mới
     * nhận ref tiếp theo. Trả về danh sách theo đúng thứ tự distiller.
     */
    fun snapshot(elements: List<DistilledElement>): List<RefEntry> {
        val entries = elements.map { el ->
            val key = keyOf(el)
            val ref = byKey.getOrPut(key) { nextRef++ }
            RefEntry(ref, el)
        }
        currentRefs = entries.map { it.ref }.toSet()
        latestByRef = entries.associate { it.ref to it.element }
        return entries
    }

    /** Ref còn trong snapshot mới nhất không — không còn thì đã stale. */
    fun isStale(ref: Int): Boolean = ref !in currentRefs

    /** Phần tử của ref, null khi ref đã stale (không còn trên trang). */
    fun resolve(ref: Int): DistilledElement? =
        if (isStale(ref)) null else latestByRef[ref]

    /** Điều hướng / tab mới: ref cũ hết hiệu lực, đếm lại từ 1. */
    fun reset() {
        byKey.clear()
        currentRefs = emptySet()
        latestByRef = emptyMap()
        nextRef = 1
    }
}

/**
 * Dựng snapshot text cho model, kiểu Playwright-MCP: một dòng mỗi phần tử,
 * `- role "label" [ref=n]`, thụt theo độ sâu lồng nhau, cộng text trang.
 * Cap 50.000 ký tự (theo Anthropic read_page, brief §3) + ghi chú cắt ngắn
 * để model thu hẹp query thay vì đoán.
 */
object SnapshotBuilder {
    const val SNAPSHOT_MAX_CHARS = 50_000
    const val TRUNCATION_NOTE = "…truncated — narrow your query"

    fun build(
        pageUrl: String,
        pageTitle: String,
        entries: List<RefEntry>,
        maxChars: Int = SNAPSHOT_MAX_CHARS,
    ): String {
        val lines = ArrayList<String>(entries.size + 2)
        lines += "Page: $pageTitle ($pageUrl)"
        for ((ref, el) in entries) {
            val indent = "  ".repeat(el.depth.coerceIn(0, 10))
            lines += indent + renderLine(ref, el)
        }
        val full = lines.joinToString("\n")
        if (full.length <= maxChars) return full
        // Cắt sao cho tổng (kể cả ghi chú) vẫn trong cap.
        val cut = (maxChars - TRUNCATION_NOTE.length - 1).coerceAtLeast(0)
        return full.take(cut) + "\n" + TRUNCATION_NOTE
    }

    /**
     * Một dòng snapshot. Entry khóa chỉ hiện nhãn chung, KHÔNG giá trị:
     * mật khẩu → "Password", OTP → "One-time code", thanh toán → "Payment".
     */
    /** Bucketed seconds as m:ss (or h:mm:ss past an hour). */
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

    internal fun renderLine(ref: Int, el: DistilledElement): String {
        if (el.isLocked) {
            val generic = when (el.sensitiveKind) {
                "otp" -> "One-time code"
                "payment" -> "Payment"
                else -> "Password"
            }
            return """- textbox "$generic" [ref=$ref] [locked]"""
        }
        if (el.role == "text") return "- text: ${el.label}"
        if (el.mediaState != null || el.role == "video" || el.role == "audio") {
            // C3: state asked straight from the element, times in
            // coarse buckets — e.g. - video [ref=4] [playing 1:20 / 3:40]
            val label = el.label.replace("\"", "'")
            val name = if (label.isEmpty()) "- ${el.role} [ref=$ref]" else "- ${el.role} \"$label\" [ref=$ref]"
            val state = el.mediaState ?: return name
            val time = mediaBucketSeconds(el.mediaTimeSec?.toDouble())
            val duration = mediaBucketSeconds(el.mediaDurationSec?.toDouble())
            val times = when {
                time != null && duration != null -> " ${formatMediaTime(time)} / ${formatMediaTime(duration)}"
                time != null -> " ${formatMediaTime(time)}"
                else -> ""
            }
            return "$name [$state$times]"
        }
        val label = el.label.replace("\"", "'")
        return if (label.isEmpty()) {
            "- ${el.role} [ref=$ref]"
        } else {
            """- ${el.role} "$label" [ref=$ref]"""
        }
    }
}

/** Kết quả checkpoint tĩnh trên code JS của model (brief §4, bước 2). */
sealed interface CheckpointResult {
    data object Allowed : CheckpointResult
    data class Blocked(val reason: String) : CheckpointResult
}

/**
 * Checkpoint xác định (không gọi model): chặn code đọc field nhạy cảm,
 * đọc cookie/storage, hoặc gọi mạng ra ngoài origin của trang.
 *
 * Bảo thủ ở 2 chỗ (ghi rõ để khỏi đoán): (1) `.value` đi kèm bất kỳ truy
 * vấn DOM nào cũng bị chặn — checkpoint tĩnh không chứng minh được target
 * không phải input nhạy cảm; model có web_get_text/web_fill cho việc đó.
 * (2) Lời gọi mạng mà không trích được URL tuyệt đối thì chặn vì "không
 * xác minh được đích" — code viết URL bằng biến lách được kiểm tra tĩnh
 * nên không cho qua. Đây là gate, không phải sandbox hoàn hảo.
 */
object ScriptCheckpoint {

    private val passwordSelector = Regex(
        """type\s*=\s*["']password["']|autocomplete\s*=\s*["'](current-password|new-password|one-time-code|cc-number|cc-exp|cc-csc)["']""",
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
        if (valueRead.containsMatchIn(code) && domQuery.containsMatchIn(code)) {
            return CheckpointResult.Blocked(
                "The code reads an input value (.value) from the page. Use the page tools to read field content instead.",
            )
        }
        // Mạng: chỉ cho phép cùng origin với trang; URL không trích được
        // thì chặn (không xác minh được đích). Quét TẤT CẢ các lời gọi,
        // không chỉ cái đầu tiên — một fetch tốt không che được fetch xấu.
        for (m in fetchCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (fetchCallNoLiteral.containsMatchIn(code) && fetchCall.find(code) == null) {
            return CheckpointResult.Blocked(
                "The code calls fetch() with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in xhrOpen.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (xhrCtor.containsMatchIn(code) && xhrOpen.find(code) == null) {
            return CheckpointResult.Blocked(
                "The code opens a network request (XMLHttpRequest) with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in wsCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (wsCallNoLiteral.containsMatchIn(code) && wsCall.find(code) == null) {
            return CheckpointResult.Blocked(
                "The code opens a WebSocket with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in beaconCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (beaconCallNoLiteral.containsMatchIn(code) && beaconCall.find(code) == null) {
            return CheckpointResult.Blocked(
                "The code calls sendBeacon() with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        for (m in ajaxCall.findAll(code)) {
            checkUrl(m.groupValues[2], pageOrigin)?.let { return it }
        }
        if (ajaxCallNoLiteral.containsMatchIn(code) && ajaxCall.find(code) == null) {
            return CheckpointResult.Blocked(
                "The code calls \$.ajax() with a destination that cannot be verified. Use a plain same-site URL.",
            )
        }
        return CheckpointResult.Allowed
    }

    /**
     * URL tương đối (/path) hoặc cùng origin → cho qua; URL tuyệt đối khác
     * origin → chặn với lý do rõ. URL rỗng (fetch('')) coi như cùng trang.
     */
    private fun checkUrl(url: String, pageOrigin: String): CheckpointResult.Blocked? {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("/") && !trimmed.startsWith("//")) return null
        if (trimmed.startsWith("//")) {
            return CheckpointResult.Blocked(
                "The code contacts an external site ($trimmed), outside the page you are on.",
            )
        }
        val origin = try {
            val uri = URI(trimmed)
            if (uri.scheme == null) return null // đường dẫn tương đối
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

/** Một ref mà code chạm tới, kèm mô tả để interpreter hiểu (brief §4.3). */
data class TouchedRef(
    val ref: Int,
    val role: String,
    val label: String,
    val description: String,
)

/** Một ref khóa/nhạy cảm đang có trên trang — interpreter phải biết để né. */
data class LockedRef(val ref: Int, val kind: String)

/**
 * Context cho interpreter (brief §4.4): MID-LEVEL — chỉ code + các ref
 * code chạm tới + ref khóa trên trang + task/brief + URL/title. KHÔNG
 * đưa toàn bộ ref map (tiết kiệm token, tránh lộ trang).
 */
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
    /**
     * System prompt cố định của interpreter (builder-owned, không cho user
     * sửa — brief §8): dịch code ra tiếng thường + verdict clean/flagged.
     * Interpreter chỉ phán xét script TRƯỚC khi chạy, không phải decider
     * (decider đã park, brief §1.5).
     */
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
