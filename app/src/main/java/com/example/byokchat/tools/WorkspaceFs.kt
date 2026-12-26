package com.example.byokchat.tools

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.util.humanSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

class WorkspaceFs(private val ctx: Context, private val settings: SettingsRepository) {
    private val resolver: ContentResolver get() = ctx.contentResolver
    private val _accessible = MutableStateFlow<Boolean?>(null)
    val accessible: StateFlow<Boolean?> = _accessible.asStateFlow()

    data class RootEntry(val uri: Uri, val name: String, val doc: DocumentFile?) {
        fun requireDoc(): DocumentFile = doc
            ?: if (WorkspaceFs.scopedRootName() != null) throw ToolException("Your workspace folder is not available. Ask the user to check it in Settings.")
            else throw ToolException("The playground folder '$name' is not available. Remove it and add it again.")
    }

    data class RootAccess(val uri: String, val name: String, val ok: Boolean)

    sealed interface AddFolderResult {
        data object Added : AddFolderResult
        data class NameConflict(val name: String) : AddFolderResult
        data class Failed(val message: String) : AddFolderResult
    }

    fun roots(): List<RootEntry> = settings.playgroundUris.value.map { raw ->
        val uri = Uri.parse(raw)
        val doc = runCatching { DocumentFile.fromTreeUri(ctx, uri) }.getOrNull()
        val name = doc?.name?.takeIf { it.isNotBlank() }
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').substringAfterLast('/') }
                .getOrNull()?.takeIf { it.isNotBlank() }
            ?: ""
        RootEntry(uri, name, doc)
    }

    fun rootNames(): List<String> = roots().map { it.name }

    fun duplicateRootNames(): List<String> {
        val names = rootNames()
        return names.filter { n -> names.count { it.equals(n, ignoreCase = true) } > 1 }
            .distinctBy { it.lowercase() }
    }

    fun playgroundDisplayPaths(): List<String> = rootNames().map { "./$it" }

    fun accessDetails(): List<RootAccess> = roots().map { root ->
        val granted = resolver.persistedUriPermissions.any {
            it.uri == root.uri && it.isReadPermission && it.isWritePermission
        }
        val ok = granted && root.doc != null &&
            runCatching { root.doc.exists() && root.doc.isDirectory && root.doc.canWrite() }.getOrDefault(false)
        RootAccess(root.uri.toString(), root.name, ok)
    }

    private var lastRefreshAt = -1L

    fun refresh(): Boolean {
        val ok = computeAccess()
        _accessible.value = ok
        lastRefreshAt = SystemClock.elapsedRealtime()
        return ok
    }

    fun refreshIfStale(maxAgeMs: Long = 10_000): Boolean? {
        val last = lastRefreshAt
        if (last >= 0 && SystemClock.elapsedRealtime() - last < maxAgeMs) return _accessible.value
        return refresh()
    }

    private fun computeAccess(): Boolean = accessDetails().any { it.ok }

    fun treeFolderName(uri: Uri): String? =
        runCatching { DocumentFile.fromTreeUri(ctx, uri)?.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').substringAfterLast('/') }
                .getOrNull()?.takeIf { it.isNotBlank() }

    fun fallbackRootName(uriString: String): String =
        runCatching {
            DocumentsContract.getTreeDocumentId(Uri.parse(uriString))
                .substringAfterLast(':').substringAfterLast('/')
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: ""

    fun addFolder(uri: Uri): AddFolderResult {
        val name = treeFolderName(uri)
            ?: return AddFolderResult.Failed("Could not read the folder name.")
        if (playgroundNameConflict(rootNames(), name)) return AddFolderResult.NameConflict(name)
        return runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            settings.setPlaygroundUris(settings.playgroundUris.value + uri.toString())
            refresh()
            AddFolderResult.Added
        }.getOrElse { AddFolderResult.Failed(it.message ?: "Could not keep access to this folder.") }
    }

    fun removeFolder(uriString: String) {
        runCatching {
            resolver.releasePersistableUriPermission(Uri.parse(uriString), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        settings.setPlaygroundUris(settings.playgroundUris.value - uriString)
        refresh()
    }

    fun sessionRootName(): String? =
        runCatching { settings.sessionStorageUri.value?.let { DocumentFile.fromTreeUri(ctx, Uri.parse(it))?.name } }.getOrNull()

    fun displaySessionPath(): String? {
        val raw = settings.sessionStorageUri.value ?: return null
        val uri = Uri.parse(raw)
        val name = sessionRootName()?.takeIf { it.isNotBlank() }
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').substringAfterLast('/') }
                .getOrNull()?.takeIf { it.isNotBlank() }
        return "./" + (name ?: "")
    }

    fun onSessionFolderPicked(uri: Uri) {
        val old = settings.sessionStorageUri.value?.let { Uri.parse(it) }
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (old != null && old != uri) {
            runCatching {
                resolver.releasePersistableUriPermission(old, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
        settings.setSessionStorageUri(uri.toString())
    }

    fun clearSessionStorage() {
        settings.sessionStorageUri.value?.let {
            runCatching {
                resolver.releasePersistableUriPermission(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
        settings.setSessionStorageUri(null)
    }

    fun selfTestFolder(uriString: String): String {
        val root = roots().firstOrNull { it.uri.toString() == uriString } ?: return "Folder not found."
        val doc = root.doc ?: return "Check failed for './${root.name}': the folder is not available."
        val granted = resolver.persistedUriPermissions.any {
            it.uri == root.uri && it.isReadPermission && it.isWritePermission
        }
        if (!granted) return "Check failed for './${root.name}': access was lost."
        return try {
            val name = ".byok_test.txt"
            writeTextUnder(doc, name, "ok-" + System.currentTimeMillis(), createParents = false)
            val back = readTextUnder(doc, name)
            requireFileUnder(doc, name).delete()
            if (back.startsWith("ok-")) "Check passed: the app can read and write in the folder './${root.name}'."
            else "Check failed for './${root.name}': the content read back does not match."
        } catch (e: Exception) {
            "Check failed for './${root.name}': ${e.message}"
        }
    }

    fun segments(path: String): List<String> = parsePlaygroundSegments(path)

    fun effectiveSegments(path: String): List<String> {
        val segs = segments(path)
        val root = scopedRootName() ?: return segs
        if (rootNames().none { it.equals(root, ignoreCase = true) }) {
            throw ToolException("Your workspace folder is no longer available. Ask the user to check it in Settings.")
        }
        return jailSegments(root, segs)
    }

    fun isJailed(): Boolean = scopedRootName() != null

    fun display(path: String): String {
        val segs = segments(path)
        val root = scopedRootName()
        val shown = if (root != null) stripJailPrefix(root, segs) else segs
        return shown.joinToString("/").ifEmpty { "." }
    }

    fun locate(path: String): PlaygroundPath = resolvePlaygroundPath(rootNames(), effectiveSegments(path))

    fun rootForPath(path: String): RootEntry = rootForSegs(effectiveSegments(path))

    private fun rootForSegs(segs: List<String>): RootEntry =
        when (val loc = resolvePlaygroundPath(rootNames(), segs)) {
            is PlaygroundPath.VirtualRoot -> throw ToolException(ModelFacingText.topLevelChangeDenied(rootNames()))
            is PlaygroundPath.PlaygroundFolder -> entryForName(loc.rootName)
            is PlaygroundPath.InsideFolder -> entryForName(loc.rootName)
        }

    private fun entryForName(name: String): RootEntry =
        roots().firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: throw ToolException(ModelFacingText.unknownPlaygroundFolder(name, rootNames()))

    fun checkOp(op: PlaygroundOp, path: String) {
        val loc = resolvePlaygroundPath(rootNames(), effectiveSegments(path))
        if (!isPlaygroundOpAllowed(op, loc)) throw ToolException(deniedMessage(op, loc))
    }

    private fun deniedMessage(op: PlaygroundOp, loc: PlaygroundPath): String = when (loc) {
        is PlaygroundPath.VirtualRoot ->
            if (isJailed()) ModelFacingText.topLevelChangeDeniedWorkspace()
            else ModelFacingText.topLevelChangeDenied(rootNames())
        is PlaygroundPath.PlaygroundFolder ->
            if (op == PlaygroundOp.READ_FILE || op == PlaygroundOp.WRITE_FILE) {
                if (isJailed()) ModelFacingText.writeToWorkspaceFolder()
                else ModelFacingText.writeToPlaygroundFolder(loc.rootName)
            } else {
                if (isJailed()) ModelFacingText.workspaceFolderProtected()
                else ModelFacingText.playgroundFolderProtected(loc.rootName)
            }
        is PlaygroundPath.InsideFolder -> "Operation not allowed."
    }

    private sealed interface ResolvedPath {
        data object VirtualRoot : ResolvedPath
        data class Node(val root: RootEntry, val rest: List<String>) : ResolvedPath
    }

    private fun resolve(path: String): ResolvedPath {
        val segs = effectiveSegments(path)
        return when (val loc = resolvePlaygroundPath(rootNames(), segs)) {
            is PlaygroundPath.VirtualRoot -> ResolvedPath.VirtualRoot
            is PlaygroundPath.PlaygroundFolder -> ResolvedPath.Node(entryForName(loc.rootName), emptyList())
            is PlaygroundPath.InsideFolder -> ResolvedPath.Node(entryForName(loc.rootName), loc.rest)
        }
    }

    fun find(path: String): DocumentFile? {
        return when (val r = resolve(path)) {
            is ResolvedPath.VirtualRoot -> null
            is ResolvedPath.Node -> {
                val doc = r.root.requireDoc()
                if (r.rest.isEmpty()) doc else findUnder(doc, r.rest.joinToString("/"))
            }
        }
    }

    fun findSession(path: String): DocumentFile? {
        val root = sessionRootOrNull() ?: return null
        return findUnder(root, path)
    }

    fun findUnder(root: DocumentFile, path: String): DocumentFile? {
        var cur = root
        for (seg in segments(path)) {
            if (!isDir(cur)) return null
            cur = childByName(cur, seg) ?: return null
        }
        return cur
    }

    fun requireUnder(root: DocumentFile, path: String): DocumentFile =
        findUnder(root, path) ?: throw ToolException("Not found: '${display(path)}'.")

    fun require(path: String): DocumentFile = find(path) ?: throw ToolException("Not found: '${display(path)}'.")

    fun requireDirUnder(root: DocumentFile, path: String): DocumentFile {
        val d = requireUnder(root, path)
        if (!d.isDirectory) throw ToolException("'${display(path)}' is not a folder.")
        return d
    }

    fun requireFileUnder(root: DocumentFile, path: String): DocumentFile {
        val d = requireUnder(root, path)
        if (d.isDirectory) throw ToolException("'${display(path)}' is a folder, not a file.")
        return d
    }

    fun requireFile(path: String): DocumentFile {
        val d = require(path)
        if (d.isDirectory) throw ToolException("'${display(path)}' is a folder, not a file.")
        return d
    }

    sealed interface FsDir {
        data object VirtualRoot : FsDir
        data class Real(val doc: DocumentFile) : FsDir
    }

    fun dirFor(path: String): FsDir {
        return when (val r = resolve(path)) {
            is ResolvedPath.VirtualRoot -> FsDir.VirtualRoot
            is ResolvedPath.Node -> {
                val doc = r.root.requireDoc()
                FsDir.Real(if (r.rest.isEmpty()) doc else requireDirUnder(doc, r.rest.joinToString("/")))
            }
        }
    }

    private class Meta(val name: String, val isDir: Boolean, val size: Long, val modified: Long, val mime: String?)

    private val meta = ConcurrentHashMap<String, Meta>()

    fun clearMeta() = meta.clear()

    fun nameOf(d: DocumentFile): String = meta[d.uri.toString()]?.name ?: d.name.orEmpty()
    fun isDir(d: DocumentFile): Boolean = meta[d.uri.toString()]?.isDir ?: d.isDirectory
    fun sizeOf(d: DocumentFile): Long = meta[d.uri.toString()]?.size ?: d.length()
    fun modifiedOf(d: DocumentFile): Long = meta[d.uri.toString()]?.modified ?: d.lastModified()

    fun children(dir: DocumentFile): List<DocumentFile> {
        return try {
            val treeUri = DocumentsContract.buildTreeDocumentUri(
                dir.uri.authority,
                DocumentsContract.getTreeDocumentId(dir.uri),
            )
            val listing = mutableListOf<Pair<DocumentFile, Meta>>()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(dir.uri))
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            resolver.query(childrenUri, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (c.isNull(3)) 0L else c.getLong(3)
                    val modified = if (c.isNull(4)) 0L else c.getLong(4)
                    val doc = DocumentFile.fromTreeUri(ctx, DocumentsContract.buildDocumentUriUsingTree(treeUri, id)) ?: continue
                    val m = Meta(name, isDir, size, modified, mime)
                    meta[doc.uri.toString()] = m
                    listing += doc to m
                }
            }
            listing.sortedWith(compareBy({ !it.second.isDir }, { it.second.name.lowercase() })).map { it.first }
        } catch (e: Exception) {
            childrenSlow(dir)
        }
    }

    fun children(dir: FsDir): List<DocumentFile> = when (dir) {
        is FsDir.VirtualRoot -> roots().mapNotNull { it.doc }.sortedBy { it.name?.lowercase() ?: "" }
        is FsDir.Real -> children(dir.doc)
    }

    private fun childrenSlow(dir: DocumentFile): List<DocumentFile> =
        dir.listFiles().filter { it.name != null }.sortedWith(compareBy({ !it.isDirectory }, { it.name!!.lowercase() }))

    fun childByName(dir: DocumentFile, name: String): DocumentFile? = children(dir).firstOrNull { nameOf(it) == name }

    fun ensureDir(
        segs: List<String>,
        cache: MutableMap<List<String>, DocumentFile>? = null,
        root: DocumentFile,
    ): DocumentFile {
        var cur = root
        for (i in segs.indices) {
            val key = segs.subList(0, i + 1).toList()
            val cached = cache?.get(key)
            if (cached != null) {
                cur = cached
                continue
            }
            val seg = segs[i]
            val next = childByName(cur, seg)
            cur = when {
                next == null -> cur.createDirectory(seg) ?: throw ToolException("Could not create the folder '$seg'.")
                isDir(next) -> next
                else -> throw ToolException("'$seg' already exists and is a file, so it cannot be used as a folder.")
            }
            cache?.put(key, cur)
        }
        return cur
    }

    fun openIn(doc: DocumentFile): InputStream =
        resolver.openInputStream(doc.uri) ?: throw ToolException("Could not read '${doc.name}'.")

    fun openOut(doc: DocumentFile): OutputStream =
        resolver.openOutputStream(doc.uri, "wt") ?: throw ToolException("Could not write '${doc.name}'.")

    fun openAppend(doc: DocumentFile): OutputStream =
        resolver.openOutputStream(doc.uri, "wa") ?: throw ToolException("Could not write '${doc.name}'.")

    private fun looksBinary(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 8000)
        for (i in 0 until n) if (bytes[i].toInt() == 0) return true
        return false
    }

    fun readDocText(doc: DocumentFile, label: String, maxBytes: Long = 5_000_000): String {
        val len = doc.length()
        if (len > maxBytes) throw ToolException("File '$label' is too large (${humanSize(len)}); the read limit is ${humanSize(maxBytes)}.")
        val bytes = openIn(doc).use { it.readBytes() }
        if (looksBinary(bytes)) throw ToolException("'$label' is not a text file.")
        return String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    fun readText(path: String, maxBytes: Long = 5_000_000): String {
        val r = resolve(path)
        if (r is ResolvedPath.VirtualRoot) throw ToolException("Missing file name.")
        r as ResolvedPath.Node
        if (r.rest.isEmpty()) throw ToolException("'${r.root.name}' is a folder, not a file.")
        return readTextUnder(r.root.requireDoc(), r.rest.joinToString("/"), maxBytes)
    }

    fun readTextUnder(root: DocumentFile, path: String, maxBytes: Long = 5_000_000): String =
        readDocText(requireFileUnder(root, path), display(path), maxBytes)

    fun readSessionText(path: String, maxBytes: Long = 5_000_000): String =
        readTextUnder(sessionRoot(), path, maxBytes)

    fun sessionExists(path: String): Boolean = findSession(path) != null

    fun readTextIfText(doc: DocumentFile, label: String, maxBytes: Long): String? {
        if (sizeOf(doc) > maxBytes) return null
        val bytes = runCatching { openIn(doc).use { it.readBytes() } }.getOrNull() ?: return null
        if (looksBinary(bytes)) return null
        return String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    fun isTextFile(doc: DocumentFile, maxBytes: Long = 2_000_000): Boolean {
        if (doc.length() > maxBytes) return false
        return runCatching {
            openIn(doc).use { ins ->
                val buf = ByteArray(2000)
                val n = ins.read(buf)
                n <= 0 || buf.take(n).none { it.toInt() == 0 }
            }
        }.getOrDefault(false)
    }

    private fun mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun createFileNamed(parent: DocumentFile, name: String): DocumentFile {
        val created = parent.createFile(mimeFor(name), name) ?: throw ToolException("Could not create the file '$name'.")
        val result = if (created.name != name) {
            created.renameTo(name)
            parent.findFile(name) ?: created
        } else created
        clearMeta()
        return result
    }

    fun writeText(path: String, text: String, mustNotExist: Boolean = false, createParents: Boolean = true) {
        val r = resolve(path)
        if (r is ResolvedPath.VirtualRoot) throw ToolException(ModelFacingText.topLevelChangeDenied(rootNames()))
        r as ResolvedPath.Node
        if (r.rest.isEmpty()) throw ToolException(
            if (isJailed()) ModelFacingText.writeToWorkspaceFolder()
            else ModelFacingText.writeToPlaygroundFolder(r.root.name),
        )
        writeTextUnder(r.root.requireDoc(), r.rest.joinToString("/"), text, mustNotExist, createParents)
    }

    fun writeTextUnder(
        root: DocumentFile,
        path: String,
        text: String,
        mustNotExist: Boolean = false,
        createParents: Boolean = true,
    ) {
        val segs = segments(path)
        if (segs.isEmpty()) throw ToolException("Missing file name.")
        val parent = if (createParents) ensureDir(segs.dropLast(1), root = root) else requireDirUnder(root, segs.dropLast(1).joinToString("/"))
        val name = segs.last()
        var doc = parent.findFile(name)
        if (doc != null && doc.isDirectory) throw ToolException("'${display(path)}' is a folder.")
        if (doc != null && mustNotExist) throw ToolException("File '${display(path)}' already exists. Use the overwrite tool to replace it.")
        if (doc == null) doc = createFileNamed(parent, name)
        openOut(doc).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        clearMeta()
    }

    fun writeSessionText(path: String, text: String) = writeTextUnder(sessionRoot(), path, text)

    fun appendTextUnder(root: DocumentFile, path: String, text: String) {
        val segs = segments(path)
        if (segs.isEmpty()) throw ToolException("Missing file name.")
        val parent = ensureDir(segs.dropLast(1), root = root)
        val name = segs.last()
        var doc = parent.findFile(name)
        if (doc != null && doc.isDirectory) throw ToolException("'${display(path)}' is a folder.")
        if (doc == null) doc = createFileNamed(parent, name)
        openAppend(doc).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        clearMeta()
    }

    fun appendSessionText(path: String, text: String) = appendTextUnder(sessionRoot(), path, text)

    fun sessionRoot(): DocumentFile =
        rootFrom(settings.sessionStorageUri.value, "session storage")

    fun sessionRootOrNull(): DocumentFile? = runCatching { sessionRoot() }.getOrNull()

    private fun rootFrom(uriString: String?, label: String): DocumentFile {
        val uri = uriString ?: throw ToolException("No $label folder has been chosen.")
        return DocumentFile.fromTreeUri(ctx, Uri.parse(uri)) ?: throw ToolException("Could not open the $label folder.")
    }

    fun relativePathForDocument(uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        for (root in roots()) {
            if (root.name.isBlank()) continue
            val treeId = runCatching { DocumentsContract.getTreeDocumentId(root.uri) }.getOrNull() ?: continue
            val prefix = "$treeId/"
            if (docId.startsWith(prefix)) {
                val rest = docId.removePrefix(prefix)
                if (rest.isNotEmpty()) return "${root.name}/$rest"
            }
        }
        return null
    }

    fun isExternalCardFile(source: String): Boolean {
        val uri = runCatching { Uri.parse(source) }.getOrNull() ?: return false
        return uri.scheme == "content"
    }

    fun takeCardFilePermission(uri: Uri): Boolean = runCatching {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    }.getOrDefault(false)

    private val cardFileNames = ConcurrentHashMap<String, String>()

    fun readCardFile(source: String, maxBytes: Long = 5_000_000): String {
        if (isExternalCardFile(source)) {
            val uri = Uri.parse(source)
            val doc = DocumentFile.fromSingleUri(ctx, uri)
                ?: throw ToolException("Could not read the file.")
            return readDocText(doc, doc.name ?: source, maxBytes)
        }
        return readText(source, maxBytes)
    }

    fun cardFileDisplayName(source: String): String {
        cardFileNames[source]?.let { return it }
        if (isExternalCardFile(source)) {
            val uri = Uri.parse(source)
            val name = runCatching { DocumentFile.fromSingleUri(ctx, uri)?.name }.getOrNull()?.takeIf { it.isNotBlank() }
            if (name != null) {
                cardFileNames[source] = name
                return name
            }
            return (Uri.decode(uri.lastPathSegment ?: source) ?: source).substringAfterLast('/').ifEmpty { source }
        }
        return source.substringAfterLast('/').ifEmpty { source }
    }

    fun walk(dir: DocumentFile, dirPath: String, maxDepth: Int, visit: (DocumentFile, String, Int) -> Boolean): Boolean =
        walkInner(dir, dirPath, maxDepth, 0, visit)

    fun walk(dir: FsDir, dirPath: String, maxDepth: Int, visit: (DocumentFile, String, Int) -> Boolean): Boolean {
        return when (dir) {
            is FsDir.VirtualRoot -> {
                for (root in roots().mapNotNull { it.doc }.sortedBy { it.name?.lowercase() ?: "" }) {
                    stopIfCancelled()
                    val name = root.name ?: continue
                    if (!visit(root, name, 0)) return false
                    if (maxDepth > 0 && !walkInner(root, name, maxDepth, 1, visit)) return false
                }
                true
            }
            is FsDir.Real -> walk(dir.doc, dirPath, maxDepth, visit)
        }
    }

    private fun walkInner(dir: DocumentFile, dirPath: String, maxDepth: Int, depth: Int, visit: (DocumentFile, String, Int) -> Boolean): Boolean {
        for (child in children(dir)) {
            stopIfCancelled()
            val name = child.name ?: continue
            val p = if (dirPath.isEmpty()) name else "$dirPath/$name"
            if (!visit(child, p, depth)) return false
            if (isDir(child) && depth < maxDepth) {
                if (!walkInner(child, p, maxDepth, depth + 1, visit)) return false
            }
        }
        return true
    }

    fun countItems(dir: DocumentFile, limit: Int = 5000): Int {
        var n = 0
        walk(dir, "", Int.MAX_VALUE) { _, _, _ -> n++; n < limit }
        return n
    }

    fun resolveTarget(srcPath: String, destPath: String): Triple<DocumentFile, String, List<String>> {
        val srcSegs = effectiveSegments(srcPath)
        if (srcSegs.isEmpty()) throw ToolException("Cannot operate on the virtual root.")
        val destSegs = effectiveSegments(destPath)
        val existing = find(destPath)
        val finalSegs: List<String>
        if (existing != null && existing.isDirectory && destSegs.isNotEmpty()) {
            finalSegs = destSegs + srcSegs.last()
        } else if (destSegs.isEmpty()) {
            finalSegs = listOf(srcSegs.last())
        } else {
            finalSegs = destSegs
        }
        if (finalSegs.size < 2) throw ToolException(
            if (isJailed()) ModelFacingText.topLevelChangeDeniedWorkspace()
            else ModelFacingText.topLevelChangeDenied(rootNames()),
        )
        val destRoot = rootForSegs(finalSegs)
        if (find(finalSegs.joinToString("/")) != null) {
            throw ToolException("The destination '${display(finalSegs.joinToString("/"))}' already exists.")
        }
        if (finalSegs.size >= srcSegs.size && finalSegs.take(srcSegs.size) == srcSegs) {
            throw ToolException("Cannot copy/move a folder into itself.")
        }
        return Triple(ensureDir(finalSegs.drop(1).dropLast(1), root = destRoot.requireDoc()), finalSegs.last(), finalSegs)
    }

    fun copyDoc(src: DocumentFile, destParent: DocumentFile, newName: String) {
        if (isDir(src)) {
            val d = destParent.createDirectory(newName) ?: throw ToolException("Could not create the folder '$newName'.")
            for (c in children(src)) {
                stopIfCancelled()
                copyDoc(c, d, nameOf(c))
            }
        } else {
            val out = createFileNamed(destParent, newName)
            openIn(src).use { ins -> openOut(out).use { outs -> ins.copyTo(outs) } }
        }
        clearMeta()
    }

    fun stopIfCancelled() {
        cancelJob.get()?.ensureActive()
    }

    companion object {
        val cancelJob = ThreadLocal<Job?>()

        val agentWorkspaceRoot = ThreadLocal<String?>()

        fun scopedRootName(): String? = agentWorkspaceRoot.get()
    }
}
