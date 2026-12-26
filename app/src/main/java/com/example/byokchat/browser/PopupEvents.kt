package com.example.byokchat.browser

data class PopupEvent(
    val opened: Boolean,
    val url: String,
    val tabId: String? = null,
    val closedRedirecting: Boolean = false,
)

class PopupEventQueue {

    private val events = ArrayDeque<PopupEvent>()

    @Synchronized
    fun enqueue(event: PopupEvent) {
        events.addLast(event)
        while (events.size > MAX_QUEUED) events.removeFirst()
    }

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
