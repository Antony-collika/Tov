package com.example.byokchat.ai

import com.example.byokchat.data.ProviderType
import kotlinx.serialization.Serializable

@Serializable
enum class ReasoningEffort { NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX }

@Serializable
data class MetadataParams(
    val effort: ReasoningEffort = ReasoningEffort.MEDIUM,
    val stopSequences: List<String> = emptyList(),
    val keepThoughtSignature: Boolean = true,
    val replayReasoning: Boolean = true,
) {
    fun effectiveEffort(type: ProviderType): ReasoningEffort = effort

    fun geminiThinkingLevel(): String? = when (effort) {
        ReasoningEffort.NONE -> null
        ReasoningEffort.MINIMAL -> "MINIMAL"
        ReasoningEffort.LOW -> "LOW"
        ReasoningEffort.MEDIUM -> "MEDIUM"
        ReasoningEffort.HIGH -> "HIGH"
        ReasoningEffort.XHIGH -> "HIGH"
        ReasoningEffort.MAX -> "HIGH"
    }

    fun effortOptionsFor(type: ProviderType?): List<ReasoningEffort> = when (type) {
        ProviderType.OPENAI, ProviderType.CUSTOM ->
            listOf(ReasoningEffort.NONE, ReasoningEffort.MINIMAL, ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH, ReasoningEffort.XHIGH, ReasoningEffort.MAX)
        ProviderType.GEMINI ->
            listOf(ReasoningEffort.NONE, ReasoningEffort.MINIMAL, ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH)
        null -> ReasoningEffort.entries.toList()
    }

    fun effortFieldName(type: ProviderType): String = when (type) {
        ProviderType.OPENAI -> "reasoning.effort"
        ProviderType.CUSTOM -> "reasoning_effort"
        ProviderType.GEMINI -> "thinkingLevel"
    }

    fun effortValueFor(type: ProviderType, model: String = ""): String? = when (type) {
        ProviderType.OPENAI -> responsesEffort()
        ProviderType.CUSTOM -> chatEffort()
        ProviderType.GEMINI -> geminiThinkingLevel()
    }

    fun responsesEffort(): String = when (effort) {
        ReasoningEffort.NONE -> "none"
        ReasoningEffort.MINIMAL -> "minimal"
        ReasoningEffort.LOW -> "low"
        ReasoningEffort.MEDIUM -> "medium"
        ReasoningEffort.HIGH -> "high"
        ReasoningEffort.XHIGH -> "xhigh"
        ReasoningEffort.MAX -> "max"
    }

    fun chatEffort(): String = responsesEffort()

    fun deepSeekEffort(): String = when (effort) {
        ReasoningEffort.NONE -> "none"
        ReasoningEffort.MINIMAL -> "low"
        ReasoningEffort.LOW -> "low"
        ReasoningEffort.MEDIUM -> "high"
        ReasoningEffort.HIGH -> "high"
        ReasoningEffort.XHIGH -> "high"
        ReasoningEffort.MAX -> "max"
    }

    fun responsesEffortProblem(model: String): String? {
        if (effort != ReasoningEffort.NONE) return null
        val m = model.lowercase()
        val rejectsNone = "astra" in m || Regex("""\bsol\b""").containsMatchIn(m)
        if (!rejectsNone) return null
        return "This model ($model) does not accept reasoning effort \"none\". " +
            "Choose a higher effort, or another model."
    }

    fun summary(model: String, maxOutputTokens: Int, type: ProviderType? = null): String {
        val shown = if (type == null) effort else effectiveEffort(type)
        return "${model.ifBlank { "no model" }} · effort ${shown.name.lowercase()} · max $maxOutputTokens"
    }

    companion object {
        fun defaultFor(type: ProviderType?): MetadataParams = MetadataParams(
            effort = ReasoningEffort.MEDIUM,
        )
    }
}
