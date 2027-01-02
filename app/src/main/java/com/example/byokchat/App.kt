package com.example.byokchat

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.byokchat.browser.AdBlockManager
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.BrowserSession
import com.example.byokchat.browser.JsAssets
import com.example.byokchat.browser.BrowserSessionGatewayAdapter
import com.example.byokchat.chat.AppVisibility
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.chat.AgentActivityStatus
import com.example.byokchat.chat.ChatEngine
import com.example.byokchat.chat.ChatNotifier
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.example.byokchat.browser.browserSettings
import com.example.byokchat.browser.endAgentRun

class App : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        JsAssets.init(this)
        container = AppContainer(this)
        AdBlockManager.init(this)
        val browserSettings = container.browserSession.browserSettings()
        if (AdBlockManager.shouldWarmUp(browserSettings.adBlock)) {
            AdBlockManager.ensureUpdating()
        }
        CoroutineScope(Dispatchers.IO).launch {
            container.db.messages().markInterrupted()
            container.fs.refresh()
        }
        keepServiceWhileAnswering()
    }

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
                            val reason = e.javaClass.simpleName + ": " + (e.message ?: "unknown reason")
                            container.foregroundServiceError.value = reason
                            Log.w("Tov", "Could not start the background service: $reason")
                        }
                    } else {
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
    val agentActivity = AgentActivityStatus()
    val askUser = AskUserBroker()
    val toolProgress = ToolProgressBroker()
    val toolPrefs = ToolPrefs(context)
    private val env = ToolEnv(context, fs, db, settings, permissions, toolProgress)
    val agentStore = SubAgentStore(java.io.File(context.filesDir, SubAgentStore.FILE_NAME))
    val browserVault = BrowserVault.create(context)
    val browserAuditLog = BrowserAuditLog.create(context)
    val browserNarration = BrowserNarrationGate()
    val browserSession = BrowserSession(context, settings, browserVault, browserAuditLog)
    val requestLog = RequestLog(java.io.File(context.filesDir, "request-log"), enabled = { settings.requestLogEnabled.value })
    val registry = ToolRegistry(env, toolPrefs, confirmations, { agentStore.team.value.agents }, agentStore = { agentStore }, askUserBroker = askUser, activityStatus = agentActivity, browserDeps = BrowserDeps(
            BrowserSessionGatewayAdapter(browserSession),
            WebTools.interpreterDeps(settings, requestLog),
            browserVault,
            browserAuditLog,
            userScripts = browserSession.store,
        ))
    val media = MediaPlayback(context)
    val recentlyPlayed = RecentlyPlayedStore(RoomRecentlyPlayedStorage(db.recentlyPlayed()))
    val notifier = ChatNotifier(context)
    val layoutStore = RequestLayoutStore(context, settings)
    val historySync = HistorySync(context, db, fs) { settings.historyEditingEnabled.value }
    val subRunner = SubAgentRunner(settings, db, registry, fs, requestLog, historySync, browserNarration = browserNarration, activityStatus = agentActivity, currentAgent = { id -> agentStore.team.value.agents.firstOrNull { it.id == id } })
    val engine = ChatEngine(db, settings, registry, notifier, requestLog, layoutStore, fs, historySync, browserNarration = browserNarration, currentAgent = { id -> agentStore.team.value.agents.firstOrNull { it.id == id } })

    val pendingConversation = MutableStateFlow<String?>(null)

    val pendingBrowserUrl = MutableStateFlow<String?>(null)

    @Volatile var modelsRefreshedAt = 0L

    val foregroundServiceError = MutableStateFlow<String?>(null)
    val conversations = ConversationRepository(db)
    val ops = ChatOps(db)

    init {
        registry.subRunner = subRunner
        subRunner.onWake = { conv, outcomes -> engine.requestWake(conv, outcomes) }
        subRunner.onRunEnded = { runKey, kind -> browserSession.endAgentRun(runKey, kind) }
        engine.onTurnEnded = { runKey, kind ->
            browserSession.endAgentRun(runKey, kind)
        }
        browserSession.onAgentActionExecuted = { conversationId ->
            if (conversationId != null) browserNarration.actionExecuted(conversationId)
        }
        browserSession.onUserStopBrowser = { runKey ->
            when {
                runKey == null -> true
                runKey.startsWith("sub:") -> subRunner.stopRunKey(runKey)
                runKey.startsWith("main:") ->
                    engine.stopTurnAndAwait(runKey.removePrefix("main:"))
                else -> true
            }
        }
        browserSession.conversationTitle = { conversationId ->
            db.conversations().get(conversationId)?.title
        }
        registry.onMainWakeText = { conv, text -> engine.requestWakeText(conv, text) }
        confirmations.onRequested = { req -> if (!AppVisibility.inForeground) notifier.notifyConfirmation(req) }
        confirmations.onFinished = { req -> notifier.cancelConfirmation(req.id) }
    }
}

val Context.container: AppContainer get() = (applicationContext as App).container
