package com.example.byokchat.data

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderType(val label: String) {
    OPENAI("OpenAI"),
    GEMINI("Gemini (Google)"),
    CUSTOM("Custom (OpenAI-compatible)"),
}

@Serializable
data class ProviderConfig(
    val id: String,
    val type: ProviderType,
    val name: String,
    val apiKey: String = "",
    val baseUrl: String = "",
    val models: List<String> = emptyList(),
    val contextTokens: Int = 0,
    val maxOutputTokens: Int = 8192,
    val includeUsage: Boolean = true,
    val pinnedModels: List<String> = emptyList(),
    val customHeaders: List<CustomHeader> = emptyList(),
) {
    fun effectiveBaseUrl(): String {
        if (baseUrl.isNotBlank()) return baseUrl.trim()
        return when (type) {
            ProviderType.OPENAI -> "https://api.openai.com/v1"
            ProviderType.GEMINI -> "https://generativelanguage.googleapis.com"
            ProviderType.CUSTOM -> ""
        }
    }
}

@Serializable
data class CustomHeader(val name: String, val value: String)

object ContextLimits {
    fun forModel(cfg: ProviderConfig, model: String): Int {
        if (cfg.contextTokens > 0) return cfg.contextTokens
        val m = model.lowercase()
        return when {
            "gemini" in m -> 1_000_000
            "claude" in m -> 200_000
            "deepseek" in m -> 64_000
            "gpt-4.1" in m -> 1_000_000
            "gpt-5" in m -> 400_000
            Regex("\\bo[134]").containsMatchIn(m) -> 200_000
            "gpt-4" in m || "gpt-3.5" in m -> 128_000
            cfg.type == ProviderType.OPENAI -> 128_000
            else -> 32_000
        }
    }

    val STOPS = listOf(32_000, 64_000, 100_000, 128_000, 200_000, 500_000, 1_000_000)

    const val DEFAULT_GLOBAL = 100_000

    fun snapToStop(value: Int): Int =
        STOPS.minByOrNull { kotlin.math.abs(it - value) } ?: DEFAULT_GLOBAL
}
