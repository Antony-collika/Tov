package com.example.byokchat.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.byokchat.ai.ImageStore
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.liveTaskForTab
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.BlankBrowserHealPolicy
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.BrowserScreenTransition
import com.example.byokchat.browser.DeviceOrientation
import com.example.byokchat.browser.FullscreenOrientation
import com.example.byokchat.browser.KeyboardLockPolicy
import com.example.byokchat.browser.PickedElement
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.setDownloadFolder
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.LongPressMenu
import com.example.byokchat.browser.LongPressTarget
import com.example.byokchat.browser.MotionRecording
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.TabMode
import com.example.byokchat.browser.SystemBackAction
import com.example.byokchat.container
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.io.ByteArrayOutputStream
import java.io.File
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.browserSettings
import com.example.byokchat.browser.captureViewedFavicon
import com.example.byokchat.browser.clearNotice
import com.example.byokchat.browser.consumeSelectedTextForAi
import com.example.byokchat.browser.exitFullscreen
import com.example.byokchat.browser.exitRotationImmersive
import com.example.byokchat.browser.isViewedWebViewVirtualHosted
import com.example.byokchat.browser.logBlankBrowserHeal
import com.example.byokchat.browser.onBrowserOrientationChanged
import com.example.byokchat.browser.onBrowserScreenLeft
import com.example.byokchat.browser.activeWebView
import com.example.byokchat.browser.clearFind
import com.example.byokchat.browser.evaluateForUi
import com.example.byokchat.browser.getText
import com.example.byokchat.browser.navigate
import com.example.byokchat.browser.readPage
import com.example.byokchat.browser.screenshotForUser
import com.example.byokchat.browser.stopLoading
import com.example.byokchat.browser.systemBack
import com.example.byokchat.browser.back
import com.example.byokchat.browser.forward
import com.example.byokchat.browser.reload

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(
    conversationId: String?,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner? = null,
) {
    val transitionToken = remember { Any() }
    val browserResumedState = remember { mutableStateOf(lifecycleOwner == null) }
    var browserResumed by browserResumedState
    val browserResumeSeqState = remember { mutableStateOf(0) }
    var browserResumeSeq by browserResumeSeqState
    DisposableEffect(lifecycleOwner) {
        val owner = lifecycleOwner
        if (owner == null) {
            onDispose { }
        } else {
            BrowserScreenTransition.claim(transitionToken)
            val lifecycle = owner.lifecycle
            var wasResumed = false
            fun report() {
                val resumedNow =
                    lifecycle.currentState ==
                        androidx.lifecycle.Lifecycle.State.RESUMED
                browserResumed = resumedNow
                if (resumedNow && !wasResumed) browserResumeSeq++
                wasResumed = resumedNow
                BrowserScreenTransition.mark(
                    when (lifecycle.currentState) {
                        androidx.lifecycle.Lifecycle.State.RESUMED ->
                            BrowserScreenTransition.Phase.SETTLED
                        androidx.lifecycle.Lifecycle.State.STARTED ->
                            BrowserScreenTransition.Phase.ENTERING
                        else -> BrowserScreenTransition.Phase.EXITING
                    },
                    transitionToken,
                )
            }
            val observer = androidx.lifecycle.LifecycleEventObserver { _, _ -> report() }
            lifecycle.addObserver(observer)
            report()
            onDispose {
                lifecycle.removeObserver(observer)
                BrowserScreenTransition.release(transitionToken)
            }
        }
    }
    val context = LocalContext.current
    val container = context.container
    val session = container.browserSession
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current

    val ownershipState = session.ownership.collectAsState()
    val ownership by ownershipState
    val tabsState = session.tabs.collectAsState()
    val tabs by tabsState
    val activeTabIdState = session.activeTabId.collectAsState()
    val activeTabId by activeTabIdState
    val taskBriefState = session.taskBrief.collectAsState()
    val taskBrief by taskBriefState
    val taskActiveState = session.taskActive.collectAsState()
    val taskActive by taskActiveState
    val agentTapState = session.agentTapIndicator.collectAsState()
    val agentTap by agentTapState
    val overlaysHiddenForScreenshotState =
        session.pageOverlaysHiddenForScreenshot.collectAsState()
    val overlaysHiddenForScreenshot by overlaysHiddenForScreenshotState
    val takeoverActiveState = session.takeoverActiveFlow.collectAsState()
    val takeoverActive by takeoverActiveState
    val takeoverRemainingState = session.takeoverSecondsRemaining.collectAsState()
    val takeoverRemaining by takeoverRemainingState
    val takeoverExpiredState = session.takeoverExpired.collectAsState()
    val takeoverExpired by takeoverExpiredState
    val passwordBoxesState = session.passwordBoxes.collectAsState()
    val passwordBoxes by passwordBoxesState
    val loginManualTypingState = session.loginManualTyping.collectAsState()
    val loginManualTyping by loginManualTypingState
    val pendingScriptState = session.pendingScriptApproval.collectAsState()
    val pendingScript by pendingScriptState
    val pendingSiteState = session.pendingSiteApproval.collectAsState()
    val pendingSite by pendingSiteState
    val pendingSensitiveState = session.pendingSensitiveApproval.collectAsState()
    val pendingSensitive by pendingSensitiveState
    val pendingUserScriptState = session.pendingUserScriptApproval.collectAsState()
    val pendingUserScript by pendingUserScriptState
    val noticeState = session.notice.collectAsState()
    val notice by noticeState
    val downloadPromptState = session.downloadPrompt.collectAsState()
    val downloadPrompt by downloadPromptState
    val popupBlockedCardState = session.popupBlockedCard.collectAsState()
    val popupBlockedCard by popupBlockedCardState
    val downloadsState = session.downloads.collectAsState()
    val downloads by downloadsState
    val downloadProgressState = session.downloadProgress.collectAsState()
    val downloadProgress by downloadProgressState
    val fullscreenViewState = session.fullscreenView.collectAsState()
    val fullscreenView by fullscreenViewState
    val fullscreenOrientationState =
        session.fullscreenOrientation.collectAsState()
    val fullscreenOrientation by fullscreenOrientationState
    val rotationImmersiveTabIdState =
        session.rotationImmersiveTabId.collectAsState()
    val rotationImmersiveTabId by rotationImmersiveTabIdState
    val rotationImmersive = rotationImmersiveTabId != null &&
        rotationImmersiveTabId == activeTabId
    val configuration = LocalConfiguration.current
    val deviceOrientation = when (configuration.orientation) {
        Configuration.ORIENTATION_LANDSCAPE -> DeviceOrientation.LANDSCAPE
        Configuration.ORIENTATION_PORTRAIT -> DeviceOrientation.PORTRAIT
        else -> DeviceOrientation.UNKNOWN
    }
    LaunchedEffect(deviceOrientation, browserResumed) {
        if (browserResumed) {
            session.onBrowserOrientationChanged(deviceOrientation)
        }
    }
    val hostActivity = remember(context) { context.findHostActivity() }
    LaunchedEffect(fullscreenView, fullscreenOrientation, rotationImmersive) {
        val activity = hostActivity ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(
            activity.window,
            activity.window.decorView,
        )
        if (fullscreenView != null || rotationImmersive) {
            if (session.savedRequestedOrientation == null) {
                session.savedRequestedOrientation =
                    activity.requestedOrientation
            }
            activity.requestedOrientation = when (fullscreenOrientation) {
                FullscreenOrientation.LANDSCAPE ->
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                FullscreenOrientation.PORTRAIT ->
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                FullscreenOrientation.UNSPECIFIED ->
                    session.savedRequestedOrientation
                        ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat
                    .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            session.savedRequestedOrientation?.let { saved ->
                activity.requestedOrientation = saved
                session.savedRequestedOrientation = null
            }
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(hostActivity) {
        onDispose {
            val activity = hostActivity
            if (activity?.isChangingConfigurations != true) {
                session.onBrowserScreenLeft()
                if (activity != null) {
                    session.savedRequestedOrientation?.let { saved ->
                        activity.requestedOrientation = saved
                        session.savedRequestedOrientation = null
                    }
                    WindowCompat.getInsetsController(
                        activity.window,
                        activity.window.decorView,
                    ).show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }
    val findResultState = session.findResult.collectAsState()
    val findResult by findResultState
    val selectedTextForAiState = session.selectedTextForAi.collectAsState()
    val selectedTextForAi by selectedTextForAiState
    val motionRecordingState = session.motionRecording.collectAsState()
    val motionRecording by motionRecordingState
    val pendingRecordingState = remember { mutableStateOf<MotionRecording?>(null) }
    var pendingRecording by pendingRecordingState
    val lastRecorderNoticeSeqState = remember { mutableStateOf(0L) }
    var lastRecorderNoticeSeq by lastRecorderNoticeSeqState
    LaunchedEffect(motionRecording?.noticeSeq) {
        val recording = motionRecording ?: return@LaunchedEffect
        if (recording.noticeSeq > lastRecorderNoticeSeq) {
            lastRecorderNoticeSeq = recording.noticeSeq
            recording.notice?.let { browserToast(context, it) }
        }
    }

    val activeTab = tabs.firstOrNull { it.isActive }
        ?: tabs.firstOrNull { it.id == activeTabId }
    val currentUrl = activeTab?.url ?: ""
    val currentTitle = activeTab?.title?.takeIf { it.isNotBlank() }
    val activeMode = activeTab?.mode ?: TabMode.USER
    val userDriving = ownership == BrowserOwnership.UserDriving
    val agentDriving = ownership == BrowserOwnership.AgentDriving
    val agentTabIdState = session.agentTabId.collectAsState()
    val agentTabId by agentTabIdState
    val liveBrowserTask by session.liveBrowserTask.collectAsState()
    val agentDrivingViewedTab = activeTab?.let { tab ->
        KeyboardLockPolicy.isLocked(ownership, tab.id, agentTabId)
    } ?: false
    val pasteUserDriving = !agentDrivingViewedTab
    val applyWebImePadding = remember(context) {
        WebViewKeyboardPolicy.shouldApplyImePadding(
            runCatching {
                androidx.webkit.WebViewCompat
                    .getCurrentWebViewPackage(context)?.versionName
            }.getOrNull(),
        )
    }
    val agentWaitingPasswordBox = passwordBoxes.values
        .firstOrNull { it.agentWaiting }
    val agentWaitingLabel = when {
        pendingSite != null ->
            "your approval to use ${pendingSite?.host}"
        pendingSensitive != null ->
            "your approval: ${pendingSensitive?.actionLabel}"
        pendingScript != null ->
            "your approval to run a script"
        pendingUserScript != null ->
            "your approval to save a script"
        agentWaitingPasswordBox != null && loginManualTyping ->
            "you to sign in manually"
        agentWaitingPasswordBox != null ->
            "you to handle sign-in on " +
                agentWaitingPasswordBox.host
        else -> null
    }

    val browserSettingsState = remember { mutableStateOf(session.browserSettings()) }
    var browserSettings by browserSettingsState
    val bookmarkTickState = remember { mutableStateOf(0) }
    var bookmarkTick by bookmarkTickState
    val adBlockTickState = remember { mutableStateOf(0) }
    var adBlockTick by adBlockTickState
    val isBookmarked = remember(currentUrl, bookmarkTick) {
        currentUrl.isNotBlank() && session.store?.isBookmarked(currentUrl) == true
    }
    val webViewState = remember { mutableStateOf<WebView?>(null) }
    var webView by webViewState
    val webViewHealTickState = remember { mutableStateOf(0) }
    var webViewHealTick by webViewHealTickState
    val webViewAttachSeqState = remember { mutableStateOf(0) }
    var webViewAttachSeq by webViewAttachSeqState
    val webViewReleasingState = remember { mutableStateOf(false) }
    var webViewReleasing by webViewReleasingState
    val webViewGenerationState = session.webViewGeneration.collectAsState()
    val webViewGeneration by webViewGenerationState
    LaunchedEffect(activeTabId, webViewGeneration) {
        webView = runCatching { session.activeWebView() }.getOrNull()
    }
    val viewedVirtualHostedState = remember { mutableStateOf(false) }
    var viewedVirtualHosted by viewedVirtualHostedState
    LaunchedEffect(activeTabId, agentDriving) {
        viewedVirtualHosted = session.isViewedWebViewVirtualHosted()
        while (agentDriving) {
            delay(200)
            viewedVirtualHosted = session.isViewedWebViewVirtualHosted()
        }
    }

    val editingAddressState = remember { mutableStateOf(false) }
    var editingAddress by editingAddressState
    val addressDraftState = remember { mutableStateOf(TextFieldValue("")) }
    var addressDraft by addressDraftState
    val addressFocus = remember { FocusRequester() }
    LaunchedEffect(editingAddress) {
        if (editingAddress) {
            runCatching { addressFocus.requestFocus() }
            keyboard?.show()
        }
    }
    LaunchedEffect(activeTabId) { editingAddress = false }

    val resolvedCidState = remember { mutableStateOf<String?>(conversationId) }
    var resolvedCid by resolvedCidState
    val generatingCidsState = container.engine.activeConversations.collectAsState()
    val generatingCids by generatingCidsState
    val mainGenerating = resolvedCid != null && resolvedCid in generatingCids
    val activeSubsState = container.subRunner.activeSubs.collectAsState()
    val activeSubs by activeSubsState
    val subWorking = resolvedCid != null &&
        activeSubs.keys.any { it.conversationId == resolvedCid }
    val agentRunActive = generatingCids.isNotEmpty() || activeSubs.isNotEmpty()
    val agentStatusMode = AgentStatus.mode(
        agentRunActive = agentRunActive,
        taskActive = taskActive,
        ownership = ownership,
        takeoverActive = takeoverActive,
    )
    val activeToolsState = container.agentActivity.activeTools.collectAsState()
    val activeTools by activeToolsState
    val idlePhraseState = container.agentActivity.idlePhrase.collectAsState()
    val idlePhrase by idlePhraseState
    val activeTool = com.example.byokchat.chat.AgentActivityStatus.latest(activeTools)
        ?.takeIf {
            agentStatusMode == AgentStatusMode.WORKING ||
                agentStatusMode == AgentStatusMode.WORKING_WEB
        }
    val statusWordTickState = remember {
        mutableStateOf(AgentStatus.tickAt(System.currentTimeMillis()))
    }
    var statusWordTick by statusWordTickState
    val previousStatusModeState = remember { mutableStateOf(agentStatusMode) }
    var previousStatusMode by previousStatusModeState
    LaunchedEffect(agentStatusMode) {
        if (agentStatusMode == AgentStatusMode.SLEEPING &&
            previousStatusMode != AgentStatusMode.SLEEPING
        ) {
            container.agentActivity.refreshIdlePhrase()
        }
        previousStatusMode = agentStatusMode
        while (agentStatusMode == AgentStatusMode.WORKING ||
            agentStatusMode == AgentStatusMode.WORKING_WEB
        ) {
            statusWordTick = AgentStatus.tickAt(System.currentTimeMillis())
            delay(AgentStatus.ROTATION_MS)
        }
    }
    val lastSentAtState = remember { mutableStateOf(0L) }
    var lastSentAt by lastSentAtState
    val narrationPopsState = container.browserNarration.visible.collectAsState()
    val narrationPops by narrationPopsState
    val narrationPop = resolvedCid?.let { narrationPops[it] }
    val narrationText = narrationPop?.text
    val narrationKey = narrationPop?.key
    val showNarration = narrationPop != null &&
        !container.browserNarration.isExpired(narrationPop) &&
        (taskActive || agentDriving || mainGenerating || subWorking ||
            (lastSentAt > 0L && narrationPop.at >= lastSentAt))
    LaunchedEffect(resolvedCid, narrationKey, narrationPop?.at) {
        val pop = narrationPop ?: return@LaunchedEffect
        val cid = resolvedCid ?: return@LaunchedEffect
        val remaining = BrowserNarrationGate.AUTO_DISMISS_MS -
            (System.currentTimeMillis() - pop.at)
        if (remaining > 0) delay(remaining)
        container.browserNarration.dismiss(cid, pop.key, pop.at)
    }
    LaunchedEffect(notice?.at) {
        val current = notice ?: return@LaunchedEffect
        val remaining = (if (current.actionLabel != null) 10_000L else 5_000L) - (System.currentTimeMillis() - current.at)
        if (remaining > 0) delay(remaining)
        if (session.notice.value?.at == current.at) session.clearNotice()
    }

    val messageTextState = rememberSaveable { mutableStateOf("") }
    var messageText by messageTextState
    val showMenuSheetState = remember { mutableStateOf(false) }
    var showMenuSheet by showMenuSheetState
    val showBriefSheetState = remember { mutableStateOf(false) }
    var showBriefSheet by showBriefSheetState
    val showModeMenuState = remember { mutableStateOf(false) }
    var showModeMenu by showModeMenuState
    val showAddressMenuState = remember { mutableStateOf(false) }
    var showAddressMenu by showAddressMenuState
    val addressMenuClipboardState = remember { mutableStateOf<String?>(null) }
    var addressMenuClipboard by addressMenuClipboardState
    val focusedFieldState = remember { mutableStateOf(false) }
    var focusedField by focusedFieldState
    val showTabsSheetState = remember { mutableStateOf(false) }
    var showTabsSheet by showTabsSheetState
    val showStopConfirmState = remember { mutableStateOf(false) }
    var showStopConfirm by showStopConfirmState
    val showHandbackState = remember { mutableStateOf(false) }
    var showHandback by showHandbackState
    val handbackNoteState = rememberSaveable { mutableStateOf("") }
    var handbackNote by handbackNoteState
    val handbackStateState = remember { mutableStateOf<HandbackState?>(null) }
    var handbackState by handbackStateState
    val selectingState = remember { mutableStateOf(false) }
    var selecting by selectingState
    val selectedState = remember { mutableStateOf<List<PickedElement>>(emptyList()) }
    var selected by selectedState
    val capturingState = remember { mutableStateOf(false) }
    var capturing by capturingState
    val dragStartState = remember { mutableStateOf<Offset?>(null) }
    var dragStart by dragStartState
    val dragEndState = remember { mutableStateOf<Offset?>(null) }
    var dragEnd by dragEndState
    val webAreaSizeState = remember { mutableStateOf(IntSize.Zero) }
    var webAreaSize by webAreaSizeState
    val paintHealIncidentState = remember { mutableStateOf("") }
    var paintHealIncident by paintHealIncidentState
    val paintHealReattachedState = remember { mutableStateOf(false) }
    var paintHealReattached by paintHealReattachedState
    LaunchedEffect(
        webView, activeTabId, browserResumeSeq,
        webViewAttachSeq,
    ) {
        val wv = webView ?: return@LaunchedEffect
        if (!browserResumed) return@LaunchedEffect
        delay(BlankBrowserHealPolicy.SIZE_SETTLE_MS)
        val incident = BlankBrowserHealPolicy.incidentKey(
            activeTabId,
            browserResumeSeq,
            webViewAttachSeq,
        )
        if (incident != paintHealIncident) {
            paintHealIncident = incident
            paintHealReattached = false
        }
        suspend fun confirmPaint(): Boolean {
            if (!BlankBrowserHealPolicy.shouldCheck(
                    browserResumed = browserResumed,
                    attached = wv.isAttachedToWindow,
                    shown = wv.isShown &&
                        wv.windowVisibility == View.VISIBLE,
                    widthPx = wv.width,
                    heightPx = wv.height,
                    virtualHosted = session.isViewedWebViewVirtualHosted(),
                )
            ) return true
            if (wv.alpha != 1f) wv.alpha = 1f
            if (wv.visibility != View.VISIBLE) {
                wv.visibility = View.VISIBLE
            }
            wv.onResume()
            wv.requestLayout()
            wv.invalidate()
            return withTimeoutOrNull(
                BlankBrowserHealPolicy.CONFIRM_TIMEOUT_MS,
            ) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    wv.postVisualStateCallback(
                        System.nanoTime(),
                        object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) {
                                if (cont.isActive) cont.resume(true)
                            }
                        },
                    )
                }
            } ?: false
        }
        var repaintTried = false
        while (true) {
            val confirmed = confirmPaint()
            when (BlankBrowserHealPolicy.nextStep(
                confirmed = confirmed,
                repaintTried = repaintTried,
                reattachTried = paintHealReattached,
            )) {
                BlankBrowserHealPolicy.Step.CONFIRMED -> return@LaunchedEffect
                BlankBrowserHealPolicy.Step.REPAINT -> {
                    repaintTried = true
                    session.logBlankBrowserHeal("repaint", incident)
                }
                BlankBrowserHealPolicy.Step.REATTACH -> {
                    paintHealReattached = true
                    session.logBlankBrowserHeal("reattach", incident)
                    webViewHealTick++
                    return@LaunchedEffect
                }
                BlankBrowserHealPolicy.Step.GIVE_UP -> {
                    session.logBlankBrowserHeal("unresolved", incident)
                    return@LaunchedEffect
                }
            }
        }
    }
    val pullDyPxState = remember { mutableFloatStateOf(0f) }
    var pullDyPx by pullDyPxState
    val briefTargetState = remember { mutableStateOf<BriefTarget?>(null) }
    var briefTarget by briefTargetState
    val briefInputState = rememberSaveable { mutableStateOf("") }
    var briefInput by briefInputState
    val clipboardTextState = remember { mutableStateOf<String?>(null) }
    var clipboardText by clipboardTextState
    val showHistorySheetState = remember { mutableStateOf(false) }
    var showHistorySheet by showHistorySheetState
    val showBookmarksSheetState = remember { mutableStateOf(false) }
    var showBookmarksSheet by showBookmarksSheetState
    val showDownloadsSheetState = remember { mutableStateOf(false) }
    var showDownloadsSheet by showDownloadsSheetState
    val showBrowserSettingsState = remember { mutableStateOf(false) }
    var showBrowserSettings by showBrowserSettingsState
    val settingsPageState = remember {
        mutableStateOf(BrowserSettingsPage.ROOT)
    }
    var settingsPage by settingsPageState
    val passwordsNavState = remember {
        mutableStateOf<PasswordsNav>(PasswordsNav.List)
    }
    var passwordsNav by passwordsNavState
    val showUserScriptsSheetState = remember { mutableStateOf(false) }
    var showUserScriptsSheet by showUserScriptsSheetState
    val showClearDataDialogState = remember { mutableStateOf(false) }
    var showClearDataDialog by showClearDataDialogState
    val showFindBarState = remember { mutableStateOf(false) }
    var showFindBar by showFindBarState
    val findQueryState = rememberSaveable { mutableStateOf("") }
    var findQuery by findQueryState
    val libraryTickState = remember { mutableStateOf(0) }
    var libraryTick by libraryTickState
    LaunchedEffect(currentUrl, activeTab?.loading, showTabsSheet) {
        if (currentUrl.startsWith("http") &&
            activeTab?.loading != true
        ) {
            delay(800)
            session.captureViewedFavicon()
        }
    }
    val longPressLinkState = remember { mutableStateOf<LongPressTarget?>(null) }
    var longPressLink by longPressLinkState
    val shortcutTickState = remember { mutableStateOf(0) }
    var shortcutTick by shortcutTickState
    val shortcutDraftState = remember { mutableStateOf<ShortcutDraft?>(null) }
    var shortcutDraft by shortcutDraftState
    val shortcutMenuForState = remember { mutableStateOf<ShortcutEntry?>(null) }
    var shortcutMenuFor by shortcutMenuForState

    val shortcuts = remember(shortcutTick, libraryTick) {
        session.store?.shortcuts().orEmpty()
    }

    val lastDriveHintAtState = remember { mutableStateOf(0L) }
    var lastDriveHintAt by lastDriveHintAtState
    fun showDriveHint() {
        val now = System.currentTimeMillis()
        if (now - lastDriveHintAt > 2500) {
            lastDriveHintAt = now
            browserToast(context, "Agent is driving. Tap Take over to drive.")
        }
    }

    fun goTo(raw: String) {
        if (agentDrivingViewedTab) {
            showDriveHint()
            return
        }
        val url = AddressInput.resolve(raw, browserSettings.searchEngine) ?: return
        keyboard?.hide()
        editingAddress = false
        scope.launch {
            val result = session.navigate(url, agentDriven = false)
            if (!result.ok) browserToast(context, result.error ?: "Could not open that page.")
        }
    }

    fun startEditingAddress() {
        if (agentDrivingViewedTab) {
            showDriveHint()
            return
        }
        val draft = BrowserUiText.addressDraftFor(currentUrl)
        addressDraft = TextFieldValue(draft, selection = TextRange(0, draft.length))
        editingAddress = true
    }

    fun goBack() {
        if (agentDrivingViewedTab) {
            showDriveHint()
            return
        }
        if (activeTab?.canGoBack != true) return
        scope.launch { session.back(agentDriven = false) }
    }

    fun goForward() {
        if (agentDrivingViewedTab) {
            showDriveHint()
            return
        }
        scope.launch { session.forward(agentDriven = false) }
    }

    fun reloadOrStop() {
        if (activeTab?.loading == true) {
            scope.launch { session.stopLoading(agentDriven = false) }
        } else {
            scope.launch {
                val result = session.reload(agentDriven = false)
                if (!result.ok && currentUrl.isBlank()) {
                    session.readPage()
                }
            }
        }
    }

    val promptFolderState = remember { mutableStateOf<com.example.byokchat.browser.DownloadFolder?>(null) }
    var promptFolder by promptFolderState
    val folderPickOwnerState = remember { mutableStateOf(DownloadOwner.USER) }
    var folderPickOwner by folderPickOwnerState
    val downloadFolderTickState = remember { mutableStateOf(0) }
    var downloadFolderTick by downloadFolderTickState
    val downloadFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) {
            browserToast(context, "Download folder unchanged.")
        } else {
            when (val pick = com.example.byokchat.browser.DownloadFolders
                .acceptTreeUri(context, uri)) {
                is com.example.byokchat.browser.DownloadFolderPick.Rejected ->
                    browserToast(context, pick.message)
                is com.example.byokchat.browser.DownloadFolderPick.Accepted -> {
                    val folder = pick.folder
                    if (session.downloadPrompt.value != null) {
                        promptFolder = folder
                    } else {
                        session.setDownloadFolder(folder, folderPickOwner)
                        browserToast(
                            context,
                            if (folderPickOwner == DownloadOwner.AGENT) {
                                "Agent downloads will save to ${folder.relativePath}."
                            } else {
                                "Your downloads will save to ${folder.relativePath}."
                            },
                        )
                    }
                    downloadFolderTick++
                    libraryTick++
                }
            }
        }
    }
    fun chooseDownloadFolder(owner: DownloadOwner = DownloadOwner.USER) {
        folderPickOwner = owner
        runCatching { downloadFolderLauncher.launch(null) }
            .onFailure {
                browserToast(context, "Could not open the folder picker.")
            }
    }

    LaunchedEffect(webView, agentDrivingViewedTab, selecting, capturing) {
        val wv = webView ?: return@LaunchedEffect
        wv.setOnLongClickListener {
            if (agentDrivingViewedTab || selecting || capturing) {
                return@setOnLongClickListener false
            }
            val hit = runCatching { wv.hitTestResult }.getOrNull()
            val type = hit?.type
            if (!LongPressMenu.isHandledHitType(type)) {
                return@setOnLongClickListener false
            }
            val extra = hit?.extra
            val handler = Handler(Looper.getMainLooper()) { msg: Message ->
                longPressLink = LongPressMenu.targetFrom(
                    type, extra,
                    msg.data?.getString("url"),
                    msg.data?.getString("title"),
                    msg.data?.getString("src"),
                )
                true
            }
            runCatching { wv.requestFocusNodeHref(handler.obtainMessage()) }
                .onFailure {
                    longPressLink = LongPressMenu.targetFrom(type, extra, null, null, null)
                }
            true
        }
    }

    BackHandler {
        when {
            showBrowserSettings &&
                settingsPage == BrowserSettingsPage.PASSWORDS &&
                passwordsNav != PasswordsNav.List ->
                passwordsNav = passwordsBackTarget(passwordsNav)
            showBrowserSettings && settingsPage != BrowserSettingsPage.ROOT ->
                settingsPage = BrowserSettingsHierarchy.parentOf(settingsPage)
            showBrowserSettings -> showBrowserSettings = false
            editingAddress -> {
                editingAddress = false
                keyboard?.hide()
            }
            fullscreenView != null || rotationImmersive ->
                session.exitFullscreen()
            showFindBar -> {
                showFindBar = false
                scope.launch { session.clearFind() }
            }
            else -> scope.launch {
                when (session.systemBack()) {
                    SystemBackAction.GO_TO_CHAT -> onBack()
                    SystemBackAction.BLOCKED_AGENT_DRIVING ->
                        showDriveHint()
                    else -> Unit
                }
            }
        }
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val sourceTabId = activeTabId
        scope.launch {
            val order = routeDirectBrowserOrder(
                container = container,
                tabId = sourceTabId,
                kind = com.example.byokchat.browser.DirectOrderKind.BRIEF,
                userText = trimmed,
                pageUrl = currentUrl,
            )
            if (order != null) {
                resolvedCid = order.conversationId
                lastSentAt = System.currentTimeMillis()
                browserToast(context, "Sent to ${order.agentName}.")
                return@launch
            }
            val withIdentity = trimmed + "\n\n" +
                BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode)
            val cid = sendToMain(container, resolvedCid, withIdentity)
            if (cid != null) {
                resolvedCid = cid
                lastSentAt = System.currentTimeMillis()
            }
        }
    }

    fun clearSelection() {
        scope.launch { session.evaluateForUi(SELECT_CLEAR_JS) }
        selected = emptyList()
    }

    fun finishCapture() {
        val start = dragStart
        val end = dragEnd
        dragStart = null
        dragEnd = null
        if (start == null || end == null) return
        val size = webAreaSize
        if (size.width <= 0 || size.height <= 0) {
            capturing = false
            return
        }
        scope.launch {
            delay(80)
            val bytes = runCatching { session.screenshotForUser() }.getOrElse { e ->
                browserToast(context, e.message ?: "Could not take a picture of the page.")
                capturing = false
                return@launch
            }
            val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (full == null) {
                browserToast(context, "Could not take a picture of the page.")
                capturing = false
                return@launch
            }
            val crop = BrowserUiText.cropRectForBitmap(
                viewWidth = size.width.toFloat(),
                viewHeight = size.height.toFloat(),
                bitmapWidth = full.width,
                bitmapHeight = full.height,
                left = minOf(start.x, end.x),
                top = minOf(start.y, end.y),
                right = maxOf(start.x, end.x),
                bottom = maxOf(start.y, end.y),
            )
            if (crop == null) {
                full.recycle()
                return@launch
            }
            val cropped = runCatching {
                Bitmap.createBitmap(full, crop.left, crop.top, crop.width, crop.height)
            }.getOrNull()
            full.recycle()
            if (cropped == null) {
                browserToast(context, "Could not take a picture of the page.")
                capturing = false
                return@launch
            }
            val out = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            cropped.recycle()
            val file = File(context.cacheDir, "browser-shot-part-${System.currentTimeMillis()}.png")
            runCatching { file.writeBytes(out.toByteArray()) }
            val path = runCatching { ImageStore.import(context, Uri.fromFile(file)) }.getOrNull()
            capturing = false
            briefTarget = BriefTarget(
                preview = "Screenshot of ${currentTitle ?: currentUrl}",
                imagePath = path,
                url = currentUrl,
                tabIdentity = BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode),
                tabId = activeTabId,
                kind = com.example.byokchat.browser.DirectOrderKind.SCREENSHOT,
            )
            briefInput = ""
        }
    }

    LaunchedEffect(selecting) {
        while (selecting) {
            delay(600)
            val got = runCatching { parseSelected(session.evaluateForUi(SELECT_READ_JS)) }.getOrDefault(emptyList())
            if (got != selected) selected = got
        }
    }

    LaunchedEffect(selectedTextForAi) {
        val text = selectedTextForAi ?: return@LaunchedEffect
        session.consumeSelectedTextForAi()
        briefTarget = BriefTarget(
            preview = text, imagePath = null, url = currentUrl,
            tabIdentity = BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode),
            tabId = activeTabId,
        )
        briefInput = ""
    }

    LaunchedEffect(pasteUserDriving) {
        while (pasteUserDriving) {
            clipboardText = runCatching { clipboard.getText()?.text }.getOrNull()?.takeIf { it.isNotBlank() }
            delay(2000)
        }
        if (!pasteUserDriving) clipboardText = null
    }

    LaunchedEffect(pasteUserDriving, clipboardText, activeTabId) {
        if (!pasteUserDriving || clipboardText == null) {
            focusedField = false
            return@LaunchedEffect
        }
        while (true) {
            focusedField = parseFocusedField(
                runCatching { session.evaluateForUi(FOCUS_READ_JS) }
                    .getOrDefault("null"),
            )
            delay(400)
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            if (!rotationImmersive) BrowserTopBar(
                onOpenChat = onOpenChat,
                context = context,
                container = container,
                session = session,
                scope = scope,
                clipboard = clipboard,
                ownershipState = ownershipState,
                tabsState = tabsState,
                taskActiveState = taskActiveState,
                takeoverActiveState = takeoverActiveState,
                takeoverRemainingState = takeoverRemainingState,
                takeoverExpiredState = takeoverExpiredState,
                activeTab = activeTab,
                currentUrl = currentUrl,
                currentTitle = currentTitle,
                activeMode = activeMode,
                agentWaitingLabel = agentWaitingLabel,
                browserSettingsState = browserSettingsState,
                editingAddressState = editingAddressState,
                addressDraftState = addressDraftState,
                addressFocus = addressFocus,
                resolvedCidState = resolvedCidState,
                agentStatusMode = agentStatusMode,
                idlePhraseState = idlePhraseState,
                activeTool = activeTool,
                statusWordTickState = statusWordTickState,
                narrationPop = narrationPop,
                narrationText = narrationText,
                showNarration = showNarration,
                showModeMenuState = showModeMenuState,
                showAddressMenuState = showAddressMenuState,
                addressMenuClipboardState = addressMenuClipboardState,
                showTabsSheetState = showTabsSheetState,
                showStopConfirmState = showStopConfirmState,
                showHandbackState = showHandbackState,
                showBrowserSettingsState = showBrowserSettingsState,
                settingsPageState = settingsPageState,
                showClearDataDialogState = showClearDataDialogState,
                goTo = ::goTo,
                startEditingAddress = ::startEditingAddress,
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding),
        ) {
            val pullEnabled = !agentDrivingViewedTab &&
                !selecting && !capturing && !editingAddress &&
                fullscreenView == null && !rotationImmersive &&
                !showTabsSheet &&
                !showHistorySheet && shortcutDraft == null &&
                (currentUrl.startsWith("http://") ||
                    currentUrl.startsWith("https://"))
            val pullThresholdPx = with(LocalDensity.current) {
                PullToReloadPolicy.THRESHOLD_DP.dp.toPx()
            }
            BrowserWebArea(
                context = context,
                session = session,
                scope = scope,
                keyboard = keyboard,
                clipboard = clipboard,
                activeTabIdState = activeTabIdState,
                agentTapState = agentTapState,
                overlaysHiddenForScreenshotState = overlaysHiddenForScreenshotState,
                activeTab = activeTab,
                currentUrl = currentUrl,
                currentTitle = currentTitle,
                activeMode = activeMode,
                agentDrivingViewedTab = agentDrivingViewedTab,
                pasteUserDriving = pasteUserDriving,
                applyWebImePadding = applyWebImePadding,
                agentWaitingPasswordBox = agentWaitingPasswordBox,
                webViewState = webViewState,
                webViewHealTickState = webViewHealTickState,
                webViewAttachSeqState = webViewAttachSeqState,
                webViewReleasingState = webViewReleasingState,
                viewedVirtualHostedState = viewedVirtualHostedState,
                selectingState = selectingState,
                capturingState = capturingState,
                dragStartState = dragStartState,
                dragEndState = dragEndState,
                webAreaSizeState = webAreaSizeState,
                pullDyPxState = pullDyPxState,
                shortcutTickState = shortcutTickState,
                shortcutDraftState = shortcutDraftState,
                shortcutMenuForState = shortcutMenuForState,
                shortcuts = shortcuts,
                showDriveHint = ::showDriveHint,
                goTo = ::goTo,
                reloadOrStop = ::reloadOrStop,
                clearSelection = ::clearSelection,
                finishCapture = ::finishCapture,
                pullEnabled = pullEnabled,
                pullThresholdPx = pullThresholdPx,
                tabsState = tabsState,
                passwordBoxesState = passwordBoxesState,
                loginManualTypingState = loginManualTypingState,
                noticeState = noticeState,
                popupBlockedCardState = popupBlockedCardState,
                downloadsState = downloadsState,
                findResultState = findResultState,
                motionRecordingState = motionRecordingState,
                pendingRecordingState = pendingRecordingState,
                browserSettingsState = browserSettingsState,
                editingAddressState = editingAddressState,
                addressDraftState = addressDraftState,
                focusedFieldState = focusedFieldState,
                handbackStateState = handbackStateState,
                selectedState = selectedState,
                briefTargetState = briefTargetState,
                briefInputState = briefInputState,
                clipboardTextState = clipboardTextState,
                showDownloadsSheetState = showDownloadsSheetState,
                showBrowserSettingsState = showBrowserSettingsState,
                showFindBarState = showFindBarState,
                findQueryState = findQueryState,
                libraryTickState = libraryTickState,
            )
            if (!rotationImmersive) BrowserBottomBar(
                onOpenChat = onOpenChat,
                activeTab = activeTab,
                agentDriving = agentDriving,
                showMenuSheetState = showMenuSheetState,
                showBriefSheetState = showBriefSheetState,
                showHistorySheetState = showHistorySheetState,
                goBack = ::goBack,
                goForward = ::goForward,
            )
        }
    }
    BrowserMenuOverlay(
        context = context,
        session = session,
        scope = scope,
        clipboard = clipboard,
        taskBriefState = taskBriefState,
        motionRecordingState = motionRecordingState,
        pendingRecordingState = pendingRecordingState,
        activeTab = activeTab,
        currentUrl = currentUrl,
        currentTitle = currentTitle,
        activeMode = activeMode,
        browserSettingsState = browserSettingsState,
        bookmarkTickState = bookmarkTickState,
        adBlockTickState = adBlockTickState,
        isBookmarked = isBookmarked,
        showMenuSheetState = showMenuSheetState,
        selectingState = selectingState,
        capturingState = capturingState,
        dragStartState = dragStartState,
        dragEndState = dragEndState,
        briefTargetState = briefTargetState,
        briefInputState = briefInputState,
        showHistorySheetState = showHistorySheetState,
        showBookmarksSheetState = showBookmarksSheetState,
        showDownloadsSheetState = showDownloadsSheetState,
        showBrowserSettingsState = showBrowserSettingsState,
        settingsPageState = settingsPageState,
        showClearDataDialogState = showClearDataDialogState,
        showFindBarState = showFindBarState,
        libraryTickState = libraryTickState,
        shortcutDraftState = shortcutDraftState,
        shortcuts = shortcuts,
        reloadOrStop = ::reloadOrStop,
    )
    BrowserBriefSheet(
        keyboard = keyboard,
        messageTextState = messageTextState,
        showBriefSheetState = showBriefSheetState,
        sendMessage = ::sendMessage,
        recipientName = liveBrowserTask?.let {
            session.liveTaskForTab(activeTabId)
        }?.agentName,
    )
    BrowserTabsSheet(
        session = session,
        scope = scope,
        tabsState = tabsState,
        showTabsSheetState = showTabsSheetState,
        libraryTickState = libraryTickState,
    )
    BrowserBriefTargetSheet(
        container = container,
        scope = scope,
        resolvedCidState = resolvedCidState,
        lastSentAtState = lastSentAtState,
        selectingState = selectingState,
        briefTargetState = briefTargetState,
        briefInputState = briefInputState,
        clearSelection = ::clearSelection,
    )
    BrowserStopConfirmDialog(
        container = container,
        session = session,
        resolvedCidState = resolvedCidState,
        generatingCidsState = generatingCidsState,
        activeSubsState = activeSubsState,
        agentStatusMode = agentStatusMode,
        showStopConfirmState = showStopConfirmState,
    )
    BrowserHandbackDialog(
        container = container,
        session = session,
        scope = scope,
        currentUrl = currentUrl,
        resolvedCidState = resolvedCidState,
        lastSentAtState = lastSentAtState,
        showHandbackState = showHandbackState,
        handbackNoteState = handbackNoteState,
        handbackStateState = handbackStateState,
    )
    BrowserLiveTabTakeawayDialog(
        session = session,
        onKeepTask = { showTabsSheet = false },
    )
    BrowserHistorySheet(
        session = session,
        showHistorySheetState = showHistorySheetState,
        libraryTickState = libraryTickState,
        goTo = ::goTo,
    )
    BrowserBookmarksSheet(
        session = session,
        bookmarkTickState = bookmarkTickState,
        showBookmarksSheetState = showBookmarksSheetState,
        libraryTickState = libraryTickState,
        goTo = ::goTo,
    )
    BrowserDownloadPromptSheet(
        context = context,
        session = session,
        downloadPromptState = downloadPromptState,
        promptFolderState = promptFolderState,
        chooseDownloadFolder = ::chooseDownloadFolder,
    )
    BrowserDownloadsOverlay(
        context = context,
        session = session,
        downloadsState = downloadsState,
        downloadProgressState = downloadProgressState,
        showDownloadsSheetState = showDownloadsSheetState,
        libraryTickState = libraryTickState,
        downloadFolderTickState = downloadFolderTickState,
        chooseDownloadFolder = ::chooseDownloadFolder,
    )
    BrowserUserScriptsOverlay(
        session = session,
        showUserScriptsSheetState = showUserScriptsSheetState,
    )
    BrowserPendingRecordingSheet(
        context = context,
        session = session,
        pendingRecordingState = pendingRecordingState,
        libraryTickState = libraryTickState,
    )
    BrowserClearDataDialog(
        context = context,
        session = session,
        bookmarkTickState = bookmarkTickState,
        showClearDataDialogState = showClearDataDialogState,
        libraryTickState = libraryTickState,
    )
    BrowserShortcutEditorOverlay(
        context = context,
        session = session,
        libraryTickState = libraryTickState,
        shortcutTickState = shortcutTickState,
        shortcutDraftState = shortcutDraftState,
    )
    BrowserShortcutMenuOverlay(
        context = context,
        session = session,
        shortcutTickState = shortcutTickState,
        shortcutDraftState = shortcutDraftState,
        shortcutMenuForState = shortcutMenuForState,
        shortcuts = shortcuts,
    )
    BrowserLongPressSheet(
        context = context,
        session = session,
        scope = scope,
        clipboard = clipboard,
        activeTab = activeTab,
        activeMode = activeMode,
        bookmarkTickState = bookmarkTickState,
        longPressLinkState = longPressLinkState,
        goTo = ::goTo,
    )
    BrowserFullscreenOverlay(
        session = session,
        overlaysHiddenForScreenshotState = overlaysHiddenForScreenshotState,
        fullscreenViewState = fullscreenViewState,
    )
    if (rotationImmersive && fullscreenView == null &&
        !overlaysHiddenForScreenshot
    ) {
        IconButton(
            onClick = { session.exitRotationImmersive() },
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = "Exit fullscreen",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    }
    BrowserSettingsOverlay(
        context = context,
        container = container,
        session = session,
        scope = scope,
        clipboard = clipboard,
        browserSettingsState = browserSettingsState,
        showBrowserSettingsState = showBrowserSettingsState,
        settingsPageState = settingsPageState,
        passwordsNavState = passwordsNavState,
        showUserScriptsSheetState = showUserScriptsSheetState,
        libraryTickState = libraryTickState,
        downloadFolderTickState = downloadFolderTickState,
        chooseDownloadFolder = ::chooseDownloadFolder,
    )
}

private fun Context.findHostActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper && current !is Activity) {
        current = current.baseContext
    }
    return current as? Activity
}
