package com.example.byokchat.chat

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.ConversationEntity
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.images
import com.example.byokchat.tools.WorkspaceFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class HistoryToolRound(
    val id: String,
    val uid: String? = null,
    val name: String,
    val args: String = "{}",
    val result: String = "",
    val is_error: Boolean = false,
    val signature: String? = null,
    val result_attachments: List<String> = emptyList(),
    val approval_wait_ms: Long = 0,
    val reasoning_epoch: Int = 0,
    val created_at: Long = 0,
)

@Serializable
data class HistoryMetaMessage(
    val attachments: List<String> = emptyList(),
    val createdAt: Long,
    val extra_content: JsonElement? = null,
    val tool_rounds: List<HistoryToolRound> = emptyList(),
    val reasoning_epoch: Int = 0,
)

@Serializable
data class HistoryMeta(
    val version: Int = 1,
    val session: String,
    val messages: Map<String, HistoryMetaMessage>,
    val reasoning_epoch: Int = 0,
    val history_edit_warning_shown: Boolean = false,
    val pending_history_edit_notice: Boolean = false,
    val pending_history_edit_error: String? = null,
)

@Serializable
data class HistoryMetaEntry(
    val id: String,
    val attachments: List<String> = emptyList(),
    val createdAt: Long,
    val extra_content: JsonElement? = null,
    val tool_rounds: List<HistoryToolRound> = emptyList(),
    val reasoning_epoch: Int = 0,
)

@Serializable
data class HistoryMetaHeader(
    val version: Int = 2,
    val session: String,
    val reasoning_epoch: Int = 0,
    val history_edit_warning_shown: Boolean = false,
    val pending_history_edit_notice: Boolean = false,
    val pending_history_edit_error: String? = null,
)

object HistoryExporter {
    private val json = Json { ignoreUnknownKeys = true }
    private val metaLineJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())
    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun sessionDir(conversation: ConversationEntity): String {
        val date = Instant.ofEpochMilli(conversation.createdAt)
            .atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
        return "sessions/${date}_${conversation.id.take(8)}"
    }

    fun historyFileName(branch: Int): String =
        if (branch <= 0) "history.md" else "history_(%02d).md".format(branch)

    fun metaFileName(branch: Int): String =
        if (branch <= 0) "history.meta.json" else "history.meta_(%02d).json".format(branch)

    fun historyPath(conversation: ConversationEntity): String = "${sessionDir(conversation)}/${historyFileName(conversation.historyBranch)}"

    fun metaPath(conversation: ConversationEntity): String = "${sessionDir(conversation)}/${metaFileName(conversation.historyBranch)}"

    fun subRunsPath(conversation: ConversationEntity): String = "${sessionDir(conversation)}/sub_runs.meta.json"

    private fun completedTurns(rows: List<MessageEntity>): List<Pair<Int, List<MessageEntity>>> {
        val turns = LinkedHashMap<String, MutableList<MessageEntity>>()
        rows.forEach { turns.getOrPut(it.turnId) { mutableListOf() }.add(it) }
        val numbers = TurnNumbers.effectiveTurnNumbers(rows)
        return turns.entries.mapNotNull { (turnId, rs) ->
            val done = rs.any { it.role == "assistant" && it.status != "streaming" } || rs.any { it.ghost }
            if (!done) null else (numbers[turnId] ?: 0) to rs
        }
    }

    private fun idLine(m: MessageEntity): String =
        if (m.ghost) "{\"id\":\"${m.id}\",\"ghost\":true}" else "{\"id\":\"${m.id}\"}"

    private fun exportedMessages(rows: List<MessageEntity>): List<MessageEntity> {
        val completedIds = completedTurns(rows).flatMap { (_, rs) -> rs.map { it.id } }.toSet()
        return rows.filter { m ->
            m.id in completedIds && when (m.role) {
                "assistant" -> m.status != "streaming" &&
                    (m.text.isNotBlank() || m.error != null || !m.toolCallsJson.isNullOrBlank())
                "user" -> true
                else -> false
            }
        }
    }

    fun exportedMessageIds(rows: List<MessageEntity>): Set<String> =
        exportedMessages(rows).map { it.id }.toSet()

    fun renderHistory(conversation: ConversationEntity, rows: List<MessageEntity>): String {
        val turns = completedTurns(rows)
        val created = DateTimeFormatter.ISO_INSTANT
            .format(Instant.ofEpochMilli(conversation.createdAt))
        return buildString {
            appendLine("---")
            appendLine("session: ${conversation.id.take(8)}")
            appendLine("title: ${json.encodeToString(conversation.title.ifBlank { "Untitled" })}")
            appendLine("created: $created")
            appendLine("---")
            turns.forEach { (n, rs) ->
                appendLine()
                renderTurn(n, rs)
            }
        }
    }

    private fun StringBuilder.renderTurn(n: Int, rs: List<MessageEntity>) {
        for (m in rs) {
            when (m.role) {
                "user" -> {
                    appendLine("## T$n user")
                    appendLine(idLine(m))
                    appendLine(m.text)
                    val images = m.images()
                    if (images.isNotEmpty()) appendLine("(+ ${images.size} image(s))")
                    appendLine()
                }
                "assistant" -> {
                    if (m.status == "streaming") continue
                    if (m.text.isBlank() && m.error == null && m.toolCallsJson.isNullOrBlank()) continue
                    val senderSuffix = m.sender?.let { " (${SubAgentStore.snapshot.displayName(it)})" }.orEmpty()
                    appendLine("## T$n assistant$senderSuffix")
                    appendLine(idLine(m))
                    if (!m.taskTitle.isNullOrBlank()) appendLine("↩ ${m.taskTitle}")
                    if (m.text.isNotBlank()) appendLine(m.text)
                    if (m.error != null) appendLine("(error: ${m.error})")
                    appendLine()
                }
            }
        }
    }

    fun renderMeta(conversation: ConversationEntity, rows: List<MessageEntity>): String {
        return buildString {
            appendLine(metaLineJson.encodeToString(metaHeader(conversation)))
            metaEntries(rows).forEach { appendLine(metaLineJson.encodeToString(it)) }
        }
    }

    fun metaHeader(conversation: ConversationEntity): HistoryMetaHeader = HistoryMetaHeader(
        session = conversation.id.take(8),
        reasoning_epoch = conversation.reasoningEpoch,
        history_edit_warning_shown = conversation.historyEditWarningShown,
        pending_history_edit_notice = conversation.pendingHistoryEditNotice,
        pending_history_edit_error = conversation.pendingHistoryEditError,
    )

    fun renderMetaHeaderLine(conversation: ConversationEntity): String =
        metaLineJson.encodeToString(metaHeader(conversation))

    private fun metaEntries(rows: List<MessageEntity>): List<HistoryMetaEntry> {
        val exported = exportedMessages(rows)
        val turns = completedTurns(rows)
        val resultsByTurn = turns.flatMap { (_, rs) -> rs.filter { it.role == "tool" } }
            .groupBy { it.turnId }
        val claimedByTurn = mutableMapOf<String, MutableSet<String?>>()
        return exported.map { m ->
            val rounds = if (m.role != "assistant") emptyList() else {
                val claimed = claimedByTurn.getOrPut(m.turnId) { mutableSetOf() }
                toolRoundsOf(m, resultsByTurn[m.turnId].orEmpty(), claimed)
            }
            HistoryMetaEntry(
                id = m.id,
                attachments = if (m.role == "user") m.images() else emptyList(),
                createdAt = m.createdAt,
                extra_content = buildExtraContent(m),
                tool_rounds = rounds,
                reasoning_epoch = m.reasoningEpoch,
            )
        }
    }

    private fun buildExtraContent(m: MessageEntity): JsonElement? {
        val obj = buildJsonObject {
            m.thoughtSignature?.let { sig ->
                put("google", buildJsonObject { put("thought_signature", sig) })
            }
            when (m.reasoningProvider) {
                "openai" -> put("openai", buildJsonObject {
                    m.reasoningText?.let { put("reasoning_summary", it) }
                    m.reasoningReplay?.let { replay ->
                        runCatching { json.parseToJsonElement(replay) }.getOrNull()
                            ?.let { put("response_items", it) }
                    }
                })
                "deepseek" -> put("deepseek", buildJsonObject {
                    m.reasoningText?.let { put("reasoning_content", it) }
                })
                "custom" -> put("custom", buildJsonObject {
                    m.reasoningText?.let { put("reasoning_content", it) }
                })
            }
        }
        return obj.takeIf { it.isNotEmpty() }
    }

    fun renderTurnSection(turnNo: Int, rows: List<MessageEntity>): String? {
        val turn = completedTurns(rows).firstOrNull { (n, _) -> n == turnNo } ?: return null
        return buildString {
            appendLine()
            renderTurn(turn.first, turn.second)
        }
    }

    fun renderMetaLines(turnNo: Int, rows: List<MessageEntity>): List<String>? {
        val turn = completedTurns(rows).firstOrNull { (n, _) -> n == turnNo } ?: return null
        return metaEntries(turn.second).map { metaLineJson.encodeToString(it) }
    }

    private fun toolRoundsOf(
        assistant: MessageEntity,
        toolRows: List<MessageEntity>,
        claimed: MutableSet<String?>,
    ): List<HistoryToolRound> {
        val calls = assistant.toolCallsJson
            ?.let { runCatching { json.decodeFromString(callsSer, it) }.getOrNull() }
            .orEmpty()
        val byCallId = toolRows.associateBy { it.toolCallId }
        val matched = mutableSetOf<String?>()
        val rounds = calls.map { call ->
            val result = byCallId[call.id]
            if (result != null) {
                matched += call.id
                claimed += call.id
            }
            HistoryToolRound(
                id = call.id,
                uid = result?.toolUid,
                name = call.name,
                args = call.argsJson,
                result = result?.text.orEmpty(),
                is_error = result?.toolIsError ?: false,
                signature = call.signature,
                result_attachments = result?.images().orEmpty(),
                approval_wait_ms = result?.approvalWaitMs ?: 0,
                reasoning_epoch = result?.reasoningEpoch ?: assistant.reasoningEpoch,
                created_at = result?.createdAt ?: 0,
            )
        }
        val unmatched = toolRows.filter { it.toolCallId !in matched && it.toolCallId !in claimed }.map { m ->
            claimed += m.toolCallId
            HistoryToolRound(
                id = m.toolCallId ?: "?",
                uid = m.toolUid,
                name = m.toolName ?: "?",
                args = "{}",
                result = m.text,
                is_error = m.toolIsError,
                result_attachments = m.images(),
                approval_wait_ms = m.approvalWaitMs,
                reasoning_epoch = m.reasoningEpoch,
                created_at = m.createdAt,
            )
        }
        return rounds + unmatched
    }

    suspend fun exportHistory(fs: WorkspaceFs, db: AppDatabase, conversationId: String) {
        runCatching {
            val conv = db.conversations().get(conversationId) ?: return
            val rows = db.messages().getAll(conversationId)
            val md = renderHistory(conv, rows)
            val meta = renderMeta(conv, rows)
            withContext(Dispatchers.IO) {
                fs.writeSessionText(historyPath(conv), md)
                fs.writeSessionText(metaPath(conv), meta)
            }
        }
    }
}
