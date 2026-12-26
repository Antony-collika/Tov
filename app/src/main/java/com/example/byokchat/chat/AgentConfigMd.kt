package com.example.byokchat.chat

data class ParsedAgentConfig(
    val name: String? = null,
    val role: String? = null,
    val description: String? = null,
    val systemPrompt: String? = null,
    val workspaceFolder: String? = null,
    val toolUids: List<String>? = null,
    val modelProviderId: String? = null,
    val model: String? = null,
    val roundCap: Int? = null,
    val tokenBudget: Int? = null,
    val historyVisibility: HistoryVisibility? = null,
    val enabled: Boolean? = null,
) {
    fun differsFrom(config: SubAgentConfig): Boolean {
        if (name != null && name != config.name) return true
        if (role != null && role != config.role) return true
        if (description != null && description != config.description) return true
        if (systemPrompt != null && systemPrompt != config.systemPrompt) return true
        if (workspaceFolder != null && workspaceFolder != config.workspaceFolder) return true
        if (toolUids != null && toolUids.toSet() != config.toolUids.toSet()) return true
        if (modelProviderId != null && model != null) {
            if (modelProviderId != config.modelProviderId || model != config.model) return true
        }
        if (roundCap != null && roundCap != config.roundCap) return true
        if (tokenBudget != null && tokenBudget != config.tokenBudget) return true
        if (historyVisibility != null && historyVisibility != config.historyVisibility) return true
        if (enabled != null && enabled != config.enabled) return true
        return false
    }

    fun isEmpty(): Boolean =
        name == null && role == null && description == null && systemPrompt == null &&
            workspaceFolder == null && toolUids.isNullOrEmpty() &&
            !(modelProviderId != null && model != null) &&
            roundCap == null && tokenBudget == null &&
            historyVisibility == null && enabled == null

    fun mergeInto(config: SubAgentConfig): SubAgentConfig = config.copy(
        name = name ?: config.name,
        role = role ?: config.role,
        description = description ?: config.description,
        systemPrompt = systemPrompt ?: config.systemPrompt,
        workspaceFolder = workspaceFolder ?: config.workspaceFolder,
        toolUids = toolUids ?: config.toolUids,
        modelProviderId = if (modelProviderId != null && model != null) modelProviderId else config.modelProviderId,
        model = if (modelProviderId != null && model != null) model else config.model,
        roundCap = roundCap ?: config.roundCap,
        tokenBudget = tokenBudget ?: config.tokenBudget,
        historyVisibility = historyVisibility ?: config.historyVisibility,
        enabled = enabled ?: config.enabled,
    )
}

object AgentConfigMd {

    fun parse(text: String): ParsedAgentConfig {
        val sections = readSections(text)
        val firstLine: (String) -> String? = { heading ->
            sections[heading]?.firstOrNull { it.isNotBlank() }?.trim()
        }
        val multiLine: (String) -> String? = { heading ->
            sections[heading]?.joinToString("\n")?.trim()?.takeIf { it.isNotBlank() }
        }
        var provider: String? = null
        var model: String? = null
        sections["model"]?.forEach { line ->
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':', "").trim().takeIf { it.isNotBlank() }
            if (value == null) return@forEach
            when (key) {
                "provider" -> provider = value
                "model" -> model = value
            }
        }
        return ParsedAgentConfig(
            name = firstLine("name"),
            role = firstLine("role"),
            description = multiLine("description"),
            systemPrompt = multiLine("system prompt"),
            workspaceFolder = firstLine("workspace folder"),
            toolUids = sections["tools"]?.map { it.trim() }?.filter { it.isNotBlank() },
            modelProviderId = provider,
            model = model,
            roundCap = firstLine("max rounds")?.toIntOrNull(),
            tokenBudget = firstLine("token budget")?.toIntOrNull(),
            historyVisibility = when (firstLine("history")?.lowercase()) {
                "brief" -> HistoryVisibility.BRIEF_ONLY
                "history", "sees_history" -> HistoryVisibility.SEES_HISTORY
                else -> null
            },
            enabled = when (firstLine("enabled")?.lowercase()) {
                "on", "true", "yes" -> true
                "off", "false", "no" -> false
                else -> null
            },
        )
    }

    fun serialize(agent: SubAgentConfig): String = buildString {
        appendLine("> Agent config. One section per field — edit this file in any editor,")
        appendLine("> then open the agent's settings: the fields are filled from the file.")
        appendLine("> Lines starting with \">\" are notes. Unknown sections are ignored.")
        appendLine()
        appendLine("## Name")
        appendLine(agent.name)
        appendLine()
        appendLine("## Role")
        appendLine(agent.role)
        appendLine()
        appendLine("## Description")
        appendLine(agent.description)
        appendLine()
        appendLine("## System prompt")
        appendLine(agent.systemPrompt)
        appendLine()
        appendLine("## Workspace folder")
        appendLine(agent.workspaceFolder)
        appendLine()
        appendLine("## Tools")
        if (agent.toolUids.isEmpty()) appendLine("> (no tools)")
        agent.toolUids.forEach { appendLine(it) }
        appendLine()
        appendLine("## Model")
        if (agent.hasOwnModel) {
            appendLine("provider: ${agent.modelProviderId}")
            appendLine("model: ${agent.model}")
        } else {
            appendLine("> Follows Main's model (leave provider/model out).")
        }
        appendLine()
        appendLine("## Max rounds")
        appendLine(agent.roundCap.toString())
        appendLine()
        appendLine("## Token budget")
        appendLine(agent.tokenBudget.toString())
        appendLine()
        appendLine("## History")
        appendLine(if (agent.historyVisibility == HistoryVisibility.SEES_HISTORY) "history" else "brief")
        appendLine()
        appendLine("## Enabled")
        appendLine(if (agent.enabled) "on" else "off")
    }

    fun agentTemplate(): String = serialize(
        SubAgentConfig(
            id = "agent",
            name = "My agent",
            role = "Specialist agent",
            description = "What this agent does, in one or two sentences — Main reads this when picking an agent.",
            systemPrompt = "You are My agent, a sub-agent of the Tov chat app. You work for Main (the main agent), who gave you one task in the brief below. You only know what is in the brief.\nWrite your final answer in the same language as the brief. Your final answer goes to Main only — the user never sees it.\nTo say something to the user, call the send_message tool with receiver \"user\": first, when you start, greet the user briefly (one short sentence, in the same language as the brief); then use it once at the end for a short summary (one or two sentences).",
            toolUids = listOf("web.search", "web.fetch"),
            workspaceFolder = "My agent",
        ),
    )

    private fun readSections(text: String): Map<String, List<String>> {
        val sections = linkedMapOf<String, MutableList<String>>()
        var current: MutableList<String>? = null
        for (raw in text.lines()) {
            val line = raw.trimEnd()
            when {
                line.trimStart().startsWith(">") -> Unit
                line.trim().startsWith("## ") -> {
                    val heading = line.trim().removePrefix("## ").trim().lowercase()
                    current = sections.getOrPut(heading) { mutableListOf() }
                }
                current == null -> Unit
                line.isBlank() -> current.add("")
                else -> current.add(line.trim())
            }
        }
        return sections
    }
}
