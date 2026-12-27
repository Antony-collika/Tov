package com.example.byokchat.browser

data class UploadInputInfo(
    val ref: Int?,
    val selector: String,
    val label: String,
    val accept: String,
    val multiple: Boolean,
    val disabled: Boolean,
    val hidden: Boolean,
)

object UploadTargeting {

    fun describe(input: UploadInputInfo): String = buildString {
        if (input.ref != null) append("ref=${input.ref} ")
        append("\"${input.label.ifBlank { "File upload" }.replace("\"", "'")}\"")
        if (input.accept.isNotBlank()) append(" [accept=${input.accept}]")
        if (input.multiple) append(" [multiple]")
        if (input.hidden) append(" [hidden input]")
        if (input.disabled) append(" [disabled]")
    }

    fun listing(inputs: List<UploadInputInfo>): String =
        inputs.joinToString("\n") { "- ${describe(it)}" }

    fun acceptTokens(accept: String): List<String> =
        accept.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun mimeForFile(fileName: String, declaredMime: String?): String {
        val declared = declaredMime?.trim()?.lowercase().orEmpty()
            .substringBefore(';').trim()
        if (declared.isNotEmpty() && declared != "application/octet-stream") {
            return declared
        }
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return MIME_BY_EXTENSION[extension] ?: "application/octet-stream"
    }

    fun acceptMatches(accept: String, fileName: String, mimeType: String): Boolean {
        val tokens = acceptTokens(accept).filter { token ->
            token.startsWith(".") || token.contains('/')
        }
        if (tokens.isEmpty()) return true
        val name = fileName.lowercase()
        val mime = mimeType.lowercase()
        return tokens.any { token ->
            when {
                token.startsWith(".") -> name.endsWith(token)
                token == "*/*" || token == "*" -> true
                token.endsWith("/*") -> mime.startsWith(token.dropLast(1))
                else -> mime == token
            }
        }
    }

    fun uniqueChooserMatch(
        inputs: List<UploadInputInfo>,
        acceptTypes: List<String>,
        allowMultiple: Boolean,
    ): UploadInputInfo? {
        val chooserTokens = acceptTypes
            .flatMap { acceptTokens(it) }
            .toSet()
        val candidates = inputs.filter { input ->
            input.multiple == allowMultiple &&
                acceptSetsMatch(acceptTokens(input.accept).toSet(), chooserTokens)
        }
        return candidates.singleOrNull()
    }

    private fun acceptSetsMatch(inputTokens: Set<String>, chooserTokens: Set<String>): Boolean {
        if (inputTokens == chooserTokens) return true
        val inputOpen = inputTokens.isEmpty() || inputTokens == setOf("*/*")
        val chooserOpen = chooserTokens.isEmpty() || chooserTokens == setOf("*/*")
        return inputOpen && chooserOpen
    }

    private val MIME_BY_EXTENSION = mapOf(
        "pdf" to "application/pdf",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "svg" to "image/svg+xml",
        "bmp" to "image/bmp",
        "ico" to "image/x-icon",
        "txt" to "text/plain",
        "md" to "text/markdown",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "json" to "application/json",
        "xml" to "application/xml",
        "zip" to "application/zip",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )

        val PICK_HOOK_JS: String by lazy {
        JsAssets.load("js/upload-pick-hook.js").trimIndent()
    }

        val READ_PENDING_JS: String by lazy {
        JsAssets.load("js/upload-read-pending.js")
    }

        val CLEAR_PENDING_JS: String by lazy {
        JsAssets.load("js/upload-clear-pending.js")
    }

    fun probeJs(selector: String): String =
        JsAssets.fill(
            "js/upload-probe.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
        ).trimIndent()

    fun attachJs(
        selector: String,
        fileName: String,
        mimeType: String,
        base64: String,
    ): String =
        JsAssets.fill(
            "js/upload-attach.js",
            "resolveJs" to (RESOLVE_JS).toString(),
            "selector" to (jsString(selector)).toString(),
            "base64" to (jsString(base64)).toString(),
            "fileName" to (jsString(fileName)).toString(),
            "mimeType" to (jsString(mimeType)).toString(),
        )
}
