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

class ResponsesProvider(
    private val cfg: ProviderConfig,
    private val log: RequestLog? = null,
) : AiProvider {
    private val base: String get() = cfg.effectiveBaseUrl().trimEnd('/')

    private fun Request.Builder.withAuth(): Request.Builder =
        if (cfg.apiKey.isNotBlank()) header("Authorization", "Bearer ${cfg.apiKey}") else this

    override fun stream(request: AiRequest): Flow<AiEvent> = flow {
        request.metadata.responsesEffortProblem(request.model)?.let { throw AiException(it) }
        val body = buildBody(request)
        val logId = log?.beginRequest(cfg.name, request.model, body, sessionId = request.sessionId, turnNo = request.turnNo, kind = request.logKind) ?: -1
        val raw = StringBuilder()
        var usage: Usage? = null
        var httpStatus: Int? = null
        val req = Request.Builder()
            .url("$base/responses")
            .withCustomHeaders(cfg)
            .withAuth()
            .post(body.toString().toRequestBody(Http.JSON))
            .build()

        val doneItems = mutableListOf<JsonObject>()
        var terminalItems: List<JsonObject>? = null
        try {
            Http.client.sseFlow(req) { httpStatus = it }.collect { ev ->
                if (ev.data == "[DONE]") return@collect
                raw.append(ev.data).append('\n')
                if (raw.length > 1_000_000) raw.setLength(1_000_000)
                val obj = runCatching { Json.parseToJsonElement(ev.data).jsonObject }.getOrNull() ?: return@collect
                val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: ev.event ?: return@collect
                when (type) {
                    "error" -> throw AiException(errorText(obj["error"] ?: obj))
                    "response.output_text.delta" ->
                        obj["delta"]?.jsonPrimitive?.contentOrNull
                            ?.let { if (it.isNotEmpty()) emit(AiEvent.Text(it)) }
                    "response.reasoning_summary_text.delta" ->
                        obj["delta"]?.jsonPrimitive?.contentOrNull
                            ?.let { if (it.isNotEmpty()) emit(AiEvent.Reasoning(it)) }
                    "response.output_item.done" ->
                        obj["item"]?.jsonObject?.let { doneItems += it }
                    "response.completed", "response.incomplete" -> {
                        val resp = obj["response"]?.jsonObject
                        resp?.get("usage")?.jsonObject?.let { usage = Usage.merge(usage, Usage.fromResponses(it)) }
                        terminalItems = resp?.get("output")?.jsonArray
                            ?.mapNotNull { it as? JsonObject }
                    }
                    "response.failed" -> {
                        val err = obj["response"]?.jsonObject?.get("error") ?: obj["error"]
                        throw AiException(err?.let { errorText(it) } ?: "The response failed.")
                    }
                }
            }
        } catch (e: Exception) {
            val err = if (e is CancellationException) "cancelled" else e.message
            log?.finishRequest(logId, httpStatus = httpStatus, responseText = raw.toString(), usage = usage, error = err)
            throw e
        }
        log?.finishRequest(logId, httpStatus = httpStatus, responseText = raw.toString(), usage = usage, error = null)
        val items = terminalItems ?: doneItems
        if (items.isNotEmpty()) {
            emit(AiEvent.Replay(JsonArray(items).toString()))
        }
        val calls = items.filter { it["type"]?.jsonPrimitive?.contentOrNull == "function_call" }.mapNotNull { item ->
            val name = item["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            AiToolCall(
                id = item["call_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: item["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = name,
                argsJson = item["arguments"]?.jsonPrimitive?.contentOrNull?.ifBlank { "{}" } ?: "{}",
            )
        }.filter { it.id.isNotEmpty() }
        if (calls.isNotEmpty()) emit(AiEvent.ToolCalls(calls))
    }.flowOn(Dispatchers.IO)

    internal fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        put("model", request.model)
        put("max_output_tokens", request.maxOutputTokens)
        if (request.system.isNotBlank()) put("instructions", request.system)
        put("stream", true)
        put("store", false)
        val effort = request.metadata.responsesEffort()
        put("reasoning", buildJsonObject {
            put("effort", effort)
            if (effort != "none") put("summary", "auto")
        })
        put("input", buildInput(request.messages))
        val tools = request.tools
        if (tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                tools.forEach { t ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("name", t.name)
                        put("description", t.description)
                        put("parameters", t.schema)
                    })
                }
            })
            put("tool_choice", "auto")
        }
    }

    internal fun buildInput(msgs: List<AiMessage>): JsonArray {
        val sentMsgs = msgs.mapNotNull { it.forRequest() }
        val outputIds = sentMsgs.filter { it.role == Role.TOOL }.mapNotNull { it.toolCallId }.toSet()
        val calledIds = sentMsgs.filter { it.role == Role.ASSISTANT }.flatMap { m ->
            val replayed = replayItems(m)
            if (replayed != null && !replayMatchesCurrentText(replayed, m.text)) {
                emptyList()
            } else {
                m.toolCalls.map { it.id } +
                    replayed?.mapNotNull { el ->
                        val o = el as? JsonObject ?: return@mapNotNull null
                        if (o["type"]?.jsonPrimitive?.contentOrNull == "function_call") {
                            o["call_id"]?.jsonPrimitive?.contentOrNull
                        } else null
                    }.orEmpty()
            }
        }.toSet()
        return buildJsonArray {
            for (m in sentMsgs) {
                when (m.role) {
                    Role.USER -> {
                        val images = m.imagePaths.mapNotNull { imageBase64(it) }
                        if (images.isEmpty()) {
                            add(buildJsonObject { put("role", "user"); put("content", m.text) })
                        } else {
                            add(buildJsonObject {
                                put("role", "user")
                                put("content", buildJsonArray {
                                    if (m.text.isNotBlank()) add(buildJsonObject {
                                        put("type", "input_text"); put("text", m.text)
                                    })
                                    images.forEach { b64 ->
                                        add(buildJsonObject {
                                            put("type", "input_image")
                                            put("image_url", "data:image/jpeg;base64,$b64")
                                        })
                                    }
                                })
                            })
                        }
                    }
                    Role.ASSISTANT -> {
                        val replayed = replayItems(m)
                        if (replayed != null && !replayMatchesCurrentText(replayed, m.text)) {
                            if (m.text.isNotBlank()) {
                                add(buildJsonObject { put("role", "assistant"); put("content", m.text) })
                            }
                        } else if (replayed != null) {
                            replayed.forEach { el ->
                                val o = el as? JsonObject ?: return@forEach
                                val type = o["type"]?.jsonPrimitive?.contentOrNull
                                if (type == "function_call") {
                                    val callId = o["call_id"]?.jsonPrimitive?.contentOrNull
                                    if (callId !in outputIds) return@forEach
                                }
                                add(o)
                            }
                        } else {
                            if (m.text.isNotBlank()) {
                                add(buildJsonObject { put("role", "assistant"); put("content", m.text) })
                            }
                            m.toolCalls.forEach { tc ->
                                if (tc.id !in outputIds) return@forEach
                                add(buildJsonObject {
                                    put("type", "function_call")
                                    put("id", tc.id)
                                    put("call_id", tc.id)
                                    put("name", tc.name)
                                    put("arguments", tc.argsJson)
                                })
                            }
                        }
                    }
                    Role.TOOL -> {
                        val callId = m.toolCallId ?: continue
                        if (callId !in calledIds) continue
                        add(buildJsonObject {
                            put("type", "function_call_output")
                            put("call_id", callId)
                            put("output", m.text)
                        })
                    }
                }
            }
        }
    }

    private fun replayItems(m: AiMessage): JsonArray? =
        m.reasoningReplay
            ?.takeIf { m.reasoningProvider == "openai" }
            ?.let { runCatching { Json.parseToJsonElement(it).jsonArray }.getOrNull() }

    private fun replayMatchesCurrentText(replayed: JsonArray, currentText: String): Boolean {
        val messageTexts = replayed.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            if (o["type"]?.jsonPrimitive?.contentOrNull != "message") return@mapNotNull null
            val content = o["content"] as? JsonArray ?: return@mapNotNull ""
            content.joinToString("") { part ->
                val po = part as? JsonObject ?: return@joinToString ""
                po["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        }
        return if (messageTexts.isEmpty()) currentText.isBlank()
        else messageTexts.joinToString("") == currentText
    }

    override suspend fun listModels(): List<String> {
        val req = Request.Builder().url("$base/models").withCustomHeaders(cfg).withAuth().get().build()
        val root = Http.client.getJson(req).jsonObject
        return root["data"]?.jsonArray
            ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
            ?.sorted() ?: emptyList()
    }
}
