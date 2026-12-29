package com.example.byokchat.tools

import android.content.Context
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.SettingsRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.*
import kotlin.coroutines.CoroutineContext

enum class Risk { READ, WRITE, DELETE }

enum class ToolMode(val label: String) {
    AUTO("Auto"), ASK("Ask first"), OFF("Off")
}

enum class ToolGroup(val label: String) {
    FILES("Files & folders"), TEXT("Text files"), DATA("Data processing"), DAILY("Daily tools"), AGENTS("Agents"), MEDIA("Internet access"), WEB("Web browser")
}

enum class ToolAudience { MAIN, SUB }

object ToolOfferGate {
    const val SEND_TOOL_UID = "sub.send"
    private val mainExcluded = setOf(SubAgentTools.WAKE_TOOL_UID, SEND_TOOL_UID)
    private val subExcluded = setOf(SubAgentTools.STOP_TOOL_UID, AskUserTools.ASK_USER_TOOL_UID)

    fun excludedFor(audience: ToolAudience): Set<String> = when (audience) {
        ToolAudience.MAIN -> mainExcluded
        ToolAudience.SUB -> subExcluded
    }

    fun effectiveUids(
        allUids: List<String>,
        selectedUids: Collection<String>,
        audience: ToolAudience,
        modeForUid: (String) -> ToolMode,
        availableForUid: (String) -> Boolean,
        needsWorkspaceForUid: (String) -> Boolean = { false },
        hasWorkspaceFolder: Boolean = true,
    ): List<String> {
        val selected = selectedUids.toSet()
        val excluded = excludedFor(audience)
        return allUids.filter { uid ->
            uid in selected &&
                uid !in excluded &&
                modeForUid(uid) != ToolMode.OFF &&
                availableForUid(uid) &&
                (hasWorkspaceFolder || !needsWorkspaceForUid(uid))
        }
    }
}

fun orderToolsForOffer(tools: List<Tool>): List<Tool> =
    tools.sortedWith(compareBy({ it.group.ordinal }, { internetAccessRank(it) }))

private fun internetAccessRank(tool: Tool): Int = when {
    tool.group != ToolGroup.MEDIA -> 0
    tool.uid == "local.media.play" -> 0
    tool.uid == "web.search" -> 2
    tool.uid == "web.fetch" -> 3
    else -> 1
}

class ToolException(message: String) : Exception(message)

class ConversationScope(val conversationId: String, val turnId: String? = null) : CoroutineContext.Element {
    companion object Key : CoroutineContext.Key<ConversationScope>

    override val key: CoroutineContext.Key<*> get() = Key
}

suspend fun currentConversationId(): String? = currentCoroutineContext()[ConversationScope]?.conversationId

suspend fun currentTurnId(): String? = currentCoroutineContext()[ConversationScope]?.turnId

class CallerScope(val agentId: String) : CoroutineContext.Element {
    companion object Key : CoroutineContext.Key<CallerScope>

    override val key: CoroutineContext.Key<*> get() = Key
}

suspend fun currentCallerAgentId(): String? = currentCoroutineContext()[CallerScope]?.agentId

class RunScope(
    val runKey: String,
    val explicitUserTask: Boolean = false,
    val taskStartedAtMs: Long = 0L,
    val agentName: String = "Main",
    val turnNo: Int = 0,
) : CoroutineContext.Element {
    companion object Key : CoroutineContext.Key<RunScope>

    override val key: CoroutineContext.Key<*> get() = Key
}

suspend fun currentRunKey(): String? = currentCoroutineContext()[RunScope]?.runKey

suspend fun currentRunExplicitUserTask(): Boolean =
    currentCoroutineContext()[RunScope]?.explicitUserTask == true

suspend fun currentRunTaskStartedAtMs(): Long =
    currentCoroutineContext()[RunScope]?.taskStartedAtMs ?: 0L

suspend fun currentRunScope(): RunScope? = currentCoroutineContext()[RunScope]

class ToolImageScope : CoroutineContext.Element {
    companion object Key : CoroutineContext.Key<ToolImageScope>

    override val key: CoroutineContext.Key<*> get() = Key

    private val attached = mutableListOf<String>()
    val imagePaths: List<String> get() = synchronized(attached) { attached.toList() }

    fun attach(path: String) {
        synchronized(attached) { attached += path }
    }
}

suspend fun attachToolImage(path: String): Boolean {
    val scope = currentCoroutineContext()[ToolImageScope] ?: return false
    scope.attach(path)
    return true
}

suspend fun currentToolAttachedImageCount(): Int =
    currentCoroutineContext()[ToolImageScope]?.imagePaths?.size ?: 0

class ToolEnv(
    val app: Context,
    val fs: WorkspaceFs,
    val db: AppDatabase,
    val settings: SettingsRepository,
    val permissions: PermissionBroker,
    val progress: ToolProgressBroker = ToolProgressBroker(),
)

class Tool(
    val uid: String,
    val group: ToolGroup,
    val risk: Risk,
    val defaultName: String,
    val defaultDescription: String,
    val schema: JsonObject,
    val needsWorkspace: Boolean = false,
    val unavailableHint: String? = null,
    val isAvailable: (ToolEnv) -> Boolean = { true },
    val previewFn: (suspend (ToolEnv, JsonObject) -> String)? = null,
    val schemaProvider: (() -> JsonObject)? = null,
    val actionRisks: Map<String, Risk> = emptyMap(),
    val actionMemberUids: Map<String, String> = emptyMap(),
    val validateArgs: ((JsonObject) -> String?)? = null,
    val errorResult: ((String) -> String)? = null,
    val run: suspend (ToolEnv, JsonObject) -> String,
) {
    val defaultMode: ToolMode get() = if (risk == Risk.READ) ToolMode.AUTO else ToolMode.ASK

    val isGrouped: Boolean get() = actionRisks.isNotEmpty()

    fun riskFor(args: JsonObject): Risk =
        args.str("action")?.trim()?.lowercase()?.let { actionRisks[it] } ?: risk

    fun memberUidFor(args: JsonObject): String =
        args.str("action")?.trim()?.lowercase()?.let { actionMemberUids[it] } ?: uid

    suspend fun preview(env: ToolEnv, args: JsonObject): String =
        previewFn?.invoke(env, args) ?: args.entries.joinToString("\n") { (k, v) ->
            "$k: " + ((v as? JsonPrimitive)?.contentOrNull ?: v.toString()).take(300)
        }.ifBlank { "(no parameters)" }
}

fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
fun JsonObject.reqStr(k: String): String = str(k) ?: throw ToolException("Missing parameter '$k'.")
fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.let {
    it.intOrNull ?: it.doubleOrNull?.toInt()
        ?: it.contentOrNull?.trim()?.toIntOrNull()
        ?: it.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { d -> d % 1.0 == 0.0 }?.toInt()
}
fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
fun JsonObject.strList(k: String): List<String>? =
    (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

class SchemaBuilder {
    private val props = linkedMapOf<String, JsonElement>()
    private val req = mutableListOf<String>()

    private fun add(name: String, type: String, desc: String, required: Boolean, extra: JsonObjectBuilder.() -> Unit = {}) {
        props[name] = buildJsonObject {
            put("type", type)
            put("description", desc)
            extra()
        }
        if (required) req += name
    }

    fun str(name: String, desc: String, required: Boolean = false, enum: List<String>? = null) =
        add(name, "string", desc, required) {
            if (enum != null) put("enum", JsonArray(enum.map { JsonPrimitive(it) }))
        }

    fun int(
        name: String,
        desc: String,
        required: Boolean = false,
        enum: List<Int>? = null,
    ) = add(name, "integer", desc, required) {
        if (enum != null) put("enum", JsonArray(enum.map { JsonPrimitive(it) }))
    }
    fun bool(name: String, desc: String, required: Boolean = false) = add(name, "boolean", desc, required)
    fun strArray(name: String, desc: String, required: Boolean = false) = add(name, "array", desc, required) {
        put("items", buildJsonObject { put("type", "string") })
    }

    fun build(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(props))
        if (req.isNotEmpty()) put("required", JsonArray(req.map { JsonPrimitive(it) }))
    }
}

fun schema(block: SchemaBuilder.() -> Unit): JsonObject = SchemaBuilder().apply(block).build()

class TextDoc(val lines: MutableList<String>, val eol: String, var trailing: Boolean) {
    fun render(): String = if (lines.isEmpty()) "" else lines.joinToString(eol) + if (trailing) eol else ""

    companion object {
        fun parse(text: String): TextDoc {
            if (text.isEmpty()) return TextDoc(mutableListOf(), "\n", false)
            val eol = if (text.contains("\r\n")) "\r\n" else "\n"
            val trailing = text.endsWith(eol)
            val body = if (trailing) text.removeSuffix(eol) else text
            return TextDoc(body.split(eol).toMutableList(), eol, trailing)
        }
    }
}

fun previewText(s: String, maxLines: Int = 12, maxChars: Int = 800): String {
    val lines = s.lines()
    var out = lines.take(maxLines).joinToString("\n")
    if (lines.size > maxLines) out += "\n… (${lines.size - maxLines} more lines)"
    return if (out.length > maxChars) out.take(maxChars) + "\n…[preview cut for length]" else out
}
