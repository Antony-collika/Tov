package com.example.byokchat.tools

import androidx.documentfile.provider.DocumentFile
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.util.TextUtil
import com.example.byokchat.util.fmtTime
import com.example.byokchat.util.globToRegex
import com.example.byokchat.util.humanSize
import kotlinx.serialization.json.JsonObject
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val PATH_NOTE = " Path starting with a playground folder name (e.g. 'folder_01/reports/november.md')."

fun fsTool(
    uid: String,
    risk: Risk,
    name: String,
    description: String,
    schema: JsonObject,
    preview: (suspend (ToolEnv, JsonObject) -> String)? = null,
    run: suspend (ToolEnv, JsonObject) -> String,
) = Tool(uid, ToolGroup.FILES, risk, name, description, schema, needsWorkspace = true, previewFn = preview, run = run)

/** Nhóm 1: công cụ tệp và thư mục. */
object FsTools {
    fun build(): List<Tool> {
        val members = memberTools()
        fun member(uid: String) = members.first { it.uid == uid }
        return listOf(
            member("fs.list"),
            member("fs.tree"),
            member("fs.info"),
            groupedTool(
                uid = "fs.manage",
                example = "{\"action\":\"delete\",\"path\":\"folder_01/a.txt\"}",
                group = ToolGroup.FILES,
                name = "file_manage",
                description = "Manage one file or folder in the AI playground. " +
                    "Pick exactly one action: " +
                    "make_dir creates a folder (parent folders are created too; needs path); " +
                    "copy copies a file or whole folder (needs source and dest; never overwrites); " +
                    "move moves a file or folder elsewhere, optionally renaming it (needs source and dest; never overwrites); " +
                    "rename renames a file or folder in place (needs path and new_name, name only); " +
                    "delete deletes a file or folder including everything inside it (needs path; cannot be undone, the user must always confirm). " +
                    "For copy and move, if dest is an existing folder the item is placed inside it, otherwise dest is the new path. " +
                    "Paths start with a playground folder name, e.g. 'folder_01/reports/november.md'.",
                schema = schema {
                    str("action", "Which action to run: make_dir, copy, move, rename or delete.", required = true,
                        enum = listOf("make_dir", "copy", "move", "rename", "delete"))
                    str("path", "make_dir: folder path to create. rename: current path. delete: path to delete.")
                    str("source", "copy/move: source path.")
                    str("dest", "copy/move: destination path, or an existing folder to place the item inside.")
                    str("new_name", "rename: new name only, no '/'.")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("fs.mkdir").asAction("make_dir", listOf("path")),
                    member("fs.copy").asAction("copy", listOf("source", "dest")),
                    member("fs.move").asAction("move", listOf("source", "dest")),
                    member("fs.rename").asAction("rename", listOf("path", "new_name")),
                    member("fs.delete").asAction("delete", listOf("path")),
                ),
            ),
            member("fs.find"),
            member("fs.grep"),
            groupedTool(
                uid = "fs.archive",
                example = "{\"action\":\"unzip\",\"source\":\"folder_01/a.zip\",\"dest_dir\":\"folder_01/out\"}",
                group = ToolGroup.FILES,
                name = "file_archive",
                description = "Pack or unpack a zip archive in the AI playground. " +
                    "Pick exactly one action: " +
                    "zip compresses files/folders into a new .zip file (needs sources and dest; dest must end with .zip and must not exist yet); " +
                    "unzip extracts a .zip file into a folder (needs source; dest_dir is the destination folder inside a playground folder and cannot be empty; files with the same name are overwritten).",
                schema = schema {
                    str("action", "Which action to run: zip or unzip.", required = true,
                        enum = listOf("zip", "unzip"))
                    strArray("sources", "zip: list of file/folder paths to compress.")
                    str("dest", "zip: output zip file path, e.g. 'folder_01/backup.zip'.")
                    str("source", "unzip: zip file path.")
                    str("dest_dir", "unzip: destination folder inside a playground folder, e.g. 'folder_01/extracted'.")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("fs.zip").asAction("zip", listOf("sources", "dest")),
                    member("fs.unzip").asAction("unzip", listOf("source"), setOf("source", "dest_dir")),
                ),
            ),
        )
    }

    private fun memberTools(): List<Tool> = listOf(
        fsTool(
            "fs.list", Risk.READ, "list_dir",
            "List the files and subfolders inside a playground folder. Leave path empty to list the playground folders.",
            schema { str("path", "Folder path (default: playground folders).") },
        ) { env, a ->
            val path = a.str("path").orEmpty()
            val items = env.fs.children(env.fs.dirFor(path))
            if (items.isEmpty()) "Folder '${env.fs.display(path)}' is empty."
            else {
                val sb = StringBuilder("Folder '${env.fs.display(path)}': ${items.size} items\n")
                items.take(500).forEach { d ->
                    val name = env.fs.nameOf(d)
                    if (env.fs.isDir(d)) sb.append("📁 $name/\n")
                    else sb.append("📄 $name  (${humanSize(env.fs.sizeOf(d))}, ${fmtTime(env.fs.modifiedOf(d))})\n")
                }
                if (items.size > 500) sb.append("… ${items.size - 500} more items\n")
                sb.toString().trimEnd()
            }
        },

        fsTool(
            "fs.tree", Risk.READ, "tree",
            "Show the folder tree of the AI playground (nested subfolders).",
            schema {
                str("path", "Root folder of the tree (default: playground folders).")
                int("max_depth", "Maximum depth (default 3).")
            },
        ) { env, a ->
            val path = a.str("path").orEmpty()
            val depth = (a.int("max_depth") ?: 3).coerceIn(0, 10)
            val dir = env.fs.dirFor(path)
            val sb = StringBuilder("${env.fs.display(path)}/\n")
            var count = 0
            var truncated = false
            env.fs.walk(dir, "", depth) { d, _, level ->
                sb.append("  ".repeat(level + 1)).append(env.fs.nameOf(d)).append(if (env.fs.isDir(d)) "/" else "").append('\n')
                count++
                if (count >= 800) truncated = true
                count < 800
            }
            if (truncated) sb.append("… stopped at 800 entries; narrow the path or lower max_depth.\n")
            sb.toString().trimEnd()
        },

        fsTool(
            "fs.info", Risk.READ, "file_info",
            "Show information about a file or folder: type, size, modified date, line count (for text files).",
            schema { str("path", "File or folder path.$PATH_NOTE", required = true) },
        ) { env, a ->
            val path = a.reqStr("path")
            // Chroot (12/2026): đường dẫn rỗng của sub là gốc workspace của
            // nó, không phải gốc ảo chứa các folder — phải xét đoạn hiệu dụng.
            if (env.fs.effectiveSegments(path).isEmpty()) {
                val count = env.fs.roots().size
                "Path: .\nType: folder\nContains: $count playground folder(s)"
            } else {
                val d = env.fs.require(path)
                val sb = StringBuilder()
                sb.append("Path: ${env.fs.display(path)}\n")
                sb.append("Type: ${if (env.fs.isDir(d)) "folder" else "file"}\n")
                sb.append("Last modified: ${fmtTime(env.fs.modifiedOf(d))}\n")
                if (env.fs.isDir(d)) {
                    val kids = env.fs.children(d)
                    sb.append("Contains: ${kids.count { env.fs.isDir(it) }} folders, ${kids.count { !env.fs.isDir(it) }} files")
                } else {
                    sb.append("Size: ${humanSize(env.fs.sizeOf(d))} (${env.fs.sizeOf(d)} bytes)\n")
                    sb.append("MIME type: ${d.type ?: "unknown"}")
                    if (env.fs.isTextFile(d)) {
                        val text = env.fs.readDocText(d, path)
                        sb.append("\nLines: ${TextDoc.parse(text).lines.size}")
                    }
                }
                sb.toString()
            }
        },

        fsTool(
            "fs.mkdir", Risk.WRITE, "make_dir",
            "Create a folder (parent folders are created too if missing).",
            schema { str("path", "Path of the folder to create.$PATH_NOTE", required = true) },
            preview = { env, a -> "Create folder: ${env.fs.display(a.reqStr("path"))}" },
        ) { env, a ->
            val path = a.reqStr("path")
            // Chroot (12/2026): đoạn hiệu dụng — đoạn đầu của sub là tên
            // folder workspace của nó, không phải đoạn đầu của đường dẫn thô.
            val segs = env.fs.effectiveSegments(path)
            if (segs.isEmpty()) throw ToolException("Missing folder name.")
            if (segs.size < 2) throw ToolException(
                if (env.fs.isJailed()) ModelFacingText.topLevelChangeDeniedWorkspace()
                else ModelFacingText.topLevelChangeDenied(env.fs.rootNames()),
            )
            env.fs.ensureDir(segs.drop(1), root = env.fs.rootForPath(path).requireDoc())
            "Created folder '${env.fs.display(path)}'."
        },

        fsTool(
            "fs.copy", Risk.WRITE, "copy",
            "Copy a file or a whole folder. If dest is an existing folder the copy is placed inside it; otherwise dest is the new path. Never overwrites.",
            schema {
                str("source", "Source path.", required = true)
                str("dest", "Destination path.", required = true)
            },
            preview = { env, a -> "Copy '${env.fs.display(a.reqStr("source"))}' → '${env.fs.display(a.reqStr("dest"))}'" },
        ) { env, a ->
            val source = a.reqStr("source")
            env.fs.checkOp(PlaygroundOp.COPY_SOURCE, source)
            val src = env.fs.require(source)
            val (parent, name, finalSegs) = env.fs.resolveTarget(source, a.reqStr("dest"))
            env.fs.copyDoc(src, parent, name)
            "Copied '${env.fs.display(source)}' → '${env.fs.display(finalSegs.joinToString("/"))}'."
        },

        fsTool(
            "fs.move", Risk.WRITE, "move",
            "Move a file or folder elsewhere (optionally renaming it). If dest is an existing folder the item is placed inside it. Never overwrites.",
            schema {
                str("source", "Source path.", required = true)
                str("dest", "Destination path.", required = true)
            },
            preview = { env, a -> "Move '${env.fs.display(a.reqStr("source"))}' → '${env.fs.display(a.reqStr("dest"))}'" },
        ) { env, a ->
            val source = a.reqStr("source")
            env.fs.checkOp(PlaygroundOp.MOVE_SOURCE, source)
            val src = env.fs.require(source)
            val (parent, name, finalSegs) = env.fs.resolveTarget(source, a.reqStr("dest"))
            env.fs.copyDoc(src, parent, name)
            if (!src.delete()) throw ToolException("Copied, but could not delete the original '${env.fs.display(source)}'. The copy is at '${env.fs.display(finalSegs.joinToString("/"))}'.")
            "Moved '${env.fs.display(source)}' → '${env.fs.display(finalSegs.joinToString("/"))}'."
        },

        fsTool(
            "fs.rename", Risk.WRITE, "rename",
            "Rename a file or folder (it stays in the same place).",
            schema {
                str("path", "Current path.", required = true)
                str("new_name", "New name (name only, no '/').", required = true)
            },
            preview = { env, a -> "Rename '${env.fs.display(a.reqStr("path"))}' to '${a.reqStr("new_name")}'" },
        ) { env, a ->
            val path = a.reqStr("path")
            val newName = a.reqStr("new_name").trim()
            if (newName.isEmpty() || newName.contains('/') || newName.contains('\\') || newName == "." || newName == "..") {
                throw ToolException("Invalid new name.")
            }
            env.fs.checkOp(PlaygroundOp.RENAME, path)
            val doc = env.fs.require(path)
            val parentPath = env.fs.segments(path).dropLast(1).joinToString("/")
            if (env.fs.find(if (parentPath.isEmpty()) newName else "$parentPath/$newName") != null) {
                throw ToolException("An item named '$newName' already exists in this folder.")
            }
            if (!doc.renameTo(newName)) throw ToolException("Could not rename.")
            "Renamed '${env.fs.display(path)}' to '$newName'."
        },

        fsTool(
            "fs.delete", Risk.DELETE, "delete",
            "Delete a file or folder (including everything inside it). The user must always confirm. Cannot be undone.",
            schema { str("path", "Path to delete.", required = true) },
            preview = { env, a ->
                val path = a.reqStr("path")
                val d = env.fs.require(path)
                if (env.fs.isDir(d)) "DELETE folder '${env.fs.display(path)}' and the ${env.fs.countItems(d)} items inside it."
                else "DELETE file '${env.fs.display(path)}' (${humanSize(env.fs.sizeOf(d))})."
            },
        ) { env, a ->
            val path = a.reqStr("path")
            env.fs.checkOp(PlaygroundOp.DELETE, path)
            val d = env.fs.require(path)
            if (!d.delete()) throw ToolException("Could not delete '${env.fs.display(path)}'.")
            "Deleted '${env.fs.display(path)}'."
        },

        fsTool(
            "fs.find", Risk.READ, "find_files",
            "Find files/folders by name in the AI playground. pattern can be part of a name (case- and accent-insensitive) or a glob using * and ? (e.g. '*.csv').",
            schema {
                str("pattern", "Name fragment or pattern to look for.", required = true)
                str("path", "Folder to start searching from (default: playground folders).")
                int("max_results", "Maximum number of results (default 100).")
            },
        ) { env, a ->
            val pattern = a.reqStr("pattern")
            val path = a.str("path").orEmpty()
            val max = (a.int("max_results") ?: 100).coerceIn(1, 500)
            val dir = env.fs.dirFor(path)
            val isGlob = pattern.contains('*') || pattern.contains('?')
            val rx = if (isGlob) globToRegex(pattern) else null
            val needle = TextUtil.fold(pattern)
            val found = mutableListOf<String>()
            var visited = 0
            val base = env.fs.segments(path).joinToString("/")
            env.fs.walk(dir, base, Int.MAX_VALUE) { d, p, _ ->
                visited++
                val n = env.fs.nameOf(d)
                val hit = if (rx != null) rx.matches(n) else TextUtil.fold(n).contains(needle)
                if (hit) found.add(if (env.fs.isDir(d)) "📁 $p/" else "📄 $p")
                found.size < max && visited < 20000
            }
            if (found.isEmpty()) "No items match '$pattern'."
            else "Found ${found.size} items:\n" + found.joinToString("\n")
        },

        fsTool(
            "fs.grep", Risk.READ, "search_in_files",
            "Search inside the text files of the AI playground. Returns 'path:line-number: line content'.",
            schema {
                str("query", "Text (or regular expression if regex=true) to look for.", required = true)
                str("path", "Folder to start searching from (default: playground folders).")
                str("file_pattern", "Only search files whose name matches this pattern, e.g. '*.md'.")
                bool("regex", "Treat query as a regular expression (default false).")
                bool("case_sensitive", "Case-sensitive (default false).")
                int("max_results", "Maximum number of matching lines (default 100).")
            },
        ) { env, a ->
            val query = a.reqStr("query")
            val path = a.str("path").orEmpty()
            val max = (a.int("max_results") ?: 100).coerceIn(1, 500)
            val caseSensitive = a.bool("case_sensitive") ?: false
            val rx = if (a.bool("regex") == true) {
                try {
                    Regex(query, if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
                } catch (e: Exception) {
                    throw ToolException("Invalid regular expression: ${e.message}")
                }
            } else null
            val fileRx = a.str("file_pattern")?.takeIf { it.isNotBlank() }?.let { globToRegex(it) }
            val needle = if (caseSensitive) query else TextUtil.fold(query)
            val dir = env.fs.dirFor(path)
            val base = env.fs.segments(path).joinToString("/")
            val out = StringBuilder()
            var hits = 0
            var filesScanned = 0
            env.fs.walk(dir, base, Int.MAX_VALUE) { d, p, _ ->
                env.fs.stopIfCancelled()
                if (!env.fs.isDir(d) && (fileRx == null || fileRx.matches(env.fs.nameOf(d)))) {
                    // Đọc một lần: nếu không phải văn bản (hoặc quá lớn) thì trả về null và bỏ qua.
                    val text = env.fs.readTextIfText(d, p, 2_000_000)
                    if (text != null) {
                        filesScanned++
                        text.lines().forEachIndexed { i, line ->
                            if (hits < max) {
                                val match = when {
                                    rx != null -> rx.containsMatchIn(line)
                                    caseSensitive -> line.contains(needle)
                                    else -> TextUtil.fold(line).contains(needle)
                                }
                                if (match) {
                                    hits++
                                    out.append("$p:${i + 1}: ${line.trim().take(300)}\n")
                                }
                            }
                        }
                    }
                }
                hits < max && filesScanned < 3000
            }
            if (hits == 0) "No matching lines (scanned $filesScanned text files)."
            else "Found $hits matching lines (scanned $filesScanned files):\n" + out.toString().trimEnd()
        },

        fsTool(
            "fs.zip", Risk.WRITE, "zip",
            "Compress files/folders into a .zip file inside a playground folder.",
            schema {
                strArray("sources", "List of file/folder paths to compress.", required = true)
                str("dest", "Output zip file path (e.g. 'folder_01/backup.zip').", required = true)
            },
            preview = { env, a ->
                "Compress ${a.strList("sources").orEmpty().joinToString(", ") { env.fs.display(it) }}\ninto '${env.fs.display(a.reqStr("dest"))}'"
            },
        ) { env, a ->
            val sources = a.strList("sources").orEmpty()
            if (sources.isEmpty()) throw ToolException("No sources to compress.")
            val dest = a.reqStr("dest")
            if (!dest.lowercase().endsWith(".zip")) throw ToolException("The destination file name must end with .zip")
            // Chroot (12/2026): đoạn hiệu dụng — nguồn là chính folder
            // workspace của sub (đoạn hiệu dụng < 2) thì bị chặn, còn thư
            // mục con bên trong workspace thì nén được.
            val docs = sources.map { env.fs.require(it) to env.fs.effectiveSegments(it) }
            val folderSource = docs.firstOrNull { it.second.size < 2 }
            if (folderSource != null) throw ToolException(
                if (env.fs.isJailed()) ModelFacingText.workspaceFolderProtected()
                else ModelFacingText.playgroundFolderProtected(folderSource.second.firstOrNull().orEmpty()),
            )
            val segs = env.fs.effectiveSegments(dest)
            if (segs.size < 2) throw ToolException(
                if (env.fs.isJailed()) ModelFacingText.topLevelChangeDeniedWorkspace()
                else ModelFacingText.topLevelChangeDenied(env.fs.rootNames()),
            )
            val parent = env.fs.ensureDir(segs.drop(1).dropLast(1), root = env.fs.rootForPath(dest).requireDoc())
            if (env.fs.childByName(parent, segs.last()) != null) throw ToolException("File '${env.fs.display(dest)}' already exists.")
            val out = env.fs.createFileNamed(parent, segs.last())
            var files = 0
            ZipOutputStream(env.fs.openOut(out).buffered()).use { zos ->
                fun add(d: DocumentFile, entry: String) {
                    env.fs.stopIfCancelled()
                    if (d.uri == out.uri) return
                    if (env.fs.isDir(d)) {
                        zos.putNextEntry(ZipEntry("$entry/"))
                        zos.closeEntry()
                        for (c in env.fs.children(d)) add(c, "$entry/${env.fs.nameOf(c)}")
                    } else {
                        zos.putNextEntry(ZipEntry(entry))
                        env.fs.openIn(d).use { it.copyTo(zos) }
                        zos.closeEntry()
                        files++
                    }
                }
                docs.forEach { (d, s) -> add(d, s.last()) }
            }
            "Compressed $files files into '${env.fs.display(dest)}' (${humanSize(out.length())})."
        },

        fsTool(
            "fs.unzip", Risk.WRITE, "unzip",
            "Extract a .zip file into a folder inside the AI playground (overwrites files with the same name).",
            schema {
                str("source", "Zip file path.", required = true)
                str("dest_dir", "Destination folder inside a playground folder (e.g. 'folder_01/extracted'). It cannot be empty — extracting to the top level is not allowed.")
            },
            preview = { env, a ->
                "Extract '${env.fs.display(a.reqStr("source"))}' into '${env.fs.display(a.str("dest_dir").orEmpty())}' (files with the same name will be overwritten)"
            },
        ) { env, a ->
            // Chroot (12/2026): đoạn hiệu dụng — file zip của sub nằm trong
            // workspace của nó nên đoạn hiệu dụng luôn ≥ 2; đích rỗng là gốc
            // workspace (được giải nén vào đó), không phải gốc ảo.
            val srcSegs = env.fs.effectiveSegments(a.reqStr("source"))
            if (srcSegs.size < 2) throw ToolException(
                if (env.fs.isJailed()) ModelFacingText.workspaceFolderProtected()
                else ModelFacingText.playgroundFolderProtected(srcSegs.firstOrNull().orEmpty()),
            )
            val zip = env.fs.requireFile(a.reqStr("source"))
            val destSegs = env.fs.effectiveSegments(a.str("dest_dir").orEmpty())
            if (destSegs.isEmpty()) throw ToolException(ModelFacingText.topLevelChangeDenied(env.fs.rootNames()))
            val destRootDoc = env.fs.rootForPath(a.str("dest_dir").orEmpty()).requireDoc()
            // Nhớ các thư mục đã tạo trong lần giải nén này (một tệp zip có thể có hàng trăm tệp cùng thư mục).
            val dirCache = HashMap<List<String>, DocumentFile>()
            env.fs.ensureDir(destSegs.drop(1), dirCache, root = destRootDoc)
            var files = 0
            var skipped = 0
            var total = 0L
            ZipInputStream(env.fs.openIn(zip).buffered()).use { zis ->
                while (true) {
                    env.fs.stopIfCancelled()
                    val e = zis.nextEntry ?: break
                    val rel = e.name.replace('\\', '/')
                    val segs = rel.split('/').filter { it.isNotEmpty() && it != "." }
                    if (segs.isEmpty() || segs.any { it == ".." } || rel.startsWith("/") || segs.any { it.contains(':') }) {
                        skipped++
                        continue
                    }
                    if (e.isDirectory) {
                        env.fs.ensureDir(destSegs.drop(1) + segs, dirCache, root = destRootDoc)
                    } else {
                        val parent = env.fs.ensureDir(destSegs.drop(1) + segs.dropLast(1), dirCache, root = destRootDoc)
                        val name = segs.last()
                        val doc = env.fs.childByName(parent, name)?.takeIf { !env.fs.isDir(it) } ?: env.fs.createFileNamed(parent, name)
                        env.fs.openOut(doc).use { o ->
                            val buf = ByteArray(8192)
                            while (true) {
                                val n = zis.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > 500L * 1024 * 1024) throw ToolException("Extraction stopped: size exceeds 500 MB.")
                                o.write(buf, 0, n)
                            }
                        }
                        files++
                    }
                }
            }
            "Extracted $files files into '${env.fs.display(a.str("dest_dir").orEmpty())}'." +
                if (skipped > 0) " Skipped $skipped items with unsafe paths." else ""
        },
    )
}
