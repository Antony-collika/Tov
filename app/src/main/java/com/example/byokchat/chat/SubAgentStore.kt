package com.example.byokchat.chat

import com.example.byokchat.tools.SubAgentTools
import com.example.byokchat.tools.UntrustedContent
import com.example.byokchat.tools.WebTools
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The sub-agent team, loaded from a user-editable config file (Phase 3).
 *
 * File choice — recorded, because it was a real decision: agents.json lives
 * in the app's private files dir (next to request-log), NOT next to
 * tools.md in the playground. tools.md has no fixed home — the Tools card
 * lets the user point it at any file anywhere (or type the text in) — so
 * there is no stable "alongside tools.md" to use, and the team must load
 * at startup, before (and even without) any playground folder being
 * chosen. Like ToolPrefs and the request layout, the team is app-level
 * config; the file is still the source of truth and the Agent settings
 * screen edits the file (it never keeps a separate copy). If the user
 * later wants a copy in Storage, that is an export on top of this file,
 * not a second source of truth.
 *
 * Behaviour:
 * - First launch (no file): an empty team is written out — no agent is
 *   shipped; the user adds agents herself in the Agent settings screen.
 * - Corrupt file: the team falls back to empty, the error is recorded
 *   in [lastLoadError], and the file is left untouched so nothing is lost.
 * - A stored agent with id "research" (the removed Phase 3 seed) is
 *   dropped on load, and the file is rewritten only when something was
 *   dropped — no other stored agent is ever touched.
 * - A stored team without the web agent gains the default web agent
 *   (id "web-agent") once, on version 3; deleting it later never
 *   re-seeds it, and an existing agent with that id is never touched.
 * - Every load/save updates [snapshot], so code without access to the
 *   store (history export/import, chat headers) can still resolve an
 *   agent id to its display name.
 */
class SubAgentStore(private val file: File) {
    companion object {
        const val FILE_NAME = "agents.json"

        /** Last loaded team, for call sites without the store. Updated on every load/save. */
        @Volatile
        var snapshot: SubAgentTeam = emptyTeam()
            private set
    }

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    /** Last load problem (null when the file loaded fine). */
    private val _lastLoadError = MutableStateFlow<String?>(null)
    val lastLoadError: StateFlow<String?> = _lastLoadError.asStateFlow()

    private val _team = MutableStateFlow(loadFromDisk())
    val team: StateFlow<SubAgentTeam> = _team.asStateFlow()

    private fun loadFromDisk(): SubAgentTeam {
        if (!file.exists()) {
            val empty = emptyTeam()
            runCatching { writeFile(empty) }
            snapshot = empty
            return empty
        }
        return try {
            val parsed = json.decodeFromString<SubAgentTeam>(file.readText()).sanitized()
            val migrated = migratePageAsDataRule(migrateGroupedTools(
                migrateRemoveWebDone(
                    migrateSeedWebAgent(migrateAddSendMessage(migrateDropResearch(parsed))),
                ),
            ))
            if (migrated != parsed) runCatching { writeFile(migrated) }
            snapshot = migrated
            migrated
        } catch (e: Exception) {
            _lastLoadError.value =
                "Could not read agents.json (${e.message ?: e.javaClass.simpleName}); " +
                    "using an empty team. The file was left untouched."
            val empty = emptyTeam()
            snapshot = empty
            empty
        }
    }

    /**
     * Drop the removed Research seed (id "research") from a stored team.
     * The user asked for it to be gone completely and will create a new
     * agent herself — so the drop is unconditional for that id, even if
     * she customized it. Every other stored agent is left untouched, and
     * the file is rewritten only when something was actually dropped.
     */
    private fun migrateDropResearch(team: SubAgentTeam): SubAgentTeam {
        if (team.byId("research") == null) return team
        return team.copy(agents = team.agents.filterNot { it.id == "research" })
    }

    /**
     * One-time migration (06/12/2026, đợt wake/tools — bình thường hóa
     * send_message): every stored sub keeps send_message. Before this
     * batch the runner added it to every sub run, so no stored toolUids
     * list ever contained it; without the migration every existing sub
     * would silently lose its only way to greet the user and message
     * Main. At the same time stop_subagent is dropped from stored subs
     * (it stays Main-only). Runs once: the team version moves 1 -> 2,
     * so a later explicit removal by the user is never re-added. The
     * file is rewritten only when something actually changed, like the
     * research migration above.
     */
    private fun migrateAddSendMessage(team: SubAgentTeam): SubAgentTeam {
        if (team.version >= 2) return team
        return team.copy(
            version = 2,
            agents = team.agents.map { agent ->
                agent.copy(
                    toolUids = (agent.toolUids + SubAgentRunner.SEND_TOOL_UID)
                        .distinct() - SubAgentTools.STOP_TOOL_UID,
                )
            },
        )
    }

    /**
     * Seed the default web agent (11/12/2026, web-session MVP, brief
     * §8): id "web-agent", browses with the web.* tools and reports to
     * Main. Runs once: the team version moves to 3, so deleting the
     * agent later never re-seeds it, and an existing agent with that id
     * is never touched. The seed carries sub.send so it can report to
     * Main, like every other sub got from migrateAddSendMessage.
     */
    private fun migrateSeedWebAgent(team: SubAgentTeam): SubAgentTeam {
        if (team.version >= 3) return team
        val seeded = if (team.byId(WebTools.WEB_AGENT_ID) == null) {
            team.copy(agents = team.agents + defaultWebAgent())
        } else team
        return seeded.copy(version = 3)
    }

    /**
     * Remove web.done (Duy, 21/12/2026): the browser task closes
     * on normal run end and the final report streams as ordinary
     * text, so stored agents drop the tool and the seeded
     * instruction to call it. Runs once: version moves to 4.
     */
    private fun migrateRemoveWebDone(team: SubAgentTeam): SubAgentTeam {
        if (team.version >= 4) return team
        return team.copy(
            version = 4,
            agents = team.agents.map { agent ->
                agent.copy(
                    toolUids = agent.toolUids - "web.done",
                    systemPrompt = agent.systemPrompt.replace(
                        "Use web.done to finish and report the result.",
                        "When you are finished, stop calling tools and " +
                            "report the result in your final message.",
                    ),
                )
            },
        )
    }

    /**
     * Grouped tool sets (Duy, 21/12/2026): stored agents that named
     * a member tool now name its set. sanitized() already maps the
     * uids on every load; this step only moves the version to 5 so
     * the file is rewritten once with the grouped uids.
     */
    private fun migrateGroupedTools(team: SubAgentTeam): SubAgentTeam {
        if (team.version >= 5) return team
        return team.copy(version = 5)
    }

    /**
     * Page-as-data rule (privacy & security chunk 2): the seeded Web
     * agent gains the untrusted-content rule once, version 5 -> 6.
     * Only that agent, only when the rule is not already there; the
     * rest of its instruction is untouched.
     */
    private fun migratePageAsDataRule(team: SubAgentTeam): SubAgentTeam {
        if (team.version >= 6) return team
        return team.copy(
            version = 6,
            agents = team.agents.map { agent ->
                if (agent.id == WebTools.WEB_AGENT_ID &&
                    UntrustedContent.PAGE_AS_DATA_RULE !in agent.systemPrompt
                ) {
                    agent.copy(
                        systemPrompt = agent.systemPrompt.trimEnd() + " " +
                            UntrustedContent.PAGE_AS_DATA_RULE,
                    )
                } else agent
            },
        )
    }

    /** The default web agent: editable/dismissible like any agent. */
    private fun defaultWebAgent(): SubAgentConfig = SubAgentConfig(
        id = WebTools.WEB_AGENT_ID,
        name = "Web",
        role = "Web browsing",
        description = "Browses the web and reports back what it finds.",
        systemPrompt = "Browse the web with the web.* tools. Work in a loop: read the page, do one action, read the page again. " +
            "When you are finished, stop calling tools and report the result in your final message. If you are blocked — a login, a CAPTCHA, a site that will not load — " +
            "stop and report what happened to Main, with the page you were on. Never ask the user anything directly; " +
            "Main is the only one who talks to the user. Report results plainly, with the key facts and the page they came from. " +
            UntrustedContent.PAGE_AS_DATA_RULE,
        toolUids = WebTools.WEB_TOOL_UIDS + SubAgentRunner.SEND_TOOL_UID,
        workspaceFolder = "",
        enabled = true,
    )

    private fun writeFile(team: SubAgentTeam) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(SubAgentTeam.serializer(), team))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    /** Save a whole team (sanitized first). Returns failure with the reason instead of throwing. */
    fun save(team: SubAgentTeam): Result<Unit> = runCatching {
        val clean = team.sanitized()
        writeFile(clean)
        _team.value = clean
        snapshot = clean
    }

    /** Replace one agent (matched by id). Fails when the id is unknown or the agent is invalid. */
    fun updateAgent(agent: SubAgentConfig): Result<Unit> {
        val errors = agent.validate()
        if (errors.isNotEmpty()) return Result.failure(IllegalArgumentException(errors.joinToString(" ")))
        val current = _team.value
        if (current.byId(agent.id) == null) {
            return Result.failure(IllegalArgumentException("Unknown agent '${agent.id}'."))
        }
        return save(current.copy(agents = current.agents.map { if (it.id == agent.id) agent else it }))
    }

    /** Add a new agent. Fails when the id is already taken or the agent is invalid. */
    fun addAgent(agent: SubAgentConfig): Result<Unit> {
        val errors = agent.validate()
        if (errors.isNotEmpty()) return Result.failure(IllegalArgumentException(errors.joinToString(" ")))
        val current = _team.value
        if (current.byId(agent.id) != null) {
            return Result.failure(IllegalArgumentException("An agent with id '${agent.id}' already exists."))
        }
        return save(current.copy(agents = current.agents + agent))
    }

    /** Remove an agent by id. Fails when the id is unknown. */
    fun removeAgent(id: String): Result<Unit> {
        val current = _team.value
        if (current.byId(id) == null) {
            return Result.failure(IllegalArgumentException("Unknown agent '$id'."))
        }
        return save(current.copy(agents = current.agents.filterNot { it.id == id }))
    }
}
