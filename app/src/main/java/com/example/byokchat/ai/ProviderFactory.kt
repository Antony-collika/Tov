package com.example.byokchat.ai

import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.ProviderType

object ProviderFactory {
    fun create(
        cfg: ProviderConfig,
        log: RequestLog? = null,
    ): AiProvider = when (cfg.type) {
        ProviderType.GEMINI -> GeminiProvider(cfg, log)
        ProviderType.OPENAI -> ResponsesProvider(cfg, log)
        ProviderType.CUSTOM -> OpenAiProvider(cfg, log)
    }
}
