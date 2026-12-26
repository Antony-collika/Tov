package com.example.byokchat.browser

import java.util.Base64

enum class TabProtectReason {
    VIEWED,

    AGENT_TASK,

    MEDIA_PLAYING,

    RECORDING,

    PENDING_ASK,

    TRANSFER,

    VIRTUAL_SCREEN,

    FULLSCREEN,

    LOADING,

    POPUP_WATCH,
}

data class TabDiscardCandidate(
    val id: String,
    val lastUsedAt: Long,
    val hasLiveWebView: Boolean,
    val protectReason: TabProtectReason? = null,
)

object TabDiscardPolicy {

    const val MAX_LIVE_WEBVIEWS = 6

    fun selectToDiscard(
        candidates: List<TabDiscardCandidate>,
        maxLive: Int = MAX_LIVE_WEBVIEWS,
    ): List<String> {
        val live = candidates.filter { it.hasLiveWebView }
        val excess = live.size - maxLive.coerceAtLeast(1)
        if (excess <= 0) return emptyList()
        return live
            .filter { it.protectReason == null }
            .sortedWith(compareBy({ it.lastUsedAt }, { it.id }))
            .take(excess)
            .map { it.id }
    }
}

class SavedTabState(
    val stateBytes: ByteArray?,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val formJson: String? = null,
    val url: String = "",
) {
    val hasStateBytes: Boolean get() = stateBytes != null && stateBytes.isNotEmpty()

    fun withoutForm(): SavedTabState =
        SavedTabState(stateBytes, scrollX, scrollY, formJson = null, url = url)

    fun formAppliesTo(pageUrl: String): Boolean =
        formJson != null && url.isNotBlank() &&
            url.substringBefore('#') == pageUrl.substringBefore('#')
}

data class TabRestoreOutcome(
    val restored: Boolean,
    val cause: String? = null,
)

object TabStateBounds {

    const val MAX_STATE_BYTES = 384 * 1024

    const val MAX_FORM_JSON_CHARS = 64 * 1024

    const val MAX_PLAIN_SAVE_HISTORY_ENTRIES = 30

    fun shouldAttemptPlainSave(historyEntries: Int): Boolean =
        historyEntries in 1..MAX_PLAIN_SAVE_HISTORY_ENTRIES

    fun acceptStateBytes(
        bytes: ByteArray?,
        maxBytes: Int = MAX_STATE_BYTES,
    ): ByteArray? =
        bytes?.takeIf { it.isNotEmpty() && it.size <= maxBytes }

    fun boundFormJson(json: String?): String? =
        json?.takeIf { it.isNotBlank() && it.length <= MAX_FORM_JSON_CHARS }

    enum class RestorePlan {
        RESTORE_STATE,

        LOAD_URL_NO_STATE,

        LOAD_URL_STATE_TOO_LARGE,
    }

    fun restorePlan(
        stateBytes: ByteArray?,
        maxBytes: Int = MAX_STATE_BYTES,
    ): RestorePlan = when {
        stateBytes == null || stateBytes.isEmpty() -> RestorePlan.LOAD_URL_NO_STATE
        stateBytes.size > maxBytes -> RestorePlan.LOAD_URL_STATE_TOO_LARGE
        else -> RestorePlan.RESTORE_STATE
    }

    fun encodeStateBytes(bytes: ByteArray?): String? =
        acceptStateBytes(bytes)?.let { Base64.getEncoder().encodeToString(it) }

    fun decodeStateBytes(
        encoded: String?,
        maxBytes: Int = MAX_STATE_BYTES,
    ): ByteArray? {
        val text = encoded?.takeIf { it.isNotBlank() } ?: return null
        if (text.length > (maxBytes.toLong() * 4 / 3 + 8)) return null
        val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
            ?: return null
        return acceptStateBytes(bytes, maxBytes)
    }
}

object BlobDownloadChunks {

    const val CHUNK_BYTES = 256 * 1024

    fun chunkCount(sizeBytes: Long, chunkBytes: Int = CHUNK_BYTES): Long =
        if (sizeBytes <= 0L) 0L
        else (sizeBytes + chunkBytes - 1L) / chunkBytes

    fun chunkRange(
        offset: Long,
        sizeBytes: Long,
        chunkBytes: Int = CHUNK_BYTES,
    ): Pair<Long, Long>? {
        if (offset < 0L || offset >= sizeBytes) return null
        return offset to minOf(sizeBytes, offset + chunkBytes)
    }

    fun decodeChunk(base64: String, chunkBytes: Int = CHUNK_BYTES): ByteArray? {
        val text = base64.trim()
        if (text.isEmpty()) return ByteArray(0)
        if (text.length > (chunkBytes.toLong() * 4 / 3 + 8)) return null
        val bytes = runCatching { Base64.getMimeDecoder().decode(text) }.getOrNull()
            ?: return null
        return bytes.takeIf { it.size <= chunkBytes }
    }

    fun isComplete(writtenBytes: Long, sizeBytes: Long): Boolean =
        sizeBytes >= 0L && writtenBytes >= sizeBytes
}

enum class DownloadCookieProfile { NORMAL, INCOGNITO }

object DownloadCookiePolicy {

    fun profileFor(tabMode: TabMode?): DownloadCookieProfile =
        if (tabMode == TabMode.INCOGNITO) {
            DownloadCookieProfile.INCOGNITO
        } else {
            DownloadCookieProfile.NORMAL
        }
}
