package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.Role
import com.example.byokchat.data.ContextLimits
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.images
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class ContextPlan(
    val messages: List<AiMessage>,
    val usedTokens: Int,
    val totalTurns: Int,
    val droppedTurns: Int,
    val droppedTurnIds: List<String> = emptyList(),
    val droppedMessages: List<AiMessage> = emptyList(),
    val dropReason: String = "over budget",
)

object ContextBuilder {
    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    const val COMPACT_TOOL_RESULT_CHARS = 500

    fun budget(cfg: ProviderConfig, model: String, system: String, toolTokens: Int): Int {
        val limit = ContextLimits.forModel(cfg, model)
        val reserve = cfg.maxOutputTokens + TokenEstimator.text(system) + toolTokens + 400
        return maxOf(limit - reserve, limit / 4)
    }

    fun plan(
        rows: List<MessageEntity>,
        budget: Int,
        nameForUid: (String) -> String?,
        compactToolResultsAfterTurns: Int? = null,
        newerTurnsAfterRows: Int = 0,
        includeErrorTurns: Boolean = false,
        maxTurns: Int? = null,
        dropReason: String = "over budget",
        keepNewest: Boolean = true,
        dropToolTurnId: String? = null,
        currentReasoningEpoch: Int = 0,
        activeTurnId: String? = null,
    ): ContextPlan {
        val effectiveRows = if (dropToolTurnId == null) rows
        else rows.filterNot { it.role == "tool" && it.turnId == dropToolTurnId }
        val turns = LinkedHashMap<String, MutableList<MessageEntity>>()
        effectiveRows.forEach { turns.getOrPut(it.turnId) { mutableListOf() }.add(it) }
        val turnNumbers = TurnNumbers.effectiveTurnNumbers(effectiveRows)
        val converted = turns.entries
            .map { (turnId, rs) ->
                val servingTurn = rs.any { it.role == "user" } &&
                    rs.none { it.role == "assistant" && it.sender == null }
                turnId to sanitize(rs.flatMap { r ->
                    toAiList(
                        r, nameForUid, includeErrorTurns,
                        reasoningCut = r.reasoningEpoch < currentReasoningEpoch && turnId != activeTurnId,
                        includeSender = servingTurn,
                    )
                })
            }
            .filter { it.second.isNotEmpty() }
        val screenshotCompacted = compactOldScreenshotsInTurns(converted)
        val turnOrder = effectiveRows.map { it.turnId }.distinct()
        val ageByTurnId = turnOrder.mapIndexed { index, turnId ->
            turnId to (newerTurnsAfterRows.coerceAtLeast(0) +
                (turnOrder.size - 1 - index))
        }.toMap()
        val compacted = if (compactToolResultsAfterTurns == null) {
            screenshotCompacted
        } else {
            val afterTurns = compactToolResultsAfterTurns.coerceIn(1, 100)
            screenshotCompacted.mapIndexed { index, (turnId, msgs) ->
                val turnNo = turnNumbers[turnId] ?: index + 1
                val age = ageByTurnId[turnId] ?: 0
                turnId to msgs.map { m ->
                    if (age > afterTurns && m.modelVisible &&
                        m.role == Role.TOOL &&
                        m.text.length > COMPACT_TOOL_RESULT_CHARS
                    ) {
                        m.copy(
                            text = ModelFacingText.compactedToolResult(
                                m.toolName ?: "tool", m.text.length, turnNo,
                            ),
                        )
                    } else m
                }
            }
        }

        val keep = ArrayDeque<Pair<String, List<AiMessage>>>()
        var used = 0
        for ((turnId, turn) in compacted.asReversed()) {
            val cost = turn.sumOf { TokenEstimator.message(it) }
            if (used + cost > budget && (keep.isNotEmpty() || !keepNewest)) break
            keep.addFirst(turnId to turn)
            used += cost
        }
        if (maxTurns != null) {
            while (keep.size > maxTurns) {
                val removed = keep.removeFirst()
                used -= removed.second.sumOf { TokenEstimator.message(it) }
            }
        }
        val keptIds = keep.map { it.first }.toSet()
        val dropped = compacted.filter { (turnId, _) -> turnId !in keptIds }
        return ContextPlan(
            messages = keep.flatMap { it.second },
            usedTokens = used,
            totalTurns = compacted.size,
            droppedTurns = compacted.size - keep.size,
            droppedTurnIds = dropped.map { it.first },
            droppedMessages = dropped.flatMap { it.second },
            dropReason = dropReason,
        )
    }

    private fun toAiList(
        m: MessageEntity,
        nameForUid: (String) -> String?,
        includeErrorTurns: Boolean = false,
        reasoningCut: Boolean = false,
        includeSender: Boolean = false,
    ): List<AiMessage> {
        val base = toAi(m, nameForUid, includeErrorTurns, reasoningCut, includeSender) ?: return emptyList()
        val images = if (m.role == "tool") m.images() else emptyList()
        if (images.isEmpty()) return listOf(base)
        return listOf(
            base,
            AiMessage(
                Role.USER,
                text = ModelFacingText.SCREENSHOT_FOLLOW_UP,
                imagePaths = images,
                toolCallId = m.toolCallId,
                isToolScreenshot = true,
                reasoningEpoch = m.reasoningEpoch,
                reasoningCut = reasoningCut,
                modelVisible = !reasoningCut,
            ),
        )
    }

    fun compactOldScreenshots(messages: List<AiMessage>): List<AiMessage> {
        val last = messages.indexOfLast { it.modelVisible && it.isToolScreenshot && it.imagePaths.isNotEmpty() }
        if (last < 0) return messages
        return messages.mapIndexed { index, m ->
            if (index < last && m.modelVisible && m.isToolScreenshot && m.imagePaths.isNotEmpty()) {
                m.copy(text = ModelFacingText.SCREENSHOT_COMPACTED, imagePaths = emptyList())
            } else m
        }
    }

    private fun compactOldScreenshotsInTurns(
        turns: List<Pair<String, List<AiMessage>>>,
    ): List<Pair<String, List<AiMessage>>> {
        val flat = compactOldScreenshots(turns.flatMap { it.second })
        var offset = 0
        return turns.map { (turnId, msgs) ->
            val slice = flat.subList(offset, offset + msgs.size)
            offset += msgs.size
            turnId to slice
        }
    }

    private fun toAi(
        m: MessageEntity,
        nameForUid: (String) -> String?,
        includeErrorTurns: Boolean = false,
        reasoningCut: Boolean = false,
        includeSender: Boolean = false,
    ): AiMessage? = when (m.role) {
        "user" -> AiMessage(
            Role.USER,
            text = if (m.images().isEmpty()) m.text
            else m.text + "\n" + ModelFacingText.ATTACHED_IMAGE_NOTE,
            imagePaths = m.images(),
            reasoningEpoch = m.reasoningEpoch,
        )
        "assistant" -> {
            if (m.sender != null && !includeSender) null
            else if (m.status == "error" && includeErrorTurns) {
                AiMessage(
                    Role.ASSISTANT, text = m.text.ifBlank { m.error ?: "" },
                    reasoningEpoch = m.reasoningEpoch, reasoningCut = reasoningCut,
                )
            } else if (m.status != "done") null
            else {
                val calls = m.toolCallsJson
                    ?.let { runCatching { json.decodeFromString(callsSer, it) }.getOrNull() }
                    .orEmpty()
                    .map { c -> c.uid?.takeIf { it.isNotEmpty() }?.let(nameForUid)?.let { n -> c.copy(name = n) } ?: c }
                val reasoningProvider = m.reasoningProvider?.takeIf { it != "anthropic" }
                AiMessage(
                    Role.ASSISTANT, text = m.text, toolCalls = calls,
                    thoughtSignature = m.thoughtSignature,
                    reasoningText = if (reasoningProvider == null) null else m.reasoningText,
                    reasoningReplay = if (reasoningProvider == null) null else m.reasoningReplay,
                    reasoningProvider = reasoningProvider,
                    reasoningEpoch = m.reasoningEpoch,
                    reasoningCut = reasoningCut,
                    modelVisible = !(reasoningCut && m.text.isBlank()),
                )
            }
        }
        "tool" -> AiMessage(
            Role.TOOL,
            text = m.text,
            toolCallId = m.toolCallId,
            toolName = m.toolUid?.takeIf { it.isNotEmpty() }?.let(nameForUid) ?: m.toolName,
            isError = m.toolIsError,
            reasoningEpoch = m.reasoningEpoch,
            reasoningCut = reasoningCut,
            modelVisible = !reasoningCut,
        )
        else -> null
    }

    private fun sanitize(msgs: List<AiMessage>): List<AiMessage> {
        val resultIds = msgs.filter { it.role == Role.TOOL }.mapNotNull { it.toolCallId }.toSet()
        val withCalls = msgs.mapNotNull { m ->
            if (m.role != Role.ASSISTANT) m
            else {
                val c = m.toolCalls.filter { it.id in resultIds }
                val fixed = m.copy(toolCalls = c)
                if (fixed.text.isBlank() && c.isEmpty() && !fixed.reasoningCut) null else fixed
            }
        }
        val callIds = withCalls.flatMap { it.toolCalls }.map { it.id }.toSet()
        val paired = withCalls.filter { m ->
            when {
                m.role == Role.TOOL -> m.toolCallId in callIds
                m.isToolScreenshot -> m.toolCallId in callIds
                else -> true
            }
        }
        return orderToolResults(paired)
    }

    private fun orderToolResults(msgs: List<AiMessage>): List<AiMessage> {
        val remaining = msgs.toMutableList()
        val out = ArrayList<AiMessage>(msgs.size)
        while (remaining.isNotEmpty()) {
            val m = remaining.removeAt(0)
            out += m
            if (m.role == Role.ASSISTANT && m.toolCalls.isNotEmpty()) {
                val wanted = m.toolCalls.map { it.id }.toSet()
                val it = remaining.iterator()
                while (it.hasNext()) {
                    val r = it.next()
                    if (r.role == Role.TOOL && r.toolCallId in wanted) {
                        out += r
                        it.remove()
                    }
                }
            }
        }
        return out
    }
}
