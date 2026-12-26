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

class GeminiProvider(private val cfg: ProviderConfig, private val log: RequestLog? = null) : AiProvider {
    private val base: String get() = cfg.effectiveBaseUrl().trimEnd('/')

    private fun Request.Builder.withAuth(): Request.Builder = header("x-goog-api-key", cfg.apiKey)

    private val blockedReasons = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII")

    override fun stream(request: AiRequest): Flow<AiEvent> = flow {
        val model = request.model.removePrefix("models/")
        val body = buildBody(request)
        val logId = log?.beginRequest(cfg.name, request.model, body, sessionId = request.sessionId, turnNo = request.turnNo, kind = request.logKind) ?: -1
        val raw = StringBuilder()
        var usage: Usage? = null
        var httpStatus: Int? = null
        val req = Request.Builder()
            .url("$base/v1beta/models/$model:streamGenerateContent?alt=sse")
            .withCustomHeaders(cfg)
            .withAuth()
            .post(body.toString().toRequestBody(Http.JSON))
            .build()

        val calls = mutableListOf<AiToolCall>()
        try {
            Http.client.sseFlow(req) { httpStatus = it }.collect { ev ->
                raw.append(ev.data).append('\n')
                if (raw.length > 1_000_000) raw.setLength(1_000_000)
                val obj = runCatching { Json.parseToJsonElement(ev.data).jsonObject }.getOrNull() ?: return@collect
                obj["usageMetadata"]?.jsonObject?.let { usage = Usage.merge(usage, Usage.fromGemini(it)) }
                obj["error"]?.let { throw AiException(errorText(it)) }
                obj["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
                    ?.let { throw AiException("Request blocked: $it") }
                val cand = obj["candidates"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@collect
                cand["content"]?.jsonObject?.get("parts")?.jsonArray?.forEach { p ->
                    val po = p.jsonObject
                    if (po["thought"]?.jsonPrimitive?.booleanOrNull == true) return@forEach
                    val textSig = po["thoughtSignature"]?.jsonPrimitive?.contentOrNull
                    val text = po["text"]?.jsonPrimitive?.contentOrNull
                    if (!text.isNullOrEmpty()) emit(AiEvent.Text(text, textSig))
                    else if (textSig != null) emit(AiEvent.Text("", textSig))
                    po["functionCall"]?.jsonObject?.let { fc ->
                        calls += AiToolCall(
                            id = "call_" + UUID.randomUUID().toString().take(12),
                            name = fc["name"]?.jsonPrimitive?.contentOrNull ?: "",
                            argsJson = (fc["args"] ?: JsonObject(emptyMap())).toString(),
                            signature = po["thoughtSignature"]?.jsonPrimitive?.contentOrNull,
                        )
                    }
                }
                val finish = cand["finishReason"]?.jsonPrimitive?.contentOrNull
                if (finish != null && finish in blockedReasons) throw AiException("The response was blocked by Gemini's safety filter ($finish).")
            }
        } catch (e: Exception) {
            val err = if (e is CancellationException) "cancelled" else e.message
            log?.finishRequest(logId, httpStatus = httpStatus, responseText = raw.toString(), usage = usage, error = err)
            throw e
        }
        log?.finishRequest(logId, httpStatus = httpStatus, responseText = raw.toString(), usage = usage, error = null)
        val valid = calls.filter { it.name.isNotEmpty() }
        if (valid.isNotEmpty()) emit(AiEvent.ToolCalls(valid))
    }.flowOn(Dispatchers.IO)

    internal fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        if (request.system.isNotBlank()) {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", request.system) }) })
            })
        }
        put("contents", buildContents(request.messages))
        if (request.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                add(buildJsonObject {
                    put("functionDeclarations", buildJsonArray {
                        request.tools.forEach { t ->
                            add(buildJsonObject {
                                put("name", t.name)
                                put("description", t.description)
                                val s = sanitize(t.schema) as JsonObject
                                if ((s["properties"] as? JsonObject)?.isNotEmpty() == true) put("parameters", s)
                            })
                        }
                    })
                })
            })
        }
        put("generationConfig", buildJsonObject {
            put("maxOutputTokens", request.maxOutputTokens)
            request.metadata.geminiThinkingLevel()?.let { level ->
                put("thinkingConfig", buildJsonObject { put("thinkingLevel", level) })
            }
            val stops = request.metadata.stopSequences.filter { it.isNotBlank() }
            if (stops.isNotEmpty()) put("stopSequences", JsonArray(stops.map { JsonPrimitive(it) }))
        })
    }

    private fun sanitize(el: JsonElement): JsonElement = when (el) {
        is JsonObject -> {
            val type = (el["type"] as? JsonPrimitive)?.contentOrNull
            val enumValues = (el["enum"] as? JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.doubleOrNull
            }
            val dropEnum = el.containsKey("enum") && type != "string"
            val cleaned = el
                .filterKeys {
                    it != "additionalProperties" && it != "\$schema" &&
                        !(dropEnum && it == "enum")
                }
                .mapValues { sanitize(it.value) }
                .toMutableMap()
            if (dropEnum && !enumValues.isNullOrEmpty()) {
                if (!cleaned.containsKey("minimum")) {
                    cleaned["minimum"] = JsonPrimitive(enumValues.min())
                }
                if (!cleaned.containsKey("maximum")) {
                    cleaned["maximum"] = JsonPrimitive(enumValues.max())
                }
            }
            JsonObject(cleaned)
        }
        is JsonArray -> JsonArray(el.map { sanitize(it) })
        else -> el
    }

    private fun parseObject(s: String): JsonElement =
        runCatching { Json.parseToJsonElement(s) }.getOrNull()?.takeIf { it is JsonObject } ?: JsonObject(emptyMap())

    private fun buildContents(msgs: List<AiMessage>): JsonArray {
        class Content(val role: String, val parts: MutableList<JsonElement>)

        val out = mutableListOf<Content>()
        fun add(role: String, part: JsonElement) {
            if (out.lastOrNull()?.role == role) out.last().parts.add(part) else out.add(Content(role, mutableListOf(part)))
        }
        for (m in msgs.mapNotNull { it.forRequest() }) {
            when (m.role) {
                Role.USER -> {
                    m.imagePaths.mapNotNull { imageBase64(it) }.forEach { b64 ->
                        add("user", buildJsonObject {
                            put("inlineData", buildJsonObject {
                                put("mimeType", "image/jpeg")
                                put("data", b64)
                            })
                        })
                    }
                    if (m.text.isNotBlank()) add("user", buildJsonObject { put("text", m.text) })
                }
                Role.ASSISTANT -> {
                    if (m.text.isNotBlank()) add("model", buildJsonObject {
                        put("text", m.text)
                        m.thoughtSignature?.let { put("thoughtSignature", it) }
                    })
                    m.toolCalls.forEach { tc ->
                        add("model", buildJsonObject {
                            put("functionCall", buildJsonObject {
                                put("name", tc.name)
                                put("args", parseObject(tc.argsJson))
                            })
                            tc.signature?.let { put("thoughtSignature", it) }
                        })
                    }
                }
                Role.TOOL -> add("user", buildJsonObject {
                    put("functionResponse", buildJsonObject {
                        put("name", m.toolName ?: "tool")
                        put("response", buildJsonObject { put(if (m.isError) "error" else "result", m.text) })
                    })
                })
            }
        }
        return buildJsonArray {
            out.forEach { c ->
                add(buildJsonObject {
                    put("role", c.role)
                    put("parts", JsonArray(c.parts))
                })
            }
        }
    }

    override suspend fun listModels(): List<String> {
        val req = Request.Builder().url("$base/v1beta/models?pageSize=200").withCustomHeaders(cfg).withAuth().get().build()
        val root = Http.client.getJson(req).jsonObject
        return root["models"]?.jsonArray?.mapNotNull { m ->
            val o = m.jsonObject
            val methods = o["supportedGenerationMethods"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            if ("generateContent" in methods) o["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") else null
        } ?: emptyList()
    }
}
