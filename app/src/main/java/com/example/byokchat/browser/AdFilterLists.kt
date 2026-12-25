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
/** Catalogue group shown on the Filter lists screen. */
enum class FilterListGroup(val title: String) {
    BASIC("Basic"),
    FUNCTIONAL("Functional"),
    LANGUAGE("Language"),
}

/**
 * Which engine a list feeds. CORE lists block network requests and
 * hide elements (the "Block ads and trackers" switch); NOTICES
 * lists only hide cookie/pop-up notices (the "Hide cookie
 * notices" switch), so the two switches stay independent.
 */
enum class FilterEngineBucket { CORE, NOTICES }

object AdBlockingPolicy {
    fun effectiveHideNotices(
        masterEnabled: Boolean,
        hideNoticesSelected: Boolean,
    ): Boolean = masterEnabled && hideNoticesSelected

    fun listChecked(
        masterEnabled: Boolean,
        listSelected: Boolean,
    ): Boolean = masterEnabled && listSelected

    fun filterListsLabel(masterEnabled: Boolean, selectedCount: Int): String =
        if (masterEnabled) "$selectedCount lists on" else "Off"

    fun siteCardChecked(
        masterEnabled: Boolean,
        hasHost: Boolean,
        siteAllowlisted: Boolean,
    ): Boolean = masterEnabled && hasHost && !siteAllowlisted

    fun siteCardEnabled(masterEnabled: Boolean, hasHost: Boolean): Boolean =
        masterEnabled && hasHost

    fun blockOtherSiteCookiesChecked(
        strict: Boolean,
        blockSelected: Boolean,
    ): Boolean = strict || blockSelected
}

data class FilterListDef(
    val id: String,
    val name: String,
    val url: String,
    val group: FilterListGroup,
    /** Extremely short description, shown under the name. */
    val description: String = "",
    val bucket: FilterEngineBucket = FilterEngineBucket.CORE,
    /**
     * On for a user who never touched the catalogue. Exactly the
     * eleven lists Tov shipped before the catalogue existed, so an
     * existing user sees no behaviour change (migration).
     */
    val defaultEnabled: Boolean = false,
    /** Language codes this list serves, for the Suggested label. */
    val languageCodes: Set<String> = emptySet(),
)

/** A list the user added by URL or from a file. */
data class CustomFilterList(
    val id: String,
    val name: String,
    /** Null for a list imported from a file (never auto-updated). */
    val url: String?,
    val enabled: Boolean = true,
)

/** Live state of one catalogue or custom list, for the UI. */
data class FilterListStatus(
    val id: String,
    val enabled: Boolean,
    /** True while a download for this list is running. */
    val downloading: Boolean = false,
    /** Last successful download/import, 0 = never. */
    val updatedAtMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val ruleCount: Int = 0,
    /** Rules the engine cannot use (see [FilterListPolicy]). */
    val skippedCount: Int = 0,
    /** Specific cause of the last failed download, if any. */
    val lastError: String? = null,
)

object AdFilterLists {

    /** Refresh cadence for the downloaded lists. */
    const val UPDATE_INTERVAL_MS: Long = 3L * 24 * 60 * 60 * 1000

    /** Hard cap for one downloaded/imported list. */
    const val MAX_LIST_BYTES: Int = 16 * 1024 * 1024

    /** Cap for the user's own rules. */
    const val MAX_USER_FILTER_BYTES: Int = 256 * 1024

    private fun basic(
        id: String, name: String, url: String, description: String,
        defaultEnabled: Boolean = false,
    ) = FilterListDef(
        id, name, url, FilterListGroup.BASIC, description,
        FilterEngineBucket.CORE, defaultEnabled,
    )

    private fun functional(
        id: String, name: String, url: String, description: String,
        bucket: FilterEngineBucket = FilterEngineBucket.NOTICES,
        defaultEnabled: Boolean = false,
    ) = FilterListDef(
        id, name, url, FilterListGroup.FUNCTIONAL, description,
        bucket, defaultEnabled,
    )

    private fun language(
        id: String, name: String, url: String, sites: String,
        vararg codes: String,
    ) = FilterListDef(
        id, name, url, FilterListGroup.LANGUAGE, sites,
        FilterEngineBucket.CORE, false, codes.toSet(),
    )

    /**
     * The catalogue. URLs are the upstream originals from the
     * maintained registries (uBlock Origin's assets list, which
     * carries the AdGuard/EasyList/Adblock Plus lists, and the
     * Adblock Plus subscription list) — lists download from there
     * at runtime, never bundled. The eleven [defaultEnabled]
     * lists are the set Tov shipped before the catalogue.
     */
    val CATALOGUE: List<FilterListDef> = listOf(
        // -------------------------------------------------- Basic
        basic(
            "ubo-core", "uBlock filters",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
            "Ads", defaultEnabled = true,
        ),
        basic(
            "ubo-badware", "uBlock filters – Badware risks",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt",
            "Malware sites", defaultEnabled = true,
        ),
        basic(
            "ubo-privacy", "uBlock filters – Privacy",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
            "Trackers", defaultEnabled = true,
        ),
        basic(
            "ubo-quick-fixes", "uBlock filters – Quick fixes",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt",
            "Fast repairs", defaultEnabled = true,
        ),
        basic(
            "ubo-unbreak", "uBlock filters – Unbreak",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt",
            "Fixes broken pages", defaultEnabled = true,
        ),
        basic(
            "easylist", "EasyList",
            "https://easylist.to/easylist/easylist.txt",
            "Ads", defaultEnabled = true,
        ),
        basic(
            "easyprivacy", "EasyPrivacy",
            "https://easylist.to/easylist/easyprivacy.txt",
            "Trackers", defaultEnabled = true,
        ),
        basic(
            "adguard-mobile", "AdGuard Mobile Ads filter",
            "https://filters.adtidy.org/extension/ublock/filters/11.txt",
            "Mobile ads", defaultEnabled = true,
        ),
        basic(
            "adguard-base", "AdGuard Base filter",
            "https://filters.adtidy.org/extension/ublock/filters/2_without_easylist.txt",
            "Ads",
        ),
        basic(
            "peter-lowe", "Peter Lowe's ad and tracking list",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=1&mimetype=plaintext",
            "Ad servers",
        ),
        basic(
            "urlhaus", "Online Malicious URL Blocklist",
            "https://malware-filter.gitlab.io/urlhaus-filter/urlhaus-filter-agh-online.txt",
            "Malware sites",
        ),
        basic(
            "phishing", "Phishing URL Blocklist",
            "https://malware-filter.gitlab.io/phishing-filter/phishing-filter-agh.txt",
            "Phishing sites",
        ),
        basic(
            "ubo-url-tracking", "AdGuard/uBO – URL Tracking Protection",
            "https://ublockorigin.github.io/uAssets/filters/privacy-removeparam.txt",
            "Tracking in links",
        ),
        // --------------------------------------------- Functional
        functional(
            "ubo-annoyances-cookies", "uBlock filters – Annoyances (cookies)",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-cookies.txt",
            "Cookie notices", defaultEnabled = true,
        ),
        functional(
            "ubo-annoyances-others", "uBlock filters – Annoyances (others)",
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt",
            "Other notices", defaultEnabled = true,
        ),
        functional(
            "easylist-cookie", "EasyList Cookie List",
            "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt",
            "Cookie notices", defaultEnabled = true,
        ),
        functional(
            "adguard-cookies", "AdGuard Cookie Notices filter",
            "https://filters.adtidy.org/extension/ublock/filters/18.txt",
            "Cookie notices",
        ),
        functional(
            "adguard-popups", "AdGuard Popups filter",
            "https://filters.adtidy.org/extension/ublock/filters/19.txt",
            "Pop-up overlays",
        ),
        functional(
            "adguard-mobile-banners", "AdGuard Mobile App Banners filter",
            "https://filters.adtidy.org/extension/ublock/filters/20.txt",
            "App banners",
        ),
        functional(
            "adguard-other-annoyances", "AdGuard Other Annoyances filter",
            "https://filters.adtidy.org/extension/ublock/filters/21.txt",
            "Other notices",
        ),
        functional(
            "adguard-widgets", "AdGuard Widgets filter",
            "https://filters.adtidy.org/extension/ublock/filters/22.txt",
            "Chat widgets",
        ),
        functional(
            "easylist-notifications", "EasyList – Notifications",
            "https://ublockorigin.github.io/uAssets/thirdparties/easylist-notifications.txt",
            "Notification prompts",
        ),
        functional(
            "easylist-newsletters", "EasyList – Newsletter Notices",
            "https://ublockorigin.github.io/uAssets/thirdparties/easylist-newsletters.txt",
            "Newsletter pop-ups",
        ),
        functional(
            "easylist-chat", "EasyList – Chat Widgets",
            "https://ublockorigin.github.io/uAssets/thirdparties/easylist-chat.txt",
            "Chat widgets",
        ),
        functional(
            "easylist-ai", "EasyList – AI Widgets",
            "https://ublockorigin.github.io/uAssets/thirdparties/easylist-ai.txt",
            "AI widgets",
        ),
        functional(
            "easylist-annoyances", "EasyList – Other Annoyances",
            "https://ublockorigin.github.io/uAssets/thirdparties/easylist-annoyances.txt",
            "Other notices",
        ),
        functional(
            "ubo-annoyances", "uBlock filters – Annoyances",
            "https://ublockorigin.github.io/uAssets/filters/annoyances.txt",
            "All notices",
        ),
        functional(
            "fanboy-social", "EasyList – Social Widgets",
            "https://secure.fanboy.co.nz/fanboy-social_ubo.txt",
            "Social widgets", bucket = FilterEngineBucket.CORE,
        ),
        functional(
            "adguard-social", "AdGuard Social Widgets filter",
            "https://filters.adtidy.org/extension/ublock/filters/4.txt",
            "Social widgets", bucket = FilterEngineBucket.CORE,
        ),
        functional(
            "nocoin", "NoCoin",
            "https://raw.githubusercontent.com/hoshsadiq/adblock-nocoin-list/master/nocoin.txt",
            "Crypto miners", bucket = FilterEngineBucket.CORE,
        ),
        functional(
            "anti-adblock", "Anti-adblock filters",
            "https://easylist-downloads.adblockplus.org/antiadblockfilters.txt",
            "Adblock warnings", bucket = FilterEngineBucket.CORE,
        ),
        functional(
            "abp-anti-cv", "ABP anti-circumvention filters",
            "https://easylist-downloads.adblockplus.org/abp-filters-anti-cv.txt",
            "Circumvention ads", bucket = FilterEngineBucket.CORE,
        ),
        // ----------------------------------------------- Language
        language(
            "lang-vi-abpvn", "Vietnamese · ABPVN List",
            "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn_ublock.txt",
            "Vietnamese sites", "vi",
        ),
        language(
            "lang-zh-adguard", "Chinese · AdGuard Chinese filter",
            "https://filters.adtidy.org/extension/ublock/filters/224.txt",
            "Chinese sites", "zh", "ug",
        ),
        language(
            "lang-zh-easylist", "Chinese · EasyList China",
            "https://easylist-downloads.adblockplus.org/easylistchina.txt",
            "Chinese sites", "zh",
        ),
        language(
            "lang-de", "German · EasyList Germany",
            "https://easylist.to/easylistgermany/easylistgermany.txt",
            "German sites", "de", "lb", "rm",
        ),
        language(
            "lang-fr-adguard", "French · AdGuard Français filter",
            "https://filters.adtidy.org/extension/ublock/filters/16.txt",
            "French sites", "fr", "br", "oc",
        ),
        language(
            "lang-fr-liste", "French · Liste FR",
            "https://easylist-downloads.adblockplus.org/liste_fr.txt",
            "French sites", "fr",
        ),
        language(
            "lang-es", "Spanish · EasyList Spanish",
            "https://easylist-downloads.adblockplus.org/easylistspanish.txt",
            "Spanish sites", "es", "ca", "eu", "gl",
        ),
        language(
            "lang-es-pt-adguard", "Spanish/Portuguese · AdGuard filter",
            "https://filters.adtidy.org/extension/ublock/filters/9.txt",
            "Spanish and Portuguese sites", "es", "pt",
        ),
        language(
            "lang-ru", "Russian · RU AdList",
            "https://raw.githubusercontent.com/easylist/ruadlist/master/RuAdList-uBO.txt",
            "Russian sites", "ru", "be", "kk", "uz",
        ),
        language(
            "lang-uk", "Ukrainian · AdGuard Ukrainian filter",
            "https://filters.adtidy.org/extension/ublock/filters/23.txt",
            "Ukrainian sites", "uk",
        ),
        language(
            "lang-ja", "Japanese · AdGuard Japanese filter",
            "https://filters.adtidy.org/extension/ublock/filters/7.txt",
            "Japanese sites", "ja",
        ),
        language(
            "lang-ko", "Korean · filterslists-KO",
            "https://cdn.jsdelivr.net/npm/@filteringdev/filterslists-ko@latest/dist/filterslist-uBlockOrigin-classic.txt",
            "Korean sites", "ko",
        ),
        language(
            "lang-nl", "Dutch · AdGuard Dutch filter",
            "https://filters.adtidy.org/extension/ublock/filters/8.txt",
            "Dutch sites", "nl", "af", "fy",
        ),
        language(
            "lang-pl", "Polish · Oficjalne Polskie Filtry",
            "https://raw.githubusercontent.com/MajkiIT/polish-ads-filter/master/polish-adblock-filters/adblock.txt",
            "Polish sites", "pl", "szl",
        ),
        language(
            "lang-it", "Italian · EasyList Italy",
            "https://easylist-downloads.adblockplus.org/easylistitaly.txt",
            "Italian sites", "it",
        ),
        language(
            "lang-ar", "Arabic · Liste AR",
            "https://easylist-downloads.adblockplus.org/Liste_AR.txt",
            "Arabic sites", "ar", "kab",
        ),
        language(
            "lang-id", "Indonesian · ABPindo",
            "https://raw.githubusercontent.com/ABPindo/indonesianadblockrules/master/subscriptions/abpindo.txt",
            "Indonesian sites", "id", "ms",
        ),
        language(
            "lang-th", "Thai · EasyList Thailand",
            "https://raw.githubusercontent.com/easylist-thailand/easylist-thailand/master/subscription/easylist-thailand.txt",
            "Thai sites", "th",
        ),
        language(
            "lang-tr", "Turkish · AdGuard Turkish filter",
            "https://filters.adtidy.org/extension/ublock/filters/13.txt",
            "Turkish sites", "tr",
        ),
        language(
            "lang-hi", "Indian · IndianList",
            "https://easylist-downloads.adblockplus.org/indianlist.txt",
            "Indian sites", "hi", "bn", "gu", "kn", "ml", "mr", "ne", "pa", "si", "ta", "te", "as",
        ),
        language(
            "lang-fa", "Persian · PersianBlocker",
            "https://raw.githubusercontent.com/PersianBlocker/PersianBlocker/main/PersianBlocker.txt",
            "Persian sites", "fa", "ps", "tg",
        ),
        language(
            "lang-he", "Hebrew · EasyList Hebrew",
            "https://raw.githubusercontent.com/easylist/EasyListHebrew/master/EasyListHebrew.txt",
            "Hebrew sites", "he",
        ),
        language(
            "lang-cs", "Czech/Slovak · EasyList Czech and Slovak",
            "https://raw.githubusercontent.com/tomasko126/easylistczechandslovak/master/filters.txt",
            "Czech and Slovak sites", "cs", "sk",
        ),
        language(
            "lang-hu", "Hungarian · hufilter",
            "https://cdn.jsdelivr.net/gh/hufilter/hufilter@gh-pages/hufilter-ublock.txt",
            "Hungarian sites", "hu",
        ),
        language(
            "lang-ro", "Romanian · ROad Block List Light",
            "https://raw.githubusercontent.com/tcptomato/ROad-Block/master/road-block-filters-light.txt",
            "Romanian sites", "ro",
        ),
        language(
            "lang-bg", "Bulgarian · Bulgarian Adblock list",
            "https://stanev.org/abp/adblock_bg.txt",
            "Bulgarian sites", "bg", "mk",
        ),
        language(
            "lang-el", "Greek · Greek AdBlock Filter",
            "https://www.void.gr/kargig/void-gr-filters.txt",
            "Greek sites", "el",
        ),
        language(
            "lang-hr", "Croatian/Serbian · Dandelion Sprout's filters",
            "https://raw.githubusercontent.com/DandelionSprout/adfilt/master/SerboCroatianList.txt",
            "Croatian and Serbian sites", "hr", "sr", "bs",
        ),
        language(
            "lang-sl", "Slovenian · Slovenian List",
            "https://raw.githubusercontent.com/betterwebleon/slovenian-list/master/filters.txt",
            "Slovenian sites", "sl",
        ),
        language(
            "lang-sq", "Albanian · Adblock List for Albania",
            "https://raw.githubusercontent.com/AnXh3L0/blocklist/master/albanian-easylist-addition/Albania.txt",
            "Albanian sites", "sq",
        ),
        language(
            "lang-et", "Estonian · Eesti filter",
            "https://ubo-et.lepik.io/list.txt",
            "Estonian sites", "et",
        ),
        language(
            "lang-lv", "Latvian · Latvian List",
            "https://raw.githubusercontent.com/Latvian-List/adblock-latvian/master/lists/latvian-list.txt",
            "Latvian sites", "lv",
        ),
        language(
            "lang-lt", "Lithuanian · EasyList Lithuania",
            "https://raw.githubusercontent.com/EasyList-Lithuania/easylist_lithuania/master/easylistlithuania.txt",
            "Lithuanian sites", "lt",
        ),
        language(
            "lang-mk", "Macedonian · Macedonian adBlock Filters",
            "https://raw.githubusercontent.com/DeepSpaceHarbor/Macedonian-adBlock-Filters/master/Filters",
            "Macedonian sites", "mk",
        ),
        language(
            "lang-fi", "Finnish · Adblock List for Finland",
            "https://raw.githubusercontent.com/finnish-easylist-addition/finnish-easylist-addition/gh-pages/Finland_adb.txt",
            "Finnish sites", "fi",
        ),
        language(
            "lang-sv", "Swedish · Frellwit's Swedish Filter",
            "https://raw.githubusercontent.com/lassekongo83/Frellwits-filter-lists/master/Frellwits-Swedish-Filter.txt",
            "Swedish sites", "sv",
        ),
        language(
            "lang-nordic", "Nordic · Dandelion Sprout's nordiske filtre",
            "https://raw.githubusercontent.com/DandelionSprout/adfilt/master/NorwegianList.txt",
            "Norwegian and Danish sites", "nb", "nn", "no", "da", "is",
        ),
        language(
            "lang-is", "Icelandic · Icelandic ABP List",
            "https://raw.githubusercontent.com/brave/adblock-lists/master/custom/is.txt",
            "Icelandic sites", "is",
        ),
    )

    /** The eleven lists that were on before the catalogue existed. */
    val DEFAULT_LISTS: List<FilterListDef> =
        CATALOGUE.filter { it.defaultEnabled }

    fun byId(id: String): FilterListDef? = CATALOGUE.firstOrNull { it.id == id }

    fun inGroup(group: FilterListGroup): List<FilterListDef> =
        CATALOGUE.filter { it.group == group }

    /**
     * True when a downloaded list should be refreshed: never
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
 * Pure rules for the catalogue: migration defaults, custom-list
 * validation, download acceptance, rule counting (including the
 * rules the engine cannot use), search and labels. Android-free
 * so every rule is unit-tested; [AdBlockManager] applies them.
 */
object FilterListPolicy {

    /**
     * Whether a catalogue list is on: the user's stored choice
     * when there is one, otherwise the shipped default. A user
     * from before the catalogue has no stored choices, so exactly
     * the eleven old lists stay on and nothing else turns on —
     * not even the list for the phone's language.
     */
    fun isEnabled(def: FilterListDef, stored: Boolean?): Boolean =
        stored ?: def.defaultEnabled

    /** Suggested = serves the phone's language; never auto-on. */
    fun isSuggested(def: FilterListDef, deviceLanguage: String): Boolean =
        deviceLanguage.lowercase() in def.languageCodes

    /** Search over name and description, case-insensitive. */
    fun matches(def: FilterListDef, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return q in def.name.lowercase() || q in def.description.lowercase()
    }

    /**
     * Why a custom-list address cannot be used, or null when it
     * can. HTTPS only: a plain-HTTP list could be rewritten by
     * anyone on the network, and its rules run on every page.
     */
    fun customUrlError(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return "Enter the address of a filter list."
        val uri = try {
            java.net.URI(trimmed)
        } catch (e: Exception) {
            return "That address could not be read."
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return "Only HTTPS addresses can be used for a filter list."
        }
        if (uri.host.isNullOrBlank()) {
            return "That address has no site name."
        }
        if (!uri.userInfo.isNullOrBlank()) {
            return "Remove the user name and password from the address."
        }
        return null
    }

    /** Display name for a custom list: its title line, else host. */
    fun customName(text: String, url: String?, fallback: String): String {
        for (raw in text.lineSequence().take(40)) {
            val line = raw.trim()
            val title = when {
                line.startsWith("! Title:") ->
                    line.removePrefix("! Title:").trim()
                line.startsWith("!Title:") ->
                    line.removePrefix("!Title:").trim()
                else -> ""
            }
            if (title.isNotBlank()) return title.take(80)
        }
        val host = url?.let {
            runCatching { java.net.URI(it).host }.getOrNull()
        }
        return (host?.takeIf { it.isNotBlank() } ?: fallback).take(80)
    }

    /**
     * Why downloaded/imported [text] cannot replace the old copy,
     * or null when it can. On any error the old copy stays.
     */
    fun downloadError(text: String, sizeBytes: Long): String? = when {
        sizeBytes > AdFilterLists.MAX_LIST_BYTES ->
            "The list is larger than ${formatBytes(AdFilterLists.MAX_LIST_BYTES.toLong())}."
        text.isBlank() -> "The list was empty."
        !AdFilterLists.looksLikeFilterList(text) ->
            "That does not look like a filter list."
        else -> null
    }

    /** Why the user's own rules cannot be saved, or null. */
    fun userFiltersError(text: String): String? {
        if (text.toByteArray(Charsets.UTF_8).size >
            AdFilterLists.MAX_USER_FILTER_BYTES
        ) {
            return "Your rules are larger than " +
                formatBytes(AdFilterLists.MAX_USER_FILTER_BYTES.toLong()) + "."
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("<")) {
                return "That looks like a web page, not filter rules."
            }
        }
        return null
    }

    data class RuleCounts(val rules: Int, val skipped: Int)

    /**
     * Count rules and the ones the engine will skip. The native
     * engine reports no count, so skipped is counted from the
     * syntax Tov cannot apply: procedural operators it does not
     * implement (:xpath, :matches-css, …), style rules (#$#),
     * and network rules carrying an option outside the set
     * adblock-rust understands. Comments and blank lines are
     * neither.
     */
    fun countRules(text: String): RuleCounts {
        var rules = 0
        var skipped = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") ||
                line.startsWith("[") || line.startsWith("# ")
            ) continue
            rules++
            if (isSkippedRule(line)) skipped++
        }
        return RuleCounts(rules, skipped)
    }

    private val UNSUPPORTED_PROCEDURAL = listOf(
        ":xpath(", ":matches-css", ":matches-attr(", ":matches-path(",
        ":has(", ":if(", ":if-not(", ":watch-attr(",
    )

    private val KNOWN_OPTIONS = setOf(
        "script", "image", "stylesheet", "object", "xmlhttprequest",
        "subdocument", "document", "ping", "font", "media",
        "websocket", "other", "third-party", "first-party",
        "domain", "important", "badfilter", "genericblock",
        "generichide", "elemhide", "specifichide", "popup",
        "popunder", "match-case", "collapse", "donottrack",
        "csp", "redirect", "redirect-rule", "rewrite", "removeparam",
        "queryprune", "all", "inline-script", "inline-font",
        "mp4", "empty", "xhr", "frame", "css", "doc", "denyallow",
        "to", "from", "method", "header", "permissions", "jsonprune",
        "replace", "urlskip", "app", "extension", "network",
    )

    private fun isSkippedRule(line: String): Boolean {
        val lower = line.lowercase()
        if ("#\$#" in line) return true
        if (UNSUPPORTED_PROCEDURAL.any { it in lower }) return true
        // Network rule options live after the last '$' that is not
        // part of a regex rule (/.../ ).
        if (line.startsWith("/") || "##" in line || "#@#" in line ||
            "#?#" in line
        ) return false
        val dollar = line.lastIndexOf('$')
        if (dollar < 0 || dollar == line.length - 1) return false
        val options = line.substring(dollar + 1).split(',')
        return options.any { option ->
            val name = option.trim().removePrefix("~")
                .substringBefore('=').lowercase()
            name.isNotEmpty() && name !in KNOWN_OPTIONS
        }
    }

    /** "310 KB", "1.9 MB", "0 B" — one decimal at most. */
    fun formatBytes(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${(bytes + 512) / 1024} KB"
        else -> {
            val mb = bytes.toDouble() / (1024.0 * 1024.0)
            if (mb >= 100) "${mb.toInt()} MB"
            else "%.1f MB".format(java.util.Locale.US, mb)
        }
    }

    /**
     * "Updated today", "Updated yesterday", "Updated 3 days ago",
     * "Updated 12 Dec 2026", or "Not downloaded yet".
     */
    fun updatedLabel(updatedAtMs: Long, nowMs: Long): String {
        if (updatedAtMs <= 0L) return "Not downloaded yet"
        val zone = java.time.ZoneId.systemDefault()
        val updated = java.time.Instant.ofEpochMilli(updatedAtMs)
            .atZone(zone).toLocalDate()
        val today = java.time.Instant.ofEpochMilli(nowMs)
            .atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS
            .between(updated, today)
        return when {
            days <= 0L -> "Updated today"
            days == 1L -> "Updated yesterday"
            days in 2L..30L -> "Updated $days days ago"
            else -> "Updated " + updated.format(
                java.time.format.DateTimeFormatter.ofPattern(
                    "d MMM yyyy", java.util.Locale.ENGLISH,
                ),
            )
        }
    }

    /** Meta line under a list name: updated · size · rules. */
    fun metaLine(status: FilterListStatus, nowMs: Long): String {
        if (status.downloading) return "Downloading…"
        val parts = mutableListOf(updatedLabel(status.updatedAtMs, nowMs))
        if (status.sizeBytes > 0) parts += formatBytes(status.sizeBytes)
        if (status.ruleCount > 0) {
            parts += if (status.skippedCount > 0) {
                "${status.ruleCount} rules · ${status.skippedCount} skipped"
            } else {
                "${status.ruleCount} rules"
            }
        }
        return parts.joinToString(" · ")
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

    // html, body, :root or universal as the whole selector.
    private val ROOT_ONLY_SELECTOR = Regex(
        "(?i)^(html|body|:root|\\*)([.#\\[:][^\\s>+~]*)?$",
    )
}
