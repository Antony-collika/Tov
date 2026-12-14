package com.example.byokchat.chat

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.Role
import com.example.byokchat.data.ConversationEntity
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.resolveGlobalHistoryEditing
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Edit-history reasoning reset (14/12/2026): cut present + past, keep
 * future. Assembly is the request boundary; DB/UI/log artifacts remain.
 */
class EditHistoryReasoningTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    private fun turnRows(turn: Int, epoch: Int, startSeq: Long): List<MessageEntity> {
        val turnId = "t$turn"
        val calls = json.encodeToString(
            callsSer,
            listOf(AiToolCall("call-$turn", "time_now", "{}", signature = "sig-call-$turn")),
        )
        val replay = """[{"type":"reasoning","id":"rs_$turn","encrypted_content":"enc-$turn"},""" +
            """{"type":"message","role":"assistant","content":[{"type":"output_text","text":"A$turn"}]}]"""
        fun row(id: String, seq: Long, role: String, text: String, extra: MessageEntity.() -> MessageEntity = { this }) =
            MessageEntity(
                id = id, conversationId = "c1", turnId = turnId, turnNo = turn,
                seq = seq, role = role, text = text, createdAt = seq,
                reasoningEpoch = epoch,
            ).extra()
        return listOf(
            row("u$turn", startSeq, "user", "Q$turn"),
            row("a$turn-tool", startSeq + 1, "assistant", "") {
                copy(toolCallsJson = calls, reasoningText = "thinking $turn", reasoningProvider = "custom")
            },
            row("r$turn", startSeq + 2, "tool", "tool fact $turn") {
                copy(toolCallId = "call-$turn", toolUid = "time.now", toolName = "time_now")
            },
            row("a$turn", startSeq + 3, "assistant", "A$turn") {
                copy(
                    thoughtSignature = "sig-text-$turn",
                    reasoningText = "thinking $turn",
                    reasoningReplay = replay,
                    reasoningProvider = "openai",
                )
            },
        )
    }

    private fun rows(turns: IntRange, epoch: Int): List<MessageEntity> =
        turns.flatMap { turnRows(it, epoch, (it - 1) * 4L + 1) }

    private fun assemble(
        rows: List<MessageEntity>,
        epoch: Int,
        activeTurnId: String? = null,
    ) = RequestAssembler.assemble(
        systemPrompt = "Be helpful",
        rows = rows,
        toolDefs = emptyList(),
        budget = 1_000_000,
        nameForUid = { null },
        currentReasoningEpoch = epoch,
        activeTurnId = activeTurnId,
    )

    @Test
    fun editTurn3Of5CutsAllExistingReasoningAndTools() {
        // All 5 turns existed before the edit (epoch 0); conversation is
        // now epoch 1. Boundary is edit moment, not edited turn position.
        val out = assemble(rows(1..5, epoch = 0), epoch = 1)
        assertEquals(
            listOf("Q1", "A1", "Q2", "A2", "Q3", "A3", "Q4", "A4", "Q5", "A5"),
            out.sentMessages.map { it.text },
        )
        assertTrue(out.sentMessages.none { it.role == Role.TOOL })
        assertTrue(out.sentMessages.all { it.toolCalls.isEmpty() })
        assertTrue(out.sentMessages.all { it.reasoningText == null })
        assertTrue(out.sentMessages.all { it.reasoningReplay == null })
        assertTrue(out.sentMessages.all { it.thoughtSignature == null })
        // Artifacts retained for Preview/UI/log: cut rows are present in
        // assembled messages, marked not sent, reasoning still readable.
        val cut = out.messages.filter { !it.sent && it.message.reasoningCut }
        assertEquals(10, cut.size) // blank tool-call row + tool result per turn
        assertTrue(cut.any { it.message.text == "tool fact 3" })
        assertTrue(out.messages.any { it.message.reasoningText == "thinking 3" && it.message.reasoningCut })
    }

    @Test
    fun turnsAfterEditKeepReasoningAndSecondEditCutsAgain() {
        val afterFirstEdit = rows(1..5, epoch = 0) + rows(6..8, epoch = 1)
        val out = assemble(afterFirstEdit, epoch = 1)
        val sentText = out.sentMessages.map { it.text }
        assertTrue(sentText.containsAll(listOf("tool fact 6", "tool fact 7", "tool fact 8")))
        assertFalse(sentText.contains("tool fact 5"))
        assertTrue(out.sentMessages.any { it.reasoningText == "thinking 8" && !it.reasoningCut })
        assertTrue(out.sentMessages.filter { it.text in listOf("A1", "A2", "A3", "A4", "A5") }
            .all { it.reasoningText == null && it.toolCalls.isEmpty() })

        // Second edit: epoch 2 cuts all 8 existing; turn 9 (epoch 2) keeps.
        val afterSecondEdit = afterFirstEdit + rows(9..9, epoch = 2)
        val out2 = assemble(afterSecondEdit, epoch = 2)
        val sent2 = out2.sentMessages.map { it.text }
        assertFalse(sent2.contains("tool fact 8"))
        assertTrue(sent2.contains("tool fact 9"))
        assertTrue(out2.sentMessages.any { it.reasoningText == "thinking 9" })
        assertTrue(out2.sentMessages.filter { it.text.startsWith("A") && it.text != "A9" }
            .all { it.reasoningText == null })
    }

    @Test
    fun unfinishedToolLoopKeepsReasoningUntilFinishThenCut() {
        val existing = rows(1..2, epoch = 0)
        val during = assemble(existing, epoch = 1, activeTurnId = "t2")
        assertTrue(during.sentMessages.map { it.text }.contains("tool fact 2"))
        assertFalse(during.sentMessages.map { it.text }.contains("tool fact 1"))
        assertTrue(during.sentMessages.any { it.reasoningText == "thinking 2" && !it.reasoningCut })

        val after = assemble(existing, epoch = 1, activeTurnId = null)
        assertFalse(after.sentMessages.map { it.text }.contains("tool fact 2"))
        assertTrue(after.sentMessages.all { it.reasoningText == null })
    }

    @Test
    fun ghostTurnTextIsSentWhileEarlierReasoningIsCut() {
        val ghost = listOf(
            MessageEntity(
                id = "g-u", conversationId = "c1", turnId = "ghost", turnNo = 1,
                seq = 5, role = "user", text = "ghost Q", ghost = true,
                createdAt = 5, reasoningEpoch = 1,
            ),
            MessageEntity(
                id = "g-a", conversationId = "c1", turnId = "ghost", turnNo = 1,
                seq = 6, role = "assistant", text = "ghost A", ghost = true,
                createdAt = 6, reasoningEpoch = 1,
            ),
        )
        val out = assemble(rows(1..1, epoch = 0) + ghost, epoch = 1)
        assertEquals(listOf("Q1", "A1", "ghost Q", "ghost A"), out.sentMessages.map { it.text })
        assertTrue(out.sentMessages.all { it.reasoningText == null && it.toolCalls.isEmpty() })
    }

    @Test
    fun plainRegenerateRetryAndTailDeleteDoNotResetReasoning() {
        // Plain regenerate and retry pass no replacement question.
        assertFalse(HistoryEditPolicy.regenerateResetsReasoning("Q1", null))
        // Edit & regenerate with unchanged text is plain regenerate.
        assertFalse(HistoryEditPolicy.regenerateResetsReasoning("Q1", "Q1"))
        // An actual question edit changes the remaining reality.
        assertTrue(HistoryEditPolicy.regenerateResetsReasoning("Q1", "Q1 edited"))

        // Deleting the tail only truncates; deleting before later rows
        // changes the remaining history.
        assertFalse(HistoryEditPolicy.deleteResetsReasoning(deletedTurnMaxSeq = 12, conversationMaxSeq = 12))
        assertTrue(HistoryEditPolicy.deleteResetsReasoning(deletedTurnMaxSeq = 8, conversationMaxSeq = 12))
    }

    @Test
    fun historyEditingSwitchIsGlobalAndDefaultsOff() {
        // No configured global value and no legacy per-conversation
        // enablement: off for every conversation.
        assertFalse(resolveGlobalHistoryEditing(null, legacyAnyConversationEnabled = false))
        // Legacy PR build enabled editing in at least one conversation:
        // that seeds the one global switch on.
        assertTrue(resolveGlobalHistoryEditing(null, legacyAnyConversationEnabled = true))
        // Once configured, the global value wins over stale legacy flags
        // in either direction, so toggling it applies app-wide.
        assertFalse(resolveGlobalHistoryEditing(false, legacyAnyConversationEnabled = true))
        assertTrue(resolveGlobalHistoryEditing(true, legacyAnyConversationEnabled = false))
    }

    @Test
    fun externalSemanticEditDetection() {
        val existing = rows(1..2, epoch = 0).filter { it.role != "tool" && it.text.isNotBlank() }
        fun parsed(messages: List<ParsedHistoryMessage>, title: String = "Chat") =
            ParsedHistory(session = "c1", title = title, created = null, nextTurn = 3, messages = messages)
        val base = existing.map {
            ParsedHistoryMessage(it.id, it.turnNo, it.role, it.text, ghost = it.ghost)
        }
        val synced = existing.map { it.id }.toSet()
        assertFalse(isSemanticHistoryEdit(existing, parsed(base), synced) { it })
        // Title-only and whitespace-only do not trigger.
        assertFalse(isSemanticHistoryEdit(existing, parsed(base, title = "Renamed"), synced) { it })
        val whitespace = base.mapIndexed { i, m -> if (i == 0) m.copy(text = "  ${m.text}  \n\n") else m }
        assertFalse(isSemanticHistoryEdit(existing, parsed(whitespace), synced) { it })
        // Text edit, added message and deleted synced message trigger.
        val edited = base.mapIndexed { i, m -> if (i == 1) m.copy(text = "B1") else m }
        assertTrue(isSemanticHistoryEdit(existing, parsed(edited), synced) { it })
        assertTrue(isSemanticHistoryEdit(existing, parsed(base + ParsedHistoryMessage("new", 3, "user", "Q3")), synced) { it })
        assertTrue(isSemanticHistoryEdit(existing, parsed(base.dropLast(1)), synced) { it })
    }

    @Test
    fun metaPersistsEpochWarningNoticeAndArtifacts() {
        val conv = ConversationEntity(
            id = "conv-abcdefgh", title = "Chat",
            createdAt = 1_700_000_000_000, updatedAt = 1_700_000_000_000,
            reasoningEpoch = 2, historyEditWarningShown = true,
            pendingHistoryEditNotice = true,
            pendingHistoryEditError = "disk full",
        )
        val meta = HistoryExporter.renderMeta(conv, rows(1..1, epoch = 0))
        val parsed = HistoryMdParser.parseMeta(meta)
        assertEquals(2, parsed.reasoning_epoch)
        assertTrue(parsed.history_edit_warning_shown)
        assertTrue(parsed.pending_history_edit_notice)
        assertEquals("disk full", parsed.pending_history_edit_error)
        assertEquals(0, parsed.messages.getValue("a1").reasoning_epoch)
        assertEquals(0, parsed.messages.getValue("a1-tool").reasoning_epoch)
        val round = parsed.messages.getValue("a1-tool").tool_rounds.single()
        assertEquals("sig-call-1", round.signature)
        assertEquals("tool fact 1", round.result)
        assertEquals(0, round.reasoning_epoch)
        // The app-wide switch is not mirrored per session. Meta written
        // by the short-lived per-conversation build still parses, with
        // its stale switch field ignored.
        assertFalse(meta.contains("history_editing_enabled"))
        val legacyMeta = meta.replaceFirst(
            "\"history_edit_warning_shown\":true",
            "\"history_edit_warning_shown\":true,\"history_editing_enabled\":true",
        )
        assertEquals(2, HistoryMdParser.parseMeta(legacyMeta).reasoning_epoch)
    }
}
