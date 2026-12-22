package com.example.byokchat.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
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

/**
 * Where downloads go (Duy, 20/12/2026): the user's downloads and
 * the agent's downloads have SEPARATE folders. Each is asked on
 * its first download, remembered, and changeable any time in
 * Browser settings. Cancelling an ask remembers nothing. The
 * pre-separation shared choice becomes the user's folder.
 */
enum class DownloadOwner { USER, AGENT }
enum class DownloadFolderKind { DEVICE_DOWNLOADS, CHOSEN_FOLDER }

data class DownloadFolder(
    val kind: DownloadFolderKind,
    /** SAF tree uri for CHOSEN_FOLDER; empty for DEVICE_DOWNLOADS. */
    val treeUri: String = "",
    /** Human label shown in settings, e.g. "Downloads" or the folder name. */
    val label: String = "Downloads",
) {
    /** Actual path the file will land in, for the download sheet. */
    val displayPath: String
        get() = when (kind) {
            DownloadFolderKind.DEVICE_DOWNLOADS -> "/storage/emulated/0/Download"
            DownloadFolderKind.CHOSEN_FOLDER -> {
                val decoded = runCatching {
                    URLDecoder.decode(treeUri, "UTF-8")
                }.getOrDefault(treeUri)
                val docId = decoded.substringAfter("/tree/", "")
                    .substringBefore("/document/")
                when {
                    docId.startsWith("primary:") ->
                        "/storage/emulated/0/" + docId.removePrefix("primary:")
                    docId.contains(":") ->
                        "/storage/" + docId.substringBefore(":") + "/" +
                            docId.substringAfter(":")
                    label.isNotBlank() && label != "Chosen folder" -> label
                    else -> decoded.substringAfterLast('/').ifBlank { label }
                }.trimEnd('/').ifBlank { "/storage/emulated/0" }
            }
        }
}

/** Pure download helpers, unit-tested without Android. */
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

    /**
     * A safe file name: no path separators, no leading dots, no
     * control characters; an extension is added from [mimeType]
     * when the name has none. Never empty.
     */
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
        // Keep the name comfortably inside filesystem limits.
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

    /** [name], or "name (1).ext", "name (2).ext"… — never overwrite silently. */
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

    /** File name from a Content-Disposition header, if it carries one. */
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

    /** Bytes of a data: URL (base64 or percent-encoded), or null when unreadable. */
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

    /** True for content the agent can meaningfully read as text. */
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

/**
 * Pure retry/resume decisions for HTTP downloads, unit-tested
 * without Android or a network. A single dropped stream (the
 * FRED "stream was reset: INTERNAL_ERROR" case) must not fail a
 * download outright: transient failures retry with backoff, a
 * partial file resumes with Range when the server honours it,
 * and anything else restarts cleanly from byte zero.
 */
object DownloadRetry {

    /** Total attempts including the first try. */
    const val MAX_ATTEMPTS = 4

    /** Backoff before retry [attempt] (1-based retry number). */
    fun backoffMs(retry: Int): Long =
        (1000L shl (retry - 1).coerceIn(0, 3)).coerceAtMost(8000L)

    /**
     * Longest `Retry-After` wait honoured in one go. A server asking
     * for longer than this is respected up to the cap rather than
     * parking the download (and its coroutine) for hours; the next
     * attempt still sees a fresh 429/503 if the server insists.
     */
    const val MAX_RETRY_AFTER_MS = 60_000L

    /**
     * Parsed `Retry-After` header (delta-seconds or HTTP-date), in
     * milliseconds from [nowMs], capped at [MAX_RETRY_AFTER_MS];
     * null when the header is absent or unreadable.
     */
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

    /** Wait before the next attempt: our backoff, or `Retry-After` when longer. */
    fun waitMs(retry: Int, retryAfterMs: Long?): Long =
        maxOf(backoffMs(retry), (retryAfterMs ?: 0L).coerceAtMost(MAX_RETRY_AFTER_MS))

    /** HTTP statuses worth retrying; other 4xx are the site's answer. */
    fun isTransientHttp(code: Int): Boolean =
        code in setOf(408, 425, 429, 500, 502, 503, 504)

    /**
     * True when [error] looks like a dropped connection rather
     * than a definitive answer: stream resets, connection resets,
     * timeouts, DNS/connect failures, truncated bodies.
     */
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

    /** Plain-words cause for the final failure message. */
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

    /** Parsed `Content-Range: bytes start-end/total` (total -1 if `*`). */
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
        /** 206 starting exactly where we stopped: append this body. */
        APPEND,

        /** 200 despite a Range request: discard partial, write this body fresh. */
        RESTART_WITH_BODY,

        /** Range answer unusable: discard partial, request again from zero. */
        RESTART_NEW_REQUEST,

        /** 416 and we already hold the whole file. */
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

/** A transient HTTP answer (429/503/…) carrying its `Retry-After`, if any. */
class TransientDownloadHttpException(
    val code: Int,
    val retryAfterMs: Long?,
) : IOException("The site answered HTTP $code.")

/**
 * How an HTTP download request presents itself (FRED audit,
 * 16/12/2026). The WebView already received the file once; Tov
 * re-requests it with OkHttp, so that second request must look and
 * behave like the browser's: patient timeouts for slowly generated
 * files, browser headers, no compression (Range offsets and totals
 * stay exact), cookies scoped to each redirect hop's host, and a
 * Referer trimmed the way browsers trim it. Pure and unit-tested.
 */
object DownloadHttpPolicy {

    /** Orbit uses 15s connect; OkHttp's 10s default cut slow hosts off. */
    const val CONNECT_TIMEOUT_MS = 15_000L

    /**
     * 60s read: a dynamically generated file (the FRED CSV) can sit
     * silent far longer than OkHttp's 10s default before the first
     * byte, and between bytes. This is an inactivity timeout, not a
     * whole-download cap, so large files are unaffected.
     */
    const val READ_TIMEOUT_MS = 60_000L

    /**
     * The one client every download attempt shares, so retries reuse
     * the connection pool, DNS and TLS sessions instead of starting
     * cold each time. Per-download interceptors are added on a
     * derived builder, which keeps the same pool.
     */
    fun sharedClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * HTTP/1.1-only fallback for the last attempt (in case HTTP/2
     * streams keep resetting), derived from [shared] so it reuses
     * the same connection pool.
     */
    fun http1Client(shared: OkHttpClient): OkHttpClient =
        shared.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()

    /** `Accept` for a download of [mimeType]; wildcard when unknown. */
    fun acceptHeader(mimeType: String): String {
        val mime = mimeType.substringBefore(';').trim().lowercase()
        val valid = Regex("""[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+""").matches(mime)
        return if (valid && mime != "application/octet-stream") {
            "$mime,*/*;q=0.8"
        } else {
            "*/*"
        }
    }

    /**
     * `Accept-Language` from the device locale tag (e.g. "vi-VN"),
     * shaped the way a browser sends it. Anything that is not a
     * plain language tag falls back to English only.
     */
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

    /**
     * Referer for downloading [downloadUrl] from the page at
     * [pageUrl], per strict-origin-when-cross-origin: the full page
     * URL same-origin (minus fragment and any userinfo, which
     * browsers never send), origin only cross-origin, and nothing
     * at all on an https→http downgrade or from a non-http page.
     */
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

    /**
     * One diagnostic record for a download attempt: timing, status
     * and host only. Never a path, query, cookie, token or file
     * name — those can carry session secrets, and the audit log is
     * a file the user may share when asking for help.
     */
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

    /** Host only: no scheme, userinfo, port, path or query survives. */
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

/**
 * Per-hop header scoping for downloads. OkHttp follows redirects
 * itself and copies custom headers onto every hop, so a Cookie or
 * Referer set on the first request would leak to whatever host a
 * redirect lands on. As a NETWORK interceptor this runs once per
 * actual request — first hop and every redirect — strips whatever
 * Cookie/Referer rode along, and sets fresh ones for THIS hop's
 * URL: cookies from [cookieProvider] (the WebView cookie store,
 * which already scopes by domain/path/secure), Referer trimmed
 * against the original page. `Set-Cookie` answers are handed to
 * [storeCookies] so a redirect that plants a session cookie is
 * honoured on the next hop, like a browser.
 */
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

/**
 * Live progress of a running download, for the Downloads list.
 * In-memory only: speed and ETA describe this moment, so they are
 * never persisted on the record.
 */
data class DownloadProgress(
    val id: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    /** Smoothed transfer rate; 0 until two samples exist. */
    val bytesPerSecond: Long = 0L,
    /** Seconds remaining at the current rate; null when unknown. */
    val etaSeconds: Long? = null,
    /** Human phase: Connecting / Waiting for site / Retrying 2 of 4 / Downloading. */
    val phase: String = "",
)

/**
 * Turns byte counts into a smoothed speed and ETA. Exponential
 * smoothing keeps the numbers readable instead of jumping with
 * every chunk; a restart (byte count dropping) resets the rate.
 * Pure and unit-tested with explicit timestamps.
 */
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

/**
 * Plain-English text and action rules for one Downloads row,
 * shared by the UI and unit tests. Patterns follow the browsers
 * people already know: Chrome's name / source / size row with
 * inline progress and cancel, Orbit's speed and time-left line.
 * There is deliberately no pause: the engine keeps no partial
 * file a later resume could continue, so the honest actions are
 * Cancel while running and Retry afterwards.
 */
object DownloadPresentation {

    /** Source host for the row, or "" for blob/data/incognito records. */
    fun hostOf(url: String): String =
        runCatching { URI(url).host }.getOrNull()?.lowercase().orEmpty()

    fun isFinished(entry: DownloadEntry): Boolean =
        entry.status != DownloadStatus.RUNNING

    /**
     * Retry re-requests the stored URL, so it exists only for a
     * failed/cancelled http(s) download. Blob and data files came
     * from a page that may be gone, and incognito records keep no
     * URL at all — those must be downloaded again from the page.
     */
    fun canRetry(entry: DownloadEntry): Boolean =
        (entry.status == DownloadStatus.FAILED ||
            entry.status == DownloadStatus.CANCELLED) &&
            (entry.url.startsWith("http://", ignoreCase = true) ||
                entry.url.startsWith("https://", ignoreCase = true))

    fun canOpen(entry: DownloadEntry): Boolean =
        entry.status == DownloadStatus.DONE && entry.path.isNotBlank()

    /** 0–100, or null when the total size is not known yet. */
    fun percent(downloadedBytes: Long, totalBytes: Long): Int? {
        if (totalBytes <= 0L) return null
        return ((downloadedBytes.coerceIn(0L, totalBytes) * 100L) / totalBytes).toInt()
    }

    /** "31 KB", "2.9 MB" — one decimal, dropped when whole. */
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
            // 1023.99 KB reads as 1 MB, not "1024 KB".
            rounded = 1.0
            unit = units[units.indexOf(unit) + 1]
        }
        return if (rounded == Math.floor(rounded)) {
            "${rounded.toLong()} $unit"
        } else {
            "$rounded $unit"
        }
    }

    /** "fred.stlouisfed.org · 31 KB", or just the parts that exist. */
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

    /**
     * The running line: "42% · 1.2 MB of 2.9 MB · 340 KB/s · 5s left".
     * Parts drop out as data is missing; with no total it still
     * says how much has arrived.
     */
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

    /** "5s", "2m 10s", "1h 5m" — coarse on purpose. */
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

    /** Short status word for a finished row; running rows show progress instead. */
    fun statusText(entry: DownloadEntry): String = when (entry.status) {
        DownloadStatus.RUNNING -> "Downloading"
        DownloadStatus.DONE -> "Done"
        DownloadStatus.FAILED -> "Failed"
        DownloadStatus.CANCELLED -> "Cancelled"
    }
}

/** A created download target: write here, then [finish] or [abort]. */
class DownloadTarget(
    val displayName: String,
    /** content:// uri or absolute file path, stored on the entry. */
    val location: String,
    val output: OutputStream,
    private val onFinish: () -> Unit,
    private val onAbort: () -> Unit,
) {
    fun finish() = runCatching { onFinish() }
    fun abort() = runCatching { onAbort() }
}

/**
 * Creates files in the user's chosen download folder. Device
 * Downloads goes through MediaStore on Android 10+ (no permission,
 * visible in every file manager); on Android 8–9 it uses the
 * app-specific external Downloads folder (public Downloads there
 * would need a storage permission the app does not ask for).
 * A chosen folder is a SAF tree the user granted once.
 */
object DownloadWriter {

    /** Names already in public Downloads, for unique naming. */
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
                "Tov no longer has permission to write to \"${folder.label}\". " +
                    "Pick the folder again in Browser settings.",
            )
        }
        val existing = tree.listFiles().mapNotNull { it.name }.toSet()
        val unique = DownloadNames.uniqueName(fileName, existing)
        val doc = tree.createFile(mime, unique)
            ?: throw IllegalStateException("Could not create \"$unique\" in \"${folder.label}\".")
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
        // MediaStore itself de-duplicates display names, but check
        // first so the recorded name is the real one.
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
