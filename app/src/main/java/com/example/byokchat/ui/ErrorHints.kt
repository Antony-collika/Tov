package com.example.byokchat.ui

import com.example.byokchat.chat.RepairMode
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.ProviderType

internal enum class ErrorFix { PROVIDER_SETTINGS, PICK_MODEL }

internal enum class ApiErrorCause { MISSING_REASONING_CONTENT, MISSING_THOUGHT_SIGNATURE }

internal enum class ReducedRetry { WITHOUT_TOOLS, WITHOUT_LAST_TOOL_CALL }

internal fun ReducedRetry.label(): String = when (this) {
    ReducedRetry.WITHOUT_TOOLS -> "Retry without tools"
    ReducedRetry.WITHOUT_LAST_TOOL_CALL -> "Retry without the last tool call"
}

internal fun ReducedRetry.repairMode(): RepairMode = when (this) {
    ReducedRetry.WITHOUT_TOOLS -> RepairMode.NO_TOOLS
    ReducedRetry.WITHOUT_LAST_TOOL_CALL -> RepairMode.DROP_LAST_TOOL_ROUND
}

internal data class ApiErrorHelp(
    val explanation: String,
    val reducedRetry: ReducedRetry? = null,
)

internal fun apiErrorCause(error: String?, provider: ProviderConfig?): ApiErrorCause? {
    if (error == null) return null
    val lower = error.lowercase()
    return when (provider?.type) {
        ProviderType.CUSTOM -> if ("reasoning_content" in lower) ApiErrorCause.MISSING_REASONING_CONTENT else null
        ProviderType.GEMINI -> if ("thought_signature" in lower || "thought signature" in lower) ApiErrorCause.MISSING_THOUGHT_SIGNATURE else null
        else -> null
    }
}

internal fun apiErrorHelp(error: String?, provider: ProviderConfig?): ApiErrorHelp? =
    when (apiErrorCause(error, provider)) {
        ApiErrorCause.MISSING_REASONING_CONTENT ->
            ApiErrorHelp(
                explanation = "The server needs the earlier reasoning sent back with the tool calls, but Tov cut it " +
                    "because the history was edited, or it was lost when an earlier answer was deleted. " +
                    "Stale reasoning is never resent, and it cannot be restored for the edited history. " +
                    "Retry sends the full request again, but the server will likely refuse it again for the same reason. " +
                    "Use \"Retry without tools\" instead: the server accepts a request without tools even without that reasoning.",
                reducedRetry = ReducedRetry.WITHOUT_TOOLS,
            )
        ApiErrorCause.MISSING_THOUGHT_SIGNATURE ->
            ApiErrorHelp(
                explanation = "Gemini needs the thinking signature from an earlier tool call sent back, but it was cut " +
                    "because the history was edited, is gone, or no longer matches. Stale signatures are never resent. " +
                    "Retry sends the full request again, but Gemini will likely refuse it again for the same reason. " +
                    "Use \"Retry without the last tool call\" instead: Gemini can answer from the text alone without that tool call.",
                reducedRetry = ReducedRetry.WITHOUT_LAST_TOOL_CALL,
            )
        null -> null
    }

internal fun errorFix(error: String?, provider: ProviderConfig?, model: String): ErrorFix? {
    if (provider == null) return ErrorFix.PROVIDER_SETTINGS
    if (provider.apiKey.isBlank() && provider.type != ProviderType.CUSTOM) return ErrorFix.PROVIDER_SETTINGS
    if (!provider.effectiveBaseUrl().startsWith("http")) return ErrorFix.PROVIDER_SETTINGS
    if (model.isBlank()) return ErrorFix.PICK_MODEL
    return when (httpStatusOf(error)) {
        401, 403, 404, 429 -> ErrorFix.PROVIDER_SETTINGS
        else -> null
    }
}

private val STATUS_RX = Regex("""(?<!\d)(\d{3}):""")

internal fun httpStatusOf(error: String?): Int? {
    if (error == null) return null
    val nl = error.indexOf('\n')
    if (nl < 0) return null
    return STATUS_RX.find(error, nl + 1)?.groupValues?.get(1)?.toIntOrNull()
}

internal fun ErrorFix.label(): String = when (this) {
    ErrorFix.PROVIDER_SETTINGS -> "Open provider settings"
    ErrorFix.PICK_MODEL -> "Select model"
}
