package com.example.byokchat.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentActivityStatusTest {

    @Test
    fun vocabularyCoversEveryToolWithTwoPhrases() {
        assertEquals(68, AgentActivityStatus.TOOL_PHRASES.size)
        for ((tool, phrases) in AgentActivityStatus.TOOL_PHRASES) {
            assertEquals(tool, 2, phrases.size)
            for (phrase in phrases) {
                assertTrue("$tool: $phrase", phrase.startsWith("I'm "))
            }
        }
    }

    @Test
    fun eachCallPicksOneOfItsToolsTwoPhrasesAndHoldsIt() {
        var pick = 0
        val status = AgentActivityStatus { pick }
        val first = status.begin("c1", "chat", null, "web_click")
        assertEquals(
            AgentActivityStatus.TOOL_PHRASES.getValue("web_click")[0],
            status.activeTools.value.single().phrase,
        )
        pick = 1
        val second = status.begin("c2", "chat", null, "web_click")
        assertEquals(
            AgentActivityStatus.TOOL_PHRASES.getValue("web_click")[1],
            status.activeTools.value.last().phrase,
        )
        assertEquals(
            AgentActivityStatus.TOOL_PHRASES.getValue("web_click")[0],
            status.activeTools.value.first().phrase,
        )
        status.finish(second)
        assertEquals(
            "web_click",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
        assertEquals(
            ActiveToolPhase.RUNNING,
            AgentActivityStatus.latest(status.activeTools.value)?.phase,
        )
        status.finish(first)
        assertEquals(
            ActiveToolPhase.HELD,
            AgentActivityStatus.latest(status.activeTools.value)?.phase,
        )
    }

    @Test
    fun heldPhraseBridgesToolGapUntilTurnFinishes() {
        val status = AgentActivityStatus { 0 }
        val first = status.begin("c1", "chat", null, "web_click", turnId = "t1")
        status.finish(first)
        assertEquals(
            "web_click",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
        val second = status.begin("c2", "chat", null, "web_scroll", turnId = "t1")
        assertEquals(
            ActiveToolPhase.RUNNING,
            AgentActivityStatus.latest(status.activeTools.value)?.phase,
        )
        status.finish(second)
        assertEquals(
            "web_scroll",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
        status.clearHeldForTurn("other")
        assertEquals(
            "web_scroll",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
        status.clearHeldForTurn("t1")
        assertTrue(status.activeTools.value.isEmpty())
        assertNull(AgentActivityStatus.latest(status.activeTools.value))
    }

    @Test
    fun newestCallWinsAndPreviousResurfaces() {
        val status = AgentActivityStatus { 0 }
        val first = status.begin("c1", "chat", null, "text_read")
        val second = status.begin("c2", "chat", "bob", "web_scroll")
        assertEquals(
            "web_scroll",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
        assertEquals(
            "text_read",
            AgentActivityStatus.latest(
                status.activeTools.value,
                conversationId = "chat",
                agentId = null,
                filterAgent = true,
            )?.toolName,
        )
        assertNull(
            AgentActivityStatus.latest(
                status.activeTools.value,
                conversationId = "other",
            ),
        )
        status.finish(second)
        assertEquals(
            "text_read",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
        status.finish(first)
        status.clearHeldForAgent("chat", "bob")
        assertEquals(
            "text_read",
            AgentActivityStatus.latest(status.activeTools.value)?.toolName,
        )
    }

    @Test
    fun idlePhraseIsChosenOncePerIdleStretch() {
        var pick = 2
        val status = AgentActivityStatus { pick }
        assertEquals("I'm snoozing 💤", status.idlePhrase.value)
        assertEquals("I'm snoozing 💤", status.idlePhrase.value)
        pick = 1
        status.refreshIdlePhrase()
        assertEquals("I'm recharging 🔋", status.idlePhrase.value)
        assertEquals(4, AgentActivityStatus.IDLE_PHRASES.size)
    }

    @Test
    fun approvalPhaseIsRecordedOnTheCall() {
        val status = AgentActivityStatus { 0 }
        val id = status.begin("c1", "chat", null, "file_manage")
        status.setPhase(id, ActiveToolPhase.WAITING_APPROVAL)
        assertEquals(
            ActiveToolPhase.WAITING_APPROVAL,
            status.activeTools.value.single().phase,
        )
        status.setPhase(id, ActiveToolPhase.RUNNING)
        assertEquals(
            ActiveToolPhase.RUNNING,
            status.activeTools.value.single().phase,
        )
        status.finish(id)
    }
}
