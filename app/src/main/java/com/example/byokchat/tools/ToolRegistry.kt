package com.example.byokchat.tools

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.ToolDef
import com.example.byokchat.chat.ActiveToolPhase
import com.example.byokchat.chat.AgentActivityStatus
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.chat.ToolOutcome
import com.example.byokchat.chat.ToolRuntime
import com.example.byokchat.data.normalizeWriteSubfolder
import com.example.byokchat.util.ApprovalWaitTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.EmptyCoroutineContext

class ToolRegistry(
    private val env: ToolEnv,
    private val prefs: ToolPrefs,
    private val confirmations: ConfirmationBroker,
    private val teamProvider: () -> List<com.example.byokchat.chat.SubAgentConfig> = { emptyList() },
    private val agentStore: () -> com.example.byokchat.chat.SubAgentStore? = { null },
    private val askUserBroker: AskUserBroker? = null,
    private val browserDeps: BrowserDeps? = null,
    private val activityStatus: AgentActivityStatus = AgentActivityStatus(),
) : ToolRuntime {
    var subRunner: com.example.byokchat.chat.SubAgentRunner? = null
    var onMainWakeText: ((String, String) -> Unit)? = null

    val all: List<Tool> = orderToolsForOffer(FsTools.build() + TextTools.build() + DataTools.build() + JsTools.build() + DailyTools.build() + WeatherTools.build() + YouTubeTools.build() + MediaTools.build() + SubAgentTools.build({ subRunner }, teamProvider, agentStore = agentStore, grantableTools = { all.filter { mode(it) != ToolMode.OFF && isAvailable(it) } }, requestMainWakeText = { onMainWakeText }) + (askUserBroker?.let { AskUserTools.build(it) } ?: emptyList()) + (browserDeps?.let { WebTools.build(
                it.session, it.interpreter, it.vault, it.audit,
                userScripts = it.userScripts
                    ?: com.example.byokchat.browser.InMemoryUserScriptStore(),
            ) } ?: emptyList()))
    private val byUid = all.associateBy { it.uid }

    fun tool(uid: String): Tool? = byUid[uid]

    fun effectiveName(t: Tool): String = t.defaultName

    fun effectiveDescription(t: Tool): String =
        resolveEffectiveDescription(t.defaultDescription, prefs.get(t.uid).description)

    fun setDescription(t: Tool, text: String) {
        val trimmed = text.trim()
        prefs.update(t.uid) {
            it.copy(description = if (trimmed.isEmpty() || trimmed == t.defaultDescription) null else trimmed)
        }
    }

    fun mode(t: Tool): ToolMode {
        val m = prefs.get(t.uid).mode?.let { runCatching { ToolMode.valueOf(it) }.getOrNull() } ?: t.defaultMode
        return if (t.risk == Risk.DELETE && m == ToolMode.AUTO) ToolMode.ASK else m
    }

    fun modeFor(t: Tool, args: JsonObject): ToolMode {
        val stored = prefs.get(t.uid).mode?.let { runCatching { ToolMode.valueOf(it) }.getOrNull() }
        val risk = t.riskFor(args)
        return when (stored) {
            ToolMode.OFF -> ToolMode.OFF
            ToolMode.ASK -> ToolMode.ASK
            ToolMode.AUTO -> if (risk == Risk.DELETE) ToolMode.ASK else ToolMode.AUTO
            null -> if (risk == Risk.READ) ToolMode.AUTO else ToolMode.ASK
        }
    }

    fun setMode(t: Tool, m: ToolMode) {
        prefs.update(t.uid) {
            it.copy(mode = if (!t.isGrouped && m == t.defaultMode) null else m.name)
        }
    }

    fun resetMode(t: Tool) {
        prefs.update(t.uid) { it.copy(mode = null) }
    }

    fun toolPrefsSnapshot(): Map<String, ToolPref> = prefs.prefs.value

    fun defaultParamDescription(t: Tool, param: String): String? {
        val props = t.schema["properties"] as? JsonObject ?: return null
        val p = props[param] as? JsonObject ?: return null
        return (p["description"] as? JsonPrimitive)?.contentOrNull
    }

    fun paramDescription(t: Tool, param: String): String =
        defaultParamDescription(t, param).orEmpty()

    fun effectiveSchema(t: Tool): JsonObject = t.schemaProvider?.invoke() ?: t.schema

    fun isAvailable(t: Tool): Boolean {
        if (!t.needsWorkspace) return t.isAvailable(env)
        val workspaceOk = env.fs.accessible.value ?: env.settings.playgroundUris.value.isNotEmpty()
        return workspaceOk && t.isAvailable(env)
    }

    fun hasEnabledWorkspaceTools(): Boolean = all.any { it.needsWorkspace && mode(it) != ToolMode.OFF }

    override fun isToolOff(uid: String): Boolean =
        byUid[uid]?.let { mode(it) == ToolMode.OFF } ?: true

    override fun uidForName(name: String, exposed: List<ParsedTool>?): String? =
        if (exposed != null) exposed.firstOrNull { it.name == name }?.uid
        else all.firstOrNull { it.defaultName == name }?.uid

    override fun nameForUid(uid: String, exposed: List<ParsedTool>?): String? =
        exposed?.firstOrNull { it.uid == uid }?.name ?: byUid[uid]?.defaultName

    override fun allUids(): List<String> = all.map { it.uid }

    fun effectiveMainToolUids(selectedUids: Collection<String>): List<String> =
        ToolOfferGate.effectiveUids(
            allUids = all.map { it.uid },
            selectedUids = selectedUids,
            audience = ToolAudience.MAIN,
            modeForUid = { uid -> byUid[uid]?.let(::mode) ?: ToolMode.OFF },
            availableForUid = { uid -> byUid[uid]?.let(::isAvailable) ?: false },
        )

    fun effectiveSubToolUids(selectedUids: Collection<String>, workspaceFolder: String): List<String> =
        ToolOfferGate.effectiveUids(
            allUids = all.map { it.uid },
            selectedUids = selectedUids,
            audience = ToolAudience.SUB,
            modeForUid = { uid -> byUid[uid]?.let(::mode) ?: ToolMode.OFF },
            availableForUid = { uid -> byUid[uid]?.let(::isAvailable) ?: false },
            needsWorkspaceForUid = { uid -> byUid[uid]?.needsWorkspace ?: false },
            hasWorkspaceFolder = workspaceFolder.isNotBlank(),
        )

    fun offerBlockReason(
        tool: Tool,
        audience: ToolAudience,
        workspaceFolder: String = "workspace",
    ): String? = when {
        tool.uid in ToolOfferGate.excludedFor(audience) ->
            if (audience == ToolAudience.MAIN) "Only sub-agents can use this tool" else "Only Main can use this tool"
        mode(tool) == ToolMode.OFF -> "Off in Manage tools"
        !isAvailable(tool) -> "Not available right now"
        audience == ToolAudience.SUB && tool.needsWorkspace && workspaceFolder.isBlank() ->
            "Needs a workspace folder"
        else -> null
    }

    override suspend fun definitionsForMain(selectedUids: List<String>): List<Pair<String, ToolDef>> {
        withContext(Dispatchers.IO) { env.fs.refreshIfStale() }
        return effectiveMainToolUids(selectedUids).mapNotNull { uid ->
            byUid[uid]?.let { tool ->
                tool.uid to ToolDef(tool.defaultName, effectiveDescription(tool), effectiveSchema(tool))
            }
        }
    }

    override suspend fun definitionsForSub(agent: com.example.byokchat.chat.SubAgentConfig): List<Pair<String, ToolDef>> {
        withContext(Dispatchers.IO) { env.fs.refreshIfStale() }
        val folder = agent.workspaceFolder.trim()
        return effectiveSubToolUids(agent.toolUids, folder).mapNotNull { uid ->
            byUid[uid]?.let { tool ->
                val def = ToolDef(tool.defaultName, effectiveDescription(tool), effectiveSchema(tool))
                if (folder.isEmpty() || !tool.needsWorkspace) tool.uid to def
                else tool.uid to ToolDef(
                    def.name,
                    ModelFacingText.jailToolText(def.description),
                    jailJson(def.schema) as JsonObject,
                )
            }
        }
    }

    private fun jailJson(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (_, v) -> jailJson(v) })
        is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(element.map(::jailJson))
        is JsonPrimitive -> if (element.isString) JsonPrimitive(ModelFacingText.jailToolText(element.content)) else element
        else -> element
    }

    private suspend fun callerWorkspaceFolder(): String? {
        val callerId = currentCallerAgentId() ?: return null
        return teamProvider().firstOrNull { it.id == callerId }?.workspaceFolder?.trim() ?: ""
    }

    private fun aiWriteViolation(tool: Tool, args: JsonObject, jailFolder: String? = null): String? {
        if (tool.riskFor(args) != Risk.WRITE) return null
        val memberUid = tool.memberUidFor(args)
        val sub = normalizeWriteSubfolder(env.settings.allowedWriteSubfolder.value)
        fun eff(path: String): String = if (!jailFolder.isNullOrEmpty()) "$jailFolder/$path" else path
        fun underSubfolder(path: String): Boolean = underWriteSubfolder(eff(path), sub)
        fun isTextTarget(path: String): Boolean {
            val doc = runCatching { env.fs.find(eff(path)) }.getOrNull() ?: return true
            if (env.fs.isDir(doc)) return true
            return env.fs.isTextFile(doc)
        }
        val fileDestKeys: List<String> = when {
            memberUid.startsWith("txt.") -> listOf("path", "output_path")
            memberUid in setOf("fs.copy", "fs.move", "fs.rename", "fs.zip") -> listOf("dest")
            memberUid.startsWith("convert.") -> listOf("output_path")
            memberUid.startsWith("csv.") || memberUid.startsWith("json.") -> listOf("path")
            memberUid == "fs.mkdir" || memberUid == "note.save" || memberUid == "note.update" -> emptyList()
            else -> listOf("path", "dest", "output_path")
        }
        val dirDestKeys = listOf("dest_dir", "directory") +
            if (memberUid == "fs.mkdir") listOf("path") else emptyList()
        val textWriter = memberUid.startsWith("txt.")
        for (key in fileDestKeys) {
            val p = args.str(key) ?: continue
            if (textWriter && !isTextTarget(p)) return ModelFacingText.notTextFile(p)
            if (!underSubfolder(p)) return ModelFacingText.outsideWriteSubfolder(p, sub)
        }
        if (memberUid == "txt.replace_many") {
            args.strList("paths")?.forEach { p ->
                if (!isTextTarget(p)) return ModelFacingText.notTextFile(p)
                if (!underSubfolder(p)) return ModelFacingText.outsideWriteSubfolder(p, sub)
            }
        }
        for (key in dirDestKeys) {
            val p = args.str(key) ?: continue
            if (!underSubfolder(p)) return ModelFacingText.outsideWriteSubfolder(p, sub)
        }
        return null
    }

    override fun endTurn(turnId: String) {
        confirmations.endTurn(turnId)
        activityStatus.clearHeldForTurn(turnId)
    }

    override fun endRun(runKey: String) {
        confirmations.endRun(runKey)
        browserDeps?.session?.finishDirectOrders(runKey)
    }

    override suspend fun awaitTakeoverResumed(runKey: String): Long =
        browserDeps?.session?.awaitTakeoverResumed(runKey) ?: 0L

    override fun hasDirectOrders(runKey: String): Boolean =
        browserDeps?.session?.hasDirectOrders(runKey) ?: false

    override fun drainDirectOrders(
        runKey: String,
    ): List<com.example.byokchat.browser.DirectBrowserOrder> =
        browserDeps?.session?.drainDirectOrders(runKey) ?: emptyList()

    override fun finishDirectOrders(
        runKey: String,
    ): List<com.example.byokchat.browser.DirectBrowserOrder> =
        browserDeps?.session?.finishDirectOrders(runKey) ?: emptyList()

    override suspend fun execute(call: AiToolCall, turnId: String, exposed: List<ParsedTool>?, conversationId: String?): ToolOutcome {
        val tracker = ApprovalWaitTracker(currentCoroutineContext()[ApprovalWaitTracker])
        val outcome = withContext(tracker) { executeInner(call, turnId, exposed, conversationId) }
        return outcome.copy(approvalWaitMs = tracker.totalMs)
    }

    private suspend fun executeInner(call: AiToolCall, turnId: String, exposed: List<ParsedTool>?, conversationId: String?): ToolOutcome {
        awaitTakeoverResumed(currentRunKey() ?: "main:$turnId")
        env.fs.clearMeta()
        val tool = if (exposed != null) {
            exposed.firstOrNull { it.name == call.name }?.uid?.let(byUid::get)
        } else {
            all.firstOrNull { it.defaultName == call.name }
        } ?: return ToolOutcome("", ModelFacingText.noSuchTool(call.name), true)
        if (!isAvailable(tool)) return ToolOutcome("", ModelFacingText.noSuchTool(call.name), true)
        if (mode(tool) == ToolMode.OFF) {
            return ToolOutcome(tool.uid, ModelFacingText.toolTurnedOff(call.name), true)
        }
        val jailFolder: String? = callerWorkspaceFolder()
        val jailScope: String? = jailFolder?.takeIf { it.isNotEmpty() }
        if (tool.needsWorkspace && jailFolder != null && jailScope == null) {
            return ToolOutcome(tool.uid, ModelFacingText.noWorkspaceFolder(), true)
        }
        val displayName = exposed?.firstOrNull { it.uid == tool.uid }?.name ?: tool.defaultName
        val args: JsonObject = try {
            if (call.argsJson.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(call.argsJson) as? JsonObject
                ?: return ToolOutcome(tool.uid, ModelFacingText.ARGS_NOT_OBJECT, true)
        } catch (e: Exception) {
            return ToolOutcome(tool.uid, ModelFacingText.invalidArgsJson(e.message), true)
        }

        if (tool.uid == SubAgentTools.STOP_TOOL_UID) {
            val paused = browserDeps?.session?.takeoverPausedSubAgent()
            val target = args.str("agent")?.takeIf { it.isNotBlank() }
            val callerScope = currentRunScope()
            val explicitNewTask = callerScope?.explicitUserTask == true &&
                paused != null && callerScope.taskStartedAtMs > paused.second
            if (paused != null && target == paused.first && !explicitNewTask) {
                return ToolOutcome(
                    tool.uid,
                    "The user has taken over the browser from '$target', so " +
                        "that sub-agent is paused and was not stopped. Wait for " +
                        "the user to hand back, or for a new user message.",
                    true,
                )
            }
        }

        val marker = args.str("marker")?.trim()?.takeIf { it.isNotEmpty() }
        if (marker != null && args.keys.all { it in setOf("action", "marker", "offset") }) {
            val scope = (conversationId ?: currentConversationId())?.let { cid ->
                LongContentScope(cid, currentCallerAgentId() ?: "main",
                    currentRunKey() ?: "main:$turnId")
            }
            return try {
                if (scope == null) throw ToolException(
                    "Marker \"$marker\" cannot be read here: this call has no " +
                        "conversation scope, so the app cannot tell whose held " +
                        "content it is. Re-read the source instead.",
                )
                ToolOutcome(tool.uid, LongContent.continuePageWithScope(
                    scope, marker, args.int("offset") ?: 0,
                ))
            } catch (e: ToolException) {
                val cause = e.message ?: "Unknown marker."
                ToolOutcome(
                    tool.uid,
                    if (tool.uid.startsWith("web.")) {
                        "ok=false effect=refused error=\"" +
                            cause.replace("\\", "\\\\").replace("\"", "'") + "\""
                    } else cause,
                    true,
                )
            }
        }

        tool.validateArgs?.invoke(args)?.let { cause ->
            return ToolOutcome(tool.uid, tool.errorResult?.invoke(cause) ?: cause, true)
        }

        aiWriteViolation(tool, args, jailScope)?.let { return ToolOutcome(tool.uid, it, true) }

        val statusId = activityStatus.begin(
            callId = call.id,
            conversationId = conversationId,
            agentId = currentCallerAgentId(),
            toolName = tool.defaultName,
            turnId = turnId,
        )
        try {
        if (modeFor(tool, args) == ToolMode.ASK) {
            val detail = try {
                withContext(Dispatchers.IO + WorkspaceFs.cancelJob.asContextElement(currentCoroutineContext()[Job]) + WorkspaceFs.agentWorkspaceRoot.asContextElement(jailScope)) { tool.preview(env, args) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelFacingText.previewFailed(e.message) + "\n" + args.toString().take(500)
            }
            val callerId = currentCallerAgentId()
            val agentName = callerId?.let { id ->
                teamProvider().firstOrNull { it.id == id }?.name ?: id
            } ?: "Main"
            val scopeId = currentRunKey() ?: "main:$turnId"
            activityStatus.setPhase(statusId, ActiveToolPhase.WAITING_APPROVAL)
            val approval = confirmations.ask(
                ConfirmRequest(displayName, tool.uid, tool.riskFor(args), detail, turnId, agentName = agentName, scopeId = scopeId),
            )
            activityStatus.setPhase(statusId, ActiveToolPhase.RUNNING)
            approval.resultText()?.let { deniedText ->
                return ToolOutcome(
                    tool.uid,
                    safetyCap(tool, args, displayName, conversationId, turnId, deniedText),
                    false,
                    classification = approval.classification,
                )
            }
        }
        awaitTakeoverResumed(currentRunKey() ?: "main:$turnId")

        return try {
            val imageScope = ToolImageScope()
            val runContext =
                Dispatchers.IO + WorkspaceFs.cancelJob.asContextElement(currentCoroutineContext()[Job]) +
                    WorkspaceFs.agentWorkspaceRoot.asContextElement(jailScope) +
                    ToolProgressScope(call.id) + imageScope +
                    if (conversationId != null) ConversationScope(conversationId, turnId) else EmptyCoroutineContext
            val resultText = safetyCap(tool, args, displayName, conversationId, turnId,
                withContext(runContext) { tool.run(env, args) })
            val approvalClass = ApprovalText.classificationOf(resultText)
            val isError = approvalClass == null &&
                tool.uid.startsWith("web.") && resultText.startsWith("ok=false")
            val outcome = ToolOutcome(
                tool.uid,
                resultText,
                isError,
                classification = approvalClass
                    ?: if (isError) ToolResultClassification.ERROR
                    else ToolResultClassification.SUCCESS,
                imagePaths = imageScope.imagePaths,
            )
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: ToolException) {
            ToolOutcome(tool.uid, safetyCap(tool, args, displayName, conversationId, turnId,
                e.message ?: "Unknown error."), true)
        } catch (e: Exception) {
            ToolOutcome(tool.uid, safetyCap(tool, args, displayName, conversationId, turnId,
                ModelFacingText.toolError(e.message ?: e.javaClass.simpleName)), true)
        } finally {
            env.progress.clear(call.id)
        }
        } finally {
            activityStatus.finish(statusId)
        }
    }

    private suspend fun safetyCap(
        tool: Tool,
        args: JsonObject,
        displayName: String,
        conversationId: String?,
        turnId: String,
        text: String,
    ): String {
        if (text.length <= LongContentPolicy.RESULT_SAFETY_CHARS) return text
        val end = LongContent.sliceEnd(text, 0, LongContentPolicy.PAGE_CHARS)
        val scope = (conversationId ?: currentConversationId())?.let { cid ->
            LongContentScope(cid, currentCallerAgentId() ?: "main",
                currentRunKey() ?: "main:$turnId")
        }
        if (scope == null) {
            return text.substring(0, end) +
                "\n[Partial result: characters 1–$end of ${text.length} shown; " +
                "${text.length - end} not shown. The app could not hold the rest " +
                "because this call has no conversation scope. Re-run with a " +
                "narrower request to see the rest.]"
        }
        val action = args.str("action")?.trim()?.lowercase()
        val continuation = ContinuationCall(
            displayName,
            if (action.isNullOrEmpty()) "" else "\"action\":\"$action\",",
        )
        val entry = LongContent.store.put(
            scope, "result of $displayName", text, continuation = continuation,
        )
        return text.substring(0, end) +
            "\n[Partial result: characters 1–$end of ${text.length} shown; " +
            "${text.length - end} not shown yet. The app holds the full result. " +
            "To read on from character ${end + 1}, " +
            continuation.render(entry.marker, end) + ".]"
    }
}
