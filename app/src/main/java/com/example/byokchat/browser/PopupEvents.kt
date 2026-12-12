package com.example.byokchat.browser

/**
 * Popup reporting in tool results (Duy, 12/12/2026): popups still
 * open as background tabs (a decent page opening another tab is
 * normal), but the agent must be told what just happened. Each
 * popup — opened or blocked — is queued here and reported once, in
 * the next tool result, next to the state line. The current page
 * stays the main snapshot; the agent decides whether to switch to
 * the popup tab (web_switch_tab) or close it (web_close_tab).
 */
data class PopupEvent(
    /** True: opened as a background tab. False: blocked. */
    val opened: Boolean,
    /** Destination URL; may be blank for a blocked popup. */
    val url: String,
    /** The new background tab's id, when one was opened. */
    val tabId: String? = null,
    /**
     * True when a self-opened popup background tab was auto-closed
     * for redirecting across domains without settling; [url] is
     * the last URL it reached.
     */
    val closedRedirecting: Boolean = false,
)

class PopupEventQueue {

    private val events = ArrayDeque<PopupEvent>()

    @Synchronized
    fun enqueue(event: PopupEvent) {
        events.addLast(event)
        // A page spraying popups must not grow this without bound;
        // the oldest unreported ones fall off.
        while (events.size > MAX_QUEUED) events.removeFirst()
    }

    /**
     * Report lines for everything queued, then clear: each event is
     * reported exactly once. Empty when nothing happened, so a
     * normal result carries no popup line at all.
     */
    @Synchronized
    fun drainLines(): List<String> {
        if (events.isEmpty()) return emptyList()
        val drained = events.toList()
        events.clear()
        return format(drained)
    }

    companion object {
        const val MAX_QUEUED = 20
        const val MAX_REPORTED = 5

        fun format(events: List<PopupEvent>): List<String> {
            val lines = events.take(MAX_REPORTED).map { event ->
                when {
                    event.closedRedirecting ->
                        "popup: closed background tab that kept redirecting ${event.url}"
                    event.opened && event.tabId != null ->
                        "popup: opened in background tab [tab_id=${event.tabId}] ${event.url}"
                    event.opened ->
                        "popup: opened in background tab ${event.url}"
                    event.url.isNotBlank() ->
                        "popup: blocked ${event.url}"
                    else -> "popup: blocked"
                }
            }
            val rest = events.size - MAX_REPORTED
            return if (rest > 0) lines + "popup: +$rest more" else lines
        }
    }
}
