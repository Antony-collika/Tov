package com.example.byokchat.chat

import com.example.byokchat.tools.UntrustedContent
import com.example.byokchat.tools.WebTools
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

class SubAgentStore(private val file: File) {
    companion object {
        const val FILE_NAME = "agents.json"

        @Volatile
        var snapshot: SubAgentTeam = emptyTeam()
            private set
    }

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    private val _lastLoadError = MutableStateFlow<String?>(null)
    val lastLoadError: StateFlow<String?> = _lastLoadError.asStateFlow()

    private val _team = MutableStateFlow(loadFromDisk())
    val team: StateFlow<SubAgentTeam> = _team.asStateFlow()

    private fun loadFromDisk(): SubAgentTeam {
        if (!file.exists()) {
            val seeded = SubAgentTeam(version = 6, agents = listOf(defaultWebAgent()))
            runCatching { writeFile(seeded) }
            snapshot = seeded
            return seeded
        }
        return try {
            val parsed = json.decodeFromString<SubAgentTeam>(file.readText()).sanitized()
            snapshot = parsed
            parsed
        } catch (e: Exception) {
            _lastLoadError.value =
                "Could not read agents.json (${e.message ?: e.javaClass.simpleName}); " +
                    "using an empty team. The file was left untouched."
            val empty = emptyTeam()
            snapshot = empty
            empty
        }
    }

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

    fun save(team: SubAgentTeam): Result<Unit> = runCatching {
        val clean = team.sanitized()
        writeFile(clean)
        _team.value = clean
        snapshot = clean
    }

    fun updateAgent(agent: SubAgentConfig): Result<Unit> {
        val errors = agent.validate()
        if (errors.isNotEmpty()) return Result.failure(IllegalArgumentException(errors.joinToString(" ")))
        val current = _team.value
        if (current.byId(agent.id) == null) {
            return Result.failure(IllegalArgumentException("Unknown agent '${agent.id}'."))
        }
        return save(current.copy(agents = current.agents.map { if (it.id == agent.id) agent else it }))
    }

    fun addAgent(agent: SubAgentConfig): Result<Unit> {
        val errors = agent.validate()
        if (errors.isNotEmpty()) return Result.failure(IllegalArgumentException(errors.joinToString(" ")))
        val current = _team.value
        if (current.byId(agent.id) != null) {
            return Result.failure(IllegalArgumentException("An agent with id '${agent.id}' already exists."))
        }
        return save(current.copy(agents = current.agents + agent))
    }

    fun removeAgent(id: String): Result<Unit> {
        val current = _team.value
        if (current.byId(id) == null) {
            return Result.failure(IllegalArgumentException("Unknown agent '$id'."))
        }
        return save(current.copy(agents = current.agents.filterNot { it.id == id }))
    }
}
