package com.example.byokchat.ui

import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.SearchEngine
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.TabMode

object BrowserUiText {

    fun scriptDialogText(explanation: String, reason: String?): String {
        val plain = explanation.trim()
        if (plain.isNotEmpty()) return plain
        val fallback = reason?.trim().orEmpty()
        if (fallback.isNotEmpty()) return fallback
        return "This step could not be checked before running."
    }

    fun isScriptRunAllowed(verdictClean: Boolean): Boolean = verdictClean

    fun formatCountdown(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    fun normalizeAddressInput(input: String, engine: SearchEngine = SearchEngine.GOOGLE): String =
        AddressInput.resolve(input, engine) ?: ""

    fun sessionTurnLabel(title: String?, turnNo: Int): String =
        com.example.byokchat.browser.LiveTaskText
            .sessionTurnLabel(title, turnNo)

    fun handbackLines(state: HandbackState): List<String> {
        val lines = mutableListOf<String>()
        lines += if (state.samePage) "Same page as before" else "The page changed while you were driving"
        if (state.loginDetected) lines += "A sign-in form is showing"
        lines += "Picks up where it left off"
        return lines
    }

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
        fullContent: Boolean = false,
    ): String {
        val body = StringBuilder()
        val trimmedBrief = brief.trim()
        if (trimmedBrief.isNotEmpty()) body.append(trimmedBrief)
        if (tabIdentity.isNotBlank()) {
            if (body.isNotEmpty()) body.append("\n\n")
            body.append(tabIdentity)
        }
        val trimmedContent = if (fullContent) content else content.trim().take(4000)
        if (trimmedContent.isNotEmpty()) {
            if (body.isNotEmpty()) body.append("\n\n")
            body.append("From this page")
            if (url.isNotBlank()) body.append(" ($url)")
            body.append(":\n").append(trimmedContent)
        }
        if (body.isEmpty()) body.append("From this page ($url)")
        return body.toString()
    }

    data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int)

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

    fun topRowTitle(pageTitle: String?, url: String): String {
        if (url.isBlank() || url == "about:blank") return ""
        val title = pageTitle?.trim().orEmpty()
        if (title.isNotEmpty()) return title
        return AddressInput.hostOf(url).ifBlank { url }
    }

    fun addressDraftFor(url: String): String =
        if (url.isBlank() || url == "about:blank") "" else url

    const val STATUS_STRIP_HEIGHT_DP = 40

    const val STRIP_STOP_SLOT_DP = 56
    const val STRIP_DRIVE_SLOT_DP = 104

    enum class StripDriveControl { NONE, TAKE_OVER, HAND_BACK, REOPEN }

    fun stripDriveControl(
        mode: TabMode,
        ownership: BrowserOwnership,
        takeoverExpired: Boolean,
        taskActive: Boolean = false,
        takeoverActive: Boolean = false,
        isAgentTab: Boolean = true,
    ): StripDriveControl {
        if (mode != TabMode.AI_COLLAB || !isAgentTab) return StripDriveControl.NONE
        return when (ownership) {
            BrowserOwnership.AgentDriving ->
                if (taskActive) StripDriveControl.TAKE_OVER else StripDriveControl.NONE
            BrowserOwnership.UserDriving ->
                if (taskActive && takeoverActive) StripDriveControl.HAND_BACK
                else StripDriveControl.NONE
            BrowserOwnership.Paused ->
                if (taskActive && takeoverActive && takeoverExpired) {
                    StripDriveControl.HAND_BACK
                } else StripDriveControl.NONE
            BrowserOwnership.Stopped -> StripDriveControl.REOPEN
            BrowserOwnership.CheckingChanges -> StripDriveControl.NONE
        }
    }

    fun driveStatusText(
        ownership: BrowserOwnership,
        taskActive: Boolean,
        viewedIsAgentTab: Boolean,
        waitingLabel: String?,
        takeoverActive: Boolean,
        takeoverExpired: Boolean,
        takeoverRemainingSeconds: Int,
    ): String? {
        if (ownership == BrowserOwnership.Stopped) {
            return "Task stopped"
        }
        if (!taskActive) return null
        if (!waitingLabel.isNullOrBlank()) {
            return "Agent is waiting for $waitingLabel"
        }
        return when (ownership) {
            BrowserOwnership.AgentDriving ->
                if (viewedIsAgentTab) {
                    "Agent is driving this tab"
                } else {
                    "Agent is driving another tab"
                }
            BrowserOwnership.CheckingChanges ->
                "Checking what changed…"
            BrowserOwnership.UserDriving ->
                if (takeoverActive) {
                    "You are driving this tab · " +
                        formatCountdown(takeoverRemainingSeconds)
                } else {
                    "You are driving this tab"
                }
            BrowserOwnership.Paused ->
                if (takeoverExpired) {
                    "Takeover ended · you are driving"
                } else {
                    "You are driving this tab"
                }
            BrowserOwnership.Stopped -> "Task stopped"
        }
    }

    fun pasteButtonVisible(
        userDriving: Boolean,
        clipboardHasText: Boolean,
        fieldFocused: Boolean,
    ): Boolean = userDriving && clipboardHasText && fieldFocused

    private const val MIN_CAPTURE_DRAG_PX = 8f
}
