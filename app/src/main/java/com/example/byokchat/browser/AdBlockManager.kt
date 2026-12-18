package com.example.byokchat.browser

import android.content.Context
import java.io.File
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
 * One network-filter decision with its reason, for the Browser
 * log (hardening 18/12/2026). [reason] is a stable token:
 * engine, engine-cache, host-table-fallback, not-ready,
 * allowlisted, never-block, cloudflare, non-http, bad-host.
 */
data class AdDecision(
    val block: Boolean,
    val reason: String,
    val engineReady: Boolean,
    val cacheHit: Boolean = false,
)

/**
 * Owns the filtering engines and the downloaded lists.
 *
 * Two engines: CORE (ads/trackers, network + cosmetic) and NOTICES
 * (cookie/pop-up lists, cosmetic only), so the two user toggles
 * stay independent. Lists download from upstream at runtime
 * (never bundled), cache on disk, refresh about every three days,
 * and keep the old copy when a download fails. Compiled engines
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

    private const val MAX_LIST_BYTES = 16 * 1024 * 1024
    private const val RETRY_AFTER_FAILURE_MS = 6L * 60 * 60 * 1000

    @Volatile
    private var coreHandle: Long = 0L

    @Volatile
    private var noticesHandle: Long = 0L

    @Volatile
    private var hostTable: Set<String> = emptySet()

    @Volatile
    private var listsPresent: Boolean = false

    @Volatile
    private var started: Boolean = false

    @Volatile
    private var updateStarted: Boolean = false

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
        Thread({ runCatching { loadFromDisk() } }, "tov-adblock-load")
            .apply { isDaemon = true }
            .start()
    }

    /** Warm-up gate: only fetch lists when some filtering is on. */
    internal fun shouldWarmUp(adBlock: Boolean, hideNotices: Boolean): Boolean =
        adBlock || hideNotices

    /**
     * Download/refresh lists in the background when due. Called at
     * app start when filtering is enabled (so the first page is
     * already filtered) and again when the browser first needs
     * filtering; a user with both toggles off downloads nothing.
     * Idempotent per process, never blocks the caller.
     */
    fun ensureUpdating() {
        synchronized(this) {
            if (!started || updateStarted) return
            updateStarted = true
        }
        Thread({ runCatching { maybeUpdate() } }, "tov-adblock-update")
            .apply { isDaemon = true }
            .start()
    }

    val engineReady: Boolean get() = coreHandle != 0L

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
    ): Boolean = decide(url, sourceUrl, pageHost, pageUrl, requestType, method, allowlist).block

    /** [shouldBlock] with the reason attached, for the Browser log. */
    fun decide(
        url: String,
        sourceUrl: String,
        pageHost: String,
        pageUrl: String,
        requestType: String,
        method: String,
        allowlist: Set<String>,
    ): AdDecision {
        val ready = coreHandle != 0L
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme != "http" && scheme != "https") {
            return AdDecision(false, "non-http", ready)
        }
        if (CloudflareChallenge.isChallengeHost(pageHost) ||
            CloudflareChallenge.isChallengeUrl(pageUrl)
        ) return AdDecision(false, "cloudflare", ready)
        if (pageHost.isNotBlank() && AdBlock.isAllowlisted(pageHost, allowlist)) {
            return AdDecision(false, "allowlisted", ready)
        }
        val host = AddressInput.hostOf(url)
        if (host.isBlank() || !host.contains('.')) {
            return AdDecision(false, "bad-host", ready)
        }
        if (AdBlock.isNeverBlock(host)) {
            return AdDecision(false, "never-block", ready)
        }

        val cacheKey = url + '\n' + pageHost + '\n' + requestType + '\n' + method
        decisionCache.get(cacheKey)?.let {
            return AdDecision(it, "engine-cache", ready, cacheHit = true)
        }

        val handle = coreHandle
        val decided: Boolean? = if (handle != 0L && AdBlockNative.available) {
            val flags = runCatching {
                AdBlockNative.nativeCheck(handle, url, sourceUrl, requestType, method)
            }.getOrDefault(-1)
            if (flags < 0) {
                null
            } else {
                // $important wins over exceptions; otherwise an
                // exception (incl. unbreak) lets the request pass.
                (flags and 2) != 0 || ((flags and 1) != 0 && (flags and 4) == 0)
            }
        } else {
            null
        }
        if (decided != null) {
            // Only an engine decision may enter the cache
            // (hardening 18/12/2026). A fallback answer given
            // before the engine was ready — host table or plain
            // allow — used to be pinned for the whole process, so
            // path/type rules the table cannot see stayed allowed
            // long after the engine loaded.
            decisionCache.put(cacheKey, decided)
            return AdDecision(decided, "engine", ready)
        }
        val table = hostTable
        if (table.isEmpty()) return AdDecision(false, "not-ready", ready)
        val blocked = !AdBlock.sameSiteFamily(host, pageHost) &&
            HostFastTable.isBlocked(host, table)
        return AdDecision(blocked, "host-table-fallback", ready)
    }

    /** Site-specific cosmetic CSS + procedural rules for [url]. */
    fun cosmeticPage(url: String, includeAds: Boolean, includeNotices: Boolean): CosmeticPage {
        val key = url + '|' + includeAds + '|' + includeNotices
        synchronized(pageStates) { pageStates[key]?.let { return it.page } }

        val core = if (includeAds) urlCosmetic(coreHandle, url) else null
        val notices = if (includeNotices) urlCosmetic(noticesHandle, url) else null
        val ready = (!includeAds || coreHandle != 0L || !AdBlockNative.available) &&
            (!includeNotices || noticesHandle != 0L || !AdBlockNative.available)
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
            synchronized(pageStates) {
                pageStates[key] = PageState(
                    page = page,
                    coreExceptions = core?.exceptions ?: emptyList(),
                    coreGenerichide = core?.generichide ?: true,
                    noticesExceptions = notices?.exceptions ?: emptyList(),
                    noticesGenerichide = notices?.generichide ?: true,
                )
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
        val state = synchronized(pageStates) { pageStates[key] } ?: run {
            cosmeticPage(url, includeAds, includeNotices)
            synchronized(pageStates) { pageStates[key] }
        } ?: return ""
        val selectors = ArrayList<String>()
        if (includeAds && !state.coreGenerichide) {
            selectors += hiddenSelectors(coreHandle, classes, ids, state.coreExceptions)
        }
        if (includeNotices && !state.noticesGenerichide) {
            selectors += hiddenSelectors(
                noticesHandle, classes, ids, state.noticesExceptions,
            )
        }
        return CosmeticBridge.buildHideCss(selectors)
    }

    private class UrlCosmetic(
        val generichide: Boolean,
        val hide: List<String>,
        val procedural: List<String>,
        val exceptions: List<String>,
    )

    private fun urlCosmetic(handle: Long, url: String): UrlCosmetic? {
        if (handle == 0L || !AdBlockNative.available) return null
        val parts = runCatching { AdBlockNative.nativeUrlCosmetic(handle, url) }
            .getOrNull() ?: return null
        if (parts.size < 4) return null
        fun lines(index: Int): List<String> =
            parts[index].split('\n').filter { it.isNotBlank() }
        return UrlCosmetic(
            generichide = parts[0] == "1",
            hide = lines(1),
            procedural = lines(2),
            exceptions = lines(3),
        )
    }

    private fun hiddenSelectors(
        handle: Long,
        classes: List<String>,
        ids: List<String>,
        exceptions: List<String>,
    ): List<String> {
        if (handle == 0L || !AdBlockNative.available) return emptyList()
        return runCatching {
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

    private fun listFile(def: FilterListDef): File = File(listsDir(), def.id + ".txt")

    private fun metaFile(): File = File(baseDir, "meta.properties")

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

    private fun readTexts(defs: List<FilterListDef>): List<String> =
        defs.mapNotNull { def ->
            val file = listFile(def)
            if (file.isFile) runCatching { file.readText() }.getOrNull() else null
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
        val coreTexts = readTexts(AdFilterLists.CORE_LISTS)
        val noticeTexts = readTexts(AdFilterLists.NOTICE_LISTS)
        listsPresent = coreTexts.isNotEmpty()
        if (hostTable.isEmpty() && coreTexts.isNotEmpty()) {
            hostTable = HostFastTable.extract(coreTexts)
            saveHostTable()
        }
        val meta = readMeta()
        coreHandle = loadEngine("core", coreTexts, MODE_ALL, meta)
        noticesHandle = loadEngine("notices", noticeTexts, MODE_COSMETIC_ONLY, meta)
        // The engine just became ready: drop anything decided
        // before it (defence in depth — fallback answers are no
        // longer cached at all) and stale cosmetic page state.
        decisionCache.clear()
        synchronized(pageStates) { pageStates.clear() }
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

    private fun maybeUpdate() {
        // The load thread may still be running; wait for it so an
        // update never races the first compile. Bounded: loading
        // is disk + deserialize, well under this in practice.
        var waited = 0
        while (!listsPresent && coreHandle == 0L && waited < 30_000) {
            val anyList = AdFilterLists.ALL_LISTS.any { listFile(it).isFile }
            if (!anyList) break
            Thread.sleep(100)
            waited += 100
        }
        val meta = readMeta()
        val now = System.currentTimeMillis()
        val lastSuccess = meta.getProperty("lastSuccessMs")?.toLongOrNull() ?: 0L
        val lastAttempt = meta.getProperty("lastAttemptMs")?.toLongOrNull() ?: 0L
        val missing = AdFilterLists.ALL_LISTS.any { !listFile(it).isFile }
        if (!missing && !AdFilterLists.isUpdateDue(lastSuccess, now)) return
        if (!missing && now - lastAttempt < RETRY_AFTER_FAILURE_MS &&
            AdFilterLists.isUpdateDue(lastSuccess, now) && lastSuccess > 0L
        ) {
            // A recent attempt already failed; do not hammer the
            // list servers on every browser open.
            return
        }
        meta.setProperty("lastAttemptMs", now.toString())
        writeMeta(meta)

        var allOk = true
        var changed = false
        for (def in AdFilterLists.ALL_LISTS) {
            val text = download(def.url)
            if (text == null || !AdFilterLists.looksLikeFilterList(text)) {
                allOk = false
                continue // keep the old copy
            }
            val file = listFile(def)
            val old = if (file.isFile) runCatching { file.readText() }.getOrNull() else null
            if (old != text) {
                val tmp = File(listsDir(), def.id + ".txt.tmp")
                tmp.writeText(text)
                if (tmp.renameTo(file)) changed = true else allOk = false
            }
        }
        if (allOk) {
            val updated = readMeta()
            updated.setProperty("lastSuccessMs", System.currentTimeMillis().toString())
            writeMeta(updated)
        }
        if (!changed && listsPresent) return

        // Rebuild from the fresh texts and swap atomically. The
        // superseded engine handles are intentionally leaked:
        // requests may still be in flight on them, and an update
        // happens at most once per process.
        val coreTexts = readTexts(AdFilterLists.CORE_LISTS)
        val noticeTexts = readTexts(AdFilterLists.NOTICE_LISTS)
        listsPresent = coreTexts.isNotEmpty()
        if (coreTexts.isNotEmpty()) {
            hostTable = HostFastTable.extract(coreTexts)
            saveHostTable()
        }
        val freshMeta = readMeta()
        val newCore = loadEngine("core", coreTexts, MODE_ALL, freshMeta)
        if (newCore != 0L) coreHandle = newCore
        val newNotices = loadEngine("notices", noticeTexts, MODE_COSMETIC_ONLY, freshMeta)
        if (newNotices != 0L) noticesHandle = newNotices
        decisionCache.clear()
        synchronized(pageStates) { pageStates.clear() }
    }

    private fun download(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Tov/0.1 (Android) filter-list update")
            }
            if (connection.responseCode !in 200..299) return null
            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_LIST_BYTES) return null
                }
                out.toByteArray()
            }
            String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
