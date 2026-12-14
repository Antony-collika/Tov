package com.example.byokchat.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.byokchat.AppContainer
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
    /** false = `used` là số thật server đếm ở lượt vừa rồi; true = ước lượng. */
    val isEstimate: Boolean = true,
)

/** Kết quả xem trước request: sẵn sàng, hoặc lý do cụ thể vì sao chưa có gì để gửi. */
sealed interface PreviewResult {
    data class Ready(
        val request: AssembledRequest,
        val providerName: String,
        val model: String,
        /** Hãng đang dùng — Inspector cần để hiện đúng tên trường metadata (vd reasoning_effort vs thinkingLevel). */
        val providerType: ProviderType,
        /** Metadata của lần gửi này (cùng giá trị ChatEngine dùng — một nguồn duy nhất). */
        val metadata: MetadataParams,
        /** Max output tokens của provider đang dùng (theo từng provider). */
        val maxOutputTokens: Int,
    ) : PreviewResult
    data class Unavailable(val reason: PreviewUnavailable) : PreviewResult
}

enum class PreviewUnavailable {
    /** Cuộc trò chuyện không còn trong DB (đã xóa). */
    CONVERSATION_NOT_FOUND,
    /** Chưa chọn provider nào. */
    NO_PROVIDER,
    /** Provider đang chọn không còn trong danh sách (đã bị xóa). */
    PROVIDER_UNAVAILABLE,
    /** Đã chọn provider nhưng chưa chọn model (kể cả model rỗng). */
    NO_MODEL,
}

/** Danh sách mô hình chỉ làm mới lại sau 5 phút kể từ lần thành công trước. */
private const val MODELS_TTL_MS = 5 * 60 * 1000L

sealed interface ChatEvent {
    data class Deleted(val backup: List<MessageEntity>) : ChatEvent
    /** A branch was created; the screen should switch to it (and offer a way back to the original). */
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

    /**
     * True once the first messages emission has arrived from the DB.
     * Before that the list is empty because it hasn't loaded yet — NOT
     * because the chat is empty. The Chat screen gates its Welcome
     * illustration on this, so opening an existing chat never flashes
     * the Welcome art first (ghost/afterimage, Duy 02/12/2026).
     */
    private val _messagesLoaded = MutableStateFlow(false)
    val messagesLoaded: StateFlow<Boolean> = _messagesLoaded.asStateFlow()

    val generating: StateFlow<Boolean> =
        app.engine.activeConversations.map { conversationId in it }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** The sub-agent team (Phase 3): loaded from agents.json, edited in the agent settings. */
    val team: StateFlow<com.example.byokchat.chat.SubAgentTeam> = app.agentStore.team

    /** Most members at once this session (the ViewModel lives while the chat is open). */
    private val _peakMembers = MutableStateFlow(2)
    val peakMembers: StateFlow<Int> = _peakMembers.asStateFlow()

    /** A finished sub waiting for its turn to speak (Phase 4): agent id → the agent currently speaking, in this conversation. */
    val waitingDeliveries: StateFlow<Map<String, String>> =
        app.subRunner.waitingDeliveries.map { it[conversationId] ?: emptyMap() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /**
     * Group chat members (Phase 3, async in Phase 4): every chat starts
     * with 2 members — you and Main. Main shows as Working while the
     * engine is answering this conversation, Available otherwise. The
     * whole team is listed: a running sub shows Working with its live
     * rounds/tokens, a finished sub waiting for its turn to speak shows
     * Waiting, the rest show Available (a turned-off agent stays listed,
     * marked, so its settings stay reachable).
     */
    val members: StateFlow<List<GroupMember>> = combine(
        generating,
        app.subRunner.activeSubs,
        app.subRunner.waitingDeliveries,
        app.agentStore.team,
        messages,
    ) { gen, subs, waiting, team, msgs ->
        // The live work label for a working agent (28/11/2026, Duy):
        // the newest real work step of the current turn, from the same
        // stream as the chat screen — never the brief Main gave it, and
        // never a generic "Answering…". A step already finished reads
        // in the past tense ("Đã tìm …"), a step with no result yet
        // reads as running ("Đang tìm …"). If the agent's latest act
        // in this turn is already answering in words, the label says
        // so ("Đang trả lời…"); if it is working but has no step yet,
        // it says it is working.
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
        val base = listOf(
            GroupMember(id = "you", name = "You", role = "User", status = MemberStatus.IDLE, isUser = true),
            GroupMember(
                id = "main", name = "Main", role = "Main agent",
                status = if (gen) MemberStatus.WORKING else MemberStatus.IDLE,
                currentTask = workLabel(null, gen),
            ),
        )
        val convSubs = subs.filterKeys { it.conversationId == conversationId }
        val convWaiting = waiting[conversationId] ?: emptyMap()
        val agents = team.agents.map { agent ->
            val running = convSubs.entries.firstOrNull { it.key.agentId == agent.id }?.value
            val waitingFor = convWaiting[agent.id]
            when {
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

    /** Session header for the Members screen (Phase 3): id, start, peak, message counts, session token bar, journal path. */
    // Note: two nested 3-flow combines, not one 6-flow combine — kotlinc
    // could not infer the transform lambda of combine(6 flows) here
    // (it fell back to the vararg overload), while 2- and 3-flow
    // combines infer fine elsewhere in this file.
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

    /** Stop one sub in this conversation (Members screen, per agent): Main keeps going. */
    fun stopSub(agentId: String) {
        app.subRunner.stopSub(conversationId, agentId)
    }

    /** Stop everything in this conversation (Members screen, Stop all,
     *  07/12/2026, Duy): every running sub plus Main's own turn — and
     *  Main stays asleep afterwards (no wake for the stopped runs). The
     *  subs are stopped first, so a run finishing in between cannot wake
     *  Main before its own turn is stopped. */
    fun stopAll() {
        viewModelScope.launch {
            app.subRunner.stopAllSubs(conversationId)
            app.engine.stop(conversationId)
        }
    }

    val providers: StateFlow<List<ProviderConfig>> = app.settings.providers

    /** Lựa chọn mô hình toàn cục: mọi cuộc trò chuyện đều dùng mô hình này. */
    val currentModelProviderId: StateFlow<String?> = app.settings.currentModelProviderId
    val currentModel: StateFlow<String?> = app.settings.currentModel

    /**
     * Ghép request cho lần gửi kế tiếp, đúng đường như ChatEngine.run (kể cả
     * danh sách công cụ đã lọc). Dùng chung cho hộp «Context window» (chỉ lấy
     * số liệu) và màn Inspector (lấy toàn bộ), nên hai chỗ không lệch nhau.
     *
     * Đọc DB trực tiếp bằng DAO như ChatEngine, thay vì đọc `.value` của
     * flow `conversation`/`messages`: hai flow dùng `WhileSubscribed` nên ở
     * màn Inspector — nơi không có ai collect chúng — `.value` mãi là giá
     * trị khởi tạo (null / rỗng) và preview luôn báo sai là chưa chọn model.
     * Khi chưa có gì để gửi thì trả về lý do cụ thể thay vì null chung chung,
     * để màn hình báo đúng nguyên nhân (chưa có cuộc trò chuyện / chưa chọn
     * provider / provider đã bị xóa / chưa chọn model).
     */
    suspend fun previewAssembled(): PreviewResult = withContext(Dispatchers.Default) {
        if (db.conversations().get(conversationId) == null)
            return@withContext PreviewResult.Unavailable(PreviewUnavailable.CONVERSATION_NOT_FOUND)
        // Đợi kho provider đọc xong (nền, lúc mở app) để không nhầm "chưa
        // tải xong" với "provider đã bị xóa"; quá 5 giây thì dùng giá trị hiện có.
        withTimeoutOrNull(5_000) { app.settings.ready.first { it } }
        val providerId = currentModelProviderId.value
            ?: return@withContext PreviewResult.Unavailable(PreviewUnavailable.NO_PROVIDER)
        val cfg = providers.value.firstOrNull { it.id == providerId }
            ?: return@withContext PreviewResult.Unavailable(PreviewUnavailable.PROVIDER_UNAVAILABLE)
        // Kiểm tra model rỗng như đường gửi (ChatEngine ném lỗi khi model rỗng).
        val modelName = currentModel.value.orEmpty()
        if (modelName.isBlank()) return@withContext PreviewResult.Unavailable(PreviewUnavailable.NO_MODEL)
        val rows = db.messages().getAll(conversationId)
        val baseLayout = app.layoutStore.effectiveLayout.value
        val vars = RequestLayout.requestVars(modelName, cfg.name)
        // Đợt D: thẻ System/Free trỏ file được đọc lại mỗi lần xem trước.
        val (layout, fileErrors) = withContext(Dispatchers.IO) {
            baseLayout.resolveFiles { path -> runCatching { app.fs.readCardFile(path) } }
        }
        app.layoutStore.setFileErrors(fileErrors)
        // RCP (17/11/2026): như đường gửi — thẻ Tools chỉ chọn trong app,
        // không còn parse file tools.md. Thẻ chưa có lựa chọn đã lưu thì
        // mặc định chọn hết.
        val selectedUids = layout.toolsCard()?.takeIf { it.enabled }?.effectiveSelectedToolUids(app.registry.all.map { it.uid }).orEmpty()
        val defsForUids = app.registry.definitionsForUids(selectedUids)
        val exposed = defsForUids.map { (uid, def) ->
            com.example.byokchat.tools.ParsedTool(uid, def.name, def.description)
        }
        val toolDefs = layout.effectiveToolDefs(app.registry.definitions(exposed))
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
            // Preview must match the real request: same epoch filter.
            currentReasoningEpoch = db.conversations().get(conversationId)?.reasoningEpoch ?: 0,
        )
        // Đợt 6: cùng logic metadata với ChatEngine.run (một nguồn duy nhất).
        // Tool luôn được gửi đủ, với mọi hãng (xem MetadataParams.effectiveEffort).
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

    /**
     * Đếm token của phần ngữ cảnh sẽ gửi đi. Chỉ gọi khi người dùng mở hộp «Context window»
     * (trước đây chạy liên tục nên mỗi lần AI viết thêm chữ lại duyệt cả lịch sử).
     * Số đã dùng ưu tiên số thật server đếm ở lượt Main gần nhất (xem realUsedOrEstimate);
     * giới hạn là con số toàn cục do user đặt (mặc định 100k).
     */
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

    /**
     * Số thật đã dùng cho lượt sắp gửi (20/11/2026): input + output server
     * đếm ở lượt Main gần nhất trong request log, điều chỉnh cho các lượt
     * thêm vào hoặc bị cắt kể từ đó (xem realUsedTokens). Không có số thật
     * (log tắt, hãng không báo, đổi model) thì dùng ước lượng của
     * RequestAssembler như trước.
     *
     * Lưu ý: log ghi cả lượt của sub-agent; mục mới nhất cùng model/provider
     * thường là lượt Main vừa rồi (Main stream cuối, sau khi các sub xong).
     * Nếu hộp mở đúng lúc một sub đang chạy thì có thể hiện số của sub — chỉ
     * ảnh hưởng con số hiển thị trong hộp, không ảnh hưởng việc gửi.
     */
    private suspend fun realUsedOrEstimate(assembled: AssembledRequest): Pair<Int, Boolean> {
        val model = currentModel.value.orEmpty()
        val cfgName = providers.value.firstOrNull { it.id == currentModelProviderId.value }?.name
        val entry = withContext(Dispatchers.IO) { app.requestLog.entries(conversationId) }
            .firstOrNull {
                // Thẻ naming (29/11/2026) không phải lượt Main: token của
                // nó (tối đa 256) không được tính là số thật của lượt vừa rồi.
                it.kind != REQUEST_LOG_KIND_NAMING &&
                    it.usage?.inputTokens != null && it.model == model &&
                    (cfgName == null || it.provider == cfgName)
            }
            ?: return assembled.historyTokens to true
        val lastTotal = (entry.usage?.inputTokens ?: 0) + (entry.usage?.outputTokens ?: 0)
        val rows = withContext(Dispatchers.IO) { db.messages().getAll(conversationId) }
        return realUsedTokens(lastTotal, entry.turnNo ?: 0, rows, assembled.droppedTurnIds.toSet()) to false
    }

    /** Giới hạn cửa sổ ngữ cảnh toàn cục (mặc định 100k) — hộp «Context window» đọc để hiện theo thời gian thực. */
    val contextWindowLimit: StateFlow<Int> = app.settings.contextWindowTokens

    /** User chỉnh giới hạn bằng thanh trượt trong hộp «Context window». */
    fun setContextWindowLimit(tokens: Int) {
        app.settings.setContextWindowTokens(tokens)
    }

    private val _events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<ChatEvent> = _events

    /** First history edit in this session is waiting for the warning popup. */
    var pendingHistoryEdit by mutableStateOf(false)
        private set
    private var pendingHistoryEditAction: (() -> Unit)? = null
    private var pendingHistoryEditCancel: (() -> Unit)? = null

    /** External history.md edit notice to show on re-entering the session. */
    var historyEditNotice by mutableStateOf<String?>(null)
        private set

    /**
     * Gate an editing event behind the first-edit warning. Later edits
     * in the same session run at once; the long popup is not repeated.
     */
    private suspend fun gateHistoryEdit(action: () -> Unit, onCancel: () -> Unit = {}) {
        val warned = db.conversations().get(conversationId)?.historyEditWarningShown == true
        if (warned) {
            action()
        } else {
            pendingHistoryEditAction = action
            pendingHistoryEditCancel = onCancel
            pendingHistoryEdit = true
        }
    }

    fun confirmPendingHistoryEdit() {
        val action = pendingHistoryEditAction
        pendingHistoryEditAction = null
        pendingHistoryEditCancel = null
        pendingHistoryEdit = false
        action?.invoke()
    }

    fun cancelPendingHistoryEdit() {
        val onCancel = pendingHistoryEditCancel
        pendingHistoryEditAction = null
        pendingHistoryEditCancel = null
        pendingHistoryEdit = false
        // Restore the editor/ghost draft the user had typed.
        onCancel?.invoke()
    }

    fun dismissHistoryEditNotice() {
        historyEditNotice = null
    }

    /** Chống chạy chồng sync history.md (init + resume cùng lúc — xem I2). */
    private val syncMutex = Mutex()

    init {
        // Đợt E: đồng bộ history.md khi mở đúng chat (không parse ngay khi mở
        // app, không đợi đến lúc gửi). Chạy nền; lỗi sync chỉ báo bằng toast,
        // Room giữ nguyên nên chat vẫn mở được.
        viewModelScope.launch { syncHistoryOnOpen() }
    }

    /**
     * Đồng bộ hai chiều history.md khi mở chat (Đợt E, xem HistorySync).
     * Đợt fix 11/11/2026 (I2): gọi lại được khi màn chat quay lại
     * foreground (ON_RESUME, xem ChatScreen) — lần chạy trùng (init +
     * resume) thì lần sau bỏ qua nhờ mutex; hash đã làm lần chạy thừa
     * thành no-op khi file không đổi. Lỗi / sửa ngoài bị bỏ vẫn báo qua
     * _events như đường init.
     */
    suspend fun syncHistoryOnOpen() {
        if (!syncMutex.tryLock()) return
        try {
            val sync = app.historySync ?: return
            when (val r = sync.syncOnOpen(conversationId) { app.engine.activeConversations.value.contains(conversationId) }) {
                is HistorySync.SyncResult.Failed ->
                    _events.emit(ChatEvent.Error("Could not sync history.md: ${r.error}"))
                HistorySync.SyncResult.ExternalEditDiscarded ->
                    _events.emit(ChatEvent.Error("Your edit to history.md while the AI was answering had no effect — the file was overwritten when the answer finished."))
                else -> Unit
            }
            // External semantic edit reset reasoning while the user was
            // outside the session: notify on re-entry, then consume.
            val conv = db.conversations().get(conversationId)
            if (conv?.pendingHistoryEditNotice == true) {
                historyEditNotice = buildString {
                    append(
                        "The edited questions and answers will be sent to the model. " +
                            "Reasoning and finished tool rounds from before the edit were cut " +
                            "from what the model reads. The working view and logs in the app remain. " +
                            "Reasoning created after the edit will be kept until the next history edit."
                    )
                    conv.pendingHistoryEditError?.let { cause ->
                        append(
                            "\n\nThe new history meta file could not be written: $cause. " +
                                "The reset is still kept in the app, so stale reasoning will not be sent."
                        )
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
    /** Text files attached in the composer, waiting to be sent (08/12/2026, Duy). */
    val pendingTextFiles = mutableStateListOf<PendingTextFile>()

    // ---------- Soạn và gửi ----------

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

    /** Attach a text file: read + validate it, then show it as a chip in the composer (08/12/2026, Duy). */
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
                // One tap while a turn is running: stop it and send the new
                // message right away — do not wait for the old turn's
                // network calls to finish; their late results are discarded.
                // The stop settles the old turn (Interrupted markers, no
                // lingering spinner); wait for that settle so the new
                // request is assembled with the markers already in place.
                app.engine.stop(conversationId)
                app.engine.awaitSettled()
            }
            val turnId = UUID.randomUUID().toString()
            // Đợt 4: số lượt ổn định — lượt mới lấy (số lớn nhất hiện có + 1),
            // chỉ tăng không giảm nên số của lượt đã xóa không dùng lại.
            val turnNo = (db.messages().maxTurnNo(conversationId) ?: 0) + 1
            val seq = (db.messages().maxSeq(conversationId) ?: 0) + 1
            // File đính kèm đi thẳng vào nội dung tin, bọc trong tag
            // <tên file>...</tên file> — không gọi tool (08/12/2026, Duy).
            // Tên tạm vẫn lấy từ tin gõ tay, không lấy nội dung file.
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
                // Tên tạm cho tới khi có tên thật: 32 code point đầu của tin
                // đầu (như Agora — đếm theo code point để không cắt dở
                // emoji). Khi option auto-name bật, lượt đầu parse tên LLM
                // rồi ghi đè tên tạm này bằng CAS; lỗi thì tên tạm ở lại.
                db.conversations().rename(conversationId, temporaryTitle(text))
            }
            app.engine.start(conversationId, turnId)
        }
    }

    fun stop() {
        // The engine settles the stopped turn itself (Interrupted markers,
        // no lingering spinner), in the background.
        app.engine.stop(conversationId)
    }

    // ---------- Cài đặt cuộc trò chuyện ----------

    /** Chọn mô hình: lựa chọn toàn cục duy nhất — mọi cuộc trò chuyện đều dùng mô hình này. */
    fun setModel(providerId: String, model: String) {
        app.settings.setCurrentModel(providerId, model)
    }

    /** Ghim / bỏ ghim một mô hình của nhà cung cấp (không đổi mô hình đang dùng). */
    fun togglePin(providerId: String, model: String) {
        val cfg = app.settings.provider(providerId) ?: return
        val pinned = if (model in cfg.pinnedModels) cfg.pinnedModels - model else cfg.pinnedModels + model
        app.settings.saveProvider(cfg.copy(pinnedModels = pinned))
    }

    /** Đang làm mới danh sách mô hình (hiện trong ModelPickerSheet). */
    private val _modelsRefreshing = MutableStateFlow(false)
    val modelsRefreshing: StateFlow<Boolean> = _modelsRefreshing.asStateFlow()

    /**
     * Làm mới danh sách mô hình của mọi nhà cung cấp từ máy chủ của họ rồi lưu lại,
     * để ModelPickerSheet luôn hiện danh sách mới nhất thay vì danh sách lưu từ lúc thêm provider.
     * Lỗi của một provider không chặn các provider khác và không chặn việc chọn mô hình:
     * danh sách đã lưu được giữ nguyên, chỉ hiện một thông báo lỗi.
     */
    fun refreshModels() {
        if (_modelsRefreshing.value) return
        viewModelScope.launch {
            // Bỏ qua nếu vừa làm mới thành công (trong 5 phút), trừ khi có nhà cung cấp đã có key mà chưa có mô hình nào.
            val fresh = System.currentTimeMillis() - app.modelsRefreshedAt < MODELS_TTL_MS
            val needsFill = providers.value.any { it.apiKey.isNotBlank() && it.models.isEmpty() }
            if (fresh && !needsFill) return@launch

            _modelsRefreshing.value = true
            try {
                val failed = mutableListOf<String>()
                for (cfg in providers.value) {
                    // Chưa có key hoặc địa chỉ máy chủ thì không lấy được gì: bỏ qua, không báo lỗi.
                    if (cfg.apiKey.isBlank() || cfg.effectiveBaseUrl().isBlank()) continue
                    try {
                        val models = ProviderFactory.create(cfg).listModels()
                        // Chỉ ghi vào kho khi danh sách thực sự khác.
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

    // ---------- Menu tin nhắn ----------

    /** Edit message: chỉ lưu nội dung đã sửa, từ lần gửi sau dùng nội dung đó. */
    fun saveEdit(messageId: String, text: String, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            // Tin có file đính kèm: editor chỉ hiện phần chữ, nên giữ
            // nguyên các khối file khi lưu (08/12/2026, Duy).
            val orig = db.messages().get(messageId) ?: return@launch
            val finalText = preserveFileBlocks(orig.text, text)
            if (finalText == orig.text) return@launch
            gateHistoryEdit(onCancel = onCancel) {
                viewModelScope.launch {
                    app.ops.editMessage(messageId, finalText)
                    app.engine.exportHistory(conversationId)
                }
            }
        }
    }

    /** Add ghost turn: insert a user-written turn right after the given turn (08/12/2026, Duy). */
    fun addGhostTurn(turnId: String, userText: String, assistantText: String, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        if (userText.isBlank() && assistantText.isBlank()) return
        viewModelScope.launch {
            gateHistoryEdit(onCancel = onCancel) {
                viewModelScope.launch {
                    app.ops.insertGhostTurn(conversationId, turnId, userText.trim(), assistantText.trim())
                    app.engine.exportHistory(conversationId)
                }
            }
        }
    }

    /** Delete: xóa cả lượt (cặp hỏi-đáp), có thể Hoàn tác. */
    fun deleteTurn(turnId: String) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            if (db.messages().getTurn(conversationId, turnId).isEmpty()) return@launch
            gateHistoryEdit {
                viewModelScope.launch {
                    val backup = app.ops.deleteTurn(conversationId, turnId)
                    app.engine.exportHistory(conversationId)
                    _events.emit(ChatEvent.Deleted(backup))
                }
            }
        }
    }

    fun undoDelete(backup: List<MessageEntity>) {
        viewModelScope.launch {
            app.ops.restore(backup)
            app.engine.exportHistory(conversationId)
        }
    }

    suspend fun laterTurnCount(turnId: String): Int = app.ops.laterTurnCount(conversationId, turnId)

    /** Tạo lại ngay trong cuộc hiện tại (các lượt phía sau, nếu có, bị xóa). */
    fun regenerateHere(turnId: String, newUserText: String?, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            // Đợt E: xung đột khi regenerate — file đổi ngoài app thì giữ bản
            // sửa ngoài, hủy việc tạo lại, báo lỗi.
            if (app.historySync?.hasExternalChange(conversationId) == true) {
                _events.emit(ChatEvent.Error("History changed outside the app. The external edit was kept; the regeneration was cancelled."))
                return@launch
            }
            gateHistoryEdit(onCancel = onCancel) {
                viewModelScope.launch {
                    app.ops.prepareRegenerateHere(conversationId, turnId, newUserText)
                    // Fork history: bản cũ giữ trong file cũ, bản tạo lại sang file
                    // mới (history_(NN).md). Best-effort — lỗi thì vẫn tạo lại như cũ.
                    app.historySync?.forkHistory(conversationId, turnId)
                    app.engine.start(conversationId, turnId)
                }
            }
        }
    }

    /** Tạo lại ở cuộc mới; cuộc gốc giữ nguyên. */
    fun regenerateInBranch(turnId: String, newUserText: String?, onCancel: () -> Unit = {}) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            // Đợt E: xung đột khi regenerate — như regenerateHere.
            if (app.historySync?.hasExternalChange(conversationId) == true) {
                _events.emit(ChatEvent.Error("History changed outside the app. The external edit was kept; the regeneration was cancelled."))
                return@launch
            }
            val user = db.messages().getTurn(conversationId, turnId).firstOrNull { it.role == "user" }
            val overrideChanges = newUserText != null && user != null &&
                preserveFileBlocks(user.text, newUserText) != user.text
            val create: () -> Unit = {
                viewModelScope.launch {
                    try {
                        val r = app.ops.branchForRegenerate(conversationId, turnId, newUserText)
                        app.engine.start(r.conversationId, r.turnMap.getValue(turnId))
                        _events.emit(ChatEvent.OpenBranch(r.conversationId))
                    } catch (e: Exception) {
                        _events.emit(ChatEvent.Error(e.message ?: "Couldn't create the branch."))
                    }
                }
            }
            // Plain branch copies intact/reset state; only an override
            // that changes the question is an editing event.
            if (overrideChanges) gateHistoryEdit(create, onCancel) else create()
        }
    }

    /** Các lượt đã Retry một lần mà vẫn lỗi (chỉ nhớ trong phiên này): bong bóng lỗi của lượt đó sẽ thêm nút "Start a new chat". */
    private val _retriedTurns = MutableStateFlow<Set<String>>(emptySet())
    val retriedTurns: StateFlow<Set<String>> = _retriedTurns.asStateFlow()

    /** Các tin nhắn lỗi đã bấm X tắt (chỉ nhớ trong phiên này, trong bộ
     * nhớ ViewModel): thẻ lỗi sống theo message id, nên việc tắt phải
     * sống ở đây mới qua được cuộn — cờ remember trong item tin nhắn
     * bị dispose khi item cuộn ra khỏi màn hình, và bảng đỏ hiện lại.
     * ViewModel bị clear / đóng chat thì set này mất = đúng "chỉ trong
     * session đó". Không sửa status trong DB, nút Retry còn nguyên. */
    private val _dismissedErrorIds = MutableStateFlow<Set<String>>(emptySet())
    val dismissedErrorIds: StateFlow<Set<String>> = _dismissedErrorIds.asStateFlow()

    /** Tắt thẻ lỗi của một tin nhắn (nút X): chỉ ghi id vào set trên. */
    fun dismissError(messageId: String) {
        _dismissedErrorIds.update { it + messageId }
    }

    /**
     * Retry một lượt đã lỗi (nút Retry trong bong bóng lỗi, đợt bỏ provider
     * 12/11/2026; sửa theo ý Duy 12/11/2026): mặc định gửi lại request ĐẦY
     * ĐỦ ([RepairMode.NONE]) — dựng lại từ cài đặt hiện tại + reasoning
     * còn hợp lệ theo epoch, để user sửa cài đặt xong rồi ấn Retry là
     * gửi lại đúng phần hợp lệ. KHÔNG tự BỚT gì ở lần
     * Retry đầu. Nút Retry đã BỚT (chỉ khi dữ liệu đã mất, xem
     * [ApiErrorHelp]) gọi hàm này với repair tương ứng. Retry xong mà vẫn
     * lỗi thì lượt được ghi nhớ để bong bóng lỗi thêm nút mở cuộc mới.
     */
    fun retryTurn(turnId: String, repair: RepairMode = RepairMode.NONE) {
        if (app.engine.isActive(conversationId)) return
        viewModelScope.launch {
            // Lượt lỗi mà còn lượt mới hơn phía sau thì không Retry thẳng
            // (sẽ xóa các lượt đó): bảo user dùng Regenerate trong menu —
            // đường đó hỏi trước khi xóa.
            if (laterTurnCount(turnId) > 0) {
                _events.emit(ChatEvent.Error("This turn has newer turns after it. Use Regenerate from the message menu instead — it asks before deleting them."))
                return@launch
            }
            _retriedTurns.update { it + turnId }
            // Đợt E: xung đột khi regenerate — như regenerateHere.
            if (app.historySync?.hasExternalChange(conversationId) == true) {
                _events.emit(ChatEvent.Error("History changed outside the app. The external edit was kept; the regeneration was cancelled."))
                return@launch
            }
            gateHistoryEdit {
                viewModelScope.launch {
                    app.ops.prepareRegenerateHere(conversationId, turnId, null)
                    // Retry cũng là tạo lại tại chỗ: fork như regenerate để giữ bản lỗi cũ.
                    app.historySync?.forkHistory(conversationId, turnId)
                    app.engine.start(conversationId, turnId, repair)
                }
            }
        }
    }

    /** Branch: tạo cuộc mới, sao chép từ đầu đến tin nhắn được chọn. */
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
