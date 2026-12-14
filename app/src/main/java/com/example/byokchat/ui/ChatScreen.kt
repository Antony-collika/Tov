package com.example.byokchat.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.byokchat.container
import com.example.byokchat.browser.BrowserOwnership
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
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

private data class RegenPrompt(val turnId: String, val newText: String?, val later: Int, val onCancel: () -> Unit = {})
private data class Match(val messageId: String, val occurrence: Int)

/**
 * Extra push-up clearance above the red line (Duy 03/12/2026): with a
 * tall keyboard the input bar rises high enough that the greeting,
 * which correctly ends with its bottom on the red line (art bottom at
 * rest), still touches the input bar. The block therefore slides this
 * much further than D, so at full open it ends this far above the red
 * line — clear of the input bar on any keyboard height. D itself is
 * unchanged; this is a separate, adjustable clearance on top of it,
 * scaling with the keyboard progress like D (at rest, progress 0,
 * nothing changes). It applies to every theme — art and text-only share
 * the push logic below.
 */
private val WELCOME_PUSH_EXTRA_CLEARANCE = 20.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    conversationId: String,
    focusMessageId: String? = null,
    initialQuery: String? = null,
    /** Set when this conversation was just created as a branch of another one. */
    branchFrom: String? = null,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBranch: (String) -> Unit,
    onOpenOriginal: (String) -> Unit,
    onBranchNoticeShown: () -> Unit,
    onOnboarding: () -> Unit,
    /** Opens the settings of a provider (null = the list of providers). */
    onOpenProvider: (String?) -> Unit,
    /** Starts a fresh chat (used by the "context almost full" hint). */
    onNewChat: () -> Unit,
    /** Opens the "Preview request" Inspector for this chat. */
    onOpenInspector: () -> Unit,
    /** Opens the Messages screen (chat history) for this chat. */
    onOpenMessages: () -> Unit,
    /** Opens the Members screen (group chat members and status) for this chat. */
    onOpenMembers: () -> Unit,
    /** Opens the Main↔sub conversation for a whole session (tapping a sub's avatar on the chat screen). */
    onOpenSubConversation: (agentId: String) -> Unit,
    /** Opens Main's inbox for a whole session (tapping Main's avatar on the chat screen). */
    onOpenMainConversation: () -> Unit,
    /** Opens the request log. */
    onOpenRequestLog: () -> Unit,
    /** Opens the Request panel for this chat. */
    onOpenRequestPanel: () -> Unit,
    /** Opens the Storage settings (used by the "no data storage" banner). */
    onOpenStorage: () -> Unit,
    /** Opens the browser screen for this chat. */
    onOpenBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.container
    val scope = rememberCoroutineScope()
    val vm: ChatViewModel = viewModel(key = conversationId, factory = viewModelFactory {
        initializer { ChatViewModel(container, conversationId) }
    })
    // Đợt fix 11/11/2026 (I2): đồng bộ lại history.md mỗi lần màn chat quay
    // lại foreground — sửa file ngoài khi chat đang mở rồi quay lại cũng
    // được parse (hoặc báo "sửa ngoài không có hiệu lực" khi AI đang trả
    // lời), thay vì chỉ đồng bộ một lần lúc mở chat (init của ViewModel).
    // Chạy lại khi không có gì đổi thì hash làm no-op; init + resume trùng
    // nhau thì mutex trong syncHistoryOnOpen bỏ qua lần sau. Lấy lifecycle
    // từ Activity (không thêm dependency lifecycle-runtime-compose).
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
    // Round 2 (02/12/2026): true once messages have loaded from the DB.
    // The empty state waits for it, so opening an existing chat never
    // flashes the Welcome art first (ghost/afterimage).
    val messagesLoaded by vm.messagesLoaded.collectAsState()
    val generating by vm.generating.collectAsState()
    // Group chat members (Phase 1): You + Main; Main's status follows `generating`.
    val members by vm.members.collectAsState()
    /** Phase 4: a finished sub waiting for its turn to speak — agent id → the agent currently speaking. */
    val waitingDeliveries by vm.waitingDeliveries.collectAsState()
    val mainMember = members.firstOrNull { it.id == "main" }
    // Đợt bỏ provider 12/11/2026: các lượt đã Retry một lần mà vẫn lỗi —
    // bong bóng lỗi của lượt đó thêm nút "Start a new chat".
    val retriedTurns by vm.retriedTurns.collectAsState()
    // Các tin nhắn lỗi đã bấm X tắt (chỉ trong phiên này, trong bộ nhớ
    // ViewModel — xem ChatViewModel.dismissError).
    val dismissedErrorIds by vm.dismissedErrorIds.collectAsState()
    val providers by vm.providers.collectAsState()
    val currentProviderId by vm.currentModelProviderId.collectAsState()
    val currentModelName by vm.currentModel.collectAsState()
    val modelsRefreshing by vm.modelsRefreshing.collectAsState()
    val workspaceOk by container.fs.accessible.collectAsState()
    val playgroundUris by container.settings.playgroundUris.collectAsState()
    val sessionStorageUri by container.settings.sessionStorageUri.collectAsState()
    val toolPrefs by container.toolPrefs.prefs.collectAsState()
    // Đợt bỏ provider 12/11/2026 (sửa theo ý Duy): cài đặt Metadata hiện tại
    // — bong bóng lỗi cần biết provider để giải thích lỗi chữ ký suy luận
    // giải thích đúng (bật lại công tắc, hay dữ liệu đã mất).
    val metadata by container.settings.metadata.collectAsState()
    // Current app theme (Ocean/Forest draw background art behind the chat).
    val theme by container.settings.themeMode.collectAsState()
    // Duy 03/12/2026 (Claude-style push-up block): the "Hi, Welcome" text
    // and the Welcome top art form ONE block that slides up with the
    // keyboard instead of hiding. The block's offset follows the keyboard
    // (0 = closed, 1 = open), so it moves at exactly the keyboard's speed
    // and never jumps or finishes early.
    //
    // Defect 2 fix: the offset used to be driven by a
    // WindowInsetsAnimation callback. On device that callback latched
    // "active" while its progress stayed 0 (its direction inference from
    // the first frames misread the opening animation), which zeroed the
    // offset — and it never re-synced (onEnd did nothing; once active,
    // the imeBottom fallback was bypassed). The progress now comes from
    // the IME bottom inset itself — the same signal that moves the input
    // bar, so it is proven to track the keyboard on device. It follows
    // the keyboard's actual position, so a mid-cancelled animation
    // self-corrects (the block slides back with the keyboard).
    val density = LocalDensity.current
    // Full window height (see fullWindowHeightDp in ChatBackground.kt):
    // includes the area under the system bars, so the background and the
    // push geometry cover the whole window with no pale gap at the bottom.
    val screenHeightPx = with(density) { fullWindowHeightDp().toPx() }.roundToInt()
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }.roundToInt()
    // Stable greeting geometry, captured from the Scaffold's rest padding
    // (see the Scaffold lambda): the top padding and the greeting-area
    // height with the keyboard CLOSED. Set on the first frame and only
    // refreshed while the keyboard is closed, so the push distance D
    // derived from them is predetermined — never a live layout
    // measurement.
    var stableTopPadding by remember { mutableStateOf<Dp?>(null) }
    var stableGreetingAreaHeight by remember { mutableStateOf<Dp?>(null) }
    // The keyboard progress and the welcome offset live in
    // [rememberWelcomeOffset] (ChatBackground.kt): the IME inset is read
    // only in that small scope, so the ChatScreen body does not redraw
    // per keyboard frame, and the full keyboard height is the REAL
    // measured height (remembered + persisted), never a % guess
    // (Duy 04/12/2026). It is created below, once the push distance
    // below is known.
    // Push distance D (px), PREDETERMINED per theme from the approved rest
    // layout (Duy 03/12/2026): the text bottom minus the art bottom at
    // rest (keyboard closed). Both ends come from the drawable's own
    // geometry through the full-screen Crop mapping — never measured.
    // The "Hi, Welcome" greeting is baked INTO the top art (Duy
    // 03/12/2026), so its bottom is the fixed drawable value
    // WELCOME_GREETING_BOTTOM_DRAWABLE (445/800) and the art bottom is
    // the theme's drawable value (Ocean 391, Forest 383; text-only
    // themes use the shared 383 reference). At rest the text and the
    // art keep their approved positions, and D is this fixed gap —
    // never a hardcoded dp value, and never a live position measurement.
    // The push logic never names a theme: it only asks whether the
    // current theme has top art. All five themes have top art now
    // (Duy 05/12/2026, Dark wired); the text-only block below is only
    // a fallback for a future theme without art — its greeting is still
    // a real Text, centred in the stable greeting area, pushed up by
    // the same rule against the shared reference level (formula below,
    // unchanged), so its text ends at the same height a themed block
    // would.
    val topArt = welcomeTopArtFor(theme)
    val artBottomDrawable = topArt?.artBottom ?: WELCOME_TOP_ART_BOTTOM_REFERENCE
    val predeterminedArtBottomPx = topArtBottomPxFor(artBottomDrawable, screenWidthPx.toFloat(), screenHeightPx.toFloat())
    val predeterminedGreetingBottomPx = topArtBottomPxFor(WELCOME_GREETING_BOTTOM_DRAWABLE, screenWidthPx.toFloat(), screenHeightPx.toFloat())
    val predeterminedPushDistancePx = if (topArt != null) {
        // Art themes: both ends of D from the drawable (baked greeting).
        (predeterminedGreetingBottomPx - predeterminedArtBottomPx).coerceAtLeast(0)
    } else run {
        // Text-only themes: greeting is a real Text, centred in the
        // stable greeting area — one headlineMedium line tall (the line
        // height is read from the exact style the greeting Text uses).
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
    // The extra clearance (see WELCOME_PUSH_EXTRA_CLEARANCE) rides on
    // top of D: at full open the block ends 20dp above the red line,
    // clear of the input bar even on a tall keyboard; at rest the
    // offset is 0, so the rest position is pixel-identical.
    val pushDistancePx = predeterminedPushDistancePx + with(density) { WELCOME_PUSH_EXTRA_CLEARANCE.toPx() }.roundToInt()
    // The block's offset: -(D + extra clearance) at full keyboard progress, 0 when closed.
    // Fixed rule (Duy 03/12/2026): the offset follows the keyboard's own
    // progress — no separate fixed-duration animation, never finishing
    // early. The same State reaches the top art (ChatBackground) and the
    // text-only greeting, which read it in layout phase (see
    // [rememberWelcomeOffset]); the ChatScreen body never reads it, so
    // it never redraws per keyboard frame.
    val welcomeOffsetState = rememberWelcomeOffset(
        pushDistancePx = pushDistancePx,
        keyboardHeightPx = container.settings.keyboardHeightPx,
        onKeyboardHeightMeasured = container.settings::setKeyboardHeightPx,
    )
    // Text of the answer being streamed. Deliberately NOT read here (no `by`): only the streaming message reads it,
    // so only that message recomposes while the AI is typing.
    val liveText = container.engine.liveText.collectAsState()
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    // Chỉ số 0 là tin mới nhất (đáy màn hình); cuộn lên quá 1 mục thì hiện nút "xuống cuối".
    val showScrollDown by remember { derivedStateOf { listState.firstVisibleItemIndex > 1 } }
    var conflictName by remember { mutableStateOf<String?>(null) }
    val pickFolder = rememberFolderPicker(
        onConflict = { conflictName = it },
    )

    var showModelPicker by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    // Giới hạn toàn cục hiện tại — donut cập nhật theo thời gian thực khi user trượt thanh trong hộp.
    val contextLimit by vm.contextWindowLimit.collectAsState()
    // Số liệu «Context window» chỉ tính khi hộp thoại được mở (xem ChatViewModel.computeTokenStats).
    var memoryStats by remember { mutableStateOf<TokenStats?>(null) }
    LaunchedEffect(showMemory, messages) {
        if (showMemory) memoryStats = vm.computeTokenStats()
    }
    var showMenu by remember { mutableStateOf(false) }
    var showRecentlyPlayed by remember { mutableStateOf(false) }
    // Danh sách "Recently played" của cuộc này: nạp từ DB lần đầu mở hộp
    // thoại trong phiên chạy (store giữ cache trong bộ nhớ sau đó).
    var recentlyPlayedTracks by remember { mutableStateOf<List<PlayedTrack>>(emptyList()) }
    LaunchedEffect(showRecentlyPlayed, conversationId) {
        if (showRecentlyPlayed) {
            try {
                container.recentlyPlayed.load(conversationId)
            } catch (e: Exception) {
                // Lỗi đọc DB không được làm sập màn hình: báo rồi hiện
                // danh sách đang có trong bộ nhớ (có thể rỗng).
                snackbar.showSnackbar("Could not load Recently played.")
            }
            recentlyPlayedTracks = container.recentlyPlayed.list(conversationId)
        }
    }
    var editing by remember { mutableStateOf<EditState?>(null) }
    var ghostTurn by remember { mutableStateOf<GhostTurnState?>(null) }
    var regenPrompt by remember { mutableStateOf<RegenPrompt?>(null) }
    var deleteConfirm by remember { mutableStateOf<MessageEntity?>(null) }

    // ---------- Tìm trong cuộc trò chuyện ----------
    var searchOpen by remember { mutableStateOf(initialQuery != null) }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var currentIdx by remember { mutableIntStateOf(0) }
    var focusApplied by remember { mutableStateOf(focusMessageId == null) }
    val searchFocus = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        if (uris.isNotEmpty()) vm.addImages(uris)
    }
    // Text file (08/12/2026, Duy): the picker shows every file type —
    // validation (text only, size limit) happens after picking.
    val textFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) vm.addTextFile(uri)
    }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) vm.addImages(listOf(u))
        cameraUri = null
    }
    fun launchCamera() {
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraUri = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't open the camera.", Toast.LENGTH_SHORT).show()
        }
    }

    // Xin quyền thông báo đúng một lần, vào lần đầu người dùng gửi tin. Bị từ chối thì im lặng, không hỏi lại.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        // Dù được cấp hay bị từ chối đều không làm gì thêm (cờ "đã hỏi" đã được ghi nên sẽ không hỏi lại).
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

    // Mở ModelPickerSheet thì làm mới danh sách mô hình từ máy chủ của từng provider.
    LaunchedEffect(showModelPicker) {
        if (showModelPicker) vm.refreshModels()
    }

    // Just arrived from "Branch": tell the user what happened and offer a way back to the original chat.
    val noticeFrom = remember { branchFrom }
    LaunchedEffect(Unit) {
        val from = noticeFrom ?: return@LaunchedEffect
        onBranchNoticeShown()
        val r = snackbar.showSnackbar("Branch created", actionLabel = "Original chat", duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) onOpenOriginal(from)
    }

    // Back closes the in-chat search first (otherwise the host opens the drawer)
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
                // Android 13+ already shows its own "copied" confirmation, so only older versions need a toast.
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            },
            edit = { m ->
                // Tin user có file đính kèm: editor chỉ hiện phần chữ
                // (nội dung file được giữ lại khi lưu — 08/12/2026, Duy).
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
    // Đợt 4: nhãn lượt ổn định (T1, T2…) cho bong bóng user, như FPilot.
    val turnLabels = remember(messages) { TurnNumbers.effectiveTurnNumbers(messages) }
    val toolResults = remember(messages) {
        ToolResults(messages.filter { it.role == "tool" && it.toolCallId != null }.associateBy { it.toolCallId!! })
    }
    // Work stream (28/11/2026 revision, Duy): bursts are attached to
    // the next text message from the same speaker in the same turn, so
    // one block reads Avatar + Name → work → text. A burst with no
    // such text stays standalone at its anchor, rendered with its own
    // header there. The grouping only groups rows already in the DB —
    // it never adds anything to Main's request (the 400 fix still holds).
    val segments = remember(chrono, toolResults) {
        groupWorkSegments(chrono, toolResults)
    }
    // anchorId -> host message id (null = standalone at the anchor).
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
    // File cards (chat redesign 28/11/2026): files an agent created in a
    // turn (txt.create / txt.write) show as cards under the turn's last
    // text message — or under the segment's anchor message when the turn
    // has no text at all. Paths are deduplicated, in call order.
    // Only a write that really succeeded gets a card (29/11/2026, Duy):
    // a step counts only when its tool result proves the write succeeded
    // ([isSuccessfulWriteResult]) — before this the card was drawn from
    // the call's arguments alone, so a failed write (e.g. Bob's
    // wrong-path write of weather_hanoi_2026-11-29.txt) still showed a
    // card that opens nothing. A failed write shows only its error line,
    // no card. The plain-error case has been filtered since 29/11; the
    // helper also excludes the two non-error stand-ins (07/12/2026):
    // the error-blocker's refusal and the Interrupted marker, which
    // carry isError=false but prove no file was written. While the tool
    // is still running (no result yet) there is no card yet; it appears
    // once the write succeeds.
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
    // A tool/reasoning row that is not a segment anchor renders nothing
    // (no pill, no bubble) — drop it from the visible list so it leaves
    // no 14dp gap in the chat. The streaming row is never dropped: its
    // text is still arriving (liveText) even though the DB text is blank.
    val visible = remember(chrono, standaloneAnchors) {
        chrono.asReversed().filter { m ->
            // A work row renders nothing on its own: an attached burst
            // renders on its host text message, a non-anchor row is part
            // of its burst. Only a standalone burst's anchor stays, so
            // it can render its own header + work at that spot.
            val isWorkRow = m.role == "assistant" && m.text.isBlank() &&
                (!m.toolCallsJson.isNullOrBlank() || !m.reasoningText.isNullOrBlank())
            !isWorkRow || m.id in standaloneAnchors
        }
    }
    // Only the very last answer of the chat gets the Copy / Regenerate / Branch row; older answers use press-and-hold.
    val lastAnswerId = remember(chrono) {
        chrono.lastOrNull()?.takeIf { it.role == "assistant" && it.text.isNotEmpty() && it.status == "done" }?.id
    }
    // Turns that have an AI message on screen. A turn without one gets "Regenerate" in your message's menu.
    val turnsWithAnswer = remember(chrono) { chrono.filter { it.role == "assistant" }.map { it.turnId }.toSet() }
    // Bỏ dấu một lần: câu tìm và từng tin (chỉ khi đang mở thanh tìm), thay vì bỏ dấu lại mỗi lần gõ.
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
        val idx = visible.indexOfFirst { it.id == mm.messageId }
        if (idx >= 0) listState.animateScrollToItem(idx)
    }
    LaunchedEffect(searchOpen) { if (searchOpen) runCatching { searchFocus.requestFocus() } }

    fun nextMatch() { if (matches.isNotEmpty()) currentIdx = if (currentIdx >= matches.size - 1) 0 else currentIdx + 1 }
    fun prevMatch() { if (matches.isNotEmpty()) currentIdx = if (currentIdx <= 0) matches.size - 1 else currentIdx - 1 }

    // After you send, jump to the newest message even if you had scrolled up, and keep following the reply until
    // you drag the list yourself or the AI is done.
    var followNewest by remember { mutableStateOf(false) }
    val newestId = visible.firstOrNull()?.id
    LaunchedEffect(newestId) { if (followNewest && newestId != null) listState.animateScrollToItem(0) }
    LaunchedEffect(generating) { if (!generating) followNewest = false }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) followNewest = false }
    }

    // Chip chọn mô hình và bảng chọn mô hình đều theo lựa chọn toàn cục, không theo từng cuộc nữa.
    val provider = providers.firstOrNull { it.id == currentProviderId }
    val modelName = currentModelName.orEmpty()
    val modelMissing = provider == null || modelName.isBlank()
    val chipLabel = when {
        provider == null || modelName.isBlank() -> "Select model"
        providers.size >= 2 -> provider.name + " · " + modelName
        else -> modelName
    }

    // Ocean (spec §4, D16): the waves ARE the screen's background — this
    // Box puts them behind the whole Scaffold, so they show behind the
    // top bar and the input bar too, drawn once, static. All five themes
    // draw art here now (Duy 05/12/2026, Dark wired).
    // Round 2 (02/12/2026): the Box carries the scheme background so the
    // transparent parts of the wave art show pale blue, not the white
    // window background (the top of the screen was plain white).
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // D29: isEmpty means truly empty (loaded AND no messages), so
        // the Welcome art never flashes while an existing chat loads.
        ChatBackground(
            theme,
            isEmpty = visible.isEmpty() && messagesLoaded,
            welcomeOffsetState = welcomeOffsetState,
        )
    Scaffold(
        containerColor = if (theme == ThemeMode.LIGHT || theme == ThemeMode.DARK || theme == ThemeMode.OCEAN || theme == ThemeMode.FOREST || theme == ThemeMode.EMBER) Color.Transparent else MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
        // The input bar lives in bottomBar so snackbars (e.g. "Undo") appear above it instead of covering it.
        bottomBar = {
            InputBar(
                draft = vm.draft,
                onDraft = { vm.draft = it },
                images = vm.pendingImages,
                onRemoveImage = vm::removePendingImage,
                generating = generating,
                onSend = {
                    if (!generating && (vm.draft.isNotBlank() || vm.pendingImages.isNotEmpty() || vm.pendingTextFiles.isNotEmpty())) followNewest = true
                    askNotificationPermissionOnce()
                    vm.send()
                },
                onStop = vm::stop,
                onPickGallery = { pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onPickCamera = { launchCamera() },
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
                    // Chỉ hạ chiều cao 56dp (Duy 06/12/2026) — title là
                    // TextField nên KHÔNG dùng TovTopBar (không áp
                    // style title 20sp SemiBold vào ô nhập).
                    expandedHeight = 56.dp,
                    // Transparent so the theme's chat background art (Ocean
                    // waves/illustration) shows behind it.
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
                            // Enter jumps to the next match (and keeps the keyboard open)
                            keyboardActions = KeyboardActions(onSearch = { nextMatch() }),
                            // Hộp nền (06/12/2026, Duy): như ô nhập màn
                            // Members — nền màu thẻ, chữ nằm trên nền của
                            // chính ô nhập, không nằm thẳng trên nền chat.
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
                    // Transparent so the theme's chat background art (Ocean
                    // waves/illustration) shows behind it.
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = {
                        Text(displayTitle(conv?.title ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = {
                        IconButton(onClick = onOpenDrawer) { Icon(Icons.Default.Menu, contentDescription = "Conversations") }
                    },
                    actions = {
                        // Group chat (Phase 1 fix): the members strip is gone
                        // (it wasted space when the mini-player shows); this
                        // group icon opens the Members screen instead.
                        IconButton(onClick = onOpenMembers) { Icon(Icons.Default.Group, contentDescription = "Members") }
                        // Browser (web-session MVP, 11/12/2026): opens the
                        // browser screen. A dot marks an active web-agent
                        // task (a brief is set and the task has not ended).
                        run {
                            val browserOwnership by container.browserSession.ownership.collectAsState()
                            val browserTask by container.browserSession.taskBrief.collectAsState()
                            val browserActive = browserTask != null && browserOwnership != BrowserOwnership.Stopped
                            IconButton(onClick = onOpenBrowser) {
                                Box {
                                    Icon(Icons.Default.Public, contentDescription = "Browser")
                                    if (browserActive) {
                                        Box(
                                            Modifier.size(8.dp).align(Alignment.TopEnd)
                                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                                        )
                                    }
                                }
                            }
                        }
                        // Đợt fix 11/11/2026 (H2): Request panel và New chat
                        // thành nút trên thanh trên cùng (thứ tự: panel – new
                        // chat – menu); Search chuyển vào trong menu.
                        IconButton(onClick = onOpenRequestPanel) { Icon(Icons.Default.Tune, contentDescription = "Request panel") }
                        IconButton(onClick = onNewChat) { Icon(Icons.Default.Add, contentDescription = "New chat") }
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More")
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(text = { Text("Search") }, onClick = { showMenu = false; searchOpen = true })
                                DropdownMenuItem(text = { Text("Recently played") }, onClick = { showMenu = false; showRecentlyPlayed = true })
                                DropdownMenuItem(text = { Text("Members") }, onClick = { showMenu = false; onOpenMembers() })
                                DropdownMenuItem(text = { Text("Context window") }, onClick = { showMenu = false; showMemory = true })
                                DropdownMenuItem(text = { Text("Preview request") }, onClick = { showMenu = false; onOpenInspector() })
                                DropdownMenuItem(text = { Text("Log") }, onClick = { showMenu = false; onOpenRequestLog() })
                                DropdownMenuItem(text = { Text("Settings") }, onClick = { showMenu = false; onOpenSettings() })
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        // Duy 03/12/2026 (Defect 1 fix) — the greeting sits at a FIXED
        // base position that never moves with the keyboard. The live
        // Scaffold bottom padding grows by the keyboard height when the
        // IME opens (the bottomBar carries imePadding), so using it made
        // the 0.55f spacer shrink by 0.55 x keyboard height (~145dp) and
        // dragged the greeting up onto the art. Subtract the current IME
        // height to recover the rest (keyboard-closed) bottom chrome;
        // at rest the IME height is 0, so the rest position is
        // pixel-identical to before. The top padding never changes with
        // the keyboard. The block then slides UP from there by
        // welcomeOffsetState (see above) when the keyboard opens.
        // The IME inset is read here, inside the Scaffold content scope
        // (not in the ChatScreen body), so only this content recomposes
        // when the keyboard moves — and its children are skipped unless
        // their inputs changed.
        val screenHeight = fullWindowHeightDp()
        val imeBottomPx = WindowInsets.ime.getBottom(density)
        val imeHeightDp = with(density) { imeBottomPx.toDp() }
        val restBottomPadding = (padding.calculateBottomPadding() - imeHeightDp).coerceAtLeast(0.dp)
        val greetingAreaHeight = screenHeight - padding.calculateTopPadding() - restBottomPadding
        // Capture the stable (keyboard-closed) geometry for the
        // predetermined D above. Only while the keyboard is closed, so
        // the captured values never carry the IME height.
        SideEffect {
            if (imeBottomPx == 0) {
                stableTopPadding = padding.calculateTopPadding()
                stableGreetingAreaHeight = greetingAreaHeight
            }
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Thanh mini-player (kế hoạch media player, Đợt 3): đầu vùng nội
            // dung chat, ngay dưới top bar; chỉ hiện khi đang có nhạc.
            MediaMiniPlayerHost(container)
            // Browser agent waiting for the user (login / approval /
            // page dialog): visible here in chat, not only as a dot
            // on the browser icon (audit A07).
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
                            TextButton(onClick = onOpenBrowser) { Text("Open browser") }
                        }
                    }
                }
            }
            // Banner playground — kiểm tra rồi mới báo (05/12/2026):
            // chưa chọn folder nào thì biết ngay từ playgroundUris (đọc
            // đồng bộ từ prefs) nên báo ngay; đã chọn mà accessible còn
            // null (refresh() chưa xong) thì KHÔNG báo gì — trước đây
            // null/false gộp chung nên banner "No playground folder is
            // chosen" chớp lên lúc khởi động rồi mới biến mất. Chỉ khi
            // kiểm tra xong mà mất quyền (false) mới báo mất quyền, kèm
            // nút mở Settings để gỡ rồi chọn lại (chọn lại đúng folder
            // cũ ở đây sẽ bị báo trùng tên).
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
            // "Recently played" (menu ⋮, dưới Search): bấm một bài để phát
            // lại; lỗi (file đã xóa, video không còn, bài VIP) thì báo bằng
            // snackbar, không phát bài khác thay thế.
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
            // Đợt fix 11/11/2026 (C2): chưa chọn data storage thì không có chỗ
            // lưu session — chat mới không có history.md/history.meta.json,
            // không sửa ngoài app hay đồng bộ hai chiều được. Chat vẫn chạy,
            // chỉ báo cho user biết hệ quả, không tự lấy playground làm thay.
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
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // Empty chat (spec §3, D16, D29): the Welcome top art is a
                // separate layer in the background now (see ChatBackground),
                // and the greeting sits BELOW it — never centred on top of
                // the art. The waves background lives behind the whole
                // Scaffold (see above), so it is the same in the empty and
                // the conversation states.
                // Round 2 (02/12/2026): only show the empty state once
                // messages have actually loaded — before that an existing
                // chat still looks empty and the Welcome art would flash.
                // The empty state fades out as ONE block (art + greeting)
                // when the first message is sent, in sync with the
                // background Crossfade (both 300ms) — it never vanishes
                // instantly while typing or while the keyboard is open.
                // (A separate composable: AnimatedVisibility must not be
                // called from inside the Box nested in the Column — the
                // call resolves to the ColumnScope overload and the
                // compiler rejects the implicit outer receiver.)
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
                    reverseLayout = true, // tin mới nhất ở dưới cùng, tự bám đáy khi AI đang viết
                    // Đáy 0dp (Duy 03/12/2026, như app Claude): ô nhập nuốt
                    // trực tiếp chữ, không có khoảng hở khi cuộn.
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 0.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // No "[Agent] is typing…" bubble (28/11/2026
                    // revision, Duy): the work stream line under the
                    // agent's own Avatar + Name already shows it working.
                    items(visible, key = { it.id }, contentType = { it.role }) { m ->
                        val cur = matches.getOrNull(currentIdx)
                        val hl = if (searchOpen && query.isNotBlank()) Highlight(query, if (cur?.messageId == m.id) cur.occurrence else -1) else null
                        if (m.role == "user") {
                            UserMessage(
                                m, generating, hl, actions,
                                canRegen = m.turnId !in turnsWithAnswer,
                                turnLabel = turnLabels[m.turnId]?.let { "T$it" },
                            )
                        } else {
                            val fix = if (m.status == "error") errorFix(m.error, provider, modelName) else null
                            val help = if (m.status == "error") apiErrorHelp(m.error, provider) else null
                            // Telegram style (18/11/2026): no header row
                            // above the message — the name lives inside
                            // the text bubble and the avatar at its left
                            // corner (see AssistantMessage), and only
                            // when there is a text bubble at all.
                            run {
                                val senderMember = m.sender?.let { subAgentMember(it) } ?: mainMember
                                // A sub's avatar on the chat opens the
                                // Main↔sub conversation for the whole
                                // session (17/11/2026) — the same screen
                                // whichever turn's avatar was tapped.
                                // Main's avatar opens Main's inbox instead
                                // (20/11/2026): Main's briefs to every sub
                                // and every sub's messages back, in time
                                // order. The Members screen's avatar still
                                // opens the agent's settings instead.
                                val avatarClick = m.sender?.let { sid ->
                                    { onOpenSubConversation(sid) }
                                } ?: { onOpenMainConversation() }
                                AssistantMessage(
                                m, generating, hl, actions,
                                workSegments = (segmentsByHost[m.id].orEmpty() +
                                    if (m.id in standaloneAnchors) listOfNotNull(segmentsByAnchor[m.id]) else emptyList()),
                                pillWaitingForName = (segmentsByHost[m.id].orEmpty() +
                                    if (m.id in standaloneAnchors) listOfNotNull(segmentsByAnchor[m.id]) else emptyList())
                                    .firstOrNull()?.sender?.let { waitingDeliveries[it] },
                                fileCards = fileCardsByMessageId[m.id].orEmpty(),
                                senderMember = senderMember,
                                onAvatarClick = avatarClick,
                                errorDismissed = m.id in dismissedErrorIds,
                                onDismissError = { vm.dismissError(m.id) },
                                showActions = m.id == lastAnswerId,
                                errorFix = fix,
                                onErrorFix = { f ->
                                    when (f) {
                                        ErrorFix.PROVIDER_SETTINGS -> onOpenProvider(provider?.id)
                                        ErrorFix.PICK_MODEL -> showModelPicker = true
                                    }
                                },
                                // Đợt bỏ provider 12/11/2026 (sửa theo ý Duy):
                                // giải thích nguyên nhân lỗi + Retry gửi lại
                                // đủ; dữ liệu đã mất thì thêm nút Retry đã
                                // BỚT, ghi rõ. Retry vẫn lỗi thì thêm nút mở cuộc mới.
                                errorExplanation = help?.explanation,
                                onRetryError = { vm.retryTurn(m.turnId) },
                                reducedRetryLabel = help?.reducedRetry?.label(),
                                onReducedRetry = help?.reducedRetry?.let { r -> { vm.retryTurn(m.turnId, r.repairMode()) } },
                                showNewChat = m.status == "error" && m.turnId in retriedTurns,
                                onNewChat = onNewChat,
                                liveText = if (m.status == "streaming") liveText.value[m.id] else null,
                                )
                            }
                        }
                    }
                }
                if (showScrollDown) {
                    SmallFloatingActionButton(
                        onClick = { scope.launch { listState.animateScrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                    ) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = "Scroll to latest")
                    }
                }
            }
        }
    }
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
    // Sửa message trong bottom sheet (06/12/2026, Duy) — mở một lần ở
    // cấp màn hình, không nằm trong từng dòng chat nữa.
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
    // Thêm ghost turn trong bottom sheet (08/12/2026, Duy) — như trên:
    // mở một lần ở cấp màn hình.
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
    if (vm.pendingHistoryEdit) {
        HistoryEditWarningDialog(
            onConfirm = { vm.confirmPendingHistoryEdit() },
            onDismiss = { vm.cancelPendingHistoryEdit() },
        )
    }
    vm.historyEditNotice?.let { notice ->
        HistoryEditNoticeDialog(notice) { vm.dismissHistoryEditNotice() }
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

// Share of the greeting-area height reserved above the empty-state
// content (art themes): the setup cards (no provider / no model) sit
// below the scene's bottom edge. The "Hi, Welcome" greeting itself is
// baked into the top art (Duy 03/12/2026) and needs no spacer.
private const val GreetingSpacerFraction = 0.55f

// Duy 03/12/2026 (Claude-style push-up block): the empty state —
// Welcome top art (in the background layer) + "Hi, Welcome" text —
// fades out as ONE block when the first message is sent, in sync with
// the background Crossfade (both 300ms). It never vanishes instantly
// while typing or while the keyboard is open.
// A separate composable on purpose: AnimatedVisibility called from
// inside the Box nested in the Column resolves to the ColumnScope
// overload, which the compiler rejects with an implicit receiver.
// Generic: the layout only asks whether the theme has top art
// (hasTopArt) — never which theme it is. A theme with top art shows
// the scene (with the greeting baked in) behind, and the setup cards
// below it (0.55f spacer); a theme without top art centres the real
// greeting text. A future theme (Ember) gets the art layout
// automatically once its top art exists.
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
                // D29 + full-screen Welcome (02/12/2026): the Welcome art
                // is a full-screen scene in the background now. This spacer
                // reserves ~55% of the STABLE greeting-area height (screen
                // height, see above), so the setup cards (no provider /
                // no model) sit below the scene's bottom edge (~49% of
                // the screen) on any screen height. The "Hi, Welcome"
                // greeting itself is baked into the top art (Duy
                // 03/12/2026) and slides up with it by welcomeOffsetState —
                // there is no separate greeting Text here any more.
                // Forest is the same: the greeting sits in the pale gap
                // between the fantasy forest and the hills.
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
            // No top art: centred greeting, as before — it slides up by
            // the same block offset (against the shared reference level)
            // so it ends at the same height a themed block would. The
            // centring box keeps the STABLE greeting-area height (Defect
            // 1 fix): the surrounding content shrinks with the keyboard,
            // so centring in it would drag the text up by half the
            // keyboard height.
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
