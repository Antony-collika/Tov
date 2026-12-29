package com.example.byokchat.tools

import com.example.byokchat.chat.ActiveSubRun
import com.example.byokchat.chat.SubAgentConfig
import com.example.byokchat.chat.SubAgentRunner
import com.example.byokchat.chat.SubAgentStore
import com.example.byokchat.chat.SubStopSource
import com.example.byokchat.chat.agentIdSlug
import com.example.byokchat.chat.buildSubRunStartedReceipt
import com.example.byokchat.chat.decodeSubRunToolCalls
import com.example.byokchat.data.SubRunEntity
import kotlinx.serialization.json.JsonObject

data class RecruitableTool(val uid: String, val name: String, val needsWorkspace: Boolean = false)

object SubAgentTools {
    const val RECRUIT_TOOL_UID = "sub.recruit"
    const val DELEGATE_TOOL_UID = "sub.delegate"
    const val STOP_TOOL_UID = "sub.stop"
    const val RECALL_TOOL_UID = "sub.recall"
    const val WAKE_TOOL_UID = "sub.wake"

    fun build(
        subRunner: () -> SubAgentRunner?,
        teamProvider: () -> List<SubAgentConfig> = { emptyList() },
        agentStore: () -> SubAgentStore? = { null },
        grantableTools: () -> List<Tool> = { emptyList() },
        requestMainWakeText: () -> ((String, String) -> Unit)? = { null },
    ): List<Tool> = listOf(
        Tool(
            uid = DELEGATE_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.READ,
            defaultName = "delegate_to_subagent",
            defaultDescription = "Delegate a task to a sub-agent (a specialist team member). The sub-agent runs in the background — you do not wait for it. This tool returns a short receipt (agent, task title, turn number) right away; the sub-agent's result arrives later as its own message in the chat, and the full result is stored for get_completed_subagent_run. Give a one-line title for the task plus a clear brief with exactly what to find and what to include. The sub-agent greets the user itself when it starts. An agent runs one task at a time — delegating to a busy agent is refused. Do not delegate tasks the agent's tools cannot do. File paths in the brief are relative to the agent's own workspace — write them without any folder name in front (e.g. 'notes.md', not 'research/notes.md').",
            schema = delegateSchema(teamProvider()),
            schemaProvider = { delegateSchema(teamProvider()) },
        ) { env, args ->
            val runner = subRunner() ?: throw ToolException("Sub-agents are not available right now.")
            val team = teamProvider()
            val agentId = args.reqStr("agent")
            val agent = team.firstOrNull { it.id == agentId }
                ?: throw ToolException(
                    "Unknown sub-agent '$agentId'. Available: " +
                        team.filter { it.enabled }.joinToString(", ") { it.id }.ifBlank { "(none — enable an agent in the agent settings)" } +
                        ".",
                )
            if (!agent.enabled) {
                throw ToolException("Sub-agent '${agent.name}' is turned off. Turn it on in the agent settings to call it.")
            }
            val title = args.reqStr("title")
            val brief = args.reqStr("brief")
            val conversationId = currentConversationId() ?: throw ToolException("No conversation is open.")
            val turnId = currentTurnId() ?: throw ToolException("No turn is running.")
            val turnNo = env.db.messages().getTurn(conversationId, turnId).firstOrNull()?.turnNo
                ?: ((env.db.messages().maxTurnNo(conversationId) ?: 0) + 1)
            val callerId = currentCallerAgentId()
            val callerName = callerId?.let { id -> team.firstOrNull { it.id == id }?.name ?: id } ?: "Main"
            val callerScope = currentRunScope()
            runner.startRun(
                agent, title, brief, conversationId, turnId, callerId ?: "main",
                callerName,
                explicitUserTask = callerId == null &&
                    callerScope?.explicitUserTask == true,
                taskStartedAtMs = callerScope?.taskStartedAtMs ?: 0L,
            )
                ?: throw ToolException("Sub-agent '${agent.name}' is already running a task. Wait for it to finish, or stop it first with stop_subagent.")
            buildSubRunStartedReceipt(agent.name, agent.id, title, turnNo)
        },
        Tool(
            uid = STOP_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.READ,
            defaultName = "stop_subagent",
            defaultDescription = "Stop a running sub-agent. The sub-agent stops immediately; this tool returns the report of the work it completed so far (its partial results).",
            schema = stopSchema(teamProvider()),
            schemaProvider = { stopSchema(teamProvider()) },
        ) { _, args ->
            LongContent.markerPage(args)?.let { return@Tool it }
            val agentId = args.str("agent")?.takeIf { it.isNotBlank() }
                ?: throw ToolException("Missing parameter 'agent' (or give a marker from a partial report).")
            val runner = subRunner() ?: throw ToolException("Sub-agents are not available right now.")
            val agentName = teamProvider().firstOrNull { it.id == agentId }?.name ?: agentId
            val conversationId = currentConversationId() ?: throw ToolException("No conversation is open.")
            val result = runner.stopAgent(conversationId, agentId, SubStopSource.MAIN)
                ?: throw ToolException("Sub-agent '$agentName' is not running right now.")
            LongContent.page(
                label = "partial report from '$agentName'",
                text = result.detailed,
                continuation = ContinuationCall("stop_subagent"),
                noScopeNote = "The full report is stored; read it with get_completed_subagent_run.",
            )
        },
        Tool(
            uid = RECALL_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.READ,
            defaultName = "get_completed_subagent_run",
            defaultDescription = "Read back the full stored result of a finished sub-agent run, by agent and turn number. Use it when you need the details of work you delegated earlier — the delegate tool only returns a short receipt. Only use it for a run that has already finished: if the run is still working, this tool tells you to finish your turn and wait to be woken with the result instead of polling it.",
            schema = recallSchema(teamProvider()),
            schemaProvider = { recallSchema(teamProvider()) },
        ) { env, args ->
            LongContent.markerPage(args)?.let { return@Tool it }
            val agentId = args.str("agent")?.takeIf { it.isNotBlank() }
                ?: throw ToolException("Missing parameter 'agent' (or give a marker from a partial result).")
            val turn = args.int("turn")
                ?: throw ToolException("Missing parameter 'turn' (or give a marker from a partial result).")
            val conversationId = currentConversationId() ?: throw ToolException("No conversation is open.")
            val callerTurnNo = currentTurnId()?.let { turnId ->
                env.db.messages().getTurn(conversationId, turnId).firstOrNull()?.turnNo
            }
            val recalled = recallSubRun(
                lookup = { cid, agent, turnNo -> env.db.subRuns().get(cid, agent, turnNo) },
                conversationId = conversationId,
                agentId = agentId,
                turnNo = turn,
                activeRun = subRunner()?.activeRun(conversationId, agentId),
                callerTurnNo = callerTurnNo,
            )
            LongContent.page(
                label = "stored sub-agent run result",
                text = recalled,
                continuation = ContinuationCall("get_completed_subagent_run"),
                noScopeNote = "Call get_completed_subagent_run again; the stored result does not change.",
            )
        },
        Tool(
            uid = RECRUIT_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.WRITE,
            defaultName = "recruit_teammate",
            defaultDescription = "Create a new sub-agent in the team. Takes the agent's name, role, description, system prompt, tools and an optional workspace folder; returns the new agent's id and name. The new agent can be edited in the agent settings.",
            schema = recruitSchema(),
        ) { _, args ->
            val store = agentStore() ?: throw ToolException("The agent store is not available.")
            val config = buildRecruitConfig(
                name = args.reqStr("name"),
                role = args.reqStr("role"),
                description = args.reqStr("description"),
                systemPrompt = args.reqStr("system_prompt"),
                workspaceFolder = args.str("workspace_folder") ?: "",
                tools = args.strList("tools") ?: throw ToolException("Missing parameter 'tools'."),
                availableTools = grantableTools()
                    .filter { it.uid !in ToolOfferGate.excludedFor(ToolAudience.SUB) }
                    .map { RecruitableTool(it.uid, it.defaultName, it.needsWorkspace) },
                existingIds = store.team.value.agents.map { it.id }.toSet(),
            )
            store.addAgent(config).onFailure { throw ToolException(it.message ?: "Could not save the new agent.") }
            "Created sub-agent '${config.name}' (id: ${config.id}) with tools: ${config.toolUids.joinToString(", ")}. It can be edited in the agent settings."
        },
        Tool(
            uid = WAKE_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.READ,
            defaultName = "wake_agent",
            defaultDescription = "Wake another agent with a message: \"main\" wakes Main, a sub-agent id wakes that sub-agent. The woken agent starts a new turn with your message.",
            schema = wakeSchema(teamProvider()),
            schemaProvider = { wakeSchema(teamProvider()) },
        ) { env, args ->
            val runner = subRunner() ?: throw ToolException("Sub-agents are not available right now.")
            val team = teamProvider()
            val callerId = currentCallerAgentId()
                ?: throw ToolException("wake_agent is for sub-agents — Main talks to agents with delegate_to_subagent and get_completed_subagent_run.")
            val callerName = team.firstOrNull { it.id == callerId }?.name ?: callerId
            val targetId = args.reqStr("agent")
            val message = args.reqStr("message")
            val conversationId = currentConversationId() ?: throw ToolException("No conversation is open.")
            if (targetId == "main") {
                val wakeMain = requestMainWakeText()
                    ?: throw ToolException("Main cannot be woken right now.")
                runner.noteManualWakeToMain(conversationId, callerId)
                wakeMain(conversationId, wakeTextForMain(callerName, message))
                "Woke Main up."
            } else {
                val agent = team.firstOrNull { it.id == targetId }
                    ?: throw ToolException(
                        "Unknown sub-agent '$targetId'. Available: " +
                            team.filter { it.enabled }.joinToString(", ") { it.id }.ifBlank { "(none — enable an agent in the agent settings)" } +
                            ".",
                    )
                if (!agent.enabled) {
                    throw ToolException("Sub-agent '${agent.name}' is turned off. Turn it on in the agent settings to call it.")
                }
                val turnId = currentTurnId() ?: throw ToolException("No turn is running.")
                val title = wakeRunTitle(env.db.subRuns().latestTitle(conversationId, targetId), callerName)
                val brief = wakeBriefForSub(callerName, message)
                runner.startRun(agent, title, brief, conversationId, turnId, callerId, callerName)
                    ?: throw ToolException("Sub-agent '${agent.name}' is already running a task. Wait for it to finish, or stop it first with stop_subagent.")
                "Woke ${agent.name} up."
            }
        },
        Tool(
            uid = SubAgentRunner.SEND_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.READ,
            defaultName = SubAgentRunner.SEND_TOOL_NAME,
            defaultDescription = "Send a message to the user or to Main.",
            schema = sendSchema(),
        ) { _, _ ->
            throw ToolException(
                "send_message is delivered by the sub-agent runner inside a sub run, " +
                    "not through the tool registry.",
            )
        },
    )

    fun wakeTextForMain(wakerName: String, message: String): String =
        "$wakerName woke you up:\n$message"

    fun wakeBriefForSub(wakerName: String, message: String): String =
        "Message from $wakerName:\n$message"

    fun wakeRunTitle(latestTitle: String?, wakerName: String): String =
        latestTitle?.takeIf { it.isNotBlank() } ?: "Tin từ $wakerName"

    fun wakeSchema(agents: List<SubAgentConfig>): JsonObject {
        val enabled = agents.filter { it.enabled }
        val agentDesc = if (enabled.isEmpty()) {
            "Who to wake: \"main\" (Main) or a sub-agent id. No sub-agents are enabled right now."
        } else {
            "Who to wake: \"main\" (Main) or a sub-agent id. Available sub-agents: " + enabled.joinToString("; ") { "${it.id} — ${it.description}" }
        }
        return schema {
            str("agent", agentDesc, required = true, enum = listOf("main") + enabled.map { it.id })
            str("message", "What to tell them: the result to hand over, or what you need.", required = true)
        }
    }

    fun sendSchema(): JsonObject = schema {
        str(
            "receiver",
            "Who receives the message: \"user\" (shown in the chat) or \"main\" (included in your final report to Main).",
            required = true, enum = listOf("user", "main"),
        )
        str("text", "The message to send.", required = true)
    }

    suspend fun recallSubRun(
        lookup: SubRunLookup,
        conversationId: String,
        agentId: String,
        turnNo: Int,
        activeRun: ActiveSubRun? = null,
        callerTurnNo: Int? = null,
    ): String {
        val record = lookup(conversationId, agentId, turnNo)
        if (record != null) return formatSubRunRecord(record)
        if (activeRun != null && activeRun.turnNo == turnNo &&
            (callerTurnNo == null || callerTurnNo == turnNo)
        ) {
            return buildRecallRunningRefusal(activeRun)
        }
        throw ToolException("No stored result for sub-agent '$agentId' turn $turnNo in this conversation.")
    }

    fun buildRecallRunningRefusal(activeRun: ActiveSubRun): String {
        val title = activeRun.title.takeIf { it.isNotBlank() }?.let { " — \"$it\"" }.orEmpty()
        return "${activeRun.name} is still working on turn ${activeRun.turnNo}$title. " +
            "Finish your turn now — you will be woken with the result when ${activeRun.name} finishes. " +
            "Do not call this tool while the sub-agent is working. " +
            "Do not start ${activeRun.name}'s work yourself."
    }

    fun formatSubRunRecord(record: SubRunEntity): String = buildString {
        appendLine("Sub-agent ${record.agentName}, turn ${record.turnNo}: \"${record.title}\"")
        val calls = decodeSubRunToolCalls(record.toolCallsJson)
        if (calls.isNotEmpty()) {
            appendLine("Tools called:")
            calls.forEach { appendLine("- ${it.name}: ${it.args.ifBlank { "(no arguments)" }}") }
        }
        val stepsWithResults = calls.filter { it.result.isNotBlank() }
        if (record.status != "done" && stepsWithResults.isNotEmpty()) {
            appendLine("Steps completed before the run ended:")
            stepsWithResults.forEach { appendLine("- ${it.name}: ${it.result}") }
        }
        if (record.reasoning.isNotBlank()) {
            appendLine("Reasoning:")
            appendLine(record.reasoning)
        }
        appendLine("Full report:")
        append(record.fullReport)
    }.trim()

    fun recallSchema(agents: List<SubAgentConfig>): JsonObject {
        val enabled = agents.filter { it.enabled }
        val agentDesc = (if (enabled.isEmpty()) {
            "Which sub-agent ran the task. No sub-agents are enabled right now."
        } else {
            "Which sub-agent ran the task. Available: " + enabled.joinToString("; ") { "${it.id} — ${it.description}" }
        }) + " Required unless 'marker' is given."
        return schema {
            str("agent", agentDesc, enum = enabled.map { it.id }.takeIf { it.isNotEmpty() })
            int("turn", "The turn number from the delegate receipt, e.g. 3. Required unless 'marker' is given.")
            str("marker", "Marker from a partial result, to read the held remainder.")
            int("offset", "With marker, the character offset the partial result named.")
        }
    }

    fun stopSchema(agents: List<SubAgentConfig>): JsonObject {
        val enabled = agents.filter { it.enabled }
        val agentDesc = (if (enabled.isEmpty()) {
            "Which running sub-agent to stop. No sub-agents are enabled right now."
        } else {
            "Which running sub-agent to stop. Available: " + enabled.joinToString("; ") { "${it.id} — ${it.description}" }
        }) + " Required unless 'marker' is given."
        return schema {
            str("agent", agentDesc, enum = enabled.map { it.id }.takeIf { it.isNotEmpty() })
            str("marker", "Marker from a partial report, to read the held remainder without stopping anything.")
            int("offset", "With marker, the character offset the partial result named.")
        }
    }

    fun delegateSchema(agents: List<SubAgentConfig>): JsonObject {
        val enabled = agents.filter { it.enabled }
        val agentDesc = if (enabled.isEmpty()) {
            "Which sub-agent to call. No sub-agents are enabled right now — enable one in the agent settings."
        } else {
            "Which sub-agent to call. Available: " + enabled.joinToString("; ") { "${it.id} — ${it.description}" }
        }
        return schema {
            str("agent", agentDesc, required = true, enum = enabled.map { it.id }.takeIf { it.isNotEmpty() })
            str("title", "One-line title for the task, e.g. \"Find cheerful morning music\". The title stays in your context as the receipt; the detailed instructions go in 'brief'.", required = true)
            str("brief", "The task: exactly what the sub-agent should do and what to include in its report.", required = true)
        }
    }

    fun recruitSchema(): JsonObject = schema {
        str("name", "The new agent's display name, e.g. \"Music\".", required = true)
        str("role", "Short role label, shown on the Members screen, e.g. \"Music agent\".", required = true)
        str("description", "Short description — Main reads this when picking an agent, so say what it does and when to call it.", required = true)
        str("system_prompt", "The system prompt the new agent reads — its job, its rules and how it reports back.", required = true)
        str("workspace_folder", "Optional: the agent's workspace folder inside the AI playground, e.g. \"Music\". Leave it out when the agent needs no folder.", required = false)
        strArray("tools", "Tools the new agent may use: tool names (e.g. \"web_search\") or uids (e.g. \"web.search\"). At least one.", required = true)
    }

    fun buildRecruitConfig(
        name: String,
        role: String,
        description: String,
        systemPrompt: String,
        workspaceFolder: String = "",
        tools: List<String>,
        availableTools: List<RecruitableTool>,
        existingIds: Set<String>,
    ): SubAgentConfig {
        if (name.isBlank()) throw ToolException("recruit_teammate: 'name' is empty.")
        if (role.isBlank()) throw ToolException("recruit_teammate: 'role' is empty.")
        if (description.isBlank()) throw ToolException("recruit_teammate: 'description' is empty.")
        if (systemPrompt.isBlank()) throw ToolException("recruit_teammate: 'system_prompt' is empty.")
        if (tools.isEmpty()) throw ToolException("recruit_teammate: 'tools' is empty — pick at least one tool for the new agent.")
        val grantable = availableTools.filter { workspaceFolder.isNotBlank() || !it.needsWorkspace }
        val resolved = tools.map { entry ->
            grantable.firstOrNull { it.uid == entry || it.name == entry }?.uid
                ?: throw ToolException(
                    "recruit_teammate: unknown tool '$entry'. Available: " +
                        grantable.joinToString(", ") { it.name }.ifBlank { "(none)" } + ".",
                )
        }
        val id = agentIdSlug(name)
        if (id in existingIds) throw ToolException("recruit_teammate: an agent with id '$id' already exists.")
        val config = SubAgentConfig(
            id = id,
            name = name.trim(),
            role = role.trim(),
            description = description.trim(),
            systemPrompt = systemPrompt.trim(),
            toolUids = resolved.distinct(),
            workspaceFolder = workspaceFolder.trim(),
        )
        val errors = config.validate()
        if (errors.isNotEmpty()) throw ToolException("recruit_teammate: ${errors.joinToString(" ")}")
        return config
    }
}

typealias SubRunLookup = suspend (conversationId: String, agentId: String, turnNo: Int) -> SubRunEntity?
