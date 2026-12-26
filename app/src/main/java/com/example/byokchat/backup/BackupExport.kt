package com.example.byokchat.backup

import com.example.byokchat.chat.SubAgentStore
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.tools.ToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

suspend fun collectBackupData(
    db: AppDatabase,
    settings: SettingsRepository,
    registry: ToolRegistry,
    agentStore: SubAgentStore,
    playgroundFolderNames: List<String>,
    sessionFolderName: String?,
): CollectedBackup = withContext(Dispatchers.IO) {
    val messages = db.messages().all()
    val usedEntryNames = mutableSetOf<String>()
    val imagePaths = messages.flatMap { decodeImagePaths(it.imagePaths) }.distinct()
    val images = mutableMapOf<String, String>()
    val imageBytes = mutableMapOf<String, ByteArray>()
    for (oldPath in imagePaths) {
        val file = File(oldPath)
        if (!file.isFile) continue
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
        var entryName = "images/${file.name}"
        var n = 2
        while (entryName in usedEntryNames) {
            entryName = "images/${file.nameWithoutExtension}-$n.${file.extension}"
            n++
        }
        usedEntryNames += entryName
        images[oldPath] = entryName
        imageBytes[entryName] = bytes
    }
    val data = BackupData(
        createdAt = System.currentTimeMillis(),
        providers = settings.providers.value,
        activeProviderId = settings.activeProviderId.value,
        currentModelProviderId = settings.currentModelProviderId.value,
        currentModel = settings.currentModel.value,
        metadata = settings.metadata.value,
        searchKeys = settings.searchKeysSnapshot(),
        searchProvider = settings.searchProvider.value,
        youtubeKey = settings.youtubeApiKey.value,
        toolPrefs = registry.toolPrefsSnapshot(),
        toolNames = registry.all.associate { it.uid to registry.effectiveName(it) },
        toolDescriptions = registry.all.associate { it.uid to registry.effectiveDescription(it) },
        agents = agentStore.team.value.agents,
        defaultPrompt = settings.defaultSystemPrompt.value,
        playgroundFolderNames = playgroundFolderNames,
        sessionFolderName = sessionFolderName,
        conversations = db.conversations().observeAllOnce(),
        messages = messages,
        subRuns = db.subRuns().all(),
        recentlyPlayed = db.recentlyPlayed().all(),
        notes = db.notes().all(),
        todos = db.todos().all(),
        images = images,
    )
    data to imageBytes
}

typealias CollectedBackup = Pair<BackupData, Map<String, ByteArray>>
