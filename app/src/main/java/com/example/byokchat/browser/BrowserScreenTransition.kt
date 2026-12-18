package com.example.byokchat.browser

/**
 * Whether the Browser screen itself is mid-transition
 * (Duy, 18/12/2026): an AI screenshot showed Chat and Browser
 * superimposed ~50% each — PixelCopy caught the navigation
 * crossfade halfway, and blank shots are plausibly the same
 * root. The Browser destination's lifecycle is the truthful
 * signal: STARTED while the transition animates, RESUMED only
 * once it has settled, PAUSED while leaving. Compose layer
 * alpha is not visible in View alpha, so the driver cannot
 * probe this from the WebView alone; BrowserScreen reports
 * its nav-entry lifecycle here and the screenshot gate waits
 * on it. One Browser destination exists at a time.
 */
object BrowserScreenTransition {
    enum class Phase(val label: String) {
        ABSENT("absent"),
        ENTERING("entering"),
        SETTLED("settled"),
        EXITING("exiting"),
    }

    @Volatile
    var phase: Phase = Phase.ABSENT
        private set

    @Volatile
    var changedAtMs: Long = 0L
        private set

    /**
     * The newest Browser destination owns the phase. During a
     * transition the leaving destination is still composed and
     * its lifecycle events/dispose must not overwrite the
     * entering one's settled state.
     */
    @Volatile
    private var owner: Any? = null

    fun claim(token: Any) {
        owner = token
    }

    fun mark(next: Phase, token: Any? = null) {
        if (token != null && owner !== token) return
        if (phase == next) return
        phase = next
        changedAtMs = System.currentTimeMillis()
    }

    /** Owner disposed: absent, unless a newer screen claimed it. */
    fun release(token: Any) {
        if (owner !== token) return
        owner = null
        mark(Phase.ABSENT)
    }

    /** Age of the current phase; Long.MAX_VALUE when never marked. */
    fun phaseAgeMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (changedAtMs == 0L) Long.MAX_VALUE else nowMs - changedAtMs
}
