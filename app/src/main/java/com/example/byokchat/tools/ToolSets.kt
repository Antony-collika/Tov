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

/**
 * Member uid -> grouped uid, for every tool folded into a set
 * (21/12/2026). Stored tool lists (saved agents, the Tools card,
 * agent config files, old backups) migrate through this map: having
 * any member selected selects the whole set, because the set is now
 * the unit the user picks. Delete actions inside a set still always
 * ask, so migration never silently grants an unconfirmed delete.
 */
val LEGACY_TOOL_UIDS: Map<String, String> = mapOf(
    // file_manage / file_archive
    "fs.mkdir" to "fs.manage",
    "fs.copy" to "fs.manage",
    "fs.move" to "fs.manage",
    "fs.rename" to "fs.manage",
    "fs.delete" to "fs.manage",
    "fs.zip" to "fs.archive",
    "fs.unzip" to "fs.archive",
    // text_read / text_edit_lines
    "txt.read" to "txt.read_set",
    "txt.read_many" to "txt.read_set",
    "txt.insert_lines" to "txt.edit_lines",
    "txt.delete_lines" to "txt.edit_lines",
    // csv_analyze / csv_edit / json_read / convert_format
    "csv.read" to "csv.analyze",
    "csv.filter" to "csv.analyze",
    "csv.sort" to "csv.analyze",
    "csv.stats" to "csv.analyze",
    "csv.append_row" to "csv.edit",
    "csv.update_cell" to "csv.edit",
    "json.validate" to "json.read",
    "json.format" to "json.read",
    "json.get" to "json.read",
    "convert.csv_to_json" to "convert.format",
    "convert.json_to_csv" to "convert.format",
    "convert.md_to_html" to "convert.format",
    // note / todo
    "note.save" to "note",
    "note.list" to "note",
    "note.get" to "note",
    "note.update" to "note",
    "note.delete" to "note",
    "todo.add" to "todo",
    "todo.list" to "todo",
    "todo.complete" to "todo",
    "todo.delete" to "todo",
    // web_url / web_navigation / web_tab
    "web.navigate" to "web.url",
    "web.new_tab" to "web.url",
    "web.back" to "web.navigation",
    "web.forward" to "web.navigation",
    "web.reload" to "web.navigation",
    "web.stop" to "web.navigation",
    "web.list_tabs" to "web.tab",
    "web.switch_tab" to "web.tab",
    "web.close_tab" to "web.tab",
)

/** One stored uid, migrated to its grouped set when it was folded into one. */
fun migrateToolUid(uid: String): String = LEGACY_TOOL_UIDS[uid] ?: uid

/** A stored tool list, migrated and de-duplicated, order preserved. */
fun migrateToolUids(uids: List<String>): List<String> =
    uids.map(::migrateToolUid).distinct()

/**
 * Stored per-tool edits, migrated to grouped uids. When several
 * members of one set had edits, the most restrictive mode wins
 * (Off over Ask first over Auto) so migration never loosens a
 * checkpoint the user set. A description edited for one member is
 * dropped: it described that single action and would mislead the
 * model about the whole set.
 */
fun migrateToolPrefs(prefs: Map<String, ToolPref>): Map<String, ToolPref> {
    fun rank(mode: String?): Int = when (mode) {
        ToolMode.OFF.name -> 2
        ToolMode.ASK.name -> 1
        ToolMode.AUTO.name -> 0
        else -> -1
    }
    val out = linkedMapOf<String, ToolPref>()
    for ((uid, pref) in prefs) {
        val migrated = migrateToolUid(uid)
        val clean = if (migrated == uid) pref else pref.copy(description = null)
        val existing = out[migrated]
        out[migrated] = when {
            existing == null -> clean
            rank(clean.mode) > rank(existing.mode) ->
                clean.copy(description = existing.description ?: clean.description)
            else -> existing.copy(description = existing.description ?: clean.description)
        }
    }
    return out.filterValues { !it.isEmpty() }
}
