package com.example.byokchat.ui

import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.SearchEngine
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.TabMode

/**
 * Pure, unit-testable text helpers for the browser screen (wave 3,
 * web-session MVP, brief §7). Everything user-facing on the browser
 * screen goes through here so the wording stays plain English with no
 * technical terms — no tool names, no ref numbers, no "snapshot".
 */
object BrowserUiText {

    /**
     * What the script-approval dialog shows.
     *
     * Follow-up (tools wave, 11/12/2026): when the interpreter cannot
     * verify a script, the explanation is EMPTY and the reason is
     * "Could not verify this script." — so a blank explanation falls
     * back to the reason text, and the dialog is never empty.
     */
    fun scriptDialogText(explanation: String, reason: String?): String {
        val plain = explanation.trim()
        if (plain.isNotEmpty()) return plain
        val fallback = reason?.trim().orEmpty()
        if (fallback.isNotEmpty()) return fallback
        return "This step could not be checked before running."
    }

    /**
     * Whether the dialog may offer "Run it".
     *
     * The harness only ever shows a flagged verdict as blocked (only
     * Skip): a script the checker did not clear never runs from this
     * dialog, whatever the reason says.
     */
    fun isScriptRunAllowed(verdictClean: Boolean): Boolean = verdictClean

    /** mm:ss for the takeover countdown. */
    fun formatCountdown(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    /** Plain-language ownership line for the bar under the address bar. */
    fun ownershipText(ownership: BrowserOwnership): String = when (ownership) {
        BrowserOwnership.AgentDriving -> "Web agent is browsing — you're watching"
        BrowserOwnership.UserDriving -> "You're driving"
        BrowserOwnership.CheckingChanges -> "Checking what changed…"
        BrowserOwnership.Paused -> "Paused"
        BrowserOwnership.Stopped -> "Task stopped"
    }

    /** Address or search phrase -> URL. Blank stays blank. */
    fun normalizeAddressInput(input: String, engine: SearchEngine = SearchEngine.GOOGLE): String =
        AddressInput.resolve(input, engine) ?: ""

    /** Plain-language lines for the hand-back card, from the state's fields. */
    fun handbackLines(state: HandbackState): List<String> {
        val lines = mutableListOf<String>()
        lines += if (state.samePage) "Same page as before" else "The page changed while you were driving"
        if (state.loginDetected) lines += "A sign-in form is showing"
        lines += "Picks up where it left off"
        return lines
    }

    /**
     * The message sent to Main from the brief popup: the user's brief
     * first, then the selected content with the page it came from.
     * Content is capped so a long selection cannot flood the chat.
     */
    /**
     * Identity of the tab a brief was sent from (batch 3): title,
     * domain and sharing state, so Main knows which page the user
     * means and whether the agent may read that tab itself. This is
     * metadata the user actively sent from the tab; the tab's
     * content still never leaks on its own.
     */
    fun briefTabIdentity(title: String?, url: String, mode: TabMode): String {
        val domain = AddressInput.hostOf(url).removePrefix("www.")
        val name = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: domain.ifBlank { "a blank tab" }
        val sharing = when (mode) {
            TabMode.AI_COLLAB -> "shared with AI (With AI on)"
            TabMode.INCOGNITO -> "incognito, not shared with AI"
            TabMode.USER -> "the user's own tab, not shared with AI"
        }
        val where = if (domain.isNotBlank() && name != domain) " · $domain" else ""
        return "Sent from tab: \"$name\"$where · $sharing."
    }

    fun briefMessage(
        brief: String,
        content: String,
        url: String,
        tabIdentity: String = "",
    ): String {
        val body = StringBuilder()
        val trimmedBrief = brief.trim()
        if (trimmedBrief.isNotEmpty()) body.append(trimmedBrief)
        if (tabIdentity.isNotBlank()) {
            if (body.isNotEmpty()) body.append("\n\n")
            body.append(tabIdentity)
        }
        val trimmedContent = content.trim().take(4000)
        if (trimmedContent.isNotEmpty()) {
            if (body.isNotEmpty()) body.append("\n\n")
            body.append("From this page")
            if (url.isNotBlank()) body.append(" ($url)")
            body.append(":\n").append(trimmedContent)
        }
        if (body.isEmpty()) body.append("From this page ($url)")
        return body.toString()
    }

    /** A crop rectangle in bitmap pixels: top-left corner + size. */
    data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int)

    /**
     * Maps a drag rectangle in view pixels to a crop rectangle in
     * bitmap pixels for the screenshot-region capture (brief §7): the
     * drag is measured in the on-screen view's pixels, the screenshot
     * bitmap may be a different size, so each edge scales separately.
     * Returns null when the drag is too small to be a region (a tap,
     * not a drag) — the caller stays in capture mode. The result is
     * always clamped inside the bitmap, at least 1px wide and tall.
     */
    fun cropRectForBitmap(
        viewWidth: Float,
        viewHeight: Float,
        bitmapWidth: Int,
        bitmapHeight: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): CropRect? {
        if (viewWidth <= 0f || viewHeight <= 0f || bitmapWidth <= 0 || bitmapHeight <= 0) return null
        val l = minOf(left, right)
        val r = maxOf(left, right)
        val t = minOf(top, bottom)
        val b = maxOf(top, bottom)
        if (r - l < MIN_CAPTURE_DRAG_PX || b - t < MIN_CAPTURE_DRAG_PX) return null
        val scaleX = bitmapWidth / viewWidth
        val scaleY = bitmapHeight / viewHeight
        val cropLeft = (l * scaleX).toInt().coerceIn(0, bitmapWidth - 1)
        val cropTop = (t * scaleY).toInt().coerceIn(0, bitmapHeight - 1)
        val cropRight = (r * scaleX).toInt().coerceIn(cropLeft + 1, bitmapWidth)
        val cropBottom = (b * scaleY).toInt().coerceIn(cropTop + 1, bitmapHeight)
        return CropRect(cropLeft, cropTop, cropRight - cropLeft, cropBottom - cropTop)
    }

    /**
     * What the flat top row shows while browsing (re-layout v3,
     * Duy 13/12/2026): the page title, else the site host, else
     * empty — the screen then shows the search/address placeholder
     * (new tab). Tapping the row edits the address instead.
     */
    fun topRowTitle(pageTitle: String?, url: String): String {
        if (url.isBlank() || url == "about:blank") return ""
        val title = pageTitle?.trim().orEmpty()
        if (title.isNotEmpty()) return title
        return AddressInput.hostOf(url).ifBlank { url }
    }

    /**
     * The address editor's starting text: the current address, or
     * empty on a new tab so the placeholder shows.
     */
    fun addressDraftFor(url: String): String =
        if (url.isBlank() || url == "about:blank") "" else url

    /**
     * Status strip height in dp (re-layout v3): a thin 28dp line
     * while the user simply drives; 40dp while a task runs (Take
     * over / Hand back / Stop inline) or after Stop (Reopen).
     */
    fun statusStripHeightDp(taskActive: Boolean, stopped: Boolean): Int =
        if (taskActive || stopped) 40 else 28

    /**
     * Menu split (re-layout v5): the top-bar overflow holds
     * basic-browser items only; the bottom hamburger holds
     * AI-features only. No item appears in both, none is lost.
     */
    val overflowMenuItems: List<String> = listOf(
        "New tab", "New incognito tab", "Share link", "Copy link",
        "Open in other browser", "Find in page", "Desktop site",
        "Block ads on this site", "History", "Bookmarks", "Downloads",
        "Copy page log", "Export page log", "Browser settings",
        "Clear browsing data",
    )

    val aiMenuItems: List<String> = listOf(
        "Select elements", "Screenshot to Main",
        "Screenshot part of the page", "Brief for Main",
    )

    /**
     * Paste button visibility (re-layout v5, icon-in-field fix
     * 13/12/2026): only while the user drives, the clipboard has
     * text and a page field is focused. Password fields count as
     * focused-editable upstream — paste is allowed; only the AI
     * reading the value is blocked.
     */
    fun pasteButtonVisible(
        userDriving: Boolean,
        clipboardHasText: Boolean,
        fieldFocused: Boolean,
    ): Boolean = userDriving && clipboardHasText && fieldFocused

    /**
     * Whether the focused field counts as multi-line for paste
     * button placement: a textarea / contenteditable whose height
     * exceeds ~1.8 line heights. Single-line inputs are never
     * multi-line, however tall their padding makes them.
     */
    fun pasteMultiLine(
        textareaOrContentEditable: Boolean,
        fieldHeightPx: Float,
        lineHeightPx: Float,
    ): Boolean {
        if (!textareaOrContentEditable) return false
        val line = if (lineHeightPx > 0f) lineHeightPx else 20f
        return fieldHeightPx > 1.8f * line
    }

    /**
     * Paste button top edge (device px in the web area): inside the
     * field's right edge, vertically centred for single-line fields,
     * top-right corner for multi-line fields.
     */
    fun pasteButtonTopPx(
        fieldTopPx: Float,
        fieldBottomPx: Float,
        buttonPx: Float,
        insetPx: Float,
        multiLine: Boolean,
    ): Float = if (multiLine) {
        fieldTopPx + insetPx
    } else {
        (fieldTopPx + fieldBottomPx) / 2f - buttonPx / 2f
    }

    /** A drag shorter than this in either direction is a tap, not a region. */
    private const val MIN_CAPTURE_DRAG_PX = 8f
}
