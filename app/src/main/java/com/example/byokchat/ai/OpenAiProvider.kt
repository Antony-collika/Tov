package com.example.byokchat.ai

import com.example.byokchat.data.ProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

class OpenAiProvider(
    private val cfg: ProviderConfig,
    private val log: RequestLog? = null,
) : AiProvider {
    private val base: String get() = cfg.effectiveBaseUrl().trimEnd('/')

    private fun Request.Builder.withAuth(): Request.Builder =
        if (cfg.apiKey.isNotBlank()) header("Authorization", "Bearer ${cfg.apiKey}") else this

    private class Partial {
        var id = ""
        var name = ""
        val args = StringBuilder()
    }

    override fun stream(request: AiRequest): Flow<AiEvent> = flow {
        val body = buildBody(request)
        val logId = log?.beginRequest(cfg.name, request.model, body, sessionId = request.sessionId, turnNo = request.turnNo, kind = request.logKind) ?: -1
        val raw = StringBuilder()
        var usage: Usage? = null
        var httpStatus: Int? = null
        val req = Request.Builder()
            .url("$base/chat/completions")
            .withCustomHeaders(cfg)
            .withAuth()
            .post(body.toString().toRequestBody(Http.JSON))
            .build()

        val partial = sortedMapOf<Int, Partial>()
        try {
            Http.client.sseFlow(req) { httpStatus = it }.collect { ev ->
                if (ev.data == "[DONE]") return@collect
                raw.append(ev.data).append('\n')
                if (raw.length > 1_000_000) raw.setLength(1_000_000)
                val obj = runCatching { Json.parseToJsonElement(ev.data).jsonObject }.getOrNull() ?: return@collect
                obj["error"]?.let { throw AiException(errorText(it)) }
                (obj["usage"] as? JsonObject)?.let { usage = Usage.merge(usage, Usage.fromOpenAi(it)) }
                val delta = ((obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?.get("delta") as? JsonObject ?: return@collect
                (delta["content"] as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotEmpty()) emit(AiEvent.Text(it)) }
                (delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull
                    ?.let { if (it.isNotEmpty()) emit(AiEvent.Reasoning(it)) }
                (delta["tool_calls"] as? JsonArray)?.forEach { tc ->
                    val t = tc as? JsonObject ?: return@forEach
                    val idx = (t["index"] as? JsonPrimitive)?.intOrNull ?: 0
                    val p = partial.getOrPut(idx) { Partial() }
                    (t["id"] as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotEmpty()) p.id = it }
                    val fn = t["function"] as? JsonObject
                    (fn?.get("name") as? JsonPrimitive)?.contentOrNull?.let { if (p.name.isEmpty()) p.name = it }
                    (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull?.let { p.args.append(it) }
                }
            }
        } catch (e: Exception) {
            val err = if (e is CancellationException) "cancelled" else e.message
            log?.finishRequest(logId, httpStatus = httpStatus, responseText = raw.toString(), usage = usage, error = err)
            throw e
        }
        log?.finishRequest(logId, httpStatus = httpStatus, responseText = raw.toString(), usage = usage, error = null)
        val calls = partial.values.filter { it.name.isNotEmpty() }.map {
            AiToolCall(
                id = it.id.ifEmpty { "call_" + UUID.randomUUID().toString().take(12) },
                name = it.name,
                argsJson = it.args.toString().ifBlank { "{}" },
            )
        }
        if (calls.isNotEmpty()) emit(AiEvent.ToolCalls(calls))
    }.flowOn(Dispatchers.IO)

    internal fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        put("model", request.model)
        put("max_completion_tokens", request.maxOutputTokens)
        put("reasoning_effort", effortForServer(request.metadata))
        put("stream", true)
        if (cfg.includeUsage) put("stream_options", buildJsonObject { put("include_usage", true) })
        val stops = request.metadata.stopSequences.filter { it.isNotBlank() }.take(4)
        if (stops.isNotEmpty()) put("stop", JsonArray(stops.map { JsonPrimitive(it) }))
        put("messages", buildMessages(request))
        val tools = request.tools
        if (tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                tools.forEach { t ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("parameters", t.schema)
                        })
                    })
                }
            })
            put("tool_choice", "auto")
        }
    }

    internal fun effortForServer(metadata: MetadataParams): String =
        if (isDeepSeekServer()) metadata.deepSeekEffort() else metadata.chatEffort()

    internal fun isDeepSeekServer(): Boolean =
        runCatching { java.net.URI(base).host }.getOrNull()?.equals("api.deepseek.com", ignoreCase = true) == true

    private fun buildMessages(r: AiRequest): JsonArray {
        if (isDeepSeekServer() && r.tools.isNotEmpty()) {
            val cut = r.cutReasoningProviders.any { it == "custom" || it == "deepseek" } ||
                r.messages.any {
                    it.reasoningCut &&
                        (it.reasoningProvider == "custom" || it.reasoningProvider == "deepseek")
                }
            if (cut) {
                throw AiException(
                    "DeepSeek requires reasoning_content for earlier assistant turns when tools are offered, " +
                        "but that reasoning was cut because the history was edited. " +
                        "Tov will not resend stale reasoning. Retry without tools, or use another provider/model for the next turn."
                )
            }
        }
        return buildJsonArray {
        if (r.system.isNotBlank()) {
            add(buildJsonObject { put("role", "system"); put("content", r.system) })
        }
        for (m in r.messages.mapNotNull { it.forRequest() }) {
            when (m.role) {
                Role.USER -> add(buildJsonObject {
                    put("role", "user")
                    val images = m.imagePaths.mapNotNull { imageBase64(it) }
                    if (images.isEmpty()) {
                        put("content", m.text)
                    } else {
                        put("content", buildJsonArray {
                            if (m.text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", m.text) })
                            images.forEach { b64 ->
                                add(buildJsonObject {
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,$b64") })
                                })
                            }
                        })
                    }
                })
                Role.ASSISTANT -> add(buildJsonObject {
                    put("role", "assistant")
                    if (m.text.isEmpty() && m.toolCalls.isNotEmpty()) put("content", JsonNull) else put("content", m.text)
                    if (r.tools.isNotEmpty() && (m.reasoningProvider == "custom" || m.reasoningProvider == "deepseek")) {
                        m.reasoningText?.let { put("reasoning_content", it) }
                    }
                    if (m.toolCalls.isNotEmpty()) {
                        put("tool_calls", buildJsonArray {
                            m.toolCalls.forEach { tc ->
                                add(buildJsonObject {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", tc.name)
                                        put("arguments", tc.argsJson)
                                    })
                                })
                            }
                        })
                    }
                })
                Role.TOOL -> add(buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", m.toolCallId ?: "")
                    put("content", m.text)
                })
            }
        }
        }
    }

    override suspend fun listModels(): List<String> {
        val req = Request.Builder().url("$base/models").withCustomHeaders(cfg).withAuth().get().build()
        val root = Http.client.getJson(req).jsonObject
        return (root["data"] as? JsonArray)
            ?.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }
            ?.sorted() ?: emptyList()
    }
}
