package com.example.byokchat.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.R
import com.example.byokchat.ai.ImageStore
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.liveTaskForTab
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.MotionRecording
import com.example.byokchat.browser.AdBlockingPolicy
import com.example.byokchat.browser.StrictSiteToggle
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.Shortcuts
import com.example.byokchat.browser.TabMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.blockedCountOnActivePage
import com.example.byokchat.browser.browserSettings
import com.example.byokchat.browser.isAdBlockAllowlisted
import com.example.byokchat.browser.pageLogText
import com.example.byokchat.browser.setAdBlockAllowlisted
import com.example.byokchat.browser.setStrictWhitelistHost
import com.example.byokchat.browser.startMotionRecording
import com.example.byokchat.browser.stopMotionRecording
import com.example.byokchat.browser.strictWhitelistHosts
import com.example.byokchat.browser.evaluateForUi
import com.example.byokchat.browser.openUserTab
import com.example.byokchat.browser.pageTextForUser
import com.example.byokchat.browser.screenshotForUser
import com.example.byokchat.browser.setDesktopSite
import com.example.byokchat.browser.reload

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserMenuOverlay(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    taskBriefState: State<String?>,
    motionRecordingState: State<MotionRecording?>,
    pendingRecordingState: MutableState<MotionRecording?>,
    activeTab: com.example.byokchat.browser.TabInfo?,
    currentUrl: String,
    currentTitle: String?,
    activeMode: TabMode,
    browserSettingsState: MutableState<BrowserSettings>,
    bookmarkTickState: MutableState<Int>,
    adBlockTickState: MutableState<Int>,
    isBookmarked: Boolean,
    showMenuSheetState: MutableState<Boolean>,
    selectingState: MutableState<Boolean>,
    capturingState: MutableState<Boolean>,
    dragStartState: MutableState<Offset?>,
    dragEndState: MutableState<Offset?>,
    briefTargetState: MutableState<BriefTarget?>,
    briefInputState: MutableState<String>,
    showHistorySheetState: MutableState<Boolean>,
    showBookmarksSheetState: MutableState<Boolean>,
    showDownloadsSheetState: MutableState<Boolean>,
    showBrowserSettingsState: MutableState<Boolean>,
    settingsPageState: MutableState<BrowserSettingsPage>,
    showClearDataDialogState: MutableState<Boolean>,
    showFindBarState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
    shortcutDraftState: MutableState<ShortcutDraft?>,
    shortcuts: List<ShortcutEntry>,
    reloadOrStop: () -> Unit,
) {
    val taskBrief by taskBriefState
    val liveBrowserTask by session.liveBrowserTask.collectAsState()
    val directRecipient = liveBrowserTask?.let {
        session.liveTaskForTab(activeTab?.id)
    }?.agentName
    val motionRecording by motionRecordingState
    var pendingRecording by pendingRecordingState
    var browserSettings by browserSettingsState
    var bookmarkTick by bookmarkTickState
    var adBlockTick by adBlockTickState
    var showMenuSheet by showMenuSheetState
    var selecting by selectingState
    var capturing by capturingState
    var dragStart by dragStartState
    var dragEnd by dragEndState
    var briefTarget by briefTargetState
    var briefInput by briefInputState
    var showHistorySheet by showHistorySheetState
    var showBookmarksSheet by showBookmarksSheetState
    var showDownloadsSheet by showDownloadsSheetState
    var showBrowserSettings by showBrowserSettingsState
    var settingsPage by settingsPageState
    var showClearDataDialog by showClearDataDialogState
    var showFindBar by showFindBarState
    var libraryTick by libraryTickState
    var shortcutDraft by shortcutDraftState
        val menuDensity = LocalDensity.current
        val menuClearancePx = with(menuDensity) { 16.dp.roundToPx() }
        var menuHeightPx by remember { mutableStateOf(0) }
        var menuComposed by remember { mutableStateOf(false) }
        var menuHasOpened by remember { mutableStateOf(false) }
        val menuOffsetY = remember { mutableFloatStateOf(Float.MAX_VALUE) }
        var menuCloseVelocity by remember { mutableFloatStateOf(0f) }
        var menuAnimationJob by remember { mutableStateOf<Job?>(null) }
        val menuTravelPx = menuHeightPx + menuClearancePx
        val menuProgress = if (menuTravelPx > 0) {
            (1f - menuOffsetY.floatValue / menuTravelPx).coerceIn(0f, 1f)
        } else {
            0f
        }
        suspend fun animateMenuOffsetTo(target: Float, velocity: Float = 0f) {
            Animatable(
                menuOffsetY.floatValue.coerceIn(
                    0f, menuTravelPx.toFloat().coerceAtLeast(0f),
                ),
            ).animateTo(
                targetValue = target,
                animationSpec = if (velocity != 0f) {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                } else {
                    tween(220)
                },
                initialVelocity = velocity,
            ) {
                menuOffsetY.floatValue = value
            }
        }
        LaunchedEffect(showMenuSheet) {
            menuAnimationJob = coroutineContext[Job]
            if (showMenuSheet) {
                menuComposed = true
                if (menuHasOpened &&
                    menuOffsetY.floatValue > 0f &&
                    menuOffsetY.floatValue != Float.MAX_VALUE
                ) {
                    animateMenuOffsetTo(0f)
                }
            } else if (menuComposed) {
                val travel = menuTravelPx.toFloat()
                if (travel > 0f && menuOffsetY.floatValue < travel) {
                    animateMenuOffsetTo(travel, menuCloseVelocity)
                }
                menuComposed = false
                menuHasOpened = false
                menuHeightPx = 0
                menuOffsetY.floatValue = Float.MAX_VALUE
                menuCloseVelocity = 0f
            }
        }
        LaunchedEffect(menuComposed, menuHeightPx, showMenuSheet) {
            if (showMenuSheet && menuComposed &&
                menuHeightPx > 0 && !menuHasOpened
            ) {
                menuHasOpened = true
                menuOffsetY.floatValue = menuTravelPx.toFloat()
                animateMenuOffsetTo(0f)
            }
        }
        BackHandler(enabled = showMenuSheet) { showMenuSheet = false }
        if (menuComposed) {
        Box(
            Modifier.fillMaxSize()
                .then(
                    if (!showMenuSheet) {
                        Modifier.clearAndSetSemantics { }
                    } else {
                        Modifier
                    },
                ),
        ) {
            Box(
                Modifier.fillMaxSize()
                    .padding(bottom = BrowserMenuSheet.BOTTOM_BAR_DP.dp)
                    .navigationBarsPadding()
                    .background(Color.Black.copy(alpha = 0.32f * menuProgress))
                    .then(
                        if (showMenuSheet) {
                            Modifier.clickable { showMenuSheet = false }
                        } else {
                            Modifier
                        },
                    ),
            )
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .onSizeChanged { menuHeightPx = it.height }
                    .padding(bottom = BrowserMenuSheet.BOTTOM_BAR_DP.dp)
                    .navigationBarsPadding()
                    .fillMaxWidth()
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.88f).dp)
                    .graphicsLayer {
                        translationY = if (menuHeightPx == 0) {
                            0f
                        } else {
                            menuOffsetY.floatValue.coerceIn(
                                0f, menuTravelPx.toFloat(),
                            )
                        }
                        alpha = if (menuHeightPx == 0) 0f else 1f
                    }
                    .then(
                        if (BrowserMenuSheet.interactive(showMenuSheet)) {
                            Modifier
                        } else {
                            Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(PointerEventPass.Initial)
                                            .changes.forEach { it.consume() }
                                    }
                                }
                            }
                        },
                    ),
            ) {
                Column(
                    Modifier.fillMaxWidth().imePadding(),
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(28.dp)
                            .draggable(
                                state = rememberDraggableState { delta ->
                                    menuOffsetY.floatValue =
                                        (menuOffsetY.floatValue + delta).coerceIn(
                                            0f,
                                            menuTravelPx.toFloat()
                                                .coerceAtLeast(0f),
                                        )
                                },
                                orientation = Orientation.Vertical,
                                enabled = showMenuSheet,
                                onDragStarted = { menuAnimationJob?.cancel() },
                                onDragStopped = { velocity ->
                                    val positionalThreshold =
                                        with(menuDensity) { 96.dp.toPx() }
                                    val velocityThreshold =
                                        with(menuDensity) { 125.dp.toPx() }
                                    if (BrowserMenuSheet.shouldCloseOnRelease(
                                            dragYPx = menuOffsetY.floatValue,
                                            velocityYPxPerSec = velocity,
                                            positionalThresholdPx =
                                                positionalThreshold,
                                            velocityThresholdPxPerSec =
                                                velocityThreshold,
                                        )
                                    ) {
                                        menuCloseVelocity = velocity
                                        showMenuSheet = false
                                    } else {
                                        menuAnimationJob = scope.launch {
                                            animateMenuOffsetTo(0f, velocity)
                                        }
                                    }
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(width = 36.dp, height = 4.dp)
                                .background(
                                    MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(2.dp),
                                ),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        if (taskBrief != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    taskBrief ?: "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        BrowserMenuGroupTitle("FREQUENTLY USED")
                        Row(Modifier.fillMaxWidth()) {
                            BrowserMenuCell(
                                title = "History",
                                prominent = true,
                                onClick = {
                                    showMenuSheet = false
                                    showHistorySheet = true
                                },
                            ) {
                                Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(28.dp))
                            }
                            BrowserMenuCell(
                                title = "Bookmarks",
                                prominent = true,
                                onClick = {
                                    showMenuSheet = false
                                    showBookmarksSheet = true
                                },
                            ) {
                                Icon(Icons.Outlined.StarBorder, contentDescription = null, modifier = Modifier.size(28.dp))
                            }
                            BrowserMenuCell(
                                title = "Downloads",
                                prominent = true,
                                onClick = {
                                    showMenuSheet = false
                                    showDownloadsSheet = true
                                },
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(28.dp))
                            }
                            BrowserMenuCell(
                                title = "New tab",
                                prominent = true,
                                onClick = {
                                    showMenuSheet = false
                                    scope.launch { session.openUserTab(TabMode.USER) }
                                },
                            ) {
                                Icon(Icons.Outlined.AddBox, contentDescription = null, modifier = Modifier.size(28.dp))
                            }
                        }
                        BrowserMenuGroupTitle("THIS PAGE")
                        Row(Modifier.fillMaxWidth()) {
                            BrowserMenuCell(
                                title = if (isBookmarked) "Remove bookmark" else "Bookmark page",
                                enabled = currentUrl.isNotBlank() && currentUrl != "about:blank",
                                onClick = {
                                    val store = session.store
                                    if (store != null && currentUrl.isNotBlank()) {
                                        if (isBookmarked) {
                                            store.removeBookmark(currentUrl)
                                            browserToast(context, "Bookmark removed")
                                        } else {
                                            store.addBookmark(
                                                currentUrl,
                                                currentTitle ?: currentUrl,
                                            )
                                            browserToast(context, "Bookmarked")
                                        }
                                        bookmarkTick++
                                        libraryTick++
                                    }
                                    showMenuSheet = false
                                },
                            ) {
                                Icon(
                                    if (isBookmarked) Icons.Default.Star else Icons.Outlined.BookmarkBorder,
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            BrowserMenuCell(
                                title = "Add to shortcuts",
                                enabled = currentUrl.startsWith("http://") ||
                                    currentUrl.startsWith("https://"),
                                onClick = {
                                    showMenuSheet = false
                                    val existing = shortcuts.firstOrNull {
                                        it.url == Shortcuts.normalizeUrl(
                                            currentUrl,
                                        )
                                    }
                                    shortcutDraft = if (existing != null) {
                                        ShortcutDraft(
                                            existing.id,
                                            existing.name,
                                            existing.url,
                                        )
                                    } else {
                                        ShortcutDraft(
                                            null,
                                            currentTitle
                                                ?: AddressInput
                                                    .hostOf(currentUrl),
                                            currentUrl,
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            BrowserMenuCell(
                                title = if (activeTab?.loading == true) "Stop loading" else "Reload",
                                onClick = {
                                    showMenuSheet = false
                                    reloadOrStop()
                                },
                            ) {
                                Icon(
                                    if (activeTab?.loading == true) {
                                        Icons.Default.Stop
                                    } else {
                                        Icons.Outlined.Refresh
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            BrowserMenuCell(
                                title = "New incognito tab",
                                enabled = session.incognitoSupported,
                                onClick = {
                                    showMenuSheet = false
                                    scope.launch { session.openUserTab(TabMode.INCOGNITO) }
                                },
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_incognito),
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            BrowserMenuCell(
                                title = "Find in page",
                                onClick = {
                                    showMenuSheet = false
                                    showFindBar = true
                                },
                            ) {
                                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = "Share link",
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    showMenuSheet = false
                                    shareLink(context, currentUrl, currentTitle)
                                },
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = "Copy link",
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    clipboard.setText(AnnotatedString(currentUrl))
                                    browserToast(context, "Link copied")
                                    showMenuSheet = false
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = if (motionRecording != null) "Stop recording" else "Record script",
                                subtitle = if (motionRecording != null) {
                                    motionRecording?.profile?.let {
                                        "${it.effectiveSegments().size} segment(s) captured"
                                    } ?: "Tap to stop"
                                } else {
                                    null
                                },
                                onClick = {
                                    showMenuSheet = false
                                    if (motionRecording != null) {
                                        pendingRecording = session.stopMotionRecording()
                                    } else {
                                        session.startMotionRecording()?.let { cause ->
                                            browserToast(context, cause)
                                        } ?: browserToast(
                                            context,
                                            "Recording. Do the whole manipulation, then tap Stop.",
                                        )
                                    }
                                },
                            ) {
                                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                    Box(
                                        Modifier.size(24.dp)
                                            .border(
                                                2.dp,
                                                MaterialTheme.colorScheme.primary,
                                                CircleShape,
                                            ),
                                    )
                                    Box(
                                        Modifier.size(8.dp)
                                            .background(
                                                MaterialTheme.colorScheme.primary,
                                                CircleShape,
                                            ),
                                    )
                                    Box(
                                        Modifier.size(9.dp)
                                            .align(Alignment.TopEnd)
                                            .background(
                                                MaterialTheme.colorScheme.error,
                                                CircleShape,
                                            ),
                                    )
                                }
                            }
                        }
                        BrowserMenuGroupTitle("FOR THIS SITE")
                        val adBlockHost = AddressInput.hostOf(currentUrl)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            BrowserMenuToggleCard(
                                title = "Desktop site",
                                description = "Overrides the user agent setting while on",
                                checked = activeTab?.desktopSite == true,
                                onCheckedChange = { enabled ->
                                    val tabId = activeTab?.id
                                    if (tabId != null) {
                                        scope.launch { session.setDesktopSite(tabId, enabled) }
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.DesktopWindows,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            val siteAllowlisted = remember(adBlockHost, adBlockTick) {
                                adBlockHost.isNotBlank() &&
                                    session.isAdBlockAllowlisted(adBlockHost)
                            }
                            val blockedCount = remember(adBlockHost, adBlockTick) {
                                if (adBlockHost.isBlank()) 0
                                else session.blockedCountOnActivePage()
                            }
                            BrowserMenuToggleCard(
                                title = "Block ads on this site",
                                description = when {
                                    adBlockHost.isBlank() -> "Open a page first"
                                    !browserSettings.adBlock ->
                                        "Block ads and trackers is off"
                                    siteAllowlisted -> "Off for $adBlockHost"
                                    else -> "$blockedCount blocked on this page"
                                },
                                checked = AdBlockingPolicy.siteCardChecked(
                                    browserSettings.adBlock,
                                    adBlockHost.isNotBlank(),
                                    siteAllowlisted,
                                ),
                                enabled = AdBlockingPolicy.siteCardEnabled(
                                    browserSettings.adBlock,
                                    adBlockHost.isNotBlank(),
                                ),
                                onCheckedChange = { enabled ->
                                    session.setAdBlockAllowlisted(adBlockHost, !enabled)
                                    adBlockTick++
                                    showMenuSheet = false
                                    reloadOrStop()
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        if (StrictSiteToggle.visible(adBlockHost)) {
                            val strictEnabled = StrictSiteToggle.enabled(
                                browserSettings.privacyMode,
                            )
                            val normalHosts = remember(
                                adBlockHost, adBlockTick, showMenuSheet,
                            ) {
                                session.strictWhitelistHosts().toSet()
                            }
                            val strictOn = StrictSiteToggle.checked(
                                browserSettings.privacyMode,
                                adBlockHost, normalHosts,
                            )
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(top = 12.dp)
                                    .background(
                                        MaterialTheme.colorScheme
                                            .surfaceContainerLowest,
                                        RoundedCornerShape(16.dp),
                                    )
                                    .border(
                                        BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme
                                                .outlineVariant,
                                        ),
                                        RoundedCornerShape(16.dp),
                                    )
                                    .clickable(enabled = strictEnabled) {
                                        session.setStrictWhitelistHost(
                                            adBlockHost, strictOn,
                                        )
                                        adBlockTick++
                                        showMenuSheet = false
                                        scope.launch {
                                            session.reload(agentDriven = false)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Strict for this site",
                                        fontSize = 15.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        when {
                                            strictOn ->
                                                "Strict rules on $adBlockHost"
                                            !strictEnabled ->
                                                "Normal rules · Strict " +
                                                    "is off in Settings"
                                            else ->
                                                "Normal rules on $adBlockHost"
                                        },
                                        fontSize = 12.sp,
                                        lineHeight = 15.sp,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = strictOn,
                                    enabled = strictEnabled,
                                    onCheckedChange = { on ->
                                        session.setStrictWhitelistHost(
                                            adBlockHost, !on,
                                        )
                                        adBlockTick++
                                        showMenuSheet = false
                                        scope.launch {
                                            session.reload(agentDriven = false)
                                        }
                                    },
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(top = 16.dp))
                        BrowserMenuGroupTitle("AI FEATURES")
                        Row(Modifier.fillMaxWidth()) {
                            BrowserMenuCell(
                                title = "Select elements",
                                onClick = {
                                    showMenuSheet = false
                                    selecting = true
                                    scope.launch { session.evaluateForUi(SELECT_INSTALL_JS) }
                                },
                            ) {
                                Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = if (directRecipient != null) "Screenshot to $directRecipient" else "Screenshot to Main",
                                onClick = {
                                    showMenuSheet = false
                                    scope.launch {
                                        delay(400)
                                        val bytes = runCatching { session.screenshotForUser() }.getOrElse { e ->
                                            browserToast(context, e.message ?: "Could not take a picture of the page.")
                                            return@launch
                                        }
                                        val file = File(context.cacheDir, "browser-shot-${System.currentTimeMillis()}.png")
                                        runCatching { file.writeBytes(bytes) }
                                        val path = runCatching {
                                            ImageStore.import(context, Uri.fromFile(file))
                                        }.getOrNull()
                                        briefTarget = BriefTarget(
                                            preview = "Screenshot of ${currentTitle ?: currentUrl}",
                                            imagePath = path,
                                            url = currentUrl,
                                            tabIdentity = BrowserUiText.briefTabIdentity(
                                                currentTitle, currentUrl, activeMode,
                                            ),
                                            tabId = activeTab?.id,
                                            kind = com.example.byokchat.browser.DirectOrderKind.SCREENSHOT,
                                        )
                                        briefInput = ""
                                    }
                                },
                            ) {
                                Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = "Screenshot part of the page",
                                onClick = {
                                    showMenuSheet = false
                                    dragStart = null
                                    dragEnd = null
                                    capturing = true
                                },
                            ) {
                                Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = if (directRecipient != null) "Brief for $directRecipient" else "Brief for Main",
                                onClick = {
                                    showMenuSheet = false
                                    scope.launch {
                                        val pageText = runCatching { session.pageTextForUser() }
                                            .getOrElse { e ->
                                                browserToast(context, e.message ?: "Could not read this page.")
                                                ""
                                            }.take(2000)
                                        val preview = buildString {
                                            if (currentTitle != null) append(currentTitle).append("\n")
                                            if (pageText.isNotBlank()) append(pageText)
                                        }.ifBlank { currentUrl }
                                        briefTarget = BriefTarget(
                                            preview = preview, imagePath = null, url = currentUrl,
                                            tabIdentity = BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode),
                                            tabId = activeTab?.id,
                                        )
                                        briefInput = ""
                                    }
                                },
                            ) {
                                Icon(Icons.Outlined.EditNote, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                        }
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                        BrowserMenuGroupTitle("OTHER")
                        Row(Modifier.fillMaxWidth()) {
                            BrowserMenuCell(
                                title = "Copy page log",
                                onClick = {
                                    val log = session.pageLogText()
                                    if (log.isBlank()) {
                                        browserToast(context, "No page log yet")
                                    } else {
                                        clipboard.setText(AnnotatedString(log))
                                        browserToast(context, "Page log copied")
                                    }
                                    showMenuSheet = false
                                },
                            ) {
                                Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = "Export page log",
                                onClick = {
                                    val log = session.pageLogText()
                                    if (log.isBlank()) {
                                        browserToast(context, "No page log yet")
                                    } else {
                                        exportPageLog(context, log)
                                    }
                                    showMenuSheet = false
                                },
                            ) {
                                Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = "Browser settings",
                                onClick = {
                                    showMenuSheet = false
                                    browserSettings = session.browserSettings()
                                    settingsPage = BrowserSettingsPage.ROOT
                                    showBrowserSettings = true
                                },
                            ) {
                                Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                            BrowserMenuCell(
                                title = "Clear browsing data",
                                destructive = true,
                                onClick = {
                                    showMenuSheet = false
                                    showClearDataDialog = true
                                },
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(26.dp))
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
        }
}
