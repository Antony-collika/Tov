package com.example.byokchat.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

const val DEFAULT_TITLE = "New chat"

const val LEGACY_DEFAULT_TITLE = "Cuộc trò chuyện mới"

fun isDefaultTitle(title: String): Boolean = title == DEFAULT_TITLE || title == LEGACY_DEFAULT_TITLE

fun displayTitle(title: String): String = if (title == LEGACY_DEFAULT_TITLE) DEFAULT_TITLE else title

@Serializable
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val parentId: String? = null,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    val iconEmoji: String? = null,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    @ColumnInfo(defaultValue = "0") val historyBranch: Int = 0,
    @ColumnInfo(defaultValue = "0") val reasoningEpoch: Int = 0,
    @ColumnInfo(defaultValue = "0") val historyEditWarningShown: Boolean = false,
    @ColumnInfo(defaultValue = "0") val pendingHistoryEditNotice: Boolean = false,
    val pendingHistoryEditError: String? = null,
)

@Serializable
@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index("conversationId", "seq"),
        Index("conversationId", "turnId", "seq"),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val turnId: String,
    @ColumnInfo(defaultValue = "0") val turnNo: Int = 0,
    val seq: Long,
    val role: String,
    val sender: String? = null,
    val taskTitle: String? = null,
    val text: String,
    val edited: Boolean = false,
    val imagePaths: String = "[]",
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolUid: String? = null,
    val toolName: String? = null,
    val toolIsError: Boolean = false,
    @ColumnInfo(defaultValue = "0") val approvalWaitMs: Long = 0,
    val status: String = "done",
    val error: String? = null,
    val createdAt: Long,
    val thoughtSignature: String? = null,
    val reasoningText: String? = null,
    val reasoningReplay: String? = null,
    val reasoningProvider: String? = null,
    val ghost: Boolean = false,
    @ColumnInfo(defaultValue = "0") val reasoningEpoch: Int = 0,
)

@Serializable
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
@Entity(tableName = "todos")
data class TodoEntity(
    @PrimaryKey val id: String,
    val text: String,
    val done: Boolean = false,
    val createdAt: Long,
)

@Serializable
@Entity(
    tableName = "recently_played",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("conversationId")],
)
data class RecentlyPlayedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val source: String,
    val replayKey: String,
    val name: String,
    val position: Int,
)

@Serializable
@Entity(
    tableName = "sub_runs",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("conversationId"), Index("conversationId", "agent", "turnNo")],
)
data class SubRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val turnNo: Int,
    val agent: String,
    val agentName: String,
    val startedBy: String = "main",
    val startedByName: String = "Main",
    val title: String,
    val brief: String,
    val status: String,
    val rounds: Int,
    val tokens: Int,
    val toolCallsJson: String,
    val messagesToMainJson: String,
    @ColumnInfo(defaultValue = "'[]'")
    val directOrdersJson: String = "[]",
    val fullReport: String,
    val reasoning: String,
    val error: String? = null,
    val startedAt: Long,
    val finishedAt: Long,
)

private val listSer = ListSerializer(String.serializer())

fun decodeImages(json: String): List<String> =
    runCatching { Json.decodeFromString(listSer, json) }.getOrDefault(emptyList())

fun MessageEntity.images(): List<String> = decodeImages(imagePaths)

fun encodeImages(paths: List<String>): String = Json.encodeToString(listSer, paths)
