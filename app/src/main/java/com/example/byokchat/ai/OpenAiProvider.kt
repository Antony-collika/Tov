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

/** Chat Completions cho mọi dịch vụ tương thích OpenAI (loại Custom) — kể cả
 * DeepSeek, thêm qua Custom với địa chỉ https://api.deepseek.com. OpenAI
 * chính hãng dùng ResponsesProvider. */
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
                // usage là null ở mọi chunk trừ chunk cuối khi
                // stream_options.include_usage bật (tài liệu OpenAI) — đọc
                // bằng as? để JSON null chỉ bị bỏ qua, không làm hỏng cả
                // lượt như ?.jsonObject trước đây (lỗi "is not a
                // JsonObject" trên provider tương thích, 20/11/2026).
                // Chunk cuối usage là object nên số token thật vẫn đọc được.
                (obj["usage"] as? JsonObject)?.let { usage = Usage.merge(usage, Usage.fromOpenAi(it)) }
                val delta = ((obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?.get("delta") as? JsonObject ?: return@collect
                (delta["content"] as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotEmpty()) emit(AiEvent.Text(it)) }
                // Máy chủ tương thích trả chuỗi suy luận ở reasoning_content,
                // ngang hàng với content (vd DeepSeek): tích lũy riêng, không
                // trộn vào câu trả lời. Đọc với mọi máy chủ Custom — máy chủ
                // nào không gửi trường này thì không có gì để đọc.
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

    /**
     * Body gửi đi, tách riêng khỏi stream() để test được (Đợt 6). Thẻ Metadata:
     * - max_completion_tokens (KHÔNG dùng max_tokens đã deprecated).
     * - reasoning_effort theo lựa chọn của user: Custom gửi nguyên tên mức
     *   OpenAI; riêng máy chủ DeepSeek (api.deepseek.com) thì kẹp về
     *   low/high/max như loại DeepSeek cũ (DeepSeek chỉ có 3 mức đó + none).
     *   KHÔNG còn ép "none" chung — luật cũ của D3 (Chat Completions + tool
     *   chỉ chạy khi none) chỉ đúng với OpenAI chính hãng từ GPT-5.4, mà
     *   OpenAI chính hãng giờ dùng Responses API.
     * - Tools: LUÔN gửi — không còn trường hợp nào tool bị tắt vì reasoning.
     *   tool_choice "auto" khi có tool.
     * - stop tối đa 4 chuỗi.
     * - KHÔNG BAO GIỜ gửi temperature/top_p/top_k/logprobs (bỏ khi reasoning
     *   bật; Tov cũng chưa từng có chúng). Không gửi structured output hay
     *   service tier nữa (đã bỏ khỏi Metadata — D4/D6).
     */
    internal fun buildBody(request: AiRequest): JsonObject = buildJsonObject {
        put("model", request.model)
        put("max_completion_tokens", request.maxOutputTokens)
        put("reasoning_effort", effortForServer(request.metadata))
        put("stream", true)
        // Số token thật: xin thêm stream_options.include_usage theo từng
        // provider (cfg.includeUsage, Đợt 7); tắt đi nếu máy chủ tự dựng
        // từ chối trường này.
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

    /**
     * reasoning_effort gửi đi: máy chủ DeepSeek (api.deepseek.com) chỉ nhận
     * low/high/max (+ none) nên kẹp về các mức đó — giữ đúng hành vi của
     * loại DeepSeek cũ, để user DeepSeek chuyển sang Custom không phải đổi
     * lựa chọn effort; máy chủ tương thích khác gửi nguyên vẹn tên mức.
     */
    internal fun effortForServer(metadata: MetadataParams): String =
        if (isDeepSeekServer()) metadata.deepSeekEffort() else metadata.chatEffort()

    /** Địa chỉ máy chủ có phải DeepSeek không (so theo host, bỏ qua đường dẫn). */
    internal fun isDeepSeekServer(): Boolean =
        runCatching { java.net.URI(base).host }.getOrNull()?.equals("api.deepseek.com", ignoreCase = true) == true

    private fun buildMessages(r: AiRequest): JsonArray {
        // DeepSeek requires reasoning_content for prior assistant turns
        // when tools are offered. After a history edit that reasoning
        // is stale and must not be resent; no verified non-stale
        // substitute is known, so fail honestly with the real cause
        // instead of inventing an empty/fabricated reasoning_content.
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
        // Defense in depth: strip cut reasoning/tool rounds and skip
        // retained-but-not-sent rows even if assembly was bypassed.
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
                    // Khi request có tools thì PHẢI gửi lại đầy đủ
                    // reasoning_content của mọi lượt trước (thiếu là lỗi 400
                    // — tài liệu DeepSeek; máy chủ tương thích khác có luật
                    // tương tự hoặc bỏ qua trường này). Chỉ gửi khi request
                    // này thật sự có tools; khi không có tools thì máy chủ
                    // bỏ qua reasoning_content nên không gửi. Chỉ gửi suy
                    // luận do máy chủ tương thích sinh ra ("custom", hoặc
                    // "deepseek" của dữ liệu cũ) — suy luận của hãng khác
                    // (vd OpenAI) không phải reasoning_content.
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
