package com.example.byokchat.tools

import com.example.byokchat.browser.FillApprovalItem
import com.example.byokchat.browser.FormFillApproval
import com.example.byokchat.browser.CellGrid
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put


internal val VALUE_CLICK_TYPES = setOf(
    "checkbox", "radio", "range", "date", "select",
)

internal val BATCH_ACTIONS = listOf(
    "navigate", "back", "forward", "reload", "stop", "read_page",
    "find", "get_text", "click", "fill", "select", "scroll",
    "key", "wait", "drag", "swipe",
)

internal const val BATCH_MAX_ACTIONS = 12

internal fun WebTools.batchSchema(): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
        put("actions", buildJsonObject {
            put("type", "array")
            put(
                "description",
                "1 to 12 actions, run in order. Each has an 'action' plus " +
                    "that action's own parameters.",
            )
            put("minItems", 1)
            put("maxItems", BATCH_MAX_ACTIONS)
            put("items", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    fun prop(
                        name: String,
                        type: String,
                        desc: String,
                        enum: List<String>? = null,
                    ) {
                        put(name, buildJsonObject {
                            put("type", type)
                            put("description", desc)
                            if (enum != null) {
                                put("enum", JsonArray(enum.map { JsonPrimitive(it) }))
                            }
                        })
                    }
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", JsonArray(BATCH_ACTIONS.map { JsonPrimitive(it) }))
                        put("description", "Which action to run at this step")
                    })
                    prop("url", "string", "navigate: page to open")
                    prop("query", "string", "find: word or phrase to look for")
                    prop("ref", "integer", "click/fill/select/get_text: reference number")
                    prop("marker", "string", "get_text: marker of held text to read")
                    prop("offset", "integer", "get_text: with marker, the character offset named")
                    prop("cell", "string", "click: cell containing the target object's centre, for example E11")
                    prop("text", "string", "fill: text to type")
                    put("values", buildJsonObject {
                        put("type", "array")
                        put("description", "select: option values to choose")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                    prop("direction", "string", "scroll: up or down, instead of target_y; swipe: up, down, left or right")
                    prop("amount", "integer", "scroll with direction: pixels; leave empty for one screen")
                    prop("target_y", "integer", "scroll: absolute page y, instead of direction and amount")
                    prop("keys", "string", "key: keys to press, for example Enter")
                    prop("seconds", "integer", "wait: seconds to wait")
                    prop("from", "string", "drag: cell containing the centre of the object or handle; swipe: cell containing the swipe start point")
                    prop("to", "string", "drag: cell containing the intended drop point")
                })
                put("required", JsonArray(listOf(JsonPrimitive("action"))))
            })
        })
    })
    put("required", JsonArray(listOf(JsonPrimitive("actions"))))
}

internal suspend fun WebTools.executeBatch(
    session: BrowserSessionGateway,
    args: JsonObject,
    checker: ActionCheckerDeps? = null,
): String {
    val raw = args["actions"] as? JsonArray
        ?: return webError("Give 'actions': a list of 1 to $BATCH_MAX_ACTIONS actions to run in order.")
    if (raw.isEmpty()) {
        return webError("Give at least one action in 'actions'.")
    }
    if (raw.size > BATCH_MAX_ACTIONS) {
        return webError(
            "A batch holds at most $BATCH_MAX_ACTIONS actions; " +
                "you gave ${raw.size}. Split it into two batches.",
        )
    }
    val steps = mutableListOf<JsonObject>()
    for ((index, element) in raw.withIndex()) {
        val step = element as? JsonObject
            ?: return webError("Batch step ${index + 1} is not an action object.")
        validateBatchStep(step)?.let { cause ->
            return webError("Batch step ${index + 1}: $cause Nothing was run.")
        }
        steps += step
    }
    val quick = steps.size > 1 && session.quickBatchActionEnabled()
    if (quick) session.beginQuickBatch()
    var quickSettled = false
    suspend fun finalPageAfterQuick(): String {
        quickSettled = true
        return try {
            renderSnapshotForModel(session.settleAfterQuickBatch())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            webError(
                "The batch actions were delivered, but the final " +
                    "page check failed: " +
                    (e.message ?: e.javaClass.simpleName),
            )
        }
    }
    try {
        val lines = mutableListOf<String>()
        var lastResult = ""
        var lastAction = ""
        val formApprovals = mutableMapOf<String, FormFillApproval>()
        for ((index, step) in steps.withIndex()) {
            val action = step.str("action")?.trim()?.lowercase().orEmpty()
            lastAction = action
            val isLast = index == steps.lastIndex
            val result = try {
                val refusal = if (action == "fill" || action == "select") {
                    preapproveBatchForm(
                        session, steps, index, formApprovals,
                    )
                } else {
                    null
                }
                val preApproved = formApprovals.values.toList()
                if (refusal != null) {
                    refusal
                } else if (!quick && isLast) {
                    session.withFullFinalBatchSnapshot {
                        runBatchStep(session, step, checker, preApproved)
                    }
                } else {
                    runBatchStep(session, step, checker, preApproved)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                webError(e.message ?: e.javaClass.simpleName)
            }
            lastResult = result
            lines += batchStepLine(
                index = index,
                action = action,
                result = result,
                intermediate = !isLast,
            )
            if (ApprovalText.classificationOf(result) != null) {
                val finalPage = if (quick) finalPageAfterQuick() else null
                return buildString {
                    append(result)
                    append(
                        "\nBatch stopped at step ${index + 1} of " +
                            "${steps.size} ($action); later steps " +
                            "were not run.",
                    )
                    if (lines.size > 1) {
                        append("\n")
                            .append(lines.dropLast(1).joinToString("\n"))
                    }
                    if (finalPage != null) {
                        append("\nFinal page:\n").append(finalPage)
                    }
                }
            }
            if (result.startsWith("ok=false")) {
                val cause = batchErrorCause(result)
                val finalPage = if (quick) {
                    finalPageAfterQuick()
                } else {
                    lastResult
                }
                return buildString {
                    append(
                        "ok=false effect=refused error=\"Batch " +
                            "stopped at step ",
                    )
                    append("${index + 1} of ${steps.size} ($action): ")
                    append(cause.replace("\"", "'"))
                    append(" Later steps were not run.\"\n")
                    append(lines.joinToString("\n"))
                    append("\nFinal page:\n").append(finalPage)
                }
            }
        }
        val finalPage = if (quick) finalPageAfterQuick() else lastResult
        if (quick && finalPage.startsWith("ok=false")) {
            val cause = batchErrorCause(finalPage)
            return buildString {
                append(
                    "ok=false effect=refused error=\"Batch steps " +
                        "were delivered, but the final page check " +
                        "failed: ",
                )
                append(cause.replace("\"", "'"))
                append("\"\n")
                append(lines.joinToString("\n"))
                append("\nFinal page:\n").append(finalPage)
            }
        }
        return buildString {
            append("ok=true effect=batch steps=${steps.size} ")
            append(
                "url=${session.currentUrl()} " +
                    "title=\"${session.currentTitle()}\"\n",
            )
            append(lines.joinToString("\n"))
            if (!quick && lastAction == "get_text") {
                append("\nFinal result:\n")
            } else {
                append("\nFinal page:\n")
            }
            append(finalPage)
        }
    } finally {
        if (quick && !quickSettled) session.cancelQuickBatch()
    }
}

internal suspend fun WebTools.batchStepLine(
    index: Int,
    action: String,
    result: String,
    intermediate: Boolean,
): String {
    val head = "Step ${index + 1} $action: "
    if (action == "get_text" && !result.startsWith("ok=false") &&
        ApprovalText.classificationOf(result) == null
    ) {
        val entry = LongContent.hold(
            label = "batch get_text step ${index + 1} text",
            text = result,
            continuation = ContinuationCall("web_get_text"),
        )
        val excerpt = result.replace("\n", " ").take(300)
        return head + "[untrusted excerpt of ${result.length} characters] " +
            excerpt + if (entry != null) {
                " [full text held: " +
                    entry.continuation.render(entry.marker, 0) + "]"
            } else {
                " [full text could not be held (no conversation " +
                    "scope); call web_get_text on its own for it]"
            }
    }
    val compact = compactStepResult(result)
    if (!intermediate || result.startsWith("ok=false") ||
        ApprovalText.classificationOf(result) != null
    ) {
        return head + compact
    }
    val omittedSnapshot = result.lines().any { line ->
        line.startsWith("Page: ") ||
            line.startsWith("Page delta since") ||
            line.startsWith("No change since the previous snapshot")
    }
    val omittedPlain = !result.startsWith("ok=true") &&
        result.replace("\n", " ").length > 300
    if (!omittedSnapshot && !omittedPlain) return head + compact
    val entry = LongContent.hold(
        label = "batch step ${index + 1} $action result",
        text = result,
        continuation = ContinuationCall("web_get_text"),
    )
    val label = if (omittedSnapshot) {
        "[intermediate snapshot summarized"
    } else {
        "[excerpt of ${result.length} characters"
    }
    return head + compact + " " + label + if (entry != null) {
        "; full step result held: " +
            entry.continuation.render(entry.marker, 0) + "]"
    } else {
        "; full step result could not be held (no conversation " +
            "scope), so only this summary and the final page " +
            "are available]"
    }
}

internal fun WebTools.validateBatchStep(step: JsonObject): String? {
    val action = step.str("action")?.trim()?.lowercase()
        ?: return "give an 'action' for this step."
    if (action !in BATCH_ACTIONS) {
        return "\"$action\" cannot run in a batch. Batch actions are: " +
            BATCH_ACTIONS.joinToString(", ") +
            ". Use its own tool for screenshot, zoom, upload, tabs and scripts."
    }
    fun missing(name: String) = "$action needs '$name'."
    return when (action) {
        "navigate" -> {
            val url = step.str("url")
            if (url.isNullOrBlank()) missing("url")
            else if (normalizeNavigateUrl(url) == null) {
                "give a valid https:// URL to open."
            } else null
        }
        "find" -> if (step.str("query").isNullOrBlank()) missing("query") else null
        "get_text" -> {
            val ref = step.int("ref")
            val offset = step.int("offset")
            when {
                ref != null && ref <= 0 -> "ref must be a positive reference number."
                offset != null && offset < 0 -> "offset cannot be negative."
                else -> null
            }
        }
        "click" -> {
            val ref = step.int("ref")
            val cell = step.str("cell")
            when {
                ref != null && cell != null ->
                    "give either ref or a cell, not both."
                ref == null && cell.isNullOrBlank() ->
                    "give ref, or a cell containing the target object's centre, " +
                        "for example {\"cell\":\"E11\"}."
                ref != null && ref <= 0 -> "ref must be a positive reference number."
                cell != null -> when (val parsed = CellGrid.parse(cell)) {
                    is CellGrid.Parsed.Error -> parsed.cause
                    is CellGrid.Parsed.Ok -> null
                }
                else -> null
            }
        }
        "fill" -> when {
            step.int("ref") == null -> missing("ref")
            (step.int("ref") ?: 0) <= 0 -> "ref must be a positive reference number."
            step.str("text") == null -> missing("text")
            else -> null
        }
        "select" -> when {
            step.int("ref") == null -> missing("ref")
            step.strList("values").isNullOrEmpty() -> missing("values")
            else -> null
        }
        "scroll" -> validateScrollArgs(
            step.str("direction"), step.int("amount"), step.int("target_y"),
        )
        "key" -> if (step.str("keys").isNullOrBlank()) missing("keys") else null
        "wait" -> {
            val seconds = step.int("seconds")
            when {
                seconds == null -> missing("seconds")
                seconds !in 0..30 -> "wait seconds must be between 0 and 30."
                else -> null
            }
        }
        "drag" -> {
            val from = step.str("from")
            val to = step.str("to")
            when {
                from.isNullOrBlank() -> missing("from")
                to.isNullOrBlank() -> missing("to")
                else -> when (val p = CellGrid.parse(from)) {
                    is CellGrid.Parsed.Error -> "drag start: ${p.cause}"
                    is CellGrid.Parsed.Ok -> when (val q = CellGrid.parse(to)) {
                        is CellGrid.Parsed.Error -> "drag end: ${q.cause}"
                        is CellGrid.Parsed.Ok -> null
                    }
                }
            }
        }
        "swipe" -> {
            val from = step.str("from")
            val dir = step.str("direction")?.lowercase()
            when {
                from.isNullOrBlank() -> missing("from")
                dir !in setOf("up", "down", "left", "right") ->
                    "swipe direction must be up, down, left or right."
                else -> when (val p = CellGrid.parse(from)) {
                    is CellGrid.Parsed.Error -> "swipe start: ${p.cause}"
                    is CellGrid.Parsed.Ok -> null
                }
            }
        }
        else -> null
    }
}

internal suspend fun WebTools.preapproveBatchForm(
    session: BrowserSessionGateway,
    steps: List<JsonObject>,
    fromIndex: Int,
    approvals: MutableMap<String, FormFillApproval>,
): String? {
    val refs = session.currentRefs().associateBy { it.ref }
    fun itemOf(step: JsonObject): FillApprovalItem? {
        val action = step.str("action")?.trim()?.lowercase()
        val ref = step.int("ref") ?: return null
        val entry = refs[ref] ?: return null
        val value = when (action) {
            "fill" -> step.str("text") ?: return null
            "select" -> step.strList("values")
                ?.joinToString(", ") ?: return null
            else -> return null
        }
        return FillApprovalItem(identityOf(entry.element), value)
    }
    val first = itemOf(steps[fromIndex]) ?: return null
    val formKey = first.identity.formKey
    val items = mutableListOf<FillApprovalItem>()
    for (index in fromIndex..steps.lastIndex) {
        val step = steps[index]
        val action = step.str("action")?.trim()?.lowercase()
        if (action in setOf(
                "navigate", "back", "forward", "reload",
            )
        ) {
            break
        }
        if (action == "key" &&
            step.str("keys")?.trim()
                .equals("Enter", ignoreCase = true)
        ) {
            break
        }
        if (action != "fill" && action != "select") continue
        val item = itemOf(step) ?: continue
        if (item.identity.formKey != formKey) continue
        items += item
    }
    if (items.size <= 1) return null
    val host = hostOf(session)
    val existing = approvals[formKey]
    if (existing != null && items.all { existing.covers(host, it) }) {
        return null
    }
    fillGate(session, items, formApproval = true)
        ?.let { return it }
    approvals[formKey] = FormFillApproval(host, formKey, items)
    return null
}

internal suspend fun WebTools.runBatchStep(
    session: BrowserSessionGateway,
    step: JsonObject,
    checker: ActionCheckerDeps? = null,
    preApproved: List<FormFillApproval> = emptyList(),
): String = when (step.str("action")?.trim()?.lowercase()) {
    "navigate" -> executeNavigate(session, step.str("url"))
    "back" -> renderSnapshotForModel(session.back())
    "forward" -> renderSnapshotForModel(session.forward())
    "reload" -> renderSnapshotForModel(session.reload())
    "stop" -> renderSnapshotForModel(session.stopLoading())
    "read_page" -> renderSnapshotForModel(session.readPage())
    "find" -> renderSnapshotForModel(session.find(step.reqStr("query")))
    "get_text" -> executeGetText(
        session, step.int("ref"), step.str("marker"), step.int("offset") ?: 0,
    )
    "click" -> executeClick(
        session, step.int("ref"), cell = step.str("cell"),
        checker = checker,
    )
    "fill" -> executeFill(session, step.int("ref")!!, step.reqStr("text"), preApproved)
    "select" -> executeSelect(session, step.int("ref")!!, step.strList("values")!!, checker, preApproved)
    "scroll" -> executeScroll(
        session, step.str("direction"), step.int("amount"), step.int("target_y"),
    )
    "key" -> executeKey(session, step.reqStr("keys"), checker)
    "wait" -> renderSnapshotForModel(session.wait(step.int("seconds")!!))
    "drag" -> executeDrag(session, step.reqStr("from"), step.reqStr("to"), checker)
    "swipe" -> executeSwipe(session, step.reqStr("from"), step.reqStr("direction"), checker)
    else -> webError("That action cannot run in a batch.")
}

internal fun WebTools.compactStepResult(result: String): String {
    val lines = result.lines()
    val head = lines.firstOrNull().orEmpty()
    if (head.startsWith("ok=false")) return head
    if (!head.startsWith("ok=true")) {
        val flat = result.replace("\n", " ")
        return if (flat.length <= 300) flat
        else "[excerpt of ${result.length} characters] " +
            flat.take(300) + "…"
    }
    val extra = lines.drop(1)
        .takeWhile { line ->
            !line.startsWith("[Untrusted ") &&
                !line.startsWith("<untrusted") &&
                !line.startsWith("Page: ") &&
                !line.startsWith("Page delta since") &&
                !line.startsWith("No change since the previous snapshot")
        }
        .filter { it.isNotBlank() }
        .joinToString(" ") { line ->
            if (line.length <= 240) {
                line
            } else {
                line.take(240) +
                    "…[line cut for length: ${line.length} " +
                    "characters in full]"
            }
        }
    return if (extra.isBlank()) head else "$head $extra"
}

internal fun WebTools.batchErrorCause(result: String): String {
    val match = Regex("""error="([^"]*)"""").find(result)
    return match?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        ?: result.lines().firstOrNull().orEmpty().take(300)
}

internal fun WebTools.extractRefNumbers(code: String): List<Int> =
    Regex("""ref\s*(?:=\s*["']?|#?\s*)(\d+)""").findAll(code)
        .mapNotNull { it.groupValues[1].toIntOrNull() }
        .distinct().toList()
