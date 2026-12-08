package com.example.byokchat.chat

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Attach a text file in the chat (08/12/2026, Duy): the + menu gains
 * "Add text file". Text files only this round (PDF/DOCX later). The app
 * reads the file and sends its content straight to the model wrapped in
 * <file_name.extension>...</file_name.extension> — no tool calls, no
 * folder scan, no copy-paste from a text editor. The content travels
 * inside the user message's text (so context, tokens, history.md and
 * sync all see it as an ordinary message), and the UI shows the file
 * as a chip instead of the raw content.
 */

/** Text file extensions accepted (checked by name — the picker shows every file, validation happens after picking). */
val TEXT_FILE_EXTENSIONS: Set<String> = setOf(
    "txt", "md", "markdown", "json", "jsonl", "kt", "kts", "java", "js", "jsx", "ts", "tsx",
    "py", "rb", "go", "rs", "c", "h", "cpp", "hpp", "cs", "swift", "php", "lua", "r", "dart",
    "sh", "bash", "zsh", "xml", "html", "htm", "css", "scss", "yaml", "yml", "toml",
    "ini", "cfg", "conf", "properties", "gradle", "csv", "tsv", "log", "sql", "vue", "svelte",
)

/**
 * Max text file size, default 100 KB (~25k tokens worst case) — big
 * enough for notes, code and configs, small enough not to blow the
 * context window. User-selectable up to 2 MB (08/12/2026, Duy — many
 * models have context windows in the millions): the real limit comes
 * from the "Max text file size" setting, this is only the default.
 */
const val MAX_TEXT_FILE_BYTES = 100 * 1024

fun isTextFileName(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext.isNotEmpty() && ext in TEXT_FILE_EXTENSIONS
}

/** A text file waiting to be sent: name + size for the chip, content for the message. */
data class PendingTextFile(val name: String, val sizeBytes: Int, val content: String)

/**
 * Read + validate picked file bytes: accepted text type, within the size
 * limit, valid UTF-8 text. [maxBytes] is the user's "Max text file size"
 * setting (default [MAX_TEXT_FILE_BYTES]); the too-large error names
 * the limit and where to change it, so the user is never stuck guessing.
 */
fun readTextFile(name: String, bytes: ByteArray, maxBytes: Int = MAX_TEXT_FILE_BYTES): Result<PendingTextFile> {
    if (!isTextFileName(name)) {
        return Result.failure(IllegalArgumentException("Only text files can be attached (txt, md, json, kt, …)."))
    }
    if (bytes.size > maxBytes) {
        return Result.failure(
            IllegalArgumentException(
                "\"$name\" is too large (${formatFileSize(bytes.size)} — max ${formatFileSize(maxBytes)}). " +
                    "Raise the limit in Settings → Storage & AI workspace → Max text file size.",
            ),
        )
    }
    val text = runCatching {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull() ?: return Result.failure(IllegalArgumentException("\"$name\" is not a readable text file."))
    if (text.contains('\u0000')) {
        return Result.failure(IllegalArgumentException("\"$name\" looks like a binary file, not text."))
    }
    return Result.success(PendingTextFile(name, bytes.size, text))
}

fun formatFileSize(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes % (1024 * 1024) == 0 -> "${bytes / (1024 * 1024)} MB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

/** Wrap file content in the tag the model sees: <file_name.extension>...</file_name.extension> */
fun wrapTextFileContent(name: String, content: String): String = "<$name>\n$content\n</$name>"

/** One attached file block found in a message's text: its name, its content, and the exact raw block. */
data class FileBlock(val name: String, val content: String, val raw: String)

private val FILE_BLOCK_RX = Regex("<([^<>\\n]+\\.[A-Za-z0-9]+)>\\n?(.*?)\\n?</\\1>", RegexOption.DOT_MATCHES_ALL)

/**
 * Split a user message's text into (text without file blocks, file
 * blocks). Only blocks whose tag name has a text extension count —
 * anything else is ordinary text. The raw block is kept verbatim so
 * re-attaching it is lossless.
 */
fun extractFileBlocks(text: String): Pair<String, List<FileBlock>> {
    val blocks = ArrayList<FileBlock>()
    for (m in FILE_BLOCK_RX.findAll(text)) {
        val name = m.groupValues[1]
        if (!isTextFileName(name)) continue
        blocks.add(FileBlock(name, m.groupValues[2], m.value))
    }
    var cleaned = text
    for (b in blocks) cleaned = cleaned.replace(b.raw, "")
    cleaned = cleaned.replace(Regex("\\n{3,}"), "\n\n").trim()
    return cleaned to blocks
}

/** File names attached to a message's text (for the chips in the bubble). */
fun attachedFileNames(text: String): List<String> = extractFileBlocks(text).second.map { it.name }

/**
 * Keep a user message's attached file blocks when its text is edited or
 * regenerated: the editor only shows the text without the blocks, so the
 * blocks are re-attached unchanged after the new text. No blocks in the
 * original → the new text as-is.
 */
fun preserveFileBlocks(originalText: String, newText: String): String {
    val blocks = extractFileBlocks(originalText).second
    if (blocks.isEmpty()) return newText
    val base = newText.trimEnd()
    val joined = blocks.joinToString("\n\n") { it.raw }
    return if (base.isEmpty()) joined else "$base\n\n$joined"
}
