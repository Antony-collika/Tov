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
import java.io.OutputStream
import java.net.URLDecoder
import java.util.Base64

/**
 * Where downloads go (Duy, 13/12/2026): ONE shared folder for the
 * user's own downloads and the agent's. The app asks on the first
 * download ever — whoever starts it — remembers the choice, and
 * the choice can be changed any time in Browser settings or from
 * the Downloads sheet. Cancelling the first ask remembers nothing.
 */
enum class DownloadFolderKind { DEVICE_DOWNLOADS, CHOSEN_FOLDER }

data class DownloadFolder(
    val kind: DownloadFolderKind,
    /** SAF tree uri for CHOSEN_FOLDER; empty for DEVICE_DOWNLOADS. */
    val treeUri: String = "",
    /** Human label shown in settings, e.g. "Downloads" or the folder name. */
    val label: String = "Downloads",
)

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
