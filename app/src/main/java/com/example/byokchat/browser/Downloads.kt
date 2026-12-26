package com.example.byokchat.browser

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URI
import java.net.URLDecoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response

enum class DownloadOwner { USER, AGENT }
enum class DownloadFolderKind { DEVICE_DOWNLOADS, CHOSEN_FOLDER }

data class DownloadFolder(
    val kind: DownloadFolderKind,
    val treeUri: String = "",
    val label: String = "Downloads",
) {
    val relativePath: String
        get() = when (kind) {
            DownloadFolderKind.DEVICE_DOWNLOADS -> "Download"
            DownloadFolderKind.CHOSEN_FOLDER -> {
                val path = DownloadFolders.treeDocumentId(treeUri)
                    .substringAfter(':', "").trim('/')
                when {
                    path.isNotBlank() -> path
                    label.isNotBlank() -> label
                    else -> "Chosen folder"
                }
            }
        }
}

sealed interface DownloadFolderPick {
    data class Accepted(val folder: DownloadFolder) : DownloadFolderPick
    data class Rejected(val message: String) : DownloadFolderPick
}

object DownloadFolders {

    fun treeDocumentId(treeUri: String): String {
        val decoded = runCatching {
            URLDecoder.decode(treeUri, "UTF-8")
        }.getOrDefault(treeUri)
        return decoded.substringAfter("/tree/", "")
            .substringBefore("/document/")
    }

    fun isDeviceDownloadsDocumentId(documentId: String): Boolean =
        documentId.trimEnd('/').equals("primary:Download", ignoreCase = true)

    fun normalized(folder: DownloadFolder): DownloadFolder =
        if (folder.kind == DownloadFolderKind.CHOSEN_FOLDER &&
            isDeviceDownloadsDocumentId(treeDocumentId(folder.treeUri))
        ) {
            DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS)
        } else {
            folder
        }

    fun acceptTreeUri(context: Context, uri: Uri): DownloadFolderPick {
        val documentId = runCatching {
            DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull().orEmpty()
        if (isDeviceDownloadsDocumentId(documentId)) {
            return DownloadFolderPick.Accepted(
                DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS),
            )
        }
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            return DownloadFolderPick.Rejected(
                "Tov could not keep permission for that folder. " +
                    "Pick another folder.",
            )
        }
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isWritePermission
            }
        }.getOrDefault(false)
        val tree = runCatching {
            DocumentFile.fromTreeUri(context, uri)
        }.getOrNull()
        if (!persisted || tree == null || !tree.exists() ||
            !tree.isDirectory || !tree.canWrite()
        ) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(uri, flags)
            }
            return DownloadFolderPick.Rejected(
                "Tov cannot write to that folder. Pick another folder.",
            )
        }
        val label = tree.name?.takeIf { it.isNotBlank() } ?: "Chosen folder"
        return DownloadFolderPick.Accepted(
            normalized(
                DownloadFolder(
                    DownloadFolderKind.CHOSEN_FOLDER, uri.toString(), label,
                ),
            ),
        )
    }
}

object DownloadOwnership {

    fun owner(
        tabMode: TabMode,
        tabId: String,
        agentTabId: String?,
        ownership: BrowserOwnership,
        userGesture: Boolean,
    ): DownloadOwner =
        if (!userGesture &&
            tabMode == TabMode.AI_COLLAB &&
            tabId == agentTabId &&
            (ownership == BrowserOwnership.AgentDriving ||
                ownership == BrowserOwnership.CheckingChanges)
        ) {
            DownloadOwner.AGENT
        } else {
            DownloadOwner.USER
        }
}

object DownloadNames {

    private val COMMON_EXTENSIONS = mapOf(
        "image/svg+xml" to "svg", "image/png" to "png",
        "image/jpeg" to "jpg", "image/gif" to "gif",
        "image/webp" to "webp", "application/pdf" to "pdf",
        "text/plain" to "txt", "text/html" to "html",
        "text/csv" to "csv", "application/json" to "json",
        "application/zip" to "zip", "audio/mpeg" to "mp3",
        "video/mp4" to "mp4",
    )

    fun safeFileName(raw: String, mimeType: String): String {
        var name = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        name = name.replace(Regex("[\\u0000-\\u001f<>:\"|?*]"), "_")
        name = name.trim().trimStart('.').trim()
        if (name.isBlank()) name = "download"
        if (!name.contains('.')) {
            val mime = mimeType.substringBefore(';').trim().lowercase()
            val ext = runCatching {
                MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            }.getOrNull() ?: COMMON_EXTENSIONS[mime]
            if (!ext.isNullOrBlank()) name = "$name.$ext"
        }
        if (name.length > 180) {
            val dot = name.lastIndexOf('.')
            name = if (dot > 0) {
                name.substring(0, 180 - (name.length - dot)) + name.substring(dot)
            } else {
                name.substring(0, 180)
            }
        }
        return name
    }

    fun uniqueName(name: String, existing: Set<String>): String {
        if (name !in existing) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$base ($i)$ext"
            if (candidate !in existing) return candidate
            i++
        }
    }

    fun fromContentDisposition(header: String): String? {
        if (header.isBlank()) return null
        val star = Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()?.trim('"')
        if (!star.isNullOrBlank()) {
            return runCatching { URLDecoder.decode(star, "UTF-8") }.getOrDefault(star)
        }
        return Regex("""filename\s*=\s*"?([^";]+)"?""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun decodeDataUrl(url: String): Pair<ByteArray, String>? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val meta = url.substring(5, comma)
        val data = url.substring(comma + 1)
        val mime = meta.substringBefore(';').ifBlank { "text/plain" }
        val bytes = if (meta.contains(";base64", ignoreCase = true)) {
            runCatching { Base64.getMimeDecoder().decode(data) }.getOrNull() ?: return null
        } else {
            runCatching { URLDecoder.decode(data, "UTF-8") }.getOrNull()
                ?.toByteArray(Charsets.UTF_8) ?: return null
        }
        return bytes to mime
    }

    fun isTextLike(mimeType: String, fileName: String): Boolean {
        val mime = mimeType.substringBefore(';').trim().lowercase()
        if (mime.startsWith("text/")) return true
        if (mime in setOf(
            "application/json", "application/xml", "application/javascript",
            "image/svg+xml", "application/x-yaml", "application/yaml",
        )) return true
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in setOf(
            "txt", "md", "csv", "json", "xml", "svg", "html", "htm",
            "log", "yaml", "yml", "tsv", "kt", "java", "py", "js", "css",
        )
    }
}

object DownloadRetry {

    const val MAX_ATTEMPTS = 4

    fun backoffMs(retry: Int): Long =
        (1000L shl (retry - 1).coerceIn(0, 3)).coerceAtMost(8000L)

    const val MAX_RETRY_AFTER_MS = 60_000L

    fun retryAfterMs(header: String?, nowMs: Long): Long? {
        val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        value.toLongOrNull()?.let { seconds ->
            if (seconds < 0) return null
            return (seconds * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS)
        }
        val atMs = runCatching {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return (atMs - nowMs).coerceIn(0L, MAX_RETRY_AFTER_MS)
    }

    fun waitMs(retry: Int, retryAfterMs: Long?): Long =
        maxOf(backoffMs(retry), (retryAfterMs ?: 0L).coerceAtMost(MAX_RETRY_AFTER_MS))

    fun isTransientHttp(code: Int): Boolean =
        code in setOf(408, 425, 429, 500, 502, 503, 504)

    fun isTransientError(error: Throwable): Boolean {
        var e: Throwable? = error
        while (e != null) {
            val name = e.javaClass.simpleName
            val message = (e.message ?: "").lowercase()
            if (name in setOf(
                    "StreamResetException", "SocketTimeoutException",
                    "ConnectException", "UnknownHostException",
                    "SocketException", "SSLException",
                    "InterruptedIOException", "EOFException",
                    "ProtocolException",
                )
            ) return true
            if (message.contains("stream was reset") ||
                message.contains("connection reset") ||
                message.contains("broken pipe") ||
                message.contains("unexpected end") ||
                message.contains("timed out") ||
                message.contains("timeout")
            ) return true
            e = e.cause
        }
        return false
    }

    fun plainCause(error: Throwable): String {
        val message = (error.message ?: "").lowercase()
        val name = error.javaClass.simpleName
        return when {
            message.contains("stream was reset") ||
                name == "StreamResetException" ->
                "the connection was reset by the site or network"
            message.contains("connection reset") ||
                message.contains("broken pipe") ->
                "the connection dropped mid-download"
            message.contains("timed out") || message.contains("timeout") ||
                name == "SocketTimeoutException" ->
                "the site stopped responding"
            name == "UnknownHostException" ->
                "the site could not be reached (name lookup failed)"
            message.contains("unexpected end") || name == "EOFException" ->
                "the file arrived incomplete"
            else -> error.message ?: name
        }
    }

    data class ContentRange(val start: Long, val end: Long, val total: Long)

    fun parseContentRange(header: String?): ContentRange? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
            .find(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = if (match.groupValues[3] == "*") -1L
        else match.groupValues[3].toLongOrNull() ?: return null
        if (end < start) return null
        return ContentRange(start, end, total)
    }

    enum class ResumeAction {
        APPEND,

        RESTART_WITH_BODY,

        RESTART_NEW_REQUEST,

        COMPLETE,
    }

    fun resumeAction(
        code: Int,
        haveBytes: Long,
        contentRange: ContentRange?,
        knownTotal: Long,
    ): ResumeAction = when {
        code == 206 && contentRange != null && contentRange.start == haveBytes ->
            ResumeAction.APPEND
        code == 206 -> ResumeAction.RESTART_NEW_REQUEST
        code == 416 && knownTotal > 0 && haveBytes >= knownTotal ->
            ResumeAction.COMPLETE
        code == 416 -> ResumeAction.RESTART_NEW_REQUEST
        else -> ResumeAction.RESTART_WITH_BODY
    }
}

class TransientDownloadHttpException(
    val code: Int,
    val retryAfterMs: Long?,
) : IOException("The site answered HTTP $code.")

object DownloadHttpPolicy {

    const val CONNECT_TIMEOUT_MS = 15_000L

    const val READ_TIMEOUT_MS = 60_000L

    fun sharedClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun http1Client(shared: OkHttpClient): OkHttpClient =
        shared.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()

    fun acceptHeader(mimeType: String): String {
        val mime = mimeType.substringBefore(';').trim().lowercase()
        val valid = Regex("""[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+""").matches(mime)
        return if (valid && mime != "application/octet-stream") {
            "$mime,*/*;q=0.8"
        } else {
            "*/*"
        }
    }

    fun acceptLanguageHeader(languageTag: String): String {
        val tag = languageTag.trim()
        if (!Regex("""[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*""").matches(tag)) {
            return "en;q=0.8"
        }
        val primary = tag.substringBefore('-').lowercase()
        val parts = mutableListOf(tag)
        if (tag.contains('-')) parts += "$primary;q=0.9"
        if (primary != "en") parts += "en;q=0.8"
        return parts.joinToString(",")
    }

    fun refererFor(pageUrl: String, downloadUrl: String): String? {
        val page = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        val target = runCatching { URI(downloadUrl) }.getOrNull() ?: return null
        val pageScheme = page.scheme?.lowercase() ?: return null
        val targetScheme = target.scheme?.lowercase() ?: return null
        if (pageScheme !in setOf("http", "https")) return null
        if (targetScheme !in setOf("http", "https")) return null
        val pageHost = page.host?.lowercase() ?: return null
        val targetHost = target.host?.lowercase() ?: return null
        if (pageScheme == "https" && targetScheme == "http") return null
        val sameOrigin = pageScheme == targetScheme && pageHost == targetHost &&
            effectivePort(pageScheme, page.port) == effectivePort(targetScheme, target.port)
        if (sameOrigin) {
            return pageUrl.substringBefore('#')
                .replace(Regex("""^(https?://)[^/@]*@""", RegexOption.IGNORE_CASE), "$1")
        }
        val host = if (pageHost.contains(':')) "[$pageHost]" else pageHost
        val port = if (page.port > 0 &&
            page.port != effectivePort(pageScheme, -1)
        ) ":${page.port}" else ""
        return "$pageScheme://$host$port/"
    }

    private fun effectivePort(scheme: String, port: Int): Int =
        if (port > 0) port else if (scheme == "https") 443 else 80

    fun diagnosticDetail(
        attempt: Int,
        hosts: List<String>,
        status: Int?,
        protocol: String?,
        elapsedMs: Long,
        bytesWritten: Long,
        outcome: String,
        errorType: String? = null,
    ): Map<String, String> {
        val cleanHosts = hosts.map { cleanHost(it) }.filter { it.isNotBlank() }
            .fold(mutableListOf<String>()) { acc, host ->
                if (acc.lastOrNull() != host) acc += host
                acc
            }
            .take(10)
        val detail = linkedMapOf(
            "attempt" to attempt.toString(),
            "host" to (cleanHosts.lastOrNull() ?: "unknown"),
            "elapsedMs" to elapsedMs.coerceAtLeast(0L).toString(),
            "bytes" to bytesWritten.coerceAtLeast(0L).toString(),
            "outcome" to outcome,
        )
        if (cleanHosts.size > 1) detail["hosts"] = cleanHosts.joinToString(">")
        if (status != null) detail["status"] = status.toString()
        if (!protocol.isNullOrBlank()) detail["protocol"] = protocol
        if (!errorType.isNullOrBlank()) detail["error"] = errorType
        return detail
    }

    private fun cleanHost(raw: String): String {
        var host = raw.trim().lowercase()
        host = host.substringAfter("://", host)
        host = host.substringAfterLast('@')
        host = host.substringBefore('/').substringBefore('?').substringBefore('#')
        host = if (host.startsWith("[")) {
            host.substringBefore(']').removePrefix("[")
        } else {
            host.substringBefore(':')
        }
        return host.filter { it.isLetterOrDigit() || it in ".-:" }.trim('.')
    }
}

class DownloadHopHeadersInterceptor(
    private val pageUrl: String,
    private val cookieProvider: (String) -> String?,
    private val storeCookies: (String, List<String>) -> Unit = { _, _ -> },
    private val onHost: (String) -> Unit = {},
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = original.url.toString()
        onHost(original.url.host)
        val builder = original.newBuilder()
            .removeHeader("Cookie")
            .removeHeader("Referer")
        val cookies = runCatching { cookieProvider(url) }.getOrNull()
            ?.replace("\r", "")?.replace("\n", "")?.trim()
        if (!cookies.isNullOrBlank()) builder.header("Cookie", cookies)
        DownloadHttpPolicy.refererFor(pageUrl, url)?.let { builder.header("Referer", it) }
        val response = chain.proceed(builder.build())
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isNotEmpty()) {
            runCatching { storeCookies(url, setCookies) }
        }
        return response
    }
}

data class DownloadProgress(
    val id: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long? = null,
    val phase: String = "",
)

class DownloadSpeedTracker {

    private var lastBytes = -1L
    private var lastMs = 0L
    private var smoothedBps = 0.0

    fun sample(id: String, downloadedBytes: Long, totalBytes: Long, nowMs: Long): DownloadProgress {
        if (lastBytes < 0L || downloadedBytes < lastBytes) {
            lastBytes = downloadedBytes
            lastMs = nowMs
            smoothedBps = 0.0
        } else if (nowMs > lastMs) {
            val instantBps =
                (downloadedBytes - lastBytes) * 1000.0 / (nowMs - lastMs)
            smoothedBps = if (smoothedBps <= 0.0) {
                instantBps
            } else {
                smoothedBps * (1.0 - ALPHA) + instantBps * ALPHA
            }
            lastBytes = downloadedBytes
            lastMs = nowMs
        }
        val bps = smoothedBps.toLong()
        val eta = if (totalBytes > downloadedBytes && bps > 0L) {
            (totalBytes - downloadedBytes + bps - 1L) / bps
        } else {
            null
        }
        return DownloadProgress(id, downloadedBytes, totalBytes, bps, eta)
    }

    private companion object {
        const val ALPHA = 0.3
    }
}

object DownloadPresentation {

    fun hostOf(url: String): String =
        runCatching { URI(url).host }.getOrNull()?.lowercase().orEmpty()

    fun isFinished(entry: DownloadEntry): Boolean =
        entry.status != DownloadStatus.RUNNING

    fun canRetry(entry: DownloadEntry): Boolean =
        (entry.status == DownloadStatus.FAILED ||
            entry.status == DownloadStatus.CANCELLED) &&
            (entry.url.startsWith("http://", ignoreCase = true) ||
                entry.url.startsWith("https://", ignoreCase = true))

    fun canOpen(entry: DownloadEntry): Boolean =
        entry.status == DownloadStatus.DONE && entry.path.isNotBlank()

    fun percent(downloadedBytes: Long, totalBytes: Long): Int? {
        if (totalBytes <= 0L) return null
        return ((downloadedBytes.coerceIn(0L, totalBytes) * 100L) / totalBytes).toInt()
    }

    fun sizeText(bytes: Long): String {
        if (bytes < 0L) return ""
        if (bytes < 1024L) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = "B"
        for (next in units) {
            value /= 1024.0
            unit = next
            if (value < 1024.0) break
        }
        var rounded = Math.round(value * 10.0) / 10.0
        if (rounded >= 1024.0 && unit != units.last()) {
            rounded = 1.0
            unit = units[units.indexOf(unit) + 1]
        }
        return if (rounded == Math.floor(rounded)) {
            "${rounded.toLong()} $unit"
        } else {
            "$rounded $unit"
        }
    }

    fun metaText(entry: DownloadEntry): String {
        val parts = mutableListOf<String>()
        hostOf(entry.url).takeIf { it.isNotBlank() }?.let { parts += it }
        val size = sizeText(
            if (entry.status == DownloadStatus.DONE) {
                maxOf(entry.totalBytes, entry.downloadedBytes)
            } else {
                entry.totalBytes
            },
        )
        if (size.isNotBlank()) parts += size
        return parts.joinToString(" · ")
    }

    fun progressText(entry: DownloadEntry, progress: DownloadProgress?): String {
        val downloaded = progress?.downloadedBytes ?: entry.downloadedBytes
        val total = progress?.totalBytes ?: entry.totalBytes
        val parts = mutableListOf<String>()
        progress?.phase?.takeIf { it.isNotBlank() && it != "Downloading" }
            ?.let { parts += it }
        percent(downloaded, total)?.let { parts += "$it%" }
        parts += if (total > 0L) {
            "${sizeText(downloaded)} of ${sizeText(total)}"
        } else {
            "${sizeText(downloaded)} so far"
        }
        if (progress != null && progress.bytesPerSecond > 0L) {
            parts += "${sizeText(progress.bytesPerSecond)}/s"
        }
        progress?.etaSeconds?.let { parts += "${etaText(it)} left" }
        return parts.joinToString(" · ")
    }

    fun etaText(seconds: Long): String = when {
        seconds < 60L -> "${seconds.coerceAtLeast(1L)}s"
        seconds < 3600L -> {
            val minutes = seconds / 60L
            val rest = seconds % 60L
            if (rest == 0L) "${minutes}m" else "${minutes}m ${rest}s"
        }
        else -> {
            val hours = seconds / 3600L
            val minutes = (seconds % 3600L) / 60L
            if (minutes == 0L) "${hours}h" else "${hours}h ${minutes}m"
        }
    }

    fun statusText(entry: DownloadEntry): String = when (entry.status) {
        DownloadStatus.RUNNING -> "Downloading"
        DownloadStatus.DONE -> "Done"
        DownloadStatus.FAILED -> "Failed"
        DownloadStatus.CANCELLED -> "Cancelled"
    }
}

class DownloadTarget(
    val displayName: String,
    val location: String,
    val output: OutputStream,
    private val onFinish: () -> Unit,
    private val onAbort: () -> Unit,
) {
    fun finish() = runCatching { onFinish() }
    fun abort() = runCatching { onAbort() }
}

object DownloadWriter {

    fun existingDeviceDownloadNames(context: Context): Set<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptySet()
        val existing = mutableSetOf<String>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { existing += it }
                }
            }
        }
        return existing
    }

    fun create(
        context: Context,
        folder: DownloadFolder,
        fileName: String,
        mimeType: String,
    ): DownloadTarget {
        val mime = mimeType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        return when (folder.kind) {
            DownloadFolderKind.CHOSEN_FOLDER -> createInTree(context, folder, fileName, mime)
            DownloadFolderKind.DEVICE_DOWNLOADS ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    createInMediaStore(context, fileName, mime)
                } else {
                    createInAppDownloads(context, fileName)
                }
        }
    }

    private fun createInTree(
        context: Context,
        folder: DownloadFolder,
        fileName: String,
        mime: String,
    ): DownloadTarget {
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(folder.treeUri))
            ?: throw IllegalStateException(
                "The chosen download folder is no longer available. " +
                    "Pick a folder again in Browser settings.",
            )
        if (!tree.canWrite()) {
            throw IllegalStateException(
                "Tov no longer has permission to write to \"${folder.relativePath}\". " +
                    "Pick the folder again in Browser settings.",
            )
        }
        val existing = tree.listFiles().mapNotNull { it.name }.toSet()
        val unique = DownloadNames.uniqueName(fileName, existing)
        val doc = tree.createFile(mime, unique)
            ?: throw IllegalStateException("Could not create \"$unique\" in \"${folder.relativePath}\".")
        val out = context.contentResolver.openOutputStream(doc.uri, "w")
            ?: throw IllegalStateException("Could not open \"$unique\" for writing.")
        return DownloadTarget(
            displayName = doc.name ?: unique,
            location = doc.uri.toString(),
            output = out,
            onFinish = {},
            onAbort = { runCatching { doc.delete() } },
        )
    }

    private fun createInMediaStore(
        context: Context,
        fileName: String,
        mime: String,
    ): DownloadTarget {
        val resolver = context.contentResolver
        val existing = mutableSetOf<String>()
        runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { existing += it }
                }
            }
        }
        val unique = DownloadNames.uniqueName(fileName, existing)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, unique)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create \"$unique\" in Downloads.")
        val out = resolver.openOutputStream(uri, "w")
            ?: throw IllegalStateException("Could not open \"$unique\" for writing.")
        return DownloadTarget(
            displayName = unique,
            location = uri.toString(),
            output = out,
            onFinish = {
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                runCatching { resolver.update(uri, done, null, null) }
            },
            onAbort = { runCatching { resolver.delete(uri, null, null) } },
        )
    }

    private fun createInAppDownloads(context: Context, fileName: String): DownloadTarget {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        dir.mkdirs()
        val existing = dir.list()?.toSet() ?: emptySet()
        val unique = DownloadNames.uniqueName(fileName, existing)
        val file = File(dir, unique)
        return DownloadTarget(
            displayName = unique,
            location = file.absolutePath,
            output = file.outputStream(),
            onFinish = {},
            onAbort = { runCatching { file.delete() } },
        )
    }
}
