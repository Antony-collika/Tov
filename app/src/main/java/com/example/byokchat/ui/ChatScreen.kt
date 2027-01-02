package com.example.byokchat.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.byokchat.container
import com.example.byokchat.browser.BrowserPreviewStatus
import com.example.byokchat.browser.BrowserPreviewTask
import com.example.byokchat.browser.TabInfo
import com.example.byokchat.browser.closeBrowserPreview
import com.example.byokchat.browser.setBrowserPreviewAnchor
import com.example.byokchat.browser.showAgentTabInBrowser
import com.example.byokchat.browser.stop
import com.example.byokchat.chat.TurnNumbers
import com.example.byokchat.chat.attachedFileNames
import com.example.byokchat.chat.extractFileBlocks
import com.example.byokchat.data.displayTitle
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.images
import com.example.byokchat.data.ThemeMode
import com.example.byokchat.media.PlayedTrack
import com.example.byokchat.tools.MediaTools
import com.example.byokchat.ui.theme.TovShapes
import com.example.byokchat.util.TextUtil
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class RegenPrompt(val turnId: String, val newText: String?, val later: Int, val onCancel: () -> Unit = {})
private data class Match(val messageId: String, val occurrence: Int)

private sealed interface ChatRow {
    val key: String
    val contentType: String
}

private data class MessageRow(
    val message: MessageEntity,
    val part: AssistantMessagePart,
) : ChatRow {
    override val key: String
        get() = if (part == AssistantMessagePart.TAIL) {
            message.id + ":tail"
        } else {
            message.id
        }
    override val contentType: String
        get() = message.role + ":" + part.name
}

private data class PreviewRow(val runKey: String) : ChatRow {
    override val key: String get() = "browser-preview:$runKey"
    override val contentType: String get() = "browser-preview"
}

private val SCROLL_ARROW_SIZE = 40.dp
private val SCROLL_ARROW_END_MARGIN = 14.dp
private val SCROLL_ARROW_BOTTOM_MARGIN = 12.dp
private val BROWSER_FAB_ARROW_GAP = 12.dp

private val WELCOME_PUSH_EXTRA_CLEARANCE = 20.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    conversationId: String,
    focusMessageId: String? = null,
    initialQuery: String? = null,
    branchFrom: String? = null,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBranch: (String) -> Unit,
    onOpenOriginal: (String) -> Unit,
    onBranchNoticeShown: () -> Unit,
    onOnboarding: () -> Unit,
    onOpenProvider: (String?) -> Unit,
    onNewChat: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenMembers: () -> Unit,
    onOpenSubConversation: (agentId: String) -> Unit,
    onOpenMainConversation: () -> Unit,
    onOpenRequestLog: () -> Unit,
    onOpenRequestPanel: () -> Unit,
    onOpenHistoryEdit: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.container
    val scope = rememberCoroutineScope()
    val vm: ChatViewModel = viewModel(key = conversationId, factory = viewModelFactory {
        initializer { ChatViewModel(container, conversationId) }
    })
    val activity = context as? ComponentActivity
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { vm.syncHistoryOnOpen() }
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    val conv by vm.conversation.collectAsState()
    val messages by vm.messages.collectAsState()
    val historyEditingEnabled by container.settings.historyEditingEnabled.collectAsState()
    val tailTurnId = remember(messages) { messages.maxByOrNull { it.seq }?.turnId }
    val messagesLoaded by vm.messagesLoaded.collectAsState()
    val generating by vm.generating.collectAsState()
    val browserTaskActive by container.browserSession.taskActive.collectAsState()
    val liveBrowserTask by container.browserSession.liveBrowserTask.collectAsState()
    val browserPreviewTask by container.browserSession.browserPreviewTask
        .collectAsState()
    val browserPreview = browserPreviewTask?.takeIf {
        it.conversationId == conversationId
    }
    val browserTabs by container.browserSession.tabs.collectAsState()
    val previewTabInfo = browserPreview?.tabId?.let { tabId ->
        browserTabs.firstOrNull { it.id == tabId }
    }
    val pageOverlaysHidden by container.browserSession
        .pageOverlaysHiddenForScreenshot.collectAsState()
    val agentWorkingWeb = browserTaskActive || liveBrowserTask != null
    val density = LocalDensity.current
    fun openBrowserFromChat() {
        onOpenBrowser()
    }
    val members by vm.members.collectAsState()
    val servingAgent by vm.servingAgent.collectAsState()
    val waitingDeliveries by vm.waitingDeliveries.collectAsState()
    val mainMember = members.firstOrNull { it.id == "main" }
    val retriedTurns by vm.retriedTurns.collectAsState()
    val dismissedErrorIds by vm.dismissedErrorIds.collectAsState()
    val providers by vm.providers.collectAsState()
    val currentProviderId by vm.currentModelProviderId.collectAsState()
    val currentModelName by vm.currentModel.collectAsState()
    val modelsRefreshing by vm.modelsRefreshing.collectAsState()
    val workspaceOk by container.fs.accessible.collectAsState()
    val playgroundUris by container.settings.playgroundUris.collectAsState()
    val sessionStorageUri by container.settings.sessionStorageUri.collectAsState()
    val toolPrefs by container.toolPrefs.prefs.collectAsState()
    val metadata by container.settings.metadata.collectAsState()
    val theme by container.settings.themeMode.collectAsState()
    val windowSizePx = actualWindowSizePx()
    val screenHeightPx = windowSizePx.height
    val screenWidthPx = windowSizePx.width
    var stableTopPadding by remember { mutableStateOf<Dp?>(null) }
    var stableGreetingAreaHeight by remember { mutableStateOf<Dp?>(null) }
    val topArt = welcomeTopArtFor(theme)
    val artBottomDrawable = topArt?.artBottom ?: WELCOME_TOP_ART_BOTTOM_REFERENCE
    val predeterminedArtBottomPx = topArtBottomPxFor(artBottomDrawable, screenWidthPx.toFloat(), screenHeightPx.toFloat())
    val predeterminedGreetingBottomPx = topArtBottomPxFor(WELCOME_GREETING_BOTTOM_DRAWABLE, screenWidthPx.toFloat(), screenHeightPx.toFloat())
    val predeterminedPushDistancePx = if (topArt != null) {
        (predeterminedGreetingBottomPx - predeterminedArtBottomPx).coerceAtLeast(0)
    } else run {
        val topPad = stableTopPadding ?: return@run 0
        val area = stableGreetingAreaHeight ?: return@run 0
        val style = MaterialTheme.typography.headlineMedium
        val lineHeightPx = with(density) {
            val lh = style.lineHeight
            if (lh != TextUnit.Unspecified) lh.toPx() else style.fontSize.toPx()
        }
        val greetingBottomRestPx = with(density) {
            (topPad + area / 2f).toPx() + lineHeightPx / 2f
        }.roundToInt()
        (greetingBottomRestPx - predeterminedArtBottomPx).coerceAtLeast(0)
    }
    val pushDistancePx = predeterminedPushDistancePx + with(density) { WELCOME_PUSH_EXTRA_CLEARANCE.toPx() }.roundToInt()
    val welcomeOffsetState = rememberWelcomeOffset(
        pushDistancePx = pushDistancePx,
        keyboardHeightPx = container.settings.keyboardHeightPx,
        onKeyboardHeightMeasured = container.settings::setKeyboardHeightPx,
    )
    val liveText = container.engine.liveText.collectAsState()
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val nearBottomThresholdPx = with(density) { 64.dp.roundToPx() }
    val nearBottom by remember {
        derivedStateOf {
            browserPreviewNearBottom(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                nearBottomThresholdPx,
            )
        }
    }
    val showScrollArrow by remember {
        derivedStateOf {
            browserPreviewShowScrollArrow(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                nearBottomThresholdPx,
            )
        }
    }
    var conflictName by remember { mutableStateOf<String?>(null) }
    val pickFolder = rememberFolderPicker(
        onConflict = { conflictName = it },
    )

    var showModelPicker by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    val contextLimit by vm.contextWindowLimit.collectAsState()
    var memoryStats by remember { mutableStateOf<TokenStats?>(null) }
    LaunchedEffect(showMemory, messages) {
        if (showMemory) memoryStats = vm.computeTokenStats()
    }
    var showMenu by remember { mutableStateOf(false) }
    var showContextEngine by remember { mutableStateOf(false) }
    var showRecentlyPlayed by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var historyHighlightId by remember { mutableStateOf<String?>(null) }
    var recentlyPlayedTracks by remember { mutableStateOf<List<PlayedTrack>>(emptyList()) }
    LaunchedEffect(showRecentlyPlayed, conversationId) {
        if (showRecentlyPlayed) {
            try {
                container.recentlyPlayed.load(conversationId)
            } catch (e: Exception) {
                snackbar.showSnackbar("Could not load Media played.")
            }
            recentlyPlayedTracks = container.recentlyPlayed.list(conversationId)
        }
    }
    var editing by remember { mutableStateOf<EditState?>(null) }
    var ghostTurn by remember { mutableStateOf<GhostTurnState?>(null) }
    var regenPrompt by remember { mutableStateOf<RegenPrompt?>(null) }
    var deleteConfirm by remember { mutableStateOf<MessageEntity?>(null) }

    var searchOpen by remember { mutableStateOf(initialQuery != null) }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var currentIdx by remember { mutableIntStateOf(0) }
    var focusApplied by remember { mutableStateOf(focusMessageId == null) }
    val searchFocus = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        if (uris.isNotEmpty()) vm.addImages(uris)
    }
    val textFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.addTextFile(uri)
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
    }
    fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (container.settings.notifPermissionAsked.value) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        container.settings.setNotifPermissionAsked(true)
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    LaunchedEffect(Unit) {
        vm.events.collect { ev ->
            when (ev) {
                is ChatEvent.Deleted -> scope.launch {
                    val r = snackbar.showSnackbar("Turn deleted", actionLabel = "Undo", duration = SnackbarDuration.Short)
                    if (r == SnackbarResult.ActionPerformed) vm.undoDelete(ev.backup)
                }
                is ChatEvent.OpenBranch -> onOpenBranch(ev.id)
                is ChatEvent.Error -> Toast.makeText(context, ev.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(showModelPicker) {
        if (showModelPicker) vm.refreshModels()
    }

    val noticeFrom = remember { branchFrom }
    LaunchedEffect(Unit) {
        val from = noticeFrom ?: return@LaunchedEffect
        onBranchNoticeShown()
        val r = snackbar.showSnackbar("Branch created", actionLabel = "Original chat", duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) onOpenOriginal(from)
    }

    BackHandler(enabled = searchOpen) { searchOpen = false; query = "" }

    fun requestRegen(turnId: String, newText: String?, onCancel: () -> Unit = {}) {
        scope.launch {
            val later = vm.laterTurnCount(turnId)
            if (later > 0) regenPrompt = RegenPrompt(turnId, newText, later, onCancel)
            else vm.regenerateHere(turnId, newText, onCancel)
        }
    }

    val actions = remember {
        Actions(
            copy = { text ->
                clipboard.setText(AnnotatedString(text))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            },
            edit = { m ->
                val cleanText = if (m.role == "user") extractFileBlocks(m.text).first else m.text
                editing = EditState(m.id, m.turnId, cleanText, regen = false, allowBlank = m.role == "user" && (m.images().isNotEmpty() || attachedFileNames(m.text).isNotEmpty()))
            },
            editRegen = { m ->
                val cleanText = if (m.role == "user") extractFileBlocks(m.text).first else m.text
                editing = EditState(m.id, m.turnId, cleanText, regen = true, allowBlank = m.images().isNotEmpty() || attachedFileNames(m.text).isNotEmpty())
            },
            regen = { m -> requestRegen(m.turnId, null) },
            delete = { m -> vm.deleteTurn(m.turnId) },
            branch = { m -> vm.branchAt(m.id) },
            addGhostTurn = { m -> ghostTurn = GhostTurnState(m.turnId, "", "") },
        )
    }

    val chrono = remember(messages) {
        messages.filter { m ->
            m.role != "tool" && !(m.role == "assistant" && m.text.isBlank() && m.status == "done" && m.toolCallsJson == null)
        }
    }
    val turnLabels = remember(messages) { TurnNumbers.effectiveTurnNumbers(messages) }
    val toolResults = remember(messages) {
        ToolResults(messages.filter { it.role == "tool" && it.toolCallId != null }.associateBy { it.toolCallId!! })
    }
    val segments = remember(chrono, toolResults) {
        groupWorkSegments(chrono, toolResults)
    }
    val segmentHostByAnchor: Map<String, String?> = remember(chrono, segments) {
        segmentHosts(segments, chrono)
    }
    val segmentsByHost: Map<String, List<WorkSegment>> = remember(segments, segmentHostByAnchor) {
        segments.filter { segmentHostByAnchor[it.anchorId] != null }
            .groupBy { segmentHostByAnchor[it.anchorId]!! }
    }
    val standaloneAnchors: Set<String> = remember(segments, segmentHostByAnchor) {
        segments.filter { segmentHostByAnchor[it.anchorId] == null }.map { it.anchorId }.toSet()
    }
    val segmentsByAnchor = remember(segments) {
        segments.associateBy { it.anchorId }
    }
    val workingSenderIds: Set<String?> = buildSet {
        if (generating) add(servingAgent?.id)
        members.filter { it.status == MemberStatus.WORKING && it.id != "main" }
            .forEach { add(it.id) }
    }
    val liveSegmentAnchors: Set<String> = segments
        .filter { it.turnId == tailTurnId && it.sender in workingSenderIds }
        .groupBy { it.sender }
        .values.mapNotNull { it.lastOrNull()?.anchorId }.toSet()
    val fileCardsByMessageId = remember(chrono, segments) {
        buildMap<String, List<String>> {
            for (segment in segments) {
                val paths = segment.toolSteps
                    .filter { it.call.uid == "txt.create" || it.call.uid == "txt.write" }
                    .filter { isSuccessfulWriteResult(it.result) }
                    .mapNotNull { stepTarget(it) }
                    .distinct()
                if (paths.isEmpty()) continue
                val targetId = chrono.lastOrNull { m ->
                    m.role == "assistant" && m.turnId == segment.turnId && m.sender == segment.sender && m.text.isNotBlank()
                }?.id ?: segment.anchorId
                put(targetId, paths)
            }
        }
    }
    val visible = remember(chrono, standaloneAnchors) {
        chrono.asReversed().filter { m ->
            val isWorkRow = m.role == "assistant" && m.text.isBlank() &&
                (!m.toolCallsJson.isNullOrBlank() || !m.reasoningText.isNullOrBlank())
            !isWorkRow || m.id in standaloneAnchors
        }
    }
    val latestAssistantId = visible.firstOrNull { it.role == "assistant" }?.id
    val previewAnchorCandidateId = browserPreview?.let { task ->
        visible.firstOrNull {
            it.role == "assistant" && it.turnId == task.turnId
        }?.id ?: latestAssistantId
    }
    val previewAnchorVisible = browserPreview?.anchorMessageId?.let { id ->
        visible.any { it.id == id && it.role == "assistant" }
    } ?: false
    val previewAnchorId = browserPreview?.let { task ->
        task.anchorMessageId?.takeIf { previewAnchorVisible }
            ?: previewAnchorCandidateId
    }
    val chatRows = remember(
        visible,
        browserPreview?.runKey,
        previewAnchorId,
    ) {
        buildList {
            val task = browserPreview
            if (task != null && previewAnchorId == null) {
                add(PreviewRow(task.runKey))
            }
            visible.forEach { m ->
                if (m.id == previewAnchorId) {
                    add(MessageRow(m, AssistantMessagePart.TAIL))
                    add(MessageRow(m, AssistantMessagePart.HEAD))
                } else {
                    add(MessageRow(m, AssistantMessagePart.WHOLE))
                }
            }
        }
    }
    val previewContent = remember(browserPreview?.runKey) {
        movableContentOf { task: BrowserPreviewTask, tab: TabInfo? ->
            BrowserPreviewCard(
                session = container.browserSession,
                task = task,
                tab = tab,
                onExpand = {
                    task.tabId?.let { tabId ->
                        container.browserSession.showAgentTabInBrowser(tabId)
                    }
                    onOpenBrowser()
                },
                onStop = {
                    if (task.status == BrowserPreviewStatus.WORKING) {
                        container.browserSession.stop()
                    }
                },
                onClose = {
                    container.browserSession.closeBrowserPreview(task.runKey)
                },
            )
        }
    }
    val lastAnswerId = remember(chrono) {
        chrono.lastOrNull()?.takeIf { it.role == "assistant" && it.text.isNotEmpty() && it.status == "done" }?.id
    }
    val foldedQuery = remember(query) { TextUtil.fold(query) }
    val foldedTexts = remember(chrono, searchOpen) {
        if (searchOpen) chrono.associate { it.id to TextUtil.fold(it.text) } else emptyMap()
    }
    val matches = remember(chrono, query, searchOpen, foldedQuery, foldedTexts) {
        if (!searchOpen || query.isBlank()) emptyList()
        else chrono.flatMap { m ->
            TextUtil.findAllFolded(foldedTexts[m.id].orEmpty(), foldedQuery).indices.map { Match(m.id, it) }
        }
    }
    LaunchedEffect(query, searchOpen) { if (focusApplied) currentIdx = 0 }
    LaunchedEffect(matches) {
        if (!focusApplied && matches.isNotEmpty()) {
            val i = matches.indexOfFirst { it.messageId == focusMessageId }
            if (i >= 0) currentIdx = i
            focusApplied = true
        }
        if (currentIdx >= matches.size) currentIdx = 0
    }
    LaunchedEffect(currentIdx, matches) {
        val mm = matches.getOrNull(currentIdx) ?: return@LaunchedEffect
        val idx = chatRows.indexOfFirst {
            it is MessageRow && it.message.id == mm.messageId &&
                it.part != AssistantMessagePart.TAIL
        }
        if (idx >= 0) listState.animateScrollToItem(idx)
    }
    LaunchedEffect(searchOpen) { if (searchOpen) runCatching { searchFocus.requestFocus() } }

    fun nextMatch() { if (matches.isNotEmpty()) currentIdx = if (currentIdx >= matches.size - 1) 0 else currentIdx + 1 }
    fun prevMatch() { if (matches.isNotEmpty()) currentIdx = if (currentIdx <= 0) matches.size - 1 else currentIdx - 1 }

    var followNewest by remember(conversationId) {
        mutableStateOf(focusMessageId == null && initialQuery == null)
    }
    var userDragging by remember(conversationId) { mutableStateOf(false) }
    var pendingPreviewAnchorMove by remember(conversationId) {
        mutableStateOf(false)
    }
    var assistantIdAtSend by remember(conversationId) {
        mutableStateOf<String?>(null)
    }
    var seenPreviewRunKey by remember(conversationId) {
        mutableStateOf<String?>(null)
    }
    val newestId = visible.firstOrNull()?.id
    fun movePreviewAnchorToLatest() {
        val task = browserPreview ?: return
        val latest = latestAssistantId ?: return
        if (task.anchorMessageId != latest) {
            container.browserSession.setBrowserPreviewAnchor(
                task.runKey,
                latest,
            )
        }
    }
    var previousNewestId by remember(conversationId) {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(newestId) {
        val previous = previousNewestId
        previousNewestId = newestId
        if (previous != null && previous != newestId &&
            followNewest && newestId != null
        ) {
            listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    userDragging = true
                    followNewest = false
                }
                is DragInteraction.Stop,
                is DragInteraction.Cancel -> userDragging = false
            }
        }
    }
    LaunchedEffect(
        listState,
        browserPreview?.runKey,
        latestAssistantId,
    ) {
        snapshotFlow { nearBottom }.collect { isNearBottom ->
            if (isNearBottom && userDragging) {
                followNewest = true
                movePreviewAnchorToLatest()
            }
        }
    }
    LaunchedEffect(browserPreview?.runKey, previewAnchorId) {
        val task = browserPreview ?: return@LaunchedEffect
        val anchor = previewAnchorId ?: return@LaunchedEffect
        if (task.anchorMessageId != anchor) {
            container.browserSession.setBrowserPreviewAnchor(
                task.runKey,
                anchor,
            )
        }
    }
    LaunchedEffect(
        latestAssistantId,
        followNewest,
        nearBottom,
        pendingPreviewAnchorMove,
        previewAnchorVisible,
    ) {
        val task = browserPreview ?: return@LaunchedEffect
        if (browserPreviewShouldMoveAnchor(
                anchorMessageId = task.anchorMessageId,
                latestAssistantMessageId = latestAssistantId,
                followNewest = followNewest,
                nearBottom = nearBottom,
                pendingSendMove = pendingPreviewAnchorMove,
                anchorVisible = previewAnchorVisible,
            )
        ) {
            movePreviewAnchorToLatest()
        }
        if (pendingPreviewAnchorMove &&
            latestAssistantId != assistantIdAtSend
        ) {
            pendingPreviewAnchorMove = false
        }
    }
    LaunchedEffect(
        browserPreview?.runKey,
        previewAnchorId,
        chatRows.size,
    ) {
        val task = browserPreview ?: return@LaunchedEffect
        if (seenPreviewRunKey == task.runKey) return@LaunchedEffect
        val wasFollowing = followNewest
        val wasNearBottom = nearBottom
        seenPreviewRunKey = task.runKey
        followNewest = false
        if (wasFollowing || wasNearBottom) {
            withFrameNanos { }
            val headIndex = chatRows.indexOfFirst {
                it is MessageRow &&
                    it.part == AssistantMessagePart.HEAD &&
                    it.message.id == previewAnchorId
            }
            val targetIndex = if (headIndex >= 0) {
                headIndex
            } else {
                chatRows.indexOfFirst { it is PreviewRow }
            }
            if (targetIndex >= 0) {
                runCatching { listState.scrollToItem(targetIndex, 0) }
            }
        }
    }

    val provider = providers.firstOrNull { it.id == currentProviderId }
    val modelName = currentModelName.orEmpty()
    val modelMissing = provider == null || modelName.isBlank()
    val chipLabel = when {
        provider == null || modelName.isBlank() -> "Select model"
        providers.size >= 2 -> provider.name + " · " + modelName
        else -> modelName
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ChatBackground(
            theme,
            isEmpty = visible.isEmpty() && messagesLoaded,
            welcomeOffsetState = welcomeOffsetState,
        )
    Scaffold(
        containerColor = if (theme == ThemeMode.LIGHT || theme == ThemeMode.DARK || theme == ThemeMode.OCEAN || theme == ThemeMode.FOREST || theme == ThemeMode.EMBER) Color.Transparent else MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            InputBar(
                draft = vm.draft,
                onDraft = { vm.draft = it },
                images = vm.pendingImages,
                onRemoveImage = vm::removePendingImage,
                generating = generating,
                onSend = {
                    if (!generating && (vm.draft.isNotBlank() || vm.pendingImages.isNotEmpty() || vm.pendingTextFiles.isNotEmpty())) {
                        followNewest = true
                        pendingPreviewAnchorMove = true
                        assistantIdAtSend = latestAssistantId
                    }
                    askNotificationPermissionOnce()
                    vm.send()
                },
                onStop = { vm.stop() },
                onPickGallery = { pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                subAgents = members.filter { it.isAgent && it.enabled },
                onOpenMembers = onOpenMembers,
                servingAgentName = servingAgent?.name,
                onSelectAgent = { vm.setServingAgent(it) },
                onClearServingAgent = { vm.setServingAgent(null) },
                textFiles = vm.pendingTextFiles,
                onRemoveTextFile = vm::removePendingTextFile,
                onPickTextFile = { textFileLauncher.launch("*/*") },
                inputFocus = inputFocus,
                modelLabel = chipLabel,
                modelMissing = modelMissing,
                onPickModel = { showModelPicker = true },
                hasArtBackground = theme == ThemeMode.LIGHT || theme == ThemeMode.DARK || theme == ThemeMode.OCEAN || theme == ThemeMode.FOREST || theme == ThemeMode.EMBER,
            )
        },
        topBar = {
            if (searchOpen) {
                TopAppBar(
                    expandedHeight = 56.dp,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = { searchOpen = false; query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Close search")
                        }
                    },
                    title = {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            placeholder = { Text("Search in this chat") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { nextMatch() }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            shape = TovShapes.large,
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                        )
                    },
                    actions = {
                        if (query.isNotBlank()) {
                            Text(if (matches.isEmpty()) "0/0" else "${currentIdx + 1}/${matches.size}", style = MaterialTheme.typography.labelMedium)
                        }
                        IconButton(
                            enabled = matches.isNotEmpty(),
                            onClick = { prevMatch() },
                        ) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous result") }
                        IconButton(
                            enabled = matches.isNotEmpty(),
                            onClick = { nextMatch() },
                        ) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next result") }
                    },
                )
            } else {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    titleFontSize = 18.sp,
                    title = {
                        val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
                        Text(
                            displayTitle(conv?.title ?: ""),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = (screenWidthDp * 0.6f).dp),
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onOpenDrawer) {
                            TovLineIconView(
                                TovLineIcon.Menu,
                                "Conversations",
                                MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onNewChat) {
                            Icon(
                                androidx.compose.ui.res.painterResource(com.example.byokchat.R.drawable.ic_new_chat),
                                contentDescription = "New chat",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(23.dp),
                            )
                        }
                        Box {
                            IconButton(onClick = { showMenu = true; showContextEngine = false }) {
                                TovLineIconView(
                                    TovLineIcon.More,
                                    "More",
                                    MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            if (showMenu) {
                                TovMenuPopup(
                                    alignment = Alignment.TopEnd,
                                    offset = IntOffset(0, with(density) { 52.dp.roundToPx() }),
                                    onDismiss = { showMenu = false; showContextEngine = false },
                                ) {
                                    if (!showContextEngine) {
                                        TovMenuRow(
                                            icon = null,
                                            drawableRes = com.example.byokchat.R.drawable.ic_history,
                                            label = "History",
                                            onClick = {
                                                showMenu = false
                                                showHistory = true
                                            },
                                        )
                                        TovMenuRow(
                                            icon = TovLineIcon.Layers,
                                            label = "Context Engine",
                                            showChevron = true,
                                            onClick = { showContextEngine = true },
                                        )
                                        TovMenuRow(
                                            icon = TovLineIcon.Play,
                                            label = "Media played",
                                            onClick = {
                                                showMenu = false
                                                showRecentlyPlayed = true
                                            },
                                        )
                                        TovMenuDivider()
                                        TovMenuRow(
                                            icon = null,
                                            drawableRes = com.example.byokchat.R.drawable.ic_settings_gear,
                                            label = "Settings",
                                            onClick = {
                                                showMenu = false
                                                onOpenSettings()
                                            },
                                        )
                                    } else {
                                        TovMenuHeader("CONTEXT ENGINE") { showContextEngine = false }
                                        TovMenuRow(
                                            icon = TovLineIcon.Doc,
                                            label = "RCP",
                                            description = "Rules, context & prompt",
                                            iconInCircle = false,
                                            onClick = {
                                                showMenu = false
                                                showContextEngine = false
                                                onOpenRequestPanel()
                                            },
                                        )
                                        TovMenuRow(
                                            icon = TovLineIcon.Window,
                                            label = "Context window",
                                            description = "What the model sees now",
                                            iconInCircle = false,
                                            onClick = {
                                                showMenu = false
                                                showContextEngine = false
                                                showMemory = true
                                            },
                                        )
                                        TovMenuRow(
                                            icon = TovLineIcon.List,
                                            label = "Log",
                                            description = "Tool calls & results",
                                            iconInCircle = false,
                                            onClick = {
                                                showMenu = false
                                                showContextEngine = false
                                                onOpenRequestLog()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        val screenHeight = fullWindowHeightDp()
        val imeBottomPx = WindowInsets.ime.getBottom(density)
        val imeHeightDp = with(density) { imeBottomPx.toDp() }
        val restBottomPadding = (padding.calculateBottomPadding() - imeHeightDp).coerceAtLeast(0.dp)
        val greetingAreaHeight = screenHeight - padding.calculateTopPadding() - restBottomPadding
        SideEffect {
            if (imeBottomPx == 0) {
                stableTopPadding = padding.calculateTopPadding()
                stableGreetingAreaHeight = greetingAreaHeight
            }
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            MediaMiniPlayerHost(container)
            run {
                val browserWaiting by container.browserSession.waitingForUser.collectAsState()
                val waiting = browserWaiting?.takeIf {
                    it.conversationId == null || it.conversationId == conversationId
                }
                if (waiting != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                waiting.message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { openBrowserFromChat() }) { Text("Open browser") }
                        }
                    }
                }
                val heldNotices by container.browserSession
                    .heldBrowserTaskNotices.collectAsState()
                val held = heldNotices[conversationId]
                if (held != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                held.message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                container.browserSession.stop()
                            }) { Text("Stop that task") }
                            TextButton(onClick = { openBrowserFromChat() }) {
                                Text("Open browser")
                            }
                        }
                    }
                }
            }
            val hasWorkspaceTools = remember(toolPrefs) { container.registry.hasEnabledWorkspaceTools() }
            val showNoFolderBanner = hasWorkspaceTools && playgroundUris.isEmpty()
            val showLostAccessBanner = hasWorkspaceTools && playgroundUris.isNotEmpty() && workspaceOk == false
            if (showNoFolderBanner || showLostAccessBanner) {
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (showLostAccessBanner) "Playground folder access was lost. Remove it and add it again in Settings."
                            else "No playground folder is chosen",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (showLostAccessBanner) TextButton(onClick = onOpenStorage) { Text("Open Settings") }
                        else TextButton(onClick = pickFolder) { Text("Add folder") }
                    }
                }
            }
            conflictName?.let { name ->
                InfoDialog(
                    title = "Folder name conflict",
                    message = "A folder named $name already exists in your AI playground. Please choose a folder with a different name.",
                    onDismiss = { conflictName = null },
                )
            }
            if (showRecentlyPlayed) {
                RecentlyPlayedDialog(
                    tracks = recentlyPlayedTracks,
                    onDismiss = { showRecentlyPlayed = false },
                    onReplay = { track ->
                        showRecentlyPlayed = false
                        scope.launch {
                            try {
                                MediaTools.replayPlayedTrack(container, conversationId, track)
                            } catch (e: Exception) {
                                snackbar.showSnackbar(e.message ?: "Could not play this track.")
                            }
                        }
                    },
                )
            }
            if (sessionStorageUri == null) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "No storage folder is chosen, so this chat has no history file and edits outside the app won't sync.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onOpenStorage) { Text("Choose folder") }
                    }
                }
            }
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().clipToBounds(),
            ) {
                EmptyStateBlock(
                    visible = visible.isEmpty() && messagesLoaded,
                    hasTopArt = topArt != null,
                    greetingAreaHeight = greetingAreaHeight,
                    welcomeOffsetState = welcomeOffsetState,
                    noProvider = providers.isEmpty(),
                    noModel = providers.isNotEmpty() && conv != null && modelName.isBlank(),
                    onConnect = { onOpenProvider(null) },
                    onPickModel = { showModelPicker = true },
                )
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    reverseLayout = true,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 0.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(
                        chatRows,
                        key = { it.key },
                        contentType = { it.contentType },
                    ) { row ->
                      if (row is PreviewRow) {
                        browserPreview?.takeIf { it.runKey == row.runKey }
                            ?.let { task ->
                                previewContent(task, previewTabInfo)
                            }
                      } else if (row is MessageRow) {
                        val m = row.message
                      Box(
                        Modifier.fillMaxWidth().background(
                            if (m.id == historyHighlightId) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            else Color.Transparent,
                            androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        ),
                      ) {
                        val cur = matches.getOrNull(currentIdx)
                        val hl = if (searchOpen && query.isNotBlank()) Highlight(query, if (cur?.messageId == m.id) cur.occurrence else -1) else null
                        if (m.role == "event") {
                            Surface(
                                color = MaterialTheme.colorScheme
                                    .surfaceContainerLow,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 24.dp),
                            ) {
                                Text(
                                    m.text,
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 12.dp,
                                        vertical = 8.dp,
                                    ),
                                )
                            }
                        } else if (m.role == "user") {
                            UserMessage(
                                m, generating, hl, actions,
                                historyEditingEnabled = historyEditingEnabled,
                                isTailTurn = m.turnId == tailTurnId,
                                turnLabel = turnLabels[m.turnId]?.let { "T$it" },
                            )
                        } else {
                            val fix = if (m.status == "error") errorFix(m.error, provider, modelName) else null
                            val help = if (m.status == "error") apiErrorHelp(m.error, provider) else null
                            run {
                                val senderMember = m.sender?.let { subAgentMember(it) } ?: mainMember
                                val senderNameClick = m.sender?.let { sid ->
                                    { onOpenSubConversation(sid) }
                                } ?: { onOpenMainConversation() }
                                AssistantMessage(
                                m, generating, historyEditingEnabled, m.turnId == tailTurnId, hl, actions,
                                workSegments = if (
                                    row.part == AssistantMessagePart.TAIL
                                ) {
                                    emptyList()
                                } else {
                                    segmentsByHost[m.id].orEmpty() +
                                        if (m.id in standaloneAnchors) {
                                            listOfNotNull(segmentsByAnchor[m.id])
                                        } else {
                                            emptyList()
                                        }
                                },
                                liveSegmentAnchors = liveSegmentAnchors,
                                workingSenderIds = workingSenderIds,
                                pillWaitingForName = if (
                                    row.part == AssistantMessagePart.TAIL
                                ) {
                                    null
                                } else {
                                    (segmentsByHost[m.id].orEmpty() +
                                        if (m.id in standaloneAnchors) {
                                            listOfNotNull(segmentsByAnchor[m.id])
                                        } else {
                                            emptyList()
                                        })
                                        .firstOrNull()?.sender
                                        ?.let { waitingDeliveries[it] }
                                },
                                fileCards = if (
                                    row.part == AssistantMessagePart.HEAD
                                ) {
                                    emptyList()
                                } else {
                                    fileCardsByMessageId[m.id].orEmpty()
                                },
                                senderMember = senderMember,
                                onSenderNameClick = senderNameClick,
                                errorDismissed = m.id in dismissedErrorIds,
                                onDismissError = { vm.dismissError(m.id) },
                                showActions = row.part !=
                                    AssistantMessagePart.HEAD &&
                                    m.id == lastAnswerId,
                                errorFix = fix,
                                onErrorFix = { f ->
                                    when (f) {
                                        ErrorFix.PROVIDER_SETTINGS -> onOpenProvider(provider?.id)
                                        ErrorFix.PICK_MODEL -> showModelPicker = true
                                    }
                                },
                                errorExplanation = help?.explanation,
                                onRetryError = { vm.retryTurn(m.turnId) },
                                reducedRetryLabel = help?.reducedRetry?.label(),
                                onReducedRetry = help?.reducedRetry?.let { r -> { vm.retryTurn(m.turnId, r.repairMode()) } },
                                showNewChat = m.status == "error" && m.turnId in retriedTurns,
                                onNewChat = onNewChat,
                                liveText = if (m.status == "streaming") liveText.value[m.id] else null,
                                browserPreview = if (
                                    row.part == AssistantMessagePart.HEAD
                                ) {
                                    browserPreview?.let { task ->
                                        {
                                            previewContent(
                                                task,
                                                previewTabInfo,
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                                part = row.part,
                                )
                            }
                        }
                      }
                      }
                    }
                }
                if (showScrollArrow && !pageOverlaysHidden) {
                    Surface(
                        onClick = {
                            followNewest = true
                            movePreviewAnchorToLatest()
                            scope.launch {
                                listState.animateScrollToItem(0)
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        shadowElevation = 6.dp,
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .padding(
                                end = SCROLL_ARROW_END_MARGIN,
                                bottom = SCROLL_ARROW_BOTTOM_MARGIN,
                            )
                            .size(SCROLL_ARROW_SIZE),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = "Scroll to latest",
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
                if (!pageOverlaysHidden) run {
                    val fabSizePx = with(density) { 58.dp.toPx() }
                    val marginPx = with(density) { 14.dp.toPx() }
                    val containerWidthPx = with(density) { maxWidth.toPx() }
                    val containerHeightPx = with(density) { maxHeight.toPx() }
                    val arrowSizePx = with(density) {
                        SCROLL_ARROW_SIZE.toPx()
                    }
                    val maxXPx = (containerWidthPx - fabSizePx - marginPx)
                        .coerceAtLeast(marginPx)
                    val maxYPx = (containerHeightPx - fabSizePx - marginPx)
                        .coerceAtLeast(marginPx)
                    val savedFabOnLeft by container.settings.browserFabOnLeft
                        .collectAsState()
                    val savedFabYFraction by container.settings
                        .browserFabYFraction.collectAsState()
                    val savedFabOffset = if (savedFabYFraction < 0f) {
                        Offset(
                            maxXPx,
                            (maxYPx - arrowSizePx -
                                with(density) {
                                    BROWSER_FAB_ARROW_GAP.toPx()
                                }).coerceAtLeast(marginPx),
                        )
                    } else {
                        Offset(
                            if (savedFabOnLeft) marginPx else maxXPx,
                            marginPx + savedFabYFraction *
                                (maxYPx - marginPx),
                        )
                    }
                    var fabOffset by remember { mutableStateOf<Offset?>(null) }
                    val currentFabOffset = fabOffset?.let {
                        Offset(
                            it.x.coerceIn(marginPx, maxXPx),
                            it.y.coerceIn(marginPx, maxYPx),
                        )
                    } ?: savedFabOffset
                    var arrowWasShown by remember { mutableStateOf(false) }
                    LaunchedEffect(
                        showScrollArrow,
                        containerWidthPx,
                        containerHeightPx,
                    ) {
                        if (showScrollArrow && !arrowWasShown) {
                            val pushedY = browserFabPushedUpY(
                                fabX = currentFabOffset.x,
                                fabY = currentFabOffset.y,
                                fabSizePx = fabSizePx,
                                containerWidthPx = containerWidthPx,
                                containerHeightPx = containerHeightPx,
                                arrowSizePx = arrowSizePx,
                                arrowEndMarginPx = with(density) {
                                    SCROLL_ARROW_END_MARGIN.toPx()
                                },
                                arrowBottomMarginPx = with(density) {
                                    SCROLL_ARROW_BOTTOM_MARGIN.toPx()
                                },
                                gapPx = with(density) {
                                    BROWSER_FAB_ARROW_GAP.toPx()
                                },
                            )
                            if (pushedY != null &&
                                pushedY < currentFabOffset.y
                            ) {
                                val pushed = Offset(
                                    currentFabOffset.x,
                                    pushedY.coerceAtLeast(marginPx),
                                )
                                fabOffset = pushed
                                val onLeft = pushed.x + fabSizePx / 2f <
                                    (maxXPx + fabSizePx) / 2f
                                val yFraction = if (maxYPx > marginPx) {
                                    (pushed.y - marginPx) /
                                        (maxYPx - marginPx)
                                } else {
                                    1f
                                }
                                container.settings.setBrowserFabPosition(
                                    onLeft,
                                    yFraction,
                                )
                            }
                        }
                        arrowWasShown = showScrollArrow
                    }
                    BrowserChatFab(
                        agentWorkingWeb = agentWorkingWeb,
                        onClick = { openBrowserFromChat() },
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    currentFabOffset.x.roundToInt(),
                                    currentFabOffset.y.roundToInt(),
                                )
                            }
                            .pointerInput(maxXPx, maxYPx) {
                                fun snapToEdge() {
                                    val endOffset = fabOffset ?: savedFabOffset
                                    val onLeft = endOffset.x + fabSizePx / 2f <
                                        (maxXPx + fabSizePx) / 2f
                                    val snappedX = if (onLeft) marginPx else maxXPx
                                    val snappedY = endOffset.y.coerceIn(marginPx, maxYPx)
                                    fabOffset = Offset(snappedX, snappedY)
                                    val yFraction = if (maxYPx > marginPx) {
                                        (snappedY - marginPx) / (maxYPx - marginPx)
                                    } else {
                                        1f
                                    }
                                    container.settings.setBrowserFabPosition(onLeft, yFraction)
                                }
                                detectDragGestures(
                                    onDragEnd = { snapToEdge() },
                                    onDragCancel = { snapToEdge() },
                                ) { change, drag ->
                                    change.consume()
                                    val baseOffset = fabOffset ?: savedFabOffset
                                    fabOffset = Offset(
                                        (baseOffset.x + drag.x).coerceIn(marginPx, maxXPx),
                                        (baseOffset.y + drag.y).coerceIn(marginPx, maxYPx),
                                    )
                                }
                            },
                    )
                }
            }
        }
    }
    }

    if (showHistory) {
        HistoryBottomSheet(
            messages = chrono,
            senderName = { m ->
                when {
                    m.role == "user" -> "You"
                    m.role == "event" -> "Event"
                    m.sender != null -> subAgentMember(m.sender).name
                    else -> mainMember?.name ?: "Assistant"
                }
            },
            editEnabled = historyEditingEnabled,
            generating = generating,
            historyFileAvailable = conv != null && sessionStorageUri != null,
            onToggleEdit = { container.settings.setHistoryEditingEnabled(it) },
            onOpenHistoryFile = {
                val path = conv?.let { com.example.byokchat.chat.HistoryExporter.historyPath(it) }
                if (path != null) {
                    openFileAt(context, container.fs, path, onError = { msg ->
                        scope.launch { snackbar.showSnackbar(msg) }
                    }, inSessionStorage = true)
                }
            },
            onEdit = { m -> showHistory = false; actions.edit(m) },
            onDelete = { m -> showHistory = false; deleteConfirm = m },
            onJump = { m ->
                showHistory = false
                scope.launch {
                    var row = chatRows.firstOrNull {
                        it is MessageRow && it.message.id == m.id &&
                            it.part != AssistantMessagePart.TAIL
                    } as? MessageRow
                    if (row == null) {
                        row = chatRows.firstOrNull {
                            it is MessageRow &&
                                it.message.turnId == m.turnId &&
                                it.part != AssistantMessagePart.TAIL
                        } as? MessageRow
                    }
                    val idx = row?.let { chatRows.indexOf(it) } ?: -1
                    if (idx >= 0 && row != null) {
                        followNewest = false
                        listState.scrollToItem(idx)
                        historyHighlightId = row.message.id
                        kotlinx.coroutines.delay(1800)
                        if (historyHighlightId == row.message.id) {
                            historyHighlightId = null
                        }
                    }
                }
            },
            onDismiss = { showHistory = false },
        )
    }
    deleteConfirm?.let { m ->
        ConfirmDialog(
            title = "Delete turn?",
            message = "Deleting a message removes its whole turn: the question, the tool rounds and the answer.",
            confirmLabel = "Delete",
            onConfirm = { deleteConfirm = null; vm.deleteTurn(m.turnId) },
            onDismiss = { deleteConfirm = null },
        )
    }
    if (showModelPicker) {
        ModelPickerSheet(
            providers = providers,
            providerId = currentProviderId ?: "",
            model = currentModelName ?: "",
            refreshing = modelsRefreshing,
            onSelect = { pid, model -> vm.setModel(pid, model); showModelPicker = false },
            onTogglePin = { pid, model -> vm.togglePin(pid, model) },
            onConnect = { showModelPicker = false; onOnboarding() },
            onDismiss = { showModelPicker = false },
        )
    }
    val editState = editing
    if (editState != null) {
        MessageEditSheet(
            state = editState,
            saveLabel = if (editState.regen) "Save & regenerate" else "Save",
            onChange = { t -> editing = editing?.copy(text = t) },
            onSave = { st ->
                editing = null
                if (st.regen) requestRegen(st.turnId, st.text) { editing = st }
                else vm.saveEdit(st.messageId, st.text) { editing = st }
            },
            onCancel = { editing = null },
        )
    }
    val ghostState = ghostTurn
    if (ghostState != null) {
        GhostTurnSheet(
            state = ghostState,
            onUserChange = { t -> ghostTurn = ghostTurn?.copy(userText = t) },
            onAssistantChange = { t -> ghostTurn = ghostTurn?.copy(assistantText = t) },
            onSave = { st ->
                ghostTurn = null
                vm.addGhostTurn(st.turnId, st.userText, st.assistantText) { ghostTurn = st }
            },
            onCancel = { ghostTurn = null },
        )
    }
    if (showMemory) memoryStats?.let { st ->
        ChatMemoryDialog(
            used = st.used,
            limit = contextLimit,
            dropped = st.droppedTurns,
            isEstimate = st.isEstimate,
            open = true,
            onDismiss = { showMemory = false; memoryStats = null },
            onOpenMessages = onOpenMessages,
            onLimitChange = { vm.setContextWindowLimit(it) },
            onLimitChangeFinished = { scope.launch { memoryStats = vm.computeTokenStats() } },
        )
    }
    LaunchedEffect(vm.historyEditNotice) {
        val notice = vm.historyEditNotice ?: return@LaunchedEffect
        Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
        vm.dismissHistoryEditNotice()
    }
    if (vm.historyEditOffDialog) {
        AlertDialog(
            onDismissRequest = { vm.dismissHistoryEditOffDialog() },
            title = { Text("History editing is off") },
            text = {
                Text(
                    "Your edit to history.md was overwritten because Edit history is off. " +
                        "To edit history, turn on Edit history in RCP History first, then edit the file."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissHistoryEditOffDialog()
                    onOpenHistoryEdit()
                }) { Text("Open History") }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissHistoryEditOffDialog() }) { Text("Close") }
            },
        )
    }
    regenPrompt?.let { rp ->
        AlertDialog(
            onDismissRequest = { regenPrompt = null; rp.onCancel() },
            title = { Text("Create another branch?") },
            text = {
                Text(
                    "There are ${rp.later} more turn(s) after this one.\n\n" +
                        "\u2022 Yes: start a new chat and regenerate the answer there. This chat stays as it is.\n" +
                        "\u2022 No: regenerate right here; the turns after this one will be deleted."
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { regenPrompt = null; rp.onCancel() }) { Text("Cancel") }
                    TextButton(onClick = { regenPrompt = null; vm.regenerateHere(rp.turnId, rp.newText, rp.onCancel) }) { Text("No") }
                    TextButton(onClick = { regenPrompt = null; vm.regenerateInBranch(rp.turnId, rp.newText, rp.onCancel) }) { Text("Yes") }
                }
            },
        )
    }
}

internal fun formatTokens(n: Int): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
    n >= 1000 -> String.format(java.util.Locale.US, "%.1fk", n / 1000.0).replace(".0k", "k")
    else -> n.toString()
}

private const val GreetingSpacerFraction = 0.55f

@Composable
private fun EmptyStateBlock(
    visible: Boolean,
    hasTopArt: Boolean,
    greetingAreaHeight: Dp,
    welcomeOffsetState: State<IntOffset>,
    noProvider: Boolean,
    noModel: Boolean,
    onConnect: () -> Unit,
    onPickModel: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(300)),
        exit = fadeOut(animationSpec = tween(300)),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (hasTopArt) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height((greetingAreaHeight * GreetingSpacerFraction).coerceAtLeast(0.dp)))
                ChatEmptyState(
                    noProvider = noProvider,
                    noModel = noModel,
                    onConnect = onConnect,
                    onPickModel = onPickModel,
                    hasTopArt = hasTopArt,
                    welcomeOffsetState = welcomeOffsetState,
                )
            }
        } else {
            Box(Modifier.fillMaxWidth().height(greetingAreaHeight)) {
                ChatEmptyState(
                    noProvider = noProvider,
                    noModel = noModel,
                    onConnect = onConnect,
                    onPickModel = onPickModel,
                    modifier = Modifier.align(Alignment.Center),
                    hasTopArt = hasTopArt,
                    welcomeOffsetState = welcomeOffsetState,
                )
            }
        }
    }
}
