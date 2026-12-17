package com.example.byokchat

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.byokchat.browser.AdBlockManager
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.BrowserSession
import com.example.byokchat.browser.BrowserSessionGatewayAdapter
import com.example.byokchat.chat.AppVisibility
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.chat.ChatEngine
import com.example.byokchat.chat.ChatNotifier
import com.example.byokchat.chat.DiagnosticsLog
import com.example.byokchat.chat.HistorySync
import com.example.byokchat.chat.SubAgentRunner
import com.example.byokchat.chat.SubAgentStore
import com.example.byokchat.chat.GenerationService
import com.example.byokchat.chat.ChatOps
import com.example.byokchat.media.MediaPlayback
import com.example.byokchat.media.RecentlyPlayedStore
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.ConversationRepository
import com.example.byokchat.data.RoomRecentlyPlayedStorage
import com.example.byokchat.data.RequestLayoutStore
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.tools.AskUserBroker
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.BrowserDeps
import com.example.byokchat.tools.WebTools
import com.example.byokchat.tools.ConfirmationBroker
import com.example.byokchat.tools.PermissionBroker
import com.example.byokchat.tools.ToolEnv
import com.example.byokchat.tools.ToolPrefs
import com.example.byokchat.tools.ToolProgressBroker
import com.example.byokchat.tools.ToolRegistry
import com.example.byokchat.tools.WorkspaceFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.debug.DebugProbes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class App : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        installCoroutineDebugProbes()
        container = AppContainer(this)
        // Warm the ad/tracker filtering at app start, in the
        // background, so the first page load does not wait on list
        // or engine loading (audit 16/12/2026): engines load from
        // disk (host table first, then deserialize) and, when
        // filtering is enabled in settings, due list downloads /
        // refresh start now too. Nothing here blocks startup, and
        // a user who turned both toggles off downloads nothing.
        AdBlockManager.init(this)
        val browserSettings = container.browserSession.browserSettings()
        if (AdBlockManager.shouldWarmUp(
                browserSettings.adBlock, browserSettings.hideNotices,
            )
        ) {
            AdBlockManager.ensureUpdating()
        }
        CoroutineScope(Dispatchers.IO).launch {
            container.db.messages().markInterrupted()
            container.fs.refresh()
        }
        keepServiceWhileAnswering()
    }

    /**
     * Coroutine debug probes (16/11/2026, diagnostic-only): installed once
     * at startup, before any coroutine is created, so a later coroutine
     * dump can show where a parked coroutine is suspended — a thread dump
     * cannot show that (a suspended coroutine has no thread and no stack).
     * Creation stacktraces are recorded too, so the dump also shows where
     * each coroutine was created. It slows coroutine creation down; that
     * overhead is accepted while the sub-agent handoff stall is being
     * diagnosed. Best-effort: if install ever fails (e.g. the hooks were
     * stripped), the app still starts and DiagnosticsLog.coroutineDump()
     * degrades to a note line instead of a dump.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun installCoroutineDebugProbes() {
        runCatching {
            DebugProbes.enableCreationStackTraces = true
            DebugProbes.install()
        }
    }

    /** Có cuộc trò chuyện đang được AI trả lời -> bật dịch vụ nền; hết -> tắt. */
    private fun keepServiceWhileAnswering() {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            container.engine.activeConversations
                .map { it.isNotEmpty() }
                .distinctUntilChanged()
                .collectLatest { active ->
                    val intent = Intent(this@App, GenerationService::class.java)
                    if (active) {
                        try {
                            ContextCompat.startForegroundService(this@App, intent)
                            container.foregroundServiceError.value = null
                        } catch (e: IllegalStateException) {
                            // Hệ thống từ chối bật dịch vụ nền: việc trả lời vẫn tiếp tục như cũ, nhưng ghi lại lý do.
                            val reason = e.javaClass.simpleName + ": " + (e.message ?: "unknown reason")
                            container.foregroundServiceError.value = reason
                            Log.w("Tov", "Could not start the background service: $reason")
                        }
                    } else {
                        // Chờ một chút để dịch vụ kịp báo "đang chạy" với hệ thống trước khi tắt (tránh lỗi khi bấm Dừng ngay).
                        delay(1500)
                        stopService(intent)
                    }
                }
        }
    }
}

class AppContainer(val context: Context) {
    val db: AppDatabase = AppDatabase.create(context)
    val settings = SettingsRepository(context)
    val fs = WorkspaceFs(context, settings)
    val permissions = PermissionBroker(context)
    val confirmations = ConfirmationBroker()
    /** Ask-the-user broker (human-in-the-loop, 08/12/2026): the ask_user tool suspends on it until the user answers or skips. */
    val askUser = AskUserBroker()
    /** Live progress of running tool calls (download %, shown in the tool card). */
    val toolProgress = ToolProgressBroker()
    val toolPrefs = ToolPrefs(context)
    private val env = ToolEnv(context, fs, db, settings, permissions, toolProgress)
    /** Sub-agent team (Phase 3): loaded from agents.json in the app's private files dir; the team starts empty and the user adds agents in the Agent settings screen, which edits that file. Declared before the registry because the delegate tool is built from the loaded team. */
    val agentStore = SubAgentStore(java.io.File(context.filesDir, SubAgentStore.FILE_NAME))
    /** Diagnostic log (16/11/2026): the delegate handoff steps, shown on the Diagnostics screen. Declared before the registry because the delegate tool logs through it. */
    val diagnosticsLog = DiagnosticsLog(java.io.File(context.filesDir, "diagnostics-log"))
    /** Web-session vault (brief §5 layer 1): encrypted logins, exact-host match only. */
    val browserVault = BrowserVault.create(context)
    /** Web-session audit log (brief §5 layer 8): append-only per-session file. */
    val browserAuditLog = BrowserAuditLog.create(context)
    /**
     * Browser narration pop timing (17/12/2026), shared by Main, the
     * subs and the browser session's action-executed signal.
     */
    val browserNarration = BrowserNarrationGate()
    /**
     * Web browsing session (web-session MVP, 11/12/2026): single owner of the WebView + tab/ownership state.
     * Declared before the registry because ToolRegistry builds the web.* tools at construction from
     * `browserDeps` (see below) — the session must already exist then.
     */
    val browserSession = BrowserSession(context, settings, browserVault, browserAuditLog)
    /** Nhật ký request/response (Đợt B): ghi ra file trong bộ nhớ riêng của app. Moved above the registry (11/12/2026): the script interpreter deps need it at registry construction time. */
    val requestLog = RequestLog(java.io.File(context.filesDir, "request-log"), enabled = { settings.requestLogEnabled.value })
    val registry = ToolRegistry(env, toolPrefs, confirmations, { agentStore.team.value.agents }, diagnosticsLog, agentStore = { agentStore }, askUserBroker = askUser, browserDeps = BrowserDeps(
            BrowserSessionGatewayAdapter(browserSession),
            WebTools.interpreterDeps(settings, requestLog),
            browserVault,
            browserAuditLog,
            // The session's BrowserStore is the on-device user script
            // store, so tools and the Browser settings UI share it.
            userScripts = browserSession.store,
        ))
    /** Phát nhạc (kế hoạch media player): một controller duy nhất cho tool, service và UI. */
    val media = MediaPlayback(context)
    /** Những bài AI đã phát trong từng cuộc trò chuyện ("Recently played", menu ⋮): lưu vào DB (bảng recently_played) nên không mất khi app bị kill; store giữ một bản sao trong bộ nhớ để UI đọc ngay. */
    val recentlyPlayed = RecentlyPlayedStore(RoomRecentlyPlayedStorage(db.recentlyPlayed()))
    val notifier = ChatNotifier(context)
    /** Bố cục Request panel (Đợt C): danh sách thẻ toàn cục, lưu SharedPreferences. */
    val layoutStore = RequestLayoutStore(context, settings)
    /** Đồng bộ hai chiều history.md (Đợt E): hash + parse khi mở chat + ghi ra ngay khi sửa trong app. */
    val historySync = HistorySync(context, db, fs)
    /** Sub-agent runner (Phase 2): runs a sub synchronously inside Main's turn; the delegate tool calls it through the registry. Declared after historySync because it takes historySync as a constructor argument (Phase 4 fix, 18/11/2026). */
    val subRunner = SubAgentRunner(settings, db, registry, fs, requestLog, diagnosticsLog, historySync, browserNarration = browserNarration)
    val engine = ChatEngine(db, settings, registry, notifier, requestLog, layoutStore, fs, historySync, diagnosticsLog, browserNarration = browserNarration)

    /** Mở cuộc trò chuyện được yêu cầu từ thông báo (MainActivity ghi vào, AppNav đọc rồi xóa). */
    val pendingConversation = MutableStateFlow<String?>(null)

    /**
     * A link shared into Tov (ACTION_SEND text / ACTION_VIEW http(s),
     * 17/12/2026): MainActivity extracts the URL and writes it here,
     * AppNav opens it in a new user tab (private from the AI) in the
     * Browser and clears it. A StateFlow like [pendingConversation],
     * so a cold start holds the link until the UI is ready.
     */
    val pendingBrowserUrl = MutableStateFlow<String?>(null)

    /** Lúc (ms, giờ hệ thống) danh sách mô hình được làm mới thành công lần gần nhất; 0 = chưa. */
    @Volatile var modelsRefreshedAt = 0L

    /** Lý do hệ thống từ chối bật dịch vụ nền (nếu có), để tra cứu khi báo cáo. */
    val foregroundServiceError = MutableStateFlow<String?>(null)
    val conversations = ConversationRepository(db)
    val ops = ChatOps(db)

    init {
        // Edit history became app-wide after a short-lived
        // per-conversation build. Seed the global switch once from any
        // legacy enabled conversation, then clear the dormant flags so
        // SettingsRepository is the only source of truth. An explicit
        // toggle before this finishes wins and is never overwritten.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val legacyEnabled = db.conversations().anyLegacyHistoryEditingEnabled()
            settings.seedHistoryEditingEnabledIfAbsent(legacyEnabled)
            db.conversations().clearLegacyHistoryEditingEnabled()
        }
        // Background playback is event-based (page media signals
        // probe only their tab); nothing to start or poll here.
        // The delegate tool runs the sub through this runner (the runner
        // needs the registry for the sub's own tools, so it is set here,
        // after both are built).
        registry.subRunner = subRunner
        // Wake Main (GĐ4 batch): finished subs report to the engine, which
        // wakes Main with their outcomes when the chat is free.
        subRunner.onWake = { conv, outcomes -> engine.requestWake(conv, outcomes) }
        // Unified run lifecycle (Duy, 12/12/2026): every run end
        // closes that run's browser task; browser Stop stops the
        // driving run. No path leaves the browser AgentDriving.
        subRunner.onRunEnded = { runKey, kind -> browserSession.endAgentRun(runKey, kind) }
        engine.onTurnEnded = { turnId, kind ->
            browserSession.endAgentRun("main:$turnId", kind)
        }
        // Navigate/action executed (before the page settles): the
        // current round's narration pop shows now.
        browserSession.onAgentActionExecuted = { conversationId ->
            if (conversationId != null) browserNarration.actionExecuted(conversationId)
        }
        browserSession.onUserStopBrowser = { runKey ->
            when {
                runKey == null -> Unit
                runKey.startsWith("sub:") ->
                    subRunner.stopAgentById(runKey.removePrefix("sub:").substringBefore(':'))
                runKey.startsWith("main:") ->
                    engine.stopTurn(runKey.removePrefix("main:"))
            }
        }
        // Manual wake (peer mode, 19/11/2026): a sub wakes Main with a
        // message through the wake tool.
        registry.onMainWakeText = { conv, text -> engine.requestWakeText(conv, text) }
        // A tool is waiting for confirmation: if the app is not on screen, tell the user with a notification.
        confirmations.onRequested = { req -> if (!AppVisibility.inForeground) notifier.notifyConfirmation(req) }
        confirmations.onFinished = { req -> notifier.cancelConfirmation(req.id) }
    }
}

val Context.container: AppContainer get() = (applicationContext as App).container
