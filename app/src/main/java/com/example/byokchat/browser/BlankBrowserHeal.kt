package com.example.byokchat.browser

object BlankBrowserHealPolicy {
    const val CONFIRM_TIMEOUT_MS = 700L

    const val SIZE_SETTLE_MS = 250L

    const val DETACH_CHECK_MS = 300L

    enum class Step { CONFIRMED, REPAINT, REATTACH, GIVE_UP }

    fun nextStep(
        confirmed: Boolean,
        repaintTried: Boolean,
        reattachTried: Boolean,
    ): Step = when {
        confirmed -> Step.CONFIRMED
        !repaintTried -> Step.REPAINT
        !reattachTried -> Step.REATTACH
        else -> Step.GIVE_UP
    }

    fun incidentKey(
        tabId: String?,
        resumeSeq: Int,
        attachSeq: Int,
    ): String = "$tabId|$resumeSeq|$attachSeq"

    fun shouldCheck(
        browserResumed: Boolean,
        attached: Boolean,
        shown: Boolean,
        widthPx: Int,
        heightPx: Int,
        virtualHosted: Boolean,
    ): Boolean = browserResumed && attached && shown &&
        widthPx > 0 && heightPx > 0 && !virtualHosted
}
