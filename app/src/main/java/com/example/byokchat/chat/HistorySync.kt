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

internal fun normalizeHistoryText(text: String): String =
    text.replace("\r\n", "\n").replace('\r', '\n')
        .lines().joinToString("\n") { it.trimEnd() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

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

internal fun externalGhostAddition(rows: List<MessageEntity>, parsed: ParsedHistory): Boolean {
    val byId = rows.associateBy { it.id }
    return parsed.messages.any { it.ghost && byId[it.id]?.ghost != true }
}

internal fun externalEditOverwrittenWhenEditOff(editingEnabled: Boolean, historyChanged: Boolean): Boolean =
    historyChanged && !editingEnabled

class HistorySync(
    context: Context,
    private val db: AppDatabase,
    private val fs: WorkspaceFs,
    private val historyEditingEnabled: () -> Boolean = { true },
) {
    private val prefs = context.applicationContext.getSharedPreferences("history_sync", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())
    private val headingRx = Regex("^## T(\\d+) (user|assistant)(?: \\(([^)]+)\\))?\\s*$")

    private val writeMutex = Mutex()

    sealed interface SyncResult {
        data object UpToDate : SyncResult
        data class Imported(
            val changed: Int,
            val deleted: Int,
            val metaOverwritten: Boolean = false,
            val historyDiscarded: Boolean = false,
        ) : SyncResult
        data object SkippedWhileGenerating : SyncResult
        data object NoSessionFile : SyncResult
        data class Failed(
            val error: String,
            val metaOverwritten: Boolean = false,
            val historyDiscarded: Boolean = false,
        ) : SyncResult
        data class ExternalEditDiscarded(
            val metaOverwritten: Boolean = false,
        ) : SyncResult
        data class EditOffOverwritten(
            val metaOverwritten: Boolean = false,
            val historyDiscarded: Boolean = false,
        ) : SyncResult
        data object MetaEditOverwritten : SyncResult
    }

    private fun hashKey(conversationId: String) = "hash:$conversationId"
    private fun metaHashKey(conversationId: String) = "meta-hash:$conversationId"
    private fun metaNoticeKey(conversationId: String) = "meta-notice:$conversationId"
    private fun historyNoticeKey(conversationId: String) = "history-notice:$conversationId"
    private fun editOffNoticeKey(conversationId: String) = "edit-off-notice:$conversationId"

    fun clearEditOffNotice(conversationId: String) {
        prefs.edit().remove(editOffNoticeKey(conversationId)).apply()
    }
    private fun skippedKey(conversationId: String) = "skipped:$conversationId"

    private fun hashOf(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun storedHash(conversationId: String): String? = prefs.getString(hashKey(conversationId), null)

    private fun storeHash(conversationId: String, hash: String) {
        prefs.edit().putString(hashKey(conversationId), hash).apply()
    }

    private fun storedMetaHash(conversationId: String): String? =
        prefs.getString(metaHashKey(conversationId), null)

    private fun storeMetaHash(conversationId: String, hash: String) {
        prefs.edit().putString(metaHashKey(conversationId), hash).apply()
    }

    private fun storeMetaTextHash(conversationId: String, meta: String) {
        storeMetaHash(conversationId, hashOf(meta))
    }

    private fun markMetaNotice(conversationId: String) {
        prefs.edit().putBoolean(metaNoticeKey(conversationId), true).apply()
    }

    private fun consumeMetaNotice(conversationId: String): Boolean {
        val pending = prefs.getBoolean(metaNoticeKey(conversationId), false)
        if (pending) prefs.edit().remove(metaNoticeKey(conversationId)).apply()
        return pending
    }

    private fun markHistoryNotice(conversationId: String) {
        prefs.edit().putBoolean(historyNoticeKey(conversationId), true).apply()
    }

    private fun consumeHistoryNotice(conversationId: String): Boolean {
        val pending = prefs.getBoolean(historyNoticeKey(conversationId), false)
        if (pending) prefs.edit().remove(historyNoticeKey(conversationId)).apply()
        return pending
    }

    private suspend fun overwriteEditedMeta(conversationId: String): Boolean {
        val conv = db.conversations().get(conversationId) ?: return false
        val metaPath = HistoryExporter.metaPath(conv)
        val current = runCatching {
            withContext(Dispatchers.IO) { fs.readSessionText(metaPath) }
        }.getOrNull()
        val stored = storedMetaHash(conversationId)
        if (current != null && stored != null && hashOf(current) == stored) return false
        val rows = db.messages().getAll(conversationId)
        val rendered = withContext(Dispatchers.IO) { HistoryExporter.renderMeta(conv, rows) }
        if (current == rendered) {
            storeMetaTextHash(conversationId, rendered)
            return false
        }
        withContext(Dispatchers.IO) { fs.writeSessionText(metaPath, rendered) }
        storeMetaTextHash(conversationId, rendered)
        return true
    }

    private suspend fun metaEditedBeforeOverwrite(conversationId: String, metaPath: String): Boolean {
        val stored = storedMetaHash(conversationId) ?: return false
        val current = runCatching {
            withContext(Dispatchers.IO) { fs.readSessionText(metaPath) }
        }.getOrNull() ?: return true
        return hashOf(current) != stored
    }

    private suspend fun historyEditedBeforeOverwrite(conversationId: String, mdPath: String): Boolean {
        val stored = storedHash(conversationId) ?: return false
        val current = runCatching {
            withContext(Dispatchers.IO) { fs.readSessionText(mdPath) }
        }.getOrNull() ?: return false
        return hashOf(current) != stored
    }

    private fun syncedIdsKey(conversationId: String) = "ids:$conversationId"

    private fun storedSyncedIds(conversationId: String): Set<String>? =
        prefs.getString(syncedIdsKey(conversationId), null)?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()?.toSet()
        }

    private fun storeSyncedIds(conversationId: String, ids: Set<String>) {
        prefs.edit().putString(syncedIdsKey(conversationId), json.encodeToString(ids.toList())).apply()
    }

    suspend fun syncOnOpen(conversationId: String, isGenerating: () -> Boolean): SyncResult =
        writeMutex.withLock { syncOnOpenLocked(conversationId, isGenerating) }

    private suspend fun syncOnOpenLocked(conversationId: String, isGenerating: () -> Boolean): SyncResult {
        val conv = db.conversations().get(conversationId) ?: return SyncResult.UpToDate
        val mdPath = HistoryExporter.historyPath(conv)
        val metaPath = HistoryExporter.metaPath(conv)

        if (isGenerating()) {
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
        val pendingMetaNotice = consumeMetaNotice(conversationId)
        val historyDiscarded = consumeHistoryNotice(conversationId)
        val metaOverwritten = try {
            val overwrittenNow = overwriteEditedMeta(conversationId)
            pendingMetaNotice || overwrittenNow
        } catch (e: Exception) {
            return SyncResult.Failed(
                "history.meta.json cannot be edited. It could not be overwritten: ${e.message ?: e.javaClass.simpleName}",
                pendingMetaNotice,
                historyDiscarded,
            )
        }

        if (prefs.contains(skippedKey(conversationId))) {
            prefs.edit().remove(skippedKey(conversationId)).apply()
            if (currentHash == storedHash(conversationId)) {
                return SyncResult.ExternalEditDiscarded(metaOverwritten)
            }
        }
        if (!historyEditingEnabled() && currentHash == storedHash(conversationId) &&
            prefs.getBoolean(editOffNoticeKey(conversationId), false)
        ) {
            return SyncResult.EditOffOverwritten(metaOverwritten, historyDiscarded)
        }
        if (externalEditOverwrittenWhenEditOff(historyEditingEnabled(), currentHash != storedHash(conversationId))) {
            val overwriteError = overwriteHistoryFromDbLocked(conversationId)
            if (overwriteError != null) {
                return SyncResult.Failed(
                    "Edit history is off, but history.md could not be overwritten from the app: $overwriteError",
                    metaOverwritten,
                    historyDiscarded,
                )
            }
            prefs.edit().putBoolean(editOffNoticeKey(conversationId), true).apply()
            return SyncResult.EditOffOverwritten(metaOverwritten, historyDiscarded)
        }
        if (currentHash == storedHash(conversationId)) {
            return when {
                historyDiscarded -> SyncResult.ExternalEditDiscarded(metaOverwritten)
                metaOverwritten -> SyncResult.MetaEditOverwritten
                else -> SyncResult.UpToDate
            }
        }

        val parsed = try {
            HistoryMdParser.parseMd(mdText)
        } catch (e: HistoryParseException) {
            return SyncResult.Failed(e.message ?: "Could not read history.md.", metaOverwritten, historyDiscarded)
        }
        if (parsed.session != conversationId.take(8)) {
            return SyncResult.Failed(
                "history.md is for session \"${parsed.session}\", not this chat (${conversationId.take(8)}). The file was left unchanged.",
                metaOverwritten,
                historyDiscarded,
            )
        }
        val metaText = runCatching { withContext(Dispatchers.IO) { fs.readSessionText(metaPath) } }.getOrNull()
            ?: return SyncResult.Failed("history.meta.json is missing next to history.md. The file was left unchanged.", metaOverwritten, historyDiscarded)
        val meta = try {
            HistoryMdParser.parseMeta(metaText)
        } catch (e: HistoryParseException) {
            return SyncResult.Failed(e.message ?: "Could not read history.meta.json.", metaOverwritten, historyDiscarded)
        }
        if (meta.session != parsed.session) {
            return SyncResult.Failed(
                "history.meta.json is for session \"${meta.session}\" but history.md is for \"${parsed.session}\". The file was left unchanged.",
                metaOverwritten,
                historyDiscarded,
            )
        }
        if (externalGhostAddition(db.messages().getAll(conversationId), parsed)) {
            return SyncResult.Failed(
                "Ghost turns can only be added in the app. The file was left unchanged.",
                metaOverwritten,
                historyDiscarded,
            )
        }
        val missing = parsed.messages.firstOrNull { it.id !in meta.messages }
        if (missing != null) {
            return SyncResult.Failed(
                "history.meta.json has no entry for message \"${missing.id}\". The file was left unchanged.",
                metaOverwritten,
                historyDiscarded,
            )
        }
        val applied = applyParsed(conversationId, parsed, meta)
        if (applied.semanticEdit) {
            val metaError = runCatching {
                val convAfter = db.conversations().get(conversationId)
                    ?: throw IllegalStateException("conversation no longer exists")
                val rowsAfter = db.messages().getAll(conversationId)
                val newMeta = withContext(Dispatchers.IO) {
                    HistoryExporter.renderMeta(convAfter, rowsAfter)
                }
                withContext(Dispatchers.IO) {
                    fs.writeSessionText(HistoryExporter.metaPath(convAfter), newMeta)
                    storeMetaTextHash(conversationId, newMeta)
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
        storeSyncedIds(conversationId, parsed.messages.map { it.id }.toSet())
        return if (applied.changed == 0 && applied.deleted == 0) {
            when {
                historyDiscarded -> SyncResult.ExternalEditDiscarded(metaOverwritten)
                metaOverwritten -> SyncResult.MetaEditOverwritten
                else -> SyncResult.UpToDate
            }
        } else {
            SyncResult.Imported(applied.changed, applied.deleted, metaOverwritten, historyDiscarded)
        }
    }

    private data class AppliedCounts(val changed: Int, val deleted: Int, val semanticEdit: Boolean = false)

    private fun thoughtSignatureOf(entry: HistoryMetaMessage): String? =
        entry.extra_content?.jsonObject?.get("google")?.jsonObject
            ?.get("thought_signature")?.jsonPrimitive?.contentOrNull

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

    private suspend fun applyParsed(
        conversationId: String,
        parsed: ParsedHistory,
        meta: HistoryMeta,
    ): AppliedCounts {
        var changed = 0
        var deleted = 0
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
            val turnIds = rows.groupBy({ it.turnNo to it.ghost }, { it.turnId })
                .mapValues { (_, ids) -> ids.first() }.toMutableMap()

            for (pm in parsed.messages) {
                val entry = meta.messages.getValue(pm.id)
                val callsJson = if (pm.role == "assistant" && entry.tool_rounds.isNotEmpty()) {
                    json.encodeToString(callsSer, entry.tool_rounds.map { AiToolCall(it.id, it.name, it.args, signature = it.signature) })
                } else {
                    null
                }
                val senderId = pm.sender?.let { SubAgentStore.snapshot.byName(it)?.id ?: it }
                val existing = byId[pm.id]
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
                            reasoningEpoch = minOf(entry.reasoning_epoch, epochBefore),
                        ),
                    )
                    changed++
                }
            }

            for (turnNo in knownTurns) {
                db.messages().deleteToolRowsOfTurn(conversationId, turnNo)
                val assistants = parsed.messages.filter { it.turnNo == turnNo && it.role == "assistant" }
                for (pm in assistants) {
                    val entry = meta.messages.getValue(pm.id)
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

            val deletedTurns = mutableSetOf<Int>()
            for (row in rows) {
                if (row.role != "user" && row.role != "assistant") continue
                if (row.status == "streaming") continue
                val known = if (syncedIds != null) row.id in syncedIds else row.turnNo in knownTurns
                if (!known) continue
                if (row.id !in parsedById) {
                    db.messages().deleteById(row.id)
                    deleted++
                    if (row.role == "assistant") deletedTurns += row.turnNo
                }
            }
            for (turnNo in deletedTurns) {
                if (parsed.messages.none { it.turnNo == turnNo && it.role == "assistant" }) {
                    db.messages().deleteToolRowsOfTurn(conversationId, turnNo)
                }
            }

            if (semanticEdit) {
                db.conversations().setReasoningState(
                    id = conversationId,
                    epoch = epochBefore + 1,
                    warningShown = true,
                    pendingNotice = true,
                    pendingError = convBefore?.pendingHistoryEditError,
                )
            }
            val conv = db.conversations().get(conversationId)
            if (conv != null && parsed.title.isNotBlank() &&
                parsed.title.trim() != conv.title.trim()
            ) {
                db.conversations().rename(conversationId, parsed.title.trim())
                changed++
            }
        }
        return AppliedCounts(changed, deleted, semanticEdit)
    }

    suspend fun export(conversationId: String): Boolean = writeMutex.withLock { exportLocked(conversationId) }

    private suspend fun overwriteHistoryFromDbLocked(conversationId: String): String? {
        return runCatching {
            val conv = db.conversations().get(conversationId)
                ?: throw IllegalStateException("conversation no longer exists")
            val rows = db.messages().getAll(conversationId)
            val (md, meta) = withContext(Dispatchers.IO) {
                HistoryExporter.renderHistory(conv, rows) to HistoryExporter.renderMeta(conv, rows)
            }
            withContext(Dispatchers.IO) {
                fs.writeSessionText(HistoryExporter.metaPath(conv), meta)
                fs.writeSessionText(HistoryExporter.historyPath(conv), md)
                val back = fs.readSessionText(HistoryExporter.historyPath(conv))
                if (hashOf(back) != hashOf(md)) {
                    throw IllegalStateException("history.md verification failed after writing.")
                }
            }
            storeHash(conversationId, hashOf(md))
            storeMetaTextHash(conversationId, meta)
            storeSyncedIds(conversationId, HistoryExporter.exportedMessageIds(rows))
            null
        }.getOrElse { it.message ?: it.javaClass.simpleName }
    }

    private suspend fun exportLocked(conversationId: String): Boolean {
        return runCatching {
            val conv = db.conversations().get(conversationId) ?: return false
            val metaEdited = metaEditedBeforeOverwrite(conversationId, HistoryExporter.metaPath(conv))
            val historyEdited = historyEditedBeforeOverwrite(conversationId, HistoryExporter.historyPath(conv))
            if (overwriteHistoryFromDbLocked(conversationId) != null) return false
            if (metaEdited) markMetaNotice(conversationId)
            if (historyEdited) markHistoryNotice(conversationId)
            true
        }.getOrDefault(false)
    }

    suspend fun appendTurn(conversationId: String, turnNo: Int): Boolean =
        writeMutex.withLock { appendTurnLocked(conversationId, turnNo) }

    private suspend fun appendTurnLocked(conversationId: String, turnNo: Int): Boolean {
        return runCatching {
            val conv = db.conversations().get(conversationId)
                ?: throw IllegalStateException("conversation no longer exists")
            val rows = db.messages().getAll(conversationId)
            val stored = storedHash(conversationId) ?: return false
            val baseIds = storedSyncedIds(conversationId) ?: return false
            val (section, metaLines) = withContext(Dispatchers.IO) {
                HistoryExporter.renderTurnSection(turnNo, rows) to
                    HistoryExporter.renderMetaLines(turnNo, rows)
            }
            val mdSection = section ?: return false
            val lines = metaLines ?: return false
            val appended: Pair<String, String>? = withContext(Dispatchers.IO) {
                val mdPath = HistoryExporter.historyPath(conv)
                val metaPath = HistoryExporter.metaPath(conv)
                val currentMd = fs.readSessionText(mdPath)
                if (hashOf(currentMd) != stored) return@withContext null
                if (maxTurnIn(currentMd) >= turnNo) return@withContext null
                val currentMeta = fs.readSessionText(metaPath)
                val storedMeta = storedMetaHash(conversationId)
                if (storedMeta == null || hashOf(currentMeta) != storedMeta) {
                    return@withContext null
                }
                if (!isJsonlMeta(currentMeta)) return@withContext null
                val headerLine = currentMeta.lines().firstOrNull { it.isNotBlank() }
                if (headerLine != HistoryExporter.renderMetaHeaderLine(conv)) {
                    return@withContext null
                }
                val mdAppend = if (currentMd.endsWith("\n")) mdSection else "\n$mdSection"
                val metaAppend = (if (currentMeta.endsWith("\n") || currentMeta.isEmpty()) "" else "\n") +
                    lines.joinToString("\n", postfix = "\n")
                fs.appendSessionText(mdPath, mdAppend)
                fs.appendSessionText(metaPath, metaAppend)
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
                hashOf(backMd) to fs.readSessionText(metaPath)
            }
            val (hash, appendedMeta) = appended ?: return false
            storeHash(conversationId, hash)
            storeMetaTextHash(conversationId, appendedMeta)
            val appendedIds = lines.map { json.decodeFromString(HistoryMetaEntry.serializer(), it).id }.toSet()
            storeSyncedIds(conversationId, baseIds + appendedIds)
            true
        }.getOrDefault(false)
    }

    suspend fun forkHistory(conversationId: String, turnId: String): Boolean =
        writeMutex.withLock { forkHistoryLocked(conversationId, turnId) }

    private suspend fun forkHistoryLocked(conversationId: String, turnId: String): Boolean {
        return runCatching {
            val conv = db.conversations().get(conversationId)
                ?: throw IllegalStateException("conversation no longer exists")
            val rows = db.messages().getAll(conversationId)
            val turnNo = rows.firstOrNull { it.turnId == turnId && it.role == "user" }?.turnNo ?: return false
            val currentMd = runCatching {
                withContext(Dispatchers.IO) { fs.readSessionText(HistoryExporter.historyPath(conv)) }
            }.getOrNull() ?: return false
            if (maxTurnIn(currentMd) < turnNo) return false
            val newBranch = conv.historyBranch + 1
            val forked = conv.copy(historyBranch = newBranch)
            val metaEdited = metaEditedBeforeOverwrite(conversationId, HistoryExporter.metaPath(forked))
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
            db.conversations().setHistoryBranch(conversationId, newBranch)
            storeHash(conversationId, hashOf(md))
            storeMetaTextHash(conversationId, meta)
            storeSyncedIds(conversationId, HistoryExporter.exportedMessageIds(rows))
            if (metaEdited) markMetaNotice(conversationId)
            true
        }.getOrDefault(false)
    }

    private fun maxTurnIn(md: String): Int {
        var max = 0
        for (line in md.lines()) {
            val m = headingRx.matchEntire(line.trim()) ?: continue
            max = maxOf(max, m.groupValues[1].toInt())
        }
        return max
    }

    private fun isJsonlMeta(text: String): Boolean {
        val first = text.lines().firstOrNull { it.isNotBlank() } ?: return false
        val obj = runCatching { json.parseToJsonElement(first).jsonObject }.getOrNull() ?: return false
        return obj["version"]?.jsonPrimitive?.intOrNull == 2 && "messages" !in obj
    }

    suspend fun ensureSession(conversationId: String) {
        val conv = db.conversations().get(conversationId) ?: return
        val exists = runCatching {
            withContext(Dispatchers.IO) { fs.sessionExists(HistoryExporter.historyPath(conv)) }
        }.getOrDefault(false)
        if (!exists) export(conversationId)
    }

    suspend fun hasExternalChange(conversationId: String): Boolean {
        val conv = db.conversations().get(conversationId) ?: return false
        val stored = storedHash(conversationId) ?: return false
        val current = runCatching {
            withContext(Dispatchers.IO) { fs.readSessionText(HistoryExporter.historyPath(conv)) }
        }.getOrNull() ?: return false
        return hashOf(current) != stored
    }
}
