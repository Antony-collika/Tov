package com.example.byokchat.ui

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.ClearCategory
import com.example.byokchat.browser.clearSiteData
import com.example.byokchat.browser.refreshViewedTabFromLive
import com.example.byokchat.AppContainer
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.SearchEngine
import com.example.byokchat.browser.TabMode
import com.example.byokchat.container
import kotlinx.coroutines.launch
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.reopenAfterStop
import com.example.byokchat.browser.takeOver
import com.example.byokchat.browser.getText
import com.example.byokchat.browser.setTabMode
import com.example.byokchat.browser.switchTabByUser

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BrowserTopBar(
    onOpenChat: () -> Unit,
    context: Context,
    container: AppContainer,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    ownershipState: State<BrowserOwnership>,
    tabsState: State<List<com.example.byokchat.browser.TabInfo>>,
    taskActiveState: State<Boolean>,
    takeoverActiveState: State<Boolean>,
    takeoverRemainingState: State<Int>,
    takeoverExpiredState: State<Boolean>,
    activeTab: com.example.byokchat.browser.TabInfo?,
    currentUrl: String,
    currentTitle: String?,
    activeMode: TabMode,
    anyApprovalWaiting: Boolean,
    browserSettingsState: MutableState<BrowserSettings>,
    editingAddressState: MutableState<Boolean>,
    addressDraftState: MutableState<TextFieldValue>,
    addressFocus: FocusRequester,
    resolvedCidState: MutableState<String?>,
    agentStatusMode: AgentStatusMode,
    idlePhraseState: State<String>,
    activeTool: com.example.byokchat.chat.ActiveToolStatus?,
    statusWordTickState: MutableState<Int>,
    narrationPop: com.example.byokchat.browser.BrowserNarrationGate.Pop?,
    narrationText: String?,
    showNarration: Boolean,
    showModeMenuState: MutableState<Boolean>,
    showAddressMenuState: MutableState<Boolean>,
    addressMenuClipboardState: MutableState<String?>,
    showTabsSheetState: MutableState<Boolean>,
    showStopConfirmState: MutableState<Boolean>,
    showHandbackState: MutableState<Boolean>,
    showBrowserSettingsState: MutableState<Boolean>,
    settingsPageState: MutableState<BrowserSettingsPage>,
    showClearDataDialogState: MutableState<Boolean>,
    goTo: (String) -> Unit,
    startEditingAddress: () -> Unit,
) {
    val ownership by ownershipState
    val tabs by tabsState
    val taskActive by taskActiveState
    val takeoverActive by takeoverActiveState
    val takeoverRemaining by takeoverRemainingState
    val takeoverExpired by takeoverExpiredState
    var browserSettings by browserSettingsState
    var editingAddress by editingAddressState
    var addressDraft by addressDraftState
    var resolvedCid by resolvedCidState
    val idlePhrase by idlePhraseState
    var statusWordTick by statusWordTickState
    var showModeMenu by showModeMenuState
    var showAddressMenu by showAddressMenuState
    var addressMenuClipboard by addressMenuClipboardState
    var showTabsSheet by showTabsSheetState
    var showStopConfirm by showStopConfirmState
    var showHandback by showHandbackState
    var showBrowserSettings by showBrowserSettingsState
    var settingsPage by settingsPageState
    var clearSiteHost by remember { mutableStateOf<String?>(null) }
    val topRowContainer = when (activeMode) {
        TabMode.INCOGNITO -> MaterialTheme.colorScheme.inverseSurface
        TabMode.AI_COLLAB -> Color.Transparent
        TabMode.USER -> MaterialTheme.colorScheme.surface
    }
    val topRowContent = when (activeMode) {
        TabMode.INCOGNITO -> MaterialTheme.colorScheme.inverseOnSurface
        TabMode.AI_COLLAB -> MaterialTheme.colorScheme.onPrimary
        TabMode.USER -> MaterialTheme.colorScheme.onSurface
    }
    val statusRowContent = when (activeMode) {
        TabMode.INCOGNITO -> MaterialTheme.colorScheme.inverseOnSurface
        TabMode.AI_COLLAB -> MaterialTheme.colorScheme.onPrimaryContainer
        TabMode.USER -> MaterialTheme.colorScheme.onSurface
    }
    val topBlockModifier = if (activeMode == TabMode.AI_COLLAB) {
        Modifier.background(
            Brush.linearGradient(
                listOf(
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.primaryContainer,
                ),
            ),
        )
    } else {
        Modifier.background(topRowContainer)
    }
    Box {
    Column(topBlockModifier) {
        Surface(color = Color.Transparent, contentColor = topRowContent) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding()
                    .height(48.dp).padding(horizontal = 4.dp)
                    .browserSwipe(enabled = !editingAddress) { swipe ->
                        when (swipe) {
                            BrowserSwipe.DOWN -> showTabsSheet = true
                            BrowserSwipe.LEFT, BrowserSwipe.RIGHT -> {
                                val target = BrowserGestures
                                    .adjacentTabId(
                                        tabs.map { it.id },
                                        activeTab?.id,
                                        swipe,
                                    )
                                if (target != null) {
                                    scope.launch {
                                        session.switchTabByUser(target)
                                    }
                                }
                            }
                            BrowserSwipe.UP -> Unit
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (editingAddress) {
                    Box(
                        Modifier.size(28.dp)
                            .background(
                                MaterialTheme.colorScheme.surface,
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (browserSettings.searchEngine ==
                                com.example.byokchat.browser.SearchEngine.GOOGLE
                            ) "G" else "D",
                            fontWeight = FontWeight.Bold,
                            color = if (browserSettings.searchEngine ==
                                com.example.byokchat.browser.SearchEngine.GOOGLE
                            ) Color(0xFF4285F4) else Color(0xFFDE5833),
                        )
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (addressDraft.text.isEmpty()) {
                            Text(
                                "Search or enter a web address",
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = topRowContent.copy(alpha = 0.6f),
                            )
                        }
                        BasicTextField(
                            value = addressDraft,
                            onValueChange = { addressDraft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = topRowContent,
                                fontSize = 16.sp,
                            ),
                            cursorBrush = SolidColor(
                                MaterialTheme.colorScheme.primary,
                            ),
                            keyboardOptions = KeyboardOptions(
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { goTo(addressDraft.text) },
                            ),
                            modifier = Modifier.fillMaxWidth()
                                .focusRequester(addressFocus),
                        )
                    }
                    if (addressDraft.text.isNotEmpty()) {
                        IconButton(
                            onClick = { addressDraft = TextFieldValue("") },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Cancel,
                                contentDescription = "Clear address",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                clipboard.setText(
                                    AnnotatedString(addressDraft.text),
                                )
                                browserToast(context, "Address copied")
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "Copy address",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                val text = addressDraft.text
                                val sel = addressDraft.selection
                                addressDraft = if (!sel.collapsed) {
                                    TextFieldValue(
                                        text.removeRange(sel.min, sel.max),
                                        selection = TextRange(sel.min),
                                    )
                                } else if (sel.start > 0) {
                                    TextFieldValue(
                                        text.removeRange(sel.start - 1, sel.start),
                                        selection = TextRange(sel.start - 1),
                                    )
                                } else {
                                    addressDraft
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    Box {
                        IconButton(
                            onClick = { showModeMenu = true },
                            modifier = Modifier.size(40.dp),
                        ) {
                            ModeIcon(
                                activeMode,
                                contentDescription =
                                    "Tab mode: ${modeLabel(activeMode)}",
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = showModeMenu,
                            onDismissRequest = { showModeMenu = false },
                        ) {
                            listOf(
                                TabMode.USER,
                                TabMode.AI_COLLAB,
                                TabMode.INCOGNITO,
                            ).forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(modeLabel(mode)) },
                                    leadingIcon = {
                                        ModeIcon(
                                            mode,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    trailingIcon = if (mode == activeMode) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = "Current mode",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    enabled = mode != TabMode.INCOGNITO ||
                                        session.incognitoSupported,
                                    onClick = {
                                        showModeMenu = false
                                        val tabId = activeTab?.id
                                        if (tabId != null && mode != activeMode) {
                                            scope.launch {
                                                session.setTabMode(tabId, mode)
                                            }
                                        }
                                    },
                                )
                            }
                            if (!session.incognitoSupported) {
                                Text(
                                    "Incognito tabs are not available on this device.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 12.dp, vertical = 6.dp,
                                    ),
                                )
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).height(40.dp)
                            .clickable { startEditingAddress() },
                    ) {
                        Row(
                            Modifier.fillMaxSize()
                                .padding(start = 4.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box {
                                Box(
                                    Modifier.size(32.dp).clickable {
                                        session.refreshViewedTabFromLive()
                                        addressMenuClipboard =
                                            clipboard.getText()?.text?.trim()
                                                ?.takeIf { it.isNotEmpty() }
                                        showAddressMenu = true
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        currentUrl.startsWith("https://") ->
                                            Icon(
                                                Icons.Default.Lock,
                                                contentDescription =
                                                    "Secure connection. Address menu",
                                                modifier = Modifier.size(14.dp),
                                            )
                                        currentUrl.startsWith("http://") ->
                                            Icon(
                                                Icons.Default.Warning,
                                                contentDescription =
                                                    "Not secure. Address menu",
                                                tint = MaterialTheme
                                                    .colorScheme.error,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        else -> Icon(
                                            Icons.Default.Lock,
                                            contentDescription = "Address menu",
                                            tint = MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                                .copy(alpha = 0.5f),
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = showAddressMenu,
                                    onDismissRequest = {
                                        showAddressMenu = false
                                    },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Copy URL") },
                                        enabled = currentUrl.isNotBlank(),
                                        onClick = {
                                            showAddressMenu = false
                                            clipboard.setText(
                                                AnnotatedString(currentUrl),
                                            )
                                            browserToast(context, "URL copied")
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share URL") },
                                        enabled = currentUrl.isNotBlank(),
                                        onClick = {
                                            showAddressMenu = false
                                            shareLink(
                                                context, currentUrl,
                                                currentTitle,
                                            )
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Paste URL") },
                                        enabled = addressMenuClipboard != null,
                                        onClick = {
                                            showAddressMenu = false
                                            val clip = addressMenuClipboard
                                                ?: return@DropdownMenuItem
                                            addressDraft = TextFieldValue(
                                                clip,
                                                selection = TextRange(
                                                    clip.length, clip.length,
                                                ),
                                            )
                                            editingAddress = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Open copied URL") },
                                        enabled = addressMenuClipboard != null,
                                        onClick = {
                                            showAddressMenu = false
                                            addressMenuClipboard?.let { goTo(it) }
                                        },
                                    )
                                    val lockHost = AddressInput.hostOf(currentUrl)
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (lockHost.isBlank()) {
                                                    "Clear data for this site"
                                                } else {
                                                    "Clear data for $lockHost"
                                                },
                                            )
                                        },
                                        enabled = lockHost.isNotBlank() &&
                                            activeMode != TabMode.INCOGNITO &&
                                            (currentUrl.startsWith("https://") ||
                                                currentUrl.startsWith("http://")),
                                        onClick = {
                                            showAddressMenu = false
                                            clearSiteHost = lockHost
                                        },
                                    )
                                }
                            }
                            clearSiteHost?.let { host ->
                                AlertDialog(
                                    onDismissRequest = {
                                        clearSiteHost = null
                                    },
                                    title = { Text("Clear data for $host?") },
                                    text = {
                                        Text(
                                            "Cookies, site data and history " +
                                                "for $host and its subdomains " +
                                                "will be cleared. Other sites " +
                                                "are not affected. You may be " +
                                                "signed out of this site.",
                                        )
                                    },
                                    confirmButton = {
                                        Button(
                                            onClick = {
                                                session.clearSiteData(
                                                    listOf(host),
                                                    setOf(
                                                        ClearCategory.COOKIES,
                                                        ClearCategory.SITE_DATA,
                                                        ClearCategory.HISTORY,
                                                    ),
                                                )
                                                clearSiteHost = null
                                                browserToast(
                                                    context,
                                                    "Data cleared for $host",
                                                )
                                            },
                                        ) { Text("Clear") }
                                    },
                                    dismissButton = {
                                        TextButton(
                                            onClick = {
                                                clearSiteHost = null
                                            },
                                        ) { Text("Cancel") }
                                    },
                                )
                            }
                            val rowTitle = BrowserUiText.topRowTitle(
                                currentTitle, currentUrl,
                            )
                            Text(
                                rowTitle.ifBlank {
                                    "Search or enter a web address"
                                },
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (rowTitle.isBlank()) {
                                    MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier.size(36.dp)
                            .clickable { showTabsSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(22.dp)
                                .border(
                                    2.dp,
                                    topRowContent,
                                    RoundedCornerShape(4.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${tabs.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = topRowContent,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            settingsPage =
                                BrowserSettingsPage.ROOT
                            showBrowserSettings = true
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription =
                                "Browser settings",
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }
        Surface(color = Color.Transparent, contentColor = statusRowContent) {
            Row(
                Modifier.fillMaxWidth()
                    .height(BrowserUiText.STATUS_STRIP_HEIGHT_DP.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (agentStatusMode == AgentStatusMode.WORKING ||
                    agentStatusMode == AgentStatusMode.WORKING_WEB
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    when {
                        ownership == BrowserOwnership.Stopped ->
                            "Task stopped"
                        anyApprovalWaiting ||
                            activeTool?.phase ==
                            com.example.byokchat.chat.ActiveToolPhase.WAITING_APPROVAL ->
                            "Waiting for your approval"
                        taskActive && ownership ==
                            BrowserOwnership.CheckingChanges ->
                            "Checking what changed…"
                        agentStatusMode == AgentStatusMode.PAUSING ->
                            AgentStatus.wordAt(
                                agentStatusMode, statusWordTick,
                            ) + if (takeoverExpired) {
                                ""
                            } else {
                                " · " + BrowserUiText.formatCountdown(
                                    takeoverRemaining,
                                )
                            }
                        activeTool != null -> activeTool.phrase
                        agentStatusMode == AgentStatusMode.SLEEPING ->
                            idlePhrase
                        else -> AgentStatus.wordAt(
                            agentStatusMode, statusWordTick,
                        )
                    },
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (AgentStatus.stopVisible(agentStatusMode)) {
                    TextButton(
                        onClick = { showStopConfirm = true },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme
                                .colorScheme.error,
                        ),
                        modifier = Modifier
                            .width(BrowserUiText.STRIP_STOP_SLOT_DP.dp)
                            .height(32.dp),
                        contentPadding = PaddingValues(
                            horizontal = 8.dp, vertical = 0.dp,
                        ),
                    ) { Text("Stop", fontSize = 13.sp, maxLines = 1) }
                }
                when (BrowserUiText.stripDriveControl(
                    activeMode, ownership, takeoverExpired,
                    taskActive, takeoverActive,
                    activeTab?.isAgentActive == true,
                )) {
                    BrowserUiText.StripDriveControl.TAKE_OVER -> {
                        Button(
                            onClick = { session.takeOver() },
                            modifier = Modifier
                                .width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                .height(32.dp),
                            contentPadding = PaddingValues(
                                horizontal = 12.dp, vertical = 0.dp,
                            ),
                        ) { Text("Take over", fontSize = 13.sp, maxLines = 1) }
                    }
                    BrowserUiText.StripDriveControl.HAND_BACK -> {
                        Button(
                            onClick = { showHandback = true },
                            modifier = Modifier
                                .width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                .height(32.dp),
                            contentPadding = PaddingValues(
                                horizontal = 12.dp, vertical = 0.dp,
                            ),
                        ) { Text("Hand back", fontSize = 13.sp, maxLines = 1) }
                    }
                    BrowserUiText.StripDriveControl.REOPEN -> {
                        Button(
                            onClick = { session.reopenAfterStop() },
                            modifier = Modifier
                                .width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                .height(32.dp),
                            contentPadding = PaddingValues(
                                horizontal = 4.dp, vertical = 0.dp,
                            ),
                        ) { Text("Reopen session", fontSize = 13.sp, maxLines = 1) }
                    }
                    BrowserUiText.StripDriveControl.NONE -> Unit
                }
            }
        }
    }
    if (showNarration && narrationText != null && narrationPop != null) {
        val member = if (narrationPop.owner == "main") {
            defaultMembers().first { it.id == "main" }
        } else {
            subAgentMember(narrationPop.owner)
        }.copy(status = MemberStatus.WORKING)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            shadowElevation = 6.dp,
            modifier = Modifier.align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .fillMaxWidth()
                .heightIn(max = 80.dp)
                .swipeToDismissHeadsUp(narrationPop.key to narrationPop.at) {
                    resolvedCid?.let { cid ->
                        container.browserNarration.dismiss(
                            cid, narrationPop.key, narrationPop.at,
                        )
                    }
                }
                .clickable {
                    resolvedCid?.let { cid ->
                        container.browserNarration.dismiss(
                            cid, narrationPop.key, narrationPop.at,
                        )
                    }
                    onOpenChat()
                },
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MemberAvatar(member, size = 44.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        member.name,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        narrationText,
                        style = MaterialTheme.typography.bodyMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    }
}
