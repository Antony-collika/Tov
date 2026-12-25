package com.example.byokchat.browser

import java.util.Base64

/**
 * Tab/WebView accumulation release (Group A browser-basic
 * completion): only a limited number of tabs keep a live
 * WebView. Older, least-recently-used inactive tabs are
 * discarded — WebView destroyed after saving bounded state,
 * tab metadata (title/url/mode/ownership) kept — and restored
 * transparently when the user switches to them or the agent
 * uses them again. This file is the pure policy: which tabs
 * may be discarded, how saved state is bounded, how blob
 * downloads are chunked, and which cookie profile a download
 * belongs to. No Android types, unit-tested on the JVM.
 */

/** Why a tab must never be discarded right now. */
enum class TabProtectReason {
    /** The tab on screen. */
    VIEWED,

    /** AI tab with a running task (or a pending approval/login). */
    AGENT_TASK,

    /** Media playing, incl. background playback keep-alive. */
    MEDIA_PLAYING,

    /** Motion recording in progress on this tab. */
    RECORDING,

    /** Page dialog / permission / geolocation / file-chooser ask open. */
    PENDING_ASK,

    /** Download or upload in flight from this tab. */
    TRANSFER,

    /** Hidden-tab screenshot virtual screen is hosting this WebView. */
    VIRTUAL_SCREEN,

    /** Fullscreen view belongs to this tab. */
    FULLSCREEN,

    /** Page still loading; discarding would lose the load. */
    LOADING,

    /** Popup tab still under the redirect watch. */
    POPUP_WATCH,
}

/** One tab as the discard policy sees it. */
data class TabDiscardCandidate(
    val id: String,
    val lastUsedAt: Long,
    /** True when this tab currently holds a live WebView. */
    val hasLiveWebView: Boolean,
    /** Non-null = never discard, for this reason. */
    val protectReason: TabProtectReason? = null,
)

object TabDiscardPolicy {

    /**
     * Live WebViews kept at once (viewed + agent + media tabs
     * included). Each renderer costs tens of MB on a phone;
     * six keeps switching instant for the tabs in real use
     * while bounding accumulation however many tabs are open.
     * Protected tabs are never discarded to meet the limit —
     * the limit is soft when protection alone exceeds it.
     */
    const val MAX_LIVE_WEBVIEWS = 6

    /**
     * Tab ids to discard, least-recently-used first, so that at
     * most [maxLive] live WebViews remain. Only unprotected
     * live tabs are chosen; ties break by id for determinism.
     */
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

/**
 * Bounded saved state for one discarded tab: the WebView's own
 * back/forward state bytes (history, and whatever page state
 * Chromium keeps with it), scroll position, and ordinary form
 * values captured in-page. [formJson] is in-memory only and is
 * never written to disk; [stateBytes] may be persisted for
 * normal tabs only, never for incognito.
 */
class SavedTabState(
    val stateBytes: ByteArray?,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val formJson: String? = null,
    /** Page the state belongs to; restore refuses a mismatch. */
    val url: String = "",
) {
    val hasStateBytes: Boolean get() = stateBytes != null && stateBytes.isNotEmpty()

    fun withoutForm(): SavedTabState =
        SavedTabState(stateBytes, scrollX, scrollY, formJson = null, url = url)

    fun formAppliesTo(pageUrl: String): Boolean =
        formJson != null && url.isNotBlank() &&
            url.substringBefore('#') == pageUrl.substringBefore('#')
}

/** Outcome of one restore attempt; [cause] names the real reason. */
data class TabRestoreOutcome(
    val restored: Boolean,
    val cause: String? = null,
)

object TabStateBounds {

    /**
     * Cap for one tab's saved WebView state. Bounded saving
     * (WebViewCompat.saveState with a size limit, where the
     * platform supports it) drops the history entries furthest
     * from the current one until the state fits; the plain
     * fallback is size-checked after saving and dropped whole
     * when over the cap, so a long session can never park
     * megabytes per tab in memory or in the store.
     */
    const val MAX_STATE_BYTES = 384 * 1024

    /** Ordinary form values kept for one tab, as JSON text. */
    const val MAX_FORM_JSON_CHARS = 64 * 1024

    /**
     * Plain `WebView.saveState` has no size limit, so it is
     * only attempted when the history is short enough that
     * marshalling it cannot be a multi-megabyte surprise.
     * Longer histories without bounded saving keep the current
     * URL + scroll instead of risking the marshal.
     */
    const val MAX_PLAIN_SAVE_HISTORY_ENTRIES = 30

    fun shouldAttemptPlainSave(historyEntries: Int): Boolean =
        historyEntries in 1..MAX_PLAIN_SAVE_HISTORY_ENTRIES

    /** [bytes] when present and within [maxBytes], else null. */
    fun acceptStateBytes(
        bytes: ByteArray?,
        maxBytes: Int = MAX_STATE_BYTES,
    ): ByteArray? =
        bytes?.takeIf { it.isNotEmpty() && it.size <= maxBytes }

    /** [json] when present and within the cap, else null. */
    fun boundFormJson(json: String?): String? =
        json?.takeIf { it.isNotBlank() && it.length <= MAX_FORM_JSON_CHARS }

    enum class RestorePlan {
        /** Saved state is present and bounded: restore it. */
        RESTORE_STATE,

        /** No saved state: load the tab's current URL. */
        LOAD_URL_NO_STATE,

        /** Saved state over the cap: drop it, load the URL. */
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

    /** Base64 for the store, or null when there is nothing bounded to keep. */
    fun encodeStateBytes(bytes: ByteArray?): String? =
        acceptStateBytes(bytes)?.let { Base64.getEncoder().encodeToString(it) }

    /**
     * Stored state back to bytes. Corrupt or oversized stored
     * text yields null — the caller loads the current URL and
     * names the cause, never crashes on bad store data.
     */
    fun decodeStateBytes(
        encoded: String?,
        maxBytes: Int = MAX_STATE_BYTES,
    ): ByteArray? {
        val text = encoded?.takeIf { it.isNotBlank() } ?: return null
        // Reject before decoding: base64 is ~4/3 the byte size.
        if (text.length > (maxBytes.toLong() * 4 / 3 + 8)) return null
        val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
            ?: return null
        return acceptStateBytes(bytes, maxBytes)
    }
}

/**
 * Chunked blob downloads: a page-generated file is read out of
 * the page in bounded slices and streamed to the download
 * target, so a large blob never sits whole in memory (neither
 * as a data URL string nor as one byte array).
 */
object BlobDownloadChunks {

    /** Bytes read from the page per chunk. */
    const val CHUNK_BYTES = 256 * 1024

    /** Number of chunks for [sizeBytes] (0 for an empty blob). */
    fun chunkCount(sizeBytes: Long, chunkBytes: Int = CHUNK_BYTES): Long =
        if (sizeBytes <= 0L) 0L
        else (sizeBytes + chunkBytes - 1L) / chunkBytes

    /**
     * [offset, endExclusive) of the chunk starting at [offset],
     * or null when [offset] is at/past the end.
     */
    fun chunkRange(
        offset: Long,
        sizeBytes: Long,
        chunkBytes: Int = CHUNK_BYTES,
    ): Pair<Long, Long>? {
        if (offset < 0L || offset >= sizeBytes) return null
        return offset to minOf(sizeBytes, offset + chunkBytes)
    }

    /**
     * One base64 chunk from the page, decoded and size-checked.
     * Null when unreadable or larger than one chunk may be —
     * the caller fails the download with that cause instead of
     * writing unchecked bytes.
     */
    fun decodeChunk(base64: String, chunkBytes: Int = CHUNK_BYTES): ByteArray? {
        val text = base64.trim()
        if (text.isEmpty()) return ByteArray(0)
        if (text.length > (chunkBytes.toLong() * 4 / 3 + 8)) return null
        val bytes = runCatching { Base64.getMimeDecoder().decode(text) }.getOrNull()
            ?: return null
        return bytes.takeIf { it.size <= chunkBytes }
    }

    /** True when every byte of the blob has been written. */
    fun isComplete(writtenBytes: Long, sizeBytes: Long): Boolean =
        sizeBytes >= 0L && writtenBytes >= sizeBytes
}

/** Which cookie profile a download request belongs to. */
enum class DownloadCookieProfile { NORMAL, INCOGNITO }

object DownloadCookiePolicy {

    /**
     * A download carries the cookies of the tab it came from:
     * an incognito tab's download uses the incognito profile's
     * cookies (never the normal profile's, never none-by-
     * accident), and response cookies are stored back into
     * that same profile. A retry from the Downloads list has
     * no tab; incognito records keep no URL and cannot retry,
     * so a retry is always the normal profile.
     */
    fun profileFor(tabMode: TabMode?): DownloadCookieProfile =
        if (tabMode == TabMode.INCOGNITO) {
            DownloadCookieProfile.INCOGNITO
        } else {
            DownloadCookieProfile.NORMAL
        }
}
