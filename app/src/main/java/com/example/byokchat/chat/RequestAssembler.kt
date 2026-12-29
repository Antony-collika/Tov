package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.Role
import com.example.byokchat.ai.ToolDef
import com.example.byokchat.data.CardKind
import com.example.byokchat.data.FreeRole
import com.example.byokchat.data.HistoryPolicy
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.RequestCard
import com.example.byokchat.data.RequestLayout

enum class SystemSource { USER_PROMPT, APP_ADDED }

data class SystemPart(val text: String, val source: SystemSource)

data class AssembledMessage(
    val message: AiMessage,
    val sent: Boolean,
    val dropReason: String? = null,
)

data class AssembledRequest(
    val system: String,
    val systemParts: List<SystemPart>,
    val messages: List<AssembledMessage>,
    val droppedTurnIds: List<String>,
    val totalTurns: Int,
    val turnNumbers: List<Int> = emptyList(),
    val toolDefs: List<ToolDef>,
    val estimatedTokens: Int,
    val historyTokens: Int,
) {
    val sentMessages: List<AiMessage>
        get() = messages.filter { it.sent }.mapNotNull { it.message.forRequest() }
}

object RequestAssembler {
    fun assemble(
        systemPrompt: String,
        rows: List<MessageEntity>,
        toolDefs: List<ToolDef>,
        budget: Int,
        nameForUid: (String) -> String?,
        dropToolTurnId: String? = null,
        currentReasoningEpoch: Int = 0,
        activeTurnId: String? = null,
    ): AssembledRequest = assemble(
        layout = RequestLayout.defaultLayout(systemPrompt),
        rows = rows,
        toolDefs = toolDefs,
        budget = budget,
        nameForUid = nameForUid,
        vars = emptyMap(),
        dropToolTurnId = dropToolTurnId,
        currentReasoningEpoch = currentReasoningEpoch,
        activeTurnId = activeTurnId,
    )

    fun assemble(
        layout: RequestLayout,
        rows: List<MessageEntity>,
        toolDefs: List<ToolDef>,
        budget: Int,
        nameForUid: (String) -> String?,
        vars: Map<String, String>,
        dropToolTurnId: String? = null,
        currentReasoningEpoch: Int = 0,
        activeTurnId: String? = null,
    ): AssembledRequest {
        val historyCard = layout.historyCard()
            ?: RequestCard(RequestLayout.HISTORY_ID, CardKind.HISTORY)
        val lastTurnCard = layout.lastTurnCard()
            ?: RequestCard(RequestLayout.LAST_TURN_ID, CardKind.LAST_TURN)

        val turnIds = rows.map { it.turnId }.distinct()
        val lastTurnId = turnIds.lastOrNull()
        val historyRows = if (lastTurnId == null) emptyList() else rows.filter { it.turnId != lastTurnId }
        val lastTurnRows = if (lastTurnId == null) emptyList() else rows.filter { it.turnId == lastTurnId }

        val lastPlan = if (lastTurnCard.enabled) {
            ContextBuilder.plan(
                lastTurnRows, Int.MAX_VALUE, nameForUid,
                includeErrorTurns = historyCard.includeErrorTurns,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
        } else {
            ContextBuilder.plan(emptyList(), 0, nameForUid)
        }
        val historyBudget = maxOf(0, budget - lastPlan.usedTokens)
        val compactAfterTurns = if (historyCard.compactToolResults) {
            historyCard.compactToolResultsAfterTurns.coerceIn(1, 100)
        } else {
            null
        }
        val newerTurnsAfterHistory = if (lastTurnId == null) 0 else 1
        val historyPlan = if (!historyCard.enabled) {
            ContextBuilder.plan(emptyList(), 0, nameForUid)
        } else when (historyCard.policy) {
            HistoryPolicy.LAST_N -> ContextBuilder.plan(
                historyRows, Int.MAX_VALUE, nameForUid,
                compactToolResultsAfterTurns = compactAfterTurns,
                newerTurnsAfterRows = newerTurnsAfterHistory,
                includeErrorTurns = historyCard.includeErrorTurns,
                maxTurns = historyCard.lastTurns.coerceAtLeast(1),
                dropReason = "outside last ${historyCard.lastTurns.coerceAtLeast(1)} turns",
                keepNewest = false,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
            HistoryPolicy.NO_CUT -> ContextBuilder.plan(
                historyRows, Int.MAX_VALUE, nameForUid,
                compactToolResultsAfterTurns = compactAfterTurns,
                newerTurnsAfterRows = newerTurnsAfterHistory,
                includeErrorTurns = historyCard.includeErrorTurns,
                keepNewest = false,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
            HistoryPolicy.BUDGET -> ContextBuilder.plan(
                historyRows, historyBudget, nameForUid,
                compactToolResultsAfterTurns = compactAfterTurns,
                newerTurnsAfterRows = newerTurnsAfterHistory,
                includeErrorTurns = historyCard.includeErrorTurns,
                keepNewest = false,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
        }

        val systemParts = layout.systemParts(vars) + SystemPart(
            ModelFacingText.availableToolsPrompt(toolDefs.map { it.name }),
            SystemSource.APP_ADDED,
        )
        val system = systemParts.joinToString("\n\n") { it.text }

        val messages = mutableListOf<AssembledMessage>()
        for (card in layout.cards) {
            if (!card.enabled) continue
            when (card.kind) {
                CardKind.HISTORY -> {
                    historyPlan.droppedMessages.forEach {
                        messages += AssembledMessage(it, sent = false, dropReason = historyPlan.dropReason)
                    }
                    historyPlan.messages.forEach { messages += assembled(it) }
                }
                CardKind.LAST_TURN -> {
                    lastPlan.droppedMessages.forEach {
                        messages += AssembledMessage(it, sent = false, dropReason = lastPlan.dropReason)
                    }
                    lastPlan.messages.forEach { messages += assembled(it) }
                }
                CardKind.FREE -> {
                    if (card.role == FreeRole.USER && card.text.isNotBlank()) {
                        messages += AssembledMessage(
                            AiMessage(Role.USER, text = layout.substitute(card.text, vars)),
                            sent = true,
                        )
                    }
                }
                else -> { }
            }
        }

        val numbers = TurnNumbers.effectiveTurnNumbers(rows)
        val turnNumbers = rows.map { it.turnId }.distinct().map { numbers[it] ?: 0 }
        val tagged = if (historyCard.turnTags) {
            var turn = 0
            messages.map { am ->
                if (am.message.role == Role.USER && am.message.modelVisible) {
                    val n = turnNumbers.getOrNull(turn) ?: (turn + 1)
                    turn++
                    if (am.sent) am.copy(message = am.message.copy(text = "[T$n] ${am.message.text}")) else am
                } else am
            }
        } else messages

        val toolTokens = toolDefs.sumOf {
            TokenEstimator.text(it.name + it.description + it.schema.toString())
        }
        val historyTokens = historyPlan.usedTokens + lastPlan.usedTokens
        return AssembledRequest(
            system = system,
            systemParts = systemParts,
            messages = tagged,
            droppedTurnIds = historyPlan.droppedTurnIds + lastPlan.droppedTurnIds,
            totalTurns = historyPlan.totalTurns + lastPlan.totalTurns,
            turnNumbers = turnNumbers,
            toolDefs = toolDefs,
            estimatedTokens = TokenEstimator.text(system) + toolTokens + historyTokens,
            historyTokens = historyTokens,
        )
    }

    private fun assembled(message: AiMessage): AssembledMessage =
        if (message.modelVisible) AssembledMessage(message, sent = true)
        else AssembledMessage(
            message,
            sent = false,
            dropReason = "reasoning and finished tool rounds cut after history edit",
        )
}
