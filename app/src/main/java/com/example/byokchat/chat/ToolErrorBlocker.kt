package com.example.byokchat.chat

import com.example.byokchat.tools.ToolResultClassification
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

class ToolErrorBlocker(private val maxConsecutiveErrors: Int) {
    companion object {
        const val REFUSAL_MARKER = "switched off for the rest of this run"

        fun actionOf(argsJson: String): String? {
            val args = runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }
                .getOrNull() ?: return null
            val primitive = args["action"] as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            val raw = primitive.contentOrNull ?: return null
            return raw.trim().lowercase().ifBlank { null }
        }
    }

    private val limit = maxConsecutiveErrors.coerceAtLeast(1)
    private val consecutiveErrors = mutableMapOf<String, Int>()
    private val disabled = mutableSetOf<String>()

    private fun key(uid: String, action: String?): String =
        if (action.isNullOrBlank()) uid else "$uid\u0000$action"

    fun isDisabled(uid: String, action: String? = null): Boolean =
        key(uid, action) in disabled

    fun refusalFor(uid: String, displayName: String, action: String? = null): String? {
        if (key(uid, action) !in disabled) return null
        val what = if (action.isNullOrBlank()) "Tool '$displayName'"
        else "Tool '$displayName' action '$action'"
        return "$what failed $limit times in a row, so it is $REFUSAL_MARKER. " +
            "Do not call it again in this run. Use another tool or action, " +
            "or finish your turn with what you have."
    }

    fun recordOutcome(
        uid: String,
        action: String?,
        classification: ToolResultClassification,
    ) {
        val k = key(uid, action)
        if (k in disabled) return
        when (classification) {
            ToolResultClassification.ERROR -> {
                val count = (consecutiveErrors[k] ?: 0) + 1
                consecutiveErrors[k] = count
                if (count >= limit) disabled += k
            }
            ToolResultClassification.SUCCESS -> consecutiveErrors[k] = 0
            ToolResultClassification.DENIED, ToolResultClassification.NEUTRAL -> Unit
        }
    }

    fun record(uid: String, isError: Boolean, action: String? = null) {
        recordOutcome(
            uid, action,
            if (isError) ToolResultClassification.ERROR
            else ToolResultClassification.SUCCESS,
        )
    }
}
