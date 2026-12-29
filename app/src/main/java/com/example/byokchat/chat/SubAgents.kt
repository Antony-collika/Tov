package com.example.byokchat.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun agentIdSlug(name: String): String {
    val slug = name.lowercase()
        .map { if (it.isLetterOrDigit()) it else '-' }
        .joinToString("")
        .trim('-')
        .replace(Regex("-+"), "-")
    return slug.ifBlank { "agent" }
}

enum class HistoryVisibility {
    BRIEF_ONLY,
    SEES_HISTORY,
}

@Serializable
data class SubAgentConfig(
    val id: String,
    val name: String,
    val role: String,
    val description: String,
    val systemPrompt: String,
    val toolUids: List<String>,
    val workspaceFolder: String,
    val roundCap: Int = DEFAULT_ROUND_CAP,
    val tokenBudget: Int = DEFAULT_TOKEN_BUDGET,
    val enabled: Boolean = true,
    val modelProviderId: String? = null,
    val model: String? = null,
    val historyVisibility: HistoryVisibility = HistoryVisibility.BRIEF_ONLY,
    val configFile: String? = null,
) {
    companion object {
        const val DEFAULT_ROUND_CAP = 10
        const val DEFAULT_TOKEN_BUDGET = 32_000
        const val MIN_ROUND_CAP = 1
        const val MAX_ROUND_CAP = 50
        const val MIN_TOKEN_BUDGET = 8_000
        const val MAX_TOKEN_BUDGET = 200_000
    }

    val hasOwnModel: Boolean get() = modelProviderId != null && model != null

    fun sanitized(): SubAgentConfig = copy(
        id = id.trim(),
        name = name.trim(),
        role = role.trim(),
        description = description.trim(),
        systemPrompt = systemPrompt.trim(),
        toolUids = toolUids.map { it.trim() }.filter { it.isNotBlank() }.distinct(),
        workspaceFolder = workspaceFolder.trim(),
        roundCap = roundCap.coerceIn(MIN_ROUND_CAP, MAX_ROUND_CAP),
        tokenBudget = tokenBudget.coerceIn(MIN_TOKEN_BUDGET, MAX_TOKEN_BUDGET),
        modelProviderId = modelProviderId?.trim()?.takeIf { it.isNotBlank() },
        model = model?.trim()?.takeIf { it.isNotBlank() },
        configFile = configFile?.trim()?.takeIf { it.isNotBlank() },
    )

    fun validate(): List<String> = buildList {
        if (id.isBlank()) add("Agent id is empty.")
        if (name.isBlank()) add("Name is empty.")
        if (systemPrompt.isBlank()) add("System prompt is empty.")
        if ((modelProviderId == null) != (model == null)) {
            add("Model needs both a provider and a model name, or neither (follow Main).")
        }
    }
}

@Serializable
data class SubAgentTeam(
    val version: Int = 6,
    val agents: List<SubAgentConfig> = emptyList(),
) {
    fun byId(id: String): SubAgentConfig? = agents.firstOrNull { it.id == id }

    fun byName(name: String): SubAgentConfig? = agents.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun displayName(sender: String): String = byId(sender)?.name ?: byName(sender)?.name ?: sender

    fun enabledAgents(): List<SubAgentConfig> = agents.filter { it.enabled }

    fun sanitized(): SubAgentTeam {
        val seen = mutableSetOf<String>()
        return copy(
            agents = agents.map { it.sanitized() }.filter { it.id.isNotBlank() && seen.add(it.id) },
        )
    }

    fun validate(): List<String> = buildList {
        val ids = agents.map { it.id }
        if (ids.size != ids.toSet().size) add("Two agents share the same id.")
        agents.forEach { addAll(it.validate().map { err -> "${it.id.ifBlank { it.name }}: $err" }) }
    }
}

fun emptyTeam(): SubAgentTeam = SubAgentTeam(agents = emptyList())

enum class SubRunStatus { DONE, FAILED, ROUND_CAP, BUDGET_EXCEEDED, INTERRUPTED, TIMEOUT }

data class SubRunResult(
    val agentId: String,
    val agentName: String,
    val brief: String,
    val detailed: String,
    val status: SubRunStatus,
    val rounds: Int,
    val tokensUsed: Int,
    val toolCalls: List<String>,
    val startedAt: Long,
    val finishedAt: Long,
    val error: String? = null,
    val title: String,
    val turnNo: Int,
    val receipt: String,
)

const val STEP_RESULT_MAX_CHARS = 2000
const val RUN_STEP_RESULTS_MAX_CHARS = 20000

@Serializable
data class SubRunToolCall(val name: String, val args: String, val result: String = "")

@Serializable
data class DirectOrderRecord(
    val at: Long,
    val kind: String,
    val text: String,
    val pageContent: String? = null,
    val imagePaths: List<String> = emptyList(),
    val delivered: Boolean = false,
)

private val directOrderRecordsSer =
    ListSerializer(DirectOrderRecord.serializer())

fun encodeDirectOrderRecords(records: List<DirectOrderRecord>): String =
    Json.encodeToString(directOrderRecordsSer, records)

fun decodeDirectOrderRecords(json: String): List<DirectOrderRecord> =
    runCatching {
        Json.decodeFromString(directOrderRecordsSer, json)
    }.getOrDefault(emptyList())

fun truncateStepResult(text: String, remainingBudget: Int): String =
    text.take(minOf(STEP_RESULT_MAX_CHARS, remainingBudget.coerceAtLeast(0)))

private val subRunToolCallsSer = ListSerializer(SubRunToolCall.serializer())
private val subRunStringsSer = ListSerializer(String.serializer())

fun encodeSubRunToolCalls(calls: List<SubRunToolCall>): String =
    Json.encodeToString(subRunToolCallsSer, calls)

fun decodeSubRunToolCalls(json: String): List<SubRunToolCall> =
    runCatching { Json.decodeFromString(subRunToolCallsSer, json) }.getOrDefault(emptyList())

fun encodeSubRunStrings(values: List<String>): String =
    Json.encodeToString(subRunStringsSer, values)

fun decodeSubRunStrings(json: String): List<String> =
    runCatching { Json.decodeFromString(subRunStringsSer, json) }.getOrDefault(emptyList())

fun buildSubRunReceipt(agentName: String, agentId: String, title: String, turnNo: Int, status: SubRunStatus): String =
    "Sub-agent $agentName finished: ${status.name.lowercase().replace('_', ' ')}. " +
        "Task: \"$title\". Turn: $turnNo. " +
        "To read the full result, call get_completed_subagent_run with agent \"$agentId\" and turn $turnNo."

fun buildSubRunStartedReceipt(agentName: String, agentId: String, title: String, turnNo: Int): String =
    "Sub-agent $agentName started: \"$title\". Turn: $turnNo. " +
        "The run is still going — its result arrives as the sub-agent's own message in the chat. " +
        "To read the full result, call get_completed_subagent_run with agent \"$agentId\" and turn $turnNo."

fun isWakeError(status: SubRunStatus): Boolean =
    status == SubRunStatus.FAILED || status == SubRunStatus.ROUND_CAP ||
        status == SubRunStatus.BUDGET_EXCEEDED || status == SubRunStatus.TIMEOUT

internal fun wakeAfterRunFinished(
    result: SubRunResult,
    userStopped: Boolean,
    manuallyDelivered: Boolean,
    othersRunning: Boolean,
    pending: List<SubRunResult>,
): Pair<List<SubRunResult>, List<SubRunResult>?> {
    val queue = pending.toMutableList()
    if (!manuallyDelivered && !userStopped) queue += result
    val wakeNow = isWakeError(result.status) || !othersRunning
    return if (wakeNow && queue.isNotEmpty()) emptyList<SubRunResult>() to queue.toList()
    else queue to null
}

fun buildWakeText(outcomes: List<SubRunResult>): String = buildString {
    appendLine("Sub-agent results:")
    outcomes.forEach { r ->
        appendLine()
        appendLine("${r.agentName} — \"${r.title}\" (turn ${r.turnNo}): ${r.status.name.lowercase().replace('_', ' ')}")
        appendLine(r.detailed)
    }
}.trim()

@Serializable
data class SubRunRecord(
    val version: Int = 1,
    val agent: String,
    val agentName: String,
    val startedBy: String = "main",
    val startedByName: String = "Main",
    val brief: String,
    val status: String,
    val rounds: Int,
    val tokens: Int,
    val toolCalls: List<String> = emptyList(),
    val startedAt: Long,
    val finishedAt: Long,
    val resultSummary: String = "",
    val error: String? = null,
    val sentToUser: Int = 0,
    val messagesToMain: List<String> = emptyList(),
)

@Serializable
data class SubRunsHeader(
    val version: Int = 1,
    val session: String,
)

fun fallbackBrief(finalText: String, sentToUser: List<String>): String {
    val sent = sentToUser.lastOrNull { it.isNotBlank() }
    if (sent != null) return sent
    val trimmed = finalText.trim()
    if (trimmed.isEmpty()) return ""
    return trimmed.split(Regex("\n\\s*\n")).firstOrNull().orEmpty().trim().take(300)
        .ifBlank { trimmed.take(300) }
}

fun encodeSubRunRecord(record: SubRunRecord): String =
    Json { encodeDefaults = true }.encodeToString(record)

fun encodeSubRunsHeader(header: SubRunsHeader): String =
    Json { encodeDefaults = true }.encodeToString(header)
