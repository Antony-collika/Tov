package com.example.byokchat.tools

import com.example.byokchat.chat.ModelFacingText

fun parsePlaygroundSegments(path: String): List<String> {
    val p = path.trim().replace('\\', '/')
    val segs = p.split('/').filter { it.isNotEmpty() && it != "." }
    if (segs.any { it == ".." }) {
        throw ToolException("The path must not contain '..' (it cannot leave the AI playground).")
    }
    if (segs.any { it.contains(':') || it.contains('\u0000') }) {
        throw ToolException("The path contains invalid characters. Use a relative path such as 'folder_01/file.txt'.")
    }
    return segs
}

sealed interface PlaygroundPath {
    data object VirtualRoot : PlaygroundPath
    data class PlaygroundFolder(val rootIndex: Int, val rootName: String) : PlaygroundPath
    data class InsideFolder(val rootIndex: Int, val rootName: String, val rest: List<String>) : PlaygroundPath
}

fun resolvePlaygroundPath(rootNames: List<String>, segments: List<String>): PlaygroundPath {
    if (segments.isEmpty()) return PlaygroundPath.VirtualRoot
    val first = segments[0]
    val idx = rootNames.indexOfFirst { it.equals(first, ignoreCase = true) }
    if (idx < 0) throw ToolException(ModelFacingText.unknownPlaygroundFolder(first, rootNames))
    val name = rootNames[idx]
    return if (segments.size == 1) PlaygroundPath.PlaygroundFolder(idx, name)
    else PlaygroundPath.InsideFolder(idx, name, segments.drop(1))
}

fun playgroundNameConflict(existingNames: List<String>, newName: String): Boolean =
    existingNames.any { it.equals(newName, ignoreCase = true) }

enum class PlaygroundOp {
    READ, READ_FILE, WRITE_FILE, MAKE_DIR, DELETE, RENAME,
    MOVE_SOURCE, MOVE_DEST, COPY_SOURCE, COPY_DEST, ZIP_SOURCE, ZIP_DEST, UNZIP_DEST,
}

fun isPlaygroundOpAllowed(op: PlaygroundOp, location: PlaygroundPath): Boolean = when (location) {
    is PlaygroundPath.VirtualRoot -> op == PlaygroundOp.READ
    is PlaygroundPath.PlaygroundFolder -> op == PlaygroundOp.READ || op == PlaygroundOp.UNZIP_DEST
    is PlaygroundPath.InsideFolder -> true
}

fun underWriteSubfolder(path: String, subfolder: String): Boolean {
    val sub = subfolder.trim().replace('\\', '/').trim('/').replace(Regex("/+"), "/")
    if (sub.isEmpty()) return true
    val segs = path.trim().replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    if (segs.any { it == ".." }) return true
    if (segs.size < 2) return false
    val subSegs = sub.split('/')
    val rest = segs.drop(1)
    return rest.size >= subSegs.size && rest.take(subSegs.size) == subSegs
}

fun jailSegments(rootName: String, segments: List<String>): List<String> =
    if (segments.firstOrNull()?.equals(rootName, ignoreCase = true) == true) segments
    else listOf(rootName) + segments

fun stripJailPrefix(rootName: String, segments: List<String>): List<String> =
    if (segments.firstOrNull()?.equals(rootName, ignoreCase = true) == true) segments.drop(1)
    else segments
