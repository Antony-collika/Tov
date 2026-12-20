package com.example.byokchat.browser

/**
 * One observable consequence of an agent browser action (Duy,
 * 15/12/2026). The model sees the event, never private content:
 * a clipboard event carries no clipboard text, an upload event no
 * file name or content. New event kinds plug into this channel
 * without changing the result contract.
 */
enum class BrowserEventType(val label: String) {
    NAVIGATED("navigated"),
    PAGE_CHANGED("page changed"),
    DIALOG_OPENED("dialog opened"),
    POPUP_OPENED("popup opened"),
    FOCUS_CHANGED("focus changed"),
    MEDIA_PLAYING("media playing"),
    MEDIA_PAUSED("media paused"),
    MEDIA_LOADING("media loading"),
    MEDIA_NOT_INITIALIZED("media not initialized"),
    MEDIA_ENDED("media ended"),
    MEDIA_ERROR("media error"),
    MEDIA_MUTED("media muted"),
    MEDIA_UNMUTED("media unmuted"),
    FULLSCREEN_ENTERED("fullscreen entered"),
    FULLSCREEN_EXITED("fullscreen exited"),
    PERMISSION_PENDING("permission request waiting for the user"),
    DOWNLOAD_STARTED("download started"),
    DOWNLOAD_FINISHED("download finished"),
    DOWNLOAD_FAILED("download failed"),
    FILE_CHOSEN("file chosen for upload"),
    CLIPBOARD_CHANGED("clipboard changed"),
    TAB_OPENED("tab opened"),
    TAB_CLOSED("tab closed"),
}

data class BrowserActionEvent(
    val type: BrowserEventType,
    /** Safe metadata only (e.g. a download id); never private content. */
    val detail: String? = null,
) {
    fun render(): String = if (detail.isNullOrBlank()) type.label else "${type.label} ($detail)"
}

/**
 * State sampled immediately before an agent action and again after
 * its settle window. Only differences inside that action window are
 * attributed to the action; a change that happened before the
 * baseline (not caused by the agent) can never appear here.
 * [clipboardToken] is an opaque hash for comparison only and is
 * never rendered.
 */
data class ActionEventBaseline(
    val clipboardToken: String? = null,
    val mediaPlaying: Boolean? = null,
    val mediaState: String? = null,
    val mediaMuted: Boolean? = null,
    val fullscreen: Boolean? = null,
    val permissionPending: Boolean = false,
    val downloads: Map<String, String> = emptyMap(),
    val tabIds: Set<String> = emptySet(),
    val dialogOpen: Boolean = false,
    val fileChooserOpen: Boolean = false,
    val focusedLabel: String? = null,
    val chosenFileCount: Int? = null,
    /** Visual state: page scroll (CSS px); null = could not observe. */
    val scrollX: Int? = null,
    val scrollY: Int? = null,
)

object ActionEventDiff {
    fun diff(
        before: ActionEventBaseline,
        after: ActionEventBaseline,
        clipboardListenerFired: Boolean = false,
    ): List<BrowserActionEvent> {
        val events = mutableListOf<BrowserActionEvent>()
        if (clipboardListenerFired ||
            (before.clipboardToken != null && after.clipboardToken != null &&
                before.clipboardToken != after.clipboardToken)
        ) {
            events += BrowserActionEvent(BrowserEventType.CLIPBOARD_CHANGED)
        }
        if (before.mediaState != null && after.mediaState != null &&
            before.mediaState != after.mediaState
        ) {
            val type = when (after.mediaState) {
                "playing" -> BrowserEventType.MEDIA_PLAYING
                "paused" -> BrowserEventType.MEDIA_PAUSED
                "loading" -> BrowserEventType.MEDIA_LOADING
                "not initialized" -> BrowserEventType.MEDIA_NOT_INITIALIZED
                "ended" -> BrowserEventType.MEDIA_ENDED
                "error" -> BrowserEventType.MEDIA_ERROR
                else -> null
            }
            if (type != null) events += BrowserActionEvent(type)
        } else if (before.mediaPlaying != null && after.mediaPlaying != null &&
            before.mediaPlaying != after.mediaPlaying
        ) {
            events += BrowserActionEvent(
                if (after.mediaPlaying) BrowserEventType.MEDIA_PLAYING
                else BrowserEventType.MEDIA_PAUSED,
            )
        }
        if (before.mediaMuted != null && after.mediaMuted != null &&
            before.mediaMuted != after.mediaMuted
        ) {
            events += BrowserActionEvent(
                if (after.mediaMuted) BrowserEventType.MEDIA_MUTED
                else BrowserEventType.MEDIA_UNMUTED,
            )
        }
        if (before.fullscreen != null && after.fullscreen != null &&
            before.fullscreen != after.fullscreen
        ) {
            events += BrowserActionEvent(
                if (after.fullscreen) BrowserEventType.FULLSCREEN_ENTERED
                else BrowserEventType.FULLSCREEN_EXITED,
            )
        }
        if (!before.permissionPending && after.permissionPending) {
            events += BrowserActionEvent(BrowserEventType.PERMISSION_PENDING)
        }
        for ((id, status) in after.downloads) {
            val previous = before.downloads[id]
            when {
                previous == null && status == "RUNNING" ->
                    events += BrowserActionEvent(BrowserEventType.DOWNLOAD_STARTED, "id=$id")
                previous == null && status == "DONE" -> {
                    events += BrowserActionEvent(BrowserEventType.DOWNLOAD_STARTED, "id=$id")
                    events += BrowserActionEvent(BrowserEventType.DOWNLOAD_FINISHED, "id=$id")
                }
                previous == "RUNNING" && status == "DONE" ->
                    events += BrowserActionEvent(BrowserEventType.DOWNLOAD_FINISHED, "id=$id")
                status == "FAILED" && previous != "FAILED" ->
                    events += BrowserActionEvent(BrowserEventType.DOWNLOAD_FAILED, "id=$id")
            }
        }
        (after.tabIds - before.tabIds).forEach {
            events += BrowserActionEvent(BrowserEventType.TAB_OPENED)
        }
        (before.tabIds - after.tabIds).forEach {
            events += BrowserActionEvent(BrowserEventType.TAB_CLOSED)
        }
        if (!before.dialogOpen && after.dialogOpen) {
            events += BrowserActionEvent(BrowserEventType.DIALOG_OPENED)
        }
        if (!before.fileChooserOpen && after.fileChooserOpen) {
            events += BrowserActionEvent(BrowserEventType.DIALOG_OPENED, "file chooser")
        }
        if (before.chosenFileCount != null && after.chosenFileCount != null &&
            after.chosenFileCount > before.chosenFileCount
        ) {
            events += BrowserActionEvent(BrowserEventType.FILE_CHOSEN)
        }
        if (before.focusedLabel != null && after.focusedLabel != null &&
            before.focusedLabel != after.focusedLabel
        ) {
            events += BrowserActionEvent(BrowserEventType.FOCUS_CHANGED, after.focusedLabel)
        }
        // Visual change the snapshot text cannot see: the page
        // scrolled (tap on a carousel/anchor, drag, scroll itself).
        if (before.scrollX != null && after.scrollX != null &&
            before.scrollY != null && after.scrollY != null &&
            (before.scrollX != after.scrollX || before.scrollY != after.scrollY)
        ) {
            events += BrowserActionEvent(
                BrowserEventType.PAGE_CHANGED,
                "scrolled to x=${after.scrollX}, y=${after.scrollY}",
            )
        }
        return events
    }

    /** "effect: click delivered; clipboard changed; snapshot unchanged." */
    fun renderEffect(
        action: String,
        events: List<BrowserActionEvent>,
        pageChanged: Boolean,
        navigated: Boolean,
    ): String {
        val parts = mutableListOf("$action delivered")
        events.forEach { parts += it.render() }
        if (navigated && events.none { it.type == BrowserEventType.NAVIGATED }) {
            parts += BrowserEventType.NAVIGATED.label
        }
        if (pageChanged && events.none { it.type == BrowserEventType.PAGE_CHANGED }) {
            // Movement/layout shift alone does not prove the target
            // was hit; destination state is reported separately.
            parts += if (events.isEmpty() && !navigated) {
                "snapshot changed; no destination-state change observed"
            } else {
                BrowserEventType.PAGE_CHANGED.label
            }
        }
        // Neutral wording (Duy, 20/12/2026): the action was
        // delivered and the page did not change — a normal
        // outcome (drag on canvas, click that copies), not a
        // failure. Never "no effect": that read as an error and
        // the agent retried in circles.
        if (!pageChanged && !navigated && events.isEmpty()) {
            parts += "the page did not change"
        } else if (!pageChanged && !navigated) {
            parts += "snapshot unchanged"
        }
        return "effect: " + parts.joinToString("; ") + "."
    }
}

/**
 * Half-size virtual-screen geometry. The plan is always derived
 * from the ORIGINAL real-tab view size, never from the already
 * halved surface, so repeated screenshots are idempotent: same
 * surface, same scale, same CSS viewport (Duy, 15/12/2026:
 * 392x708 -> 268x483 -> 196x354 -> 98x176 cumulative shrink).
 * The WebView keeps its original layout size inside the half-size
 * presentation and is scaled down as a whole frame — uniform
 * scale, no corner crop, CSS viewport unchanged.
 */
object VirtualScreenGeometry {
    data class Plan(
        val originalWidthPx: Int,
        val originalHeightPx: Int,
        val surfaceWidthPx: Int,
        val surfaceHeightPx: Int,
        val scaleX: Float,
        val scaleY: Float,
    )

    fun plan(originalWidthPx: Int, originalHeightPx: Int): Plan {
        val ow = originalWidthPx.coerceAtLeast(1)
        val oh = originalHeightPx.coerceAtLeast(1)
        val sw = (ow / 2).coerceAtLeast(1)
        val sh = (oh / 2).coerceAtLeast(1)
        return Plan(ow, oh, sw, sh, sw.toFloat() / ow, sh.toFloat() / oh)
    }

    fun surfaceSize(viewWidthPx: Int, viewHeightPx: Int): Pair<Int, Int> =
        plan(viewWidthPx, viewHeightPx).let { it.surfaceWidthPx to it.surfaceHeightPx }

    fun densityDpi(realDensityDpi: Int): Int = (realDensityDpi / 2).coerceAtLeast(1)

    /** Sensitive-field rect in CSS px -> rect on the half-size surface. */
    fun maskRect(
        cssX: Double, cssY: Double, cssW: Double, cssH: Double,
        devicePixelRatio: Double, visualScale: Double,
    ): FloatArray {
        val scale = devicePixelRatio * visualScale
        val left = (cssX * scale).toFloat()
        val top = (cssY * scale).toFloat()
        return floatArrayOf(
            left, top,
            left + (cssW * scale).toFloat(),
            top + (cssH * scale).toFloat(),
        )
    }
}
