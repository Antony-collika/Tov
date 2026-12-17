package com.example.byokchat.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Timing of the agent narration pop over the Browser page
 * (17/12/2026). The pop used to show the newest round's text as soon
 * as it streamed, so it floated over the page while the tool it
 * announced was still running — covering the page, and needing the
 * screenshot overlay-hide to keep it out of captures.
 *
 * The order now is:
 *  - a round's text is held as pending while it streams; the
 *    previous round's pop stays up meanwhile;
 *  - immediately before a tool runs, the pop hides;
 *  - the current round's text shows only once the action has been
 *    executed — for a navigation, when the load is issued, not after
 *    the page settles ([actionExecuted], signalled by
 *    [BrowserSession]); for any other tool, when it finishes
 *    ([toolFinished]). A screenshot tool signals neither early, so
 *    the pop is down for the whole capture; the overlay-hide during
 *    PixelCopy stays as a safety net underneath.
 *  - a round with no tool calls (the final answer) shows when the
 *    round finishes.
 *
 * Chat is untouched: this gate only decides what floats over the
 * page. Pending text is kept per owner ("main", or a sub-agent's id)
 * so a delegated sub's rounds never overwrite Main's pending text
 * while Main's delegate tool is still running.
 */
class BrowserNarrationGate(
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** One narration message. [at] is when it was shown. */
    data class Pop(val key: String, val text: String, val at: Long)

    private data class Pending(val pop: Pop, val seq: Long)

    private val lock = Any()
    private var seq = 0L

    /** conversationId -> owner -> that owner's pending round text. */
    private val pending = mutableMapOf<String, MutableMap<String, Pending>>()

    /** conversationId -> tools currently running (Main + subs). */
    private val runningTools = mutableMapOf<String, Int>()

    private val _visible = MutableStateFlow<Map<String, Pop>>(emptyMap())

    /** The pop to show over the page, per conversation. Absent = hidden. */
    val visible: StateFlow<Map<String, Pop>> = _visible.asStateFlow()

    /**
     * A round's text so far (streaming or settled). Held pending:
     * the visible pop does not change. Blank text clears the owner's
     * pending, so a tool-only round never re-shows an older message.
     */
    fun roundText(conversationId: String, owner: String, key: String, text: String) {
        synchronized(lock) {
            val byOwner = pending.getOrPut(conversationId) { mutableMapOf() }
            if (text.isBlank()) {
                byOwner.remove(owner)
            } else {
                byOwner[owner] = Pending(Pop(key, text, at = 0L), ++seq)
            }
        }
    }

    /** A round ended with no tool to run: its text shows now. */
    fun roundFinished(conversationId: String, owner: String, key: String, text: String) {
        synchronized(lock) {
            val byOwner = pending.getOrPut(conversationId) { mutableMapOf() }
            if (text.isBlank()) {
                byOwner.remove(owner)
                return
            }
            val pop = Pop(key, text, at = nowMs())
            byOwner[owner] = Pending(pop, ++seq)
            showLocked(conversationId, pop)
        }
    }

    /** Immediately before a tool runs: the pop comes down. */
    fun toolStarting(conversationId: String) {
        synchronized(lock) {
            runningTools[conversationId] = (runningTools[conversationId] ?: 0) + 1
            _visible.update { it - conversationId }
        }
    }

    /**
     * The page action itself has been executed (navigation load
     * issued, tap dispatched, …) but the tool is still waiting for
     * the page to settle and snapshot: show the current round's text
     * now instead of after the settle. Shows the newest pending text
     * for the conversation — the owner whose tool is acting set it
     * last. No-op when no tool is running, so a stray signal can
     * never resurrect an old pop.
     */
    fun actionExecuted(conversationId: String) {
        synchronized(lock) {
            if ((runningTools[conversationId] ?: 0) <= 0) return
            val newest = pending[conversationId]?.values?.maxByOrNull { it.seq } ?: return
            showLocked(conversationId, newest.pop.copy(at = nowMs()))
        }
    }

    /**
     * A tool finished. Its owner's pending text shows — unless the
     * tool was cancelled (user Stop), when the action never
     * completed and the pop stays down.
     */
    fun toolFinished(conversationId: String, owner: String, completed: Boolean) {
        synchronized(lock) {
            val running = (runningTools[conversationId] ?: 0) - 1
            if (running <= 0) runningTools.remove(conversationId)
            else runningTools[conversationId] = running
            if (!completed) return
            val own = pending[conversationId]?.get(owner) ?: return
            showLocked(conversationId, own.pop.copy(at = nowMs()))
        }
    }

    private fun showLocked(conversationId: String, pop: Pop) {
        _visible.update { it + (conversationId to pop) }
    }
}
