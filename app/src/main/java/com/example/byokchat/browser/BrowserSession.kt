package com.example.byokchat.browser

import android.content.Context
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.ScriptCheckpoint
import com.example.byokchat.tools.WorkspaceFs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.OkHttpClient


class BrowserSession(
    internal val vault: BrowserVault,
    internal val auditLog: BrowserAuditLog,
    internal val driverFactory: () -> BrowserDriver,
    val store: BrowserStore? = null,
    private val userScriptStore: UserScriptStore? = null,
    internal val profileDriverFactory: ((String?) -> BrowserDriver)? = null,
    internal val appContext: Context? = null,
    internal val playgroundFs: WorkspaceFs? = null,
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    internal val autoTickTimer: Boolean = true,
    internal val approvalTimeoutMs: Long = APPROVAL_TIMEOUT_MS,
    internal val settleTimeoutMs: Long = SETTLE_TIMEOUT_MS,
    internal val settleQuietMs: Long = SETTLE_QUIET_MS,
    internal val settlePollMs: Long = SETTLE_POLL_MS,
    internal val settleLoadedAcceptMs: Long = SETTLE_LOADED_ACCEPT_MS,
    internal val settleUnknownMs: Long = SETTLE_UNKNOWN_MS,
) {
    constructor(
        context: Context,
        settings: SettingsRepository,
        vault: BrowserVault,
        auditLog: BrowserAuditLog,
    ) : this(
        vault = vault,
        auditLog = auditLog,
        driverFactory = { WebViewDriver(context.applicationContext) },
        store = BrowserStore(context.applicationContext),
        profileDriverFactory = { profile -> WebViewDriver(context.applicationContext, profile) },
        appContext = context.applicationContext,
        playgroundFs = WorkspaceFs(context.applicationContext, settings),
    )

    internal var sessionId: String = auditLog.startSession()

    val auditSessionId: String get() = sessionId

    internal val _ownership = MutableStateFlow(BrowserOwnership.UserDriving)

    val ownership: StateFlow<BrowserOwnership> = _ownership.asStateFlow()

    internal val _tabs = MutableStateFlow<List<TabInfo>>(emptyList())

    val tabs: StateFlow<List<TabInfo>> = _tabs.asStateFlow()

    internal val _activeTabId = MutableStateFlow<String?>(null)

    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    val viewedTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    internal val _agentTabId = MutableStateFlow<String?>(null)

    val agentTabId: StateFlow<String?> = _agentTabId.asStateFlow()

    internal val _agentTapIndicator = MutableStateFlow<AgentTapIndicator?>(null)

    val agentTapIndicator: StateFlow<AgentTapIndicator?> = _agentTapIndicator.asStateFlow()

    internal val _pageOverlaysHiddenForScreenshot = MutableStateFlow(false)

    val pageOverlaysHiddenForScreenshot: StateFlow<Boolean> =
        _pageOverlaysHiddenForScreenshot.asStateFlow()

    internal var agentTapSeq = 0L

    internal val screenshotMutex = Mutex()

    internal val _taskActive = MutableStateFlow(false)

    val taskActive: StateFlow<Boolean> = _taskActive.asStateFlow()

    internal val _lastTaskFinishedAt = MutableStateFlow<Long?>(null)

    val lastTaskFinishedAt: StateFlow<Long?> = _lastTaskFinishedAt.asStateFlow()

    internal val _takeoverActiveFlow = MutableStateFlow(false)

    val takeoverActiveFlow: StateFlow<Boolean> = _takeoverActiveFlow.asStateFlow()

    internal val _webViewGeneration = MutableStateFlow(0)

    val webViewGeneration: StateFlow<Int> = _webViewGeneration.asStateFlow()

    internal val _taskBrief = MutableStateFlow<String?>(null)

    val taskBrief: StateFlow<String?> = _taskBrief.asStateFlow()

    internal val _stepIndex = MutableStateFlow(0)

    val stepIndex: StateFlow<Int> = _stepIndex.asStateFlow()

    internal var previewHost: android.widget.FrameLayout? = null

    internal var previewTabId: String? = null


    internal var quickBatchActive = false

    internal var troublePauseJob: Job? = null

    internal var troublePauseTabId: String? = null

    internal var troublePauseArmedUntil: Long = 0L

    internal var quickBatchContext: QuickBatchContext? = null

    internal var forceFullNextSnapshot = false

    internal val _noChangeRepeatCount = MutableStateFlow(0)

    val noChangeRepeatCount: StateFlow<Int> = _noChangeRepeatCount.asStateFlow()

    internal val _takeoverSecondsRemaining = MutableStateFlow(TAKEOVER_SECONDS)

    val takeoverSecondsRemaining: StateFlow<Int> = _takeoverSecondsRemaining.asStateFlow()

    internal val _takeoverExpired = MutableStateFlow(false)

    val takeoverExpired: StateFlow<Boolean> = _takeoverExpired.asStateFlow()

    internal val passwordController = PasswordBoxController(vault) {
        browserSettings()
    }

    val passwordBoxes: StateFlow<Map<String, PasswordBox>> =
        passwordController.boxesFlow

    internal val _pendingScriptApproval = MutableStateFlow<ScriptApprovalRequest?>(null)

    val pendingScriptApproval: StateFlow<ScriptApprovalRequest?> = _pendingScriptApproval.asStateFlow()

    internal val _pendingSiteApproval = MutableStateFlow<SiteApprovalRequest?>(null)

    val pendingSiteApproval: StateFlow<SiteApprovalRequest?> = _pendingSiteApproval.asStateFlow()

    internal val _pendingSensitiveApproval = MutableStateFlow<SensitiveApprovalRequest?>(null)

    val pendingSensitiveApproval: StateFlow<SensitiveApprovalRequest?> = _pendingSensitiveApproval.asStateFlow()

    internal val _pendingOnboarding =
        MutableStateFlow<AgentWebOnboardingRequest?>(null)

    val pendingOnboarding: StateFlow<AgentWebOnboardingRequest?> =
        _pendingOnboarding.asStateFlow()

    internal val _pendingLoginOffer =
        MutableStateFlow<LoginPermissionOfferRequest?>(null)

    val pendingLoginOffer: StateFlow<LoginPermissionOfferRequest?> =
        _pendingLoginOffer.asStateFlow()

    @Volatile internal var pendingUploadTabId: String? = null

    @Volatile internal var pendingUploadSelector: String? = null

    @Volatile internal var pendingUploadUrl: String = ""

    internal var pendingUploadReadJob: Job? = null

    internal val _pendingUserScriptApproval = MutableStateFlow<UserScriptApprovalRequest?>(null)

    val pendingUserScriptApproval: StateFlow<UserScriptApprovalRequest?> =
        _pendingUserScriptApproval.asStateFlow()

    internal val _motionRecording = MutableStateFlow<MotionRecording?>(null)

    val motionRecording: StateFlow<MotionRecording?> = _motionRecording.asStateFlow()

    internal val popupEvents = PopupEventQueue()

    internal val pageLog = PageLogBuffer()

    @Volatile
    internal var backgroundPlaybackEnabled: Boolean =
        store?.settings()?.backgroundPlayback ?: true

    internal val consoleBatcher = PageConsoleBatcher()

    internal val consoleFlushLock = Any()

    internal var consoleFlushJob: Job? = null

    internal val _notice = MutableStateFlow<BrowserNotice?>(null)

    val notice: StateFlow<BrowserNotice?> = _notice.asStateFlow()

    internal val _externalLink = MutableStateFlow<String?>(null)

    val externalLink: StateFlow<String?> = _externalLink.asStateFlow()

    internal val externalLinkQueue = ExternalLinkQueue()

    internal val tabUnderGates = ConcurrentHashMap<String, TabUnderGate>()

    @Volatile
    internal var cachedGateSettings: BrowserSettings? = null

    internal val _permissionAsk = MutableStateFlow<PermissionAsk?>(null)

    val permissionAsk: StateFlow<PermissionAsk?> = _permissionAsk.asStateFlow()

    internal val _geolocationAsk = MutableStateFlow<GeolocationAsk?>(null)

    val geolocationAsk: StateFlow<GeolocationAsk?> = _geolocationAsk.asStateFlow()

    internal val _fileChooserAsk = MutableStateFlow<FileChooserAsk?>(null)

    val fileChooserAsk: StateFlow<FileChooserAsk?> = _fileChooserAsk.asStateFlow()

    internal val _jsDialogAsk = MutableStateFlow<JsDialogAsk?>(null)

    val jsDialogAsk: StateFlow<JsDialogAsk?> = _jsDialogAsk.asStateFlow()

    internal val _downloadFolderAsk = MutableStateFlow<DownloadFolderAsk?>(null)

    val downloadFolderAsk: StateFlow<DownloadFolderAsk?> = _downloadFolderAsk.asStateFlow()

    internal val _downloadPrompt = MutableStateFlow<DownloadPromptRequest?>(null)

    val downloadPrompt: StateFlow<DownloadPromptRequest?> = _downloadPrompt.asStateFlow()

    internal val _downloadWarningAsk = MutableStateFlow<DownloadWarningAsk?>(null)

    val downloadWarningAsk: StateFlow<DownloadWarningAsk?> =
        _downloadWarningAsk.asStateFlow()

    internal val _safeBrowsingAsk = MutableStateFlow<SafeBrowsingAsk?>(null)

    val safeBrowsingAsk: StateFlow<SafeBrowsingAsk?> =
        _safeBrowsingAsk.asStateFlow()

    internal val downloadPromptMutex = Mutex()

    internal val _popupBlockedCard = MutableStateFlow<PopupBlockedCard?>(null)

    val popupBlockedCard: StateFlow<PopupBlockedCard?> = _popupBlockedCard.asStateFlow()

    internal val popupForegroundJobs = ConcurrentHashMap<String, Job>()

    internal val incognitoPopupAllowHosts = mutableSetOf<String>()

    internal val downloadAskMutex = Mutex()

    internal val downloadHttpClient: OkHttpClient by lazy {
        DownloadHttpPolicy.sharedClient()
    }

    internal val downloadHttp1Client: OkHttpClient by lazy {
        DownloadHttpPolicy.http1Client(downloadHttpClient)
    }

    internal val downloadLines = ArrayDeque<String>()

    internal val _downloads = MutableStateFlow<List<DownloadEntry>>(emptyList())

    val downloads: StateFlow<List<DownloadEntry>> = _downloads.asStateFlow()

    internal val _downloadProgress =
        MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())

    val downloadProgress: StateFlow<Map<String, DownloadProgress>> =
        _downloadProgress.asStateFlow()

    internal val downloadJobs = ConcurrentHashMap<String, Job>()

    internal val downloadTabIds = ConcurrentHashMap<String, String>()

    internal val downloadCookieProfiles =
        ConcurrentHashMap<String, DownloadCookieProfile>()

    internal val discardMutex = Mutex()

    internal val downloadCalls = ConcurrentHashMap<String, Call>()

    internal val pageDownloadRoutes =
        ConcurrentHashMap<String, kotlinx.coroutines.channels.Channel<PageDownloadMessage>>()

    private val _waitingForUser = MutableStateFlow<BrowserWaiting?>(null)

    val waitingForUser: StateFlow<BrowserWaiting?> = _waitingForUser.asStateFlow()

    internal val _loginManualTyping = MutableStateFlow(false)

    val loginManualTyping: StateFlow<Boolean> = _loginManualTyping.asStateFlow()

    internal val _fullscreenView = MutableStateFlow<android.view.View?>(null)

    internal var fullscreenTabId: String? = null

    val fullscreenView: StateFlow<android.view.View?> = _fullscreenView.asStateFlow()

    internal var fullscreenExit: (() -> Unit)? = null

    internal val _fullscreenOrientation =
        MutableStateFlow(FullscreenOrientation.UNSPECIFIED)

    val fullscreenOrientation: StateFlow<FullscreenOrientation> =
        _fullscreenOrientation.asStateFlow()

    internal val _rotationImmersiveTabId = MutableStateFlow<String?>(null)

    val rotationImmersiveTabId: StateFlow<String?> =
        _rotationImmersiveTabId.asStateFlow()

    internal var fullscreenAutoByRotation: Boolean = false

    internal var pendingRotationFullscreenTabId: String? = null

    internal var lastBrowserOrientation: DeviceOrientation? = null

    internal var autoFullscreenWatchJob: Job? = null

    internal var savedRequestedOrientation: Int? = null

    internal val _findResult = MutableStateFlow<Pair<Int, Int>?>(null)

    val findResult: StateFlow<Pair<Int, Int>?> = _findResult.asStateFlow()

    internal val _selectedTextForAi = MutableStateFlow<String?>(null)

    val selectedTextForAi: StateFlow<String?> = _selectedTextForAi.asStateFlow()

    internal val tabsMap = linkedMapOf<String, TabState>()

    internal var incognitoProfileName: String? = null

    internal val closedTabs = ArrayDeque<PersistedTab>()

    val incognitoSupported: Boolean get() = IncognitoProfiles.supported()

    internal val drivers = mutableMapOf<String, BrowserDriver>()

    internal val jsDialogQueue = ArrayDeque<JsDialogAsk>()

    internal val permissionQueue = ArrayDeque<PermissionAsk>()

    internal val geolocationQueue = ArrayDeque<GeolocationAsk>()

    internal val safeBrowsingQueue = ArrayDeque<SafeBrowsingAsk>()

    internal val fileChooserQueue = ArrayDeque<FileChooserAsk>()

    internal var dialogTimeoutJob: Job? = null

    internal var viewedTabIdInternal: String? = null

    internal var agentTabIdInternal: String? = null

    internal var stepCounter = 0

    internal var lastAgentRunKey: String? = null

    internal var stoppedForRunKey: String? = null

    internal var currentConversationId: String? = null

    internal var agentTabNotice: String? = null

    internal var takeoverActive = false

    internal val _takeoverPause = MutableStateFlow<TakeoverPause?>(null)

    internal var takeoverPause: TakeoverPause?
        get() = _takeoverPause.value
        set(value) {
            _takeoverPause.value = value
        }

    internal var browserOwnerKey: String? = null

    internal var browserOwnerRunKey: String? = null

    internal val lockedAttemptCounter = LockedAttemptCounter()

    internal val _liveBrowserTask = MutableStateFlow<LiveBrowserTask?>(null)

    val liveBrowserTask: StateFlow<LiveBrowserTask?> =
        _liveBrowserTask.asStateFlow()

    internal val _browserPreviewTask =
        MutableStateFlow<BrowserPreviewTask?>(null)

    val browserPreviewTask: StateFlow<BrowserPreviewTask?> =
        _browserPreviewTask.asStateFlow()

    val takeoverPauseFlow: StateFlow<TakeoverPause?> =
        _takeoverPause.asStateFlow()

    internal val directOrdersLock = Any()

    internal val directOrdersByRun =
        mutableMapOf<String, MutableList<DirectBrowserOrder>>()

    internal val _liveTabTakeawayAsk =
        MutableStateFlow<LiveTabTakeawayAsk?>(null)

    val liveTabTakeawayAsk: StateFlow<LiveTabTakeawayAsk?> =
        _liveTabTakeawayAsk.asStateFlow()

    internal val _heldBrowserTaskNotices =
        MutableStateFlow<Map<String, BrowserWaiting>>(emptyMap())

    val heldBrowserTaskNotices: StateFlow<Map<String, BrowserWaiting>> =
        _heldBrowserTaskNotices.asStateFlow()

    var conversationTitle: (suspend (String) -> String?)? = null

    @Volatile internal var lastTaskEndKind: AgentRunEnd? = null

    val operationMutex = Mutex()

    @Volatile internal var taskGeneration = 0

    internal val approvalMutex = Mutex()

    var onUserStopBrowser: (suspend (String?) -> Boolean)? = null

    var onAgentActionExecuted: ((String?) -> Unit)? = null

    internal var pausedStepIndex = 0

    internal var pausedUrl = ""

    internal var pausedTitle = ""

    internal var timerJob: Job? = null

    internal val timerLock = Any()

    internal val turnGrants = TurnGrantStore()

    internal val loginOfferKeys = mutableSetOf<String>()

    internal var inMemoryFieldRules: List<FieldFillingRule> =
        emptyList()
    internal var inMemorySiteProfiles: List<SitePermissionProfile> =
        emptyList()

    internal var agentWebOnboardingShown: Boolean = false

    internal var loginGate: CompletableDeferred<LoginResolution>? = null

    internal val loginResolvedKeys: MutableSet<String> = mutableSetOf()

    init {
        passwordController.onLoginSuccess = { tabId, host, incognito ->
            onLoginSuccess(tabId, host, incognito)
        }
        runCatching {
            appContext?.filesDir?.let {
                File(it, "popup_redirect_log").deleteRecursively()
            }
        }
        appContext?.let { TldList.load(it) }
        store?.clearLoginSkipKeys()
        store?.downloads()
            ?.filter { it.status == DownloadStatus.RUNNING }
            ?.forEach { stale ->
                upsertDownloadRecord(
                    stale.copy(
                        status = DownloadStatus.FAILED,
                        error = "Interrupted when the app closed. Download it again.",
                    ),
                )
            }
        _downloads.value = store?.downloads().orEmpty()
        store?.orphanIncognitoProfiles()?.forEach { name ->
            if (IncognitoProfiles.deleteProfile(name)) store.removeOrphanIncognitoProfile(name)
        }
        val restored = if (store?.settings()?.restoreTabs != false) {
            store?.loadSessionTabs().orEmpty().filter { it.mode != TabMode.INCOGNITO }
        } else emptyList()
        if (restored.isEmpty()) {
            val tab = TabState(newTabId())
            tabsMap[tab.id] = tab
            viewedTabIdInternal = tab.id
        } else {
            restored.sortedBy { it.order }.forEach { p ->
                val tab = TabState(p.id, p.mode)
                tab.url = p.url
                tab.title = p.title
                tab.desktopSite = p.desktopSite
                tab.ownerConversationId = p.ownerConversationId
                tab.openerTabId = p.openerTabId
                tab.lastUsedAt = p.lastUsedAt
                tab.pendingRestoreUrl = p.url.takeIf { it.isNotBlank() && it != "about:blank" }
                val stateBytes = TabStateBounds.decodeStateBytes(p.stateBase64)
                if (stateBytes != null || p.scrollX != 0 || p.scrollY != 0) {
                    tab.savedState = SavedTabState(
                        stateBytes, p.scrollX, p.scrollY, formJson = null, url = p.url,
                    )
                }
                tabsMap[tab.id] = tab
            }
            tabsMap.values.forEach { tab ->
                tab.openerTabId = OpenerPolicy.validOpener(
                    tab.openerTabId, tab.id, tabsMap.keys.toSet(),
                )
            }
            viewedTabIdInternal = restored.firstOrNull { it.isActive }?.id ?: tabsMap.keys.first()
            agentTabIdInternal = tabsMap.values
                .filter { it.mode == TabMode.AI_COLLAB }
                .maxByOrNull { it.lastUsedAt }?.id
        }
        updateTabsFlow()
        armTroublePauseExpiry(browserSettings())
        scope.launch {
            combine(_ownership, _taskBrief) { ownership, taskBrief ->
                ownership to taskBrief
            }.collect { (_, taskBrief) ->
                _taskActive.value = taskBrief != null
                syncAgentWebSessionTouchLock()
                exitAutoFullscreenIfAgentDriving()
            }
        }
        scope.launch {
            combine(
                combine(
                    passwordController.boxesFlow, _pendingScriptApproval,
                    _pendingSiteApproval,
                    _pendingSensitiveApproval, _jsDialogAsk,
                ) { login, script, site, sensitive, js ->
                    listOf(login, script, site, sensitive, js)
                },
                combine(
                    _downloadFolderAsk, _pendingOnboarding, _pendingUserScriptApproval,
                ) { a, b, c -> Triple(a, b, c) },
                combine(
                    _permissionAsk, _geolocationAsk, _fileChooserAsk, _externalLink,
                ) { a, b, c, d -> listOf(a, b, c, d) },
            ) { parts, downloadPair, promptParts ->
                val downloadAsk = downloadPair.first
                val onboarding = downloadPair.second
                val userScriptApproval = downloadPair.third
                val login = (parts[0] as Map<*, *>).values
                    .filterIsInstance<PasswordBox>()
                    .firstOrNull { it.agentWaiting }
                val script = parts[1] as ScriptApprovalRequest?
                val site = parts[2] as SiteApprovalRequest?
                val sensitive = parts[3] as SensitiveApprovalRequest?
                val js = parts[4] as JsDialogAsk?
                val permission = promptParts[0] as PermissionAsk?
                val geolocation = promptParts[1] as GeolocationAsk?
                val fileChooser = promptParts[2] as FileChooserAsk?
                val external = promptParts[3] as String?
                when {
                    downloadAsk != null -> BrowserWaiting(
                        "A download is waiting for you to choose where to save " +
                            "\"${downloadAsk.fileName}\".",
                        currentConversationId,
                    )
                    onboarding != null -> BrowserWaiting(
                        "The web agent is waiting for you to choose " +
                            "how it may use websites.",
                        currentConversationId,
                    )
                    login != null -> BrowserWaiting(
                        "The web agent is waiting for you to sign in to ${login.host}.",
                        currentConversationId,
                    )
                    userScriptApproval != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to save the script " +
                            "\"${userScriptApproval.draft.name}\".",
                        currentConversationId,
                    )
                    script != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to run a script.",
                        currentConversationId,
                    )
                    site != null -> BrowserWaiting(
                        "The web agent is waiting for your approval to open ${site.host}.",
                        currentConversationId,
                    )
                    sensitive != null -> BrowserWaiting(
                        "The web agent is waiting for your approval: ${sensitive.actionLabel}",
                        currentConversationId,
                    )
                    js != null -> BrowserWaiting(
                        "A page dialog is waiting for your answer.",
                        currentConversationId,
                    )
                    permission != null -> BrowserWaiting(
                        "A site is waiting for your permission answer.",
                        currentConversationId,
                    )
                    geolocation != null -> BrowserWaiting(
                        "A site is waiting for your location permission answer.",
                        currentConversationId,
                    )
                    fileChooser != null -> BrowserWaiting(
                        "The page is waiting for you to choose a file.",
                        currentConversationId,
                    )
                    external != null -> BrowserWaiting(
                        "A link is waiting for your answer before opening another app.",
                        currentConversationId,
                    )
                    else -> null
                }
            }.collect { _waitingForUser.value = it }
        }
    }

    internal val scriptStore: UserScriptStore? get() = userScriptStore ?: store

    internal val autoRunToken: String by lazy { UUID.randomUUID().toString() }

    internal val autoRunCheckpoint: (String, String) -> String? = { code, origin ->
        (ScriptCheckpoint.check(code, origin) as? CheckpointResult.Blocked)?.reason
    }

    @Volatile
    internal var autoRunCacheKey: String? = null

    @Volatile
    internal var autoRunCache: List<AutoRunScripts.EarlyRegistration> = emptyList()

    val backgroundMedia: BrowserBackgroundMedia? by lazy {
        appContext?.let { ctx ->
        BrowserBackgroundMedia(
            context = ctx,
            isEnabled = { backgroundPlaybackEnabled },
            probeTab = { tabId -> probePageMedia(tabId) },
            probeAllTabs = { probeAllPageMedia() },
            controlTab = { tabId, control, seekSec -> controlPageMedia(tabId, control, seekSec) },
            setFakeVisibility = { tabId, on ->
                drivers[tabId]?.setBackgroundPlaybackKeepVisible(on)
                drivers[tabId]?.evaluateJs(fakeVisibilityJs(on))
                Unit
            },
        )
        }
    }

    internal val heldRedirectHosts = mutableSetOf<String>()

    @Volatile
    internal var adBlockAllowlistCache: Set<String>? = null
}
