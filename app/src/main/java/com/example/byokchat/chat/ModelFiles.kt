package com.example.byokchat.chat

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.data.MessageEntity
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class UsedWorkspaceFile(
    val path: String,
    val toolName: String,
    val turnId: String,
)

object ModelFiles {
    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    private val PATH_KEYS = listOf("path", "source", "dest", "output_path", "dest_dir", "directory")

    fun extractUsedFiles(rows: List<MessageEntity>): List<UsedWorkspaceFile> {
        val results = rows.filter { it.role == "tool" && it.toolCallId != null }
            .associateBy { it.toolCallId }
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<UsedWorkspaceFile>()
        for (m in rows) {
            if (m.role != "assistant" || m.toolCallsJson == null) continue
            val calls = runCatching { json.decodeFromString(callsSer, m.toolCallsJson) }.getOrNull().orEmpty()
            for (call in calls) {
                val result = results[call.id] ?: continue
                if (result.toolIsError) continue
                val args = runCatching {
                    json.parseToJsonElement(call.argsJson).jsonObject
                }.getOrNull() ?: continue
                val paths = PATH_KEYS.mapNotNull { key ->
                    (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
                } + ((args["paths"] as? JsonArray)?.mapNotNull {
                    (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
                }.orEmpty())
                for (path in paths) {
                    if (path.isEmpty() || !seen.add(path)) continue
                    out += UsedWorkspaceFile(path = path, toolName = call.name, turnId = m.turnId)
                }
            }
        }
        return out
    }
}
