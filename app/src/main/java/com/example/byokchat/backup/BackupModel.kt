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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

const val BACKUP_DATA_VERSION = 1

const val BACKUP_DB_VERSION = 11

@Serializable
data class BackupData(
    val version: Int = BACKUP_DATA_VERSION,
    val dbVersion: Int = BACKUP_DB_VERSION,
    val createdAt: Long = 0,
    val appName: String = "Tov",
    val providers: List<ProviderConfig> = emptyList(),
    val activeProviderId: String? = null,
    val currentModelProviderId: String? = null,
    val currentModel: String? = null,
    val metadata: MetadataParams = MetadataParams(),
    val searchKeys: Map<String, String> = emptyMap(),
    val searchProvider: String = "BRAVE",
    val youtubeKey: String = "",
    val toolPrefs: Map<String, ToolPref> = emptyMap(),
    val toolNames: Map<String, String> = emptyMap(),
    val toolDescriptions: Map<String, String> = emptyMap(),
    val agents: List<SubAgentConfig> = emptyList(),
    val defaultPrompt: String = "",
    val playgroundFolderNames: List<String> = emptyList(),
    val sessionFolderName: String? = null,
    val conversations: List<ConversationEntity> = emptyList(),
    val messages: List<MessageEntity> = emptyList(),
    val subRuns: List<SubRunEntity> = emptyList(),
    val recentlyPlayed: List<RecentlyPlayedEntity> = emptyList(),
    val notes: List<NoteEntity> = emptyList(),
    val todos: List<TodoEntity> = emptyList(),
    val images: Map<String, String> = emptyMap(),
)

private val backupJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun encodeBackupData(data: BackupData): ByteArray =
    backupJson.encodeToString(BackupData.serializer(), data).toByteArray(Charsets.UTF_8)

fun decodeBackupData(bytes: ByteArray): BackupData {
    val text = try {
        bytes.toString(Charsets.UTF_8)
    } catch (e: Exception) {
        throw BackupOpenError.Damaged()
    }
    val data = try {
        backupJson.decodeFromString<BackupData>(text)
    } catch (e: Exception) {
        throw BackupOpenError.Damaged()
    }
    if (data.version > BACKUP_DATA_VERSION) throw BackupOpenError.NeedsAppUpdate()
    return data
}

data class BackupZipContent(val backupJson: ByteArray, val images: Map<String, ByteArray>)

fun buildBackupZip(backupJsonBytes: ByteArray, images: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.putNextEntry(ZipEntry("backup.json"))
        zip.write(backupJsonBytes)
        zip.closeEntry()
        for ((name, bytes) in images) {
            require(name.startsWith("images/") && ".." !in name) { "Bad image entry name: $name" }
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

fun readBackupZip(zipBytes: ByteArray): BackupZipContent {
    var backupJsonBytes: ByteArray? = null
    val images = mutableMapOf<String, ByteArray>()
    try {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (name.startsWith("/") || name.split("/").any { it == ".." || it == "." }) {
                    throw BackupOpenError.Damaged()
                }
                val bytes = zip.readBytes()
                when {
                    name == "backup.json" -> backupJsonBytes = bytes
                    name.startsWith("images/") && !entry.isDirectory -> images[name] = bytes
                }
                zip.closeEntry()
            }
        }
    } catch (e: BackupOpenError) {
        throw e
    } catch (e: Exception) {
        throw BackupOpenError.Damaged()
    }
    return BackupZipContent(
        backupJson = backupJsonBytes ?: throw BackupOpenError.Damaged(),
        images = images,
    )
}

fun openBackupFile(envelopeText: String, password: CharArray): Pair<BackupData, Map<String, ByteArray>> {
    val zipBytes = decryptBackupFile(envelopeText, password)
    val content = readBackupZip(zipBytes)
    return decodeBackupData(content.backupJson) to content.images
}
