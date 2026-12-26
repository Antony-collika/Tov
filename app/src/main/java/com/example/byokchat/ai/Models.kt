package com.example.byokchat.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

enum class Role { USER, ASSISTANT, TOOL }

@Serializable
data class AiToolCall(
    val id: String,
    val name: String,
    val argsJson: String,
    val signature: String? = null,
    val uid: String? = null,
)

data class AiMessage(
    val role: Role,
    val text: String = "",
    val imagePaths: List<String> = emptyList(),
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val isError: Boolean = false,
    val thoughtSignature: String? = null,
    val reasoningText: String? = null,
    val reasoningReplay: String? = null,
    val reasoningProvider: String? = null,
    val isToolScreenshot: Boolean = false,
    val reasoningEpoch: Int = 0,
    val reasoningCut: Boolean = false,
    val modelVisible: Boolean = true,
) {
    fun forRequest(): AiMessage? = when {
        !modelVisible -> null
        reasoningCut -> copy(
            toolCalls = emptyList(),
            thoughtSignature = null,
            reasoningText = null,
            reasoningReplay = null,
            reasoningProvider = reasoningProvider,
        )
        else -> this
    }
}

data class ToolDef(
    val name: String,
    val description: String,
    val schema: JsonObject,
)

data class AiRequest(
    val model: String,
    val system: String,
    val messages: List<AiMessage>,
    val tools: List<ToolDef>,
    val maxOutputTokens: Int,
    val metadata: MetadataParams = MetadataParams(),
    val sessionId: String? = null,
    val turnNo: Int? = null,
    val logKind: String? = null,
    val cutReasoningProviders: Set<String> = emptySet(),
)

sealed interface AiEvent {
    data class Text(val delta: String, val signature: String? = null) : AiEvent
    data class Reasoning(val delta: String) : AiEvent
    data class Replay(val json: String) : AiEvent
    data class ToolCalls(val calls: List<AiToolCall>) : AiEvent
}

class AiException(message: String) : Exception(message)

interface AiProvider {
    fun stream(request: AiRequest): Flow<AiEvent>
    suspend fun listModels(): List<String>
}
