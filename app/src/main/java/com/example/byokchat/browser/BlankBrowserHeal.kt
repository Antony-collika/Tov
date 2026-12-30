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
    ): String = "$tabId|$resumeSeq"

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

class BlankBrowserHealTracker {
    var reattachTried: Boolean = false
        private set

    private var incident: String? = null
    private var seenAttachSeq: Int? = null
    private var healAttachSeq: Int? = null

    fun onCheck(
        tabId: String?,
        resumeSeq: Int,
        attachSeq: Int,
    ): String {
        val current = BlankBrowserHealPolicy.incidentKey(
            tabId,
            resumeSeq,
        )
        val healAttach = healAttachSeq
        when {
            current != incident -> {
                reattachTried = false
                healAttachSeq = null
            }
            attachSeq == seenAttachSeq -> Unit
            healAttach != null && attachSeq >= healAttach ->
                healAttachSeq = null
            else -> {
                reattachTried = false
                healAttachSeq = null
            }
        }
        incident = current
        seenAttachSeq = attachSeq
        return current
    }

    fun onHealReattach(attachSeq: Int) {
        reattachTried = true
        healAttachSeq = attachSeq + 1
    }
}
