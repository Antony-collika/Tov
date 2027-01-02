package com.example.byokchat.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.byokchat.AppContainer
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.ai.ImageStore
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.REQUEST_LOG_KIND_NAMING
import com.example.byokchat.chat.AssembledRequest
import com.example.byokchat.chat.ContextBuilder
import com.example.byokchat.chat.HistoryExporter
import com.example.byokchat.chat.HistorySync
import com.example.byokchat.chat.PendingTextFile
import com.example.byokchat.chat.RepairMode
import com.example.byokchat.chat.RequestAssembler
import com.example.byokchat.chat.preserveFileBlocks
import com.example.byokchat.chat.readTextFile
import com.example.byokchat.chat.temporaryTitle
import com.example.byokchat.chat.TokenEstimator
import com.example.byokchat.chat.wrapTextFileContent
import com.example.byokchat.chat.realUsedTokens
import com.example.byokchat.data.ConversationEntity
import com.example.byokchat.data.isDefaultTitle
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.ProviderType
import com.example.byokchat.data.RequestLayout
import com.example.byokchat.data.encodeImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

data class TokenStats(
    val used: Int,
    val limit: Int,
    val droppedTurns: Int,
    val droppedTurnIds: List<String> = emptyList(),
    val isEstimate: Boolean = true,
)

sealed interface PreviewResult {
    data class Ready(
        val request: AssembledRequest,
        val providerName: String,
        val model: String,
        val providerType: ProviderType,
        val metadata: MetadataParams,
        val maxOutputTokens: Int,
    ) : PreviewResult
    data class Unavailable(val reason: PreviewUnavailable) : PreviewResult
}

enum class PreviewUnavailable {
    CONVERSATION_NOT_FOUND,
    NO_PROVIDER,
    PROVIDER_UNAVAILABLE,
    NO_MODEL,
}

private const val MODELS_TTL_MS = 5 * 60 * 1000L

sealed interface ChatEvent {
    data class Deleted(val backup: List<MessageEntity>) : ChatEvent
    data class OpenBranch(val id: String) : ChatEvent
    data class Error(val message: String) : ChatEvent
}

@OptIn(FlowPreview::class)
class ChatViewModel(private val app: AppContainer, val conversationId: String) : ViewModel() {
    private val db = app.db

    val conversation: StateFlow<ConversationEntity?> =
        db.conversations().observe(conversationId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val messages: StateFlow<List<MessageEntity>> =
        db.messages().observe(conversationId)
            .onEach { _messagesLoaded.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _messagesLoaded = MutableStateFlow(false)
    val messagesLoaded: StateFlow<Boolean> = _messagesLoaded.asStateFlow()

    val generating: StateFlow<Boolean> =
        app.engine.activeConversations.map { conversationId in it }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val subAgentsRunning: StateFlow<Boolean> =
        app.subRunner.activeSubs.map { subs -> subs.keys.any { it.conversationId == conversationId } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val team: StateFlow<com.example.byokchat.chat.SubAgentTeam> = app.agentStore.team

    private val _servingAgentId = MutableStateFlow<String?>(null)

    val servingAgent: StateFlow<com.example.byokchat.chat.SubAgentConfig?> =
        combine(_servingAgentId, app.agentStore.team) { id, team ->
            id?.let { team.byId(it) }?.takeIf { it.enabled }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setServingAgent(agentId: String?) {
        _servingAgentId.value = agentId?.takeIf { id ->
            app.agentStore.team.value.byId(id)?.enabled == true
        }
    }

    private fun liveServingAgentId(): String? {
        val id = _servingAgentId.value ?: return null
        if (app.agentStore.team.value.byId(id)?.enabled == true) return id
        _servingAgentId.value = null
        return null
    }

    private val _peakMembers = MutableStateFlow(2)
    val peakMembers: StateFlow<Int> = _peakMembers.asStateFlow()

    val waitingDeliveries: StateFlow<Map<String, String>> =
        app.subRunner.waitingDeliveries.map { it[conversationId] ?: emptyMap() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val members: StateFlow<List<GroupMember>> = combine(
        generating,
        app.subRunner.activeSubs,
        app.subRunner.waitingDeliveries,
        app.agentStore.team,
        messages,
    ) { gen, subs, waiting, team, msgs ->
        val agentNameFor: (String) -> String = { id ->
            team.agents.firstOrNull { it.id == id }?.name ?: id
        }
        val latestTurnId = msgs.lastOrNull { it.role == "assistant" }?.turnId
        val toolResults = ToolResults(
            msgs.filter { it.role == "tool" && it.toolCallId != null }
                .associateBy { it.toolCallId!! },
        )
        val workSegments = groupWorkSegments(msgs, toolResults)
        fun workLabel(sender: String?, working: Boolean): String? {
            if (!working) return null
            val seg = workSegments.lastOrNull { it.sender == sender && it.turnId == latestTurnId }
            if (seg == null) return if (sender == null) "Đang trả lời…" else "Đang làm việc…"
            val lastTextAt = msgs.lastOrNull {
                it.role == "assistant" && it.sender == sender && it.turnId == latestTurnId && it.text.isNotBlank()
            }?.createdAt ?: 0L
            if (lastTextAt > seg.lastActivityAt) return "Đang trả lời…"
            val last = seg.steps.lastOrNull() ?: return null
            val running = when (last) {
                is WorkStep.Tool -> last.result == null
                is WorkStep.Reasoning -> true
            }
            return pillLabel(last, running = running, done = !running, agentNameFor = agentNameFor)
        }
        val servingId = _servingAgentId.value?.takeIf { id ->
            team.byId(id)?.enabled == true
        }
        val base = listOf(
            GroupMember(id = "you", name = "You", role = "User", status = MemberStatus.IDLE, isUser = true),
            GroupMember(
                id = "main", name = "Main", role = "Main agent",
                status = if (gen && servingId == null) MemberStatus.WORKING else MemberStatus.IDLE,
                currentTask = workLabel(null, gen && servingId == null),
            ),
        )
        val convSubs = subs.filterKeys { it.conversationId == conversationId }
        val convWaiting = waiting[conversationId] ?: emptyMap()
        val agents = team.agents.map { agent ->
            val running = convSubs.entries.firstOrNull { it.key.agentId == agent.id }?.value
            val waitingFor = convWaiting[agent.id]
            when {
                gen && servingId == agent.id -> GroupMember(
                    id = agent.id, name = agent.name, role = agent.role,
                    status = MemberStatus.WORKING,
                    currentTask = workLabel(agent.id, true),
                    enabled = agent.enabled, isAgent = true,
                )
                running != null -> GroupMember(
                    id = agent.id, name = agent.name, role = agent.role,
                    status = MemberStatus.WORKING,
                    currentTask = workLabel(agent.id, true),
                    startedAt = running.startedAt,
                    roundsUsed = running.rounds, roundCap = running.roundCap,
                    tokensUsed = running.tokensUsed, tokenBudget = running.tokenBudget,
                    enabled = agent.enabled, isAgent = true,
                )
                waitingFor != null -> GroupMember(
                    id = agent.id, name = agent.name, role = agent.role,
                    status = MemberStatus.WAITING,
                    currentTask = "Đã xong · đang chờ $waitingFor nói xong",
                    enabled = agent.enabled, isAgent = true,
                )
                else -> GroupMember(
                    id = agent.id, name = agent.name, role = agent.role,
                    status = MemberStatus.IDLE, enabled = agent.enabled, isAgent = true,
                )
            }
        }
        base + agents
    }.onEach { _peakMembers.value = maxOf(_peakMembers.value, it.size) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), defaultMembers())

    val sessionInfo: StateFlow<SessionInfo?> = combine(
        combine(conversation, messages, peakMembers) { conv, msgs, peak -> Triple(conv, msgs, peak) },
        combine(app.subRunner.activeSubs, app.subRunner.sessionSubTokens, app.agentStore.team) { subs, subTokens, team ->
            Triple(subs, subTokens, team)
        },
    ) { first, second ->
        val (conv, msgs, peak) = first
        val (subs, subTokens, team) = second
        if (conv == null) null else buildSessionInfo(
            conversationId = conv.id,
            startedAt = conv.createdAt,
            peakMembers = peak,
            messageCount = msgs.size,
            subMessageCount = msgs.count { it.sender != null },
            finishedSubTokens = subTokens[conversationId] ?: 0,
            liveSubTokens = subs.filterKeys { it.conversationId == conversationId }.values.sumOf { it.tokensUsed },
            teamTokenBudget = team.enabledAgents().sumOf { it.tokenBudget },
            journalPath = HistoryExporter.subRunsPath(conv),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun stopSub(agentId: String) {
        app.subRunner.stopSub(conversationId, agentId)
    }

    fun stopAll() {
        viewModelScope.launch {
            app.subRunner.stopAllSubs(conversationId)
            app.engine.stop(conversationId)
        }
    }

    val providers: StateFlow<List<ProviderConfig>> = app.settings.providers

    val currentModelProviderId: StateFlow<String?> = app.settings.currentModelProviderId
    val currentModel: StateFlow<String?> = app.settings.currentModel

    suspend fun previewAssembled(): PreviewResult = withContext(Dispatchers.Default) {
        if (db.conversations().get(conversationId) == null)
            return@withContext PreviewResult.Unavailable(PreviewUnavailable.CONVERSATION_NOT_FOUND)
        withTimeoutOrNull(5_000) { app.settings.ready.first { it } }
        val providerId = currentModelProviderId.value
            ?: return@withContext PreviewResult.Unavailable(PreviewUnavailable.NO_PROVIDER)
        val cfg = providers.value.firstOrNull { it.id == providerId }
            ?: return@withContext PreviewResult.Unavailable(PreviewUnavailable.PROVIDER_UNAVAILABLE)
        val modelName = currentModel.value.orEmpty()
        if (modelName.isBlank()) return@withContext PreviewResult.Unavailable(PreviewUnavailable.NO_MODEL)
        val rows = db.messages().getAll(conversationId)
        val baseLayout = app.layoutStore.effectiveLayout.value
        val vars = RequestLayout.requestVars(modelName, cfg.name)
        val (layout, fileErrors) = withContext(Dispatchers.IO) {
            baseLayout.resolveFiles { path -> runCatching { app.fs.readCardFile(path) } }
        }
        app.layoutStore.setFileErrors(fileErrors)
        val selectedUids = layout.toolsCard()?.takeIf { it.enabled }?.effectiveSelectedToolUids(app.registry.all.map { it.uid }).orEmpty()
        val defsForUids = app.registry.definitionsForMain(selectedUids)
        val exposed = defsForUids.map { (uid, def) ->
            com.example.byokchat.tools.ParsedTool(uid, def.name, def.description)
        }
        val toolDefs = defsForUids.map { it.second }
        val system = layout.systemText(vars)
        val budget = ContextBuilder.budget(
            cfg, modelName, system,
            toolDefs.sumOf { TokenEstimator.text(it.name + it.description + it.schema.toString()) },
        )
        val assembled = RequestAssembler.assemble(
            layout = layout,
            rows = rows,
            toolDefs = toolDefs,
            budget = budget,
            nameForUid = { uid -> app.registry.nameForUid(uid, exposed) },
            vars = vars,
            currentReasoningEpoch = db.conversations().get(conversationId)?.reasoningEpoch ?: 0,
        )
        val metadata = app.settings.metadata.value
        PreviewResult.Ready(
            request = assembled,
            providerName = cfg.name,
            model = modelName,
            providerType = cfg.type,
            metadata = metadata,
            maxOutputTokens = cfg.maxOutputTokens,
        )
    }

    suspend fun computeTokenStats(): TokenStats? {
        val preview = previewAssembled()
        if (preview !is PreviewResult.Ready) return null
        val assembled = preview.request
        val limit = app.settings.contextWindowTokens.value
        val (used, isEstimate) = realUsedOrEstimate(assembled)
        return TokenStats(
            used,
            limit,
            assembled.droppedTurnIds.size,
            assembled.droppedTurnIds,
            isEstimate,
        )
    }

    private suspend fun realUsedOrEstimate(assembled: AssembledRequest): Pair<Int, Boolean> {
        val model = currentModel.value.orEmpty()
        val cfgName = providers.value.firstOrNull { it.id == currentModelProviderId.value }?.name
        val entry = withContext(Dispatchers.IO) { app.requestLog.entries(conversationId) }
            .firstOrNull {
                it.kind != REQUEST_LOG_KIND_NAMING &&
                    it.usage?.inputTokens != null && it.model == model &&
                    (cfgName == null || it.provider == cfgName)
            }
            ?: return assembled.historyTokens to true
        val lastTotal = (entry.usage?.inputTokens ?: 0) + (entry.usage?.outputTokens ?: 0)
        val rows = withContext(Dispatchers.IO) { db.messages().getAll(conversationId) }
        return realUsedTokens(lastTotal, entry.turnNo ?: 0, rows, assembled.droppedTurnIds.toSet()) to false
    }

    val contextWindowLimit: StateFlow<Int> = app.settings.contextWindowTokens

    fun setContextWindowLimit(tokens: Int) {
        app.settings.setContextWindowTokens(tokens)
    }

    private val _events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<ChatEvent> = _events

    var historyEditNotice by mutableStateOf<String?>(null)
        private set

    var historyEditOffDialog by mutableStateOf(false)
        private set

    fun dismissHistoryEditOffDialog() {
        historyEditOffDialog = false
        app.historySync?.clearEditOffNotice(conversationId)
    }

    private fun historyEditingEnabled(): Boolean =
        app.settings.historyEditingEnabled.value

    private suspend fun historyEditingBlocked(onCancel: () -> Unit = {}) {
        _events.emit(ChatEvent.Error("History editing is off. Turn on Edit history in History settings."))
        onCancel()
    }

    fun dismissHistoryEditNotice() {
        historyEditNotice = null
    }

    private val syncMutex = Mutex()

    init {
        viewModelScope.launch { syncHistoryOnOpen() }
    }

    suspend fun syncHistoryOnOpen() {
        if (!syncMutex.tryLock()) return
        try {
            val sync = app.historySync ?: return
            when (val r = sync.syncOnOpen(conversationId) { app.engine.activeConversations.value.contains(conversationId) }) {
                is HistorySync.SyncResult.Failed -> {
                    if (r.metaOverwritten) {
                        _events.emit(ChatEvent.Error("history.meta.json cannot be edited. Your edit was overwritten."))
                    }
                    if (r.historyDiscarded) {
                        _events.emit(ChatEvent.Error("Your earlier edit to history.md had no effect — the file was overwritten."))
                    }
                    _events.emit(ChatEvent.Error("Could not sync history.md: ${r.error}"))
                }
                is HistorySync.SyncResult.EditOffOverwritten -> {
                    if (r.metaOverwritten) {
                        _events.emit(ChatEvent.Error("history.meta.json cannot be edited. Your edit was overwritten."))
                    }
                    if (r.historyDiscarded) {
                        _events.emit(ChatEvent.Error("Your earlier edit to history.md had no effect — the file was overwritten."))
                    }
                    historyEditOffDialog = true
                }
                is HistorySync.SyncResult.Imported -> {
                    if (r.metaOverwritten) {
                        _events.emit(ChatEvent.Error("history.meta.json cannot be edited. Your edit was overwritten."))
                    }
                    if (r.historyDiscarded) {
                        _events.emit(ChatEvent.Error("Your earlier edit to history.md had no effect — the file was overwritten."))
                    }
                }
                HistorySync.SyncResult.MetaEditOverwritten ->
                    _events.emit(ChatEvent.Error("history.meta.json cannot be edited. Your edit was overwritten."))
                is HistorySync.SyncResult.ExternalEditDiscarded -> {
                    if (r.metaOverwritten) {
                        _events.emit(ChatEvent.Error("history.meta.json cannot be edited. Your edit was overwritten."))
                    }
                    _events.emit(ChatEvent.Error("Your edit to history.md while the AI was answering had no effect — the file was overwritten when the answer finished."))
                }
                else -> Unit
            }
            val conv = db.conversations().get(conversationId)
            if (conv?.pendingHistoryEditNotice == true) {
                historyEditNotice = buildString {
                    append("History updated outside the app. Earlier reasoning was cut.")
                    conv.pendingHistoryEditError?.let { cause ->
                        append(" Meta file could not be written: $cause")
                    }
                }
                db.conversations().clearPendingHistoryEditNotice(conversationId)
            }
        } finally {
            syncMutex.unlock()
        }
    }

    var draft by mutableStateOf("")
    val pendingImages = mutableStateListOf<String>()
    val pendingTextFiles = mutableStateListOf<PendingTextFile>()

    fun addImages(uris: List<Uri>) {
        viewModelScope.launch {
            for (uri in uris) {
                val path = withContext(Dispatchers.IO) { ImageStore.import(app.context, uri) }
                if (path != null) pendingImages.add(path)
            }
        }
    }

    fun removePendingImage(path: String) {
        pendingImages.remove(path)
        File(path).delete()
    }

    fun addTextFile(uri: Uri) {
        viewModelScope.launch {
            val result: Result<PendingTextFile> = withContext(Dispatchers.IO) {
                runCatching {
                    val name = app.context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME)) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file.txt"
                    val bytes = app.context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Could not read the file.")
                    readTextFile(name, bytes, app.settings.maxTextFileSizeBytes.value).getOrThrow()
                }
            }
            result.onSuccess { pendingTextFiles.add(it) }
                .onFailure { _events.emit(ChatEvent.Error(it.message ?: "Could not attach the file.")) }
        }
    }

    fun removePendingTextFile(file: PendingTextFile) {
        pendingTextFiles.remove(file)
    }

    fun send() {
        val text = draft.trim()
        val images = pendingImages.toList()
        val textFiles = pendingTextFiles.toList()
        if (text.isEmpty() && images.isEmpty() && textFiles.isEmpty()) return
        draft = ""
        pendingImages.clear()
        pendingTextFiles.clear()
        viewModelScope.launch {
            if (app.engine.isActive(conversationId)) {
                app.engine.stop(conversationId, AgentRunEnd.SUPERSEDED)
                app.engine.awaitSettled()
            }
            val turnId = UUID.randomUUID().toString()
            val turnNo = (db.messages().maxTurnNo(conversationId) ?: 0) + 1
            val seq = (db.messages().maxSeq(conversationId) ?: 0) + 1
            val sendText = if (textFiles.isEmpty()) text else {
                val blocks = textFiles.joinToString("\n\n") { wrapTextFileContent(it.name, it.content) }
                if (text.isEmpty()) blocks else "$text\n\n$blocks"
            }
            db.messages().upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = seq,
                    role = "user",
                    text = sendText,
                    imagePaths = encodeImages(images),
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = db.conversations().get(conversationId)?.reasoningEpoch ?: 0,
                )
            )
            val conv = db.conversations().get(conversationId)
            if (conv != null && isDefaultTitle(conv.title)) {
                db.conversations().rename(conversationId, temporaryTitle(text))
            }
            app.engine.start(conversationId, turnId, servingAgentId = liveServingAgentId())
        }
    }

    fun stop() {
        app.engine.stop(conversationId)
    }

    fun setModel(providerId: String, model: String) {
        app.settings.setCurrentModel(providerId, model)
    }

    fun togglePin(providerId: String, model: String) {
        val cfg = app.settings.provider(providerId) ?: return
        val pinned = if (model in cfg.pinnedModels) cfg.pinnedModels - model else cfg.pinnedModels + model
        app.settings.saveProvider(cfg.copy(pinnedModels = pinned))
    }

    private val _modelsRefreshing = MutableStateFlow(false)
    val modelsRefreshing: StateFlow<Boolean> = _modelsRefreshing.asStateFlow()

    fun refreshModels() {
        if (_modelsRefreshing.value) return
        viewModelScope.launch {
            val fresh = System.currentTimeMillis() - app.modelsRefreshedAt < MODELS_TTL_MS
            val needsFill = providers.value.any { it.apiKey.isNotBlank() && it.models.isEmpty() }
            if (fresh && !needsFill) return@launch

            _modelsRefreshing.value = true
            try {
                val failed = mutableListOf<String>()
                for (cfg in providers.value) {
                    if (cfg.apiKey.isBlank() || cfg.effectiveBaseUrl().isBlank()) continue
                    try {
                        val models = ProviderFactory.create(cfg).listModels()
                        if (models != cfg.models) app.settings.saveProvider(cfg.copy(models = models))
                    } catch (e: Exception) {
                        failed += cfg.name
                    }
                }
                if (failed.isNotEmpty()) {
                    _events.emit(ChatEvent.Error("Couldn't fetch the model list for ${failed.joinToString(", ")}. Showing the saved list."))
                } else {
                    app.modelsRefreshedAt = System.currentTimeMillis()
                }
            } finally {
                _modelsRefreshing.value = false
            }
        }
    }

    fun rename(title: String) {
        viewModelScope.launch { app.conversations.rename(conversationId, title) }
    }

    fun saveEdit(messageId: String, text: String, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            val orig = db.messages().get(messageId) ?: return@launch
            val finalText = preserveFileBlocks(orig.text, text)
            if (finalText == orig.text) return@launch
            if (!historyEditingEnabled()) {
                historyEditingBlocked(onCancel)
                return@launch
            }
            app.ops.editMessage(messageId, finalText)
            app.engine.exportHistory(conversationId)
        }
    }

    fun addGhostTurn(turnId: String, userText: String, assistantText: String, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        if (userText.isBlank() && assistantText.isBlank()) return
        viewModelScope.launch {
            if (!historyEditingEnabled()) {
                historyEditingBlocked(onCancel)
                return@launch
            }
            app.ops.insertGhostTurn(conversationId, turnId, userText.trim(), assistantText.trim())
            app.engine.exportHistory(conversationId)
        }
    }

    fun deleteTurn(turnId: String) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            val rows = db.messages().getTurn(conversationId, turnId)
            if (rows.isEmpty()) return@launch
            val isTail = rows.maxOf { it.seq } >= (db.messages().maxSeq(conversationId) ?: Long.MIN_VALUE)
            if (!isTail && !historyEditingEnabled()) {
                historyEditingBlocked()
                return@launch
            }
            val backup = app.ops.deleteTurn(conversationId, turnId)
            app.engine.exportHistory(conversationId)
            _events.emit(ChatEvent.Deleted(backup))
        }
    }

    fun undoDelete(backup: List<MessageEntity>) {
        viewModelScope.launch {
            app.ops.restore(backup)
            app.engine.exportHistory(conversationId)
        }
    }

    suspend fun laterTurnCount(turnId: String): Int = app.ops.laterTurnCount(conversationId, turnId)

    fun regenerateHere(turnId: String, newUserText: String?, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            if (app.historySync?.hasExternalChange(conversationId) == true) {
                _events.emit(ChatEvent.Error("History changed outside the app. The external edit was kept; the regeneration was cancelled."))
                return@launch
            }
            val user = db.messages().getTurn(conversationId, turnId).firstOrNull { it.role == "user" }
            val questionChanged = newUserText != null && user != null &&
                preserveFileBlocks(user.text, newUserText) != user.text
            if (questionChanged && !historyEditingEnabled()) {
                historyEditingBlocked(onCancel)
                return@launch
            }
            app.ops.prepareRegenerateHere(conversationId, turnId, newUserText)
            app.historySync?.forkHistory(conversationId, turnId)
            app.engine.start(conversationId, turnId, servingAgentId = liveServingAgentId())
        }
    }

    fun regenerateInBranch(turnId: String, newUserText: String?, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            if (app.historySync?.hasExternalChange(conversationId) == true) {
                _events.emit(ChatEvent.Error("History changed outside the app. The external edit was kept; the regeneration was cancelled."))
                return@launch
            }
            val user = db.messages().getTurn(conversationId, turnId).firstOrNull { it.role == "user" }
            val overrideChanges = newUserText != null && user != null &&
                preserveFileBlocks(user.text, newUserText) != user.text
            if (overrideChanges && !historyEditingEnabled()) {
                historyEditingBlocked(onCancel)
                return@launch
            }
            try {
                val r = app.ops.branchForRegenerate(conversationId, turnId, newUserText)
                app.engine.start(r.conversationId, r.turnMap.getValue(turnId))
                _events.emit(ChatEvent.OpenBranch(r.conversationId))
            } catch (e: Exception) {
                _events.emit(ChatEvent.Error(e.message ?: "Couldn't create the branch."))
            }
        }
    }

    private val _retriedTurns = MutableStateFlow<Set<String>>(emptySet())
    val retriedTurns: StateFlow<Set<String>> = _retriedTurns.asStateFlow()

    private val _dismissedErrorIds = MutableStateFlow<Set<String>>(emptySet())
    val dismissedErrorIds: StateFlow<Set<String>> = _dismissedErrorIds.asStateFlow()

    fun dismissError(messageId: String) {
        _dismissedErrorIds.update { it + messageId }
    }

    fun retryTurn(turnId: String, repair: RepairMode = RepairMode.NONE) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            if (laterTurnCount(turnId) > 0) {
                _events.emit(ChatEvent.Error("This turn has newer turns after it. Use Regenerate from the message menu instead — it asks before deleting them."))
                return@launch
            }
            _retriedTurns.update { it + turnId }
            if (app.historySync?.hasExternalChange(conversationId) == true) {
                _events.emit(ChatEvent.Error("History changed outside the app. The external edit was kept; the regeneration was cancelled."))
                return@launch
            }
            app.ops.prepareRegenerateHere(conversationId, turnId, null)
            app.historySync?.forkHistory(conversationId, turnId)
            app.engine.start(conversationId, turnId, repair, servingAgentId = liveServingAgentId())
        }
    }

    fun branchAt(messageId: String) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            try {
                val r = app.ops.branchAt(conversationId, messageId)
                _events.emit(ChatEvent.OpenBranch(r.conversationId))
            } catch (e: Exception) {
                _events.emit(ChatEvent.Error(e.message ?: "Couldn't create the branch."))
            }
        }
    }
}
