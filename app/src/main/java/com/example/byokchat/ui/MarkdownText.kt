package com.example.byokchat.ui

import android.content.Context
import android.graphics.Color as AColor
import android.text.Spannable
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.util.LruCache
import android.util.TypedValue
import android.view.MotionEvent
import android.widget.TextView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.byokchat.util.TextUtil
import io.noties.markwon.Markwon
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin
import io.noties.markwon.linkify.LinkifyPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Highlight(val query: String, val currentOccurrence: Int = -1)

val LocalMarkwon = staticCompositionLocalOf<Markwon?> { null }

fun createMarkwon(context: Context): Markwon {
    val textSizePx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, 16f, context.resources.displayMetrics,
    )
    return Markwon.builder(context)
        .usePlugin(StrikethroughPlugin.create())
        .usePlugin(TablePlugin.create(context))
        .usePlugin(TaskListPlugin.create(context))
        .usePlugin(LinkifyPlugin.create())
        .usePlugin(MarkwonInlineParserPlugin.create())
        .usePlugin(
            JLatexMathPlugin.create(
                textSizePx,
                object : JLatexMathPlugin.BuilderConfigure {
                    override fun configureBuilder(builder: JLatexMathPlugin.Builder) {
                        builder.inlinesEnabled(true)
                    }
                },
            ),
        )
        .build()
}

private const val LATEX_DELIM = "\$\$"

private val MATH_WORD_RX = Regex("\\b(sin|cos|tan|log|sqrt|frac|pi|theta|alpha|beta|sum|int|lim)\\b")

private fun isMathLike(inner: String): Boolean =
    inner.contains('\\') || inner.contains('^') || inner.contains('_') || inner.contains('{') ||
        (inner.length == 1 && inner[0].isLetter()) ||
        MATH_WORD_RX.containsMatchIn(inner)

private fun convertSingleDollarMath(text: String): String {
    if (!text.contains('$')) return text
    val out = StringBuilder()
    var i = 0
    while (i < text.length) {
        if (text.startsWith(LATEX_DELIM, i)) {
            out.append(LATEX_DELIM)
            i += 2
            continue
        }
        if (text[i] == '$' && i + 1 < text.length && !text[i + 1].isDigit() &&
            text[i + 1] != ' ' && text[i + 1] != '\n'
        ) {
            val close = text.indexOf('$', i + 1)
            if (close > i + 1 && close - i - 1 <= 200 &&
                (close + 1 >= text.length || text[close + 1] != '$')
            ) {
                val inner = text.substring(i + 1, close)
                if (!inner.contains('\n') && isMathLike(inner)) {
                    out.append(LATEX_DELIM).append(inner).append(LATEX_DELIM)
                    i = close + 1
                    continue
                }
            }
        }
        out.append(text[i])
        i++
    }
    return out.toString()
}

private fun normalizeLatex(markdown: String): String {
    if (!markdown.contains('$') && !markdown.contains('\\')) return markdown
    var text = markdown
    text = Regex("""\\\((.+?)\\\)""", RegexOption.DOT_MATCHES_ALL)
        .replace(text) { LATEX_DELIM + it.groupValues[1] + LATEX_DELIM }
    text = Regex("""\\\[(.+?)\\\]""", RegexOption.DOT_MATCHES_ALL)
        .replace(text) { LATEX_DELIM + "\n" + it.groupValues[1] + "\n" + LATEX_DELIM }
    text = convertSingleDollarMath(text)
    val out = ArrayList<String>()
    var inBlock = false
    for (line in text.lines()) {
        if (line.contains('`')) {
            out.add(line)
            continue
        }
        val trimmed = line.trim()
        if (!inBlock) {
            if (trimmed == LATEX_DELIM) {
                inBlock = true
                out.add(line)
                continue
            }
            val first = line.indexOf(LATEX_DELIM)
            if (first >= 0) {
                if (line.indexOf(LATEX_DELIM, first + 2) >= 0) {
                    out.add(line)
                    continue
                }
                val before = line.substring(0, first).trimEnd()
                val after = line.substring(first + 2).trim()
                if (before.isNotEmpty()) out.add(before)
                out.add(LATEX_DELIM)
                if (after.isNotEmpty()) out.add(after)
                inBlock = true
                continue
            }
            out.add(line)
        } else {
            if (trimmed == LATEX_DELIM) {
                inBlock = false
                out.add(line)
                continue
            }
            val idx = line.indexOf(LATEX_DELIM)
            if (idx >= 0) {
                val before = line.substring(0, idx).trimEnd()
                if (before.isNotEmpty()) out.add(before)
                out.add(LATEX_DELIM)
                val after = line.substring(idx + 2).trim()
                if (after.isNotEmpty()) out.add(after)
                inBlock = false
                continue
            }
            out.add(line)
        }
    }
    return out.joinToString("\n")
}

private class LongPressFriendlyLinkMovementMethod : LinkMovementMethod() {
    override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
        return if (event.action == MotionEvent.ACTION_DOWN) {
            super.onTouchEvent(widget, buffer, event)
            false
        } else {
            super.onTouchEvent(widget, buffer, event)
        }
    }
}

private const val ASYNC_PARSE_MIN_CHARS = 1500

private const val PARSED_CACHE_MAX_CHARS = 300_000

private val parsedCache = object : LruCache<String, Spanned>(PARSED_CACHE_MAX_CHARS) {
    override fun sizeOf(key: String, value: Spanned): Int = key.length.coerceAtLeast(1)
}

private fun isCacheable(markdown: String): Boolean =
    !markdown.contains('|') && !markdown.contains("[ ]") && !markdown.contains("[x]")

private data class RenderKey(val markdown: String, val query: String, val occurrence: Int)

private fun cachedParse(markwon: Markwon, markdown: String): Spanned {
    parsedCache.get(markdown)?.let { return it }
    val parsed = markwon.toMarkdown(markdown)
    parsedCache.put(markdown, parsed)
    return parsed
}

private fun keepLongPressFriendlyMovement(tv: TextView) {
    val mm = tv.movementMethod
    if (mm is LinkMovementMethod && mm !is LongPressFriendlyLinkMovementMethod) {
        tv.movementMethod = LongPressFriendlyLinkMovementMethod()
    }
}

@Composable
fun MarkdownText(
    markdown: String,
    color: Color,
    modifier: Modifier = Modifier,
    highlight: Highlight? = null,
    onLongPress: ((Offset?) -> Unit)? = null,
    anchorCoordinates: LayoutCoordinates? = null,
    streaming: Boolean = false,
) {
    val context = LocalContext.current
    val markwon = LocalMarkwon.current ?: remember(context) { createMarkwon(context) }
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    val textColor = color.toArgb()
    val query = highlight?.query.orEmpty()
    val normalizedMarkdown = remember(markdown) { normalizeLatex(markdown) }
    val key = RenderKey(normalizedMarkdown, query, highlight?.currentOccurrence ?: -1)
    val asyncParse = streaming && query.isEmpty() && normalizedMarkdown.length >= ASYNC_PARSE_MIN_CHARS
    var parsed by remember { mutableStateOf<Spanned?>(null) }
    LaunchedEffect(normalizedMarkdown, asyncParse) {
        parsed = if (asyncParse) withContext(Dispatchers.Default) { markwon.toMarkdown(normalizedMarkdown) } else null
    }
    var textCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var lastDownInBox by remember { mutableStateOf<Offset?>(null) }
    AndroidView(
        modifier = modifier.fillMaxWidth().onGloballyPositioned { textCoords = it },
        factory = { ctx ->
            TextView(ctx).apply {
                textSize = 16f
                setLineSpacing(0f, 1.15f)
                isLongClickable = true
            }
        },
        update = { tv ->
            tv.setTextColor(textColor)
            tv.setLinkTextColor(linkColor)
            if (onLongPress != null) {
                tv.setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_DOWN) {
                        val raw = Offset(event.x, event.y)
                        lastDownInBox = anchorCoordinates?.let { box ->
                            textCoords?.let { text -> box.windowToLocal(text.localToWindow(raw)) }
                        }
                    }
                    false
                }
                tv.setOnLongClickListener { onLongPress(lastDownInBox); true }
            } else {
                tv.setOnTouchListener(null)
                tv.setOnLongClickListener(null)
            }

            val shown = parsed
            if (asyncParse && shown != null) {
                if (tv.tag !== shown) {
                    markwon.setParsedMarkdown(tv, shown)
                    tv.tag = shown
                    keepLongPressFriendlyMovement(tv)
                }
            } else if (tv.tag != key) {
                tv.tag = key
                val spanned = if (query.isEmpty() && !streaming && isCacheable(normalizedMarkdown)) cachedParse(markwon, normalizedMarkdown) else null
                if (spanned != null) markwon.setParsedMarkdown(tv, spanned) else markwon.setMarkdown(tv, normalizedMarkdown)
                if (highlight != null && query.isNotEmpty()) {
                    val sp = tv.text as? Spannable
                    if (sp != null) {
                        val hits = TextUtil.findAll(sp.toString(), highlight.query)
                        hits.forEachIndexed { i, start ->
                            val c = if (i == highlight.currentOccurrence) AColor.parseColor("#FF9800") else AColor.parseColor("#80FFEB3B")
                            sp.setSpan(BackgroundColorSpan(c), start, start + highlight.query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
                keepLongPressFriendlyMovement(tv)
            }
        },
    )
}

@Composable
fun MarkdownBody(
    text: String,
    color: Color,
    highlight: Highlight?,
    modifier: Modifier = Modifier,
    onLongPress: ((Offset?) -> Unit)? = null,
    anchorCoordinates: LayoutCoordinates? = null,
    streaming: Boolean = false,
) {
    if (highlight != null) {
        MarkdownText(text, color, modifier, highlight, onLongPress, anchorCoordinates, streaming)
        return
    }
    val segs = remember(text) { parseMarkdownSegments(text) }
    if (segs.none { it is MdSegment.Code || it is MdSegment.Image || it is MdSegment.Html || it is MdSegment.Table }) {
        MarkdownText(text, color, modifier, onLongPress = onLongPress, anchorCoordinates = anchorCoordinates, streaming = streaming)
        return
    }
    val imageUrls = segs.filterIsInstance<MdSegment.Image>().map { it.url }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    val lastText = segs.indexOfLast { it is MdSegment.Text }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segs.forEachIndexed { i, seg ->
            when (seg) {
                is MdSegment.Text -> MarkdownText(
                    seg.markdown, color,
                    onLongPress = onLongPress,
                    anchorCoordinates = anchorCoordinates,
                    streaming = streaming && i == lastText,
                )
                is MdSegment.Code -> CodeBlock(seg.language, seg.code)
                is MdSegment.Html -> {
                    if (streaming) HeavyBlockPlaceholder("HTML loading…")
                    else HtmlCard(seg.html)
                }
                is MdSegment.Table -> {
                    if (streaming) HeavyBlockPlaceholder("Table loading…")
                    else TableBlock(seg.markdown, color)
                }
                is MdSegment.Image -> {
                    val idx = segs.take(i).count { it is MdSegment.Image }
                    AsyncImage(
                        model = seg.url,
                        contentDescription = "Image",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth()
                            .clip(TovShapes.medium)
                            .clickable { viewerIndex = idx },
                    )
                }
            }
        }
    }
    viewerIndex?.let { idx -> ImageViewerDialog(imageUrls, idx) { viewerIndex = null } }
}

@Composable
private fun TableBlock(markdown: String, color: Color) {
    var showAll by remember(markdown) { mutableStateOf(false) }
    val (capped, total) = remember(markdown) { capTableRows(markdown) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MarkdownText(if (showAll) markdown else capped, color)
        if (total > MAX_TABLE_ROWS && !showAll) {
            TextButton(onClick = { showAll = true }) { Text("Show all $total rows") }
        }
    }
}
