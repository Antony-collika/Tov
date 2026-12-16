package com.example.byokchat.browser

/**
 * Filter-list catalogue and the pure (Android-free) pieces of the
 * ad/tracker blocker, kept separate so they unit-test on the JVM:
 * the host fast table, the decision cache, request-type mapping,
 * update scheduling, and cosmetic bridge validation.
 *
 * The lists themselves are community lists downloaded at runtime
 * from upstream — never bundled in the APK (uBO lists are GPL-3.0,
 * EasyList/EasyPrivacy are CC BY-SA; see THIRD_PARTY_NOTICES.md).
 * The engine that interprets them is Brave's adblock-rust; see
 * [AdBlockManager].
 */
enum class FilterListGroup { CORE, NOTICES }

data class FilterListDef(
    val id: String,
    val name: String,
    val url: String,
    val group: FilterListGroup,
)

object AdFilterLists {

    /** Refresh cadence for the downloaded lists. */
    const val UPDATE_INTERVAL_MS: Long = 3L * 24 * 60 * 60 * 1000

    /**
     * Ads/trackers: uBO core set (incl. quick-fixes and unbreak, the
     * list that repairs pages other rules break), EasyList,
     * EasyPrivacy and AdGuard Mobile Ads. Deliberately the lean set:
     * AdGuard Base/Tracking duplicate EasyList and blow up compile
     * memory on small phones.
     */
    val CORE_LISTS: List<FilterListDef> = listOf(
        FilterListDef(
            "ubo-core", "uBlock filters",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "ubo-badware", "uBlock filters – Badware risks",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "ubo-privacy", "uBlock filters – Privacy",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "ubo-quick-fixes", "uBlock filters – Quick fixes",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "ubo-unbreak", "uBlock filters – Unbreak",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "easylist", "EasyList",
            "https://easylist.to/easylist/easylist.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "easyprivacy", "EasyPrivacy",
            "https://easylist.to/easylist/easyprivacy.txt",
            FilterListGroup.CORE,
        ),
        FilterListDef(
            "adguard-mobile", "AdGuard Mobile Ads filter",
            "https://filters.adtidy.org/extension/ublock/filters/11.txt",
            FilterListGroup.CORE,
        ),
    )

    /**
     * Cookie/pop-up notices, behind their own toggle and their own
     * (cosmetic-only) engine, so "hide notices" can be switched off
     * without touching ad blocking. Hide-only: these lists never
     * click accept/reject for the user.
     */
    val NOTICE_LISTS: List<FilterListDef> = listOf(
        FilterListDef(
            "ubo-annoyances-cookies", "uBlock filters – Annoyances (cookies)",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-cookies.txt",
            FilterListGroup.NOTICES,
        ),
        FilterListDef(
            "ubo-annoyances-others", "uBlock filters – Annoyances (others)",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt",
            FilterListGroup.NOTICES,
        ),
        FilterListDef(
            "easylist-cookie", "EasyList Cookie List",
            "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt",
            FilterListGroup.NOTICES,
        ),
    )

    val ALL_LISTS: List<FilterListDef> = CORE_LISTS + NOTICE_LISTS

    /**
     * True when the cached lists should be refreshed: never
     * downloaded yet, or the last successful download is at least
     * [UPDATE_INTERVAL_MS] old. A clock that moved backwards does
     * not trigger a refresh loop.
     */
    fun isUpdateDue(
        lastSuccessMs: Long,
        nowMs: Long,
        intervalMs: Long = UPDATE_INTERVAL_MS,
    ): Boolean {
        if (lastSuccessMs <= 0L) return true
        if (nowMs < lastSuccessMs) return false
        return nowMs - lastSuccessMs >= intervalMs
    }

    /**
     * Sanity check for a downloaded list before it replaces the
     * cached copy: an HTML error page or a truncated body must
     * never wipe out working rules.
     */
    fun looksLikeFilterList(text: String): Boolean {
        if (text.length < 200) return false
        var ruleLines = 0
        for (raw in text.lineSequence().take(400)) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("<")) return false
            if (line.startsWith("!") || line.startsWith("[")) continue
            ruleLines++
            if (ruleLines >= 3) return true
        }
        return ruleLines >= 3
    }
}

/**
 * Host fast table: the `||host^` rules distilled to a plain host
 * set. It loads in milliseconds from a small cached file, so
 * blocking works before the native engine finishes compiling, and
 * it is the whole blocker when the native library is unavailable.
 *
 * Safety rules, so the fast path can never overrule the lists:
 * - Only unconditional host rules qualify (`||host^`, optionally
 *   `$third-party` / `$important` / `$all`). A rule restricted by
 *   type, domain, path or anything else stays engine-only.
 * - A host touched by any exception rule (`@@||host…`) or a
 *   `$badfilter` rule is excluded entirely, including when the
 *   exception names a parent or a subdomain of the candidate.
 *
 * Once the engine is ready it decides every request (exceptions
 * and unbreak included); the table is only the early/fallback path.
 */
object HostFastTable {

    private val HOST_PATTERN = Regex(
        "^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$",
    )

    private val ALLOWED_OPTIONS = setOf("third-party", "important", "all")

    fun extract(listTexts: Iterable<String>): Set<String> {
        val candidates = HashSet<String>()
        val excluded = HashSet<String>()
        for (text in listTexts) {
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) continue
                // Cosmetic / scriptlet rules are not network rules.
                if (line.contains("##") || line.contains("#@#") ||
                    line.contains("#?#") || line.contains("#$#")
                ) continue
                val exception = line.startsWith("@@")
                val body = if (exception) line.substring(2) else line
                if (!body.startsWith("||")) continue
                val rest = body.substring(2)
                val hostEnd = rest.indexOfFirst { it in "^$/*:?#|" }
                if (hostEnd <= 0) continue
                val host = rest.substring(0, hostEnd).lowercase().trimEnd('.')
                if (!HOST_PATTERN.matches(host)) continue
                // What follows the host must be the ^ separator
                // (a path rule like ||host/ads is engine-only).
                val tail = rest.substring(hostEnd)
                if (exception) {
                    excluded += host
                    continue
                }
                if (!tail.startsWith("^")) continue
                val optionsPart = tail.substring(1)
                if (optionsPart.isEmpty()) {
                    candidates += host
                    continue
                }
                if (!optionsPart.startsWith("$")) continue
                val options = optionsPart.substring(1)
                    .split(',').map { it.trim().lowercase() }
                if ("badfilter" in options) {
                    excluded += host
                    continue
                }
                if (options.all { it in ALLOWED_OPTIONS }) {
                    candidates += host
                }
            }
        }
        if (excluded.isEmpty()) return candidates
        // A candidate is unsafe when an excluded host is the
        // candidate itself, a parent of it, or a subdomain of it.
        val excludedParents = HashSet<String>()
        for (host in excluded) {
            var suffix = host
            while (suffix.contains('.')) {
                excludedParents += suffix
                suffix = suffix.substringAfter('.')
            }
        }
        return candidates.filterTo(HashSet()) { candidate ->
            if (candidate in excludedParents) return@filterTo false
            var suffix = candidate
            while (suffix.contains('.')) {
                if (suffix in excluded) return@filterTo false
                suffix = suffix.substringAfter('.')
            }
            true
        }
    }

    /** True when [host] or any parent domain of it is in [table]. */
    fun isBlocked(host: String, table: Set<String>): Boolean {
        var h = host.lowercase().trimEnd('.')
        while (h.contains('.')) {
            if (h in table) return true
            h = h.substringAfter('.')
        }
        return false
    }
}

/**
 * Bounded LRU of blocking decisions, so a page fetching the same
 * URL repeatedly asks the engine once. Cleared whenever the engine
 * is swapped. Thread-safe; lookups are short synchronized map ops.
 */
class DecisionCache(private val capacity: Int = 512) {

    private val map = object : LinkedHashMap<String, Boolean>(capacity, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Boolean>?,
        ): Boolean = size > capacity
    }

    @Synchronized
    fun get(key: String): Boolean? = map[key]

    @Synchronized
    fun put(key: String, value: Boolean) {
        map[key] = value
    }

    @Synchronized
    fun clear() = map.clear()

    @Synchronized
    fun size(): Int = map.size
}

/**
 * Map a WebView subresource request to the request-type vocabulary
 * adblock-rust understands (script, image, stylesheet, font, media,
 * xhr, subdocument, websocket, ping, object, other). WebView gives
 * no type directly, so this reads Sec-Fetch-Dest first, then the
 * Accept header and the URL path.
 */
object RequestTypeMapper {

    fun requestType(url: String, headers: Map<String, String>, method: String): String {
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme == "ws" || scheme == "wss") return "websocket"

        fun header(name: String): String =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
                ?.value?.trim()?.lowercase() ?: ""

        when (header("Sec-Fetch-Dest")) {
            "script", "worker", "sharedworker", "serviceworker" -> return "script"
            "style" -> return "stylesheet"
            "image" -> return "image"
            "font" -> return "font"
            "audio", "video", "track" -> return "media"
            "iframe", "frame" -> return "subdocument"
            "embed", "object" -> return "object"
            "document" -> return "subdocument"
            // "empty" is fetch/XHR territory; fall through to the
            // Accept/method checks below.
        }

        val accept = header("Accept")
        val path = url.substringBefore('?').substringBefore('#')
            .substringAfter("://", url)
            .substringAfter('/', "")
            .lowercase()
        val extension = path.substringAfterLast('.', "")
        return when {
            extension in setOf("js", "mjs") -> "script"
            extension == "css" -> "stylesheet"
            extension in setOf(
                "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif", "bmp",
            ) -> "image"
            extension in setOf("woff", "woff2", "ttf", "otf", "eot") -> "font"
            extension in setOf(
                "mp4", "webm", "mp3", "ogg", "wav", "m4a", "m4v", "mov",
                "m3u8", "mpd", "ts",
            ) -> "media"
            extension in setOf("html", "htm") -> "subdocument"
            accept.startsWith("image/") -> "image"
            accept.startsWith("font/") || accept.contains("application/font") -> "font"
            accept.startsWith("audio/") || accept.startsWith("video/") -> "media"
            accept.contains("text/css") -> "stylesheet"
            accept.contains("text/html") -> "subdocument"
            header("X-Requested-With") == "xmlhttprequest" -> "xmlhttprequest"
            accept.contains("application/json") -> "xmlhttprequest"
            method.uppercase() in setOf("POST", "PUT", "PATCH", "DELETE") ->
                "xmlhttprequest"
            else -> "other"
        }
    }
}

/**
 * Validation for everything crossing the cosmetic bridge. The page
 * may only send class/id tokens; only CSS (and screened procedural
 * rules) comes back. Caps keep a hostile or broken page from
 * making the bridge do unbounded work.
 */
object CosmeticBridge {

    const val MAX_TOKENS_PER_BATCH = 4000
    const val MAX_TOKEN_LENGTH = 128
    const val MAX_SELECTORS = 4000
    const val MAX_CSS_CHARS = 512 * 1024
    const val MAX_PROCEDURAL_RULES = 800

    private val TOKEN_PATTERN = Regex("^[A-Za-z0-9_-]+$")

    /** Keep only plain class/id tokens, de-duplicated and capped. */
    fun validateTokens(tokens: List<String>): List<String> =
        tokens.asSequence()
            .map { it.trim() }
            .filter { it.length in 1..MAX_TOKEN_LENGTH && TOKEN_PATTERN.matches(it) }
            .distinct()
            .take(MAX_TOKENS_PER_BATCH)
            .toList()

    /**
     * One hide stylesheet from engine selectors. Selectors carrying
     * braces, angle brackets or newlines are dropped rather than
     * escaped — a malformed selector must not break the whole sheet
     * or smuggle extra rules into it.
     */
    fun buildHideCss(selectors: List<String>): String {
        val safe = selectors.asSequence()
            .map { it.trim() }
            .filter {
                it.isNotEmpty() && it.length <= 512 &&
                    it.none { c -> c == '{' || c == '}' || c == '<' || c == '>' || c == '\n' }
            }
            // A selector that can only match the document root
            // (html/body/:root/* with no descendant step) would
            // white out the whole page; community hide rules
            // target ad containers, never the root (Duy,
            // 16/12/2026). "body > .ad" style rules still pass.
            .filterNot { ROOT_ONLY_SELECTOR.matches(it) }
            .distinct()
            .take(MAX_SELECTORS)
            .toList()
        if (safe.isEmpty()) return ""
        val css = safe.joinToString(",\n") + "{display:none!important}"
        return if (css.length <= MAX_CSS_CHARS) css else ""
    }

    private val ALLOWED_OPERATORS = setOf(
        "css-selector", "has-text", "upward", "min-text-length",
    )
    private val KNOWN_OPERATORS = ALLOWED_OPERATORS + setOf(
        "matches-attr", "matches-css", "matches-css-before",
        "matches-css-after", "matches-path", "xpath",
    )
    private val ALLOWED_ACTIONS = setOf(
        "remove", "style", "remove-attr", "remove-class",
    )

    /**
     * Screen the engine's procedural/action JSON before it reaches
     * the page. Only the operators Tov implements (:has-text,
     * :upward, :min-text-length on a plain CSS selector) and the
     * actions it applies (hide by default, :remove, :style,
     * :remove-attr, :remove-class) pass; anything else is skipped
     * safely. The page re-validates after JSON.parse.
     */
    fun filterProcedural(rules: List<String>): List<String> =
        rules.asSequence()
            .map { it.trim() }
            .filter { it.length in 2..4096 && it.startsWith("{") && it.endsWith("}") }
            .filter { rule ->
                val types = TYPE_PATTERN.findAll(rule)
                    .map { it.groupValues[1] }.toList()
                // First type is the css-selector operator; the rest
                // are further operators and at most one action.
                types.isNotEmpty() && types.first() == "css-selector" &&
                    types.all { it in ALLOWED_OPERATORS || it in ALLOWED_ACTIONS } &&
                    types.none { it in KNOWN_OPERATORS && it !in ALLOWED_OPERATORS }
            }
            .filter { rule ->
                // A :style argument must stay a plain declaration
                // list: no url(), no script, no markup.
                val low = rule.lowercase()
                "url(" !in low && "expression(" !in low &&
                    "javascript:" !in low && "<" !in rule
            }
            .distinct()
            .take(MAX_PROCEDURAL_RULES)
            .toList()

    private val TYPE_PATTERN = Regex("\"type\"\\s*:\\s*\"([a-z-]+)\"")

    /** html/body/:root/* as the whole selector (classes/attrs allowed). */
    private val ROOT_ONLY_SELECTOR = Regex(
        "(?i)^(html|body|:root|\\*)([.#\\[:][^\\s>+~]*)?$",
    )
}
