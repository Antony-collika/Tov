package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupEventsTest {

    @Test
    fun noEventsNoPopupLine() {
        assertTrue(PopupEventQueue().drainLines().isEmpty())
    }

    @Test
    fun openedPopupReportedOnceWithTabId() {
        val queue = PopupEventQueue()
        queue.enqueue(PopupEvent(opened = true, url = "https://ads.example/x", tabId = "abc123"))
        assertEquals(
            listOf("popup: opened in background tab [tab_id=abc123] https://ads.example/x"),
            queue.drainLines(),
        )
        // Reported once: the next result carries no popup line.
        assertTrue(queue.drainLines().isEmpty())
    }

    @Test
    fun blockedPopupReportedWithAndWithoutUrl() {
        val queue = PopupEventQueue()
        queue.enqueue(PopupEvent(opened = false, url = "https://ads.example/y"))
        queue.enqueue(PopupEvent(opened = false, url = ""))
        assertEquals(
            listOf("popup: blocked https://ads.example/y", "popup: blocked"),
            queue.drainLines(),
        )
    }

    @Test
    fun manyPopupsAreCappedWithRemainderCount() {
        val queue = PopupEventQueue()
        repeat(8) { i ->
            queue.enqueue(PopupEvent(opened = true, url = "https://ads.example/$i", tabId = "t$i"))
        }
        val lines = queue.drainLines()
        assertEquals(PopupEventQueue.MAX_REPORTED + 1, lines.size)
        assertEquals("popup: +3 more", lines.last())
    }
}
