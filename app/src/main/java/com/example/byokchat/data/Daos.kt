package com.example.byokchat.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id IN (SELECT DISTINCT conversationId FROM messages) ORDER BY updatedAt DESC")
    fun observeNonEmpty(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE archived = 1 AND id IN (SELECT DISTINCT conversationId FROM messages) ORDER BY updatedAt DESC")
    fun observeArchived(): Flow<List<ConversationEntity>>

    @Query("DELETE FROM conversations WHERE id NOT IN (SELECT DISTINCT conversationId FROM messages)")
    suspend fun deleteEmpty()

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observe(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun get(id: String): ConversationEntity?

    @Query("SELECT id FROM conversations")
    suspend fun getAllIds(): List<String>

    @Query("SELECT * FROM conversations")
    suspend fun observeAllOnce(): List<ConversationEntity>

    @Insert
    suspend fun insert(c: ConversationEntity)

    @Query("UPDATE conversations SET title = :title WHERE id = :id")
    suspend fun rename(id: String, title: String)

    @Query(
        "UPDATE conversations SET title = :title, iconEmoji = COALESCE(:iconEmoji, iconEmoji) " +
            "WHERE id = :id AND title = :expectedTitle"
    )
    suspend fun renameIfUnchanged(id: String, expectedTitle: String, title: String, iconEmoji: String?): Int

    @Query("UPDATE conversations SET updatedAt = :time WHERE id = :id")
    suspend fun touch(id: String, time: Long)

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE conversations SET archived = :archived WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean)

    @Query("UPDATE conversations SET historyBranch = :branch WHERE id = :id")
    suspend fun setHistoryBranch(id: String, branch: Int)

    @Query(
        "UPDATE conversations SET reasoningEpoch = :epoch, " +
            "historyEditWarningShown = :warningShown, " +
            "pendingHistoryEditNotice = :pendingNotice, " +
            "pendingHistoryEditError = :pendingError WHERE id = :id"
    )
    suspend fun setReasoningState(
        id: String,
        epoch: Int,
        warningShown: Boolean,
        pendingNotice: Boolean,
        pendingError: String?,
    )

    @Query(
        "UPDATE conversations SET pendingHistoryEditNotice = 0, " +
            "pendingHistoryEditError = NULL WHERE id = :id"
    )
    suspend fun clearPendingHistoryEditNotice(id: String)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)
}

data class LastMessageRow(val conversationId: String, val text: String)

@Dao
interface MessageDao {
    @Query(
        "SELECT m.conversationId AS conversationId, substr(m.text, 1, 160) AS text FROM messages m " +
            "WHERE m.role IN ('user', 'assistant') AND m.text != '' AND m.seq = (" +
            "SELECT MAX(m2.seq) FROM messages m2 WHERE m2.conversationId = m.conversationId " +
            "AND m2.role IN ('user', 'assistant') AND m2.text != '')"
    )
    fun observeLastMessages(): Flow<List<LastMessageRow>>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY seq")
    fun observe(cid: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY seq")
    suspend fun getAll(cid: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE role != 'tool' AND status != 'streaming'")
    suspend fun allChatMessages(): List<MessageEntity>

    @Query("SELECT * FROM messages")
    suspend fun all(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :cid AND role != 'tool' AND status != 'streaming'")
    suspend fun chatMessagesOf(cid: String): List<MessageEntity>

    @Query("SELECT MAX(seq) FROM messages WHERE conversationId = :cid")
    suspend fun maxSeq(cid: String): Long?

    @Query("SELECT MAX(turnNo) FROM messages WHERE conversationId = :cid")
    suspend fun maxTurnNo(cid: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :cid AND turnNo = :turnNo AND role = 'tool'")
    suspend fun deleteToolRowsOfTurn(cid: String, turnNo: Int)

    @Query("DELETE FROM messages WHERE turnId = :turnId")
    suspend fun deleteTurn(turnId: String)

    @Query("UPDATE messages SET text = :text WHERE id = :id")
    suspend fun updateText(id: String, text: String)

    @Query("SELECT * FROM messages WHERE conversationId = :cid AND turnId = :turnId ORDER BY seq")
    suspend fun getTurn(cid: String, turnId: String): List<MessageEntity>

    @Query("SELECT MAX(seq) FROM messages WHERE conversationId = :cid AND turnId = :turnId")
    suspend fun maxSeqOfTurn(cid: String, turnId: String): Long?

    @Query("UPDATE messages SET seq = seq + :by WHERE conversationId = :cid AND seq > :seq")
    suspend fun shiftSeqAfter(cid: String, seq: Long, by: Long)

    @Query("SELECT COUNT(DISTINCT turnId) FROM messages WHERE conversationId = :cid AND seq > :seq")
    suspend fun countTurnsAfter(cid: String, seq: Long): Int

    @Query("DELETE FROM messages WHERE conversationId = :cid AND seq > :seq")
    suspend fun deleteAfter(cid: String, seq: Long)

    @Query("SELECT imagePaths FROM messages WHERE conversationId = :cid AND imagePaths != '[]'")
    suspend fun imagePathsOf(cid: String): List<String>

    @Query("SELECT imagePaths FROM messages WHERE conversationId != :cid AND imagePaths != '[]'")
    suspend fun imagePathsOutside(cid: String): List<String>

    @Query("UPDATE messages SET status = 'error', error = 'Interrupted (the app was closed while the AI was replying).' WHERE status = 'streaming'")
    suspend fun markInterrupted()
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    suspend fun all(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun get(id: String): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(n: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface TodoDao {
    @Query("SELECT * FROM todos ORDER BY done, createdAt DESC")
    fun observeAll(): Flow<List<TodoEntity>>

    @Query("SELECT * FROM todos ORDER BY done, createdAt DESC")
    suspend fun all(): List<TodoEntity>

    @Query("SELECT * FROM todos WHERE id = :id")
    suspend fun get(id: String): TodoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(t: TodoEntity)

    @Query("DELETE FROM todos WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SubRunDao {
    @Query("SELECT * FROM sub_runs WHERE conversationId = :cid AND agent = :agent AND turnNo = :turnNo ORDER BY finishedAt DESC LIMIT 1")
    suspend fun get(cid: String, agent: String, turnNo: Int): SubRunEntity?

    @Query("SELECT * FROM sub_runs WHERE conversationId = :cid AND agent = :agent ORDER BY turnNo ASC")
    suspend fun getByAgent(cid: String, agent: String): List<SubRunEntity>

    @Query("SELECT * FROM sub_runs WHERE conversationId = :cid ORDER BY startedAt ASC")
    suspend fun getAll(cid: String): List<SubRunEntity>

    @Query("SELECT title FROM sub_runs WHERE conversationId = :cid AND agent = :agent ORDER BY finishedAt DESC LIMIT 1")
    suspend fun latestTitle(cid: String, agent: String): String?

    @Insert
    suspend fun insert(row: SubRunEntity)

    @Query("SELECT * FROM sub_runs")
    suspend fun all(): List<SubRunEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(rows: List<SubRunEntity>)
}

@Dao
interface RecentlyPlayedDao {
    @Query("SELECT * FROM recently_played WHERE conversationId = :cid ORDER BY position ASC")
    suspend fun getAll(cid: String): List<RecentlyPlayedEntity>

    @Query("SELECT * FROM recently_played")
    suspend fun all(): List<RecentlyPlayedEntity>

    @Insert
    suspend fun insertAll(rows: List<RecentlyPlayedEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(rows: List<RecentlyPlayedEntity>)

    @Query("DELETE FROM recently_played WHERE conversationId = :cid")
    suspend fun deleteAll(cid: String)

    @Transaction
    suspend fun replaceAll(cid: String, rows: List<RecentlyPlayedEntity>) {
        deleteAll(cid)
        if (rows.isNotEmpty()) insertAll(rows)
    }
}
