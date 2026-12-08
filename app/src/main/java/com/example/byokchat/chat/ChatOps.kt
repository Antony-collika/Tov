package com.example.byokchat.chat

import androidx.room.withTransaction
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageEntity
import java.util.UUID

data class BranchResult(val conversationId: String, val turnMap: Map<String, String>)

/** Các thao tác sửa / xóa / tạo lại / rẽ nhánh tin nhắn. */
class ChatOps(private val db: AppDatabase) {

    suspend fun editMessage(id: String, text: String) {
        val m = db.messages().get(id) ?: return
        if (m.text == text) return
        db.messages().upsert(m.copy(text = text, edited = true))
        db.conversations().touch(m.conversationId, System.currentTimeMillis())
    }

    /** Xóa cả lượt; trả về các dòng đã xóa để có thể Hoàn tác. */
    suspend fun deleteTurn(conversationId: String, turnId: String): List<MessageEntity> {
        val rows = db.messages().getTurn(conversationId, turnId)
        db.messages().deleteTurn(turnId)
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
            )
        }
        db.withTransaction {
            db.messages().shiftSeqAfter(conversationId, anchorMaxSeq, parts.size.toLong())
            db.messages().upsertAll(rows)
            db.conversations().touch(conversationId, now)
        }
        return newTurnId
    }

    suspend fun restore(rows: List<MessageEntity>) {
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
            if (newUserText != null) {
                val merged = preserveFileBlocks(user.text, newUserText)
                if (merged != user.text) {
                    db.messages().upsert(user.copy(text = merged, edited = true))
                }
            }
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
        db.conversations().insert(
            // Thư mục session mới bắt đầu từ nhánh history 0 (file history.md
            // gốc) — nhánh của cuộc gốc chỉ có nghĩa trong thư mục của nó.
            conv.copy(id = newId, title = "$baseTitle (branch)", createdAt = now, updatedAt = now, parentId = conv.id, pinned = false, historyBranch = 0)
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
