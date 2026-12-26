package com.example.byokchat.tools

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

class ToolAction(
    val name: String,
    val memberUid: String,
    val risk: Risk,
    val required: List<String>,
    val allowed: Set<String>,
    val preview: (suspend (ToolEnv, JsonObject) -> String)?,
    val run: suspend (ToolEnv, JsonObject) -> String,
)

fun Tool.asAction(
    name: String,
    required: List<String>,
    allowed: Set<String> = required.toSet(),
): ToolAction = ToolAction(name, uid, risk, required, allowed, previewFn, run)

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

fun groupedTool(
    uid: String,
    group: ToolGroup,
    name: String,
    description: String,
    schema: JsonObject,
    needsWorkspace: Boolean,
    actions: List<ToolAction>,
    errorResult: ((String) -> String)? = null,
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
