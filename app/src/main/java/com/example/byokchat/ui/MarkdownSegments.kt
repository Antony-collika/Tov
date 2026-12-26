package com.example.byokchat.ui

sealed interface MdSegment {
    data class Text(val markdown: String) : MdSegment

    data class Code(val language: String, val code: String, val closed: Boolean) : MdSegment

    data class Html(val html: String, val closed: Boolean) : MdSegment

    data class Table(val markdown: String) : MdSegment

    data class Image(val url: String) : MdSegment
}

const val MAX_TABLE_ROWS = 50

fun capTableRows(markdown: String, maxRows: Int = MAX_TABLE_ROWS): Pair<String, Int> {
    val lines = markdown.lines()
    if (lines.size <= 2) return markdown to 0
    val rows = lines.drop(2).filter { it.isNotBlank() }
    if (rows.size <= maxRows) return markdown to rows.size
    return (lines.take(2) + rows.take(maxRows)).joinToString("\n") to rows.size
}

private val OPEN_FENCE = Regex("^\\s*(`{3,})([^`]*)$")
private val CLOSE_FENCE = Regex("^\\s*(`{3,})\\s*$")
private val WHITESPACE = Regex("\\s+")
private const val FENCE_MARK = "```"

fun parseMarkdownSegments(src: String): List<MdSegment> {
    val lines = src.replace("\r", "").split("\n")
    val out = ArrayList<MdSegment>()
    val text = ArrayList<String>()

    fun flushText() {
        if (text.isNotEmpty()) {
            val t = text.joinToString("\n")
            if (t.isNotBlank()) out.add(MdSegment.Text(t))
            text.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val open = if (lines[i].contains(FENCE_MARK)) OPEN_FENCE.matchEntire(lines[i]) else null
        if (open == null) {
            text.add(lines[i])
            i++
            continue
        }
        flushText()
        val fenceLen = open.groupValues[1].length
        val language = open.groupValues[2].trim().split(WHITESPACE).firstOrNull().orEmpty().lowercase()
        val body = ArrayList<String>()
        var closed = false
        i++
        while (i < lines.size) {
            val line = lines[i]
            val close = if (line.contains(FENCE_MARK)) CLOSE_FENCE.matchEntire(line) else null
            i++
            if (close != null && close.groupValues[1].length >= fenceLen) {
                closed = true
                break
            }
            body.add(line)
        }
        if (!closed && body.isNotEmpty() && body[body.size - 1].isEmpty()) body.removeAt(body.size - 1)
        if (language == "html") out.add(MdSegment.Html(body.joinToString("\n"), closed))
        else out.add(MdSegment.Code(language, body.joinToString("\n"), closed))
    }
    flushText()
    return out.flatMap { seg ->
        if (seg is MdSegment.Text) splitRawHtmlInText(seg.markdown).flatMap { s ->
            if (s is MdSegment.Text) splitImagesInText(s.markdown) else listOf(s)
        }.flatMap { s ->
            if (s is MdSegment.Text) splitTablesInText(s.markdown) else listOf(s)
        } else listOf(seg)
    }
}

private val BLOCK_HTML_TAGS = listOf(
    "div", "section", "article", "header", "footer", "main",
    "aside", "nav", "figure", "form", "table", "p",
)

private val BLOCK_HTML_OPEN_RX = Regex(
    "^\\s*<(${BLOCK_HTML_TAGS.joinToString("|")})(\\s[^>]*)?/?>",
    RegexOption.IGNORE_CASE,
)

private fun countBlockTagDelta(line: String, tag: String): Int {
    val rx = Regex("<(/?)$tag\\b[^>]*>", RegexOption.IGNORE_CASE)
    var delta = 0
    for (m in rx.findAll(line)) {
        val value = m.value
        if (value.startsWith("</")) delta--
        else if (!value.endsWith("/>")) delta++
    }
    return delta
}

private fun splitRawHtmlInText(text: String): List<MdSegment> {
    val lines = text.split("\n")
    val out = ArrayList<MdSegment>()
    val buf = ArrayList<String>()
    fun flushText() {
        if (buf.isNotEmpty()) {
            val t = buf.joinToString("\n")
            if (t.isNotBlank()) out.add(MdSegment.Text(t))
            buf.clear()
        }
    }
    var i = 0
    while (i < lines.size) {
        val open = BLOCK_HTML_OPEN_RX.find(lines[i])
        if (open == null) {
            buf.add(lines[i])
            i++
            continue
        }
        val tag = open.groupValues[1].lowercase()
        flushText()
        val block = ArrayList<String>()
        var depth = 0
        var closed = false
        while (i < lines.size) {
            val line = lines[i]
            block.add(line)
            depth += countBlockTagDelta(line, tag)
            i++
            if (depth <= 0) {
                closed = true
                break
            }
        }
        if (!closed && block.isNotEmpty() && block.last().isEmpty()) block.removeAt(block.size - 1)
        out.add(MdSegment.Html(block.joinToString("\n"), closed))
    }
    flushText()
    return out
}

private val TABLE_SEPARATOR_RX = Regex("^\\s*\\|(\\s*:?-+:?\\s*\\|)+\\s*$")

private fun isPipeLine(line: String): Boolean {
    val t = line.trim()
    return t.startsWith("|") && t.count { it == '|' } >= 2
}

private fun splitTablesInText(text: String): List<MdSegment> {
    val lines = text.split("\n")
    val out = ArrayList<MdSegment>()
    val buf = ArrayList<String>()
    fun flushText() {
        if (buf.isNotEmpty()) {
            val t = buf.joinToString("\n")
            if (t.isNotBlank()) out.add(MdSegment.Text(t))
            buf.clear()
        }
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        if (isPipeLine(line) && i + 1 < lines.size && TABLE_SEPARATOR_RX.matches(lines[i + 1])) {
            flushText()
            val table = ArrayList<String>()
            table.add(line)
            table.add(lines[i + 1])
            i += 2
            while (i < lines.size && isPipeLine(lines[i])) {
                table.add(lines[i])
                i++
            }
            out.add(MdSegment.Table(table.joinToString("\n")))
            continue
        }
        buf.add(line)
        i++
    }
    flushText()
    return out
}

private val MD_IMAGE_RX = Regex("!\\[[^\\]\n]*\\]\\(\\s*([^\\s)]+)[^)]*\\)")
private val MD_LINK_RX = Regex("\\[[^\\]\n]*\\]\\(\\s*[^\\s)]+[^)]*\\)")
private val BARE_URL_RX = Regex("https?://[^\\s<>\"')]+")
private val INLINE_CODE_RX = Regex("`[^`\\n]*`")
private val IMAGE_EXT_RX = Regex("\\.(jpe?g|png|gif|webp)([?#].*)?$", RegexOption.IGNORE_CASE)

private fun isImageUrl(url: String): Boolean = IMAGE_EXT_RX.containsMatchIn(url)

private fun splitImagesInText(text: String): List<MdSegment> {
    val out = ArrayList<MdSegment>()
    val buf = StringBuilder()
    fun flushText() {
        if (buf.isNotBlank()) out.add(MdSegment.Text(buf.toString()))
        buf.clear()
    }
    var pos = 0
    while (pos < text.length) {
        val next = listOfNotNull(
            INLINE_CODE_RX.find(text, pos)?.let { "code" to it },
            MD_IMAGE_RX.find(text, pos)?.let { "image" to it },
            MD_LINK_RX.find(text, pos)?.let { "link" to it },
            BARE_URL_RX.find(text, pos)?.let { "bare" to it },
        ).minByOrNull { it.second.range.first } ?: break
        val (kind, m) = next
        when (kind) {
            "code", "link" -> {
                buf.append(text, pos, m.range.last + 1)
                pos = m.range.last + 1
            }
            "image" -> {
                buf.append(text, pos, m.range.first)
                flushText()
                out.add(MdSegment.Image(m.groupValues[1]))
                pos = m.range.last + 1
            }
            "bare" -> {
                val raw = m.value
                val url = raw.trimEnd('.', ',', ';', ':', '!', '?')
                if (isImageUrl(url)) {
                    buf.append(text, pos, m.range.first + url.length)
                    flushText()
                    out.add(MdSegment.Image(url))
                    buf.append(raw.substring(url.length))
                    pos = m.range.last + 1
                } else {
                    buf.append(text, pos, m.range.last + 1)
                    pos = m.range.last + 1
                }
            }
        }
    }
    buf.append(text, pos, text.length)
    flushText()
    return out
}
