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

object AdBlockNative {

    val available: Boolean by lazy {
        runCatching { System.loadLibrary("tov_adblock") }.isSuccess
    }

    @JvmStatic
    external fun nativeBuild(listTexts: Array<String>, mode: Int): Long

    @JvmStatic
    external fun nativeDeserialize(bytes: ByteArray): Long

    @JvmStatic
    external fun nativeSerialize(handle: Long): ByteArray

    @JvmStatic
    external fun nativeFree(handle: Long)

    @JvmStatic
    external fun nativeCheck(
        handle: Long,
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String,
    ): Int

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

data class CosmeticPage(
    val css: String,
    val procedural: List<String>,
    val generichide: Boolean,
    val ready: Boolean,
)

object AdBlockManager {

    private const val MODE_ALL = 0
    private const val MODE_COSMETIC_ONLY = 1

    private const val RETRY_AFTER_FAILURE_MS = 6L * 60 * 60 * 1000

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

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tov-adblock").apply { isDaemon = true }
    }

    private val updateQueued = AtomicBoolean(false)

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

    val statuses: StateFlow<Map<String, FilterListStatus>> =
        _statuses.asStateFlow()

    private val _customLists =
        MutableStateFlow<List<CustomFilterList>>(emptyList())

    val customLists: StateFlow<List<CustomFilterList>> =
        _customLists.asStateFlow()

    private val _userFiltersEnabled = MutableStateFlow(false)

    val userFiltersEnabled: StateFlow<Boolean> =
        _userFiltersEnabled.asStateFlow()

    private val cacheLock = Any()

    private val decisionCache = DecisionCache(capacity = 512)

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

    fun enabledListCount(): Int = synchronized(stateLock) {
        AdFilterLists.CATALOGUE.count { isEnabledLocked(it) } +
            customListsState.count { it.enabled } +
            if (userFiltersEnabledState) 1 else 0
    }

    internal fun shouldWarmUp(adBlock: Boolean): Boolean = adBlock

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

    fun updateListNow(id: String) {
        if (!started) return
        executor.execute {
            runCatching {
                downloadIfNeeded(id, force = true)
                rebuildEngines()
            }
        }
    }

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

    fun userFiltersText(): String {
        if (!started) return ""
        val file = userFiltersFile()
        return if (file.isFile) {
            runCatching { file.readText() }.getOrDefault("")
        } else {
            ""
        }
    }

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

    fun setUserFiltersEnabled(enabled: Boolean) {
        if (!started) return
        synchronized(stateLock) {
            userFiltersEnabledState = enabled
            saveStateLocked()
            publishLocked()
        }
        executor.execute { runCatching { rebuildEngines() } }
    }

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
        if (decided != null || hostTable.isNotEmpty()) {
            synchronized(cacheLock) {
                if (generation == engineGeneration.get()) {
                    decisionCache.put(cacheKey, result)
                }
            }
        }
        return result
    }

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
        val hostsFile = File(baseDir, "hosts.txt")
        if (hostsFile.isFile) {
            hostTable = runCatching {
                hostsFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            }.getOrDefault(emptySet())
        }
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
