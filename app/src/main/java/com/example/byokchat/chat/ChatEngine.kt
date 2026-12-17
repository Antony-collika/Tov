package com.example.byokchat.chat

import com.example.byokchat.ai.AiEvent
import com.example.byokchat.ai.AiException
import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiRequest
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.Role
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.REQUEST_LOG_KIND_NAMING
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageDao
import com.example.byokchat.data.DEFAULT_TITLE
import com.example.byokchat.data.displayTitle
import com.example.byokchat.data.isDefaultTitle
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.data.ProviderType
import com.example.byokchat.data.RequestLayout
import com.example.byokchat.data.RequestLayoutStore
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.tools.SubAgentTools
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.util.ModelTimeBudget
import com.example.byokchat.tools.WorkspaceFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Cách nút Retry đã BỚT gửi lại sau lỗi (đợt bỏ provider 12/11/2026; sửa
 * theo ý Duy 12/11/2026): chỉ dùng khi dữ liệu hãng cần đã mất hẳn, không
 * khôi phục được — nút này tách riêng, ghi rõ, không phải Retry mặc định.
 * Retry mặc định luôn là NONE (gửi lại request đầy đủ, dựng lại từ cài đặt
 * hiện tại + reasoning đã lưu, để user sửa cài đặt xong rồi ấn Retry).
 * - NONE: gửi lại như thường (Retry mặc định);
 * - NO_TOOLS: gửi lại không kèm tools — máy chủ tương thích (vd DeepSeek)
 *   chỉ bắt buộc reasoning_content khi request có tools, nên không có
 *   tools thì không cần reasoning đã mất;
 * - DROP_LAST_TOOL_ROUND: gửi lại không có lượt tool gần nhất — chữ ký suy
 *   luận của lượt đó đã hỏng/mất nên Gemini từ chối cả request; bỏ lượt
 *   đó thì model trả lời từ chữ trong lịch sử.
 * Chỉ áp cho lần gửi Retry đó; lượt sau gửi lại bình thường.
 */
enum class RepairMode { NONE, NO_TOOLS, DROP_LAST_TOOL_ROUND }

/**
 * Điều phối việc AI trả lời. Chạy ở phạm vi toàn app nên thoát màn hình chat
 * thì AI vẫn tiếp tục trả lời; nút Dừng gọi stop().
 */
class ChatEngine(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val tools: ToolRuntime,
    private val notifier: ChatNotifier,
    private val requestLog: RequestLog? = null,
    /** Bố cục Request panel (Đợt C); null = bố cục mặc định từ Settings. */
    private val layoutStore: RequestLayoutStore? = null,
    /** Playground để đọc file của thẻ (Đợt D) và xuất history.md; null = bỏ qua. */
    private val fs: WorkspaceFs? = null,
    /** Đồng bộ hai chiều history.md (Đợt E); null = chỉ xuất một chiều như Đợt D. */
    private val historySync: HistorySync? = null,
    /** Diagnostic log (16/11/2026): the handoff steps, for the Diagnostics screen. Null = no logging. */
    private val diagnosticsLog: DiagnosticsLog? = null,
    /**
     * Browser narration pop timing (17/12/2026): round text is held
     * pending, hidden before each tool, shown after the action.
     * Null = no Browser pop (tests). Chat streaming is unaffected.
     */
    private val browserNarration: BrowserNarrationGate? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = ConcurrentHashMap<String, Job>()
    // Serializes Interrupted-marker writes: a Stop press, a superseding
    // send and the unwinding old job can all write markers for the same
    // turn at once (see writeInterruptedResults).
    private val interruptedWriteMutex = Mutex()
    // The turn a stop abandoned, per conversation: stop() / start() capture
    // it so the settle targets exactly that turn, even if a new turn starts
    // right after. Cleared when the turn's job ends (same conditional
    // remove as jobs).
    private val turnIds = ConcurrentHashMap<String, String>()
    // Serializes settles with each other and with the unwind fallback (see
    // settleTurn): a settle must never interleave with a delete of the same
    // message. Always acquired before interruptedWriteMutex, never after.
    private val settleMutex = Mutex()
    private val _active = MutableStateFlow<Set<String>>(emptySet())
    val activeConversations: StateFlow<Set<String>> = _active.asStateFlow()
    /** Finished sub runs waiting for a wake turn (wake, GĐ4 batch):
     *  conversation → outcomes not yet handed to Main. */
    private val pendingWake = ConcurrentHashMap<String, MutableList<SubRunResult>>()
    /** Manual wake texts waiting for a wake turn (peer mode, 19/11/2026):
     *  conversation → messages subs sent Main with the wake tool. Drains
     *  together with [pendingWake] into one wake turn. */
    private val pendingWakeTexts = ConcurrentHashMap<String, MutableList<String>>()
    /** Serializes the wake queue ([requestWake] and the turn-end wake in [start]'s finally). */
    private val wakeMutex = Mutex()

    /**
     * THE turn-end event (Duy, 12/12/2026): fired once per Main turn
     * with its turnId — USER_STOP when the user pressed Stop (fired
     * at once, not when the job unwinds), NORMAL otherwise. The
     * browser session closes Main's browsing task on it.
     */
    var onTurnEnded: ((String, AgentRunEnd) -> Unit)? = null
    private val userStoppedTurns = ConcurrentHashMap.newKeySet<String>()

    // Text of the answers being streamed right now (messageId -> text so far). Kept in memory so the UI can
    // update just the streaming message without waiting for the database; the DB is only written every
    // DB_FLUSH_MS and when the answer is finished.
    private val _live = MutableStateFlow<Map<String, String>>(emptyMap())
    val liveText: StateFlow<Map<String, String>> = _live.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    fun start(conversationId: String, turnId: String, repair: RepairMode = RepairMode.NONE, wakeText: String? = null, wakeTurnNo: Int? = null) {
        // A new turn supersedes the running one (send while generating):
        // cancel it, but do not wait — the old turn's network calls are
        // abandoned and its late results are discarded (see run()).
        // Whoever supersedes also settles the old turn (Interrupted markers,
        // no lingering spinner): stop() does this when it runs first, and
        // start() does it when a turn is superseded without a stop (a
        // regenerate or retry that slipped past its guard). Only the caller
        // that removes the turn id settles it, so it is never settled twice.
        val oldTurnId = turnIds.remove(conversationId)
        jobs[conversationId]?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                run(conversationId, turnId, repair, wakeText, wakeTurnNo)
            } finally {
                if (!userStoppedTurns.remove(turnId)) {
                    runCatching { onTurnEnded?.invoke(turnId, AgentRunEnd.NORMAL) }
                }
                tools.endTurn(turnId)
                turnIds.remove(conversationId, turnId)
                // Only the job that still owns the conversation clears the
                // active flag; a superseded job must not switch the UI back
                // to Send while the new turn is still running. (The job is
                // read from this coroutine's own context: the launch result
                // cannot be named inside its own initializer.)
                if (jobs.remove(conversationId, currentCoroutineContext()[Job])) {
                    _active.update { it - conversationId }
                    // Wake Main (GĐ4 batch): subs that finished while this
                    // turn ran left their outcomes in pendingWake — start a
                    // wake turn with them now, so Main learns the results
                    // without being asked. A stopped or superseded turn
                    // never reaches here (the guard above), so a user Stop
                    // never triggers a wake from this turn's end.
                    withContext(NonCancellable) {
                        wakeMutex.withLock {
                            takeWake(conversationId)?.let { startWake(conversationId, it) }
                        }
                    }
                }
            }
        }
        jobs[conversationId] = job
        turnIds[conversationId] = turnId
        _active.update { it + conversationId }
        job.start()
        if (oldTurnId != null) scope.launch {
            settleTurn(conversationId, oldTurnId)
            // Lượt bị ngắt cũng phải xuất file: trước đây chỉ lượt chạy xong
            // mới xuất (run() gọi export ở cuối, job bị hủy thì ném lỗi trước
            // đó) nên file thiếu lượt bị ngắt — vd regenerate rồi gửi lượt
            // mới ngay thì file giữ bản cũ. Ghi đủ để chắc chắn đúng.
            exportHistory(conversationId)
        }
    }

    /** Whether this conversation has a live turn right now. Read directly from the flag — no flow lag, so the guards that decide "is a turn running" (send, regenerate, retry) never act on a stale value. */
    fun isActive(conversationId: String): Boolean = conversationId in _active.value

    /**
     * A sub run finished (SubAgentRunner.onWake, wake, GĐ4 batch): queue
     * its outcome and wake Main when the chat is free. If Main is
     * answering right now, the outcome waits — the turn's finally starts
     * the wake turn when it ends. The take and the start happen under the
     * same lock, so a turn ending at the same moment cannot take the same
     * outcomes twice.
     */
    fun requestWake(conversationId: String, outcomes: List<SubRunResult>) {
        scope.launch {
            withContext(NonCancellable) {
                wakeMutex.withLock {
                    val list = pendingWake.getOrPut(conversationId) { mutableListOf() }
                    list += outcomes
                    if (!isActive(conversationId)) {
                        takeWake(conversationId)?.let { startWake(conversationId, it) }
                    }
                }
            }
        }
    }

    /**
     * A sub woke Main with a message (peer mode, 19/11/2026): queue the
     * text and wake Main when the chat is free — same queueing as
     * [requestWake]. The two queues drain together ([takeWake]), so Main
     * is never woken twice for the same moment.
     */
    fun requestWakeText(conversationId: String, text: String) {
        scope.launch {
            withContext(NonCancellable) {
                wakeMutex.withLock {
                    val list = pendingWakeTexts.getOrPut(conversationId) { mutableListOf() }
                    list += text
                    if (!isActive(conversationId)) {
                        takeWake(conversationId)?.let { startWake(conversationId, it) }
                    }
                }
            }
        }
    }

    /** Take everything waiting for a wake turn in this conversation: finished-run outcomes as wake text plus manual wake texts. Null when nothing is waiting. */
    private fun takeWake(conversationId: String): String? {
        val outcomes = pendingWake.remove(conversationId)?.takeIf { it.isNotEmpty() }
        val texts = pendingWakeTexts.remove(conversationId)?.takeIf { it.isNotEmpty() }
        if (outcomes == null && texts == null) return null
        return listOfNotNull(
            outcomes?.let { buildWakeText(it) },
            texts?.joinToString("\n\n"),
        ).joinToString("\n\n")
    }

    /**
     * Start a Main turn that reports finished sub runs (wake, GĐ4 batch):
     * a fresh turn, numbered after the latest one. The wake text itself
     * is in-memory only — the durable record stays in the sub_runs table,
     * so Main can read it back with get_completed_subagent_run.
     */
    private suspend fun startWake(conversationId: String, wakeText: String) {
        val turnId = UUID.randomUUID().toString()
        val turnNo = (db.messages().maxTurnNo(conversationId) ?: 0) + 1
        start(conversationId, turnId, wakeText = wakeText, wakeTurnNo = turnNo)
    }

    /**
     * Stop the running turn. [endKind] distinguishes intent: a real
     * Stop press is USER_STOP, while sending a new message/brief
     * that supersedes the turn is SUPERSEDED. Neither silences
     * media: stopping the agent ends the task only, playback
     * keeps playing until the user pauses it explicitly.
     */
    fun stop(conversationId: String, endKind: AgentRunEnd = AgentRunEnd.USER_STOP) {
        // Courier model: stopping abandons the running turn at once. Drop
        // it from the map and clear the active flag right now, so the
        // button flips back to Send immediately — even while the old
        // turn's network call is still stuck in connect. The cancelled job
        // unwinds in the background; its late results are discarded (see
        // the jobs[conversationId] !== myJob guard in run()).
        //
        // The turn is also settled right away, in the background: its
        // pending tool calls get Interrupted markers and its streaming
        // placeholder is removed (or kept with the partial text), so no
        // spinner may outlive the Stop press. The settle targets the turn
        // captured here, never "the latest turn", so a new turn started
        // right after the stop is never touched by it.
        val turnId = turnIds.remove(conversationId)
        jobs.remove(conversationId)?.cancel()
        _active.update { it - conversationId }
        if (turnId != null) {
            userStoppedTurns += turnId
            runCatching { onTurnEnded?.invoke(turnId, endKind) }
        }
        if (turnId != null) scope.launch {
            settleTurn(conversationId, turnId)
            // Như trên: lượt bị dừng cũng xuất file để file khớp Room.
            exportHistory(conversationId)
        }
    }

    /** Stop the turn with this id wherever it is (browser Stop, 12/12/2026). */
    fun stopTurn(turnId: String) {
        val conversationId = turnIds.entries.firstOrNull { it.value == turnId }?.key ?: return
        stop(conversationId)
    }

    /** Wait for any settle launched by a Stop press (or a supersede) to finish. A send right after a stop uses this so the next request is assembled only after the old turn's Interrupted markers are in the database. */
    suspend fun awaitSettled() {
        settleMutex.withLock { }
    }

    private suspend fun run(conversationId: String, turnId: String, repair: RepairMode = RepairMode.NONE, wakeText: String? = null, wakeTurnNo: Int? = null) {
        val msgDao = db.messages()
        // The job running this turn: late writes check it, so a turn that
        // was superseded by a send never writes into the new turn.
        val myJob = currentCoroutineContext()[Job]
        // Đợt 4: tin assistant và kết quả tool dùng chung số lượt của tin user
        // cùng lượt (đã gán khi gửi). Tạo lại (regenerate) giữ nguyên số cũ.
        // A wake turn has no user message, so its number comes from the
        // caller instead (wake, GĐ4 batch).
        val turnNo = wakeTurnNo ?: msgDao.getTurn(conversationId, turnId)
            .firstOrNull { it.role == "user" }?.turnNo ?: 0
        // Reasoning epoch captured at turn start: every row this turn
        // creates carries it, even if a history edit resets the
        // conversation while a sub-agent loop from this turn is still
        // unfinished. After the loop finishes those rows are pre-reset
        // and cut from later requests.
        val runReasoningEpoch = db.conversations().get(conversationId)?.reasoningEpoch ?: 0
        // Đặt tên + icon tự động (28/11/2026, làm lại 29/11/2026 theo
        // Agora): một request PHỤ riêng, chạy song song với lượt trả lời
        // chính, chỉ dùng tin user đầu tiên. Chỉ đủ điều kiện ở turn đầu
        // tiên của một hội thoại mới, chỉ khi option bật, và chỉ khi tên
        // lúc lượt bắt đầu vẫn là mặc định hoặc tên tạm từ tin đầu —
        // tính MỘT lần ở đầu lượt chạy, như dropToolTurnId. Wake turn
        // không có tin user nên không bao giờ đủ điều kiện. Không còn
        // inject gì vào lượt trả lời chính nữa: lượt có tool call / giao
        // việc cho sub cũng vẫn đặt tên được, vì request phụ không phụ
        // thuộc vào câu trả lời chính.
        val firstUserText = msgDao.getTurn(conversationId, turnId)
            .firstOrNull { it.role == "user" }?.text.orEmpty()
        val titleAtTurnStart = db.conversations().get(conversationId)?.title ?: DEFAULT_TITLE
        val autoNameEligible = settings.autoNameConversations.value &&
            wakeText == null && turnNo == 1 &&
            (isDefaultTitle(titleAtTurnStart) || titleAtTurnStart == temporaryTitle(firstUserText))
        // Fallback tin đầu không có text (29/11/2026, vd chỉ gửi ảnh):
        // tin đó có firstUserText rỗng nên KHÔNG gửi request naming với
        // <content></content> rỗng ở đầu lượt — model không thấy ảnh,
        // không có chữ nào để đặt tên, mà còn tự đặt tên xấu ("Empty
        // Conversation") rồi dính luôn. Chỉ hoãn lại: đợi lượt chính
        // trả lời xong rồi gửi naming sau, dùng câu trả lời chính làm
        // nội dung (xem nhánh kết thúc lượt bên dưới). Tin đầu có chữ
        // thì không hoãn — đặt tên song song ngay như cũ.
        val deferNaming = autoNameEligible && firstUserText.isBlank()
        if (autoNameEligible && !deferNaming) {
            launchNamingRequest(conversationId, turnNo, firstUserText, titleAtTurnStart, namingContent = firstUserText)
        } else if (settings.autoNameConversations.value && wakeText == null && turnNo == 1 && !deferNaming) {
            // Option bật, đúng lượt đầu, không phải wake turn, nhưng tên
            // lúc lượt bắt đầu đã không còn mặc định/tạm (đã có tên thật
            // hoặc user đổi tên tay) nên không đặt tên nữa — ghi thẻ log
            // nói rõ lý do, thay vì im lặng như trước (29/11/2026).
            val (namingProvider, namingModel) = settings.effectiveNamingModel()
                ?.let { (pid, m) -> (settings.provider(pid)?.name ?: pid) to m }
                ?: ("—" to "—")
            logNamingNotSent(
                conversationId, turnNo, namingProvider, namingModel,
                "title is already \"$titleAtTurnStart\" — naming only runs while the title is still the default or the temporary title",
            )
        }
        // Đợt E: tạo thư mục session ở lần gửi đầu tiên (như FPilot) — nếu
        // chưa có file session thì xuất trạng thái hiện tại của Room.
        historySync?.let { runCatching { it.ensureSession(conversationId) } }
        // Đợt bỏ provider: lượt tool gần nhất để bỏ khi Retry sau lỗi chữ ký
        // suy luận (DROP_LAST_TOOL_ROUND) — tính MỘT lần ở đầu lượt chạy, để
        // các vòng gọi tool mới trong lượt này không bị bỏ theo.
        val dropToolTurnId = if (repair == RepairMode.DROP_LAST_TOOL_ROUND) {
            msgDao.getAll(conversationId).filter { it.role == "tool" }.maxByOrNull { it.seq }?.turnId
        } else null
        var rounds = 0
        // Consecutive-error block (24/11/2026): one blocker per turn —
        // a tool that fails 3 times in a row (default) is switched off
        // for the rest of this turn. A new turn starts counting again.
        val errorBlocker = ToolErrorBlocker(settings.maxConsecutiveToolErrors.value)
        // Tool-round timeout (25/11/2026; redefined 12/12/2026, Duy):
        // the setting (default 3 minutes, no upper limit) is now a
        // MODEL-time budget — request sent to reply received,
        // accumulated across rounds. Tool execution and waiting for
        // the user's approval never drain it, so a slow page or a
        // slow approval cannot stop a run that did nothing wrong.
        // Main's turn loop is Main's own run — a sub run has its own
        // separate budget. A wide wall-clock cap (approval waits
        // excluded) remains only as an anti-hang net.
        val timeoutMinutes = settings.maxToolRoundTimeoutMinutes.value
        val timeBudget = ModelTimeBudget(timeoutMinutes * 60_000L, System.currentTimeMillis())
        while (true) {
            val conv = db.conversations().get(conversationId) ?: return
            val assistantId = UUID.randomUUID().toString()
            val base = MessageEntity(
                id = assistantId,
                conversationId = conversationId,
                turnId = turnId,
                turnNo = turnNo,
                seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                role = "assistant",
                text = "",
                status = "streaming",
                createdAt = System.currentTimeMillis(),
                reasoningEpoch = runReasoningEpoch,
            )
            msgDao.upsert(base)

            val text = StringBuilder()
            var calls: List<AiToolCall> = emptyList()
            // Chữ ký suy luận của Gemini kèm phần chữ của lượt này (Đợt fix
            // 12/11/2026): giữ lại để gửi ở request sau. Đặt lại mỗi vòng.
            var textSignature: String? = null
            // Suy luận của lượt này (Đợt provider 12/11/2026): tích lũy
            // riêng khỏi câu trả lời (AiEvent.Reasoning), replay JSON gửi
            // lại nguyên vẹn ở request sau (AiEvent.Replay). Đặt lại mỗi vòng.
            val reasoning = StringBuilder()
            var replayJson: String? = null
            var reasoningProvider: String? = null
            var error: String? = null
            var cancelled: CancellationException? = null
            // Danh sách tool của lượt này (null = chưa resolve); vòng gọi
            // tool sau khối try cũng cần nó để map tên gọi về uid.
            var exposed: List<com.example.byokchat.tools.ParsedTool>? = null
            try {
                // Nhà cung cấp và mô hình dùng cho mọi cuộc trò chuyện đều là lựa chọn toàn cục trong Settings.
                val cfg = settings.currentModelProvider()
                    ?: throw AiException("No AI provider is selected. Go to Settings → AI providers to add one, then tap the model name in the message box to choose a model.")
                if (cfg.apiKey.isBlank() && cfg.type != ProviderType.CUSTOM) {
                    throw AiException("The provider \"${cfg.name}\" has no API key yet. Enter the key in Settings.")
                }
                val model = settings.currentModel.value.orEmpty()
                if (model.isBlank()) throw AiException("No model is selected. Tap the model name in the message box to choose one.")
                if (!cfg.effectiveBaseUrl().startsWith("http")) {
                    throw AiException("The server address of \"${cfg.name}\" is not valid (it must start with http:// or https://).")
                }

                // Request đi theo bố cục Request panel (Đợt C): thẻ System
                // thay ô "Default system prompt"; thẻ Time BẬT thì dòng giờ
                // "Current time: YYYY-MM-DD HH:MM" được chèn vào cuối system
                // (RequestLayout.systemParts) — dòng giờ đổi mỗi phút nên cache
                // không dùng lại được khi thẻ bật. `time.now` vẫn là công cụ
                // bình thường trong danh sách Tools.
                val baseLayout = layoutStore?.effectiveLayout?.value
                    ?: RequestLayout.layoutFromSettings(settings.defaultSystemPrompt.value)
                val vars = RequestLayout.requestVars(model, cfg.name)
                // Đợt D: thẻ System/Free trỏ file được đọc lại mỗi lần gửi.
                // Đường RCP luôn chạy, kể cả khi chưa chọn playground folder
                // (fs == null, quyết định 13): reader trả về lỗi thay vì
                // crash — nguồn Text resolve bình thường (không cần đọc
                // file), nguồn File đọc lỗi thì đường lỗi đã có của RCP
                // chặn gửi. Không còn đường "legacy" offer tất cả tool.
                val readFile: (String) -> Result<String> = { path ->
                    runCatching { fs?.readCardFile(path) ?: error("No AI playground folder has been chosen.") }
                }
                val (layout, fileErrors) = withContext(Dispatchers.IO) { baseLayout.resolveFiles(readFile) }
                layoutStore?.setFileErrors(fileErrors)
                // RCP (17/11/2026): thẻ Tools chỉ chọn trong app — không
                // còn parse file tools.md. exposed là danh sách tool của
                // lượt này (tên + mô tả hiệu dụng, theo thứ tự registry),
                // để map tên gọi về uid và để tool không được chọn thì
                // không chạy được (xem ToolRegistry.execute). Thẻ chưa có
                // lựa chọn đã lưu thì mặc định chọn hết (đã lưu rỗng thì
                // không offer tool nào, như tắt thẻ — sửa 17/11/2026).
                val selectedUids = if (repair == RepairMode.NO_TOOLS) emptyList()
                else layout.toolsCard()?.takeIf { it.enabled }?.effectiveSelectedToolUids(tools.allUids()).orEmpty()
                // 19/11/2026: tools are one shared pool — who holds what
                // is the user's choice in the picker, never hardcoded.
                // One exception, decided by the user: wake_agent is a
                // sub-only tool (Main never wakes itself — it talks to
                // agents with delegate and recall), so even a saved
                // "all tools" choice must not offer it to Main.
                    .filter { it != SubAgentTools.WAKE_TOOL_UID }
                val defsForUids = tools.definitionsForUids(selectedUids)
                exposed = defsForUids.map { (uid, def) ->
                    com.example.byokchat.tools.ParsedTool(uid, def.name, def.description)
                }
                // Đợt bỏ provider: Retry NO_TOOLS thì không offer tool nào ở
                // lượt này (model trả lời từ chữ trong lịch sử).
                val toolDefs = if (repair == RepairMode.NO_TOOLS) emptyList()
                else layout.effectiveToolDefs(tools.definitions(exposed))
                val system = layout.systemText(vars)
                val budget = ContextBuilder.budget(
                    cfg, model, system,
                    toolDefs.sumOf { TokenEstimator.text(it.name + it.description + it.schema.toString()) },
                )
                val assembled = RequestAssembler.assemble(
                    layout = layout,
                    rows = msgDao.getAll(conversationId).filter { it.id != assistantId },
                    toolDefs = toolDefs,
                    budget = budget,
                    nameForUid = { uid -> tools.nameForUid(uid, exposed) },
                    vars = vars,
                    dropToolTurnId = dropToolTurnId,
                    currentReasoningEpoch = conv.reasoningEpoch,
                    // Never cut the unfinished loop's own reasoning:
                    // providers require it to continue the tool round.
                    activeTurnId = turnId,
                )
                // Đợt 6: Metadata (một nguồn duy nhất với previewAssembled):
                // cùng đọc settings.metadata. Tool luôn được gửi đủ, với mọi
                // hãng (effort theo từng hãng, không ép "none" chung nữa —
                // xem MetadataParams, đợt provider 12/11/2026).
                val metadata = settings.metadata.value
                val request = AiRequest(
                    model,
                    assembled.system,
                    // Wake turn (GĐ4 batch): the outcomes go inline as a
                    // user message on the FIRST round only, so Main can
                    // synthesize without recalling each run. Later rounds
                    // already carry the wake turn's own reply, so the text
                    // is not repeated.
                    if (wakeText != null && rounds == 0) assembled.sentMessages + AiMessage(Role.USER, wakeText) else assembled.sentMessages,
                    assembled.toolDefs,
                    cfg.maxOutputTokens,
                    metadata,
                    // Đợt fix 11/11/2026 (F1/F2): provider ghi session + số lượt
                    // vào request log để log theo từng chat.
                    sessionId = conversationId,
                    turnNo = turnNo,
                    cutReasoningProviders = assembled.messages
                        .map { it.message }
                        .filter { it.reasoningCut && !it.reasoningText.isNullOrBlank() }
                        .mapNotNull { it.reasoningProvider }
                        .toSet(),
                )

                var lastFlush = System.currentTimeMillis()
                var lastLive = 0L
                // Hãng đã sinh ra suy luận của lượt này (để lượt sau biết
                // replay JSON có dùng được không — hãng nào chỉ hãng đó đọc).
                reasoningProvider = when (cfg.type) {
                    ProviderType.OPENAI -> "openai"
                    ProviderType.CUSTOM -> "custom"
                    else -> null
                }
                // Model segment starts when the request goes out
                // (12/12/2026): assembly above is app time, not model
                // time. The segment is recorded even on error/cancel.
                val modelSegmentStart = System.currentTimeMillis()
                try {
                ProviderFactory.create(cfg, requestLog).stream(request).collect { ev ->
                    when (ev) {
                        is AiEvent.Text -> {
                            text.append(ev.delta)
                            ev.signature?.let { textSignature = it }
                            val now = System.currentTimeMillis()
                            if (now - lastLive >= LIVE_INTERVAL_MS) {
                                _live.update { it + (assistantId to text.toString()) }
                                // Held pending for the Browser pop; the
                                // previous round's pop stays up meanwhile.
                                browserNarration?.roundText(
                                    conversationId, "main", assistantId, text.toString(),
                                )
                                lastLive = now
                            }
                            if (now - lastFlush > DB_FLUSH_MS) {
                                msgDao.updateText(assistantId, text.toString())
                                lastFlush = now
                            }
                        }
                        is AiEvent.Reasoning -> reasoning.append(ev.delta)
                        is AiEvent.Replay -> replayJson = ev.json
                        is AiEvent.ToolCalls -> calls = ev.calls
                    }
                }
                } finally {
                    timeBudget.addModelSegment(modelSegmentStart, System.currentTimeMillis())
                }
            } catch (e: CancellationException) {
                cancelled = e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }

            calls = calls.map { it.copy(uid = tools.uidForName(it.name, exposed)) }

            // Câu trả lời chính giờ là nguyên văn, không còn dòng đặt tên
            // nào để tách (29/11/2026): tên + icon do request phụ riêng
            // sinh, không dính vào chữ này nữa.
            val replyText = text.toString()
            // The settled round text replaces the streamed pending
            // copy whole (a fast stream may never have ticked above).
            browserNarration?.roundText(conversationId, "main", assistantId, replyText)

            // A DB failure while persisting the answer used to escape run()
            // and end the turn silently (no error bubble, no notification).
            // Show it as the turn's error instead, and try to write it as
            // an error bubble (17/11/2026). A stopped or superseded turn
            // is left alone: settleTurn already owns its placeholder.
            var persistError: String? = null
            try {
                withContext(NonCancellable) {
                    // A stopped or superseded turn was already settled by
                    // settleTurn when the user pressed Stop (or sent the next
                    // message): its answer must not be written again here, or
                    // the deleted placeholder would come back as an error
                    // bubble. Only the job that still owns the conversation
                    // persists its answer.
                    if (jobs[conversationId] === myJob) {
                        // Show the complete text right away, then persist it and drop the in-memory copy.
                        if (replyText.isNotEmpty()) _live.update { it + (assistantId to replyText) }
                        when {
                            error != null -> msgDao.upsert(base.copy(text = replyText, status = "error", error = error))
                            replyText.isEmpty() && calls.isEmpty() ->
                                if (cancelled != null) msgDao.deleteById(assistantId)
                                else msgDao.upsert(base.copy(status = "error", error = "The AI returned no content."))
                            else -> msgDao.upsert(
                                base.copy(
                                    text = replyText,
                                    toolCallsJson = if (calls.isEmpty()) null else json.encodeToString(callsSer, calls),
                                    thoughtSignature = textSignature,
                                    // Đợt provider 12/11/2026: chỉ gắn hãng khi thật
                                    // sự có suy luận/replay (tin không có suy luận thì
                                    // để null như tin cũ).
                                    reasoningText = reasoning.toString().takeIf { it.isNotBlank() },
                                    reasoningReplay = replayJson,
                                    reasoningProvider = if (reasoning.isNotBlank() || replayJson != null) reasoningProvider else null,
                                    status = "done",
                                )
                            )
                        }
                        // Tên + icon do request phụ riêng ghi (xem
                        // launchNamingRequest), không ghi ở đây nữa.

                    } else if (replyText.isEmpty() && calls.isEmpty()) {
                        // The settle was missed or is still running (Stop pressed
                        // a moment ago): never resurrect anything here, but do
                        // not leave a bare streaming placeholder spinning
                        // forever either — drop it if it is still streaming.
                        // Serialized with settleTurn so a settle that is about
                        // to keep this message cannot be undone by this delete.
                        settleMutex.withLock {
                            val cur = msgDao.getAll(conversationId).firstOrNull { it.id == assistantId }
                            if (cur?.status == "streaming" && cur.text.isBlank()) msgDao.deleteById(assistantId)
                        }
                    }
                    db.conversations().touch(conversationId, System.currentTimeMillis())
                    _live.update { it - assistantId }
                }
            } catch (e: Exception) {
                val detail = e.message ?: e.javaClass.simpleName
                diagnosticsLog?.handoff("engine.persist.failed", conversationId, turnId, detail)
                _live.update { it - assistantId }
                if (cancelled == null && jobs[conversationId] === myJob) {
                    // The turn's own error (provider error / no content),
                    // or the save failure itself when the reply was fine.
                    val bubbleError = error ?: "Could not save the reply: $detail"
                    runCatching {
                        withContext(NonCancellable) {
                            msgDao.upsert(base.copy(text = replyText, status = "error", error = bubbleError))
                        }
                    }.onFailure {
                        // The error bubble could not be written either: drop
                        // the streaming placeholder so no spinner outlives
                        // the turn.
                        runCatching { withContext(NonCancellable) { msgDao.deleteById(assistantId) } }
                    }
                    if (error == null) persistError = bubbleError
                }
            }
            if (persistError != null) error = persistError
            cancelled?.let { throw it }
            if (error != null || calls.isEmpty()) {
                // No tool will run for this round, so its text is the
                // Browser pop now (a superseded turn never shows).
                if (jobs[conversationId] === myJob) {
                    browserNarration?.roundFinished(
                        conversationId, "main", assistantId, replyText,
                    )
                }
                // No "finished" notification for a turn the user stopped or
                // superseded — only the job that still owns the conversation
                // reports its finish.
                if (jobs[conversationId] === myJob) notifyFinished(conversationId, displayTitle(conv.title), success = error == null && replyText.isNotEmpty(), answer = replyText)
                // Fallback đặt tên cho tin đầu không có text (29/11/2026):
                // lượt chính đã trả lời xong, giờ mới có chữ để đặt tên.
                // Chỉ job còn sở hữu hội thoại mới gửi — lượt bị supersede
                // thì thôi. Lỗi hoặc câu trả lời cũng không có chữ (chỉ
                // tool call) thì không gửi request rỗng, giữ tên tạm
                // "Image" và ghi thẻ log "not sent" nói rõ lý do.
                if (deferNaming && jobs[conversationId] === myJob) {
                    if (error == null && replyText.isNotBlank()) {
                        launchNamingRequest(
                            conversationId, turnNo, firstUserText, titleAtTurnStart,
                            namingContent = namingContentFromReply(replyText),
                        )
                    } else {
                        val (namingProvider, namingModel) = settings.effectiveNamingModel()
                            ?.let { (pid, m) -> (settings.provider(pid)?.name ?: pid) to m }
                            ?: ("—" to "—")
                        logNamingNotSent(
                            conversationId, turnNo, namingProvider, namingModel,
                            if (error != null) "main turn ended with an error — no reply text to name from"
                            else "main reply has no text — first message had no text, so there is nothing to name from",
                        )
                    }
                }
                // Ghi file ở nền (Đợt fix 12/11/2026 — nút gửi): trả quyền cho
                // user ngay, không chờ ghi history.md xong mới tắt nút gửi.
                exportHistoryInBackground(conversationId, turnNo)
                return
            }

            // AI yêu cầu gọi công cụ: chạy rồi quay lại vòng lặp để AI đọc kết quả
            rounds++
            // Max vòng tool của Main (16/11/2026): chỉnh được ở Manage tools
            // (SettingsRepository.maxToolRounds, mặc định 12) — trước đây fix
            // cứng ở MAX_TOOL_ROUNDS, user không đổi được.
            val maxToolRounds = settings.maxToolRounds.value
            if (rounds > maxToolRounds) {
                msgDao.upsert(
                    base.copy(
                        id = UUID.randomUUID().toString(),
                        turnNo = turnNo,
                        seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                        status = "error",
                        text = "",
                        toolCallsJson = null,
                        error = "Stopped because the AI called tools for more than $maxToolRounds rounds in a row.",
                    )
                )
                browserNarration?.roundFinished(
                    conversationId, "main", assistantId, replyText,
                )
                notifyFinished(conversationId, displayTitle(conv.title), success = false, answer = "")
                // Ghi file ở nền (Đợt fix 12/11/2026 — nút gửi): như trên.
                exportHistoryInBackground(conversationId, turnNo)
                return
            }
            // Tool-round timeout (25/11/2026; model time only since
            // 12/12/2026): checked between rounds, like the round cap.
            // Tool time and approval waiting never count; the wide
            // wall cap is only an anti-hang net.
            val wallCapHit = !timeBudget.budgetExceeded() &&
                timeBudget.wallCapExceeded(System.currentTimeMillis())
            if (timeBudget.budgetExceeded() || wallCapHit) {
                msgDao.upsert(
                    base.copy(
                        id = UUID.randomUUID().toString(),
                        turnNo = turnNo,
                        seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                        status = "error",
                        text = "",
                        toolCallsJson = null,
                        error = if (wallCapHit)
                            "Stopped because the run's total working time passed the safety limit. Tool time counts toward that limit; waiting for your approval does not."
                        else
                            "Stopped because the model used more than $timeoutMinutes minute(s) of model time (Max tool-round timeout). Tool time and waiting for your approval do not count.",
                    )
                )
                browserNarration?.roundFinished(
                    conversationId, "main", assistantId, replyText,
                )
                notifyFinished(conversationId, displayTitle(conv.title), success = false, answer = "")
                exportHistoryInBackground(conversationId, turnNo)
                return
            }
            for (call in calls) {
                val toolUid = call.uid ?: tools.uidForName(call.name, exposed) ?: call.name
                // Pop down immediately before the tool runs; the
                // current round's text shows when the action is
                // executed (BrowserSession signal, before the settle)
                // or when the tool finishes, whichever comes first.
                browserNarration?.toolStarting(conversationId)
                val outcome = try {
                    errorBlocker.refusalFor(toolUid, call.name)?.let { refusal ->
                        ToolOutcome(toolUid, refusal, false)
                    } ?: tools.execute(call, turnId, exposed, conversationId)
                        .also { errorBlocker.recordOutcome(toolUid, it.isError, it.resultText) }
                } catch (e: CancellationException) {
                    browserNarration?.toolFinished(conversationId, "main", completed = false)
                    // The user stopped the turn mid-tool: mark every call of
                    // this round that has no result yet as Interrupted, so
                    // the next request stays valid and the model knows it was
                    // interrupted, not failed. Calls that already have a
                    // result are left alone.
                    writeInterruptedResults(msgDao, conversationId, turnId, turnNo, calls, calls.indexOf(call), runReasoningEpoch)
                    throw e
                } catch (e: Exception) {
                    browserNarration?.toolFinished(conversationId, "main", completed = false)
                    throw e
                }
                browserNarration?.toolFinished(conversationId, "main", completed = true)
                // Superseded by a send while this turn was running: the new
                // turn owns the conversation now, so this result is dropped
                // instead of landing in the new turn's history.
                if (jobs[conversationId] !== myJob) return
                timeBudget.addApprovalWait(outcome.approvalWaitMs)
                recordToolResult(msgDao, conversationId, turnId, turnNo, call, outcome, runReasoningEpoch)
            }
        }
    }

    /**
     * Record one tool result (16/11/2026): the only step between a sub
     * finishing and the next request, and a stuck write here used to hang
     * the whole turn with no error. The write is capped at
     * [TOOL_RESULT_UPSERT_TIMEOUT_MS]: on timeout, the failure is logged
     * and an error result is recorded instead, so the turn continues and
     * Main answers from history. If even that write fails, the turn still
     * continues — sanitize drops the orphan call and Main answers from
     * history. A genuine DB error is handled the same way (17/11/2026):
     * it used to escape and end the turn silently, with no error bubble.
     * A genuine user Stop is NOT caught here (only the timeout and the DB
     * error are): its cancellation still propagates and settleTurn writes
     * the Interrupted marker, as before.
     */
    private suspend fun recordToolResult(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int,
    ) {
        val startedAt = System.currentTimeMillis()
        diagnosticsLog?.handoff("engine.tool-result.upsert.start", conversationId, turnId, "tool=${call.name}")
        val recorded = try {
            withTimeout(TOOL_RESULT_UPSERT_TIMEOUT_MS) {
                msgDao.upsert(toolResultEntity(msgDao, conversationId, turnId, turnNo, call, outcome, reasoningEpoch))
            }
            true
        } catch (e: TimeoutCancellationException) {
            diagnosticsLog?.handoff(
                "engine.tool-result.upsert.timeout", conversationId, turnId,
                "tool=${call.name} after=${System.currentTimeMillis() - startedAt}ms",
            )
            recordErrorToolResult(msgDao, conversationId, turnId, turnNo, call, outcome, reasoningEpoch)
        } catch (e: CancellationException) {
            // A genuine user Stop: never swallowed here — it propagates so
            // settleTurn can write the Interrupted marker.
            throw e
        } catch (e: Exception) {
            // A genuine DB error (not a timeout): the turn used to end
            // silently here. Record an error result instead, so the turn
            // continues and Main answers from history.
            diagnosticsLog?.handoff(
                "engine.tool-result.upsert.failed", conversationId, turnId,
                "tool=${call.name} after=${System.currentTimeMillis() - startedAt}ms ${e.message ?: e.javaClass.simpleName}",
            )
            recordErrorToolResult(msgDao, conversationId, turnId, turnNo, call, outcome, reasoningEpoch)
        }
        if (recorded) {
            diagnosticsLog?.handoff(
                "engine.tool-result.upsert.end", conversationId, turnId,
                "tool=${call.name} took=${System.currentTimeMillis() - startedAt}ms",
            )
        } else {
            diagnosticsLog?.handoff(
                "engine.tool-result.upsert.gave-up", conversationId, turnId,
                "tool=${call.name} — continuing without the result; the orphan call will be dropped from the next request",
            )
        }
    }

    /**
     * Best-effort fallback for [recordToolResult]: record the tool result
     * as an error (the model is told the report could not be saved).
     * Returns false when even that write fails — the caller then continues
     * without the result and sanitize drops the orphan call, so the turn
     * still continues instead of ending silently.
     */
    private suspend fun recordErrorToolResult(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int,
    ): Boolean = runCatching {
        withTimeout(TOOL_RESULT_UPSERT_TIMEOUT_MS) {
            msgDao.upsert(
                toolResultEntity(
                    msgDao, conversationId, turnId, turnNo, call,
                    outcome.copy(resultText = ModelFacingText.subResultNotRecorded(call.name), isError = true),
                    reasoningEpoch,
                ),
            )
        }
    }.onFailure {
        diagnosticsLog?.handoff(
            "engine.tool-result.error-upsert.failed", conversationId, turnId,
            "tool=${call.name} ${it.message ?: it.javaClass.simpleName}",
        )
    }.isSuccess

    /** One tool-result message row. Built inside the timeout so the seq read is capped too. */
    private suspend fun toolResultEntity(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int,
    ): MessageEntity = MessageEntity(
        id = UUID.randomUUID().toString(),
        conversationId = conversationId,
        turnId = turnId,
        turnNo = turnNo,
        seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
        role = "tool",
        text = outcome.resultText,
        // C2: a tool screenshot rides on the result row; ContextBuilder
        // sends it as an image message right after the result.
        imagePaths = encodeImages(outcome.imagePaths),
        toolCallId = call.id,
        toolUid = outcome.uid,
        toolName = call.name,
        toolIsError = outcome.isError,
        approvalWaitMs = outcome.approvalWaitMs,
        createdAt = System.currentTimeMillis(),
        reasoningEpoch = reasoningEpoch,
    )

    /**
     * Write "Interrupted by the user." tool results for the calls of a round
     * that have none yet (Stop press mid-tool, or a send that superseded the
     * turn). Skips calls that already have a result, so the marker is never
     * written twice for one call.
     *
     * The check-then-write is serialized: a Stop press, a superseding send
     * and the unwinding old job can all write markers for the same turn at
     * once, and without the lock two of them could read the same "existing"
     * set and write the same marker twice. The write runs NonCancellable
     * so a cancelled job still lands its markers instead of dropping them.
     */
    private suspend fun writeInterruptedResults(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        calls: List<AiToolCall>,
        fromIndex: Int,
        reasoningEpoch: Int,
    ) = withContext(NonCancellable) {
        interruptedWriteMutex.withLock {
            writeInterruptedResultsLocked(msgDao, conversationId, turnId, turnNo, calls, fromIndex, reasoningEpoch)
        }
    }

    private suspend fun writeInterruptedResultsLocked(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        calls: List<AiToolCall>,
        fromIndex: Int,
        reasoningEpoch: Int,
    ) {
        if (calls.isEmpty()) return
        val existing = msgDao.getAll(conversationId)
            .filter { it.role == "tool" }
            .mapNotNull { it.toolCallId }
            .toSet()
        for (call in calls.subList(fromIndex.coerceIn(0, calls.size), calls.size)) {
            if (call.id in existing) continue
            msgDao.upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                    role = "tool",
                    text = ModelFacingText.INTERRUPTED,
                    toolCallId = call.id,
                    toolUid = call.uid,
                    toolName = call.name,
                    toolIsError = false,
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = reasoningEpoch,
                )
            )
        }
    }

    /**
     * Settle a turn the user stopped (or that a send superseded), right away
     * instead of waiting for its stuck network call to unwind: pending tool
     * calls get Interrupted markers, and a streaming placeholder with no
     * text disappears — or, if text already arrived, it stays as a finished
     * answer with that partial text. Nothing is shown as an error and no
     * spinner outlives the Stop press. Targets exactly [turnId], so a new
     * turn started right after the stop is never touched. Idempotent: safe
     * to run for a turn that was already settled (or deleted by a
     * regenerate).
     */
    private suspend fun settleTurn(conversationId: String, turnId: String) {
        settleMutex.withLock {
            markTurnInterrupted(conversationId, turnId)
            settleStreamingMessages(conversationId, turnId)
        }
    }

    /** Interrupted markers for one turn's tool calls that have no result yet. Does nothing when the turn called no tools, or when every call already has a result. */
    private suspend fun markTurnInterrupted(conversationId: String, turnId: String) {
        val msgDao = db.messages()
        val turnRows = msgDao.getAll(conversationId).filter { it.turnId == turnId }
        val turnNo = turnRows.firstOrNull { it.role == "assistant" }?.turnNo ?: return
        val calls = turnRows.filter { it.role == "assistant" }.flatMap { m ->
            runCatching { json.decodeFromString(callsSer, m.toolCallsJson ?: "[]") }.getOrDefault(emptyList())
        }
        // Markers belong to the stopped turn's epoch, derived from
        // its existing rows — not to any reset that happened after Stop.
        val epoch = turnRows.maxOfOrNull { it.reasoningEpoch } ?: 0
        writeInterruptedResults(msgDao, conversationId, turnId, turnNo, calls, 0, epoch)
    }

    /**
     * The streaming placeholder of a stopped turn: gone when nothing arrived
     * yet, kept as a finished answer with the partial text otherwise. The
     * in-memory live text is dropped either way — the database now holds the
     * final state, so the message stops being a spinner and starts being
     * its content (or nothing at all).
     */
    private suspend fun settleStreamingMessages(conversationId: String, turnId: String) {
        val msgDao = db.messages()
        val live = _live.value
        for (m in msgDao.getAll(conversationId).filter { it.turnId == turnId && it.role == "assistant" && it.status == "streaming" }) {
            val text = live[m.id]?.takeIf { it.isNotBlank() } ?: m.text
            val calls = runCatching { json.decodeFromString(callsSer, m.toolCallsJson ?: "[]") }.getOrDefault(emptyList())
            if (text.isBlank() && calls.isEmpty()) {
                msgDao.deleteById(m.id)
            } else {
                msgDao.upsert(m.copy(text = text, status = "done"))
            }
            _live.update { it - m.id }
        }
    }

    /** Báo cho người dùng khi AI trả lời xong (hoặc lỗi) mà app không đang hiện. Không gọi khi người dùng bấm Dừng. */
    /** Xuất lịch sử ra history.md + history.meta.json trong Session storage (Đợt E).
     * Sửa trong app thì ghi ra ngay (ghi .md trước rồi .meta.json, verify bằng
     * đọc lại — xem HistorySync.export). Best-effort. */
    suspend fun exportHistory(conversationId: String) {
        if (historySync != null) {
            historySync.export(conversationId)
            return
        }
        val f = fs ?: return
        HistoryExporter.exportHistory(f, db, conversationId)
    }

    /**
     * Xuất sau khi một lượt vừa xong (Đợt fix 12/11/2026): thử append lượt đó
     * vào cuối file trước; không append được thì ghi đủ. Sửa giữa (edit/xóa/
     * hoàn tác) thì dùng [exportHistory] không số lượt — luôn ghi đủ.
     *
     * Đợt fix 12/11/2026 (nút gửi): hàm này CHỈ gọi qua
     * [exportHistoryInBackground] ở cuối lượt — không chờ ghi file xong mới
     * trả quyền cho user.
     */
    suspend fun exportHistory(conversationId: String, turnNo: Int) {
        if (historySync != null) {
            if (historySync.appendTurn(conversationId, turnNo)) return
            historySync.export(conversationId)
            return
        }
        val f = fs ?: return
        HistoryExporter.exportHistory(f, db, conversationId)
    }

    /**
     * Ghi history.md + history.meta.json ở nền sau khi một lượt xong (Đợt fix
     * 12/11/2026 — nút gửi): `run()` trả về ngay để nút gửi trở lại, file ghi
     * xong ở nền trong scope của engine (sống lâu hơn từng coroutine `run()`),
     * nên user gõ/bấm gửi lượt tiếp theo được luôn. Tin đã lưu vào Room TRƯỚC
     * khi trả về nên dù ghi file còn đang chạy nền thì tin vẫn an toàn. Các
     * lần ghi xếp hàng một trong HistorySync (writeMutex) nên không đụng nhau
     * khi user gửi lượt mới trong lúc lượt cũ chưa ghi xong. Best-effort như
     * [exportHistory]: lỗi ghi được nuốt bên trong, không ném ra ngoài.
     */
    private fun exportHistoryInBackground(conversationId: String, turnNo: Int) {
        scope.launch { exportHistory(conversationId, turnNo) }
    }

    /**
     * Request phụ đặt tên + icon (29/11/2026, theo Agora): chạy song
     * song với lượt trả lời chính, trong scope của engine nên không
     * chặn lượt chính và không bị lượt chính chặn. Chỉ dùng tin user
     * đầu tiên, model đặt tên đã chọn (mặc định = model chính), không
     * tool, effort NONE, max 256 token — chỉ đủ cho một JSON object.
     * Wording prompt JSON cuối cùng Duy chốt 29/11/2026, xem
     * [NAMING_SYSTEM_PROMPT]/[namingUserPrompt]: tin user bọc trong cặp
     * thẻ XML <content>...</content>.
     * Lỗi ở đây không bao giờ làm hỏng lượt chính: mọi exception đều
     * nuốt, tên tạm ở lại (fallback). Chữ trả về không ghi vào chat,
     * history hay thông báo — chỉ parse JSON rồi ghi tên/icon bằng CAS.
     * Nhưng lỗi KHÔNG nuốt lặng nữa (29/11/2026): kết quả parse / lỗi
     * request đều ghi vào note của chính thẻ log naming
     * ([recordNamingOutcome]) để debug được lúc được lúc không; request
     * không gửi được thì ghi thẻ log nói rõ lý do ([logNamingNotSent]).
     *
     * Effort của request naming (sửa 29/11/2026 — lỗi compatibility với
     * OpenAI-compatible): dùng đúng effort user chọn ở thẻ Metadata, như
     * lượt chính, KHÔNG ép NONE nữa. Ép NONE gửi `reasoning_effort:
     * "none"` sang Custom — Groq từ chối với 400 vì gpt-oss-120b chỉ
     * nhận low/medium/high ("none" chỉ Qwen 3 mới nhận; tài liệu Groq),
     * trong khi Gemini bỏ qua trường này nên chỉ dòng Gemini chạy được.
     * Dùng effort của lượt chính thì naming chạy được ở đúng những chỗ
     * lượt chính chạy được. maxOutputTokens 1024 thay cho 256: token suy
     * luận tính vào cap này ở model reasoning, 256 có thể cắt mất JSON.
     *
     * [namingContent] là nội dung đưa vào prompt — thường là tin user
     * đầu tiên, nhưng ở fallback tin đầu không có text thì là 500 ký tự
     * đầu của câu trả lời chính. Tách riêng khỏi [firstUserText] vì
     * [firstUserText] còn dùng để kiểm tra CAS trong [applyAutoName]
     * (tên tạm tính từ tin đầu): thay nó bằng câu trả lời thì CAS kiểm
     * tra temporaryTitle(câu trả lời) != "Image" nên tên không bao giờ
     * được áp.
     */
    private fun launchNamingRequest(
        conversationId: String,
        turnNo: Int,
        firstUserText: String,
        titleAtTurnStart: String,
        namingContent: String,
    ) {
        val naming = settings.effectiveNamingModel()
        if (naming == null) {
            logNamingNotSent(conversationId, turnNo, "—", "—", "no naming model selected — no main model chosen")
            return
        }
        val cfg = settings.provider(naming.first)
        if (cfg == null) {
            logNamingNotSent(conversationId, turnNo, naming.first, naming.second, "naming provider \"${naming.first}\" not found")
            return
        }
        if (cfg.apiKey.isBlank() && cfg.type != ProviderType.CUSTOM) {
            logNamingNotSent(conversationId, turnNo, cfg.name, naming.second, "API key is blank for provider \"${cfg.name}\"")
            return
        }
        if (!cfg.effectiveBaseUrl().startsWith("http")) {
            logNamingNotSent(conversationId, turnNo, cfg.name, naming.second, "base URL \"${cfg.effectiveBaseUrl()}\" is not http(s)")
            return
        }
        scope.launch {
            // Ghi mốc thời gian TRƯỚC khi stream chạy: thẻ log được tạo
            // trong provider (beginRequest) lúc request thực sự gửi đi,
            // nên tìm lại thẻ theo mốc này thì đúng thẻ này, không nhầm
            // sang request naming của lượt regenerate (nếu có).
            val launchedAt = System.currentTimeMillis()
            var rawText = ""
            var parsed: AutoName? = null
            var applied = false
            var failure: Throwable? = null
            runCatching {
                val text = StringBuilder()
                val request = AiRequest(
                    model = naming.second,
                    system = NAMING_SYSTEM_PROMPT,
                    messages = listOf(AiMessage(Role.USER, namingUserPrompt(namingContent))),
                    tools = emptyList(),
                    maxOutputTokens = 1024,
                    metadata = MetadataParams(
                        effort = settings.metadata.value.effort,
                    ),
                    sessionId = conversationId,
                    turnNo = turnNo,
                    logKind = REQUEST_LOG_KIND_NAMING,
                )
                ProviderFactory.create(cfg, requestLog).stream(request).collect { ev ->
                    if (ev is AiEvent.Text) text.append(ev.delta)
                }
                rawText = text.toString()
                parsed = parseAutoNameJson(rawText)
                parsed?.let { applied = applyAutoName(conversationId, titleAtTurnStart, firstUserText, it) }
            }.onFailure { failure = it }
            recordNamingOutcome(conversationId, turnNo, launchedAt, cfg.name, naming.second, rawText, parsed, applied, failure)
        }
    }

    /**
     * Ghi một thẻ log khi request naming KHÔNG được gửi (29/11/2026):
     * thẻ "Naming · Turn N" với body `{"naming": "not sent", "reason":
     * ...}` và note nói rõ lý do — để debug được request có gửi hay
     * không, và nếu không thì vì sao, thay vì im lặng. Chỉ ghi khi user
     * đã bật auto-name và đang ở lượt đầu (là lúc naming được trông đợi);
     * các lượt sau không ghi để khỏi spam log. Chạy nền, không chặn lượt
     * chính; log tắt thì không ghi gì.
     */
    private fun logNamingNotSent(conversationId: String, turnNo: Int, provider: String, model: String, reason: String) {
        val log = requestLog ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val body = buildJsonObject {
                        put("naming", "not sent")
                        put("reason", reason)
                    }
                    val id = log.beginRequest(provider, model, body, sessionId = conversationId, turnNo = turnNo, kind = REQUEST_LOG_KIND_NAMING)
                    if (id >= 0) log.setNote(id, conversationId, "Naming result: not sent — $reason")
                }
            }
        }
    }

    /**
     * Ghi kết quả của request phụ đặt tên vào note của chính thẻ log
     * naming của nó (29/11/2026 — để debug lúc được lúc không):
     * - request lỗi → message của exception (provider đã ghi HTTP /
     *   response thô / usage vào thẻ, đây chỉ thêm dòng kết luận);
     * - parse được → tên + icon đã lấy, và tên có được áp dụng không
     *   (false = user đã đổi tên tay trong lúc model trả lời, CAS giữ
     *   tên tay — không phải lỗi);
     * - parse không được → chữ thô model trả về (cắt 500 ký tự) để thấy
     *   nó trả sai format ở đâu; tên tạm ở lại.
     * Tìm thẻ theo kind + turnNo + mốc thời gian gửi: mỗi hội thoại chỉ
     * có tối đa một request naming đang chạy nên không nhầm thẻ khác.
     * Không tìm thấy thẻ mà request đã lỗi trước khi gửi (vd provider
     * kiểm tra effort rồi ném lỗi trước cả beginRequest) thì ghi một thẻ
     * "not sent" nói rõ lỗi đó — trường hợp này không có request nào
     * được gửi nên không thể có thẻ thường. Log tắt thì bỏ qua — log
     * không bao giờ làm hỏng lượt chính.
     */
    private suspend fun recordNamingOutcome(
        conversationId: String,
        turnNo: Int,
        launchedAt: Long,
        provider: String,
        model: String,
        rawText: String,
        parsed: AutoName?,
        applied: Boolean,
        failure: Throwable?,
    ) {
        val log = requestLog ?: return
        val note = when {
            failure != null -> "Naming result: request failed — ${failure.message ?: failure::class.simpleName}"
            parsed != null -> buildString {
                append("Naming result: title=\"${parsed.title}\" icon=${parsed.iconEmoji ?: "(none)"}")
                append(if (applied) " — applied." else " — not applied (title changed meanwhile, kept as is).")
            }
            rawText.isBlank() -> "Naming result: no text received — model returned no content (see raw response in this entry)."
            else -> "Naming result: could not parse JSON from: ${rawText.take(500)}"
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val entry = log.entries(conversationId).firstOrNull {
                    it.kind == REQUEST_LOG_KIND_NAMING && it.turnNo == turnNo && it.timeMillis >= launchedAt
                }
                if (entry != null) {
                    log.setNote(entry.id, entry.sessionId, note)
                } else if (failure != null) {
                    // Lỗi trước khi provider kịp ghi log (chưa gửi gì) —
                    // vẫn phải để lại dấu vết, không nuốt lặng.
                    logNamingNotSent(conversationId, turnNo, provider, model, "request failed before send — ${failure.message ?: failure::class.simpleName}")
                }
            }
        }
    }

    /**
     * Ghi tên + icon tự động (28/11/2026): chỉ ghi khi tên lúc lượt bắt
     * đầu vẫn là mặc định hoặc tên tạm từ tin đầu — nếu user đổi tên tay
     * sau đó thì không đè. Ghi bằng CAS ở tầng DAO
     * ([ConversationDao.renameIfUnchanged]): UPDATE chỉ khớp khi title
     * hiện tại đúng bằng [expectedTitle], nên cả đổi tên tay trong lúc
     * model đang trả lời cũng được giữ. Trả về true khi đã ghi.
     */
    private suspend fun applyAutoName(conversationId: String, expectedTitle: String, firstUserText: String, name: AutoName): Boolean {
        if (!isDefaultTitle(expectedTitle) && expectedTitle != temporaryTitle(firstUserText)) return false
        return db.conversations().renameIfUnchanged(conversationId, expectedTitle, name.title, name.iconEmoji) > 0
    }

    private fun notifyFinished(conversationId: String, title: String, success: Boolean, answer: String) {
        if (AppVisibility.inForeground) return
        val preview = if (success) answer.trim().replace("\n", " ").take(100) else "Couldn't answer. Open the app to see the error."
        notifier.notifyAnswer(conversationId, title, preview)
    }

    companion object {
        /** Mặc định cho SettingsRepository.maxToolRounds (chỉnh được ở Manage tools). */
        const val MAX_TOOL_ROUNDS = 12
        /**
         * Live-text throttle (08/12/2026, Duy): the UI re-renders the
         * streaming message on every live update, so updates come at
         * most every ~200ms (not on every chunk) — with heavy blocks
         * (tables, HTML) deferred to placeholders until the stream
         * finishes, this is what keeps fast streaming from janking.
         */
        private const val LIVE_INTERVAL_MS = 200L
        private const val DB_FLUSH_MS = 3000L
        /**
         * Cap on recording one tool result (16/11/2026): a stuck write
         * here used to hang the whole turn with no error — the sub had
         * finished, its result was never recorded, and the next request
         * was never built. 30s is far above a normal local write and far
         * below "forever": on timeout the turn records an error result
         * instead and continues. Only this write is capped — never the
         * tool run itself (a legit sub run can take minutes).
         */
        const val TOOL_RESULT_UPSERT_TIMEOUT_MS = 30_000L
    }
}
