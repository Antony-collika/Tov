package com.example.byokchat.browser

import android.content.Context
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Properties

/**
 * JNI surface of rust/adblock-jni (Brave's adblock-rust, MPL-2.0).
 * The class name is part of every native symbol and is kept from
 * R8 renaming in proguard-rules.pro. When the library is absent
 * (local build without Rust, unsupported ABI) [available] is false
 * and the manager falls back instead of crashing.
 */
object AdBlockNative {

    val available: Boolean by lazy {
        runCatching { System.loadLibrary("tov_adblock") }.isSuccess
    }

    /** mode: 0 = all rules, 1 = cosmetic only, 2 = network only. */
    @JvmStatic
    external fun nativeBuild(listTexts: Array<String>, mode: Int): Long

    @JvmStatic
    external fun nativeDeserialize(bytes: ByteArray): Long

    @JvmStatic
    external fun nativeSerialize(handle: Long): ByteArray

    @JvmStatic
    external fun nativeFree(handle: Long)

    /**
     * Bitmask: 1 = a blocking rule matched, 2 = an $important rule
     * matched, 4 = an exception rule matched; -1 = could not judge.
     */
    @JvmStatic
    external fun nativeCheck(
        handle: Long,
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String,
    ): Int

    /**
     * [generichide "1"/"0", hide selectors (one per line),
     * procedural JSON rules (one per line), exceptions (one per
     * line)], or an empty array when unavailable.
     */
    @JvmStatic
    external fun nativeUrlCosmetic(handle: Long, url: String): Array<String>

    @JvmStatic
    external fun nativeHiddenSelectors(
        handle: Long,
        classes: Array<String>,
        ids: Array<String>,
        exceptions: Array<String>,
    ): Array<String>
}

/** Cosmetic resources for one page, ready to hand to the bridge. */
data class CosmeticPage(
    val css: String,
    val procedural: List<String>,
    val generichide: Boolean,
    /** False while lists/engines are still loading; page retries. */
    val ready: Boolean,
)

/**
 * Owns the filtering engines and the downloaded lists.
 *
 * Two engines: CORE (ads/trackers, network + cosmetic) and NOTICES
 * (cookie/pop-up lists, cosmetic only), so the two user toggles
 * stay independent. The catalogue (Basic / Functional / Language,
 * plus the user's own lists and rules) lives in [AdFilterLists];
 * only enabled lists feed an engine. Turning a list on downloads
 * it from its upstream address; enabled lists refresh about
 * every three days, and a failed download keeps the old copy.
 * Compiled engines
 * are serialized next to the lists for fast reload; the host fast
 * table loads first so blocking starts before the engine is ready
 * and still works if the native library is missing.
 *
 * Nothing here blocks the first network request: [init] only
 * starts a background thread, and every query fails open (no
 * blocking) until data is ready. First run before the first
 * download therefore blocks little or nothing — honest, and it
 * fills in within seconds of opening the browser.
 */
object AdBlockManager {

    private const val MODE_ALL = 0
    private const val MODE_COSMETIC_ONLY = 1

    private const val RETRY_AFTER_FAILURE_MS = 6L * 60 * 60 * 1000

    /** Status id of the user's own rules. */
    const val USER_FILTERS_ID = "user-filters"

    private val coreEngine = NativeEngineSlot(::freeNativeEngine)

    private val noticesEngine = NativeEngineSlot(::freeNativeEngine)

    private val engineGeneration = AtomicLong(0L)

    @Volatile
    private var hostTable: Set<String> = emptySet()

    @Volatile
    private var listsPresent: Boolean = false

    @Volatile
    private var started: Boolean = false

    /** One queue for load / download / rebuild, in order. */
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tov-adblock").apply { isDaemon = true }
    }

    private val updateQueued = AtomicBoolean(false)

    // Catalogue state, guarded by [stateLock] and published as flows.
    private val stateLock = Any()
    private val storedEnabled = HashMap<String, Boolean>()
    private val updatedAt = HashMap<String, Long>()
    private val lastAttemptAt = HashMap<String, Long>()
    private val lastErrors = HashMap<String, String>()
    private val downloading = HashSet<String>()
    private val ruleCounts = HashMap<String, FilterListPolicy.RuleCounts>()
    private var customListsState: List<CustomFilterList> = emptyList()
    private var userFiltersEnabledState: Boolean = false

    private val _statuses =
        MutableStateFlow<Map<String, FilterListStatus>>(emptyMap())

    /** Per-list state for the Filter lists screen, by list id. */
    val statuses: StateFlow<Map<String, FilterListStatus>> =
        _statuses.asStateFlow()

    private val _customLists =
        MutableStateFlow<List<CustomFilterList>>(emptyList())

    /** Lists the user added by URL or from a file. */
    val customLists: StateFlow<List<CustomFilterList>> =
        _customLists.asStateFlow()

    private val _userFiltersEnabled = MutableStateFlow(false)

    /** Whether the user's own rules are in use. */
    val userFiltersEnabled: StateFlow<Boolean> =
        _userFiltersEnabled.asStateFlow()

    private val cacheLock = Any()

    private val decisionCache = DecisionCache(capacity = 512)

    /** Per-page cosmetic state (exceptions/generichide per engine). */
    private class PageState(
        val page: CosmeticPage,
        val coreExceptions: List<String>,
        val coreGenerichide: Boolean,
        val noticesExceptions: List<String>,
        val noticesGenerichide: Boolean,
    )

    private val pageStates = object : LinkedHashMap<String, PageState>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, PageState>?,
        ): Boolean = size > 32
    }

    private lateinit var baseDir: File

    /** Start loading from disk in the background. Idempotent. */
    fun init(context: Context) {
        synchronized(this) {
            if (started) return
            started = true
            baseDir = File(context.applicationContext.filesDir, "adblock")
        }
        synchronized(stateLock) {
            loadStateLocked()
            publishLocked()
        }
        executor.execute { runCatching { loadFromDisk() } }
    }

    /** How many lists are on (catalogue + custom + user rules). */
    fun enabledListCount(): Int = synchronized(stateLock) {
        AdFilterLists.CATALOGUE.count { isEnabledLocked(it) } +
            customListsState.count { it.enabled } +
            if (userFiltersEnabledState) 1 else 0
    }

    /** Warm-up gate: only fetch lists when some filtering is on. */
    internal fun shouldWarmUp(adBlock: Boolean, hideNotices: Boolean): Boolean =
        adBlock || hideNotices

    /**
     * Download/refresh enabled lists in the background when due.
     * Called at app start when filtering is enabled (so the first
     * page is already filtered) and again when the browser first
     * needs filtering; a user with both toggles off downloads
     * nothing. Safe to call repeatedly; never blocks the caller.
     */
    fun ensureUpdating() {
        if (!started) return
        if (!updateQueued.compareAndSet(false, true)) return
        executor.execute {
            try {
                runCatching { updateDueLists() }
            } finally {
                updateQueued.set(false)
            }
        }
    }

    // ------------------------------------------------- catalogue actions

    /**
     * Turn a catalogue or custom list on or off. Turning it on
     * downloads it from its upstream address when the cached copy
     * is missing or stale; turning it off rebuilds the engines
     * without it (the cached copy stays for a fast re-enable).
     */
    fun setListEnabled(id: String, enabled: Boolean) {
        if (!started) return
        synchronized(stateLock) {
            if (customListsState.any { it.id == id }) {
                customListsState = customListsState.map {
                    if (it.id == id) it.copy(enabled = enabled) else it
                }
            } else {
                storedEnabled[id] = enabled
            }
            saveStateLocked()
            publishLocked()
        }
        executor.execute {
            runCatching {
                if (enabled) downloadIfNeeded(id, force = false)
                rebuildEngines()
            }
        }
    }

    /** Download one enabled list now, whatever its age. */
    fun updateListNow(id: String) {
        if (!started) return
        executor.execute {
            runCatching {
                downloadIfNeeded(id, force = true)
                rebuildEngines()
            }
        }
    }

    /**
     * Add a list by address: download and check it first, and
     * only keep it when the download is a real filter list.
     * [onResult] gets null on success, else the specific cause.
     */
    fun addCustomListFromUrl(url: String, onResult: (String?) -> Unit) {
        val trimmed = url.trim()
        FilterListPolicy.customUrlError(trimmed)?.let {
            onResult(it)
            return
        }
        if (!started) {
            onResult("Filter lists are not ready yet.")
            return
        }
        executor.execute {
            val result = runCatching {
                when (val download = download(trimmed)) {
                    is DownloadResult.Failure -> download.message
                    is DownloadResult.Success -> {
                        val error = FilterListPolicy.downloadError(
                            download.text, download.sizeBytes,
                        )
                        if (error != null) {
                            error
                        } else {
                            val custom = CustomFilterList(
                                id = "custom-" +
                                    UUID.randomUUID().toString().take(8),
                                name = FilterListPolicy.customName(
                                    download.text, trimmed, "Custom list",
                                ),
                                url = trimmed,
                                enabled = true,
                            )
                            writeListText(custom.id, download.text)
                            synchronized(stateLock) {
                                customListsState =
                                    customListsState + custom
                                updatedAt[custom.id] =
                                    System.currentTimeMillis()
                                ruleCounts[custom.id] =
                                    FilterListPolicy.countRules(
                                        download.text,
                                    )
                                saveStateLocked()
                                publishLocked()
                            }
                            rebuildEngines()
                            null
                        }
                    }
                }
            }.getOrElse { "The list could not be added: ${it.message}" }
            onResult(result)
        }
    }

    /**
     * Add a list from a file the user picked. The copy on the
     * phone is what runs; a file list never auto-updates.
     */
    fun addCustomListFromFile(
        fileName: String,
        text: String,
        onResult: (String?) -> Unit,
    ) {
        if (!started) {
            onResult("Filter lists are not ready yet.")
            return
        }
        val size = text.toByteArray(Charsets.UTF_8).size.toLong()
        FilterListPolicy.downloadError(text, size)?.let {
            onResult(it)
            return
        }
        executor.execute {
            val result = runCatching {
                val custom = CustomFilterList(
                    id = "custom-" + UUID.randomUUID().toString().take(8),
                    name = FilterListPolicy.customName(
                        text, null,
                        fileName.ifBlank { "Imported list" },
                    ),
                    url = null,
                    enabled = true,
                )
                writeListText(custom.id, text)
                synchronized(stateLock) {
                    customListsState = customListsState + custom
                    updatedAt[custom.id] = System.currentTimeMillis()
                    ruleCounts[custom.id] =
                        FilterListPolicy.countRules(text)
                    saveStateLocked()
                    publishLocked()
                }
                rebuildEngines()
                null
            }.getOrElse { "The list could not be added: ${it.message}" }
            onResult(result)
        }
    }

    /** Remove a custom list and its cached copy. */
    fun removeCustomList(id: String) {
        if (!started) return
        synchronized(stateLock) {
            customListsState = customListsState.filterNot { it.id == id }
            updatedAt.remove(id)
            lastErrors.remove(id)
            ruleCounts.remove(id)
            saveStateLocked()
            publishLocked()
        }
        executor.execute {
            runCatching {
                listFile(id).delete()
                rebuildEngines()
            }
        }
    }

    /** The user's own rules as saved (empty when none). */
    fun userFiltersText(): String {
        if (!started) return ""
        val file = userFiltersFile()
        return if (file.isFile) {
            runCatching { file.readText() }.getOrDefault("")
        } else {
            ""
        }
    }

    /**
     * Save the user's own rules. Saving rules turns them on;
     * saving an empty text turns them off. [onResult] gets null
     * on success, else the specific cause (old rules stay).
     */
    fun saveUserFilters(text: String, onResult: (String?) -> Unit) {
        if (!started) {
            onResult("Filter lists are not ready yet.")
            return
        }
        FilterListPolicy.userFiltersError(text)?.let {
            onResult(it)
            return
        }
        executor.execute {
            val result = runCatching {
                val hasRules = FilterListPolicy.countRules(text).rules > 0
                val tmp = File(baseDir, "user-filters.txt.tmp")
                baseDir.mkdirs()
                tmp.writeText(text)
                tmp.renameTo(userFiltersFile())
                synchronized(stateLock) {
                    userFiltersEnabledState = hasRules
                    updatedAt[USER_FILTERS_ID] = System.currentTimeMillis()
                    ruleCounts[USER_FILTERS_ID] =
                        FilterListPolicy.countRules(text)
                    saveStateLocked()
                    publishLocked()
                }
                rebuildEngines()
                null
            }.getOrElse { "Your rules could not be saved: ${it.message}" }
            onResult(result)
        }
    }

    /** Turn the user's own rules on or off without editing them. */
    fun setUserFiltersEnabled(enabled: Boolean) {
        if (!started) return
        synchronized(stateLock) {
            userFiltersEnabledState = enabled
            saveStateLocked()
            publishLocked()
        }
        executor.execute { runCatching { rebuildEngines() } }
    }

    // ------------------------------------------------------------ queries

    /**
     * Network decision for one subresource request. The driver has
     * already checked the toggle and that this is not the main
     * frame; allowlist, Cloudflare and NEVER_BLOCK policy is
     * applied here, then the engine decides (first-party included,
     * exceptions and unbreak respected). Before the engine is
     * ready — or if the native library is missing — the host fast
     * table decides for third-party hosts only.
     */
    fun shouldBlock(
        url: String,
        sourceUrl: String,
        pageHost: String,
        pageUrl: String,
        requestType: String,
        method: String,
        allowlist: Set<String>,
    ): Boolean {
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (CloudflareChallenge.isChallengeHost(pageHost) ||
            CloudflareChallenge.isChallengeUrl(pageUrl)
        ) return false
        if (pageHost.isNotBlank() && AdBlock.isAllowlisted(pageHost, allowlist)) {
            return false
        }
        val host = AddressInput.hostOf(url)
        if (host.isBlank() || !host.contains('.')) return false
        if (AdBlock.isNeverBlock(host)) return false

        val cacheKey = url + '\n' + pageHost + '\n' + requestType
        decisionCache.get(cacheKey)?.let { return it }

        val generation = engineGeneration.get()
        val decided: Boolean? = coreEngine.useCurrent { handle ->
            if (handle != 0L && AdBlockNative.available) {
                val flags = runCatching {
                    AdBlockNative.nativeCheck(
                        handle, url, sourceUrl, requestType, method,
                    )
                }.getOrDefault(-1)
                if (flags < 0) {
                    null
                } else {
                    // $important wins over exceptions; otherwise an
                    // exception (incl. unbreak) lets the request pass.
                    (flags and 2) != 0 ||
                        ((flags and 1) != 0 && (flags and 4) == 0)
                }
            } else {
                null
            }
        }
        val result = decided ?: run {
            val table = hostTable
            table.isNotEmpty() &&
                !AdBlock.sameSiteFamily(host, pageHost) &&
                HostFastTable.isBlocked(host, table)
        }
        // Only cache once something real decided, so the first
        // page of the first run does not pin "allow" answers.
        if (decided != null || hostTable.isNotEmpty()) {
            synchronized(cacheLock) {
                if (generation == engineGeneration.get()) {
                    decisionCache.put(cacheKey, result)
                }
            }
        }
        return result
    }

    /** Site-specific cosmetic CSS + procedural rules for [url]. */
    fun cosmeticPage(url: String, includeAds: Boolean, includeNotices: Boolean): CosmeticPage {
        val key = url + '|' + includeAds + '|' + includeNotices
        synchronized(cacheLock) { pageStates[key]?.let { return it.page } }

        val generation = engineGeneration.get()
        val core = if (includeAds) urlCosmetic(coreEngine, url) else null
        val notices = if (includeNotices) {
            urlCosmetic(noticesEngine, url)
        } else {
            null
        }
        val ready = (!includeAds || core?.enginePresent == true ||
            !AdBlockNative.available) &&
            (!includeNotices || notices?.enginePresent == true ||
                !AdBlockNative.available)
        val hideSelectors = (core?.hide ?: emptyList()) + (notices?.hide ?: emptyList())
        val procedural = CosmeticBridge.filterProcedural(
            (core?.procedural ?: emptyList()) + (notices?.procedural ?: emptyList()),
        )
        val generichide = (core?.generichide ?: true) && (notices?.generichide ?: true)
        val page = CosmeticPage(
            css = CosmeticBridge.buildHideCss(hideSelectors),
            procedural = procedural,
            generichide = generichide,
            ready = ready,
        )
        if (ready) {
            synchronized(cacheLock) {
                if (generation == engineGeneration.get()) {
                    pageStates[key] = PageState(
                        page = page,
                        coreExceptions = core?.exceptions ?: emptyList(),
                        coreGenerichide = core?.generichide ?: true,
                        noticesExceptions = notices?.exceptions
                            ?: emptyList(),
                        noticesGenerichide = notices?.generichide ?: true,
                    )
                }
            }
        }
        return page
    }

    /**
     * Generic hide CSS for the classes/ids actually present in the
     * page. Exceptions and $generichide come from the cached
     * [cosmeticPage] state, never from the page itself.
     */
    fun genericCss(
        url: String,
        includeAds: Boolean,
        includeNotices: Boolean,
        classes: List<String>,
        ids: List<String>,
    ): String {
        if (classes.isEmpty() && ids.isEmpty()) return ""
        val key = url + '|' + includeAds + '|' + includeNotices
        val state = synchronized(cacheLock) { pageStates[key] } ?: run {
            cosmeticPage(url, includeAds, includeNotices)
            synchronized(cacheLock) { pageStates[key] }
        } ?: return ""
        val selectors = ArrayList<String>()
        if (includeAds && !state.coreGenerichide) {
            selectors += hiddenSelectors(
                coreEngine, classes, ids, state.coreExceptions,
            )
        }
        if (includeNotices && !state.noticesGenerichide) {
            selectors += hiddenSelectors(
                noticesEngine, classes, ids, state.noticesExceptions,
            )
        }
        return CosmeticBridge.buildHideCss(selectors)
    }

    private class UrlCosmetic(
        val enginePresent: Boolean,
        val generichide: Boolean,
        val hide: List<String>,
        val procedural: List<String>,
        val exceptions: List<String>,
    )

    private fun urlCosmetic(
        engine: NativeEngineSlot,
        url: String,
    ): UrlCosmetic = engine.useCurrent { handle ->
        if (handle == 0L || !AdBlockNative.available) {
            return@useCurrent UrlCosmetic(
                enginePresent = handle != 0L,
                generichide = true,
                hide = emptyList(),
                procedural = emptyList(),
                exceptions = emptyList(),
            )
        }
        val parts = runCatching {
            AdBlockNative.nativeUrlCosmetic(handle, url)
        }.getOrNull()
        if (parts == null || parts.size < 4) {
            return@useCurrent UrlCosmetic(
                enginePresent = true,
                generichide = true,
                hide = emptyList(),
                procedural = emptyList(),
                exceptions = emptyList(),
            )
        }
        fun lines(index: Int): List<String> =
            parts[index].split('\n').filter { it.isNotBlank() }
        UrlCosmetic(
            enginePresent = true,
            generichide = parts[0] == "1",
            hide = lines(1),
            procedural = lines(2),
            exceptions = lines(3),
        )
    }

    private fun hiddenSelectors(
        engine: NativeEngineSlot,
        classes: List<String>,
        ids: List<String>,
        exceptions: List<String>,
    ): List<String> = engine.useCurrent { handle ->
        if (handle == 0L || !AdBlockNative.available) {
            return@useCurrent emptyList()
        }
        runCatching {
            AdBlockNative.nativeHiddenSelectors(
                handle,
                classes.toTypedArray(),
                ids.toTypedArray(),
                exceptions.toTypedArray(),
            ).toList()
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------ disk + update

    private fun listsDir(): File = File(baseDir, "lists").apply { mkdirs() }

    private fun listFile(id: String): File = File(listsDir(), id + ".txt")

    private fun userFiltersFile(): File = File(baseDir, "user-filters.txt")

    private fun metaFile(): File = File(baseDir, "meta.properties")

    private fun stateFile(): File = File(baseDir, "filter-state.properties")

    private fun readMeta(): Properties {
        val props = Properties()
        runCatching { metaFile().inputStream().use { props.load(it) } }
        return props
    }

    private fun writeMeta(props: Properties) {
        runCatching {
            baseDir.mkdirs()
            val tmp = File(baseDir, "meta.properties.tmp")
            tmp.outputStream().use { props.store(it, "tov adblock") }
            tmp.renameTo(metaFile())
        }
    }

    private fun isEnabledLocked(def: FilterListDef): Boolean =
        FilterListPolicy.isEnabled(def, storedEnabled[def.id])

    /**
     * Load catalogue state. A user from before the catalogue has
     * no state file: every list falls back to its shipped
     * default, so exactly the eleven old lists are on, and their
     * update time is seeded from the cached files (or the old
     * global last-success time) so nothing re-downloads at once.
     */
    private fun loadStateLocked() {
        val props = Properties()
        runCatching { stateFile().inputStream().use { props.load(it) } }
        for (def in AdFilterLists.CATALOGUE) {
            props.getProperty("enabled.${def.id}")?.let {
                storedEnabled[def.id] = it.toBoolean()
            }
            props.getProperty("updated.${def.id}")?.toLongOrNull()?.let {
                updatedAt[def.id] = it
            }
            props.getProperty("attempt.${def.id}")?.toLongOrNull()?.let {
                lastAttemptAt[def.id] = it
            }
            props.getProperty("error.${def.id}")?.let {
                lastErrors[def.id] = it
            }
        }
        val customCount = props.getProperty("custom.count")
            ?.toIntOrNull() ?: 0
        customListsState = (0 until customCount).mapNotNull { i ->
            val id = props.getProperty("custom.$i.id") ?: return@mapNotNull null
            CustomFilterList(
                id = id,
                name = props.getProperty("custom.$i.name") ?: "Custom list",
                url = props.getProperty("custom.$i.url")
                    ?.takeIf { it.isNotBlank() },
                enabled = props.getProperty("custom.$i.enabled")
                    ?.toBoolean() ?: true,
            ).also { custom ->
                props.getProperty("updated.${custom.id}")
                    ?.toLongOrNull()?.let { updatedAt[custom.id] = it }
                props.getProperty("attempt.${custom.id}")
                    ?.toLongOrNull()?.let { lastAttemptAt[custom.id] = it }
                props.getProperty("error.${custom.id}")?.let {
                    lastErrors[custom.id] = it
                }
            }
        }
        userFiltersEnabledState =
            props.getProperty("user.enabled")?.toBoolean() ?: false
        props.getProperty("updated.$USER_FILTERS_ID")?.toLongOrNull()?.let {
            updatedAt[USER_FILTERS_ID] = it
        }
        // Migration seed: cached default lists keep their age.
        val legacySuccess = readMeta().getProperty("lastSuccessMs")
            ?.toLongOrNull() ?: 0L
        for (def in AdFilterLists.DEFAULT_LISTS) {
            if ((updatedAt[def.id] ?: 0L) > 0L) continue
            val file = listFile(def.id)
            val seeded = when {
                file.isFile && file.lastModified() > 0L ->
                    file.lastModified()
                legacySuccess > 0L -> legacySuccess
                else -> 0L
            }
            if (seeded > 0L) updatedAt[def.id] = seeded
        }
    }

    private fun saveStateLocked() {
        runCatching {
            baseDir.mkdirs()
            val props = Properties()
            for ((id, enabled) in storedEnabled) {
                props.setProperty("enabled.$id", enabled.toString())
            }
            for ((id, at) in updatedAt) {
                props.setProperty("updated.$id", at.toString())
            }
            for ((id, at) in lastAttemptAt) {
                props.setProperty("attempt.$id", at.toString())
            }
            for ((id, error) in lastErrors) {
                props.setProperty("error.$id", error)
            }
            props.setProperty("custom.count", customListsState.size.toString())
            customListsState.forEachIndexed { i, custom ->
                props.setProperty("custom.$i.id", custom.id)
                props.setProperty("custom.$i.name", custom.name)
                props.setProperty("custom.$i.url", custom.url ?: "")
                props.setProperty(
                    "custom.$i.enabled", custom.enabled.toString(),
                )
            }
            props.setProperty(
                "user.enabled", userFiltersEnabledState.toString(),
            )
            val tmp = File(baseDir, "filter-state.properties.tmp")
            tmp.outputStream().use { props.store(it, "tov filter lists") }
            tmp.renameTo(stateFile())
        }
    }

    /** Publish one status per catalogue/custom/user list. */
    private fun publishLocked() {
        fun status(id: String, enabled: Boolean): FilterListStatus {
            val file = if (id == USER_FILTERS_ID) {
                userFiltersFile()
            } else {
                listFile(id)
            }
            val counts = ruleCounts[id]
            return FilterListStatus(
                id = id,
                enabled = enabled,
                downloading = id in downloading,
                updatedAtMs = updatedAt[id] ?: 0L,
                sizeBytes = if (file.isFile) file.length() else 0L,
                ruleCount = counts?.rules ?: 0,
                skippedCount = counts?.skipped ?: 0,
                lastError = lastErrors[id],
            )
        }
        val map = HashMap<String, FilterListStatus>()
        for (def in AdFilterLists.CATALOGUE) {
            map[def.id] = status(def.id, isEnabledLocked(def))
        }
        for (custom in customListsState) {
            map[custom.id] = status(custom.id, custom.enabled)
        }
        map[USER_FILTERS_ID] = status(
            USER_FILTERS_ID, userFiltersEnabledState,
        )
        _statuses.value = map
        _customLists.value = customListsState
        _userFiltersEnabled.value = userFiltersEnabledState
    }

    private fun writeListText(id: String, text: String) {
        val tmp = File(listsDir(), id + ".txt.tmp")
        tmp.writeText(text)
        check(tmp.renameTo(listFile(id))) { "could not save the list" }
    }

    /** Enabled list ids feeding [bucket], plus custom/user rules. */
    private fun enabledTexts(bucket: FilterEngineBucket): List<String> {
        val (catalogue, custom, userEnabled) = synchronized(stateLock) {
            Triple(
                AdFilterLists.CATALOGUE.filter {
                    it.bucket == bucket && isEnabledLocked(it)
                }.map { it.id },
                if (bucket == FilterEngineBucket.CORE) {
                    customListsState.filter { it.enabled }.map { it.id }
                } else {
                    emptyList()
                },
                userFiltersEnabledState,
            )
        }
        val texts = ArrayList<String>()
        for (id in catalogue + custom) {
            val file = listFile(id)
            if (file.isFile) {
                runCatching { file.readText() }.getOrNull()
                    ?.let { texts += it }
            }
        }
        if (userEnabled) {
            // User rules feed both engines: network rules run in
            // CORE, hide rules also work when only notices are on.
            val text = userFiltersText()
            if (text.isNotBlank()) texts += text
        }
        return texts
    }

    private fun hashOf(texts: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (text in texts) {
            digest.update(text.length.toString().toByteArray())
            digest.update(0)
            digest.update(text.toByteArray())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun loadFromDisk() {
        baseDir.mkdirs()
        // Host table first: it is small and makes blocking work
        // while the engines deserialize/compile behind it.
        val hostsFile = File(baseDir, "hosts.txt")
        if (hostsFile.isFile) {
            hostTable = runCatching {
                hostsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            }.getOrDefault(emptySet())
        }
        // Rule counts for whatever is already cached, for the UI.
        val cachedIds = synchronized(stateLock) {
            AdFilterLists.CATALOGUE.map { it.id } +
                customListsState.map { it.id }
        }
        for (id in cachedIds) {
            val file = listFile(id)
            if (file.isFile) {
                runCatching { file.readText() }.getOrNull()?.let { text ->
                    synchronized(stateLock) {
                        ruleCounts[id] = FilterListPolicy.countRules(text)
                    }
                }
            }
        }
        val userText = userFiltersText()
        if (userText.isNotBlank()) {
            synchronized(stateLock) {
                ruleCounts[USER_FILTERS_ID] =
                    FilterListPolicy.countRules(userText)
            }
        }
        synchronized(stateLock) { publishLocked() }
        rebuildEngines()
    }

    /**
     * Rebuild both engines from the enabled lists and swap them
     * in. Each slot frees its superseded engine once no request
     * is still using it, so a rebuild leaks nothing.
     */
    private fun rebuildEngines() {
        val coreTexts = enabledTexts(FilterEngineBucket.CORE)
        val noticeTexts = enabledTexts(FilterEngineBucket.NOTICES)
        listsPresent = coreTexts.isNotEmpty()
        if (coreTexts.isNotEmpty()) {
            hostTable = HostFastTable.extract(coreTexts)
            saveHostTable()
        } else {
            hostTable = emptySet()
            saveHostTable()
        }
        val meta = readMeta()
        coreEngine.replaceWith(loadEngine("core", coreTexts, MODE_ALL, meta))
        noticesEngine.replaceWith(
            loadEngine("notices", noticeTexts, MODE_COSMETIC_ONLY, meta),
        )
        synchronized(cacheLock) {
            engineGeneration.incrementAndGet()
            decisionCache.clear()
            pageStates.clear()
        }
    }

    private fun freeNativeEngine(handle: Long) {
        if (handle != 0L && AdBlockNative.available) {
            runCatching { AdBlockNative.nativeFree(handle) }
        }
    }

    /**
     * Deserialize the cached engine when it matches the list texts
     * on disk; otherwise build from the texts and cache the result.
     * Returns 0 when there are no texts or no native library.
     */
    private fun loadEngine(
        name: String,
        texts: List<String>,
        mode: Int,
        meta: Properties,
    ): Long {
        if (texts.isEmpty() || !AdBlockNative.available) return 0L
        val hash = hashOf(texts)
        val datFile = File(baseDir, "engine-$name.dat")
        if (datFile.isFile && meta.getProperty("$name.hash") == hash) {
            val handle = runCatching {
                AdBlockNative.nativeDeserialize(datFile.readBytes())
            }.getOrDefault(0L)
            if (handle != 0L) return handle
            // Corrupt or from another crate version: rebuild below.
        }
        val handle = runCatching {
            AdBlockNative.nativeBuild(texts.toTypedArray(), mode)
        }.getOrDefault(0L)
        if (handle != 0L) {
            runCatching {
                val bytes = AdBlockNative.nativeSerialize(handle)
                if (bytes.isNotEmpty()) {
                    val tmp = File(baseDir, "engine-$name.dat.tmp")
                    tmp.writeBytes(bytes)
                    tmp.renameTo(datFile)
                    val updated = readMeta()
                    updated.setProperty("$name.hash", hash)
                    writeMeta(updated)
                }
            }
        }
        return handle
    }

    private fun saveHostTable() {
        runCatching {
            val tmp = File(baseDir, "hosts.txt.tmp")
            tmp.writeText(hostTable.sorted().joinToString("\n"))
            tmp.renameTo(File(baseDir, "hosts.txt"))
        }
    }

    /** Refresh every enabled list that is missing or stale. */
    private fun updateDueLists() {
        val now = System.currentTimeMillis()
        val due = synchronized(stateLock) {
            val catalogue = AdFilterLists.CATALOGUE
                .filter { isEnabledLocked(it) }.map { it.id }
            val custom = customListsState
                .filter { it.enabled && it.url != null }.map { it.id }
            (catalogue + custom).filter { id ->
                val missing = !listFile(id).isFile
                val stale = AdFilterLists.isUpdateDue(
                    updatedAt[id] ?: 0L, now,
                )
                if (!missing && !stale) return@filter false
                // A recent failed attempt is not retried on every
                // browser open; the list keeps its old copy.
                val attempt = lastAttemptAt[id] ?: 0L
                attempt == 0L || now - attempt >= RETRY_AFTER_FAILURE_MS
            }
        }
        var changed = false
        for (id in due) {
            if (downloadIfNeeded(id, force = true)) changed = true
        }
        if (changed || !listsPresent) rebuildEngines()
    }

    /**
     * Download [id] when forced, missing or stale. Returns true
     * when a new copy landed. On any failure the old copy and the
     * running engine stay exactly as they were; the specific
     * cause is kept for the Filter lists screen.
     */
    private fun downloadIfNeeded(id: String, force: Boolean): Boolean {
        val url = synchronized(stateLock) {
            AdFilterLists.byId(id)?.url
                ?: customListsState.firstOrNull { it.id == id }?.url
        } ?: return false
        val now = System.currentTimeMillis()
        if (!force && listFile(id).isFile &&
            !AdFilterLists.isUpdateDue(
                synchronized(stateLock) { updatedAt[id] ?: 0L }, now,
            )
        ) {
            return false
        }
        synchronized(stateLock) {
            downloading += id
            lastAttemptAt[id] = now
            saveStateLocked()
            publishLocked()
        }
        var changed = false
        try {
            when (val result = download(url)) {
                is DownloadResult.Failure -> synchronized(stateLock) {
                    lastErrors[id] = result.message
                    saveStateLocked()
                }
                is DownloadResult.Success -> {
                    val error = FilterListPolicy.downloadError(
                        result.text, result.sizeBytes,
                    )
                    if (error != null) {
                        synchronized(stateLock) {
                            lastErrors[id] = error
                            saveStateLocked()
                        }
                    } else {
                        val file = listFile(id)
                        val old = if (file.isFile) {
                            runCatching { file.readText() }.getOrNull()
                        } else {
                            null
                        }
                        if (old != result.text) {
                            writeListText(id, result.text)
                            changed = true
                        }
                        synchronized(stateLock) {
                            updatedAt[id] = System.currentTimeMillis()
                            lastErrors.remove(id)
                            ruleCounts[id] =
                                FilterListPolicy.countRules(result.text)
                            saveStateLocked()
                        }
                    }
                }
            }
        } finally {
            synchronized(stateLock) {
                downloading -= id
                publishLocked()
            }
        }
        return changed
    }

    private sealed interface DownloadResult {
        data class Success(val text: String, val sizeBytes: Long) :
            DownloadResult

        data class Failure(val message: String) : DownloadResult
    }

    /**
     * One HTTPS download with a size cap. Redirects are followed
     * only while they stay on HTTPS; every failure names its
     * specific cause.
     */
    private fun download(url: String): DownloadResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Tov/0.1 (Android) filter-list update")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                return DownloadResult.Failure(
                    "The server answered HTTP $code.",
                )
            }
            if (!connection.url.protocol.equals("https", ignoreCase = true)) {
                return DownloadResult.Failure(
                    "The address redirected away from HTTPS, so the " +
                        "list was not used.",
                )
            }
            val declared = connection.contentLengthLong
            if (declared > AdFilterLists.MAX_LIST_BYTES) {
                return DownloadResult.Failure(
                    "The list is larger than " +
                        FilterListPolicy.formatBytes(
                            AdFilterLists.MAX_LIST_BYTES.toLong(),
                        ) + ".",
                )
            }
            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > AdFilterLists.MAX_LIST_BYTES) {
                        return DownloadResult.Failure(
                            "The list is larger than " +
                                FilterListPolicy.formatBytes(
                                    AdFilterLists.MAX_LIST_BYTES.toLong(),
                                ) + ".",
                        )
                    }
                }
                out.toByteArray()
            }
            DownloadResult.Success(
                String(bytes, Charsets.UTF_8), bytes.size.toLong(),
            )
        } catch (e: Exception) {
            DownloadResult.Failure(
                "Download failed: ${e.message ?: e.javaClass.simpleName}.",
            )
        } finally {
            connection?.disconnect()
        }
    }
}
