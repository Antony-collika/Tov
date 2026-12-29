package com.example.byokchat.tools

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationBrokerTest {
    private fun req(
        risk: Risk,
        turn: String = "t1",
        agent: String = "Main",
        round: String = "main:t1",
    ) = ConfirmRequest("tool", "x.y", risk, "detail", turn, agentName = agent, scopeId = round)

    @Test fun allowAllCoversLaterRequestsOfTheSameScope() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE)
        val answer = async { b.ask(first) }
        yield()
        b.allowAllInScope(first)
        assertTrue(answer.await().isApproved)
        assertTrue(b.ask(req(Risk.WRITE)).isApproved)
        assertTrue(b.pending.value.isEmpty())
    }

    @Test fun allowAllAlsoAnswersRequestsAlreadyWaiting() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE)
        val second = req(Risk.WRITE)
        val a1 = async { b.ask(first) }
        val a2 = async { b.ask(second) }
        yield()
        assertEquals(2, b.pending.value.size)
        b.allowAllInScope(first)
        assertTrue(a1.await().isApproved)
        assertTrue(a2.await().isApproved)
    }

    @Test fun deleteIsNeverCoveredAndAlwaysAsked() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE)
        val a1 = async { b.ask(first) }
        yield()
        b.allowAllInScope(first)
        a1.await()

        val del = req(Risk.DELETE)
        val a2 = async { b.ask(del) }
        yield()
        assertFalse(a2.isCompleted)
        assertEquals(1, b.pending.value.size)
        b.resolve(del, false)
        assertEquals(ApprovalOutcome.Denied(), a2.await())
    }

    @Test fun otherScopesAreNotCovered() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE, agent = "Bob", round = "sub:bob:111")
        val a1 = async { b.ask(first) }
        yield()
        b.allowAllInScope(first)
        a1.await()

        val other = req(Risk.WRITE, agent = "Bob", round = "sub:bob:222")
        val a2 = async { b.ask(other) }
        yield()
        assertFalse(a2.isCompleted)
        b.resolve(other, true)
        assertTrue(a2.await().isApproved)
    }

    @Test fun otherAgentsAreNotCovered() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE, agent = "Bob", round = "sub:bob:111")
        val a1 = async { b.ask(first) }
        yield()
        b.allowAllInScope(first)
        a1.await()

        val other = req(Risk.WRITE, agent = "Danny", round = "sub:danny:111")
        val a2 = async { b.ask(other) }
        yield()
        assertFalse(a2.isCompleted)
        b.resolve(other, true)
        assertTrue(a2.await().isApproved)
    }

    @Test fun endTurnForgetsThePermission() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE)
        val a1 = async { b.ask(first) }
        yield()
        b.allowAllInScope(first)
        a1.await()
        b.endTurn("t1")

        val again = req(Risk.WRITE)
        val a2 = async { b.ask(again) }
        yield()
        assertFalse(a2.isCompleted)
        b.resolve(again, false)
        assertEquals(ApprovalOutcome.Denied(), a2.await())
    }

    @Test fun endRunForgetsThePermission() = runBlocking {
        val b = ConfirmationBroker()
        val first = req(Risk.WRITE, agent = "Bob", round = "sub:bob:111")
        val a1 = async { b.ask(first) }
        yield()
        b.allowAllInScope(first)
        a1.await()
        b.endRun("sub:bob:111")

        val again = req(Risk.WRITE, agent = "Bob", round = "sub:bob:111")
        val a2 = async { b.ask(again) }
        yield()
        assertFalse(a2.isCompleted)
        b.resolve(again, false)
        assertEquals(ApprovalOutcome.Denied(), a2.await())
    }

    @Test fun denialCarriesOptionalReason() = runBlocking {
        val b = ConfirmationBroker()
        val req = req(Risk.WRITE)
        val answer = async { b.ask(req) }
        yield()
        b.resolve(req, false, "Wrong folder")
        assertEquals(ApprovalOutcome.Denied("Wrong folder"), answer.await())
        assertEquals(
            "User denied. Reason: \"Wrong folder\"",
            ApprovalOutcome.Denied("Wrong folder").resultText(),
        )
        assertEquals("User denied.", ApprovalOutcome.Denied().resultText())
        assertEquals("User denied.", ApprovalOutcome.Denied("  ").resultText())
    }

    @Test fun allowAllLabelNamesTheAgentAndScope() {
        assertEquals(
            "Allow Ask-first tools by Main in this turn",
            req(Risk.WRITE).allowAllLabel,
        )
        assertEquals(
            "Allow Ask-first tools by Bob in this run",
            req(Risk.WRITE, agent = "Bob", round = "sub:bob:111").allowAllLabel,
        )
    }

    @Test fun requestNamesTheAskingAgent() {
        assertEquals("Main", req(Risk.WRITE).agentName)
        assertEquals("Bob", req(Risk.WRITE, agent = "Bob").agentName)
    }
}
