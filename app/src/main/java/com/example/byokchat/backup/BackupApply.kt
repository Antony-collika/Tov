package com.example.byokchat.backup

import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.chat.SubAgentStore
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.tools.ToolMode
import com.example.byokchat.tools.ToolPref
import com.example.byokchat.tools.ToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class ApplyResult(
    val newChats: Int,
    val newProviders: Int,
    val newAgents: Int,
    val skipped: List<String>,
)

suspend fun applyRestorePlan(
    db: AppDatabase,
    settings: SettingsRepository,
    registry: ToolRegistry,
    agentStore: SubAgentStore,
    imagesDir: File,
    plan: RestorePlan,
    decisions: Map<String, ConflictChoice>,
    images: Map<String, ByteArray>,
): ApplyResult = withContext(Dispatchers.IO) {
    val backup = plan.backup
    val skipped = mutableListOf<String>()

    fun useBackup(id: String): Boolean =
        plan.conflicts.none { it.id == id } || decisions[id] == ConflictChoice.USE_BACKUP

    val imagePathMap = mutableMapOf<String, String>()
    for (entryName in plan.newImageEntries) {
        val bytes = images[entryName] ?: continue
        val oldPath = backup.images.entries.firstOrNull { it.value == entryName }?.key ?: continue
        imagesDir.mkdirs()
        var target = File(imagesDir, File(entryName).name)
        if (target.exists()) {
            target = File(imagesDir, "${UUID.randomUUID()}.jpg")
        }
        runCatching { target.writeBytes(bytes) }.onSuccess {
            imagePathMap[oldPath] = target.absolutePath
        }
    }
    val json = Json { ignoreUnknownKeys = true }
    val messages = plan.newMessages.map { msg ->
        if (imagePathMap.isEmpty()) return@map msg
        val paths = decodeImagePaths(msg.imagePaths)
        if (paths.none { it in imagePathMap }) return@map msg
        msg.copy(
            imagePaths = json.encodeToString(
                ListSerializer(String.serializer()),
                paths.map { imagePathMap[it] ?: it },
            ),
        )
    }

    for (conv in plan.newConversations) {
        runCatching { db.conversations().insert(conv) }
    }
    if (messages.isNotEmpty()) {
        runCatching { db.messages().upsertAll(messages) }
    }
    if (plan.newSubRuns.isNotEmpty()) {
        runCatching { db.subRuns().insertAllIgnore(plan.newSubRuns) }
    }
    if (plan.newRecentlyPlayed.isNotEmpty()) {
        runCatching { db.recentlyPlayed().insertAllIgnore(plan.newRecentlyPlayed) }
    }
    for (note in plan.newNotes) {
        runCatching { db.notes().upsert(note) }
    }
    for (todo in plan.newTodos) {
        runCatching { db.todos().upsert(todo) }
    }

    for (p in plan.newProviders) {
        runCatching { settings.saveProvider(p) }
            .onFailure { skipped += "Provider ${p.name}" }
    }
    for (a in plan.newAgents) {
        agentStore.addAgent(a).onFailure { skipped += "Sub-agent ${a.name}" }
    }

    for ((uid, pref) in plan.newToolPrefs) {
        applyToolPrefSilent(registry, uid, pref)
    }

    for ((id, choice) in decisions) {
        if (choice != ConflictChoice.USE_BACKUP) continue
        when {
            id.startsWith("provider:") -> {
                backup.providers.firstOrNull { it.id == id.removePrefix("provider:") }
                    ?.let { settings.saveProvider(it) }
            }
            id.startsWith("agent:") -> {
                backup.agents.firstOrNull { it.id == id.removePrefix("agent:") }
                    ?.let { agent ->
                        agentStore.updateAgent(agent)
                            .onFailure { skipped += "Sub-agent ${agent.name}" }
                    }
            }
            id.startsWith("toolPref:") -> {
                val uid = id.removePrefix("toolPref:")
                val pref = backup.toolPrefs[uid] ?: ToolPref()
                applyToolPrefConflict(registry, uid, pref, backup.toolDescriptions[uid])
            }
        }
    }

    if (useBackup("defaultPrompt") && backup.defaultPrompt.isNotBlank()) {
        settings.setDefaultSystemPrompt(backup.defaultPrompt)
    }
    if (useBackup("metadata") && backup.metadata != MetadataParams()) {
        settings.setMetadata(backup.metadata)
    }
    if (useBackup("activeModel")) {
        val activeId = backup.activeProviderId
        val modelProviderId = backup.currentModelProviderId
        if (activeId != null || modelProviderId != null || backup.currentModel != null) {
            val providerExists = activeId != null && settings.provider(activeId) != null
            if (activeId == null || providerExists) {
                settings.setActiveProvider(activeId)
                settings.setCurrentModel(modelProviderId, backup.currentModel)
            }
        }
    }
    if (useBackup("searchProvider") && backup.searchProvider != settings.searchProvider.value) {
        settings.setSearchProvider(backup.searchProvider)
    }
    if (useBackup("youtubeKey") && backup.youtubeKey.isNotBlank()) {
        settings.setYoutubeApiKey(backup.youtubeKey)
    }
    for ((engine, key) in backup.searchKeys) {
        if (key.isNotBlank() && useBackup("searchKey:$engine")) {
            settings.setSearchKeyForEngine(engine, key)
        }
    }

    ApplyResult(
        newChats = plan.newConversations.size,
        newProviders = plan.newProviders.size,
        newAgents = plan.newAgents.size,
        skipped = skipped,
    )
}

private fun applyToolPrefSilent(registry: ToolRegistry, uid: String, pref: ToolPref) {
    val tool = registry.tool(uid) ?: return
    pref.mode?.let { runCatching { ToolMode.valueOf(it) }.getOrNull() }
        ?.let { registry.setMode(tool, it) }
    pref.description?.let { registry.setDescription(tool, it) }
}

private fun applyToolPrefConflict(
    registry: ToolRegistry,
    uid: String,
    pref: ToolPref,
    backupEffectiveDescription: String?,
) {
    val tool = registry.tool(uid) ?: return
    val mode = pref.mode?.let { runCatching { ToolMode.valueOf(it) }.getOrNull() }
    registry.setMode(tool, mode ?: tool.defaultMode)
    val description = pref.description ?: backupEffectiveDescription ?: tool.defaultDescription
    registry.setDescription(tool, description)
}
