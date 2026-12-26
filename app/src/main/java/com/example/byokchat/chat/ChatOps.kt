package com.example.byokchat.chat

import androidx.room.withTransaction
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageEntity
import java.util.UUID

data class BranchResult(val conversationId: String, val turnMap: Map<String, String>)

internal object HistoryEditPolicy {
    fun regenerateResetsReasoning(oldUserText: String, newUserText: String?): Boolean =
        newUserText != null && preserveFileBlocks(oldUserText, newUserText) != oldUserText

    fun deleteResetsReasoning(deletedTurnMaxSeq: Long, conversationMaxSeq: Long): Boolean =
        deletedTurnMaxSeq < conversationMaxSeq
}

class ChatOps(private val db: AppDatabase) {

    suspend fun resetReasoningEpoch(
        conversationId: String,
        pendingNotice: Boolean = false,
        pendingError: String? = null,
    ): Int {
        val conv = db.conversations().get(conversationId) ?: return 0
        val next = conv.reasoningEpoch + 1
        db.conversations().setReasoningState(
            id = conversationId,
            epoch = next,
            warningShown = true,
            pendingNotice = conv.pendingHistoryEditNotice || pendingNotice,
            pendingError = pendingError ?: conv.pendingHistoryEditError,
        )
        return next
    }

    suspend fun editMessage(id: String, text: String) {
        val m = db.messages().get(id) ?: return
        if (m.text == text) return
        db.withTransaction {
            db.messages().upsert(m.copy(text = text, edited = true))
            resetReasoningEpoch(m.conversationId)
            db.conversations().touch(m.conversationId, System.currentTimeMillis())
        }
    }

    suspend fun deleteTurn(conversationId: String, turnId: String): List<MessageEntity> {
        val rows = db.messages().getTurn(conversationId, turnId)
        if (rows.isEmpty()) return rows
        val conversationMaxSeq = db.messages().maxSeq(conversationId) ?: rows.maxOf { it.seq }
        val resets = HistoryEditPolicy.deleteResetsReasoning(
            deletedTurnMaxSeq = rows.maxOf { it.seq },
            conversationMaxSeq = conversationMaxSeq,
        )
        db.withTransaction {
            db.messages().deleteTurn(turnId)
            if (resets) resetReasoningEpoch(conversationId)
        }
        return rows
    }

    suspend fun insertGhostTurn(conversationId: String, anchorTurnId: String, userText: String, assistantText: String): String? {
        val anchor = db.messages().getTurn(conversationId, anchorTurnId)
        if (anchor.isEmpty()) return null
        val parts = listOfNotNull(
            userText.takeIf { it.isNotBlank() }?.let { "user" to it },
            assistantText.takeIf { it.isNotBlank() }?.let { "assistant" to it },
        )
        if (parts.isEmpty()) return null
        val anchorTurnNo = anchor.first().turnNo
        val anchorMaxSeq = anchor.maxOf { it.seq }
        val newTurnId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.withTransaction {
            val newEpoch = resetReasoningEpoch(conversationId)
            val rows = parts.mapIndexed { i, (role, text) ->
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = newTurnId,
                    turnNo = anchorTurnNo,
                    seq = anchorMaxSeq + 1 + i,
                    role = role,
                    text = text,
                    ghost = true,
                    createdAt = now,
                    reasoningEpoch = newEpoch,
                )
            }
            db.messages().shiftSeqAfter(conversationId, anchorMaxSeq, parts.size.toLong())
            db.messages().upsertAll(rows)
            db.conversations().touch(conversationId, now)
        }
        return newTurnId
    }

    suspend fun restore(rows: List<MessageEntity>) {
        if (rows.isNotEmpty()) db.messages().upsertAll(rows)
    }

    suspend fun laterTurnCount(conversationId: String, turnId: String): Int {
        val turnMax = db.messages().maxSeqOfTurn(conversationId, turnId) ?: return 0
        return db.messages().countTurnsAfter(conversationId, turnMax)
    }

    suspend fun prepareRegenerateHere(conversationId: String, turnId: String, newUserText: String?) {
        db.withTransaction {
            val user = db.messages().getTurn(conversationId, turnId).firstOrNull { it.role == "user" }
                ?: return@withTransaction
            db.messages().deleteAfter(conversationId, user.seq)
            val questionChanged = HistoryEditPolicy.regenerateResetsReasoning(user.text, newUserText)
            if (questionChanged && newUserText != null) {
                val merged = preserveFileBlocks(user.text, newUserText)
                db.messages().upsert(user.copy(text = merged, edited = true))
            }
            if (questionChanged) resetReasoningEpoch(conversationId)
            db.conversations().touch(conversationId, System.currentTimeMillis())
        }
    }

    suspend fun branchUpTo(conversationId: String, lastSeq: Long, overrideUser: Pair<String, String>? = null): BranchResult {
        val conv = db.conversations().get(conversationId) ?: throw IllegalStateException("Conversation not found.")
        val rows = db.messages().getAll(conversationId).filter { it.seq <= lastSeq }
        val newId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val baseTitle = conv.title.removeSuffix(" (branch)").removeSuffix(" (nhánh)")
        val overrideChangesText = overrideUser != null && rows.any { r ->
            r.id == overrideUser.first &&
                preserveFileBlocks(r.text, overrideUser.second) != r.text
        }
        db.conversations().insert(
            conv.copy(
                id = newId, title = "$baseTitle (branch)", createdAt = now, updatedAt = now,
                parentId = conv.id, pinned = false, historyBranch = 0,
                reasoningEpoch = conv.reasoningEpoch + if (overrideChangesText) 1 else 0,
                historyEditWarningShown = conv.historyEditWarningShown || overrideChangesText,
                pendingHistoryEditNotice = false,
                pendingHistoryEditError = null,
            )
        )
        val turnMap = rows.map { it.turnId }.distinct().associateWith { UUID.randomUUID().toString() }
        val copied = rows.map { r ->
            var m = r.copy(id = UUID.randomUUID().toString(), conversationId = newId, turnId = turnMap.getValue(r.turnId))
            if (overrideUser != null && r.id == overrideUser.first) {
                val merged = preserveFileBlocks(r.text, overrideUser.second)
                if (merged != r.text) m = m.copy(text = merged, edited = true)
            }
            m
        }
        db.messages().upsertAll(copied)
        return BranchResult(newId, turnMap)
    }

    suspend fun branchAt(conversationId: String, messageId: String): BranchResult {
        val all = db.messages().getAll(conversationId)
        val row = all.firstOrNull { it.id == messageId } ?: throw IllegalStateException("Message not found.")
        var last = row.seq
        for (r in all.filter { it.seq > row.seq }) {
            if (r.turnId == row.turnId && r.role == "tool") last = r.seq else break
        }
        return branchUpTo(conversationId, last)
    }

    suspend fun branchForRegenerate(conversationId: String, turnId: String, newUserText: String?): BranchResult {
        val user = db.messages().getAll(conversationId).firstOrNull { it.turnId == turnId && it.role == "user" }
            ?: throw IllegalStateException("Your message for this turn was not found.")
        return branchUpTo(conversationId, user.seq, newUserText?.let { user.id to it })
    }
}
