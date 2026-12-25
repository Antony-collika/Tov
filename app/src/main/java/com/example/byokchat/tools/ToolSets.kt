package com.example.byokchat.tools

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * Grouped tool sets (Duy, 21/12/2026): formerly separate tools that
 * share one meaning become one model-facing tool with a closed
 * `action` enum. Only the 13 sets Duy approved are grouped; tools
 * whose meaning differs (web_read_page vs web_get_text, the script
 * trio, web_motion, ...) stay separate.
 *
 * Safety rules for every set:
 * - The action list is closed and named in full in the description;
 *   an unknown or missing action is refused with the list, before
 *   any checkpoint, so the model can correct itself in one round.
 * - A parameter that belongs to another action is refused by name,
 *   with the parameters this action actually takes — silently
 *   ignoring it would let the model believe it took effect. That
 *   includes a foreign null or empty value: it is named, never
 *   silently dropped (audit item 3, 23/12/2026).
 * - Every set's description carries one compact few-shot example
 *   (~10-20 tokens) teaching the shape: fill only the chosen
 *   action's parameters, never nulls for the other actions. One
 *   wrong call plus a retry resends the whole history, so the
 *   example is far cheaper than the error it prevents.
 * - Risk and checkpoint are per action, never per set: a delete
 *   action always asks, even when the set is set to Auto, and an
 *   "allow all in this round" never covers it (ToolRegistry and
 *   ConfirmationBroker read the action's own risk).
 * - The member tools keep their original run/preview code, so each
 *   action behaves exactly as the tool it replaced.
 */
class ToolAction(
    val name: String,
    /** Uid of the separate tool this action replaced. */
    val memberUid: String,
    val risk: Risk,
    /** Parameters this action cannot run without. */
    val required: List<String>,
    /** Every parameter this action accepts (required included). */
    val allowed: Set<String>,
    val preview: (suspend (ToolEnv, JsonObject) -> String)?,
    val run: suspend (ToolEnv, JsonObject) -> String,
)

/** One action of a set, taken from the member tool it replaces. */
fun Tool.asAction(
    name: String,
    required: List<String>,
    allowed: Set<String> = required.toSet(),
): ToolAction = ToolAction(name, uid, risk, required, allowed, previewFn, run)

/**
 * Shape check for one grouped call. Returns the specific cause, or
 * null when the call can run. Pure, so the wording is unit-tested.
 */
internal fun validateGroupedArgs(
    toolName: String,
    actions: List<ToolAction>,
    args: JsonObject,
): String? {
    val names = actions.map { it.name }
    val raw = args.str("action")
        ?: return "$toolName needs an 'action'. Actions are: ${names.joinToString(", ")}. " +
            "Call it again with one of those actions and that action's parameters."
    val action = actions.firstOrNull { it.name == raw.trim().lowercase() }
        ?: return "\"$raw\" is not an action of $toolName. Actions are: " +
            "${names.joinToString(", ")}. Call it again with one of those actions."
    val given = args.keys - "action"
    val foreign = given - action.allowed
    if (foreign.isNotEmpty()) {
        val takes = if (action.allowed.isEmpty()) "no other parameters"
        else "only: ${action.allowed.joinToString(", ")}"
        return "$toolName action \"${action.name}\" does not take " +
            "${foreign.joinToString(", ") { "'$it'" }}; it takes $takes. " +
            "Remove ${if (foreign.size == 1) "it" else "them"} and call again."
    }
    val missing = action.required.filter { key ->
        val v = args[key]
        v == null || v is JsonNull
    }
    if (missing.isNotEmpty()) {
        return "$toolName action \"${action.name}\" needs " +
            "${missing.joinToString(", ") { "'$it'" }}. " +
            "Call it again with ${if (missing.size == 1) "that parameter" else "those parameters"}."
    }
    return null
}

/**
 * Build one grouped tool from its actions. [risk] is derived: the
 * highest non-delete member risk (READ when every action is read or
 * delete), so Manage tools can offer Auto for the safe actions while
 * delete actions still always ask. [errorResult] wraps a validation
 * cause into the tool's result shape (web sets: ok=false).
 */
fun groupedTool(
    uid: String,
    group: ToolGroup,
    name: String,
    description: String,
    schema: JsonObject,
    needsWorkspace: Boolean,
    actions: List<ToolAction>,
    errorResult: ((String) -> String)? = null,
    /** One compact example call, e.g. {"action":"delete","path":"a.txt"}. */
    example: String,
): Tool {
    val risk = when {
        actions.any { it.risk == Risk.WRITE } -> Risk.WRITE
        else -> Risk.READ
    }
    fun actionOf(args: JsonObject): ToolAction? =
        actions.firstOrNull { it.name == args.str("action")?.trim()?.lowercase() }
    return Tool(
        uid = uid,
        group = group,
        risk = risk,
        defaultName = name,
        defaultDescription = description +
            " Example: $example Only that action's parameters — never nulls for other actions.",
        schema = schema,
        needsWorkspace = needsWorkspace,
        previewFn = { env, args ->
            val action = actionOf(args)
            val memberPreview = action?.preview
            when {
                action == null ->
                    validateGroupedArgs(name, actions, args) ?: "(no parameters)"
                memberPreview != null -> memberPreview(env, args)
                else -> args.entries.joinToString("\n") { (k, v) ->
                    "$k: " + (v.toString()).take(300)
                }.ifBlank { "(no parameters)" }
            }
        },
        actionRisks = actions.associate { it.name to it.risk },
        actionMemberUids = actions.associate { it.name to it.memberUid },
        validateArgs = { args -> validateGroupedArgs(name, actions, args) },
        errorResult = errorResult,
        run = { env, args ->
            validateGroupedArgs(name, actions, args)?.let { cause ->
                if (errorResult != null) return@Tool errorResult(cause)
                throw ToolException(cause)
            }
            actionOf(args)!!.run(env, args)
        },
    )
}
