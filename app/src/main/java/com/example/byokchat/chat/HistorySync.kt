package com.example.byokchat.chat

import android.content.Context
import androidx.room.withTransaction
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.tools.WorkspaceFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.util.UUID


/** Whitespace-only history.md changes are not semantic edits. */
internal fun normalizeHistoryText(text: String): String =
    text.replace("\r\n", "\n").replace('\r', '\n')
        .lines().joinToString("\n") { it.trimEnd() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

/**
 * True when parsed history.md changes the intact history state:
 * message text/role/turn/error/sender/task/ghost changed, a message
 * was added, or a previously synced message was deleted. Title-only
 * and whitespace-only changes return false.
 */
internal fun isSemanticHistoryEdit(
    rows: List<MessageEntity>,
    parsed: ParsedHistory,
    syncedIds: Set<String>?,
    senderIdFor: (String?) -> String?,
): Boolean {
    val byId = rows.associateBy { it.id }
    val parsedIds = parsed.messages.map { it.id }.toSet()
    val knownTurns = (1 until parsed.nextTurn).toSet()
    for (pm in parsed.messages) {
        val existing = byId[pm.id] ?: return true
        if (existing.role != pm.role || existing.turnNo != pm.turnNo ||
            normalizeHistoryText(existing.text) != normalizeHistoryText(pm.text) ||
            existing.error != pm.error ||
            existing.sender != senderIdFor(pm.sender) ||
            existing.taskTitle != pm.taskTitle ||
            existing.ghost != pm.ghost
        ) return true
    }
    for (row in rows) {
        if (row.role != "user" && row.role != "assistant") continue
        if (row.turnNo <= 0 || row.status == "streaming") continue
        val known = if (syncedIds != null) row.id in syncedIds else row.turnNo in knownTurns
        if (known && row.id !in parsedIds) return true
    }
    return false
}

/**
 * Đồng bộ hai chiều history.md (Đợt E, phần cốt yếu của Glassbox-RCP).
 * Room vẫn là nguồn sự thật; file là "bản chiếu" có thể nhập lại.
 *
 * - Đọc khi MỞ ĐÚNG CHAT (không parse ngay khi mở app, không đợi đến lúc gửi).
 * - Sửa trong app → ghi ra file ngay (history.md trước rồi history.meta.json,
 *   verify bằng đọc lại như FPilot).
 * - App dùng HASH (SHA-256) để phát hiện file đổi và chỉ đọc khi có thay đổi;
 *   hash lưu theo session trong SharedPreferences "history_sync".
 * - App nhớ tập id tin nhắn đã đồng bộ lần cuối (cùng SharedPreferences,
 *   key "ids:<session>") để biết tin nào user xóa khỏi file (có trong tập
 *   lần trước, giờ mất khỏi file → xóa khỏi Room) và tin nào là lượt mới
 *   chưa xuất (chưa từng có trong tập → giữ nguyên). Nhờ đó xóa lượt cuối
 *   khỏi file cũng đồng bộ được, mà không xóa nhầm lượt chưa xuất.
 * - Sửa ngoài lúc model đang trả lời thì KHÔNG parse: app phát hiện bằng hash
 *   + trạng thái đang trả lời, ghi nhận lại, và báo user khi vào lại app rằng
 *   lần sửa đó không có hiệu lực (file đã bị ghi đè khi lượt trả lời xong).
 * - Xung đột khi regenerate: giữ bản sửa ngoài, hủy đáp án mới, báo lỗi
 *   (xem hasExternalChange, gọi từ ChatViewModel trước khi regenerate).
 *
 * Thiết kế hash + báo user này VƯỢT HƠN FPilot (FPilot không có hash/timestamp,
 * xung đột chỉ xử lý khi regenerate). Tov chỉ lấy format sidecar, KHÔNG mang
 * format legacy của FPilot.
 */
class HistorySync(
    context: Context,
    private val db: AppDatabase,
    private val fs: WorkspaceFs,
) {
    private val prefs = context.applicationContext.getSharedPreferences("history_sync", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())
    private val headingRx = Regex("^## T(\\d+) (user|assistant)(?: \\(([^)]+)\\))?\\s*$")

    /**
     * Khóa ghi file: các lần ghi history.md + history.meta.json (appendTurn /
     * export) chạy lần lượt, theo thứ tự, không chạy chồng lên nhau. Cần thiết
     * từ khi ChatEngine ghi file ở nền sau mỗi lượt (Đợt fix 12/11/2026 — nút
     * gửi): user có thể gửi lượt N+1 trong lúc lượt N chưa ghi xong; không có
     * khóa này thì lượt N+1 có thể đọc file cũ (thiếu lượt N) rồi ghi trước
     * lượt N, làm file lộn thứ tự. Mutex là FIFO nên các lần ghi chạy đúng
     * thứ tự yêu cầu. Chỉ khóa ĐƯỜNG GHI — đường đọc (syncOnOpen) không khóa,
     * vì đọc file dở dang thì chốt meta / lỗi parse sẽ từ chối sạch, không
     * làm hỏng Room, và lần đồng bộ sau sẽ thử lại.
     */
    private val writeMutex = Mutex()

    sealed interface SyncResult {
        /** File khớp với Room (hoặc chưa có gì để đồng bộ). */
        data object UpToDate : SyncResult
        /** Đã áp thay đổi từ file vào Room. */
        data class Imported(val changed: Int, val deleted: Int) : SyncResult
        /** Model đang trả lời nên không parse; lần sửa ngoài (nếu có) đã được ghi nhận. */
        data object SkippedWhileGenerating : SyncResult
        /** Chưa có file session nào (chat chưa gửi lần nào). */
        data object NoSessionFile : SyncResult
        /** File lỗi, Room giữ nguyên. */
        data class Failed(val error: String) : SyncResult
        /** Sửa ngoài lúc model đang trả lời đã bị ghi đè khi lượt trả lời xong. */
        data object ExternalEditDiscarded : SyncResult
    }

    private fun hashKey(conversationId: String) = "hash:$conversationId"
    private fun skippedKey(conversationId: String) = "skipped:$conversationId"

    private fun hashOf(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun storedHash(conversationId: String): String? = prefs.getString(hashKey(conversationId), null)

    private fun storeHash(conversationId: String, hash: String) {
        prefs.edit().putString(hashKey(conversationId), hash).apply()
    }

    private fun syncedIdsKey(conversationId: String) = "ids:$conversationId"

    /**
     * Tập id tin nhắn (user/assistant) đã đồng bộ lần cuối — tức là các id có
     * trong history.md ở lần sync/ghi gần nhất. Dùng để phân biệt tin user
     * xóa khỏi file (có trong tập này, giờ mất khỏi file → xóa khỏi Room)
     * với lượt mới chưa xuất (chưa từng có trong tập → giữ nguyên).
     * null = chưa từng lưu (lần sync đầu, hoặc nâng cấp từ bản cũ).
     */
    private fun storedSyncedIds(conversationId: String): Set<String>? =
        prefs.getString(syncedIdsKey(conversationId), null)?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()?.toSet()
        }

    private fun storeSyncedIds(conversationId: String, ids: Set<String>) {
        prefs.edit().putString(syncedIdsKey(conversationId), json.encodeToString(ids.toList())).apply()
    }

    /**
     * Đồng bộ khi mở một cuộc trò chuyện. Chỉ đọc file khi hash đổi so với
     * lần sync/ghi gần nhất; file lỗi thì Room giữ nguyên và trả Failed.
     */
    suspend fun syncOnOpen(conversationId: String, isGenerating: () -> Boolean): SyncResult {
        val conv = db.conversations().get(conversationId) ?: return SyncResult.UpToDate
        val mdPath = HistoryExporter.historyPath(conv)
        val metaPath = HistoryExporter.metaPath(conv)

        if (isGenerating()) {
            // Không parse lúc model đang trả lời. Chỉ ghi nhận là file đã đổi
            // (so bằng hash) để báo user khi vào lại app.
            val current = runCatching { withContext(Dispatchers.IO) { fs.readSessionText(mdPath) } }.getOrNull()
            if (current != null && hashOf(current) != storedHash(conversationId)) {
                prefs.edit().putString(skippedKey(conversationId), hashOf(current)).apply()
            }
            return SyncResult.SkippedWhileGenerating
        }

        val mdText = runCatching { withContext(Dispatchers.IO) { fs.readSessionText(mdPath) } }.getOrNull()
            ?: run {
                prefs.edit().remove(skippedKey(conversationId)).apply()
                return SyncResult.NoSessionFile
            }
        val currentHash = hashOf(mdText)

        // Đã ghi nhận sửa ngoài lúc đang trả lời?
        if (prefs.contains(skippedKey(conversationId))) {
            prefs.edit().remove(skippedKey(conversationId)).apply()
            if (currentHash == storedHash(conversationId)) {
                // File đã bị ghi đè bởi lần xuất cuối lượt → lần sửa đó thật sự
                // không có hiệu lực, báo user. Còn nếu file vẫn giữ bản sửa
                // (vd lượt bị dừng nên không xuất) thì để lần sync này áp nó.
                return SyncResult.ExternalEditDiscarded
            }
        }
        if (currentHash == storedHash(conversationId)) return SyncResult.UpToDate

        val parsed = try {
            HistoryMdParser.parseMd(mdText)
        } catch (e: HistoryParseException) {
            return SyncResult.Failed(e.message ?: "Could not read history.md.")
        }
        if (parsed.session != conversationId.take(8)) {
            return SyncResult.Failed(
                "history.md is for session \"${parsed.session}\", not this chat (${conversationId.take(8)}). The file was left unchanged.",
            )
        }
        val metaText = runCatching { withContext(Dispatchers.IO) { fs.readSessionText(metaPath) } }.getOrNull()
            ?: return SyncResult.Failed("history.meta.json is missing next to history.md. The file was left unchanged.")
        val meta = try {
            HistoryMdParser.parseMeta(metaText)
        } catch (e: HistoryParseException) {
            return SyncResult.Failed(e.message ?: "Could not read history.meta.json.")
        }
        if (meta.session != parsed.session) {
            return SyncResult.Failed(
                "history.meta.json is for session \"${meta.session}\" but history.md is for \"${parsed.session}\". The file was left unchanged.",
            )
        }
        val missing = parsed.messages.firstOrNull { it.id !in meta.messages }
        if (missing != null) {
            return SyncResult.Failed(
                "history.meta.json has no entry for message \"${missing.id}\". The file was left unchanged.",
            )
        }
        val applied = applyParsed(conversationId, parsed, meta)
        if (applied.semanticEdit) {
            // Write a new meta reflecting the reset. Room already holds
            // the reset; if this write fails, keep Room reset and record
            // the specific cause for the re-entry notice. Never restore
            // stale reasoning because the sidecar write failed.
            val metaError = runCatching {
                val convAfter = db.conversations().get(conversationId)
                    ?: throw IllegalStateException("conversation no longer exists")
                val rowsAfter = db.messages().getAll(conversationId)
                val newMeta = withContext(Dispatchers.IO) {
                    HistoryExporter.renderMeta(convAfter, rowsAfter)
                }
                withContext(Dispatchers.IO) {
                    fs.writeSessionText(HistoryExporter.metaPath(convAfter), newMeta)
                    val back = HistoryMdParser.parseMeta(
                        fs.readSessionText(HistoryExporter.metaPath(convAfter))
                    )
                    if (back.reasoning_epoch != convAfter.reasoningEpoch) {
                        throw IllegalStateException(
                            "history.meta.json verification failed: epoch ${back.reasoning_epoch} != ${convAfter.reasoningEpoch}."
                        )
                    }
                }
            }.exceptionOrNull()
            if (metaError != null) {
                val convAfter = db.conversations().get(conversationId)
                if (convAfter != null) {
                    db.conversations().setReasoningState(
                        id = conversationId,
                        epoch = convAfter.reasoningEpoch,
                        warningShown = true,
                        pendingNotice = true,
                        pendingError = metaError.message ?: metaError.javaClass.simpleName,
                    )
                }
            }
        }
        storeHash(conversationId, currentHash)
        // Ghi nhớ tập id có trong file sau lần đồng bộ này — lần sau dùng làm
        // baseline để biết tin nào bị user xóa khỏi file.
        storeSyncedIds(conversationId, parsed.messages.map { it.id }.toSet())
        return if (applied.changed == 0 && applied.deleted == 0) SyncResult.UpToDate
        else SyncResult.Imported(applied.changed, applied.deleted)
    }

    private data class AppliedCounts(val changed: Int, val deleted: Int, val semanticEdit: Boolean = false)

    /** Chữ ký suy luận của Gemini trong extra_content ({"google": {"thought_signature": ...}}). */
    private fun thoughtSignatureOf(entry: HistoryMetaMessage): String? =
        entry.extra_content?.jsonObject?.get("google")?.jsonObject
            ?.get("thought_signature")?.jsonPrimitive?.contentOrNull

    /**
     * Suy luận của provider trong extra_content (Đợt provider 12/11/2026):
     * openai {reasoning_summary, response_items}, deepseek {reasoning_content}
     * (dữ liệu cũ), custom {reasoning_content} (máy chủ tương thích).
     * Khối thinking của hãng đã bỏ (anthropic {thinking, thinking_blocks})
     * thì bỏ qua — không đọc lại, không gửi lại. Trả về (text, replayJson,
     * provider) — null khi không có suy luận của hãng nào.
     */
    private fun reasoningOf(entry: HistoryMetaMessage): Triple<String?, String?, String?>? {
        val extra = entry.extra_content?.jsonObject ?: return null
        extra["openai"]?.jsonObject?.let { o ->
            val text = o["reasoning_summary"]?.jsonPrimitive?.contentOrNull
            val replay = o["response_items"]?.toString()
            if (text != null || replay != null) return Triple(text, replay, "openai")
        }
        extra["deepseek"]?.jsonObject?.let { o ->
            val text = o["reasoning_content"]?.jsonPrimitive?.contentOrNull
            if (text != null) return Triple(text, null, "deepseek")
        }
        extra["custom"]?.jsonObject?.let { o ->
            val text = o["reasoning_content"]?.jsonPrimitive?.contentOrNull
            if (text != null) return Triple(text, null, "custom")
        }
        return null
    }

    /**
     * Áp nội dung file vào Room (một transaction).
     * - Tin trong file: có id thì cập nhật chữ/số lượt/trạng thái, chưa có thì thêm mới.
     * - Vòng tool: xóa dòng tool cũ của lượt rồi ghi lại từ meta (tool không có
     *   {"id"} trong file nên không nối được theo id).
     * - Tin trong Room mà file không còn: chỉ xóa khi file "biết" tin đó —
     *   tức là id từng có trong tập đã đồng bộ lần cuối (xem [storedSyncedIds]):
     *   tin đó có trong tập lần trước mà giờ mất khỏi file thì là user xóa,
     *   xóa khỏi Room; tin chưa từng có trong tập thì là lượt mới chưa xuất,
     *   giữ nguyên. Chưa có tập đã đồng bộ (lần sync đầu / nâng cấp từ bản
     *   cũ) thì dùng lại chốt số lượt cũ (số lượt < next_turn của file) làm
     *   mặc định an toàn. Khi xóa một tin thì dọn luôn dòng tool cùng lượt.
     * - Hàng turnNo == 0 (dữ liệu cũ) và tin streaming dở dang thì không xóa.
     */
    private suspend fun applyParsed(
        conversationId: String,
        parsed: ParsedHistory,
        meta: HistoryMeta,
    ): AppliedCounts {
        var changed = 0
        var deleted = 0
        // Tập id đã đồng bộ lần cuối (đọc TRƯỚC transaction — dùng làm
        // baseline để biết tin nào bị user xóa khỏi file). null = chưa từng lưu.
        val syncedIds = storedSyncedIds(conversationId)
        var semanticEdit = false
        db.withTransaction {
            val convBefore = db.conversations().get(conversationId)
            val epochBefore = convBefore?.reasoningEpoch ?: 0
            val rows = db.messages().getAll(conversationId)
            semanticEdit = isSemanticHistoryEdit(rows, parsed, syncedIds) { senderName ->
                senderName?.let { SubAgentStore.snapshot.byName(it)?.id ?: it }
            }
            val byId = rows.associateBy { it.id }
            val parsedById = parsed.messages.associateBy { it.id }
            val knownTurns = (1 until parsed.nextTurn).toSet()
            var maxSeq = rows.maxOfOrNull { it.seq } ?: 0
            // Lượt nhận diện theo (số lượt, ghost): lượt ghost dùng chung
            // số lượt của lượt neo nên không được gộp chung turnId với nó
            // khi nhập lại từ file — nếu không xóa/tạo lại một lượt sẽ
            // kéo theo lượt còn lại.
            val turnIds = rows.groupBy({ it.turnNo to it.ghost }, { it.turnId })
                .mapValues { (_, ids) -> ids.first() }.toMutableMap()

            for (pm in parsed.messages) {
                val entry = meta.messages.getValue(pm.id)
                val callsJson = if (pm.role == "assistant" && entry.tool_rounds.isNotEmpty()) {
                    json.encodeToString(callsSer, entry.tool_rounds.map { AiToolCall(it.id, it.name, it.args, signature = it.signature) })
                } else {
                    null
                }
                // Tên người gửi trong heading ("## Tn assistant (Research)")
                // đổi về id agent để lưu vào Room; tên lạ (sửa tay) thì giữ
                // nguyên chuỗi đó làm sender (UI vẫn hiện được tên).
                val senderId = pm.sender?.let { SubAgentStore.snapshot.byName(it)?.id ?: it }
                val existing = byId[pm.id]
                // Whitespace-only external change: keep Room text, do
                // not mark edited, do not reset reasoning.
                val effectiveText = if (existing != null &&
                    normalizeHistoryText(existing.text) == normalizeHistoryText(pm.text)
                ) existing.text else pm.text
                if (existing != null) {
                    val newStatus = if (pm.error != null) "error" else "done"
                    val newImages = if (pm.role == "user") encodeImages(entry.attachments) else existing.imagePaths
                    val newSig = thoughtSignatureOf(entry)
                    val (newRText, newRReplay, newRProvider) = reasoningOf(entry) ?: Triple(null, null, null)
                    if (existing.text != effectiveText || existing.turnNo != pm.turnNo ||
                        existing.status != newStatus || existing.error != pm.error ||
                        existing.toolCallsJson != callsJson || existing.imagePaths != newImages ||
                        existing.thoughtSignature != newSig ||
                        existing.reasoningText != newRText || existing.reasoningReplay != newRReplay ||
                        existing.reasoningProvider != newRProvider ||
                        existing.sender != senderId ||
                        existing.taskTitle != pm.taskTitle ||
                        existing.ghost != pm.ghost
                    ) {
                        db.messages().upsert(
                            existing.copy(
                                text = effectiveText,
                                turnNo = pm.turnNo,
                                status = newStatus,
                                error = pm.error,
                                toolCallsJson = callsJson,
                                imagePaths = newImages,
                                thoughtSignature = newSig,
                                reasoningText = newRText,
                                reasoningReplay = newRReplay,
                                reasoningProvider = newRProvider,
                                sender = senderId,
                                taskTitle = pm.taskTitle,
                                ghost = pm.ghost,
                                edited = if (existing.text != effectiveText) true else existing.edited,
                            ),
                        )
                        changed++
                    }
                } else {
                    val turnId = turnIds.getOrPut(pm.turnNo to pm.ghost) { UUID.randomUUID().toString() }
                    maxSeq++
                    val (rText, rReplay, rProvider) = reasoningOf(entry) ?: Triple(null, null, null)
                    db.messages().upsert(
                        MessageEntity(
                            id = pm.id,
                            conversationId = conversationId,
                            turnId = turnId,
                            turnNo = pm.turnNo,
                            seq = maxSeq,
                            role = pm.role,
                            text = pm.text,
                            sender = senderId,
                            taskTitle = pm.taskTitle,
                            ghost = pm.ghost,
                            imagePaths = if (pm.role == "user") encodeImages(entry.attachments) else "[]",
                            toolCallsJson = callsJson,
                            status = if (pm.error != null) "error" else "done",
                            error = pm.error,
                            createdAt = entry.createdAt,
                            thoughtSignature = thoughtSignatureOf(entry),
                            reasoningText = rText,
                            reasoningReplay = rReplay,
                            reasoningProvider = rProvider,
                            // A message appearing from outside is
                            // pre-reset history, whatever epoch its
                            // meta entry claims.
                            reasoningEpoch = minOf(entry.reasoning_epoch, epochBefore),
                        ),
                    )
                    changed++
                }
            }

            // Vòng tool của mọi lượt file biết: xóa dòng cũ, ghi lại từ meta.
            for (turnNo in knownTurns) {
                db.messages().deleteToolRowsOfTurn(conversationId, turnNo)
                val assistants = parsed.messages.filter { it.turnNo == turnNo && it.role == "assistant" }
                for (pm in assistants) {
                    val entry = meta.messages.getValue(pm.id)
                    // Vòng tool thuộc về lượt thật (tin ghost không có vòng
                    // tool) — tra theo (số lượt, ghost=false).
                    val turnId = turnIds[turnNo to false] ?: continue
                    val assistantEpoch = byId[pm.id]?.reasoningEpoch
                        ?: minOf(entry.reasoning_epoch, epochBefore)
                    for (round in entry.tool_rounds) {
                        maxSeq++
                        db.messages().upsert(
                            MessageEntity(
                                id = UUID.randomUUID().toString(),
                                conversationId = conversationId,
                                turnId = turnId,
                                turnNo = turnNo,
                                seq = maxSeq,
                                role = "tool",
                                text = round.result,
                                imagePaths = encodeImages(round.result_attachments),
                                toolCallId = round.id,
                                toolUid = round.uid,
                                toolName = round.name,
                                toolIsError = round.is_error,
                                approvalWaitMs = round.approval_wait_ms,
                                createdAt = round.created_at.takeIf { it > 0 }
                                    ?: System.currentTimeMillis(),
                                reasoningEpoch = assistantEpoch,
                            ),
                        )
                    }
                }
            }

            // Tin Room mất khỏi file: chỉ xóa khi file "biết" tin đó. Có tập
            // đã đồng bộ lần cuối thì theo tập đó (id từng có trong file);
            // chưa có tập thì theo số lượt như cũ (mặc định an toàn). Lượt
            // mới chưa xuất (id chưa từng có trong tập) thì giữ nguyên.
            val deletedTurns = mutableSetOf<Int>()
            for (row in rows) {
                if (row.role != "user" && row.role != "assistant") continue
                if (row.turnNo <= 0) continue
                if (row.status == "streaming") continue
                val known = if (syncedIds != null) row.id in syncedIds else row.turnNo in knownTurns
                if (!known) continue
                if (row.id !in parsedById) {
                    db.messages().deleteById(row.id)
                    deleted++
                    // Chỉ ghi nhận lượt khi tin assistant bị xóa — dòng tool
                    // gắn với lệnh gọi của tin assistant.
                    if (row.role == "assistant") deletedTurns += row.turnNo
                }
            }
            // Dọn dòng tool của các lượt mà tin assistant đã bị xóa khỏi file:
            // vòng tool ở trên chỉ dọn các lượt trong knownTurns; lượt cuối bị
            // xóa khỏi file không nằm trong đó nên dòng tool của nó sẽ thành
            // mồ côi nếu không dọn ở đây. Chỉ dọn khi không còn tin assistant
            // nào của lượt đó trong file (vd chỉ tin user bị xóa mà tin
            // assistant còn thì vòng tool đã ghi lại đúng, không được dọn).
            for (turnNo in deletedTurns) {
                if (parsed.messages.none { it.turnNo == turnNo && it.role == "assistant" }) {
                    db.messages().deleteToolRowsOfTurn(conversationId, turnNo)
                }
            }

            if (semanticEdit) {
                // Reset in Room first. Existing/imported rows keep
                // pre-reset epochs; artifacts stay for UI/log/audit.
                db.conversations().setReasoningState(
                    id = conversationId,
                    epoch = epochBefore + 1,
                    warningShown = true,
                    pendingNotice = true,
                    pendingError = convBefore?.pendingHistoryEditError,
                )
            }
            val conv = db.conversations().get(conversationId)
            // Title-only / title-whitespace changes never reset.
            if (conv != null && parsed.title.isNotBlank() &&
                parsed.title.trim() != conv.title.trim()
            ) {
                db.conversations().rename(conversationId, parsed.title.trim())
                changed++
            }
        }
        return AppliedCounts(changed, deleted, semanticEdit)
    }

    /**
     * Ghi history.md + history.meta.json cho một cuộc (ghi .md trước rồi
     * .meta.json, verify bằng đọc lại). Best-effort: trả false khi ghi lỗi
     * (vd chưa chọn thư mục, mất quyền) thay vì làm hỏng chat. Ghi xong thì
     * cập nhật hash để lần mở sau không parse lại chính file mình vừa ghi.
     */
    suspend fun export(conversationId: String): Boolean = writeMutex.withLock { exportLocked(conversationId) }

    private suspend fun exportLocked(conversationId: String): Boolean {
        return runCatching {
            val conv = db.conversations().get(conversationId) ?: return false
            val rows = db.messages().getAll(conversationId)
            // Render trên IO: dựng toàn bộ history.md + meta của một cuộc dài
            // trên luồng gọi (có thể là Main) sẽ giật (Đợt fix 12/11/2026).
            val (md, meta) = withContext(Dispatchers.IO) {
                HistoryExporter.renderHistory(conv, rows) to HistoryExporter.renderMeta(conv, rows)
            }
            withContext(Dispatchers.IO) {
                fs.writeSessionText(HistoryExporter.historyPath(conv), md)
                fs.writeSessionText(HistoryExporter.metaPath(conv), meta)
                val back = fs.readSessionText(HistoryExporter.historyPath(conv))
                if (hashOf(back) != hashOf(md)) {
                    throw IllegalStateException("history.md verification failed after writing.")
                }
            }
            storeHash(conversationId, hashOf(md))
            // File vừa ghi chứa đúng các tin này — ghi nhớ làm baseline cho
            // lần đồng bộ sau (biết tin nào bị user xóa khỏi file).
            storeSyncedIds(conversationId, HistoryExporter.exportedMessageIds(rows))
            true
        }.getOrDefault(false)
    }

    /**
     * Ghi thêm một lượt vừa xong vào cuối history.md + history.meta.json
     * (Đợt fix 12/11/2026) — thay vì ghi lại toàn bộ hai file sau mỗi lượt.
     * Chỉ dùng khi lượt vừa xong là phần đuôi mới duy nhất; mọi nghi ngờ đều
     * quay về ghi đủ ([export]) để tự sửa:
     * - file .md hiện tại phải đúng hash đã lưu (không có sửa ngoài chưa sync);
     * - file meta phải đã là JSONL v2 (file cũ v1 thì ghi đủ một lần để đổi format);
     * - lượt phải chưa có trong file (số lượt lớn nhất trong file < turnNo) —
     *   vd regenerate chạy lại cùng số lượt thì không append;
     * - lượt phải đã xong (có assistant trả lời).
     * Trả false khi không append được (người gọi ghi đủ thay thế). Ghi xong
     * thì verify bằng đọc lại cả hai file rồi mới cập nhật hash.
     */
    suspend fun appendTurn(conversationId: String, turnNo: Int): Boolean =
        writeMutex.withLock { appendTurnLocked(conversationId, turnNo) }

    private suspend fun appendTurnLocked(conversationId: String, turnNo: Int): Boolean {
        return runCatching {
            val conv = db.conversations().get(conversationId) ?: return false
            val rows = db.messages().getAll(conversationId)
            val stored = storedHash(conversationId) ?: return false
            // Chưa có tập id đã đồng bộ (nâng cấp từ bản cũ — có hash nhưng
            // chưa lưu tập id): ghi đủ một lần để lưu tập id, thay vì append
            // rồi mới phát hiện không cập nhật được tập.
            val baseIds = storedSyncedIds(conversationId) ?: return false
            val (section, metaLines) = withContext(Dispatchers.IO) {
                HistoryExporter.renderTurnSection(turnNo, rows) to
                    HistoryExporter.renderMetaLines(turnNo, rows)
            }
            val mdSection = section ?: return false
            val lines = metaLines ?: return false
            val newHash: String? = withContext(Dispatchers.IO) {
                val mdPath = HistoryExporter.historyPath(conv)
                val metaPath = HistoryExporter.metaPath(conv)
                val currentMd = fs.readSessionText(mdPath)
                if (hashOf(currentMd) != stored) return@withContext null
                if (maxTurnIn(currentMd) >= turnNo) return@withContext null
                val currentMeta = fs.readSessionText(metaPath)
                if (!isJsonlMeta(currentMeta)) return@withContext null
                // Append cannot rewrite the header. If epoch/warning/
                // notice state changed, fall back to full export so the
                // meta header reflects the reset.
                val headerLine = currentMeta.lines().firstOrNull { it.isNotBlank() }
                if (headerLine != HistoryExporter.renderMetaHeaderLine(conv)) {
                    return@withContext null
                }
                val mdAppend = if (currentMd.endsWith("\n")) mdSection else "\n$mdSection"
                val metaAppend = (if (currentMeta.endsWith("\n") || currentMeta.isEmpty()) "" else "\n") +
                    lines.joinToString("\n", postfix = "\n")
                fs.appendSessionText(mdPath, mdAppend)
                fs.appendSessionText(metaPath, metaAppend)
                // Verify: đọc lại cả hai file. Md phải đúng hash mong đợi
                // (nội dung cũ + đúng phần vừa append); meta phải parse được
                // và chứa đủ các tin của lượt vừa append.
                val backMd = fs.readSessionText(mdPath)
                if (hashOf(backMd) != hashOf(currentMd + mdAppend)) {
                    throw IllegalStateException("history.md verification failed after appending.")
                }
                val backMeta = HistoryMdParser.parseMeta(fs.readSessionText(metaPath))
                val expectedIds = lines.map {
                    json.decodeFromString(HistoryMetaEntry.serializer(), it).id
                }
                if (!expectedIds.all { it in backMeta.messages }) {
                    throw IllegalStateException("history.meta.json verification failed after appending.")
                }
                hashOf(backMd)
            }
            val hash = newHash ?: return false
            storeHash(conversationId, hash)
            // File sau append = file cũ + lượt mới: tập đã đồng bộ = tập cũ
            // + id các tin của lượt vừa append (id trong các dòng meta vừa ghi
            // trùng đúng với id trong phần .md vừa append).
            val appendedIds = lines.map { json.decodeFromString(HistoryMetaEntry.serializer(), it).id }.toSet()
            storeSyncedIds(conversationId, baseIds + appendedIds)
            true
        }.getOrDefault(false)
    }

    /**
     * Tách nhánh history khi regenerate (quyết định 15/11/2026): tạo file
     * history_(NN).md + history.meta_(NN).json mới chứa toàn bộ từ đầu đến
     * vị trí regenerate (Room lúc này chỉ còn phần prefix — prepareRegenerateHere
     * đã xóa đáp án cũ + các lượt sau), để bản cũ còn nguyên trong file cũ
     * thay vì bị ghi đè. Trả true khi đã tách; false khi không cần tách
     * (file hiện tại chưa chứa lượt đó, chưa có file session) hoặc tách lỗi
     * (best-effort — người gọi vẫn regenerate như cũ, file sẽ lệch như trước
     * chứ chat không hỏng). Chạy trong writeMutex để không đụng lần ghi khác.
     *
     * Chỉ tách khi file hiện tại thật sự chứa lượt đang tạo lại — tức là có
     * bản cũ để giữ. Nội dung file mới dựng từ Room (nguồn sự thật), không
     * copy từ file cũ: sửa ngoài đã đồng bộ thì đã nằm trong Room; sửa ngoài
     * chưa đồng bộ thì regenerate đã bị chặn trước đó (xem hasExternalChange).
     * Lượt đang tạo lại chưa xong nên không có trong file mới; lượt mới xong
     * sẽ append vào đó (số lượt lớn nhất trong file mới < số lượt đó).
     */
    suspend fun forkHistory(conversationId: String, turnId: String): Boolean =
        writeMutex.withLock { forkHistoryLocked(conversationId, turnId) }

    private suspend fun forkHistoryLocked(conversationId: String, turnId: String): Boolean {
        return runCatching {
            val conv = db.conversations().get(conversationId) ?: return false
            val rows = db.messages().getAll(conversationId)
            // Số lượt đang tạo lại (tin user của lượt vẫn còn trong Room sau
            // prepareRegenerateHere; không thấy thì không có gì để tách).
            val turnNo = rows.firstOrNull { it.turnId == turnId && it.role == "user" }?.turnNo ?: return false
            // File hiện tại có chứa lượt đó không — không thì không có bản cũ
            // để giữ, lượt mới sẽ append bình thường vào file hiện tại.
            val currentMd = runCatching {
                withContext(Dispatchers.IO) { fs.readSessionText(HistoryExporter.historyPath(conv)) }
            }.getOrNull() ?: return false
            if (maxTurnIn(currentMd) < turnNo) return false
            val newBranch = conv.historyBranch + 1
            val forked = conv.copy(historyBranch = newBranch)
            // Dựng từ Room: chỉ các lượt đã xong — lượt đang tạo lại chưa xong
            // nên không có trong file mới; lượt mới xong sẽ append vào đó.
            val (md, meta) = withContext(Dispatchers.IO) {
                HistoryExporter.renderHistory(conv, rows) to HistoryExporter.renderMeta(conv, rows)
            }
            withContext(Dispatchers.IO) {
                fs.writeSessionText(HistoryExporter.historyPath(forked), md)
                fs.writeSessionText(HistoryExporter.metaPath(forked), meta)
                val back = fs.readSessionText(HistoryExporter.historyPath(forked))
                if (hashOf(back) != hashOf(md)) {
                    throw IllegalStateException("history fork verification failed after writing.")
                }
            }
            // Chỉ chuyển con trỏ sang nhánh mới khi file mới đã ghi xong và
            // verify đúng — file cũ vẫn là bản hiện tại nếu bước nào lỗi.
            db.conversations().setHistoryBranch(conversationId, newBranch)
            storeHash(conversationId, hashOf(md))
            storeSyncedIds(conversationId, HistoryExporter.exportedMessageIds(rows))
            true
        }.getOrDefault(false)
    }

    /** Số lượt lớn nhất có trong history.md (quét heading "## Tn ..."). */
    private fun maxTurnIn(md: String): Int {
        var max = 0
        for (line in md.lines()) {
            val m = headingRx.matchEntire(line.trim()) ?: continue
            max = maxOf(max, m.groupValues[1].toInt())
        }
        return max
    }

    /** File meta đã là JSONL v2 chưa (dòng đầu là header, không có "messages"). */
    private fun isJsonlMeta(text: String): Boolean {
        val first = text.lines().firstOrNull { it.isNotBlank() } ?: return false
        val obj = runCatching { json.parseToJsonElement(first).jsonObject }.getOrNull() ?: return false
        return obj["version"]?.jsonPrimitive?.intOrNull == 2 && "messages" !in obj
    }

    /**
     * Tạo thư mục session ở lần gửi đầu tiên (như FPilot): nếu chưa có file
     * session thì xuất trạng thái hiện tại của Room (chỉ gồm các lượt đã xong).
     * Đã có file thì không làm gì.
     */
    suspend fun ensureSession(conversationId: String) {
        val conv = db.conversations().get(conversationId) ?: return
        val exists = runCatching {
            withContext(Dispatchers.IO) { fs.sessionExists(HistoryExporter.historyPath(conv)) }
        }.getOrDefault(false)
        if (!exists) export(conversationId)
    }

    /**
     * File có đổi ngoài app kể từ lần sync/ghi gần nhất không — dùng để chặn
     * regenerate khi xung đột (giữ bản sửa ngoài, hủy đáp án mới). Chưa có
     * baseline (chưa sync/ghi lần nào) thì coi như không đổi.
     */
    suspend fun hasExternalChange(conversationId: String): Boolean {
        val conv = db.conversations().get(conversationId) ?: return false
        val stored = storedHash(conversationId) ?: return false
        val current = runCatching {
            withContext(Dispatchers.IO) { fs.readSessionText(HistoryExporter.historyPath(conv)) }
        }.getOrNull() ?: return false
        return hashOf(current) != stored
    }
}
