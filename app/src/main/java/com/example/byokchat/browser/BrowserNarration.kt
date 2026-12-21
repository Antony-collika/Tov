package com.example.byokchat.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Agent speech over the Browser screen (Duy, 20/12/2026): speak
 * before acting, restored now that speech is a heads-up inside the
 * topbar safezone and never reaches the page viewport. A round's
 * text shows as soon as it streams; tool start/finish neither hide
 * nor resurrect it. Screenshot safety is the overlay-hide around
 * PixelCopy plus the safezone geometry, not speech timing.
 *
 * UI-only state: nothing here feeds tool results or model context.
 * [Pop.at] is first shown, preserved across streaming updates of
 * the same round so the ~5s auto-dismiss clock does not restart.
 */
class BrowserNarrationGate(
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** One heads-up message. [owner] is "main" or a sub-agent id (avatar). */
    data class Pop(val key: String, val text: String, val at: Long, val owner: String = "main")

    private val lock = Any()
    private val _visible = MutableStateFlow<Map<String, Pop>>(emptyMap())

    /** The heads-up to show, per conversation. Absent = hidden. */
    val visible: StateFlow<Map<String, Pop>> = _visible.asStateFlow()

    /** A round's text so far: shows immediately, before any tool runs. */
    fun roundText(conversationId: String, owner: String, key: String, text: String) {
        synchronized(lock) {
            if (text.isBlank()) {
                _visible.update { map ->
                    if (map[conversationId]?.key == key) map - conversationId else map
                }
                return
            }
            val current = _visible.value[conversationId]
            val at = if (current?.key == key) current.at else nowMs()
            _visible.update { it + (conversationId to Pop(key, text, at, owner)) }
        }
    }

    /** A round ended with no tool: same immediate heads-up. */
    fun roundFinished(conversationId: String, owner: String, key: String, text: String) =
        roundText(conversationId, owner, key, text)

    /**
     * Speak-before-action: tool lifecycle never hides the heads-up.
     * Starting a tool refreshes the auto-dismiss clock, so speech
     * streamed before a long model round is still up when the
     * action it announced actually happens.
     */
    fun toolStarting(conversationId: String) {
        synchronized(lock) {
            val current = _visible.value[conversationId] ?: return
            _visible.update { it + (conversationId to current.copy(at = nowMs())) }
        }
    }

    /** Kept for existing signal sites; visibility no longer depends on it. */
    fun actionExecuted(conversationId: String) = Unit

    /** Kept for existing signal sites; never resurrects older speech. */
    fun toolFinished(conversationId: String, owner: String, completed: Boolean) = Unit
}
