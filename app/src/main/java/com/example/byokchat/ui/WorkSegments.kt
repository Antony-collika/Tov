package com.example.byokchat.ui

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.chat.ToolErrorBlocker
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.tools.ApprovalText
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val callsSer = ListSerializer(AiToolCall.serializer())

sealed interface WorkStep {
    data class Tool(val call: AiToolCall, val result: MessageEntity?) : WorkStep
    data class Reasoning(val text: String) : WorkStep
}

data class WorkSegment(
    val turnId: String,
    val sender: String?,
    val anchorId: String,
    val steps: List<WorkStep>,
    val startedAt: Long,
    val lastActivityAt: Long,
    val approvalWaitMs: Long = 0,
) {
    val toolSteps: List<WorkStep.Tool> get() = steps.filterIsInstance<WorkStep.Tool>()
    val hasTools: Boolean get() = toolSteps.isNotEmpty()
}

fun isSuccessfulWriteResult(result: MessageEntity?): Boolean {
    if (result == null || result.toolIsError) return false
    if (result.text == ModelFacingText.INTERRUPTED) return false
    if (result.text.contains(ToolErrorBlocker.REFUSAL_MARKER)) return false
    if (ApprovalText.classificationOf(result.text) != null) return false
    return true
}

private fun parseCalls(toolCallsJson: String?): List<AiToolCall> =
    runCatching { Json.decodeFromString(callsSer, toolCallsJson ?: "[]") }.getOrDefault(emptyList())

fun groupWorkSegments(messages: List<MessageEntity>, results: ToolResults): List<WorkSegment> {
    val segments = mutableListOf<WorkSegment>()
    var current: MutableList<MessageEntity>? = null
    fun flush() {
        val rows = current ?: return
        current = null
        val steps = rows.flatMap { row ->
            val reasoning = if (!row.reasoningText.isNullOrBlank()) {
                listOf(WorkStep.Reasoning(row.reasoningText!!))
            } else {
                emptyList()
            }
            val tools = parseCalls(row.toolCallsJson).map { call ->
                WorkStep.Tool(call, results.byCallId[call.id])
            }
            reasoning + tools
        }
        if (steps.isEmpty()) return
        segments.add(
            WorkSegment(
                turnId = rows.first().turnId,
                sender = rows.first().sender,
                anchorId = rows.first().id,
                steps = steps,
                startedAt = rows.first().createdAt,
                lastActivityAt = maxOf(
                    rows.maxOf { it.createdAt },
                    steps.filterIsInstance<WorkStep.Tool>().mapNotNull { it.result?.createdAt }.maxOrNull() ?: 0L,
                ),
                approvalWaitMs = steps.filterIsInstance<WorkStep.Tool>()
                    .sumOf { it.result?.approvalWaitMs ?: 0L },
            ),
        )
    }
    for (m in messages) {
        if (m.role == "tool") continue
        if (m.role != "assistant") {
            flush()
            continue
        }
        val calls = parseCalls(m.toolCallsJson)
        val hasReasoning = !m.reasoningText.isNullOrBlank()
        if (calls.isEmpty() && !hasReasoning) {
            flush()
            continue
        }
        val cur = current
        if (cur == null || cur.first().turnId != m.turnId || cur.first().sender != m.sender) {
            flush()
            current = mutableListOf()
        }
        current!!.add(m)
        if (m.text.isNotBlank()) flush()
    }
    flush()
    return segments
}

fun segmentHosts(segments: List<WorkSegment>, messages: List<MessageEntity>): Map<String, String?> {
    val anchorIds = segments.map { it.anchorId }.toSet()
    val indexById = messages.mapIndexed { i, m -> m.id to i }.toMap()
    return segments.associate { seg ->
        val anchorIdx = indexById[seg.anchorId]
        var host: String? = null
        if (anchorIdx != null) {
            val anchorRow = messages[anchorIdx]
            if (anchorRow.text.isNotBlank()) {
                host = seg.anchorId
            } else {
                for (i in anchorIdx + 1 until messages.size) {
                    val m = messages[i]
                    if (m.role == "user" || m.turnId != seg.turnId) break
                    if (m.role != "assistant" || m.sender != seg.sender) continue
                    if (m.text.isNotBlank()) {
                        host = m.id
                        break
                    }
                    if (m.id in anchorIds) break
                }
            }
        }
        seg.anchorId to host
    }
}
