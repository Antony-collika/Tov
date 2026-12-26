package com.example.byokchat.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

@Serializable
data class Usage(
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val cachedTokens: Int? = null,
    val cacheCreationTokens: Int? = null,
    val reasoningTokens: Int? = null,
) {
    fun summaryLine(): String {
        val parts = mutableListOf<String>()
        inputTokens?.let { parts += "prompt $it" }
        cachedTokens?.let { parts += "cached $it" }
        cacheCreationTokens?.let { parts += "cache write $it" }
        outputTokens?.let { parts += "completion $it" }
        reasoningTokens?.let { parts += "reasoning $it" }
        return if (parts.isEmpty()) "[usage] not reported" else "[usage] " + parts.joinToString(" · ")
    }

    companion object {
        fun fromOpenAi(usage: JsonObject): Usage = Usage(
            inputTokens = (usage["prompt_tokens"] as? JsonPrimitive)?.intOrNull,
            outputTokens = (usage["completion_tokens"] as? JsonPrimitive)?.intOrNull,
            cachedTokens = ((usage["prompt_tokens_details"] as? JsonObject)
                ?.get("cached_tokens") as? JsonPrimitive)?.intOrNull,
            reasoningTokens = ((usage["completion_tokens_details"] as? JsonObject)
                ?.get("reasoning_tokens") as? JsonPrimitive)?.intOrNull,
        )

        fun fromResponses(usage: JsonObject): Usage = Usage(
            inputTokens = (usage["input_tokens"] as? JsonPrimitive)?.intOrNull,
            outputTokens = (usage["output_tokens"] as? JsonPrimitive)?.intOrNull,
            cachedTokens = ((usage["input_tokens_details"] as? JsonObject)
                ?.get("cached_tokens") as? JsonPrimitive)?.intOrNull,
            cacheCreationTokens = ((usage["input_tokens_details"] as? JsonObject)
                ?.get("cache_write_tokens") as? JsonPrimitive)?.intOrNull,
            reasoningTokens = ((usage["output_tokens_details"] as? JsonObject)
                ?.get("reasoning_tokens") as? JsonPrimitive)?.intOrNull,
        )

        fun fromGemini(meta: JsonObject): Usage = Usage(
            inputTokens = (meta["promptTokenCount"] as? JsonPrimitive)?.intOrNull,
            outputTokens = (meta["candidatesTokenCount"] as? JsonPrimitive)?.intOrNull,
            cachedTokens = (meta["cachedContentTokenCount"] as? JsonPrimitive)?.intOrNull,
        )

        fun merge(first: Usage?, second: Usage?): Usage? {
            if (first == null) return second
            if (second == null) return first
            return Usage(
                inputTokens = second.inputTokens ?: first.inputTokens,
                outputTokens = second.outputTokens ?: first.outputTokens,
                cachedTokens = second.cachedTokens ?: first.cachedTokens,
                cacheCreationTokens = second.cacheCreationTokens ?: first.cacheCreationTokens,
                reasoningTokens = second.reasoningTokens ?: first.reasoningTokens,
            )
        }
    }
}
