package com.example.byokchat.backup

import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.chat.SubAgentConfig
import com.example.byokchat.data.ConversationEntity
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.NoteEntity
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.RecentlyPlayedEntity
import com.example.byokchat.data.SubRunEntity
import com.example.byokchat.data.TodoEntity
import com.example.byokchat.tools.ToolPref

enum class ConflictChoice { KEEP_CURRENT, USE_BACKUP }

data class ConflictItem(
    val id: String,
    val title: String,
    val currentSummary: String,
    val backupSummary: String,
)

data class CurrentBackupState(
    val providers: List<ProviderConfig>,
    val activeProviderId: String?,
    val currentModelProviderId: String?,
    val currentModel: String?,
    val metadata: MetadataParams,
    val searchKeys: Map<String, String>,
    val searchProvider: String,
    val youtubeKey: String,
    val toolPrefs: Map<String, ToolPref>,
    val toolNames: Map<String, String>,
    val toolDescriptions: Map<String, String>,
    val agents: List<SubAgentConfig>,
    val defaultPrompt: String,
    val conversationIds: Set<String>,
    val noteIds: Set<String>,
    val todoIds: Set<String>,
)

data class RestorePlan(
    val backupCreatedAt: Long,
    val newConversations: List<ConversationEntity>,
    val newMessages: List<MessageEntity>,
    val newSubRuns: List<SubRunEntity>,
    val newRecentlyPlayed: List<RecentlyPlayedEntity>,
    val newNotes: List<NoteEntity>,
    val newTodos: List<TodoEntity>,
    val newAgents: List<SubAgentConfig>,
    val newProviders: List<ProviderConfig>,
    val newToolPrefs: Map<String, ToolPref>,
    val newImageEntries: Set<String>,
    val conflicts: List<ConflictItem>,
    val appendLines: List<String>,
    val skippedLines: List<String>,
    val silentLines: List<String>,
    val folderReminder: List<String>,
    val backup: BackupData,
)

fun RestorePlan.needsReview(): Boolean = conflicts.isNotEmpty()

internal fun shorten(text: String, max: Int = 100): String {
    val flat = text.trim().replace(Regex("\\s+"), " ")
    return if (flat.length <= max) flat else flat.take(max - 1).trimEnd() + "…"
}

internal fun metadataSummary(m: MetadataParams): String =
    "effort=${m.effort}, stop=${m.stopSequences.size}, reasoning=automatic"

internal fun providerSummary(p: ProviderConfig): String = "${p.name} (${p.type.label})"

fun computeRestorePlan(current: CurrentBackupState, backup: BackupData): RestorePlan {
    val conflicts = mutableListOf<ConflictItem>()
    val appendLines = mutableListOf<String>()
    val skippedLines = mutableListOf<String>()

    val newConversations = backup.conversations.filter { it.id !in current.conversationIds }
    val skippedChats = backup.conversations.size - newConversations.size
    val newConvIds = newConversations.map { it.id }.toSet()
    val newMessages = backup.messages.filter { it.conversationId in newConvIds }
    val newSubRuns = backup.subRuns.filter { it.conversationId in newConvIds }
    val newRecentlyPlayed = backup.recentlyPlayed.filter { it.conversationId in newConvIds }
    if (newConversations.isNotEmpty()) {
        appendLines += "${newConversations.size} chat(s) with ${newMessages.size} message(s)"
    }
    if (skippedChats > 0) {
        skippedLines += "$skippedChats chat(s) already on this device — skipped"
    }

    val newNotes = backup.notes.filter { it.id !in current.noteIds }
    val newTodos = backup.todos.filter { it.id !in current.todoIds }
    if (newNotes.isNotEmpty()) appendLines += "${newNotes.size} note(s)"
    if (newTodos.isNotEmpty()) appendLines += "${newTodos.size} to-do(s)"
    if (backup.notes.size - newNotes.size > 0) {
        skippedLines += "${backup.notes.size - newNotes.size} note(s) already on this device — skipped"
    }
    if (backup.todos.size - newTodos.size > 0) {
        skippedLines += "${backup.todos.size - newTodos.size} to-do(s) already on this device — skipped"
    }

    val newImageEntries = newMessages
        .flatMap { decodeImagePaths(it.imagePaths) }
        .mapNotNull { backup.images[it] }
        .toSet()
    if (newImageEntries.isNotEmpty()) appendLines += "${newImageEntries.size} attached image(s)"

    val currentProviders = current.providers.associateBy { it.id }
    val newProviders = mutableListOf<ProviderConfig>()
    for (p in backup.providers) {
        val existing = currentProviders[p.id]
        when {
            existing == null -> newProviders += p
            existing != p -> conflicts += ConflictItem(
                id = "provider:${p.id}",
                title = "Provider ${p.name}",
                currentSummary = providerSummary(existing) +
                    if (existing.apiKey != p.apiKey) " · key differs" else "",
                backupSummary = providerSummary(p) +
                    if (existing.apiKey != p.apiKey) " · key differs" else "",
            )
        }
    }
    if (newProviders.isNotEmpty()) {
        appendLines += "${newProviders.size} provider(s): ${newProviders.joinToString(", ") { it.name }}"
    }

    val currentAgents = current.agents.associateBy { it.id }
    val newAgents = mutableListOf<SubAgentConfig>()
    for (a in backup.agents) {
        val existing = currentAgents[a.id]
        when {
            existing == null -> newAgents += a
            existing != a -> conflicts += ConflictItem(
                id = "agent:${a.id}",
                title = "Sub-agent ${a.name}",
                currentSummary = "${existing.name} — ${existing.role}",
                backupSummary = "${a.name} — ${a.role}",
            )
        }
    }
    if (newAgents.isNotEmpty()) {
        appendLines += "${newAgents.size} sub-agent(s): ${newAgents.joinToString(", ") { it.name }}"
    }

    val newToolPrefs = mutableMapOf<String, ToolPref>()
    val backupPrefs = backup.toolPrefs.filterValues { !it.isEmpty() }
    val toolUids = (backupPrefs.keys +
        backup.toolNames.keys +
        backup.toolDescriptions.keys).toSet()
    for (uid in toolUids.sorted()) {
        val currentName = current.toolNames[uid]
        val backupName = backup.toolNames[uid]
        val currentDesc = current.toolDescriptions[uid]
        val backupDesc = backup.toolDescriptions[uid]
        if (currentName == null || currentDesc == null) {
            skippedLines += "Tool $uid no longer exists on this device — skipped"
            continue
        }
        val existing = current.toolPrefs[uid] ?: ToolPref()
        val pref = backupPrefs[uid] ?: ToolPref()
        val nameDiffers = backupName != null && backupName != currentName
        val descDiffers = backupDesc != null && backupDesc != currentDesc
        val prefDiffers = existing != pref
        if (!nameDiffers && !descDiffers && !prefDiffers) continue
        if (existing.isEmpty() && !pref.isEmpty() && !nameDiffers) {
            newToolPrefs[uid] = pref
            continue
        }
        fun toolSummary(name: String?, desc: String?, toolPref: ToolPref): String {
            val parts = mutableListOf<String>()
            if (name != null) parts += name
            if (desc != null) parts += shorten(desc, 80)
            toolPref.mode?.let { parts += "mode=$it" }
            return parts.joinToString(" · ").ifBlank { "(no edits)" }
        }
        conflicts += ConflictItem(
            id = "toolPref:$uid",
            title = "Tool $currentName",
            currentSummary = toolSummary(currentName, currentDesc, existing),
            backupSummary = toolSummary(backupName ?: currentName, backupDesc ?: currentDesc, pref),
        )
    }
    if (newToolPrefs.isNotEmpty()) appendLines += "${newToolPrefs.size} tool edit(s)"

    if (current.defaultPrompt.isNotBlank() && current.defaultPrompt != backup.defaultPrompt) {
        conflicts += ConflictItem(
            id = "defaultPrompt",
            title = "Default system prompt",
            currentSummary = shorten(current.defaultPrompt),
            backupSummary = shorten(backup.defaultPrompt),
        )
    }
    if (current.metadata != MetadataParams() && current.metadata != backup.metadata) {
        conflicts += ConflictItem(
            id = "metadata",
            title = "Metadata (effort, stop, reasoning)",
            currentSummary = metadataSummary(current.metadata),
            backupSummary = metadataSummary(backup.metadata),
        )
    }
    val currentModel = Triple(current.activeProviderId, current.currentModelProviderId, current.currentModel)
    val backupModel = Triple(backup.activeProviderId, backup.currentModelProviderId, backup.currentModel)
    if ((currentModel.first != null || currentModel.second != null || currentModel.third != null) &&
        currentModel != backupModel
    ) {
        fun modelLabel(
            providers: List<ProviderConfig>,
            providerId: String?,
            model: String?,
        ): String {
            val name = providers.firstOrNull { it.id == providerId }?.name ?: providerId
            return if (name == null && model == null) "(none)" else "$name / ${model ?: "(no model)"}"
        }
        conflicts += ConflictItem(
            id = "activeModel",
            title = "Provider and model in use",
            currentSummary = modelLabel(current.providers, currentModel.first, currentModel.third),
            backupSummary = modelLabel(backup.providers, backupModel.first, backupModel.third),
        )
    }
    if (current.searchProvider != "BRAVE" && current.searchProvider != backup.searchProvider) {
        conflicts += ConflictItem(
            id = "searchProvider",
            title = "Web search engine",
            currentSummary = current.searchProvider,
            backupSummary = backup.searchProvider,
        )
    }
    if (current.youtubeKey.isNotBlank() && current.youtubeKey != backup.youtubeKey) {
        conflicts += ConflictItem(
            id = "youtubeKey",
            title = "YouTube API key",
            currentSummary = "Key saved",
            backupSummary = "Key saved (different)",
        )
    }
    val engines = (current.searchKeys.keys + backup.searchKeys.keys).toSet()
    for (engine in engines.sorted()) {
        val cur = current.searchKeys[engine].orEmpty()
        val bak = backup.searchKeys[engine].orEmpty()
        if (cur.isNotBlank() && bak.isNotBlank() && cur != bak) {
            conflicts += ConflictItem(
                id = "searchKey:$engine",
                title = "Web search key ($engine)",
                currentSummary = "Key saved",
                backupSummary = "Key saved (different)",
            )
        }
    }

    val folderReminder = buildList {
        addAll(backup.playgroundFolderNames)
        backup.sessionFolderName?.let { add(it) }
    }

    fun hasConflict(id: String) = conflicts.any { it.id == id }
    val silentLines = buildList {
        if (!hasConflict("defaultPrompt") && backup.defaultPrompt.isNotBlank() &&
            backup.defaultPrompt != current.defaultPrompt
        ) add("Default system prompt from the backup")
        if (!hasConflict("metadata") && backup.metadata != MetadataParams() &&
            backup.metadata != current.metadata
        ) add("Metadata settings from the backup")
        if (!hasConflict("activeModel") &&
            (backupModel.first != null || backupModel.second != null || backupModel.third != null) &&
            backupModel != currentModel
        ) add("Provider and model in use from the backup")
        if (!hasConflict("searchProvider") && backup.searchProvider != current.searchProvider) {
            add("Web search engine from the backup (${backup.searchProvider})")
        }
        if (!hasConflict("youtubeKey") && backup.youtubeKey.isNotBlank() &&
            backup.youtubeKey != current.youtubeKey
        ) add("YouTube API key from the backup")
        val keyEngines = (current.searchKeys.keys + backup.searchKeys.keys).toSet()
        for (engine in keyEngines.sorted()) {
            val bak = backup.searchKeys[engine].orEmpty()
            if (!hasConflict("searchKey:$engine") && bak.isNotBlank() && bak != current.searchKeys[engine].orEmpty()) {
                add("Web search key ($engine) from the backup")
            }
        }
    }

    return RestorePlan(
        backupCreatedAt = backup.createdAt,
        newConversations = newConversations,
        newMessages = newMessages,
        newSubRuns = newSubRuns,
        newRecentlyPlayed = newRecentlyPlayed,
        newNotes = newNotes,
        newTodos = newTodos,
        newAgents = newAgents,
        newProviders = newProviders,
        newToolPrefs = newToolPrefs,
        newImageEntries = newImageEntries,
        conflicts = conflicts,
        appendLines = appendLines,
        skippedLines = skippedLines,
        silentLines = silentLines,
        folderReminder = folderReminder,
        backup = backup,
    )
}

internal fun decodeImagePaths(imagePaths: String): List<String> {
    if (imagePaths.isBlank()) return emptyList()
    return runCatching {
        kotlinx.serialization.json.Json.decodeFromString<List<String>>(imagePaths)
    }.getOrDefault(emptyList())
}
