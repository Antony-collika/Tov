package com.example.byokchat.ui

import android.content.Context
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.ElementPickerText
import com.example.byokchat.browser.PickedElement
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.LoginResolution
import com.example.byokchat.browser.MotionRecording
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.TabMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.alwaysAllowPopupsFromCard
import com.example.byokchat.browser.clearNotice
import com.example.byokchat.browser.ignorePopupCard
import com.example.byokchat.browser.openNotice
import com.example.byokchat.browser.openPopupCard
import com.example.byokchat.browser.stopMotionRecording
import com.example.byokchat.browser.clearFind
import com.example.byokchat.browser.evaluateForUi
import com.example.byokchat.browser.pasteIntoViewedTab
import com.example.byokchat.browser.findInPage
import com.example.byokchat.browser.findNext
import com.example.byokchat.browser.getText
import com.example.byokchat.browser.resolveLogin
import com.example.byokchat.browser.resolvePickedRefs
import com.example.byokchat.browser.switchTabByUser

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserWebOverlays(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    tabsState: State<List<com.example.byokchat.browser.TabInfo>>,
    activeTabIdState: State<String?>,
    overlaysHiddenForScreenshotState: State<Boolean>,
    passwordBoxesState: State<Map<String, com.example.byokchat.browser.PasswordBox>>,
    loginManualTypingState: State<Boolean>,
    noticeState: State<com.example.byokchat.browser.BrowserNotice?>,
    popupBlockedCardState: State<com.example.byokchat.browser.PopupBlockedCard?>,
    downloadsState: State<List<com.example.byokchat.browser.DownloadEntry>>,
    findResultState: State<Pair<Int, Int>?>,
    motionRecordingState: State<MotionRecording?>,
    pendingRecordingState: MutableState<MotionRecording?>,
    activeTab: com.example.byokchat.browser.TabInfo?,
    currentUrl: String,
    currentTitle: String?,
    activeMode: TabMode,
    pasteUserDriving: Boolean,
    agentWaitingPasswordBox: com.example.byokchat.browser.PasswordBox?,
    browserSettingsState: MutableState<BrowserSettings>,
    editingAddressState: MutableState<Boolean>,
    addressDraftState: MutableState<TextFieldValue>,
    focusedFieldState: MutableState<Boolean>,
    handbackStateState: MutableState<HandbackState?>,
    selectingState: MutableState<Boolean>,
    selectedState: MutableState<List<PickedElement>>,
    capturingState: MutableState<Boolean>,
    dragStartState: MutableState<Offset?>,
    dragEndState: MutableState<Offset?>,
    pullDyPxState: MutableFloatState,
    briefTargetState: MutableState<BriefTarget?>,
    briefInputState: MutableState<String>,
    clipboardTextState: MutableState<String?>,
    showDownloadsSheetState: MutableState<Boolean>,
    showBrowserSettingsState: MutableState<Boolean>,
    showFindBarState: MutableState<Boolean>,
    findQueryState: MutableState<String>,
    libraryTickState: MutableState<Int>,
    shortcutTickState: MutableState<Int>,
    shortcutDraftState: MutableState<ShortcutDraft?>,
    shortcutMenuForState: MutableState<ShortcutEntry?>,
    shortcuts: List<ShortcutEntry>,
    goTo: (String) -> Unit,
    clearSelection: () -> Unit,
    pullThresholdPx: Float,
) {
    val tabs by tabsState
    val activeTabId by activeTabIdState
    val overlaysHiddenForScreenshot by overlaysHiddenForScreenshotState
    val passwordBoxes by passwordBoxesState
    val loginManualTyping by loginManualTypingState
    val notice by noticeState
    val popupBlockedCard by popupBlockedCardState
    val downloads by downloadsState
    val findResult by findResultState
    val motionRecording by motionRecordingState
    var pendingRecording by pendingRecordingState
    var browserSettings by browserSettingsState
    var editingAddress by editingAddressState
    var addressDraft by addressDraftState
    var focusedField by focusedFieldState
    var handbackState by handbackStateState
    var selecting by selectingState
    var selected by selectedState
    var capturing by capturingState
    var dragStart by dragStartState
    var dragEnd by dragEndState
    var pullDyPx by pullDyPxState
    var briefTarget by briefTargetState
    var briefInput by briefInputState
    var clipboardText by clipboardTextState
    var showDownloadsSheet by showDownloadsSheetState
    var showBrowserSettings by showBrowserSettingsState
    var showFindBar by showFindBarState
    var findQuery by findQueryState
    var libraryTick by libraryTickState
    var shortcutTick by shortcutTickState
    var shortcutDraft by shortcutDraftState
    var shortcutMenuFor by shortcutMenuForState
    if (!overlaysHiddenForScreenshot && activeTab?.loading == true) {
        val progress = activeTab.progress
        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(3.dp)
                    .align(Alignment.TopCenter),
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp)
                    .align(Alignment.TopCenter),
            )
        }
    }

    if (!overlaysHiddenForScreenshot && pullDyPx > 24f) {
        val density = LocalDensity.current
        Surface(
            color = MaterialTheme.colorScheme
                .surfaceContainerHigh,
            shape = CircleShape,
            shadowElevation = 4.dp,
            modifier = Modifier.align(Alignment.TopCenter)
                .offset {
                    IntOffset(
                        0,
                        (pullDyPx * 0.45f).toInt()
                            .coerceAtMost(
                                with(density) {
                                    56.dp.roundToPx()
                                },
                            ),
                    )
                }
                .size(40.dp),
        ) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = {
                        (pullDyPx / pullThresholdPx)
                            .coerceIn(0f, 1f)
                    },
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.5.dp,
                )
            }
        }
    }

    if (!overlaysHiddenForScreenshot) {
        Column(
            Modifier.align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
    if (showFindBar) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.weight(1f).height(40.dp),
                ) {
                    Box(
                        Modifier.fillMaxSize()
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (findQuery.isEmpty()) {
                            Text(
                                "Find on this page",
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = findQuery,
                            onValueChange = { value ->
                                findQuery = value
                                scope.launch {
                                    if (value.isBlank()) {
                                        session.clearFind()
                                    } else {
                                        session.findInPage(value)
                                    }
                                }
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme
                                    .onSurface,
                                fontSize = 15.sp,
                            ),
                            cursorBrush = SolidColor(
                                MaterialTheme.colorScheme.primary,
                            ),
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Search,
                            ),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    scope.launch {
                                        session.findNext(true)
                                    }
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                val matches = findResult
                Text(
                    when {
                        findQuery.isBlank() -> ""
                        matches == null || matches.second == 0 -> "0 found"
                        else -> "${matches.first} of ${matches.second}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                IconButton(
                    onClick = { scope.launch { session.findNext(false) } },
                    enabled = (findResult?.second ?: 0) > 0,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowUp,
                        contentDescription = "Previous match",
                    )
                }
                IconButton(
                    onClick = { scope.launch { session.findNext(true) } },
                    enabled = (findResult?.second ?: 0) > 0,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = "Next match",
                    )
                }
                IconButton(
                    onClick = {
                        showFindBar = false
                        findQuery = ""
                        scope.launch { session.clearFind() }
                    },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close find")
                }
            }
        }
    }
    if (loginManualTyping && agentWaitingPasswordBox != null) {
        Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Finish signing in on the page, then tap Done. The agent is paused.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    scope.launch { session.resolveLogin(LoginResolution.Skipped) }
                }) { Text("Skip") }
                Button(onClick = {
                    scope.launch { session.resolveLogin(LoginResolution.Manual) }
                }) { Text("Done") }
            }
        }
    }
    if (selecting) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val labels = ElementPickerText.pickedBarLabels(selected.size)
                Text(
                    if (selected.isEmpty()) "Tap items on the page" else labels[0],
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (selected.isNotEmpty()) {
                    TextButton(
                        modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(
                            horizontal = 8.dp, vertical = 0.dp,
                        ),
                        onClick = {
                            briefTarget = BriefTarget(
                                preview = ElementPickerText.contentText(selected),
                                imagePath = null, url = currentUrl,
                                tabIdentity = BrowserUiText.briefTabIdentity(
                                    currentTitle, currentUrl, activeMode,
                                ),
                                fullContent = true,
                                tabId = activeTabId,
                                kind = com.example.byokchat.browser.DirectOrderKind.ELEMENT_PICKER,
                            )
                            briefInput = ""
                        },
                    ) { Text(labels[1], fontSize = 13.sp, maxLines = 1) }
                    Button(
                        modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(
                            horizontal = 12.dp, vertical = 0.dp,
                        ),
                        onClick = {
                            val picked = selected
                            val url = currentUrl
                            val identity = BrowserUiText.briefTabIdentity(
                                currentTitle, currentUrl, activeMode,
                            )
                            scope.launch {
                                val refs = session.resolvePickedRefs(picked)
                                briefTarget = BriefTarget(
                                    preview = ElementPickerText.identityText(
                                        picked, url, refs,
                                    ),
                                    imagePath = null, url = url,
                                    tabIdentity = identity,
                                    tabId = activeTabId,
                                    kind = com.example.byokchat.browser.DirectOrderKind.ELEMENT_PICKER,
                                )
                                briefInput = ""
                            }
                        },
                    ) { Text(labels[2], fontSize = 13.sp, maxLines = 1) }
                } else {
                    TextButton(onClick = {
                        selecting = false
                        clearSelection()
                        scope.launch { session.evaluateForUi(SELECT_STOP_JS) }
                    }) { Text("Done") }
                }
            }
        }
    }
    if (capturing) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Drag over the part of the page to send it",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    capturing = false
                    dragStart = null
                    dragEnd = null
                }) { Text("Cancel") }
            }
        }
    }
        }
    }
    LaunchedEffect(handbackState) {
        if (handbackState != null) {
            delay(6_000)
            handbackState = null
        }
    }
    if (!overlaysHiddenForScreenshot) {
        handbackState?.let { hb ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .swipeToDismissHeadsUp(hb) {
                        handbackState = null
                    },
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    BrowserUiText.handbackLines(hb).forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    val pasteClip = clipboardText
    if (!overlaysHiddenForScreenshot &&
        BrowserUiText.pasteButtonVisible(
            pasteUserDriving,
            pasteClip != null,
            focusedField,
        ) && pasteClip != null && !selecting && !capturing
    ) {
        Button(
            onClick = {
                focusedField = false
                if (!session.pasteIntoViewedTab()) {
                    browserToast(
                        context,
                        "Paste did not go through. " +
                            "Tap the field and try again.",
                    )
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd)
                .imePadding()
                .padding(
                    end = 16.dp,
                    bottom = if (notice != null) 84.dp else 16.dp,
                ),
            contentPadding = PaddingValues(
                horizontal = 20.dp, vertical = 10.dp,
            ),
        ) { Text("Paste", fontSize = 14.sp, maxLines = 1) }
    }
    if (!overlaysHiddenForScreenshot) {
        notice?.let { currentNotice ->
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = MaterialTheme.shapes.medium,
                shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .swipeToDismissHeadsUp(currentNotice.at) {
                        session.clearNotice()
                    },
            ) {
                Row(
                    Modifier.padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        currentNotice.message,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                            .padding(vertical = 10.dp),
                    )
                    currentNotice.actionLabel?.let { label ->
                        TextButton(onClick = {
                            when {
                                currentNotice.openUrl != null ->
                                    session.openNotice(currentNotice)
                                currentNotice.tabId != null ->
                                    scope.launch {
                                        session.switchTabByUser(
                                            currentNotice.tabId,
                                        )
                                    }
                                label == "Open" &&
                                    currentNotice.downloadId != null ->
                                    downloads.firstOrNull {
                                        it.id == currentNotice.downloadId
                                    }?.let { openDownload(context, it) }
                                else -> showDownloadsSheet = true
                            }
                            session.clearNotice()
                        }) { Text(label) }
                    }
                    IconButton(onClick = { session.clearNotice() }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Dismiss",
                        )
                    }
                }
            }
        }
    }
    if (!overlaysHiddenForScreenshot && !showBrowserSettings) {
        activeTabId?.let { passwordBoxes[it] }
            ?.takeIf { !it.agentWaiting }
            ?.let { box ->
                PasswordBoxCard(
                    box = box,
                    session = session,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(
                            horizontal = 12.dp,
                            vertical = when {
                                notice != null &&
                                    popupBlockedCard != null -> 220.dp
                                notice != null -> 76.dp
                                popupBlockedCard != null -> 170.dp
                                else -> 12.dp
                            },
                        )
                        .fillMaxWidth()
                        .imePadding(),
                )
            }
    }
    if (!overlaysHiddenForScreenshot) {
        popupBlockedCard?.let { card ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                shadowElevation = 8.dp,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(
                        horizontal = 12.dp,
                        vertical = if (notice != null) 76.dp else 12.dp,
                    )
                    .fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Block,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (card.tabId != null) {
                                "Open in new tab?"
                            } else {
                                "Popup blocked"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { session.ignorePopupCard() },
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Ignore",
                            )
                        }
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(40.dp).background(
                                MaterialTheme.colorScheme.surfaceContainerHigh,
                                CircleShape,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                card.host.firstOrNull()
                                    ?.uppercase() ?: "?",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                card.host.ifBlank { "This site" },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (card.loading) {
                                Text(
                                    if (card.waitingForeground) {
                                        "Loading… opens when ready"
                                    } else {
                                        "Loading in background…"
                                    },
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    color = MaterialTheme
                                        .colorScheme
                                        .onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(
                            onClick = { session.openPopupCard() },
                            enabled = card.tabId != null ||
                                card.url.isNotBlank(),
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = "Open in foreground",
                            )
                        }
                        Box {
                            var showPopupGearMenu by remember(
                                card.at, card.sourceHost,
                            ) { mutableStateOf(false) }
                            IconButton(
                                onClick = {
                                    showPopupGearMenu = true
                                },
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription =
                                        "Pop-up settings",
                                )
                            }
                            DropdownMenu(
                                expanded = showPopupGearMenu,
                                onDismissRequest = {
                                    showPopupGearMenu = false
                                },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                "Always allow " +
                                                    "pop-ups from " +
                                                    "this site",
                                            )
                                            Text(
                                                card.sourceHost
                                                    .ifBlank {
                                                        card.host
                                                    },
                                                style = MaterialTheme
                                                    .typography
                                                    .bodySmall,
                                                color = MaterialTheme
                                                    .colorScheme
                                                    .onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = {
                                        showPopupGearMenu = false
                                        session
                                            .alwaysAllowPopupsFromCard()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (editingAddress && !overlaysHiddenForScreenshot) {
        Box(
            Modifier.fillMaxSize()
                .background(
                    MaterialTheme.colorScheme.scrim
                        .copy(alpha = 0.25f),
                )
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null,
                ) {
                    editingAddress = false
                    keyboard?.hide()
                },
        )
        val draft = addressDraft.text.trim()
        val suggestions = remember(draft, tabs, libraryTick) {
            if (draft.isBlank()) {
                emptyList()
            } else {
                val store = session.store
                val fromHistory = store?.searchHistory(draft)
                    .orEmpty()
                    .map {
                        AddressSuggestion(
                            it.title.ifBlank { it.url },
                            it.url, "History",
                        )
                    }
                val fromBookmarks = store?.bookmarks().orEmpty()
                    .filter {
                        it.title.contains(
                            draft, ignoreCase = true,
                        ) || it.url.contains(
                            draft, ignoreCase = true,
                        )
                    }
                    .map {
                        AddressSuggestion(
                            it.title.ifBlank { it.url },
                            it.url, "Bookmark",
                        )
                    }
                val fromTabs = tabs
                    .filter {
                        it.url.isNotBlank() && (
                            it.title.contains(
                                draft, ignoreCase = true,
                            ) || it.url.contains(
                                draft, ignoreCase = true,
                            )
                            )
                    }
                    .map {
                        AddressSuggestion(it.name, it.url, "Open tab")
                    }
                (fromBookmarks + fromHistory + fromTabs)
                    .distinctBy { it.url }
                    .filter { it.url != currentUrl }
                    .take(6)
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
                .align(Alignment.TopCenter),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                val copied = remember(editingAddress) {
                    runCatching { clipboard.getText()?.text }
                        .getOrNull()?.trim()
                        ?.takeIf { it.isNotBlank() }
                }
                var copiedRevealed by remember(editingAddress) {
                    mutableStateOf(false)
                }
                if (copied != null) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { goTo(copied) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (copiedRevealed) copied else "Copied text",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { copiedRevealed = !copiedRevealed },
                        ) {
                            Icon(
                                if (copiedRevealed) {
                                    Icons.Default.VisibilityOff
                                } else {
                                    Icons.Default.Visibility
                                },
                                contentDescription = if (copiedRevealed) {
                                    "Hide copied text"
                                } else {
                                    "Show copied text"
                                },
                            )
                        }
                        Icon(
                            Icons.Default.NorthWest,
                            contentDescription = "Paste and go",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    HorizontalDivider()
                }
                Column(
                    Modifier.fillMaxWidth()
                        .padding(
                            horizontal = 12.dp, vertical = 10.dp,
                        ),
                ) {
                    Text(
                        "Shortcuts",
                        style = MaterialTheme.typography
                            .titleSmall,
                    )
                    Spacer(Modifier.height(8.dp))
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
                            editingAddress = false
                            keyboard?.hide()
                            shortcutDraft =
                                ShortcutDraft(null, "", "")
                        },
                        onLongPress = {
                            shortcutMenuFor = it
                        },
                    )
                }
                HorizontalDivider()
                if (currentUrl.isNotBlank() &&
                    currentUrl != "about:blank"
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                editingAddress = false
                                keyboard?.hide()
                            }
                            .padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        verticalAlignment =
                            Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.OpenInBrowser,
                            contentDescription = "Current page",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                currentTitle ?: currentUrl,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography
                                    .bodyMedium,
                            )
                            Text(
                                currentUrl,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography
                                    .bodySmall,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider()
                }
                if (draft.isNotBlank() && draft != currentUrl) {
                    val openUrl = AddressInput.forcedAddressUrl(draft)
                    val likelyAddress = AddressInput.isLikelyAddress(draft) ||
                        draft.startsWith("http://", true) ||
                        draft.startsWith("https://", true)
                    val actions = buildList {
                        if (openUrl != null && likelyAddress) add(true)
                        add(false)
                        if (openUrl != null && !likelyAddress) add(true)
                    }
                    actions.forEach { isOpen ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    if (isOpen && openUrl != null) {
                                        goTo(openUrl)
                                    } else {
                                        goTo(
                                            browserSettings.searchEngine
                                                .searchUrl(draft),
                                        )
                                    }
                                }
                                .padding(
                                    horizontal = 16.dp,
                                    vertical = 12.dp,
                                ),
                            verticalAlignment =
                                Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (isOpen) {
                                    Icons.Default.OpenInBrowser
                                } else {
                                    Icons.Default.Search
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (isOpen) {
                                    "Open $draft"
                                } else {
                                    "Search for \u201c$draft\u201d"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography
                                    .bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                suggestions.forEach { suggestion ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { goTo(suggestion.url) }
                            .padding(
                                horizontal = 16.dp,
                                vertical = 10.dp,
                            ),
                        verticalAlignment =
                            Alignment.CenterVertically,
                    ) {
                        Icon(
                            when (suggestion.kind) {
                                "Bookmark" -> Icons.Default.Star
                                "Open tab" ->
                                    Icons.Default.OpenInBrowser
                                else -> Icons.Default.History
                            },
                            contentDescription = suggestion.kind,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                suggestion.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography
                                    .bodyMedium,
                            )
                            Text(
                                suggestion.url,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography
                                    .bodySmall,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
    Column(
        Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        motionRecording?.takeIf { !overlaysHiddenForScreenshot }
            ?.let { recording ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(24.dp),
                    shadowElevation = 4.dp,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Row(
                        Modifier.padding(
                            start = 14.dp, end = 6.dp,
                            top = 4.dp, bottom = 4.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(10.dp).background(
                                MaterialTheme.colorScheme.error,
                                CircleShape,
                            ),
                        )
                        Text(
                            recording.profile?.let {
                                "Recording · ${it.effectiveSegments().size} segment(s) captured"
                            } ?: "Recording · do the whole manipulation",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = {
                            pendingRecording =
                                session.stopMotionRecording()
                        }) {
                            Icon(
                                Icons.Default.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Stop")
                        }
                    }
                }
            }
    }
}
