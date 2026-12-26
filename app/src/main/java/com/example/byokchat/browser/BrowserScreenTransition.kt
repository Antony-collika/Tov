package com.example.byokchat.browser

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

    fun release(token: Any) {
        if (owner !== token) return
        owner = null
        mark(Phase.ABSENT)
    }

    fun phaseAgeMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (changedAtMs == 0L) Long.MAX_VALUE else nowMs - changedAtMs
}
