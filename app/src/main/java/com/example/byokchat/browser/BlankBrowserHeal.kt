package com.example.byokchat.browser

/**
 * Tier-one blank-browser self-heal policy (Duy, 24/12/2026).
 *
 * The old path asked Chromium to paint once while the navigation
 * crossfade was still running and never checked the result. If
 * that paint was dropped, the page area stayed blank until the
 * user left for Chat and came back. The screen now confirms each
 * paint with WebView.postVisualStateCallback after Browser has
 * settled, after re-attach, and after the web area settles at a
 * new size. One repaint retry, then one re-attach, then stop:
 * never a heal loop.
 */
object BlankBrowserHealPolicy {
    /** How long one paint confirmation may take before it counts as dropped. */
    const val CONFIRM_TIMEOUT_MS = 700L

    /** Size changes (keyboard, rotation) settle before checking. */
    const val SIZE_SETTLE_MS = 250L

    /** Detached-view check delay, run on the main looper. */
    const val DETACH_CHECK_MS = 300L

    enum class Step { CONFIRMED, REPAINT, REATTACH, GIVE_UP }

    /**
     * Next step after a paint confirmation outcome. [repaintTried]
     * and [reattachTried] are per incident: one repaint, one
     * re-attach, then give up and log instead of looping.
     */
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

    /**
     * A paint check only makes sense for a WebView that should be
     * on screen right now: Browser resumed, attached, shown, with
     * a real size, and not hosted on the virtual screen for an
     * agent screenshot (that path owns the surface meanwhile).
     */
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
