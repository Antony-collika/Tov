package com.example.byokchat.browser

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebSettings
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.UUID
import okhttp3.Request

data class DownloadPromptChoice(val fileName: String, val folder: DownloadFolder)
data class DownloadPromptRequest(
    val fileName: String,
    val totalBytes: Long,
    val defaultFolder: DownloadFolder,
    val result: CompletableDeferred<DownloadPromptChoice?> = CompletableDeferred(),
    val warning: String? = null,
)

data class DownloadWarningAsk(
    val fileName: String,
    val warning: String,
    val result: CompletableDeferred<Boolean> = CompletableDeferred(),
)

data class DownloadFolderAsk(
    val fileName: String,
    val owner: DownloadOwner = DownloadOwner.USER,
    val result: CompletableDeferred<DownloadFolder?> = CompletableDeferred(),
)

data class DownloadApprovalRequest(
    val fileName: String,
    val host: String,
    val mimeType: String,
    val contentLength: Long,
    val tabName: String,
    val result: CompletableDeferred<SiteApproval> = CompletableDeferred(),
    @Volatile var includeSubdomains: Boolean = false,
    val warning: String? = null,
)

fun BrowserSession.resolveDownloadWarning(approved: Boolean) {
    val ask = _downloadWarningAsk.value ?: return
    _downloadWarningAsk.value = null
    ask.result.complete(approved)
}

fun BrowserSession.resolveDownloadPrompt(choice: DownloadPromptChoice?) {
    val req = _downloadPrompt.value ?: return
    val normalized = choice?.copy(
        folder = DownloadFolders.normalized(choice.folder),
    )
    if (normalized != null) {
        store?.setDownloadFolder(normalized.folder, DownloadOwner.USER)
    }
    _downloadPrompt.value = null
    req.result.complete(normalized)
}

fun BrowserSession.downloadFolder(owner: DownloadOwner = DownloadOwner.USER): DownloadFolder? =
    store?.downloadFolder(owner)

fun BrowserSession.setDownloadFolder(folder: DownloadFolder, owner: DownloadOwner = DownloadOwner.USER) {
    store?.setDownloadFolder(folder, owner)
}

internal fun BrowserSession.upsertDownloadRecord(entry: DownloadEntry) {
    store?.upsertDownload(entry)
    _downloads.update { BrowserStore.upsertDownloadEntry(it, entry) }
}

fun BrowserSession.cancelDownload(id: String): Boolean {
    val entry = _downloads.value.firstOrNull { it.id == id }
        ?: store?.downloads()?.firstOrNull { it.id == id }
        ?: return false
    if (entry.status != DownloadStatus.RUNNING) return false
    val job = downloadJobs[id] ?: return false
    downloadCalls[id]?.cancel()
    job.cancel()
    return true
}

fun BrowserSession.retryDownload(id: String): Boolean {
    val entry = _downloads.value.firstOrNull { it.id == id }
        ?: store?.downloads()?.firstOrNull { it.id == id }
        ?: return false
    if (!DownloadPresentation.canRetry(entry)) return false
    if (downloadJobs[id]?.isActive == true) return false
    val warning = DownloadWarning.warningText(
        entry.url, entry.fileName, entry.mimeType,
    )
    if (warning != null) {
        if (_downloadWarningAsk.value != null) return false
        scope.launch {
            val ask = DownloadWarningAsk(entry.fileName, warning)
            _downloadWarningAsk.value = ask
            val approved = try {
                withTimeoutOrNull(approvalTimeoutMs) { ask.result.await() }
                    ?: false
            } finally {
                if (_downloadWarningAsk.value === ask) {
                    _downloadWarningAsk.value = null
                }
            }
            if (approved) retryDownloadNow(entry)
        }
        return true
    }
    return retryDownloadNow(entry)
}

internal fun BrowserSession.retryDownloadNow(entry: DownloadEntry): Boolean {
    if (downloadJobs[entry.id]?.isActive == true) return false
    val reset = entry.copy(
        status = DownloadStatus.RUNNING,
        path = "",
        createdAt = System.currentTimeMillis(),
        downloadedBytes = 0L,
        error = "",
    )
    upsertDownloadRecord(reset)
    val userAgent = appContext?.let {
        runCatching { WebSettings.getDefaultUserAgent(it) }.getOrNull()
    }.orEmpty()
    launchDownload(
        tab = null,
        event = DriverEvent.Download(
            url = entry.url,
            userAgent = userAgent,
            contentDisposition = "",
            mimeType = entry.mimeType,
            contentLength = entry.totalBytes,
        ),
        entry = reset,
    )
    return true
}

fun BrowserSession.removeDownloadRecord(id: String): Boolean {
    if (downloadJobs[id]?.isActive == true) return false
    store?.removeDownload(id)
    _downloads.update { list -> list.filterNot { it.id == id } }
    _downloadProgress.update { it - id }
    return true
}

fun BrowserSession.clearFinishedDownloads() {
    store?.clearFinishedDownloads()
    _downloads.update { BrowserStore.downloadsAfterClearFinished(it) }
    val runningIds = _downloads.value.map { it.id }.toSet()
    _downloadProgress.update { progress ->
        progress.filterKeys { it in runningIds }
    }
}

fun BrowserSession.resolveDownloadFolderAsk(folder: DownloadFolder?) {
    val ask = _downloadFolderAsk.value ?: return
    val normalized = folder?.let { DownloadFolders.normalized(it) }
    if (normalized != null) store?.setDownloadFolder(normalized, ask.owner)
    _downloadFolderAsk.value = null
    ask.result.complete(normalized)
}

internal suspend fun BrowserSession.ensureDownloadFolder(
    fileName: String,
    owner: DownloadOwner,
): DownloadFolder? {
    store?.downloadFolder(owner)?.let { return it }
    return downloadAskMutex.withLock {
        store?.downloadFolder(owner)?.let { return@withLock it }
        val ask = DownloadFolderAsk(fileName, owner)
        _downloadFolderAsk.value = ask
        try {
            ask.result.await()
        } finally {
            if (_downloadFolderAsk.value === ask) _downloadFolderAsk.value = null
        }
    }
}

fun BrowserSession.downloadFromLongPress(url: String) {
    val tab = viewedTab() ?: return
    if (url.isBlank()) return
    val userAgent = appContext?.let {
        runCatching { WebSettings.getDefaultUserAgent(it) }.getOrNull()
    }.orEmpty()
    startDownload(
        tab,
        DriverEvent.Download(url, userAgent, "", "", -1L),
        userGesture = true,
    )
}

internal fun BrowserSession.startDownload(tab: TabState, event: DriverEvent.Download, userGesture: Boolean = false) {
    val guessed = DownloadNames.fromContentDisposition(event.contentDisposition)
        ?: URLUtil.guessFileName(event.url, event.contentDisposition, event.mimeType)
    val fileName = DownloadNames.safeFileName(guessed, event.mimeType)
    val warning = DownloadWarning.warningText(
        event.url, fileName, event.mimeType, pageUrl = tab.url,
    )
    val owner = DownloadOwnership.owner(
        tabMode = tab.mode,
        tabId = tab.id,
        agentTabId = agentTabId.value,
        ownership = ownership.value,
        userGesture = userGesture,
    )
    if (owner == DownloadOwner.AGENT) {
        scope.launch {
            if (requestDownloadApproval(tab, event, fileName, warning)) {
                beginDownload(tab, event, fileName, owner = owner)
            } else {
                val host = downloadHost(tab, event)
                val cause = "The user did not approve downloading \"$fileName\" " +
                    "from $host, so the file was not downloaded. " +
                    "Do not retry this download; ask the user, or continue without it."
                synchronized(downloadLines) {
                    downloadLines.addLast("download: refused file=\"$fileName\" cause=\"$cause\"")
                }
                _notice.value = BrowserNotice("Download not approved: $fileName")
            }
        }
        return
    }
    scope.launch {
        downloadPromptMutex.withLock {
            val req = DownloadPromptRequest(
                fileName = fileName,
                totalBytes = event.contentLength,
                defaultFolder = store?.downloadFolder(DownloadOwner.USER)
                    ?: DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS),
                warning = warning,
            )
            _downloadPrompt.value = req
            val choice = try {
                req.result.await()
            } finally {
                if (_downloadPrompt.value === req) _downloadPrompt.value = null
            }
            if (choice != null) {
                beginDownload(
                    tab, event,
                    DownloadNames.safeFileName(choice.fileName, event.mimeType),
                    choice.folder,
                    owner = owner,
                )
            }
        }
    }
}

internal fun BrowserSession.downloadHost(tab: TabState, event: DriverEvent.Download): String {
    val fromUrl = runCatching { java.net.URI(event.url).host }.getOrNull()
    val raw = fromUrl?.takeIf { it.isNotBlank() }
        ?: AddressInput.hostOf(tab.url)
    return normalizeBrowserHost(raw).ifBlank { "this page" }
}

internal suspend fun BrowserSession.requestDownloadApproval(
    tab: TabState,
    event: DriverEvent.Download,
    fileName: String,
    warning: String? = null,
): Boolean {
    val host = downloadHost(tab, event)
    if (warning == null && DownloadApprovalPolicy.isCovered(
            host,
            store?.downloadGrantHosts() ?: emptySet(),
            store?.downloadGrantSubdomainRoots() ?: emptySet(),
        )
    ) return true
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    var includeSubdomains = false
    val decision = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) return@withLock SiteApproval.Denied
            val req = DownloadApprovalRequest(
                fileName = fileName,
                host = host,
                mimeType = event.mimeType,
                contentLength = event.contentLength,
                tabName = tab.title.ifBlank { host },
                warning = warning,
            )
            _pendingDownloadApproval.value = req
            auditLog.log(
                sessionId, "download_approval_requested",
                mapOf("host" to host, "file" to fileName),
            )
            try {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                    ?: SiteApproval.Denied
            } finally {
                includeSubdomains = req.includeSubdomains
                if (_pendingDownloadApproval.value == req) {
                    _pendingDownloadApproval.value = null
                }
            }
        }
    } ?: SiteApproval.Denied
    if (decision == SiteApproval.ApprovedAlways) {
        store?.setDownloadGrantHost(host, true)
        if (includeSubdomains) store?.setDownloadGrantSubdomains(host, true)
    }
    auditLog.log(
        sessionId, "download_approval_answered",
        mapOf(
            "host" to host, "decision" to decision.name,
            "subdomains" to includeSubdomains.toString(),
        ),
    )
    return decision != SiteApproval.Denied
}

fun BrowserSession.resolveDownloadApproval(decision: SiteApproval, includeSubdomains: Boolean = false) {
    _pendingDownloadApproval.value?.let { req ->
        req.includeSubdomains = includeSubdomains
        req.result.complete(decision)
    }
}

fun BrowserSession.downloadGrants(): Pair<Set<String>, Set<String>> =
    (store?.downloadGrantHosts() ?: emptySet()) to
        (store?.downloadGrantSubdomainRoots() ?: emptySet())

fun BrowserSession.revokeDownloadGrant(host: String) {
    store?.setDownloadGrantHost(host, false)
    store?.setDownloadGrantSubdomains(host, false)
}

fun BrowserSession.downloadGrantEntries(): List<TimedGrant> =
    mergedGrantEntries(GrantKind.DOWNLOAD, downloadGrants().first)

internal fun BrowserSession.beginDownload(tab: TabState, event: DriverEvent.Download, fileName: String, chosenFolder: DownloadFolder? = null, owner: DownloadOwner) {
    val entry = DownloadEntry(
        id = UUID.randomUUID().toString().take(8),
        url = if (tab.mode == TabMode.INCOGNITO) "" else event.url,
        fileName = fileName,
        status = DownloadStatus.RUNNING, path = "",
        createdAt = System.currentTimeMillis(),
        totalBytes = event.contentLength,
        mimeType = event.mimeType,
        owner = owner,
    )
    upsertDownloadRecord(entry)
    launchDownload(tab, event, entry, chosenFolder)
}

internal fun BrowserSession.launchDownload(
    tab: TabState?,
    event: DriverEvent.Download,
    entry: DownloadEntry,
    chosenFolder: DownloadFolder? = null,
) {
    _downloadProgress.update {
        it + (entry.id to DownloadProgress(entry.id, 0L, entry.totalBytes))
    }
    if (tab != null) downloadTabIds[entry.id] = tab.id
    downloadCookieProfiles[entry.id] = DownloadCookiePolicy.profileFor(tab?.mode)
    val job = scope.launch(Dispatchers.IO) { runDownload(tab, event, entry, chosenFolder) }
    downloadJobs[entry.id] = job
    job.invokeOnCompletion {
        val wasCurrent = downloadJobs.remove(entry.id, job)
        if (wasCurrent || downloadJobs[entry.id] == null) {
            downloadCalls.remove(entry.id)
            downloadTabIds.remove(entry.id)
            downloadCookieProfiles.remove(entry.id)
            _downloadProgress.update { it - entry.id }
            wipeIncognitoIfUnused()
            scheduleDiscardPass()
        }
    }
}

internal suspend fun BrowserSession.runDownload(
    tab: TabState?,
    event: DriverEvent.Download,
    entry: DownloadEntry,
    chosenFolder: DownloadFolder? = null,
) {
    var target: DownloadTarget? = null
    try {
        val ctx = appContext
            ?: throw IllegalStateException("Downloads are not available in this session.")
        val folder = chosenFolder ?: ensureDownloadFolder(entry.fileName, entry.owner)
            ?: throw IllegalStateException(
                "Download cancelled: no save folder was chosen. " +
                    "The next download will ask again.",
            )
        var startedNoticePosted = false
        fun postDownloadStarted() {
            if (startedNoticePosted) return
            startedNoticePosted = true
            _notice.value = BrowserNotice(
                if (tab?.mode == TabMode.INCOGNITO) {
                    "Download started. The file stays on this device after incognito ends."
                } else "Download started",
                actionLabel = "View downloads", downloadId = entry.id,
            )
        }
        setDownloadPhase(entry, "Connecting")
        var fileName = entry.fileName
        var mime = event.mimeType
        var total = event.contentLength
        val writeBytes: suspend () -> Pair<DownloadTarget, Long>
        when {
            event.url.startsWith("data:", ignoreCase = true) -> {
                val (bytes, dataMime) = DownloadNames.decodeDataUrl(event.url)
                    ?: throw IllegalStateException(
                        "The page gave a data: file that could not be read.",
                    )
                if (mime.isBlank()) mime = dataMime
                fileName = DownloadNames.safeFileName(fileName, mime)
                total = bytes.size.toLong()
                writeBytes = {
                    postDownloadStarted()
                    val t = DownloadWriter.create(ctx, folder, fileName, mime)
                        .also { target = it }
                    t.output.use { it.write(bytes) }
                    t to bytes.size.toLong()
                }
            }
            event.url.startsWith("blob:", ignoreCase = true) -> {
                val blobTab = tab ?: throw IllegalStateException(
                    "The page-generated file can only be downloaded " +
                        "while its page is open. Download it again from the page.",
                )
                if (blobTab.discarded) throw IllegalStateException(
                    "The page that generated this file was discarded to " +
                        "save memory, so the file no longer exists. " +
                        "Open the tab and download it again from the page.",
                )
                val driver = drivers[blobTab.id] ?: throw IllegalStateException(
                    "The page that generated this file is no longer open. " +
                        "Download it again from the page.",
                )
                val key = "__tovBlob_" + entry.id
                val chunkKey = key + "_chunk"
                suspend fun cleanupBlob() {
                    runCatching {
                        driver.evaluateJs(
                            "(function(){delete window[${jsString(key)}];" +
                                "delete window[${jsString(key + "_blob")}];" +
                                "delete window[${jsString(chunkKey)}];return ''})()",
                            5_000,
                        )
                    }
                }
                val startScript = "(function(){window[${jsString(key)}]=" +
                    "{state:'loading',size:-1,type:'',error:''};" +
                    "fetch(${jsString(event.url)}).then(function(r){return r.blob()})" +
                    ".then(function(b){window[${jsString(key + "_blob")}]=b;" +
                    "window[${jsString(key)}]={state:'ready',size:b.size," +
                    "type:b.type||'',error:''};})" +
                    ".catch(function(e){window[${jsString(key)}]=" +
                    "{state:'error',size:-1,type:''," +
                    "error:String(e&&e.message||e||'read failed')};});" +
                    "return 'started'})()"
                driver.evaluateJs(startScript, 10_000)
                var blobSize = -1L
                var blobMime = ""
                var blobError: String? = null
                val metaDeadline = System.currentTimeMillis() + 60_000
                while (System.currentTimeMillis() < metaDeadline) {
                    delay(200)
                    val raw = unquoteJsResult(
                        driver.evaluateJs(
                            "(function(){return JSON.stringify(" +
                                "window[${jsString(key)}]||{state:'missing'})})()",
                            10_000,
                        ),
                    )
                    val meta = runCatching {
                        kotlinx.serialization.json.Json.parseToJsonElement(raw)
                            as? kotlinx.serialization.json.JsonObject
                    }.getOrNull() ?: continue
                    fun metaText(field: String): String =
                        (meta[field] as? kotlinx.serialization.json.JsonPrimitive)
                            ?.content ?: ""
                    when (metaText("state")) {
                        "ready" -> {
                            blobSize = metaText("size").toLongOrNull() ?: -1L
                            blobMime = metaText("type")
                            break
                        }
                        "error" -> {
                            blobError = metaText("error")
                                .ifBlank { "the page could not read its own file" }
                            break
                        }
                    }
                }
                if (blobSize < 0L) {
                    cleanupBlob()
                    throw IllegalStateException(
                        "The page-generated file could not be read from the page" +
                            (blobError?.let { ": $it" } ?: " in time") +
                            ". Try the download again while the page is open.",
                    )
                }
                if (mime.isBlank()) mime = blobMime
                fileName = DownloadNames.safeFileName(fileName, mime)
                total = blobSize
                val downloadJob =
                    kotlinx.coroutines.currentCoroutineContext()[Job]
                writeBytes = {
                    postDownloadStarted()
                    val t = DownloadWriter.create(ctx, folder, fileName, mime)
                        .also { target = it }
                    val speed = DownloadSpeedTracker()
                    var lastProgressEmitMs = 0L
                    var written = 0L
                    try {
                        t.output.use { out ->
                            while (true) {
                                if (downloadJob?.isCancelled == true) {
                                    throw CancellationException(
                                        "Download cancelled.",
                                    )
                                }
                                val range = BlobDownloadChunks.chunkRange(
                                    written, blobSize,
                                ) ?: break
                                val (offset, end) = range
                                val chunkScript = "(function(){" +
                                    "window[${jsString(chunkKey)}]='';" +
                                    "var b=window[${jsString(key + "_blob")}];" +
                                    "if(!b){window[${jsString(chunkKey)}]=" +
                                    "'error:the page no longer holds the file';" +
                                    "return 'started';}" +
                                    "b.slice($offset,$end).arrayBuffer()" +
                                    ".then(function(buf){var bytes=new Uint8Array(buf);" +
                                    "var bin='';var step=32768;" +
                                    "for(var i=0;i<bytes.length;i+=step){" +
                                    "bin+=String.fromCharCode.apply(null," +
                                    "bytes.subarray(i,Math.min(i+step,bytes.length)));}" +
                                    "window[${jsString(chunkKey)}]=btoa(bin);})" +
                                    ".catch(function(e){window[${jsString(chunkKey)}]=" +
                                    "'error:'+String(e&&e.message||e||'read failed');});" +
                                    "return 'started'})()"
                                driver.evaluateJs(chunkScript, 10_000)
                                var chunkText = ""
                                val chunkDeadline =
                                    System.currentTimeMillis() + 60_000
                                while (System.currentTimeMillis() < chunkDeadline) {
                                    if (downloadJob?.isCancelled == true) {
                                        throw CancellationException(
                                            "Download cancelled.",
                                        )
                                    }
                                    delay(100)
                                    val value = unquoteJsResult(
                                        driver.evaluateJs(
                                            "(function(){return window[" +
                                                "${jsString(chunkKey)}]||''})()",
                                            10_000,
                                        ),
                                    )
                                    if (value.isNotEmpty()) {
                                        chunkText = value
                                        break
                                    }
                                }
                                if (chunkText.startsWith("error:")) {
                                    throw IllegalStateException(
                                        "The page-generated file could not be " +
                                            "read from the page: " +
                                            chunkText.removePrefix("error:") +
                                            ". Try the download again while " +
                                            "the page is open.",
                                    )
                                }
                                val bytes = BlobDownloadChunks.decodeChunk(chunkText)
                                    ?: throw IllegalStateException(
                                        "A part of the page-generated file " +
                                            "arrived unreadable at byte $offset. " +
                                            "Try the download again while " +
                                            "the page is open.",
                                    )
                                if (bytes.size.toLong() != end - offset) {
                                    throw IllegalStateException(
                                        "A part of the page-generated file " +
                                            "arrived incomplete at byte $offset " +
                                            "(${bytes.size} of ${end - offset} " +
                                            "bytes). Try the download again " +
                                            "while the page is open.",
                                    )
                                }
                                try {
                                    out.write(bytes)
                                } catch (e: java.io.IOException) {
                                    throw IllegalStateException(
                                        "Could not write the file to " +
                                            "\"${folder.relativePath}\": " +
                                            (e.message ?: "storage error"),
                                    )
                                }
                                written += bytes.size
                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastProgressEmitMs >= 400L ||
                                    BlobDownloadChunks.isComplete(written, blobSize)
                                ) {
                                    lastProgressEmitMs = nowMs
                                    val sample = speed.sample(
                                        entry.id, written, blobSize, nowMs,
                                    )
                                    _downloadProgress.update {
                                        it + (entry.id to sample)
                                    }
                                    upsertDownloadRecord(
                                        entry.copy(
                                            fileName = t.displayName,
                                            path = t.location,
                                            totalBytes = blobSize,
                                            downloadedBytes = written,
                                            mimeType = mime,
                                        ),
                                    )
                                }
                            }
                        }
                    } finally {
                        cleanupBlob()
                    }
                    if (!BlobDownloadChunks.isComplete(written, blobSize)) {
                        throw IllegalStateException(
                            "The page-generated file arrived incomplete " +
                                "($written of $blobSize bytes). Try the " +
                                "download again while the page is open.",
                        )
                    }
                    t to written
                }
            }
            event.url.startsWith("http://", true) ||
                event.url.startsWith("https://", true) -> {
                val downloadJob =
                    kotlinx.coroutines.currentCoroutineContext()[Job]
                val speed = DownloadSpeedTracker()
                var lastProgressEmitMs = 0L
                val cookieProfile = DownloadCookiePolicy.profileFor(tab?.mode)
                val cookieDriver = tab?.let { drivers[it.id] }
                val deadlineMs = System.currentTimeMillis() + PageDownload.DEADLINE_MS
                var currentPhase = "Connecting"
                fun phase(phase: String) {
                    currentPhase = phase
                    setDownloadPhase(entry, phase, total = total)
                }
                writeBytes = {
                    val pageDriver = tab?.takeIf {
                            !it.discarded &&
                                PageDownload.sameOrigin(it.url, event.url)
                        }?.let { drivers[it.id] }
                    val systemManagerAvailable =
                        folder.kind == DownloadFolderKind.DEVICE_DOWNLOADS &&
                            tab?.mode != TabMode.INCOGNITO &&
                            android.os.Build.VERSION.SDK_INT >=
                                android.os.Build.VERSION_CODES.Q
                    val pageFirst = entry.owner == DownloadOwner.USER &&
                        pageDriver != null &&
                        PageDownload.likelyPageGenerated(
                            event.contentDisposition,
                            event.contentLength,
                        )
                    val routes = PageDownload.routeOrder(
                        userInitiated = entry.owner == DownloadOwner.USER,
                        pageAvailable = pageDriver != null,
                        systemManagerAvailable = systemManagerAvailable,
                        pageFirst = pageFirst,
                    )
                    var routeWritten = 0L
                    var headersAtMs: Long? = null
                    var routeStartedMs = System.currentTimeMillis()
                    fun progress(writtenNow: Long, totalNow: Long) {
                        routeWritten = maxOf(routeWritten, writtenNow)
                        if (writtenNow > 0) postDownloadStarted()
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastProgressEmitMs >= 400L) {
                            lastProgressEmitMs = nowMs
                            val sample = speed.sample(
                                entry.id, writtenNow, totalNow, nowMs,
                            ).copy(phase = currentPhase)
                            _downloadProgress.update {
                                it + (entry.id to sample)
                            }
                        }
                    }
                    fun routePhase(newPhase: String) {
                        phase(newPhase)
                        if (newPhase == "Downloading") {
                            postDownloadStarted()
                            if (headersAtMs == null) {
                                headersAtMs = System.currentTimeMillis()
                                auditLog.log(
                                    sessionId, "download_headers",
                                    mapOf(
                                        "elapsedMs" to
                                            (headersAtMs!! - routeStartedMs)
                                                .toString(),
                                    ),
                                )
                            }
                        }
                    }
                    var result: Pair<DownloadTarget, Long>? = null
                    var lastError: Exception? = null
                    for ((index, route) in routes.withIndex()) {
                        routeWritten = 0L
                        headersAtMs = null
                        routeStartedMs = System.currentTimeMillis()
                        fileName = entry.fileName
                        mime = event.mimeType
                        total = event.contentLength
                        phase("Connecting")
                        auditLog.log(
                            sessionId, "download_transport",
                            mapOf(
                                "route" to route.name,
                                "owner" to entry.owner.name,
                                "attempt" to (index + 1).toString(),
                            ),
                        )
                        try {
                            result = when (route) {
                                PageDownload.Route.PAGE -> downloadInPage(
                                    pageDriver!!, event, entry, ctx, folder,
                                    deadlineMs = deadlineMs,
                                    maxPageBytes = if (pageFirst && index == 0) {
                                        PageDownload.PAGE_FIRST_MAX_BYTES
                                    } else {
                                        null
                                    },
                                    isCancelled = {
                                        downloadJob?.isCancelled == true
                                    },
                                    onProgress = { w, t -> progress(w, t) },
                                    onPhase = { routePhase(it) },
                                    onHeaders = { name, m, tot ->
                                        fileName = name; mime = m; total = tot
                                    },
                                    onTarget = { target = it },
                                )
                                PageDownload.Route.SYSTEM_MANAGER ->
                                    downloadWithSystemManager(
                                        event, entry, ctx,
                                        pageUrl = tab?.url ?: "",
                                        cookieHeader = cookieDriver
                                            ?.downloadCookieHeader(event.url)
                                            ?: runCatching {
                                                CookieManager.getInstance()
                                                    .getCookie(event.url)
                                            }.getOrNull(),
                                        deadlineMs = deadlineMs,
                                        firstByteTimeoutEnabled =
                                            index < routes.lastIndex,
                                        isCancelled = {
                                            downloadJob?.isCancelled == true
                                        },
                                        onProgress = { w, t -> progress(w, t) },
                                        onPhase = { routePhase(it) },
                                        onHeaders = { name, m, tot ->
                                            fileName = name; mime = m; total = tot
                                        },
                                        onTarget = { target = it },
                                    )
                                PageDownload.Route.HTTP ->
                                    downloadHttpFallback(
                                        event, entry, ctx, folder, tab,
                                        cookieProfile, cookieDriver,
                                        deadlineMs, downloadJob,
                                        firstByteDeadlineMs =
                                            if (index < routes.lastIndex) {
                                                System.currentTimeMillis() +
                                                    PageDownload
                                                        .STANDARD_FIRST_BYTE_MS
                                            } else {
                                                null
                                            },
                                        onProgress = { w, t -> progress(w, t) },
                                        onPhase = { routePhase(it) },
                                    ) { name, m, tot ->
                                        fileName = name; mime = m; total = tot
                                    }.also { target = it.first }
                            }
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            lastError = e
                            val canFallback =
                                index < routes.lastIndex && routeWritten == 0L
                            auditLog.log(
                                sessionId, "download_transport_failed",
                                mapOf(
                                    "route" to route.name,
                                    "bytes" to routeWritten.toString(),
                                    "errorType" to e.javaClass.simpleName,
                                    "fallback" to canFallback.toString(),
                                ),
                            )
                            if (!canFallback) throw e
                            target?.let {
                                runCatching { it.output.close() }
                                it.abort()
                            }
                            target = null
                            _downloadProgress.update {
                                it + (entry.id to DownloadProgress(
                                    entry.id, 0L, event.contentLength,
                                    phase = "Connecting",
                                ))
                            }
                        }
                    }
                    result ?: throw lastError ?: IllegalStateException(
                        "The download could not be started.",
                    )
                }
            }
            else -> throw IllegalStateException(
                "This kind of link cannot be downloaded: " +
                    event.url.substringBefore(':') + ":",
            )
        }
        val (doneTarget, written) = writeBytes()
        doneTarget.finish()
        val done = entry.copy(
            fileName = doneTarget.displayName,
            status = DownloadStatus.DONE,
            path = doneTarget.location,
            totalBytes = if (total > 0) total else written,
            downloadedBytes = written,
            mimeType = mime,
            error = "",
        )
        upsertDownloadRecord(done)
        _notice.value = BrowserNotice(
            "Downloaded ${done.fileName} to ${folder.relativePath}.",
            actionLabel = "Open", downloadId = done.id,
        )
        if (done.owner == DownloadOwner.AGENT) synchronized(downloadLines) {
            downloadLines.addLast(
                "download: done id=${done.id} file=\"${done.fileName}\" " +
                    "bytes=$written folder=\"${folder.relativePath}\" " +
                    "(read it with web_read_download)",
            )
        }
        auditLog.log(
            sessionId, "download_done",
            mapOf("file" to done.fileName, "bytes" to written.toString()),
        )
    } catch (e: CancellationException) {
        target?.abort()
        val latest = _downloads.value.firstOrNull { it.id == entry.id } ?: entry
        upsertDownloadRecord(
            latest.copy(
                status = DownloadStatus.CANCELLED,
                path = "",
                error = "Cancelled by you.",
            ),
        )
        _notice.value = BrowserNotice("Download cancelled: ${latest.fileName}", actionLabel = "View downloads", downloadId = latest.id)
        if (entry.owner == DownloadOwner.AGENT) synchronized(downloadLines) {
            downloadLines.addLast(
                "download: cancelled id=${entry.id} " +
                    "file=\"${latest.fileName}\" cause=\"The user cancelled " +
                    "this download. Do not restart it; ask the user, or " +
                    "continue without it.\"",
            )
        }
        auditLog.log(
            sessionId, "download_cancelled",
            mapOf("file" to latest.fileName),
        )
        throw e
    } catch (e: Exception) {
        target?.abort()
        val cause = e.message ?: e.javaClass.simpleName
        val latest = _downloads.value.firstOrNull { it.id == entry.id } ?: entry
        upsertDownloadRecord(
            latest.copy(
                status = DownloadStatus.FAILED,
                path = "",
                error = cause,
            ),
        )
        _notice.value = BrowserNotice("Download failed: $cause", actionLabel = "View downloads", downloadId = latest.id)
        if (entry.owner == DownloadOwner.AGENT) synchronized(downloadLines) {
            downloadLines.addLast(
                "download: failed id=${entry.id} file=\"${entry.fileName}\" cause=\"$cause\"",
            )
        }
        auditLog.log(
            sessionId, "download_failed",
            mapOf("file" to entry.fileName, "cause" to cause),
        )
    }
}

internal fun BrowserSession.setDownloadPhase(
    entry: DownloadEntry,
    phase: String,
    written: Long = 0L,
    total: Long = entry.totalBytes,
) {
    _downloadProgress.update { current ->
        val existing = current[entry.id]
        current + (entry.id to DownloadProgress(
            id = entry.id,
            downloadedBytes = maxOf(written, existing?.downloadedBytes ?: 0L),
            totalBytes = if (total > 0) total else existing?.totalBytes ?: total,
            bytesPerSecond = existing?.bytesPerSecond ?: 0L,
            etaSeconds = existing?.etaSeconds,
            phase = phase,
        ))
    }
}

internal fun BrowserSession.downloadHttpFallback(
    event: DriverEvent.Download,
    entry: DownloadEntry,
    ctx: Context,
    folder: DownloadFolder,
    tab: TabState?,
    cookieProfile: DownloadCookieProfile,
    cookieDriver: BrowserDriver?,
    deadlineMs: Long,
    downloadJob: Job?,
    firstByteDeadlineMs: Long? = null,
    onProgress: (written: Long, total: Long) -> Unit = { _, _ -> },
    onPhase: (String) -> Unit = {},
    onHeaders: (String, String, Long) -> Unit,
): Pair<DownloadTarget, Long> {
    var currentPhase = "Connecting"
    return downloadHttp(
        event, entry, ctx, folder,
        pageUrl = tab?.url ?: "",
        cookieProvider = { url ->
            when (cookieProfile) {
                DownloadCookieProfile.INCOGNITO ->
                    cookieDriver?.downloadCookieHeader(url)
                DownloadCookieProfile.NORMAL ->
                    cookieDriver?.downloadCookieHeader(url)
                        ?: runCatching {
                            CookieManager.getInstance().getCookie(url)
                        }.getOrNull()
            }
        },
        storeCookies = { url, setCookies ->
            when (cookieProfile) {
                DownloadCookieProfile.INCOGNITO ->
                    cookieDriver?.storeDownloadCookies(url, setCookies)
                DownloadCookieProfile.NORMAL ->
                    if (cookieDriver != null) {
                        cookieDriver.storeDownloadCookies(url, setCookies)
                    } else {
                        setCookies.forEach { header ->
                            runCatching {
                                CookieManager.getInstance().setCookie(url, header)
                            }
                        }
                    }
            }
        },
        isCancelled = { downloadJob?.isCancelled == true },
        firstByteDeadlineMs = firstByteDeadlineMs,
        onProgress = { writtenNow, totalNow ->
            onProgress(writtenNow, totalNow)
        },
        deadlineMs = deadlineMs,
        onPhase = { phase ->
            currentPhase = phase
            setDownloadPhase(entry, phase, total = entry.totalBytes)
            onPhase(phase)
        },
        onHeaders = onHeaders,
    )
}

private class PageDownloadUnavailable(message: String) : Exception(message)

internal class PageDownloadMessage(
    val json: kotlinx.serialization.json.JsonObject,
    val reply: (String) -> Unit,
)
internal suspend fun BrowserSession.downloadInPagePush(
    driver: BrowserDriver,
    event: DriverEvent.Download,
    entry: DownloadEntry,
    ctx: Context,
    folder: DownloadFolder,
    deadlineMs: Long,
    maxPageBytes: Long? = null,
    isCancelled: () -> Boolean,
    onProgress: (written: Long, total: Long) -> Unit,
    onPhase: (String) -> Unit,
    onHeaders: (String, String, Long) -> Unit,
    onTarget: (DownloadTarget) -> Unit,
): Pair<DownloadTarget, Long> {
    val token = UUID.randomUUID().toString().replace("-", "")
    val channel =
        kotlinx.coroutines.channels.Channel<PageDownloadMessage>(16)
    pageDownloadRoutes[token] = channel
    driver.setPageDownloadHandler { data, reply ->
        val json = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(data)
                as? kotlinx.serialization.json.JsonObject
        }.getOrNull() ?: return@setPageDownloadHandler
        val msgToken = (json["token"] as?
            kotlinx.serialization.json.JsonPrimitive)?.content
        val route = msgToken?.let { pageDownloadRoutes[it] }
            ?: return@setPageDownloadHandler
        route.trySend(PageDownloadMessage(json, reply))
    }
    var target: DownloadTarget? = null
    var written = 0L
    var total = event.contentLength
    var mime = event.mimeType
    var headersSeen = false
    try {
        onPhase("Connecting")
        val started = unquoteJsResult(
            driver.evaluateJs(PageDownload.pushStartJs(token, event.url), 10_000),
        )
        if (started == "no-bridge") {
            throw PageDownloadUnavailable(
                "The page download bridge is not available.",
            )
        }
        onPhase("Waiting for site")
        val startedMs = System.currentTimeMillis()
        var lastChunkMs = startedMs
        while (true) {
            if (isCancelled()) {
                runCatching {
                    driver.evaluateJs(PageDownload.pushCancelJs(token), 5_000)
                }
                throw CancellationException("Download cancelled.")
            }
            val now = System.currentTimeMillis()
            val waitMs = minOf(
                deadlineMs - now,
                when {
                    !headersSeen ->
                        startedMs + PageDownload.FIRST_RESPONSE_MS - now
                    written == 0L && maxPageBytes != null ->
                        lastChunkMs + PageDownload.FIRST_RESPONSE_MS - now
                    else -> lastChunkMs + PageDownload.INACTIVITY_MS - now
                },
            )
            if (waitMs <= 0) {
                runCatching {
                    driver.evaluateJs(PageDownload.pushCancelJs(token), 5_000)
                }
                if (!headersSeen ||
                    (written == 0L && maxPageBytes != null)
                ) {
                    throw PageDownloadUnavailable(
                        "The page did not answer the download in time.",
                    )
                }
                throw IllegalStateException(
                    if (now > deadlineMs) {
                        "The download took too long and was stopped. " +
                            "Check the connection and try again."
                    } else {
                        "The site stopped sending the file " +
                            "($written bytes received). Try the download again."
                    },
                )
            }
            val message = withTimeoutOrNull(waitMs) { channel.receive() }
                ?: continue
            val json = message.json
            fun text(field: String): String =
                (json[field] as? kotlinx.serialization.json.JsonPrimitive)
                    ?.content ?: ""
            when (text("kind")) {
                "headers" -> {
                    headersSeen = true
                    lastChunkMs = System.currentTimeMillis()
                    val headerTotal = text("total").toLongOrNull() ?: -1L
                    if (maxPageBytes != null && headerTotal > maxPageBytes) {
                        throw PageDownloadUnavailable(
                            "The file is too large for the page route.",
                        )
                    }
                    if (headerTotal > 0) total = headerTotal
                    if (text("type").isNotBlank()) mime = text("type")
                    val fromHeader = DownloadNames
                        .fromContentDisposition(text("disposition"))
                    val fileName = DownloadNames.safeFileName(
                        fromHeader ?: entry.fileName, mime,
                    )
                    onHeaders(fileName, mime, total)
                    target = DownloadWriter.create(ctx, folder, fileName, mime)
                        .also(onTarget)
                    onPhase("Downloading")
                }
                "chunk" -> {
                    val bytes = runCatching {
                        java.util.Base64.getDecoder().decode(text("chunk"))
                    }.getOrNull() ?: throw IllegalStateException(
                        "A part of the file arrived unreadable at byte " +
                            "$written. Try the download again.",
                    )
                    val out = target?.output
                        ?: throw PageDownloadUnavailable(
                            "The page sent the file before its headers.",
                        )
                    try {
                        out.write(bytes)
                    } catch (e: java.io.IOException) {
                        throw IllegalStateException(
                            "Could not write the file to " +
                                "\"${folder.relativePath}\": " +
                                (e.message ?: "storage error"),
                        )
                    }
                    written += bytes.size
                    lastChunkMs = System.currentTimeMillis()
                    onProgress(written, total)
                    message.reply("ack:$token:${text("seq")}")
                }
                "done" -> {
                    val doneTarget = target
                        ?: throw PageDownloadUnavailable(
                            "The page finished without sending the file.",
                        )
                    if (total > 0 && written < total) {
                        throw IllegalStateException(
                            "The file arrived incomplete " +
                                "($written of $total bytes). " +
                                "Try the download again.",
                        )
                    }
                    runCatching { doneTarget.output.close() }
                    return doneTarget to written
                }
                "error" -> {
                    val cause = text("error")
                        .ifBlank { "the page could not fetch the file" }
                    if (written == 0L && target == null) {
                        throw PageDownloadUnavailable(cause)
                    }
                    throw IllegalStateException(
                        "The download failed after $written bytes: $cause",
                    )
                }
            }
        }
    } catch (e: Exception) {
        if (e !is PageDownloadUnavailable) {
            target?.let { runCatching { it.output.close() }; it.abort() }
        }
        throw e
    } finally {
        pageDownloadRoutes.remove(token)
        channel.close()
        if (pageDownloadRoutes.isEmpty()) {
            driver.setPageDownloadHandler(null)
        }
        runCatching {
            driver.evaluateJs(PageDownload.pushCancelJs(token), 5_000)
        }
    }
}

internal suspend fun BrowserSession.downloadWithSystemManager(
    event: DriverEvent.Download,
    entry: DownloadEntry,
    ctx: Context,
    pageUrl: String,
    cookieHeader: String?,
    deadlineMs: Long,
    firstByteTimeoutEnabled: Boolean = false,
    isCancelled: () -> Boolean,
    onProgress: (written: Long, total: Long) -> Unit,
    onPhase: (String) -> Unit,
    onHeaders: (String, String, Long) -> Unit,
    onTarget: (DownloadTarget) -> Unit,
): Pair<DownloadTarget, Long> {
    val manager = ctx.getSystemService(Context.DOWNLOAD_SERVICE)
        as? android.app.DownloadManager
        ?: throw IllegalStateException(
            "The system download service is not available on this device.",
        )
    val fileName = DownloadNames.uniqueName(
        entry.fileName,
        DownloadWriter.existingDeviceDownloadNames(ctx),
    )
    var mime = event.mimeType
    var total = event.contentLength
    onHeaders(fileName, mime, total)
    val request = android.app.DownloadManager.Request(Uri.parse(event.url))
        .setTitle(fileName)
        .setMimeType(mime.ifBlank { null })
        .setNotificationVisibility(
            android.app.DownloadManager.Request
                .VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
        )
        .setDestinationInExternalPublicDir(
            android.os.Environment.DIRECTORY_DOWNLOADS, fileName,
        )
    if (event.userAgent.isNotBlank()) {
        request.addRequestHeader("User-Agent", event.userAgent)
    }
    cookieHeader?.takeIf { it.isNotBlank() }?.let {
        request.addRequestHeader("Cookie", it)
    }
    DownloadHttpPolicy.refererFor(pageUrl, event.url)?.let {
        request.addRequestHeader("Referer", it)
    }
    onPhase("Connecting")
    val startedMs = System.currentTimeMillis()
    val systemId = manager.enqueue(request)
    val target = DownloadTarget(
        displayName = fileName,
        location = "",
        output = java.io.ByteArrayOutputStream(),
        onFinish = {},
        onAbort = { runCatching { manager.remove(systemId) } },
    )
    onTarget(target)
    var lastStatus = Int.MIN_VALUE
    var lastReason = Int.MIN_VALUE
    try {
        while (true) {
            if (isCancelled()) {
                runCatching { manager.remove(systemId) }
                throw CancellationException("Download cancelled.")
            }
            if (System.currentTimeMillis() > deadlineMs) {
                runCatching { manager.remove(systemId) }
                throw IllegalStateException(
                    "The download took too long and was stopped. " +
                        "Check the connection and try again.",
                )
            }
            val query = android.app.DownloadManager.Query()
                .setFilterById(systemId)
            var status = -1
            var reason = 0
            var downloaded = 0L
            var localUri = ""
            manager.query(query)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    fun col(name: String): Int =
                        cursor.getColumnIndex(name)
                    status = col(android.app.DownloadManager.COLUMN_STATUS)
                        .takeIf { it >= 0 }?.let { cursor.getInt(it) } ?: -1
                    reason = col(android.app.DownloadManager.COLUMN_REASON)
                        .takeIf { it >= 0 }?.let { cursor.getInt(it) } ?: 0
                    downloaded = col(
                        android.app.DownloadManager
                            .COLUMN_BYTES_DOWNLOADED_SO_FAR,
                    ).takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: 0L
                    val totalCol = col(
                        android.app.DownloadManager.COLUMN_TOTAL_SIZE_BYTES,
                    )
                    if (totalCol >= 0 && cursor.getLong(totalCol) > 0) {
                        total = cursor.getLong(totalCol)
                    }
                    val uriCol = col(
                        android.app.DownloadManager.COLUMN_LOCAL_URI,
                    )
                    if (uriCol >= 0) {
                        localUri = cursor.getString(uriCol) ?: ""
                    }
                    val typeCol = col(
                        android.app.DownloadManager.COLUMN_MEDIA_TYPE,
                    )
                    if (typeCol >= 0) {
                        cursor.getString(typeCol)
                            ?.takeIf { it.isNotBlank() }?.let { mime = it }
                    }
                }
            }
            val nowMs = System.currentTimeMillis()
            val waitingForNetwork =
                status == android.app.DownloadManager.STATUS_PAUSED &&
                    reason in setOf(
                        android.app.DownloadManager.PAUSED_WAITING_FOR_NETWORK,
                        android.app.DownloadManager.PAUSED_QUEUED_FOR_WIFI,
                    )
            val firstByteTimedOut = firstByteTimeoutEnabled &&
                !waitingForNetwork &&
                status != android.app.DownloadManager.STATUS_SUCCESSFUL &&
                status != android.app.DownloadManager.STATUS_FAILED &&
                PageDownload.standardFirstByteTimedOut(
                    startedMs, nowMs, downloaded,
                )
            if ((status != lastStatus || reason != lastReason) &&
                !firstByteTimedOut &&
                status != android.app.DownloadManager.STATUS_SUCCESSFUL &&
                status != android.app.DownloadManager.STATUS_FAILED
            ) {
                lastStatus = status
                lastReason = reason
                auditLog.log(
                    sessionId, "download_system_status",
                    mapOf(
                        "status" to status.toString(),
                        "reason" to reason.toString(),
                        "bytes" to downloaded.toString(),
                        "elapsedMs" to (nowMs - startedMs).toString(),
                        "outcome" to "status",
                    ),
                )
            }
            if (firstByteTimedOut) {
                auditLog.log(
                    sessionId, "download_system_status",
                    mapOf(
                        "status" to status.toString(),
                        "reason" to reason.toString(),
                        "bytes" to downloaded.toString(),
                        "elapsedMs" to (nowMs - startedMs).toString(),
                        "outcome" to "first_byte_timeout",
                    ),
                )
                runCatching { manager.remove(systemId) }
                throw IllegalStateException(
                    "The system download did not send the first byte " +
                        "in time (status $status, reason $reason).",
                )
            }
            when (status) {
                android.app.DownloadManager.STATUS_SUCCESSFUL -> {
                    auditLog.log(
                        sessionId, "download_system_status",
                        mapOf(
                            "status" to status.toString(),
                            "reason" to reason.toString(),
                            "bytes" to downloaded.toString(),
                            "elapsedMs" to
                                (System.currentTimeMillis() - startedMs)
                                    .toString(),
                            "outcome" to "successful",
                        ),
                    )
                    onHeaders(fileName, mime, total)
                    onProgress(downloaded, total)
                    val done = DownloadTarget(
                        displayName = fileName,
                        location = localUri,
                        output = java.io.ByteArrayOutputStream(),
                        onFinish = {},
                        onAbort = {},
                    )
                    onTarget(done)
                    return done to downloaded
                }
                android.app.DownloadManager.STATUS_FAILED -> {
                    auditLog.log(
                        sessionId, "download_system_status",
                        mapOf(
                            "status" to status.toString(),
                            "reason" to reason.toString(),
                            "bytes" to downloaded.toString(),
                            "elapsedMs" to
                                (System.currentTimeMillis() - startedMs)
                                    .toString(),
                            "outcome" to "failed",
                        ),
                    )
                    onProgress(downloaded, total)
                    throw IllegalStateException(
                        if (reason in 400..599) {
                            "The site answered HTTP $reason for the download."
                        } else {
                            "The system download failed (reason $reason). " +
                                "Check the connection and try again."
                        },
                    )
                }
                android.app.DownloadManager.STATUS_PAUSED ->
                    onPhase("Waiting for site")
                android.app.DownloadManager.STATUS_RUNNING -> {
                    onPhase("Downloading")
                    onProgress(downloaded, total)
                }
                else -> onPhase("Connecting")
            }
            delay(400)
        }
    } catch (e: CancellationException) {
        runCatching { manager.remove(systemId) }
        throw e
    }
}

internal suspend fun BrowserSession.downloadInPage(
    driver: BrowserDriver,
    event: DriverEvent.Download,
    entry: DownloadEntry,
    ctx: Context,
    folder: DownloadFolder,
    deadlineMs: Long,
    maxPageBytes: Long? = null,
    isCancelled: () -> Boolean,
    onProgress: (written: Long, total: Long) -> Unit,
    onPhase: (String) -> Unit,
    onHeaders: (String, String, Long) -> Unit,
    onTarget: (DownloadTarget) -> Unit,
): Pair<DownloadTarget, Long> {
    if (driver.pageDownloadBridgeSupported) {
        return downloadInPagePush(
            driver, event, entry, ctx, folder, deadlineMs,
            maxPageBytes, isCancelled, onProgress, onPhase,
            onHeaders, onTarget,
        )
    }
    val key = "__tovDownload_" + entry.id
    var target: DownloadTarget? = null
    var written = 0L
    var total = event.contentLength
    var mime = event.mimeType
    try {
        onPhase("Connecting")
        driver.evaluateJs(PageDownload.startJs(key, event.url), 10_000)
        onPhase("Waiting for site")
        val startedMs = System.currentTimeMillis()
        var lastChunkMs = startedMs
        var headersSeen = false
        while (true) {
            if (isCancelled()) {
                runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                throw CancellationException("Download cancelled.")
            }
            val now = System.currentTimeMillis()
            if (now > deadlineMs) {
                runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                throw IllegalStateException(
                    "The download took too long and was stopped. " +
                        "Check the connection and try again.",
                )
            }
            if (!headersSeen && now - startedMs > PageDownload.FIRST_RESPONSE_MS) {
                runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                throw PageDownloadUnavailable(
                    "The page did not answer the download in time.",
                )
            }
            if (headersSeen && written == 0L && maxPageBytes != null &&
                now - lastChunkMs > PageDownload.FIRST_RESPONSE_MS
            ) {
                runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                throw PageDownloadUnavailable(
                    "The page did not answer the download in time.",
                )
            }
            if (headersSeen && now - lastChunkMs > PageDownload.INACTIVITY_MS) {
                runCatching { driver.evaluateJs(PageDownload.cancelJs(key), 5_000) }
                throw IllegalStateException(
                    "The site stopped sending the file " +
                        "($written bytes received). Try the download again.",
                )
            }
            delay(30)
            val raw = unquoteJsResult(
                runCatching { driver.evaluateJs(PageDownload.pollJs(key), 10_000) }
                    .getOrElse { e ->
                        if (written == 0L && target == null) {
                            throw PageDownloadUnavailable(
                                e.message ?: "The page could not fetch the file.",
                            )
                        }
                        throw e
                    },
            )
            val meta = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(raw)
                    as? kotlinx.serialization.json.JsonObject
            }.getOrNull() ?: continue
            fun text(field: String): String =
                (meta[field] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            fun bool(field: String): Boolean =
                (meta[field] as? kotlinx.serialization.json.JsonPrimitive)
                    ?.content?.toBooleanStrictOrNull() ?: false
            when (text("state")) {
                "missing" -> if (written == 0L && target == null) {
                    throw PageDownloadUnavailable("The page is no longer open.")
                } else {
                    throw IllegalStateException(
                        "The page closed while the file was downloading " +
                            "($written bytes received). Try the download again.",
                    )
                }
                "error" -> {
                    val cause = text("error").ifBlank { "the page could not fetch the file" }
                    if (written == 0L && target == null) {
                        throw PageDownloadUnavailable(cause)
                    }
                    throw IllegalStateException(
                        "The download failed after $written bytes: $cause",
                    )
                }
                "downloading" -> if (!headersSeen) {
                    headersSeen = true
                    lastChunkMs = System.currentTimeMillis()
                    val headerTotal = text("total").toLongOrNull() ?: -1L
                    if (maxPageBytes != null && headerTotal > maxPageBytes) {
                        runCatching {
                            driver.evaluateJs(PageDownload.cancelJs(key), 5_000)
                        }
                        throw PageDownloadUnavailable(
                            "The file is too large for the page route.",
                        )
                    }
                    if (headerTotal > 0) total = headerTotal
                    val headerType = text("type")
                    if (headerType.isNotBlank()) mime = headerType
                    val fromHeader = DownloadNames.fromContentDisposition(
                        text("disposition"),
                    )
                    val fileName = DownloadNames.safeFileName(
                        fromHeader ?: entry.fileName, mime,
                    )
                    onHeaders(fileName, mime, total)
                    target = DownloadWriter.create(ctx, folder, fileName, mime)
                        .also(onTarget)
                    onPhase("Downloading")
                }
            }
            val chunk = text("chunk")
            if (chunk.isNotEmpty()) {
                val bytes = runCatching {
                    java.util.Base64.getDecoder().decode(chunk)
                }.getOrNull() ?: throw IllegalStateException(
                    "A part of the file arrived unreadable at byte $written. " +
                        "Try the download again.",
                )
                val out = target?.output ?: throw PageDownloadUnavailable(
                    "The page sent the file before its headers were read.",
                )
                try {
                    out.write(bytes)
                } catch (e: java.io.IOException) {
                    throw IllegalStateException(
                        "Could not write the file to \"${folder.relativePath}\": " +
                            (e.message ?: "storage error"),
                    )
                }
                written += bytes.size
                lastChunkMs = System.currentTimeMillis()
                onProgress(written, total)
            }
            if (bool("done") && chunk.isEmpty()) {
                val doneTarget = target ?: throw PageDownloadUnavailable(
                    "The page finished without sending the file.",
                )
                if (total > 0 && written < total) {
                    throw IllegalStateException(
                        "The file arrived incomplete ($written of $total bytes). " +
                            "Try the download again.",
                    )
                }
                runCatching { doneTarget.output.close() }
                return doneTarget to written
            }
        }
    } catch (e: Exception) {
        if (e !is PageDownloadUnavailable) {
            target?.let { runCatching { it.output.close() }; it.abort() }
        }
        throw e
    } finally {
        runCatching { driver.evaluateJs(PageDownload.cleanupJs(key), 5_000) }
    }
}

internal fun BrowserSession.downloadHttp(
    event: DriverEvent.Download,
    entry: DownloadEntry,
    ctx: Context,
    folder: DownloadFolder,
    pageUrl: String,
    cookieProvider: (String) -> String?,
    storeCookies: (String, List<String>) -> Unit,
    isCancelled: () -> Boolean = { false },
    firstByteDeadlineMs: Long? = null,
    onProgress: (written: Long, total: Long) -> Unit = { _, _ -> },
    deadlineMs: Long = System.currentTimeMillis() + PageDownload.DEADLINE_MS,
    onPhase: (String) -> Unit = {},
    onHeaders: (String, String, Long) -> Unit,
): Pair<DownloadTarget, Long> {
    var target: DownloadTarget? = null
    var written = 0L
    var total = -1L
    var mime = event.mimeType
    var fileName = entry.fileName
    var validator: String? = null
    var lastFailure: String? = null
    var restarts = 0

    fun discardPartial() {
        target?.let { runCatching { it.output.close() }; it.abort() }
        target = null
        written = 0L
    }

    fun sleepCancellable(ms: Long) {
        var remaining = ms
        while (remaining > 0) {
            if (isCancelled()) throw CancellationException("Download cancelled.")
            val chunk = minOf(remaining, 250L)
            try {
                Thread.sleep(chunk)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                if (isCancelled()) throw CancellationException("Download cancelled.")
                throw e
            }
            remaining -= chunk
        }
    }

    try {
        var attempt = 0
        while (attempt < DownloadRetry.MAX_ATTEMPTS) {
            if (isCancelled()) throw CancellationException("Download cancelled.")
            if (System.currentTimeMillis() > deadlineMs) {
                throw IllegalStateException(
                    "The download took too long and was stopped. " +
                        "Check the connection and try again.",
                )
            }
            attempt++
            onPhase(
                if (attempt == 1) "Connecting"
                else "Retrying $attempt of ${DownloadRetry.MAX_ATTEMPTS}",
            )
            val lastAttempt = attempt == DownloadRetry.MAX_ATTEMPTS
            val attemptStartedNs = System.nanoTime()
            val attemptHosts = mutableListOf<String>()
            var attemptStatus: Int? = null
            var attemptProtocol: String? = null
            var attemptLogged = false
            val firstByteSeen =
                java.util.concurrent.atomic.AtomicBoolean(written > 0L)
            val firstByteTimedOut =
                java.util.concurrent.atomic.AtomicBoolean(false)
            fun logAttempt(outcome: String, errorType: String? = null) {
                if (attemptLogged) return
                attemptLogged = true
                auditLog.log(
                    sessionId, "download_http_attempt",
                    DownloadHttpPolicy.diagnosticDetail(
                        attempt = attempt,
                        hosts = attemptHosts.ifEmpty {
                            listOf(
                                runCatching { URI(event.url).host }
                                    .getOrNull() ?: "",
                            )
                        },
                        status = attemptStatus,
                        protocol = attemptProtocol,
                        elapsedMs =
                            (System.nanoTime() - attemptStartedNs) / 1_000_000L,
                        bytesWritten = written,
                        outcome = outcome,
                        errorType = errorType,
                    ),
                )
            }
            try {
                if (firstByteDeadlineMs != null && written == 0L &&
                    System.currentTimeMillis() >= firstByteDeadlineMs
                ) {
                    logAttempt("first_byte_timeout")
                    throw IllegalStateException(
                        "The site did not send the first byte in time.",
                    )
                }
                val builder = Request.Builder().url(event.url)
                if (event.userAgent.isNotBlank()) {
                    builder.header("User-Agent", event.userAgent)
                }
                builder.header("Accept", DownloadHttpPolicy.acceptHeader(event.mimeType))
                builder.header(
                    "Accept-Language",
                    DownloadHttpPolicy.acceptLanguageHeader(
                        java.util.Locale.getDefault().toLanguageTag(),
                    ),
                )
                builder.header("Accept-Encoding", "identity")
                if (written > 0) {
                    builder.header("Range", "bytes=$written-")
                    validator?.let { builder.header("If-Range", it) }
                }
                val baseClient =
                    if (lastAttempt) downloadHttp1Client else downloadHttpClient
                val remainingMs = (deadlineMs - System.currentTimeMillis())
                    .coerceAtLeast(1L)
                val client = baseClient.newBuilder()
                    .callTimeout(remainingMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                    .addNetworkInterceptor(
                        DownloadHopHeadersInterceptor(
                            pageUrl = pageUrl,
                            cookieProvider = cookieProvider,
                            storeCookies = storeCookies,
                            onHost = { host -> attemptHosts += host },
                        ),
                    )
                    .build()
                val call = client.newCall(builder.build())
                downloadCalls[entry.id] = call
                if (firstByteDeadlineMs != null && written == 0L) {
                    Thread {
                        try {
                            Thread.sleep(
                                (firstByteDeadlineMs -
                                    System.currentTimeMillis())
                                    .coerceAtLeast(0L),
                            )
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return@Thread
                        }
                        if (!firstByteSeen.get() && !isCancelled()) {
                            firstByteTimedOut.set(true)
                            call.cancel()
                        }
                    }.apply {
                        isDaemon = true
                        name = "tov-download-first-byte"
                        start()
                    }
                }
                onPhase("Waiting for site")
                try {
                call.execute().use { response ->
                    attemptStatus = response.code
                    attemptProtocol = response.protocol.toString()
                    if (DownloadRetry.isTransientHttp(response.code)) {
                        throw TransientDownloadHttpException(
                            response.code,
                            DownloadRetry.retryAfterMs(
                                response.header("Retry-After"),
                                System.currentTimeMillis(),
                            ),
                        )
                    }
                    if (!response.isSuccessful && response.code != 416) {
                        throw IllegalStateException(
                            "The site answered HTTP ${response.code} " +
                                "for the download.",
                        )
                    }
                    val range = DownloadRetry.parseContentRange(
                        response.header("Content-Range"),
                    )
                    when (DownloadRetry.resumeAction(
                        response.code, written, range, total,
                    )) {
                        DownloadRetry.ResumeAction.COMPLETE -> {
                            val done = target
                                ?: throw IllegalStateException(
                                    "The download could not be completed.",
                                )
                            runCatching { done.output.close() }
                            logAttempt("complete")
                            return done to written
                        }
                        DownloadRetry.ResumeAction.RESTART_NEW_REQUEST -> {
                            if (++restarts > DownloadRetry.MAX_ATTEMPTS) {
                                throw IllegalStateException(
                                    "The site would not resume or " +
                                        "restart the download cleanly.",
                                )
                            }
                            discardPartial()
                            logAttempt("restart")
                            attempt--
                            return@use
                        }
                        DownloadRetry.ResumeAction.RESTART_WITH_BODY ->
                            if (written > 0) discardPartial()
                        DownloadRetry.ResumeAction.APPEND -> Unit
                    }
                    val body = response.body ?: throw IllegalStateException(
                        "The site sent an empty download response.",
                    )
                    mime = body.contentType()?.toString() ?: event.mimeType
                    val fromHeader = DownloadNames.fromContentDisposition(
                        response.header("Content-Disposition") ?: "",
                    )
                    fileName = DownloadNames.safeFileName(
                        fromHeader ?: entry.fileName, mime,
                    )
                    total = when {
                        range != null && range.total > 0 -> range.total
                        body.contentLength() > 0 ->
                            written + body.contentLength()
                        else -> total
                    }
                    validator = response.header("ETag")
                        ?: response.header("Last-Modified") ?: validator
                    onHeaders(fileName, mime, total)
                    onPhase("Downloading")
                    val out = (target ?: DownloadWriter.create(
                        ctx, folder, fileName, mime,
                    ).also { target = it }).output
                    var lastReport = written
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) {
                                throw CancellationException(
                                    "Download cancelled.",
                                )
                            }
                            val read = input.read(buffer)
                            if (read < 0) {
                                firstByteSeen.set(true)
                                break
                            }
                            if (read > 0) firstByteSeen.set(true)
                            try {
                                out.write(buffer, 0, read)
                            } catch (e: java.io.IOException) {
                                throw IllegalStateException(
                                    "Could not write the file to " +
                                        "\"${folder.relativePath}\": " +
                                        (e.message ?: "storage error"),
                                )
                            }
                            written += read
                            onProgress(written, total)
                            if (written - lastReport >= 256 * 1024) {
                                lastReport = written
                                target?.let { t ->
                                    upsertDownloadRecord(
                                        entry.copy(
                                            fileName = t.displayName,
                                            path = t.location,
                                            totalBytes = total,
                                            downloadedBytes = written,
                                            mimeType = mime,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                } finally {
                    downloadCalls.remove(entry.id, call)
                }
                if (target == null) continue
                if (total > 0 && written < total) {
                    throw java.io.EOFException(
                        "unexpected end of file: $written of $total bytes",
                    )
                }
                val done = target!!
                runCatching { done.output.close() }
                logAttempt("ok")
                return done to written
            } catch (e: CancellationException) {
                logAttempt("cancelled", e.javaClass.simpleName)
                throw e
            } catch (e: IllegalStateException) {
                logAttempt("failed", e.javaClass.simpleName)
                throw e
            } catch (e: java.io.IOException) {
                if (firstByteTimedOut.get() && written == 0L) {
                    logAttempt("first_byte_timeout", e.javaClass.simpleName)
                    throw IllegalStateException(
                        "The site did not send the first byte in time.",
                    )
                }
                if (isCancelled()) {
                    logAttempt("cancelled", e.javaClass.simpleName)
                    throw CancellationException("Download cancelled.")
                }
                val retryable = e is TransientDownloadHttpException ||
                    DownloadRetry.isTransientError(e)
                if (!retryable) {
                    logAttempt("failed", e.javaClass.simpleName)
                    throw e
                }
                lastFailure = DownloadRetry.plainCause(e)
                if (lastAttempt) {
                    logAttempt("failed", e.javaClass.simpleName)
                    break
                }
                logAttempt("retry", e.javaClass.simpleName)
                onPhase(
                    "Retrying ${attempt + 1} of ${DownloadRetry.MAX_ATTEMPTS}",
                )
                sleepCancellable(
                    minOf(
                        DownloadRetry.waitMs(
                            attempt,
                            (e as? TransientDownloadHttpException)?.retryAfterMs,
                        ),
                        (deadlineMs - System.currentTimeMillis())
                            .coerceAtLeast(0L),
                    ),
                )
            }
        }
        throw IllegalStateException(
            "The download kept failing after " +
                "${DownloadRetry.MAX_ATTEMPTS} attempts" +
                (lastFailure?.let { ": $it" } ?: "") +
                ". Check the connection and try again.",
        )
    } catch (e: Exception) {
        discardPartial()
        throw e
    }
}

suspend fun BrowserSession.readDownload(id: String): String {
    auditLog.log(sessionId, "read_download", mapOf("download" to id))
    val entry = store?.downloads()?.firstOrNull { it.id == id }
        ?: return "ok=false effect=refused error=\"No download with id $id. " +
            "Downloads report their id when they finish.\""
    if (entry.owner != DownloadOwner.AGENT) {
        return "ok=false effect=refused error=\"Download $id is the user's own " +
            "download, not an agent download, so its content is not readable here.\""
    }
    return when (entry.status) {
        DownloadStatus.RUNNING ->
            "Download ${entry.id} (\"${entry.fileName}\") is still running: " +
                "${entry.downloadedBytes} bytes so far. Wait, then read it again."
        DownloadStatus.FAILED ->
            "Download ${entry.id} (\"${entry.fileName}\") failed: ${entry.error}"
        DownloadStatus.CANCELLED ->
            "Download ${entry.id} (\"${entry.fileName}\") was cancelled by " +
                "the user, so there is no file. Do not restart it; ask " +
                "the user, or continue without it."
        DownloadStatus.DONE -> {
            val ctx = appContext
                ?: return "Downloads are not available in this session."
            if (!DownloadNames.isTextLike(entry.mimeType, entry.fileName)) {
                return "Downloaded file \"${entry.fileName}\" (${entry.downloadedBytes} bytes, " +
                    "${entry.mimeType.ifBlank { "unknown type" }}) is saved at ${entry.path}. " +
                    "It is not a text file, so its content is not shown here."
            }
            val cap = 2_000_000
            var readBytes = 0
            val text = try {
                val stream = if (entry.path.startsWith("content://")) {
                    ctx.contentResolver.openInputStream(Uri.parse(entry.path))
                } else {
                    java.io.File(entry.path).takeIf { it.exists() }?.inputStream()
                } ?: return "The downloaded file \"${entry.fileName}\" could not be opened " +
                    "at ${entry.path}; it may have been moved or deleted."
                stream.use { input ->
                    val buffer = ByteArray(cap + 1)
                    var filled = 0
                    while (filled < buffer.size) {
                        val read = input.read(buffer, filled, buffer.size - filled)
                        if (read < 0) break
                        filled += read
                    }
                    readBytes = filled
                    String(buffer, 0, filled, Charsets.UTF_8)
                }
            } catch (e: Exception) {
                return "Could not read \"${entry.fileName}\": " +
                    (e.message ?: e.javaClass.simpleName)
            }
            if (readBytes > cap) {
                text.take(cap) +
                    "\n[The downloaded file is larger than the app holds " +
                    "(${entry.downloadedBytes} bytes); only the first $cap " +
                    "bytes were read and the rest was not held. " +
                    "The full file is at ${entry.path}.]"
            } else {
                text
            }
        }
    }
}
