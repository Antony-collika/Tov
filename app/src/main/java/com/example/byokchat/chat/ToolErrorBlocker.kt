package com.example.byokchat.chat

import com.example.byokchat.tools.ToolResultClassification
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Blocks a tool that keeps failing in one run (24/11/2026): the lesson
 * from Bob calling get_completed_subagent_run 8 times in a row, about 3 seconds
 * apart, with no backoff — every call erroring, and the model just
 * calling again.
 *
 * Rule (audit item 1, 23/12/2026): only the exact tool/action locks.
 * In one run, when the same tool — and, for a grouped set, the same
 * action inside it — fails [maxConsecutiveErrors] times in a row, that
 * tool/action is switched off for the rest of that run: file_manage
 * delete failing repeatedly locks delete only, while copy, move,
 * rename and make_dir stay usable. There is no cross-tool lock: the
 * old identical-error lock (the same error text from different tools
 * switching off every web.* tool) is gone, so alternating browser
 * tools with identical errors never locks the browser family, and
 * non-web errors never lock web tools.
 *
 * A success of the same tool/action resets only its own counter;
 * other tools/actions neither increment nor reset it. A denial or a
 * neutral outcome (approval timeout/cancelled) is neither an error
 * nor a success: it neither increments nor resets any counter.
 *
 * A grouped call with a missing or invalid action is keyed by that
 * raw action value (or by the tool alone when there is no action at
 * all), so repeated malformed calls lock only that malformed shape —
 * the least collateral — and every valid action stays usable.
 *
 * Scope is one run, not one turn: a new run (Main delegating the same
 * sub again, or a new Main turn) creates a fresh blocker and starts
 * counting again. Pure, so it can be unit-tested without Android;
 * ChatEngine (Main's turn) and SubAgentRunner (a sub's run) each own
 * one per run.
 */
class ToolErrorBlocker(private val maxConsecutiveErrors: Int) {
    companion object {
        /** Distinctive phrase in every blocker refusal, so the chat can tell a refusal apart from a real tool result (07/12/2026): a refused call never ran, so it proves no file was written — but it carries isError=false, like a success. */
        const val REFUSAL_MARKER = "switched off for the rest of this run"

        /**
         * The action a call names, normalized the way grouped-tool
         * validation normalizes it (trim + lowercase), or null when
         * the call carries no string action. An invalid action keeps
         * its raw normalized value as its own key, so it can only
         * ever lock itself.
         */
        fun actionOf(argsJson: String): String? {
            val args = runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }
                .getOrNull() ?: return null
            val primitive = args["action"] as? JsonPrimitive ?: return null
            // contentOrNull also stringifies numbers/booleans ({"action":3}
            // -> "3"); only a real string names an action, anything else
            // is the missing/invalid-action shape and locks only itself.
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

    /**
     * The refusal for a tool/action that is already switched off in
     * this run, or null when it may still run. The refusal names the
     * exact tool and action that locked. A normal result, not an
     * error — the caller reads it as an instruction, not a failure.
     */
    fun refusalFor(uid: String, displayName: String, action: String? = null): String? {
        if (key(uid, action) !in disabled) return null
        val what = if (action.isNullOrBlank()) "Tool '$displayName'"
        else "Tool '$displayName' action '$action'"
        return "$what failed $limit times in a row, so it is $REFUSAL_MARKER. " +
            "Do not call it again in this run. Use another tool or action, " +
            "or finish your turn with what you have."
    }

    /**
     * Record one outcome of a tool/action call in this run. Only an
     * error increments and only a success resets — and only this
     * tool/action's counter. Denied and neutral outcomes change
     * nothing.
     */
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

    /** Record one outcome of a tool call in this run. */
    fun record(uid: String, isError: Boolean, action: String? = null) {
        recordOutcome(
            uid, action,
            if (isError) ToolResultClassification.ERROR
            else ToolResultClassification.SUCCESS,
        )
    }
}
