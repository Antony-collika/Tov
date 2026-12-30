package com.example.byokchat.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.byokchat.browser.BlankBrowserHealPolicy
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.TabMode
import com.example.byokchat.browser.TouchLockPolicy
import com.example.byokchat.browser.restoreWebViewFullFrame
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import androidx.compose.ui.text.input.TextFieldValue
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.MotionRecording
import com.example.byokchat.browser.PickedElement
import com.example.byokchat.browser.isViewedWebViewVirtualHosted
import com.example.byokchat.browser.logBlankBrowserHeal
import com.example.byokchat.browser.noteForwardedTouchOnViewedTab
import com.example.byokchat.browser.onRealUserTapOnViewedTab
import com.example.byokchat.browser.parkWebViewForPlayback
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserWebArea(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    activeTabIdState: State<String?>,
    agentTapState: State<com.example.byokchat.browser.AgentTapIndicator?>,
    overlaysHiddenForScreenshotState: State<Boolean>,
    activeTab: com.example.byokchat.browser.TabInfo?,
    currentUrl: String,
    currentTitle: String?,
    activeMode: TabMode,
    agentDrivingViewedTab: Boolean,
    pasteUserDriving: Boolean,
    applyWebImePadding: Boolean,
    agentWaitingPasswordBox: com.example.byokchat.browser.PasswordBox?,
    webViewState: MutableState<WebView?>,
    webViewHealTickState: MutableState<Int>,
    webViewAttachSeqState: MutableState<Int>,
    webViewReleasingState: MutableState<Boolean>,
    viewedVirtualHostedState: MutableState<Boolean>,
    selectingState: MutableState<Boolean>,
    capturingState: MutableState<Boolean>,
    dragStartState: MutableState<Offset?>,
    dragEndState: MutableState<Offset?>,
    webAreaSizeState: MutableState<IntSize>,
    pullDyPxState: MutableFloatState,
    shortcutTickState: MutableState<Int>,
    shortcutDraftState: MutableState<ShortcutDraft?>,
    shortcutMenuForState: MutableState<ShortcutEntry?>,
    shortcuts: List<ShortcutEntry>,
    showDriveHint: () -> Unit,
    goTo: (String) -> Unit,
    reloadOrStop: () -> Unit,
    clearSelection: () -> Unit,
    finishCapture: () -> Unit,
    pullEnabled: Boolean,
    pullThresholdPx: Float,
    tabsState: State<List<com.example.byokchat.browser.TabInfo>>,
    passwordBoxesState: State<Map<String, com.example.byokchat.browser.PasswordBox>>,
    loginManualTypingState: State<Boolean>,
    noticeState: State<com.example.byokchat.browser.BrowserNotice?>,
    popupBlockedCardState: State<com.example.byokchat.browser.PopupBlockedCard?>,
    downloadsState: State<List<com.example.byokchat.browser.DownloadEntry>>,
    findResultState: State<Pair<Int, Int>?>,
    motionRecordingState: State<MotionRecording?>,
    pendingRecordingState: MutableState<MotionRecording?>,
    browserSettingsState: MutableState<BrowserSettings>,
    editingAddressState: MutableState<Boolean>,
    addressDraftState: MutableState<TextFieldValue>,
    focusedFieldState: MutableState<Boolean>,
    handbackStateState: MutableState<HandbackState?>,
    selectedState: MutableState<List<PickedElement>>,
    briefTargetState: MutableState<BriefTarget?>,
    briefInputState: MutableState<String>,
    clipboardTextState: MutableState<String?>,
    showDownloadsSheetState: MutableState<Boolean>,
    showBrowserSettingsState: MutableState<Boolean>,
    showFindBarState: MutableState<Boolean>,
    findQueryState: MutableState<String>,
    libraryTickState: MutableState<Int>,
) {
    val activeTabId by activeTabIdState
    val agentTap by agentTapState
    val overlaysHiddenForScreenshot by overlaysHiddenForScreenshotState
    var webView by webViewState
    var webViewHealTick by webViewHealTickState
    var webViewAttachSeq by webViewAttachSeqState
    var webViewReleasing by webViewReleasingState
    var viewedVirtualHosted by viewedVirtualHostedState
    var selecting by selectingState
    var capturing by capturingState
    var dragStart by dragStartState
    var dragEnd by dragEndState
    var webAreaSize by webAreaSizeState
    var pullDyPx by pullDyPxState
    var shortcutTick by shortcutTickState
    var shortcutDraft by shortcutDraftState
    var shortcutMenuFor by shortcutMenuForState
    val realTapEnabled by rememberUpdatedState(
        !agentDrivingViewedTab && !selecting && !capturing,
    )
    Box(
    Modifier.weight(1f).fillMaxWidth()
        .then(
            if (applyWebImePadding) Modifier.imePadding()
            else Modifier,
        )
        .onSizeChanged { webAreaSize = it }
        .pointerInput(webView) {
            awaitPointerEventScope {
                while (true) {
                    val downEvent = awaitPointerEvent(
                        PointerEventPass.Initial,
                    )
                    val down = downEvent.changes
                        .firstOrNull { it.changedToDown() }
                        ?: continue
                    val downPos = down.position
                    val downTime = down.uptimeMillis
                    var maxDistance = 0f
                    var upPos: Offset? = null
                    var upTime = 0L
                    while (true) {
                        val event = awaitPointerEvent(
                            PointerEventPass.Initial,
                        )
                        val change = event.changes
                            .firstOrNull { it.id == down.id }
                            ?: break
                        maxDistance = maxOf(
                            maxDistance,
                            (change.position - downPos).getDistance(),
                        )
                        if (change.changedToUp()) {
                            upPos = change.position
                            upTime = change.uptimeMillis
                            break
                        }
                        if (!change.pressed) break
                    }
                    val up = upPos
                    if (up != null && realTapEnabled &&
                        maxDistance <= viewConfiguration.touchSlop * 2 &&
                        upTime - downTime < 600
                    ) {
                        session.onRealUserTapOnViewedTab(
                            up.x,
                            up.y,
                            size.width,
                            size.height,
                        )
                    }
                }
            }
        }
        .pointerInput(pullEnabled, webView, activeTab?.loading) {
            if (!pullEnabled) {
                pullDyPx = 0f
                return@pointerInput
            }
            val wv = webView ?: return@pointerInput
            awaitPointerEventScope {
                var downPos: Offset? = null
                var startedAtTop = false
                var scrolledDuring = false
                while (true) {
                    val event = awaitPointerEvent(
                        PointerEventPass.Initial,
                    )
                    val pressed = event.changes
                        .filter { it.pressed }
                    val change = event.changes.firstOrNull()
                        ?: continue
                    when {
                        pressed.size > 1 -> {
                            downPos = null
                            pullDyPx = 0f
                        }
                        change.changedToDown() -> {
                            downPos = change.position
                            startedAtTop = wv.scrollY <= 0
                            scrolledDuring = false
                            pullDyPx = 0f
                        }
                        downPos != null && change.pressed -> {
                            if (wv.scrollY > 0) {
                                scrolledDuring = true
                            }
                            val dy = change.position.y -
                                downPos!!.y
                            pullDyPx = if (
                                startedAtTop &&
                                !scrolledDuring && dy > 0f
                            ) {
                                dy
                            } else {
                                0f
                            }
                        }
                        downPos != null &&
                            change.changedToUp() -> {
                            val dy = change.position.y -
                                downPos!!.y
                            val dx = change.position.x -
                                downPos!!.x
                            if (PullToReloadPolicy
                                    .shouldReload(
                                        pullDyPx = dy,
                                        pullDxPx = dx,
                                        thresholdPx =
                                            pullThresholdPx,
                                        startedAtTop =
                                            startedAtTop,
                                        pageScrolledDuringPull =
                                            scrolledDuring ||
                                            wv.scrollY > 0,
                                        loading =
                                            activeTab
                                                ?.loading ==
                                                true,
                                    )
                            ) {
                                reloadOrStop()
                            }
                            downPos = null
                            pullDyPx = 0f
                        }
                        !change.pressed -> {
                            downPos = null
                            pullDyPx = 0f
                        }
                    }
                }
            }
        },
    ) {
    val wv = webView
    if (wv != null) {
        DisposableEffect(wv) {
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (v.alpha != 1f) v.alpha = 1f
                    (v as? WebView)?.onResume()
                    v.requestLayout()
                    v.post { v.invalidate() }
                    webViewAttachSeq++
                }

                override fun onViewDetachedFromWindow(v: View) {
                    if (!webViewReleasing) {
                        Handler(Looper.getMainLooper())
                            .postDelayed({
                                if (v.parent == null &&
                                    !webViewReleasing
                                ) {
                                    session.logBlankBrowserHeal(
                                        "detached_reattach",
                                        "attach_seq=$webViewAttachSeq",
                                    )
                                    webViewHealTick++
                                }
                            }, BlankBrowserHealPolicy.DETACH_CHECK_MS)
                    }
                }
            }
            wv.addOnAttachStateChangeListener(listener)
            onDispose { wv.removeOnAttachStateChangeListener(listener) }
        }
        LaunchedEffect(agentDrivingViewedTab, wv) {
            wv.onResume()
            wv.post { wv.invalidate() }
        }
        key(wv, webViewHealTick) {
            AndroidView(
                factory = {
                    webViewReleasing = false
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.alpha = 1f
                    wv.visibility = View.VISIBLE
                    if (!session.isViewedWebViewVirtualHosted()) {
                        wv.scaleX = 1f
                        wv.scaleY = 1f
                        restoreWebViewFullFrame(wv)
                    }
                    wv
                },
                onRelease = { view ->
                    webViewReleasing = true
                    session.parkWebViewForPlayback(view)
                },
                update = { view ->
                    if (view.alpha != 1f) view.alpha = 1f
                    if (view.visibility != View.VISIBLE) {
                        view.visibility = View.VISIBLE
                    }
                    if (!session.isViewedWebViewVirtualHosted()) {
                        restoreWebViewFullFrame(view)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        agentTap?.takeIf {
            !overlaysHiddenForScreenshot &&
                it.tabId == activeTabId &&
                System.currentTimeMillis() - it.atMs < 900
        }?.let { tap ->
            key(tap.seq) {
                val progress = remember { Animatable(0f) }
                val context = LocalContext.current
                val reducedMotion = remember {
                    android.provider.Settings.Global.getFloat(
                        context.contentResolver,
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f,
                    ) == 0f
                }
                LaunchedEffect(tap.seq) {
                    progress.animateTo(
                        1f,
                        tween(if (reducedMotion) 1 else 500),
                    )
                }
                if (progress.value < 1f) {
                    val ringColor = MaterialTheme.colorScheme.primary
                    val fade = if (progress.value < 0.75f) 1f
                        else 1f - (progress.value - 0.75f) / 0.25f
                    Canvas(Modifier.fillMaxSize()) {
                        val centre = Offset(
                            size.width * tap.x / 1000f,
                            size.height * tap.y / 1000f,
                        )
                        drawCircle(
                            color = ringColor.copy(alpha = 0.25f * fade),
                            radius = 22.dp.toPx(),
                            center = centre,
                        )
                        drawCircle(
                            color = ringColor.copy(alpha = 0.95f * fade),
                            radius = 16.dp.toPx(),
                            center = centre,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                        drawCircle(
                            color = ringColor.copy(alpha = fade),
                            radius = 7.dp.toPx(),
                            center = centre,
                        )
                        drawCircle(
                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = fade),
                            radius = 2.5.dp.toPx(),
                            center = centre,
                        )
                    }
                }
            }
        }
        if (TouchLockPolicy.shouldShow(agentDrivingViewedTab, selecting, viewedVirtualHosted)) {
            Box(
                Modifier.fillMaxSize().pointerInput(wv) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val downTime = down.uptimeMillis
                            val downPos = down.position
                            var forwarding = false
                            var pinch = false
                            val pointerIds = mutableMapOf(down.id to 0)
                            fun pointers(
                                changes: List<androidx.compose.ui.input.pointer.PointerInputChange>,
                            ): List<Pair<Int, Offset>> = changes.map { change ->
                                val id = pointerIds.getOrPut(change.id) {
                                    pointerIds.size
                                }
                                id to change.position
                            }
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                                val pressed = event.changes.filter { it.pressed }
                                val lifted = event.changes.filter {
                                    it.previousPressed && !it.pressed
                                }
                                if (pressed.size > 1 || pinch) {
                                    if (!forwarding) {
                                        forwarding = true
                                        pinch = true
                                        session.noteForwardedTouchOnViewedTab()
                                        val first = pressed.first()
                                        dispatchTouch(
                                            wv, MotionEvent.ACTION_DOWN,
                                            downTime, first.uptimeMillis,
                                            first.position,
                                        )
                                        val second = pressed[1]
                                        val all = pointers(pressed)
                                        val index = all.indexOfFirst {
                                            it.first == pointerIds[second.id]
                                        }
                                        dispatchTouchMulti(
                                            wv,
                                            MotionEvent.ACTION_POINTER_DOWN or
                                                (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                                            downTime, second.uptimeMillis, all,
                                        )
                                    } else if (lifted.isNotEmpty()) {
                                        val all = pointers(event.changes)
                                        lifted.forEach { change ->
                                            val index = all.indexOfFirst {
                                                it.first == pointerIds[change.id]
                                            }
                                            if (pressed.isEmpty()) {
                                                dispatchTouchMulti(
                                                    wv, MotionEvent.ACTION_UP,
                                                    downTime, change.uptimeMillis, all,
                                                )
                                            } else {
                                                dispatchTouchMulti(
                                                    wv,
                                                    MotionEvent.ACTION_POINTER_UP or
                                                        (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                                                    downTime, change.uptimeMillis, all,
                                                )
                                            }
                                        }
                                        if (pressed.size <= 1) pinch = false
                                    } else if (pressed.isNotEmpty()) {
                                        dispatchTouchMulti(
                                            wv, MotionEvent.ACTION_MOVE,
                                            downTime,
                                            pressed.first().uptimeMillis,
                                            pointers(pressed),
                                        )
                                    }
                                    if (pressed.isEmpty()) break
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: pressed.firstOrNull()
                                    ?: break
                                if (!forwarding &&
                                    (change.position - downPos).getDistance() >
                                    viewConfiguration.touchSlop
                                ) {
                                    forwarding = true
                                    session.noteForwardedTouchOnViewedTab()
                                    dispatchTouch(
                                        wv, MotionEvent.ACTION_DOWN,
                                        downTime, downTime, downPos,
                                    )
                                }
                                if (forwarding && change.pressed) {
                                    dispatchTouch(
                                        wv, MotionEvent.ACTION_MOVE,
                                        downTime, change.uptimeMillis, change.position,
                                    )
                                }
                                if (change.previousPressed && !change.pressed) {
                                    if (forwarding) {
                                        dispatchTouch(
                                            wv,
                                            if (change.changedToUp()) {
                                                MotionEvent.ACTION_UP
                                            } else {
                                                MotionEvent.ACTION_CANCEL
                                            },
                                            downTime, change.uptimeMillis, change.position,
                                        )
                                    } else if (change.changedToUp()) {
                                        showDriveHint()
                                    }
                                    break
                                }
                            }
                        }
                    }
                },
            )
        }
        if (capturing) {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragStart = offset
                                dragEnd = offset
                            },
                            onDrag = { change, dragAmount ->
                                dragEnd = (dragEnd ?: dragStart)?.plus(dragAmount)
                                change.consume()
                            },
                            onDragEnd = { finishCapture() },
                            onDragCancel = {
                                dragStart = null
                                dragEnd = null
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = {})
                    },
            ) {
                val s = dragStart
                val e = dragEnd
                if (!overlaysHiddenForScreenshot && s != null && e != null) {
                    val rect = Rect(
                        Offset(minOf(s.x, e.x), minOf(s.y, e.y)),
                        Offset(maxOf(s.x, e.x), maxOf(s.y, e.y)),
                    )
                    val capturePrimary = MaterialTheme.colorScheme.primary
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(
                            color = capturePrimary.copy(alpha = 0.12f),
                            topLeft = rect.topLeft,
                            size = rect.size,
                        )
                        drawRect(
                            color = capturePrimary,
                            topLeft = rect.topLeft,
                            size = rect.size,
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }
            }
        }
        if ((currentUrl.isBlank() || currentUrl == "about:blank") &&
            activeTab?.loading != true
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    Modifier.fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (activeMode == TabMode.INCOGNITO) {
                            "Incognito tab"
                        } else {
                            "New tab"
                        },
                        style = MaterialTheme.typography
                            .titleLarge,
                    )
                    if (activeMode == TabMode.INCOGNITO) {
                        Text(
                            "Pages you open here are not saved to history.",
                            style = MaterialTheme.typography
                                .bodyMedium,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                    }
                    Text(
                        "Shortcuts",
                        style = MaterialTheme.typography
                            .titleSmall,
                    )
                    ShortcutGrid(
                        shortcuts = shortcuts,
                        faviconFor = { entry ->
                            storedFavicon(
                                session.store, entry.url,
                            )
                        },
                        refreshKey = shortcutTick,
                        onOpen = { goTo(it.url) },
                        onAdd = {
                            shortcutDraft =
                                ShortcutDraft(null, "", "")
                        },
                        onLongPress = {
                            shortcutMenuFor = it
                        },
                    )
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Opening the browser…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    BrowserWebOverlays(
        context = context,
        session = session,
        scope = scope,
        keyboard = keyboard,
        clipboard = clipboard,
        tabsState = tabsState,
        activeTabIdState = activeTabIdState,
        overlaysHiddenForScreenshotState = overlaysHiddenForScreenshotState,
        passwordBoxesState = passwordBoxesState,
        loginManualTypingState = loginManualTypingState,
        noticeState = noticeState,
        popupBlockedCardState = popupBlockedCardState,
        downloadsState = downloadsState,
        findResultState = findResultState,
        motionRecordingState = motionRecordingState,
        pendingRecordingState = pendingRecordingState,
        activeTab = activeTab,
        currentUrl = currentUrl,
        currentTitle = currentTitle,
        activeMode = activeMode,
        pasteUserDriving = pasteUserDriving,
        agentWaitingPasswordBox = agentWaitingPasswordBox,
        browserSettingsState = browserSettingsState,
        editingAddressState = editingAddressState,
        addressDraftState = addressDraftState,
        focusedFieldState = focusedFieldState,
        handbackStateState = handbackStateState,
        selectingState = selectingState,
        selectedState = selectedState,
        capturingState = capturingState,
        dragStartState = dragStartState,
        dragEndState = dragEndState,
        pullDyPxState = pullDyPxState,
        briefTargetState = briefTargetState,
        briefInputState = briefInputState,
        clipboardTextState = clipboardTextState,
        showDownloadsSheetState = showDownloadsSheetState,
        showBrowserSettingsState = showBrowserSettingsState,
        showFindBarState = showFindBarState,
        findQueryState = findQueryState,
        libraryTickState = libraryTickState,
        shortcutTickState = shortcutTickState,
        shortcutDraftState = shortcutDraftState,
        shortcutMenuForState = shortcutMenuForState,
        shortcuts = shortcuts,
        goTo = goTo,
        clearSelection = clearSelection,
        pullThresholdPx = pullThresholdPx,
    )
    }
}
