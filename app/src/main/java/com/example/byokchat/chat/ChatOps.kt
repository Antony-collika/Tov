package com.example.byokchat.chat

import androidx.room.withTransaction
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageEntity
import java.util.UUID

data class BranchResult(val conversationId: String, val turnMap: Map<String, String>)

/**
 * Which operations actually change the remaining model-visible history.
 * Plain regenerate/retry only truncates after an unchanged question, and
 * deleting the tail only truncates the end; neither makes retained
 * reasoning contradict the remaining Q&A, so neither resets the epoch.
 */
internal object HistoryEditPolicy {
    fun regenerateResetsReasoning(oldUserText: String, newUserText: String?): Boolean =
        newUserText != null && preserveFileBlocks(oldUserText, newUserText) != oldUserText

    fun deleteResetsReasoning(deletedTurnMaxSeq: Long, conversationMaxSeq: Long): Boolean =
        deletedTurnMaxSeq < conversationMaxSeq
}

/** Các thao tác sửa / xóa / tạo lại / rẽ nhánh tin nhắn. */
class ChatOps(private val db: AppDatabase) {

    /**
     * History-edit reset (14/12/2026): increment the conversation
     * reasoning epoch. Every row created before this moment keeps its
     * old epoch, so request assembly cuts its reasoning/finished tool
     * rounds while retaining Q&A text, UI work parts and logs. Rows
     * created after carry the new epoch and resend normally until the
     * next editing event. Returns the new epoch.
     */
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
            // Edited row keeps its creation epoch: it is pre-reset
            // history, so its old reasoning/tool rounds are cut while
            // the edited Q&A text is sent.
            db.messages().upsert(m.copy(text = text, edited = true))
            resetReasoningEpoch(m.conversationId)
            db.conversations().touch(m.conversationId, System.currentTimeMillis())
        }
    }

    /** Xóa cả lượt; trả về các dòng đã xóa để có thể Hoàn tác. */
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
            // Middle deletion changes the remaining reality and resets.
            // Tail deletion only truncates the end; retained reasoning
            // still matches the retained prefix, so it stays.
            if (resets) resetReasoningEpoch(conversationId)
        }
        return rows
    }

    /**
     * Chèn một ghost turn (08/12/2026, Duy) ngay sau lượt [anchorTurnId]:
     * một lượt ảo do user tự viết (không qua hỏi-đáp với model), để chèn
     * một ý vào lịch sử dưới dạng Assistant đã đồng ý/nói ra — nhất là
     * chèn vào quá khứ. Một trong hai ô được trống, nhưng ít nhất một ô
     * phải có nội dung (UI kiểm tra trước khi gọi). Lượt ghost dùng chung
     * số lượt của lượt neo để không đổi số các lượt sau; cờ ghost phân
     * biệt nó với lượt thật. Trả về turnId mới, null khi không thấy lượt
     * neo hoặc cả hai ô đều trống.
     */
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
            // Ghost insertion changes intact history: reset first,
            // then ghost rows carry the new epoch (they have no
            // reasoning/tool rounds; their Q&A text is sent).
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
        // Undo restores rows with their original epoch. After a middle
        // delete the epoch already reset, so restored reasoning stays
        // cut; after a tail delete there was no reset, so restored
        // reasoning remains valid. No second reset either way.
        if (rows.isNotEmpty()) db.messages().upsertAll(rows)
    }

    /** Số lượt nằm phía sau lượt này. */
    suspend fun laterTurnCount(conversationId: String, turnId: String): Int {
        val turnMax = db.messages().maxSeqOfTurn(conversationId, turnId) ?: return 0
        return db.messages().countTurnsAfter(conversationId, turnMax)
    }

    /** Chuẩn bị tạo lại ngay trong cuộc hiện tại: xóa mọi thứ sau tin nhắn của bạn (câu trả lời cũ + các lượt sau). */
    suspend fun prepareRegenerateHere(conversationId: String, turnId: String, newUserText: String?) {
        db.withTransaction {
            val user = db.messages().getTurn(conversationId, turnId).firstOrNull { it.role == "user" }
                ?: return@withTransaction
            db.messages().deleteAfter(conversationId, user.seq)
            // Sửa tin user: thay nội dung rồi ghi đè, giữ lại các khối file
            // đính kèm (editor chỉ hiện phần chữ — 08/12/2026, Duy).
            val questionChanged = HistoryEditPolicy.regenerateResetsReasoning(user.text, newUserText)
            if (questionChanged && newUserText != null) {
                val merged = preserveFileBlocks(user.text, newUserText)
                db.messages().upsert(user.copy(text = merged, edited = true))
            }
            // Plain regenerate/retry leaves the remaining prefix intact,
            // so retained reasoning still matches it. Only an actual
            // question edit changes that reality and resets the epoch.
            if (questionChanged) resetReasoningEpoch(conversationId)
            db.conversations().touch(conversationId, System.currentTimeMillis())
        }
    }

    /**
     * Tạo cuộc mới, sao chép từ đầu đến hết dòng có seq = lastSeq (kể cả ảnh đính kèm).
     * Cuộc gốc giữ nguyên. overrideUser = (id tin nhắn của bạn, nội dung mới) nếu cần sửa bản sao.
     */
    suspend fun branchUpTo(conversationId: String, lastSeq: Long, overrideUser: Pair<String, String>? = null): BranchResult {
        val conv = db.conversations().get(conversationId) ?: throw IllegalStateException("Conversation not found.")
        val rows = db.messages().getAll(conversationId).filter { it.seq <= lastSeq }
        val newId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val baseTitle = conv.title.removeSuffix(" (branch)").removeSuffix(" (nhánh)")
        // A plain branch copies the source intact/reset state exactly:
        // same epoch, copied rows keep their epochs, no stale reasoning
        // resurrects and intact reasoning is not needlessly cut. A
        // branch that overrides the user text is an editing event in
        // the branch only, so its epoch advances by one. Pending
        // external-edit notice/error belongs to the source session and
        // is not duplicated into the branch.
        val overrideChangesText = overrideUser != null && rows.any { r ->
            r.id == overrideUser.first &&
                preserveFileBlocks(r.text, overrideUser.second) != r.text
        }
        db.conversations().insert(
            // Thư mục session mới bắt đầu từ nhánh history 0 (file history.md
            // gốc) — nhánh của cuộc gốc chỉ có nghĩa trong thư mục của nó.
            conv.copy(
                id = newId, title = "$baseTitle (branch)", createdAt = now, updatedAt = now,
                parentId = conv.id, pinned = false, historyBranch = 0,
                reasoningEpoch = conv.reasoningEpoch + if (overrideChangesText) 1 else 0,
                historyEditWarningShown = conv.historyEditWarningShown || overrideChangesText,
                // Plain branch copies the switch. An override branch was
                // explicitly edited, so editing is enabled there too.
                historyEditingEnabled = conv.historyEditingEnabled || overrideChangesText,
                pendingHistoryEditNotice = false,
                pendingHistoryEditError = null,
            )
        )
        val turnMap = rows.map { it.turnId }.distinct().associateWith { UUID.randomUUID().toString() }
        val copied = rows.map { r ->
            var m = r.copy(id = UUID.randomUUID().toString(), conversationId = newId, turnId = turnMap.getValue(r.turnId))
            // Tin user trong bản sao: sửa nội dung mới nếu có, giữ lại các
            // khối file đính kèm (08/12/2026, Duy).
            if (overrideUser != null && r.id == overrideUser.first) {
                val merged = preserveFileBlocks(r.text, overrideUser.second)
                if (merged != r.text) m = m.copy(text = merged, edited = true)
            }
            m
        }
        db.messages().upsertAll(copied)
        return BranchResult(newId, turnMap)
    }

    /** Branch từ một tin nhắn (dùng cho menu của AI hoặc của bạn). Nếu là tin AI có công cụ thì lấy luôn kết quả công cụ đi kèm. */
    suspend fun branchAt(conversationId: String, messageId: String): BranchResult {
        val all = db.messages().getAll(conversationId)
        val row = all.firstOrNull { it.id == messageId } ?: throw IllegalStateException("Message not found.")
        var last = row.seq
        for (r in all.filter { it.seq > row.seq }) {
            if (r.turnId == row.turnId && r.role == "tool") last = r.seq else break
        }
        return branchUpTo(conversationId, last)
    }

    /** Tạo lại ở cuộc mới: sao chép đến hết tin nhắn của bạn ở lượt đó (có thể kèm nội dung sửa). */
    suspend fun branchForRegenerate(conversationId: String, turnId: String, newUserText: String?): BranchResult {
        val user = db.messages().getAll(conversationId).firstOrNull { it.turnId == turnId && it.role == "user" }
            ?: throw IllegalStateException("Your message for this turn was not found.")
        return branchUpTo(conversationId, user.seq, newUserText?.let { user.id to it })
    }
}
