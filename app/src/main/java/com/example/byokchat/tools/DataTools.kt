package com.example.byokchat.tools

import kotlinx.serialization.json.*
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import java.util.Locale

/** Như [textTool] nhưng cho nhóm xử lý dữ liệu (tách khỏi TEXT, 09/12/2026). */
fun dataTool(
    uid: String,
    risk: Risk,
    name: String,
    description: String,
    schema: JsonObject,
    preview: (suspend (ToolEnv, JsonObject) -> String)? = null,
    run: suspend (ToolEnv, JsonObject) -> String,
) = Tool(uid, ToolGroup.DATA, risk, name, description, schema, needsWorkspace = true, previewFn = preview, run = run)

/** Bộ đọc/ghi CSV có xử lý dấu ngoặc kép. */
object Csv {
    fun detectDelimiter(text: String): Char {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return ','
        return listOf(',', ';', '\t', '|').maxByOrNull { d -> first.count { it == d } }
            ?.takeIf { d -> first.contains(d) } ?: ','
    }

    fun parse(text: String, delim: Char): MutableList<MutableList<String>> {
        val rows = mutableListOf<MutableList<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        var any = false
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else inQuotes = false
                } else cell.append(c)
            } else when {
                c == '"' -> { inQuotes = true; any = true }
                c == delim -> { row.add(cell.toString()); cell.clear(); any = true }
                c == '\r' -> {}
                c == '\n' -> {
                    if (any || cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
                    row = mutableListOf(); cell.clear(); any = false
                }
                else -> { cell.append(c); any = true }
            }
            i++
        }
        if (any || cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }

    fun render(rows: List<List<String>>, delim: Char, eol: String): String =
        rows.joinToString(eol) { r -> r.joinToString(delim.toString()) { quote(it, delim) } } + eol

    private fun quote(s: String, delim: Char): String =
        if (s.contains(delim) || s.contains('"') || s.contains('\n') || s.contains('\r')) "\"" + s.replace("\"", "\"\"") + "\"" else s
}

private class CsvFile(val rows: MutableList<MutableList<String>>, val delim: Char, val eol: String) {
    val header: List<String> get() = rows.firstOrNull() ?: emptyList()
    val data: List<List<String>> get() = if (rows.size > 1) rows.subList(1, rows.size) else emptyList()

    fun colIndex(col: String): Int {
        col.toIntOrNull()?.let { if (it in 1..header.size) return it - 1 }
        val i = header.indexOfFirst { it.equals(col.trim(), ignoreCase = true) }
        if (i < 0) throw ToolException("No column '$col'. Available columns: ${header.joinToString(", ")}")
        return i
    }

    fun save(env: ToolEnv, path: String) = env.fs.writeText(path, Csv.render(rows, delim, eol))
}

private fun loadCsv(env: ToolEnv, path: String, delimArg: String?): CsvFile {
    val text = env.fs.readText(path)
    val delim = delimArg?.let { if (it == "\\t" || it.equals("tab", true)) '\t' else it.firstOrNull() } ?: Csv.detectDelimiter(text)
    val rows = Csv.parse(text, delim)
    if (rows.isEmpty()) throw ToolException("CSV file '${env.fs.display(path)}' is empty.")
    return CsvFile(rows, delim, if (text.contains("\r\n")) "\r\n" else "\n")
}

private fun table(header: List<String>, rows: List<Pair<Int, List<String>>>): String {
    val sb = StringBuilder("# | " + header.joinToString(" | ") + "\n")
    rows.forEach { (n, r) -> sb.append("$n | ").append(header.indices.joinToString(" | ") { r.getOrElse(it) { "" }.replace("\n", "⏎") }).append('\n') }
    return sb.toString().trimEnd()
}

private fun fmtNum(d: Double): String =
    if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else String.format(Locale.US, "%.6g", d).trimEnd('0').trimEnd('.')

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private val jsonPretty = Json { prettyPrint = true; prettyPrintIndent = "  " }

// ----- Đường dẫn JSON: a.b[0].c -----
private fun jsonTokens(path: String): List<Any> {
    val out = mutableListOf<Any>()
    val p = path.trim().removePrefix("$").removePrefix(".")
    if (p.isEmpty()) return out
    val rx = Regex("""([^.\[\]]+)|\[(\d+)]""")
    for (m in rx.findAll(p)) {
        val key = m.groupValues[1]
        if (key.isNotEmpty()) out.add(key) else out.add(m.groupValues[2].toInt())
    }
    return out
}

private fun jsonGet(root: JsonElement, tokens: List<Any>): JsonElement {
    var cur = root
    for (t in tokens) {
        cur = when {
            t is String && cur is JsonObject -> cur[t] ?: throw ToolException("No key '$t'.")
            t is Int && cur is JsonArray -> cur.getOrNull(t) ?: throw ToolException("Index [$t] is beyond the array length (${cur.size}).")
            else -> throw ToolException("Cannot access '$t' in a value of type ${cur::class.simpleName}.")
        }
    }
    return cur
}

private fun jsonSet(cur: JsonElement?, tokens: List<Any>, idx: Int, value: JsonElement): JsonElement {
    if (idx == tokens.size) return value
    val t = tokens[idx]
    return when (t) {
        is String -> {
            val obj = (cur as? JsonObject) ?: if (cur == null || cur is JsonNull) JsonObject(emptyMap()) else throw ToolException("'${tokens.take(idx).joinToString(".")}' is not an object, so key '$t' cannot be set.")
            JsonObject(obj + (t to jsonSet(obj[t], tokens, idx + 1, value)))
        }
        else -> {
            val i = t as Int
            val arr = (cur as? JsonArray) ?: if (cur == null || cur is JsonNull) JsonArray(emptyList()) else throw ToolException("The value at this position is not an array, so index [$i] cannot be used.")
            if (i > arr.size) throw ToolException("Index [$i] is beyond the array length (${arr.size}).")
            val list = arr.toMutableList()
            if (i == list.size) list.add(jsonSet(null, tokens, idx + 1, value)) else list[i] = jsonSet(list[i], tokens, idx + 1, value)
            JsonArray(list)
        }
    }
}

private fun parseJson(text: String, label: String): JsonElement =
    try {
        Json.parseToJsonElement(text)
    } catch (e: Exception) {
        throw ToolException("Invalid JSON in '$label': ${e.message?.lineSequence()?.firstOrNull()}")
    }

private const val CSV_NOTE = "The first row is the column header. A column can be given by name or by position (1-based). Data row numbers start at 1 (the header row is not counted)."

/** Nhóm 2 (phần dữ liệu): CSV, JSON, chuyển đổi định dạng. */
object DataTools {
    fun build(): List<Tool> {
        val members = memberTools()
        fun member(uid: String) = members.first { it.uid == uid }
        return listOf(
            groupedTool(
                uid = "csv.analyze",
                example = "{\"action\":\"read\",\"path\":\"folder_01/a.csv\"}",
                group = ToolGroup.DATA,
                name = "csv_analyze",
                description = "Look at a CSV file without changing it. " +
                    "Pick exactly one action: " +
                    "read shows rows as a table (needs path; offset skips data rows, limit caps how many show, delimiter overrides auto-detection); " +
                    "filter shows rows matching a condition on one column (needs path, column and op; value is the comparison value, not needed for empty/not_empty); " +
                    "sort shows rows sorted by one column (needs path and column; descending reverses; the file itself is NOT modified); " +
                    "stats summarizes columns — count/min/max/sum/average for numeric columns, distinct count and most common values for text (needs path; column empty covers every column). " +
                    "Row results page by offset and limit, and long output is sent about 20,000 characters at a time with a marker to read on. " +
                    "To change CSV data, use csv_edit instead. " + CSV_NOTE,
                schema = schema {
                    str("action", "Which action to run: read, filter, sort or stats.", required = true,
                        enum = listOf("read", "filter", "sort", "stats"))
                    str("path", "CSV file path.")
                    int("offset", "read/filter/sort: skip this many rows of the result (default 0); use the next offset a partial result names. With marker, the character offset instead.")
                    int("limit", "read/filter/sort: maximum number of rows to show (default 50).")
                    str("marker", "Marker from a partial result, to read the held remainder.")
                    str("delimiter", "read: delimiter character (default: auto-detect).")
                    str("column", "filter/sort: column name or position. stats: column name or position (empty = all columns).")
                    str("op", "filter: comparison operator.", enum = listOf("eq", "ne", "contains", "gt", "ge", "lt", "le", "starts_with", "ends_with", "empty", "not_empty"))
                    str("value", "filter: value to compare with (not needed for empty/not_empty).")
                    bool("descending", "sort: sort descending (default false).")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("csv.read").asAction("read", listOf("path"),
                        setOf("path", "offset", "limit", "delimiter", "marker")),
                    member("csv.filter").asAction("filter", listOf("path", "column", "op"),
                        setOf("path", "column", "op", "value", "limit", "offset", "marker")),
                    member("csv.sort").asAction("sort", listOf("path", "column"),
                        setOf("path", "column", "descending", "limit", "offset", "marker")),
                    member("csv.stats").asAction("stats", listOf("path"),
                        setOf("path", "column", "marker", "offset")),
                ),
            ),
            groupedTool(
                uid = "csv.edit",
                example = "{\"action\":\"add_row\",\"path\":\"folder_01/a.csv\",\"values\":[\"a\",\"b\"]}",
                group = ToolGroup.DATA,
                name = "csv_edit",
                description = "Change the data in a CSV file. " +
                    "Pick exactly one action: " +
                    "add_row appends one row at the end (needs path and values, the cell values in column order); " +
                    "set_cell edits one existing cell (needs path, row, column and value; row counts data rows from 1, the header is not counted). " +
                    "To only look at CSV data, use csv_analyze instead. " + CSV_NOTE,
                schema = schema {
                    str("action", "Which action to run: add_row or set_cell.", required = true,
                        enum = listOf("add_row", "set_cell"))
                    str("path", "CSV file path.")
                    strArray("values", "add_row: cell values in column order.")
                    int("row", "set_cell: data row number (1-based, header not counted).")
                    str("column", "set_cell: column name or position.")
                    str("value", "set_cell: new value for the cell.")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("csv.append_row").asAction("add_row", listOf("path", "values")),
                    member("csv.update_cell").asAction("set_cell", listOf("path", "row", "column", "value")),
                ),
            ),
            groupedTool(
                uid = "json.read",
                example = "{\"action\":\"get\",\"path\":\"folder_01/a.json\",\"pointer\":\"a.b\"}",
                group = ToolGroup.DATA,
                name = "json_read",
                description = "Inspect a JSON file. " +
                    "Pick exactly one action: " +
                    "validate checks whether the file is valid JSON and reports the root kind (needs path); " +
                    "get returns one value by key path such as 'users[0].name', or the whole document when pointer is empty (needs path); " +
                    "format pretty-prints the file with 2-space indentation and OVERWRITES it in place (needs path) — it is the only action here that changes the file. " +
                    "Long values are sent about 20,000 characters at a time with a marker to read on. " +
                    "To change a value, use json_set instead.",
                schema = schema {
                    str("action", "Which action to run: validate, format or get.", required = true,
                        enum = listOf("validate", "format", "get"))
                    str("path", "JSON file path.")
                    str("pointer", "get: key path, e.g. 'a.b[2].c'. Empty returns the whole document.")
                    str("marker", "get: marker from a partial result, to read the held remainder.")
                    int("offset", "get: with marker, the character offset the partial result named.")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("json.validate").asAction("validate", listOf("path")),
                    member("json.format").asAction("format", listOf("path")),
                    member("json.get").asAction("get", listOf("path"), setOf("path", "pointer", "marker", "offset")),
                ),
            ),
            member("json.set"),
            groupedTool(
                uid = "convert.format",
                example = "{\"action\":\"csv_to_json\",\"path\":\"folder_01/a.csv\"}",
                group = ToolGroup.DATA,
                name = "convert_format",
                description = "Convert a file from one format to another; the action name is the direction. " +
                    "Pick exactly one action: " +
                    "csv_to_json turns a CSV file into a JSON array of objects (keys from the header row, all values strings); " +
                    "json_to_csv turns a JSON array of flat objects into a CSV file; " +
                    "markdown_to_html turns a Markdown file into a complete HTML page (tables and strikethrough supported). " +
                    "Every action needs path (the source file); output_path is optional and defaults to the same name with the new extension. " +
                    "The source file is left unchanged.",
                schema = schema {
                    str("action", "Which conversion to run: csv_to_json, json_to_csv or markdown_to_html.",
                        required = true,
                        enum = listOf("csv_to_json", "json_to_csv", "markdown_to_html"))
                    str("path", "Source file path.")
                    str("output_path", "Output file path (default: same name with the new extension).")
                },
                needsWorkspace = true,
                actions = listOf(
                    member("convert.csv_to_json").asAction("csv_to_json", listOf("path"),
                        setOf("path", "output_path")),
                    member("convert.json_to_csv").asAction("json_to_csv", listOf("path"),
                        setOf("path", "output_path")),
                    member("convert.md_to_html").asAction("markdown_to_html", listOf("path"),
                        setOf("path", "output_path")),
                ),
            ),
        )
    }

    private fun memberTools(): List<Tool> = listOf(
        dataTool("csv.read", Risk.READ, "csv_read", "Read a CSV file as a table. $CSV_NOTE",
            schema {
                str("path", "CSV file path.", required = true)
                int("offset", "Skip this many data rows from the start (default 0).")
                int("limit", "Maximum number of data rows (default 50).")
                str("delimiter", "Delimiter character (default: auto-detect).")
            }) { env, a ->
            LongContent.markerPage(a)?.let { return@dataTool it }
            val f = loadCsv(env, a.reqStr("path"), a.str("delimiter"))
            val off = itemOffset(a)
            if (off > f.data.size) throw ToolException(
                "Offset $off is beyond the ${f.data.size} data rows in '${env.fs.display(a.reqStr("path"))}'.",
            )
            val lim = (a.int("limit") ?: 50).coerceIn(1, 500)
            val slice = f.data.drop(off).take(lim).mapIndexed { i, r -> (off + i + 1) to r }
            val next = off + slice.size
            val header = "CSV '${env.fs.display(a.reqStr("path"))}': ${f.header.size} columns " +
                "(${f.header.joinToString(", ")}), ${f.data.size} data rows; " +
                "showing rows ${if (slice.isEmpty()) "none" else "${off + 1}–$next"}" +
                if (next < f.data.size) "; call csv_analyze action 'read' with offset=$next for the rest." else " (complete)."
            header + "\n" + LongContent.page(
                label = "CSV rows of '${env.fs.display(a.reqStr("path"))}'",
                text = table(f.header, slice),
                continuation = ContinuationCall("csv_analyze", "\"action\":\"read\","),
                noScopeNote = "Call csv_analyze with a smaller limit and the next offset.",
            )
        },

        dataTool("csv.filter", Risk.READ, "csv_filter", "Filter CSV rows by a condition on one column. $CSV_NOTE",
            schema {
                str("path", "CSV file path.", required = true)
                str("column", "Column name or position.", required = true)
                str("op", "Comparison operator.", required = true, enum = listOf("eq", "ne", "contains", "gt", "ge", "lt", "le", "starts_with", "ends_with", "empty", "not_empty"))
                str("value", "Value to compare with (not needed for empty/not_empty).")
                int("limit", "Maximum number of result rows (default 50).")
                int("offset", "Skip this many matching rows (default 0).")
                str("marker", "Marker from a partial result, to read the held remainder.")
            }) { env, a ->
            LongContent.markerPage(a)?.let { return@dataTool it }
            val f = loadCsv(env, a.reqStr("path"), null)
            val ci = f.colIndex(a.reqStr("column"))
            val op = a.reqStr("op")
            val v = a.str("value").orEmpty()
            val vn = v.replace(",", ".").toDoubleOrNull()
            val lim = (a.int("limit") ?: 50).coerceIn(1, 500)
            val matches = f.data.mapIndexed { i, r -> (i + 1) to r }.filter { (_, r) ->
                val cell = r.getOrElse(ci) { "" }
                val cn = cell.replace(",", ".").toDoubleOrNull()
                fun cmp(): Int? = if (cn != null && vn != null) cn.compareTo(vn) else if (op in setOf("gt", "ge", "lt", "le")) cell.compareTo(v) else null
                when (op) {
                    "eq" -> if (cn != null && vn != null) cn == vn else cell.equals(v, true)
                    "ne" -> if (cn != null && vn != null) cn != vn else !cell.equals(v, true)
                    "contains" -> cell.contains(v, true)
                    "starts_with" -> cell.startsWith(v, true)
                    "ends_with" -> cell.endsWith(v, true)
                    "empty" -> cell.isBlank()
                    "not_empty" -> cell.isNotBlank()
                    "gt" -> (cmp() ?: 0) > 0
                    "ge" -> (cmp() ?: 0) >= 0
                    "lt" -> (cmp() ?: 0) < 0
                    "le" -> (cmp() ?: 0) <= 0
                    else -> throw ToolException("Invalid operator '$op'.")
                }
            }
            val off = itemOffset(a)
            if (off > matches.size) throw ToolException(
                "Offset $off is beyond the ${matches.size} matching rows.",
            )
            val slice = matches.drop(off).take(lim)
            val next = off + slice.size
            val header = "${matches.size} rows match in '${env.fs.display(a.reqStr("path"))}' " +
                "(${f.data.size} data rows, ${f.header.size} columns); " +
                "showing matches ${if (slice.isEmpty()) "none" else "${off + 1}–$next"}" +
                if (next < matches.size) "; call csv_analyze action 'filter' with offset=$next for the rest." else " (complete)."
            header + "\n" + LongContent.page(
                label = "CSV filter matches in '${env.fs.display(a.reqStr("path"))}'",
                text = table(f.header, slice),
                continuation = ContinuationCall("csv_analyze", "\"action\":\"filter\","),
                noScopeNote = "Call csv_analyze with a smaller limit and the next offset.",
            )
        },

        dataTool("csv.sort", Risk.READ, "csv_sort", "Sort CSV rows by one column and show the result (does NOT modify the file). Columns containing only numbers are sorted numerically. $CSV_NOTE",
            schema {
                str("path", "CSV file path.", required = true)
                str("column", "Column name or position.", required = true)
                bool("descending", "Sort descending (default false).")
                int("limit", "Number of rows to show (default 50).")
                int("offset", "Skip this many sorted rows (default 0).")
                str("marker", "Marker from a partial result, to read the held remainder.")
            }) { env, a ->
            LongContent.markerPage(a)?.let { return@dataTool it }
            val f = loadCsv(env, a.reqStr("path"), null)
            val ci = f.colIndex(a.reqStr("column"))
            val numeric = f.data.all { r -> r.getOrElse(ci) { "" }.let { it.isBlank() || it.replace(",", ".").toDoubleOrNull() != null } }
            val indexed = f.data.mapIndexed { i, r -> (i + 1) to r }
            var sorted = if (numeric) indexed.sortedBy { (_, r) -> r.getOrElse(ci) { "" }.replace(",", ".").toDoubleOrNull() ?: Double.NEGATIVE_INFINITY }
            else indexed.sortedBy { (_, r) -> r.getOrElse(ci) { "" }.lowercase() }
            if (a.bool("descending") == true) sorted = sorted.reversed()
            val lim = (a.int("limit") ?: 50).coerceIn(1, 500)
            val off = itemOffset(a)
            if (off > sorted.size) throw ToolException(
                "Offset $off is beyond the ${sorted.size} data rows.",
            )
            val slice = sorted.drop(off).take(lim)
            val next = off + slice.size
            val header = "Sorted by '${f.header[ci]}' (${if (numeric) "numeric" else "text"}, " +
                "${if (a.bool("descending") == true) "descending" else "ascending"}) in " +
                "'${env.fs.display(a.reqStr("path"))}': ${sorted.size} data rows; " +
                "showing sorted rows ${if (slice.isEmpty()) "none" else "${off + 1}–$next"}" +
                (if (next < sorted.size) "; call csv_analyze action 'sort' with offset=$next for the rest." else " (complete).") +
                " Column # is the original row number."
            header + "\n" + LongContent.page(
                label = "CSV sorted rows of '${env.fs.display(a.reqStr("path"))}'",
                text = table(f.header, slice),
                continuation = ContinuationCall("csv_analyze", "\"action\":\"sort\","),
                noScopeNote = "Call csv_analyze with a smaller limit and the next offset.",
            )
        },

        dataTool("csv.stats", Risk.READ, "csv_stats", "CSV statistics: for numeric columns gives count/min/max/sum/average, for text columns gives the number of distinct values and the most common ones. Leave 'column' empty to cover every column. $CSV_NOTE",
            schema {
                str("path", "CSV file path.", required = true)
                str("column", "Column name or position (empty = all columns).")
                str("marker", "Marker from a partial result, to read the held remainder.")
                int("offset", "With marker, the character offset the partial result named.")
            }) { env, a ->
            LongContent.markerPage(a)?.let { return@dataTool it }
            val f = loadCsv(env, a.reqStr("path"), null)
            val cols = a.str("column")?.let { listOf(f.colIndex(it)) } ?: f.header.indices.toList()
            val sb = StringBuilder("CSV '${env.fs.display(a.reqStr("path"))}': ${f.data.size} rows, ${f.header.size} columns\n")
            for (ci in cols) {
                val vals = f.data.map { it.getOrElse(ci) { "" } }
                val nonEmpty = vals.filter { it.isNotBlank() }
                val nums = nonEmpty.mapNotNull { it.replace(",", ".").toDoubleOrNull() }
                sb.append("\n[${f.header[ci]}] values: ${nonEmpty.size}, empty: ${vals.size - nonEmpty.size}, distinct: ${nonEmpty.toSet().size}\n")
                if (nonEmpty.isNotEmpty() && nums.size == nonEmpty.size) {
                    sb.append("  numeric: min ${fmtNum(nums.min())}, max ${fmtNum(nums.max())}, sum ${fmtNum(nums.sum())}, average ${fmtNum(nums.average())}\n")
                } else if (nonEmpty.isNotEmpty()) {
                    val top = nonEmpty.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)
                    sb.append("  most common: " + top.joinToString("; ") { "${it.key} (${it.value})" } + "\n")
                }
            }
            val body = sb.toString().trimEnd()
            val head = body.lineSequence().firstOrNull().orEmpty()
            head + "\n" + LongContent.page(
                label = "CSV statistics for '${env.fs.display(a.reqStr("path"))}'",
                text = body.removePrefix(head).removePrefix("\n"),
                continuation = ContinuationCall("csv_analyze", "\"action\":\"stats\","),
                noScopeNote = "Ask for one column at a time to see the rest.",
            )
        },

        dataTool("csv.append_row", Risk.WRITE, "csv_add_row", "Append a row to the end of a CSV file. 'values' are the cell values in column order. $CSV_NOTE",
            schema {
                str("path", "CSV file path.", required = true)
                strArray("values", "Cell values in column order.", required = true)
            },
            preview = { env, a -> "Add row to '${env.fs.display(a.reqStr("path"))}':\n" + a.strList("values").orEmpty().joinToString(" | ") }) { env, a ->
            val f = loadCsv(env, a.reqStr("path"), null)
            val vals = a.strList("values").orEmpty().toMutableList()
            if (vals.size > f.header.size) throw ToolException("${vals.size} values were given but the file has only ${f.header.size} columns.")
            while (vals.size < f.header.size) vals.add("")
            f.rows.add(vals)
            f.save(env, a.reqStr("path"))
            "Added data row ${f.data.size} to '${env.fs.display(a.reqStr("path"))}'."
        },

        dataTool("csv.update_cell", Risk.WRITE, "csv_set_cell", "Edit one cell in a CSV file. $CSV_NOTE",
            schema {
                str("path", "CSV file path.", required = true)
                int("row", "Data row number (1-based, header not counted).", required = true)
                str("column", "Column name or position.", required = true)
                str("value", "New value.", required = true)
            },
            preview = { env, a ->
                val f = loadCsv(env, a.reqStr("path"), null)
                val r = a.int("row") ?: 0
                val ci = f.colIndex(a.reqStr("column"))
                val old = f.data.getOrNull(r - 1)?.getOrElse(ci) { "" } ?: "(no such row)"
                "Edit cell [row $r, column ${f.header[ci]}] of '${env.fs.display(a.reqStr("path"))}':\n$old  →  ${a.str("value").orEmpty()}"
            }) { env, a ->
            val f = loadCsv(env, a.reqStr("path"), null)
            val r = a.int("row") ?: throw ToolException("Missing parameter 'row'.")
            if (r < 1 || r > f.data.size) throw ToolException("Row $r does not exist (the file has ${f.data.size} data rows).")
            val ci = f.colIndex(a.reqStr("column"))
            val row = f.rows[r]
            while (row.size <= ci) row.add("")
            val old = row[ci]
            row[ci] = a.str("value").orEmpty()
            f.save(env, a.reqStr("path"))
            "Edited cell [row $r, column ${f.header[ci]}]: '$old' → '${row[ci]}'."
        },

        dataTool("json.validate", Risk.READ, "json_validate", "Check whether a file is valid JSON.",
            schema { str("path", "JSON file path.", required = true) }) { env, a ->
            val raw = env.fs.readText(a.reqStr("path"))
            val el = parseJson(raw, env.fs.display(a.reqStr("path")))
            val kind = when (el) { is JsonObject -> "object (${el.size} keys)"; is JsonArray -> "array (${el.size} elements)"; else -> "single value" }
            "Valid JSON in '${env.fs.display(a.reqStr("path"))}' (${raw.length} characters, " +
                "${raw.count { it == '\n' } + 1} lines). The root is $kind."
        },

        dataTool("json.format", Risk.WRITE, "json_format", "Reformat (pretty-print with 2-space indentation) a JSON file and overwrite it in place.",
            schema { str("path", "JSON file path.", required = true) },
            preview = { env, a -> "Reformat and overwrite '${env.fs.display(a.reqStr("path"))}'" }) { env, a ->
            val el = parseJson(env.fs.readText(a.reqStr("path")), env.fs.display(a.reqStr("path")))
            env.fs.writeText(a.reqStr("path"), jsonPretty.encodeToString(JsonElement.serializer(), el) + "\n")
            "Reformatted '${env.fs.display(a.reqStr("path"))}'."
        },

        dataTool("json.get", Risk.READ, "json_get", "Get a value from a JSON file by key path, e.g. 'users[0].name'. Leave empty to get the whole document.",
            schema {
                str("path", "JSON file path.", required = true)
                str("pointer", "Key path, e.g. 'a.b[2].c'.")
                str("marker", "Marker from a partial result, to read the held remainder.")
                int("offset", "With marker, the character offset the partial result named.")
            }) { env, a ->
            LongContent.markerPage(a)?.let { return@dataTool it }
            val raw = env.fs.readText(a.reqStr("path"))
            val root = parseJson(raw, env.fs.display(a.reqStr("path")))
            val pointer = a.str("pointer").orEmpty()
            val v = jsonGet(root, jsonTokens(pointer))
            val rendered = jsonPretty.encodeToString(JsonElement.serializer(), v)
            val kind = when (v) {
                is JsonObject -> "object (${v.size} keys)"
                is JsonArray -> "array (${v.size} elements)"
                else -> "single value"
            }
            val header = "JSON '${env.fs.display(a.reqStr("path"))}'" +
                (if (pointer.isBlank()) " (whole document)" else " at '$pointer'") +
                ": $kind, ${rendered.length} characters rendered " +
                "(file: ${raw.length} characters)."
            header + "\n" + LongContent.page(
                label = "JSON value in '${env.fs.display(a.reqStr("path"))}'" +
                    if (pointer.isBlank()) "" else " at '$pointer'",
                text = rendered,
                continuation = ContinuationCall("json_read", "\"action\":\"get\","),
                noScopeNote = "Get a narrower pointer to see the rest.",
            )
        },

        dataTool("json.set", Risk.WRITE, "json_set", "Set/edit a value in a JSON file by key path (missing keys are created). 'value_json' is the value as JSON, e.g. \"abc\" (with quotes), 42, true, {\"a\":1}. The file is written back with 2-space indentation.",
            schema {
                str("path", "JSON file path.", required = true)
                str("pointer", "Key path, e.g. 'a.b[2].c'.", required = true)
                str("value_json", "New value as JSON.", required = true)
            },
            preview = { env, a -> "Edit '${env.fs.display(a.reqStr("path"))}':\n${a.reqStr("pointer")} = ${a.reqStr("value_json").take(300)}" }) { env, a ->
            val path = a.reqStr("path")
            val root = parseJson(env.fs.readText(path), env.fs.display(path))
            val raw = a.reqStr("value_json")
            val value = runCatching { Json.parseToJsonElement(raw) }.getOrElse { JsonPrimitive(raw) }
            val tokens = jsonTokens(a.reqStr("pointer"))
            val updated = jsonSet(root, tokens, 0, value)
            env.fs.writeText(path, jsonPretty.encodeToString(JsonElement.serializer(), updated) + "\n")
            "Set '${a.reqStr("pointer")}' in '${env.fs.display(path)}'."
        },

        dataTool("convert.csv_to_json", Risk.WRITE, "csv_to_json", "Convert a CSV file into a JSON file (array of objects, keys taken from the header row, all values are strings).",
            schema {
                str("path", "Source CSV file.", required = true)
                str("output_path", "Output JSON file (default: same name with a .json extension).")
            },
            preview = { env, a -> "Convert '${env.fs.display(a.reqStr("path"))}' to JSON → '${env.fs.display(a.str("output_path") ?: a.reqStr("path").substringBeforeLast('.') + ".json")}'" }) { env, a ->
            val f = loadCsv(env, a.reqStr("path"), null)
            val arr = JsonArray(f.data.map { r -> JsonObject(f.header.indices.associate { f.header[it] to JsonPrimitive(r.getOrElse(it) { "" }) }) })
            val out = a.str("output_path") ?: (a.reqStr("path").substringBeforeLast('.') + ".json")
            env.fs.writeText(out, jsonPretty.encodeToString(JsonElement.serializer(), arr) + "\n")
            "Converted ${f.data.size} rows to '${env.fs.display(out)}'."
        },

        dataTool("convert.json_to_csv", Risk.WRITE, "json_to_csv", "Convert a JSON file (array of flat objects) into a CSV file.",
            schema {
                str("path", "Source JSON file.", required = true)
                str("output_path", "Output CSV file (default: same name with a .csv extension).")
            },
            preview = { env, a -> "Convert '${env.fs.display(a.reqStr("path"))}' to CSV → '${env.fs.display(a.str("output_path") ?: a.reqStr("path").substringBeforeLast('.') + ".csv")}'" }) { env, a ->
            val root = parseJson(env.fs.readText(a.reqStr("path")), env.fs.display(a.reqStr("path")))
            val arr = root as? JsonArray ?: throw ToolException("The JSON root must be an array of objects.")
            val objs = arr.map { it as? JsonObject ?: throw ToolException("Every element of the array must be an object.") }
            val keys = LinkedHashSet<String>().apply { objs.forEach { addAll(it.keys) } }.toList()
            fun cell(e: JsonElement?): String = when (e) {
                null, is JsonNull -> ""
                is JsonPrimitive -> e.content
                else -> e.toString()
            }
            val rows = mutableListOf<List<String>>(keys)
            objs.forEach { o -> rows.add(keys.map { cell(o[it]) }) }
            val out = a.str("output_path") ?: (a.reqStr("path").substringBeforeLast('.') + ".csv")
            env.fs.writeText(out, Csv.render(rows, ',', "\n"))
            "Converted ${objs.size} objects (${keys.size} columns) to '${env.fs.display(out)}'."
        },

        dataTool("convert.md_to_html", Risk.WRITE, "markdown_to_html", "Convert a Markdown file into a complete HTML page (supports tables and strikethrough).",
            schema {
                str("path", "Source Markdown file.", required = true)
                str("output_path", "Output HTML file (default: same name with a .html extension).")
            },
            preview = { env, a -> "Convert '${env.fs.display(a.reqStr("path"))}' to HTML → '${env.fs.display(a.str("output_path") ?: a.reqStr("path").substringBeforeLast('.') + ".html")}'" }) { env, a ->
            val md = env.fs.readText(a.reqStr("path"))
            val exts = listOf(TablesExtension.create(), StrikethroughExtension.create())
            val parser = Parser.builder().extensions(exts).build()
            val body = HtmlRenderer.builder().extensions(exts).build().render(parser.parse(md))
            val title = md.lineSequence().firstOrNull { it.startsWith("#") }?.trimStart('#', ' ') ?: a.reqStr("path").substringAfterLast('/')
            val html = "<!DOCTYPE html>\n<html lang=\"vi\">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>" +
                title.replace("<", "&lt;") + "</title>\n<style>body{font-family:sans-serif;max-width:780px;margin:2rem auto;padding:0 1rem;line-height:1.6}" +
                "pre,code{background:#f3f3f3;border-radius:4px}pre{padding:.8rem;overflow:auto}code{padding:.1rem .3rem}table{border-collapse:collapse}" +
                "td,th{border:1px solid #ccc;padding:.3rem .6rem}blockquote{border-left:4px solid #ccc;margin-left:0;padding-left:1rem;color:#555}</style>\n</head>\n<body>\n" +
                body + "</body>\n</html>\n"
            val out = a.str("output_path") ?: (a.reqStr("path").substringBeforeLast('.') + ".html")
            env.fs.writeText(out, html)
            "Created '${env.fs.display(out)}'."
        },
    )
}
