package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership

enum class BrowserGlobeState { IDLE, BROWSING, WAITING, DONE }

const val GLOBE_DONE_MS = 2_500L

internal fun browserGlobeState(
    taskActive: Boolean,
    ownership: BrowserOwnership,
    waiting: Boolean,
    lastFinishedAt: Long?,
    now: Long,
): BrowserGlobeState = when {
    waiting -> BrowserGlobeState.WAITING
    taskActive && (ownership == BrowserOwnership.AgentDriving ||
        ownership == BrowserOwnership.CheckingChanges) -> BrowserGlobeState.BROWSING
    lastFinishedAt != null && now - lastFinishedAt in 0..GLOBE_DONE_MS ->
        BrowserGlobeState.DONE
    else -> BrowserGlobeState.IDLE
}

