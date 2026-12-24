package com.example.byokchat.tools

import com.example.byokchat.util.globToRegex
import kotlinx.serialization.json.JsonObject

fun textTool(
    uid: String,
    risk: Risk,
    name: String,
    description: String,
    schema: JsonObject,
    preview: (suspend (ToolEnv, JsonObject) -> String)? = null,
    run: suspend (ToolEnv, JsonObject) -> String,
) = Tool(uid, ToolGroup.TEXT, risk, name, description, schema, needsWorkspace = true, previewFn = preview, run = run)

private const val FILE_NOTE = "Supports text files: txt, md, csv, json, xml, html, yaml, log and similar."

private fun numbered(lines: List<String>, from: Int): String {
    val width = (from + lines.size).toString().length
    return lines.mapIndexed { i, l -> (from + i).toString().padStart(width) + "| " + l }.joinToString("\n")
}

private fun lineRange(a: JsonObject, total: Int): Pair<Int, Int> {
    val s = (a.int("start_line") ?: 1)
    val e = (a.int("end_line") ?: total)
    if (s < 1) throw ToolException("start_line must be 1 or greater.")
    if (total > 0 && s > total) throw ToolException("start_line ($s) is beyond the number of lines in the file ($total).")
    if (e < s) throw ToolException("end_line ($e) must be greater than or equal to start_line ($s).")
    return s to minOf(e, total)
}

/** Nhóm 2 (phần văn bản): đọc, ghi, sửa, so sánh, thống kê. */
object TextTools {
    fun build(): List<Tool> {
        val members = memberTools()
        fun member(uid: String) = members.first { it.uid == uid }
        return listOf(
            groupedTool(
                uid = "txt.read_set",
                example = "{\"action\":\"read\",\"path\":\"folder_01/a.txt\"}",
                group = ToolGroup.TEXT,
                name = "text_read",
                description = "Read text files in the AI playground. " +
                    "Pick exactly one action: " +
                    "read reads one file, whole or a range of lines (needs path; start_line/end_line select the range, and a ranged result includes line numbers); " +
                    "read_many reads several files at once (needs paths, at most 20 files) under one shared budget of about 20,000 characters: its manifest states for every file whether it is complete, partial or not delivered, with a marker to read the rest — no file silently vanishes. " +
                    "Long content is sent about 20,000 characters at a time; a partial result names the exact marker and offset to read on with this same tool. " +
                    "Use read when you need one file or part of a long file; use read_many to compare or gather several whole files. " +
                    UntrustedContent.TOOL_RULE + " " + FILE_NOTE,
                schema = schema {
                    str("action", "Which action to run: read or read_many.", required = true,
                        enum = listOf("read", "read_many"))
                    str("path", "read: file path.")
                    int("start_line", "read: first line (1-based).")
                    int("end_line", "read: last line (inclusive).")
                    bool("line_numbers", "read: whether to number the lines (default: yes when a line range is given).")
                    strArray("paths", "read_many: list of file paths.")
                    str("marker", "read: marker from a partial result, to read the held remainder instead of a file.")
                    int("offset", "read: with marker, the character offset the partial result named.")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("txt.read").asAction(
                        "read", listOf("path"),
                        setOf("path", "start_line", "end_line", "line_numbers", "marker", "offset"),
                    ),
                    member("txt.read_many").asAction("read_many", listOf("paths")),
                ),
            ),
            member("txt.create"),
            member("txt.write"),
            member("txt.append"),
            groupedTool(
                uid = "txt.edit_lines",
                example = "{\"action\":\"insert\",\"path\":\"folder_01/a.txt\",\"line\":3,\"text\":\"hi\"}",
                group = ToolGroup.TEXT,
                name = "text_edit_lines",
                description = "Edit a text file by line position. " +
                    "Pick exactly one action: " +
                    "insert inserts text BEFORE a line (needs path, line and text; line = line count + 1 inserts at the end; text may span several lines); " +
                    "delete deletes a range of lines (needs path, start_line and end_line, both inclusive). " +
                    "Read the file with line numbers first so the line numbers are exact.",
                schema = schema {
                    str("action", "Which action to run: insert or delete.", required = true,
                        enum = listOf("insert", "delete"))
                    str("path", "File path.")
                    int("line", "insert: line number (1-based) the new text will be placed before.")
                    str("text", "insert: text to insert (may span several lines).")
                    int("start_line", "delete: first line (1-based).")
                    int("end_line", "delete: last line (inclusive).")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("txt.insert_lines").asAction("insert", listOf("path", "line", "text")),
                    member("txt.delete_lines").asAction("delete", listOf("path", "start_line", "end_line")),
                ),
            ),
            member("txt.replace"),
            member("txt.replace_many"),
            member("txt.diff"),
            member("txt.count"),
        )
    }

    private fun memberTools(): List<Tool> = listOf(
        textTool(
            "txt.read", Risk.READ, "read_file",
            "Read a text file, either the whole file or a range of lines. $FILE_NOTE When a line range is given, the result includes line numbers. " +
                "Long content is sent about 20,000 characters at a time; a partial result gives a marker and offset to read on with this same tool. " +
                UntrustedContent.TOOL_RULE,
            schema {
                str("path", "File path.")
                int("start_line", "First line (1-based).")
                int("end_line", "Last line (inclusive).")
                bool("line_numbers", "Whether to number the lines (default: yes when a line range is given).")
                str("marker", "Marker from a partial result, to read the held remainder instead of a file.")
                int("offset", "With marker, the character offset the partial result named.")
            },
        ) { env, a ->
            LongContent.markerPage(a)?.let { return@textTool it }
            val path = a.str("path")?.takeIf { it.isNotBlank() }
                ?: throw ToolException("Missing parameter 'path' (or give a marker from a partial result).")
            val raw = env.fs.readText(path)
            BrowserAuditLog.create(env.app).log(
                "agent", "read_file",
                mapOf(
                    "path" to env.fs.display(path),
                    "characters" to raw.length.toString(),
                ),
            )
            val doc = TextDoc.parse(raw)
            val total = doc.lines.size
            if (total == 0) return@textTool "File '${env.fs.display(path)}' is empty (0 lines, 0 characters)."
            val (s, e) = lineRange(a, total)
            val ranged = a.int("start_line") != null || a.int("end_line") != null
            val withNumbers = a.bool("line_numbers") ?: ranged
            val slice = doc.lines.subList(s - 1, e)
            val body = if (withNumbers) numbered(slice, s) else slice.joinToString("\n")
            val header = "File '${env.fs.display(path)}' — $total lines, ${raw.length} characters" +
                if (ranged) ", showing lines $s–$e" else ""
            header + "\n" + LongContent.page(
                label = "file '${env.fs.display(path)}'" + if (ranged) " lines $s–$e" else "",
                text = body,
                continuation = ContinuationCall("text_read", "\"action\":\"read\","),
                noScopeNote = "Read it again with a line range (start_line/end_line) to see the rest.",
                untrusted = UntrustedKind.FILE,
            )
        },

        textTool(
            "txt.read_many", Risk.READ, "read_many_files",
            "Read several text files at once under one shared budget of about 20,000 characters. " +
                "The manifest states for every file whether it is complete, partial or not delivered, " +
                "with a marker to read the rest through text_read. " + UntrustedContent.TOOL_RULE + " " + FILE_NOTE,
            schema { strArray("paths", "List of file paths.", required = true) },
        ) { env, a ->
            val paths = a.strList("paths").orEmpty()
            if (paths.isEmpty()) throw ToolException("No paths given.")
            if (paths.size > 20) throw ToolException("At most 20 files per call.")
            readMany(env, paths)
        },

        textTool(
            "txt.create", Risk.WRITE, "create_file",
            "Create a NEW text file (fails if the file already exists; parent folders are created automatically).",
            schema {
                str("path", "New file path.", required = true)
                str("content", "File content.", required = true)
            },
            preview = { env, a ->
                "Create new file '${env.fs.display(a.reqStr("path"))}' (${a.reqStr("content").lines().size} lines)\n--- preview ---\n" + previewText(a.reqStr("content"))
            },
        ) { env, a ->
            env.fs.writeText(a.reqStr("path"), a.reqStr("content"), mustNotExist = true)
            "Created '${env.fs.display(a.reqStr("path"))}' (${a.reqStr("content").lines().size} lines)."
        },

        textTool(
            "txt.write", Risk.WRITE, "write_file",
            "Overwrite the entire content of a file (creates it if missing; parent folders are created automatically). Careful: the old content is lost.",
            schema {
                str("path", "File path.", required = true)
                str("content", "New content of the file.", required = true)
            },
            preview = { env, a ->
                val p = a.reqStr("path")
                val existing = env.fs.find(p)
                val head = if (existing != null && !env.fs.isDir(existing)) {
                    val old = runCatching { TextDoc.parse(env.fs.readText(p)).lines.size }.getOrNull()
                    "OVERWRITE '${env.fs.display(p)}'" + (old?.let { " (currently $it lines)" } ?: "")
                } else "Create file '${env.fs.display(p)}'"
                "$head\nNew content: ${a.reqStr("content").lines().size} lines\n--- preview ---\n" + previewText(a.reqStr("content"))
            },
        ) { env, a ->
            env.fs.writeText(a.reqStr("path"), a.reqStr("content"))
            "Wrote '${env.fs.display(a.reqStr("path"))}' (${a.reqStr("content").lines().size} lines)."
        },

        textTool(
            "txt.append", Risk.WRITE, "append_to_file",
            "Append content to the END of a file (creates the file if missing).",
            schema {
                str("path", "File path.", required = true)
                str("content", "Content to append.", required = true)
            },
            preview = { env, a -> "Append to the end of '${env.fs.display(a.reqStr("path"))}':\n" + previewText(a.reqStr("content")) },
        ) { env, a ->
            val path = a.reqStr("path")
            val content = a.reqStr("content")
            val existing = env.fs.find(path)
            if (existing == null) {
                env.fs.writeText(path, content)
            } else {
                val doc = TextDoc.parse(env.fs.readText(path))
                val add = TextDoc.parse(content)
                doc.lines.addAll(add.lines)
                doc.trailing = true
                env.fs.writeText(path, doc.render())
            }
            "Appended content to the end of '${env.fs.display(path)}'."
        },

        textTool(
            "txt.insert_lines", Risk.WRITE, "insert_lines",
            "Insert one or more lines at a specific position. The text is inserted BEFORE line 'line'; set line = line count + 1 to insert at the end.",
            schema {
                str("path", "File path.", required = true)
                int("line", "Line number (1-based) that the new text will be placed before.", required = true)
                str("text", "Text to insert (may span several lines).", required = true)
            },
            preview = { env, a ->
                "Insert before line ${a.int("line")} of '${env.fs.display(a.reqStr("path"))}':\n" + previewText(a.reqStr("text"))
            },
        ) { env, a ->
            val path = a.reqStr("path")
            val doc = TextDoc.parse(env.fs.readText(path))
            val line = a.int("line") ?: throw ToolException("Missing parameter 'line'.")
            if (line < 1 || line > doc.lines.size + 1) throw ToolException("line must be between 1 and ${doc.lines.size + 1}.")
            val ins = a.reqStr("text").removeSuffix("\n").split("\n")
            doc.lines.addAll(line - 1, ins)
            if (doc.lines.size == ins.size) doc.trailing = true
            env.fs.writeText(path, doc.render())
            "Inserted ${ins.size} lines before line $line of '${env.fs.display(path)}' (now ${doc.lines.size} lines)."
        },

        textTool(
            "txt.delete_lines", Risk.WRITE, "delete_lines",
            "Delete a range of lines (from start_line to end_line, both inclusive) from the file.",
            schema {
                str("path", "File path.", required = true)
                int("start_line", "First line (1-based).", required = true)
                int("end_line", "Last line.", required = true)
            },
            preview = { env, a ->
                val p = a.reqStr("path")
                val doc = TextDoc.parse(env.fs.readText(p))
                val (s, e) = lineRange(a, doc.lines.size)
                "Delete lines $s–$e of '${env.fs.display(p)}':\n" + previewText(doc.lines.subList(s - 1, e).joinToString("\n"))
            },
        ) { env, a ->
            val path = a.reqStr("path")
            val doc = TextDoc.parse(env.fs.readText(path))
            val (s, e) = lineRange(a, doc.lines.size)
            for (i in e downTo s) doc.lines.removeAt(i - 1)
            env.fs.writeText(path, doc.render())
            "Deleted ${e - s + 1} lines ($s–$e) from '${env.fs.display(path)}' (${doc.lines.size} lines remain)."
        },

        textTool(
            "txt.replace", Risk.WRITE, "replace_in_file",
            "Replace an exact piece of text in a file. old_text must match EXACTLY (including whitespace) and appear exactly once, unless replace_all=true.",
            schema {
                str("path", "File path.", required = true)
                str("old_text", "Text to replace (exact match).", required = true)
                str("new_text", "Replacement text (may be empty to delete).", required = true)
                bool("replace_all", "Replace every occurrence (default false).")
            },
            preview = { env, a ->
                val text = env.fs.readText(a.reqStr("path"))
                val count = text.split(a.reqStr("old_text")).size - 1
                "Edit '${env.fs.display(a.reqStr("path"))}' ($count matches)\n--- REPLACE ---\n${previewText(a.reqStr("old_text"), 8)}\n--- WITH ---\n${previewText(a.reqStr("new_text"), 8)}"
            },
        ) { env, a ->
            val path = a.reqStr("path")
            val old = a.reqStr("old_text")
            val new = a.str("new_text") ?: throw ToolException("Missing parameter 'new_text'.")
            if (old.isEmpty()) throw ToolException("old_text must not be empty.")
            val text = env.fs.readText(path)
            val count = text.split(old).size - 1
            if (count == 0) throw ToolException("old_text not found in '${env.fs.display(path)}'. Re-read the file and copy the exact text to change.")
            val all = a.bool("replace_all") == true
            if (count > 1 && !all) throw ToolException("old_text appears $count times. Add more surrounding context to make it unique, or set replace_all=true.")
            env.fs.writeText(path, if (all) text.replace(old, new) else text.replaceFirst(old, new))
            "Replaced ${if (all) count else 1} occurrence(s) in '${env.fs.display(path)}'."
        },

        textTool(
            "txt.replace_many", Risk.WRITE, "find_replace_many",
            "Find and replace in bulk across several text files. Give a list of 'paths' or a 'directory' (with 'file_pattern'). Use dry_run=true to preview how many replacements would be made.",
            schema {
                str("find", "Text (or regular expression if regex=true) to look for.", required = true)
                str("replace", "Replacement text.", required = true)
                strArray("paths", "List of specific files.")
                str("directory", "Or: a folder whose text files (recursively) are all processed.")
                str("file_pattern", "With directory: only files whose name matches this pattern, e.g. '*.md'.")
                bool("regex", "Treat 'find' as a regular expression (default false).")
                bool("case_sensitive", "Case-sensitive (default true).")
                bool("dry_run", "Only report, do not modify files (default false).")
                str("marker", "Marker from a partial report, to read the held remainder.")
                int("offset", "With marker, the character offset the partial result named.")
            },
            preview = { env, a -> previewText(findReplaceMany(env, a, forceDry = true), maxLines = 40, maxChars = 4000) },
        ) { env, a ->
            LongContent.markerPage(a)?.let { return@textTool it }
            val report = findReplaceMany(env, a, forceDry = false)
            val head = report.lineSequence().firstOrNull().orEmpty()
            val body = report.removePrefix(head).removePrefix("\n")
            if (body.isEmpty()) head
            else head + "\n" + LongContent.page(
                label = "find-and-replace report",
                text = body,
                continuation = ContinuationCall("find_replace_many"),
                noScopeNote = "Run it again with dry_run=true on a narrower folder to see the rest.",
            )
        },

        textTool(
            "txt.diff", Risk.READ, "compare_files",
            "Compare two text files line by line and list the differing lines ('-' only in file A, '+' only in file B). " +
                "A long difference list is sent about 20,000 characters at a time with a marker to read on.",
            schema {
                str("path_a", "First file.")
                str("path_b", "Second file.")
                str("marker", "Marker from a partial result, to read the held remainder.")
                int("offset", "With marker, the character offset the partial result named.")
            },
        ) { env, a ->
            LongContent.markerPage(a)?.let { return@textTool it }
            val la = TextDoc.parse(env.fs.readText(a.reqStr("path_a"))).lines
            val lb = TextDoc.parse(env.fs.readText(a.reqStr("path_b"))).lines
            if (la.size.toLong() * lb.size > 6_000_000L) throw ToolException("The two files are too large to compare in detail.")
            // LCS bằng quy hoạch động
            val n = la.size
            val m = lb.size
            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
                dp[i][j] = if (la[i] == lb[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
            val out = StringBuilder()
            var i = 0
            var j = 0
            var diffs = 0
            while (i < n || j < m) {
                when {
                    i < n && j < m && la[i] == lb[j] -> { i++; j++ }
                    j >= m || (i < n && dp[i + 1][j] >= dp[i][j + 1]) -> { out.append("- (A:${i + 1}) ${la[i]}\n"); i++; diffs++ }
                    else -> { out.append("+ (B:${j + 1}) ${lb[j]}\n"); j++; diffs++ }
                }
            }
            if (diffs == 0) "The two files are identical."
            else {
                val body = out.toString().trimEnd()
                "$diffs lines differ (A=${env.fs.display(a.reqStr("path_a"))}, B=${env.fs.display(a.reqStr("path_b"))}; " +
                    "${body.length} characters of differences):\n" + LongContent.page(
                    label = "differences between '${env.fs.display(a.reqStr("path_a"))}' and '${env.fs.display(a.reqStr("path_b"))}'",
                    text = body,
                    continuation = ContinuationCall("compare_files"),
                    noScopeNote = "Compare narrower files, or read the differing line ranges with text_read.",
                )
            }
        },

        textTool(
            "txt.count", Risk.READ, "count_text",
            "Count the words, lines, characters and bytes of a text file.",
            schema { str("path", "File path.", required = true) },
        ) { env, a ->
            val text = env.fs.readText(a.reqStr("path"))
            val lines = TextDoc.parse(text).lines.size
            val words = text.split(Regex("\\s+")).count { it.isNotEmpty() }
            "File '${env.fs.display(a.reqStr("path"))}': $lines lines, $words words, ${text.length} characters, ${text.toByteArray().size} bytes."
        },
    )


    /**
     * read_many under one shared content budget (audit item 4): a
     * manifest first — every requested file is complete, partial,
     * not delivered, or an error with its cause; none vanishes —
     * then the bodies. Partial and undelivered files are held
     * whole behind markers, readable through text_read from the
     * exact character where this send stopped.
     */
    private suspend fun readMany(env: ToolEnv, paths: List<String>): String {
        data class Loaded(val path: String, val text: String?, val error: String?)
        val loaded = paths.map { p ->
            try {
                val text = env.fs.readText(p)
                BrowserAuditLog.create(env.app).log(
                    "agent", "read_file",
                    mapOf(
                        "path" to env.fs.display(p),
                        "characters" to text.length.toString(),
                    ),
                )
                Loaded(p, text, null)
            } catch (e: ToolException) {
                Loaded(p, null, e.message ?: "could not be read")
            }
        }
        val lengths = loaded.map { it.text?.length ?: 0 }
        val allocated = allocateReadMany(lengths, LongContentPolicy.PAGE_CHARS)
        // Never split a surrogate pair at a file's stopping point.
        val shown = loaded.mapIndexed { i, file ->
            file.text?.let { LongContent.sliceEnd(it, 0, allocated[i]) } ?: 0
        }
        val manifest = StringBuilder()
        manifest.append(
            "Read ${paths.size} file(s) under a shared budget of about " +
                "${LongContentPolicy.PAGE_CHARS} characters of content:\n",
        )
        val bodies = StringBuilder()
        loaded.forEachIndexed { i, file ->
            val display = env.fs.display(file.path)
            when {
                file.error != null ->
                    manifest.append("- $display: ERROR — ${file.error}\n")
                file.text!!.length <= shown[i] ->
                    manifest.append(
                        "- $display: complete (${file.text.length} characters, " +
                            "${TextDoc.parse(file.text).lines.size} lines)\n",
                    )
                else -> {
                    val entry = LongContent.hold(
                        label = "file '$display'",
                        text = file.text,
                        continuation = ContinuationCall("text_read", "\"action\":\"read\","),
                        untrusted = UntrustedKind.FILE,
                    )
                    val state = if (shown[i] == 0) "not delivered" else "partial"
                    manifest.append(
                        "- $display: $state (shown ${shown[i]} of ${file.text.length} " +
                            "characters, ${TextDoc.parse(file.text).lines.size} lines" +
                            if (entry != null) {
                                "; to read on, " + entry.continuation.render(entry.marker, shown[i])
                            } else {
                                "; the app could not hold the rest (no conversation " +
                                    "scope) — read this file on its own with text_read"
                            } + ")\n",
                    )
                }
            }
            if (file.text != null && (shown[i] > 0 || file.text.isEmpty())) {
                if (bodies.isNotEmpty()) bodies.append("\n\n")
                bodies.append("===== $display =====\n")
                bodies.append(
                    if (file.text.isEmpty()) "(empty file)"
                    else UntrustedContent.wrap(
                        UntrustedKind.FILE, file.text.substring(0, shown[i]),
                    ),
                )
                if (shown[i] < file.text.length) {
                    bodies.append(
                        "\n[Partial file: characters 1–${shown[i]} of " +
                            "${file.text.length} shown; see the manifest marker to read on.]",
                    )
                }
            }
        }
        val head = manifest.toString().trimEnd()
        return if (bodies.isEmpty()) head else head + "\n\n" + bodies.toString()
    }

    /**
     * Share one content budget across files: equal shares with
     * redistribution, so small files complete and one huge file
     * cannot crowd out the rest. Order is preserved in the result.
     */
    internal fun allocateReadMany(lengths: List<Int>, budget: Int): List<Int> {
        val shown = IntArray(lengths.size)
        var remaining = budget.coerceAtLeast(0)
        var open = lengths.indices.filter { lengths[it] > 0 }.toMutableList()
        while (remaining > 0 && open.isNotEmpty()) {
            val share = maxOf(1, remaining / open.size)
            val next = mutableListOf<Int>()
            var spent = 0
            for (i in open) {
                val give = minOf(share, lengths[i] - shown[i], remaining - spent)
                if (give > 0) {
                    shown[i] += give
                    spent += give
                }
                if (shown[i] < lengths[i]) next += i
            }
            remaining -= spent
            if (spent == 0) break
            open = next
        }
        return shown.toList()
    }

    private fun findReplaceMany(env: ToolEnv, a: JsonObject, forceDry: Boolean): String {
        val find = a.reqStr("find")
        val replace = a.str("replace") ?: throw ToolException("Missing parameter 'replace'.")
        if (find.isEmpty()) throw ToolException("'find' must not be empty.")
        val dry = forceDry || a.bool("dry_run") == true
        val caseSensitive = a.bool("case_sensitive") ?: true
        val useRegex = a.bool("regex") == true
        val rx = try {
            Regex(if (useRegex) find else Regex.escape(find), if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
        } catch (e: Exception) {
            throw ToolException("Invalid regular expression: ${e.message}")
        }
        val targets = mutableListOf<String>()
        val explicit = a.strList("paths").orEmpty()
        if (explicit.isNotEmpty()) {
            targets.addAll(explicit)
        } else {
            val dirPath = a.str("directory") ?: throw ToolException("Either 'paths' or 'directory' is required.")
            val fileRx = a.str("file_pattern")?.takeIf { it.isNotBlank() }?.let { globToRegex(it) }
            val base = env.fs.segments(dirPath).joinToString("/")
            env.fs.walk(env.fs.dirFor(dirPath), base, Int.MAX_VALUE) { d, p, _ ->
                env.fs.stopIfCancelled()
                if (!env.fs.isDir(d) && (fileRx == null || fileRx.matches(env.fs.nameOf(d))) && env.fs.isTextFile(d)) targets.add(p)
                targets.size < 2000
            }
        }
        if (targets.isEmpty()) return "No files to process."
        val report = StringBuilder()
        var totalHits = 0
        var changedFiles = 0
        for (p in targets) {
            try {
                val text = env.fs.readText(p)
                val hits = rx.findAll(text).count()
                if (hits > 0) {
                    totalHits += hits
                    changedFiles++
                    report.append("• ${env.fs.display(p)}: $hits match(es)\n")
                    if (!dry) env.fs.writeText(p, if (useRegex) rx.replace(text, replace) else rx.replace(text, java.util.regex.Matcher.quoteReplacement(replace)))
                }
            } catch (e: ToolException) {
                report.append("• ${env.fs.display(p)}: skipped (${e.message})\n")
            }
        }
        val head = if (dry) "PREVIEW: would replace $totalHits occurrence(s) in $changedFiles/${targets.size} files." else "Replaced $totalHits occurrence(s) in $changedFiles/${targets.size} files."
        return head + "\n" + report.toString().trimEnd()
    }
}
