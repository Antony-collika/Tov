package com.example.byokchat.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.byokchat.AppContainer
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.cancelDownload
import com.example.byokchat.browser.clearFinishedDownloads
import com.example.byokchat.browser.downloadFolder
import com.example.byokchat.browser.downloadFromLongPress
import com.example.byokchat.browser.removeDownloadRecord
import com.example.byokchat.browser.retryDownload
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.LongPressAction
import com.example.byokchat.browser.LongPressMenu
import com.example.byokchat.browser.LongPressTarget
import com.example.byokchat.browser.MotionRecording
import com.example.byokchat.browser.MotionScripts
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.browser.ShortcutAddResult
import com.example.byokchat.browser.ShortcutEditResult
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.TabMode
import com.example.byokchat.container
import kotlinx.coroutines.launch
import java.util.UUID
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.clearBrowsingData
import com.example.byokchat.browser.exitFullscreen
import com.example.byokchat.browser.refreshAutoRunScripts
import com.example.byokchat.browser.stop
import com.example.byokchat.browser.handBack
import com.example.byokchat.browser.openUserTab
import com.example.byokchat.browser.answerLiveTabTakeaway
import com.example.byokchat.browser.LiveTabTakeawayKind

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserBriefSheet(
    keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
    messageTextState: MutableState<String>,
    showBriefSheetState: MutableState<Boolean>,
    sendMessage: (String) -> Unit,
    recipientName: String? = null,
) {
    var messageText by messageTextState
    var showBriefSheet by showBriefSheetState
        if (showBriefSheet) {
            ModalBottomSheet(
                onDismissRequest = { showBriefSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .navigationBarsPadding().imePadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = messageText,
                        onValueChange = { messageText = it },
                        placeholder = {
                            Text(
                                if (recipientName != null) {
                                    "Tell $recipientName what to do " +
                                        "with this page"
                                } else {
                                    "Tell Main what to do with this page"
                                },
                            )
                        },
                        minLines = 3,
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Send,
                        ),
                        keyboardActions = KeyboardActions(onSend = {
                            sendMessage(messageText)
                            messageText = ""
                            showBriefSheet = false
                            keyboard?.hide()
                        }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 16.dp),
                    ) {
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                sendMessage(messageText)
                                messageText = ""
                                showBriefSheet = false
                                keyboard?.hide()
                            },
                            enabled = messageText.isNotBlank(),
                        ) { Text("Send") }
                    }
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserStopConfirmDialog(
    container: AppContainer,
    session: com.example.byokchat.browser.BrowserSession,
    resolvedCidState: MutableState<String?>,
    generatingCidsState: State<Set<String>>,
    activeSubsState: State<Map<com.example.byokchat.chat.SubRunKey, com.example.byokchat.chat.ActiveSubRun>>,
    agentStatusMode: AgentStatusMode,
    showStopConfirmState: MutableState<Boolean>,
) {
    var resolvedCid by resolvedCidState
    val generatingCids by generatingCidsState
    val activeSubs by activeSubsState
    var showStopConfirm by showStopConfirmState
        if (showStopConfirm) {
            PermissionDialogShell(
                dismissible = true,
                onDismiss = { showStopConfirm = false },
                footer = {
                    PermissionDecisionButtons(
                        denyLabel = "Keep going",
                        allowLabel = "Stop",
                        onDeny = { showStopConfirm = false },
                        onAllow = {
                            showStopConfirm = false
                            if (agentStatusMode == AgentStatusMode.WORKING_WEB) {
                                session.stop()
                            } else {
                                val cid = resolvedCid
                                val resolvedRunning = cid != null &&
                                    (cid in generatingCids ||
                                        activeSubs.keys.any {
                                            it.conversationId == cid
                                        })
                                val targets = if (resolvedRunning) {
                                    setOf(cid!!)
                                } else {
                                    generatingCids +
                                        activeSubs.keys.map { it.conversationId }
                                }
                                targets.forEach { target ->
                                    if (target in generatingCids) {
                                        container.engine.stop(target)
                                    }
                                    activeSubs.keys
                                        .filter { it.conversationId == target }
                                        .forEach { key ->
                                            container.subRunner.stopSub(
                                                key.conversationId, key.agentId,
                                            )
                                        }
                                }
                            }
                        },
                        allowDanger = true,
                        denyDanger = false,
                    )
                },
            ) {
                PermissionDialogHeader(
                    title = if (
                        agentStatusMode ==
                        AgentStatusMode.WORKING_WEB
                    ) {
                        "Stop the browsing task?"
                    } else {
                        "Stop the agent?"
                    },
                )
                PermissionText(
                    if (
                        agentStatusMode ==
                        AgentStatusMode.WORKING_WEB
                    ) {
                        "The page stays open."
                    } else {
                        "It is not using the browser right now."
                    },
                    PermissionTokens.bodySmall,
                )
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserHandbackDialog(
    container: AppContainer,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    currentUrl: String,
    resolvedCidState: MutableState<String?>,
    lastSentAtState: MutableState<Long>,
    showHandbackState: MutableState<Boolean>,
    handbackNoteState: MutableState<String>,
    handbackStateState: MutableState<HandbackState?>,
) {
    var resolvedCid by resolvedCidState
    var lastSentAt by lastSentAtState
    var showHandback by showHandbackState
    var handbackNote by handbackNoteState
    var handbackState by handbackStateState
    val pause by session.takeoverPauseFlow
        .collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
        if (showHandback) {
            val recipientName = pause?.agentName
                ?: session.liveBrowserTask.value?.agentName
                ?: "the agent"
            PermissionDialogShell(
                dismissible = true,
                onDismiss = { showHandback = false },
                footer = {
                    PermissionDecisionButtons(
                        denyLabel = "Cancel",
                        allowLabel = "Hand back",
                        onDeny = { showHandback = false },
                        onAllow = {
                        val note = handbackNote.trim()
                        val pauseAtSend = pause
                        showHandback = false
                        handbackNote = ""
                        scope.launch {
                            var order: com.example.byokchat.browser
                                .DirectBrowserOrder? = null
                            if (note.isNotEmpty()) {
                                order = routeDirectBrowserOrder(
                                    container = container,
                                    tabId = pauseAtSend?.tabId
                                        ?: session.liveBrowserTask
                                            .value?.tabId,
                                    kind = com.example.byokchat.browser
                                        .DirectOrderKind.HAND_BACK,
                                    userText = note,
                                    pageUrl = currentUrl,
                                    expectedRunKey = pauseAtSend?.runKey,
                                )
                            }
                            handbackState = session.handBack()
                            if (note.isNotEmpty()) {
                                if (order != null) {
                                    resolvedCid = order.conversationId
                                    lastSentAt =
                                        System.currentTimeMillis()
                                } else {
                                    browserToast(
                                        context,
                                        "Your note was not delivered: " +
                                            "that browsing task is no " +
                                            "longer running.",
                                    )
                                }
                            }
                        }
                        },
                        denyDanger = false,
                    )
                },
            ) {
                PermissionDialogHeader(
                    title = "Hand back to $recipientName?",
                )
                PermissionTextField(
                    value = handbackNote,
                    onValueChange = { handbackNote = it },
                    label = "Note (optional)",
                    placeholder = "Tell $recipientName what " +
                        "to do — for example, what got in " +
                        "the way",
                    minLines = 2,
                )
            }
        }
}

@Composable
internal fun BoxScope.BrowserLiveTabTakeawayDialog(
    session: com.example.byokchat.browser.BrowserSession,
    onKeepTask: () -> Unit,
) {
    val ask by session.liveTabTakeawayAsk.collectAsState()
    ask?.let { current ->
        PermissionDialogShell(
            dismissible = true,
            onDismiss = {
                session.answerLiveTabTakeaway(false)
                onKeepTask()
            },
            footer = {
                PermissionDecisionButtons(
                    denyLabel = "Keep task",
                    allowLabel = "Stop task",
                    onDeny = {
                        session.answerLiveTabTakeaway(false)
                        onKeepTask()
                    },
                    onAllow = {
                        session.answerLiveTabTakeaway(true)
                    },
                    allowDanger = true,
                    denyDanger = false,
                )
            },
        ) {
            PermissionDialogHeader(title = "Stop current task?")
            PermissionContextRows(
                listOf(
                    PermissionContextRowData(
                        "Agent task",
                        "${current.agentName} is using this " +
                            "tab for session " +
                            BrowserUiText.sessionTurnLabel(
                                current.sessionTitle,
                                current.turnNo,
                            ),
                    ),
                    PermissionContextRowData(
                        "If you allow",
                        if (current.kind ==
                            LiveTabTakeawayKind.CLOSE_TAB
                        ) {
                            "Closing this tab will stop " +
                                "that task."
                        } else {
                            "Changing this tab's mode will " +
                                "stop that task."
                        },
                    ),
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserDownloadsOverlay(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    downloadsState: State<List<com.example.byokchat.browser.DownloadEntry>>,
    downloadProgressState: State<Map<String, com.example.byokchat.browser.DownloadProgress>>,
    showDownloadsSheetState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
    downloadFolderTickState: MutableState<Int>,
    chooseDownloadFolder: (DownloadOwner) -> Unit,
) {
    val downloads by downloadsState
    val downloadProgress by downloadProgressState
    var showDownloadsSheet by showDownloadsSheetState
    var libraryTick by libraryTickState
    var downloadFolderTick by downloadFolderTickState
        if (showDownloadsSheet) {
            val currentFolder = remember(libraryTick, downloadFolderTick) {
                session.downloadFolder()
            }
            DownloadsSheet(
                downloads = downloads,
                progress = downloadProgress,
                folderPath = currentFolder?.relativePath,
                onDismiss = { showDownloadsSheet = false },
                onChooseFolder = { chooseDownloadFolder(DownloadOwner.USER) },
                onCancel = { entry ->
                    if (!session.cancelDownload(entry.id)) {
                        browserToast(context, "That download is no longer running.")
                    }
                },
                onRetry = { entry ->
                    if (!session.retryDownload(entry.id)) {
                        browserToast(
                            context,
                            "This download cannot be retried here. " +
                                "Download it again from the page.",
                        )
                    }
                },
                onRemove = { entry ->
                    if (session.removeDownloadRecord(entry.id)) {
                        browserToast(context, "Removed from the list. The file stays on your device.")
                    }
                },
                onClearFinished = {
                    session.clearFinishedDownloads()
                    browserToast(context, "Finished downloads cleared. The files stay on your device.")
                },
            )
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserUserScriptsOverlay(
    session: com.example.byokchat.browser.BrowserSession,
    showUserScriptsSheetState: MutableState<Boolean>,
) {
    var showUserScriptsSheet by showUserScriptsSheetState
        if (showUserScriptsSheet) {
            session.store?.let { store ->
                UserScriptsSheet(
                    store = store,
                    onDismiss = {
                        showUserScriptsSheet = false
                        session.refreshAutoRunScripts(stopCurrentRuns = true)
                    },
                )
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserPendingRecordingSheet(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    pendingRecordingState: MutableState<MotionRecording?>,
    libraryTickState: MutableState<Int>,
) {
    var pendingRecording by pendingRecordingState
    var libraryTick by libraryTickState
        pendingRecording?.let { recording ->
            val store = session.store
            if (store == null) {
                LaunchedEffect(recording) {
                    browserToast(context, "Saved scripts are not available here, so the recording was discarded.")
                    pendingRecording = null
                }
            } else {
                ModalBottomSheet(
                    onDismissRequest = {
                        pendingRecording = null
                        browserToast(context, "Recording discarded.")
                    },
                    sheetState = rememberModalBottomSheetState(
                        skipPartiallyExpanded = true,
                    ),
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .navigationBarsPadding().imePadding()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val profile = recording.profile
                        if (profile == null) {
                            Text(
                                "Nothing was captured. Cancel and record " +
                                    "again: do the whole manipulation on " +
                                    "the page, then tap Stop.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = { pendingRecording = null }) {
                                Text("Cancel")
                            }
                        } else {
                            Text(
                                "Captured ${profile.effectiveSegments().size} touch " +
                                    "segment(s), ${profile.durationMs} ms. It replays " +
                                    "exactly as recorded; the agent only chooses " +
                                    "the start coordinate.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val host = AddressInput.hostOf(recording.startUrl)
                                .removePrefix("www.")
                            val initial = remember(recording) {
                                UserScript(
                                    id = "",
                                    name = MotionScripts.uniqueName(
                                        MotionScripts.suggestedName(profile, host),
                                        store.list().map { it.name },
                                    ),
                                    description =
                                        MotionScripts.suggestedDescription(profile),
                                    code = MotionScripts.encode(profile),
                                    params = MotionScripts.defaultParams(profile.gesture),
                                    sites = UserScripts.normalizeSites(listOf(host)),
                                    enabled = true,
                                    kind = MotionScripts.KIND_MOTION,
                                )
                            }
                            key("motion-${recording.startedAtMs}") {
                                UserScriptForm(
                                    title = "Save recorded motion",
                                    saveLabel = "Save",
                                    fullScreen = false,
                                    initial = initial,
                                    onCancel = {
                                        pendingRecording = null
                                        browserToast(context, "Recording discarded.")
                                    },
                                    onSave = { draft, enabled, _, _ ->
                                        val (script, cause) =
                                            UserScripts.buildManualScript(
                                                draft = draft,
                                                existingNames =
                                                    store.list().map { it.name },
                                                enabled = enabled,
                                                id = UUID.randomUUID().toString(),
                                                createdAt = System.currentTimeMillis(),
                                            )
                                        if (script == null) {
                                            cause
                                        } else {
                                            store.upsert(script)
                                            pendingRecording = null
                                            libraryTick++
                                            browserToast(
                                                context,
                                                "Saved motion \"${script.name}\". " +
                                                    "The agent can run it on " +
                                                    "${script.scopeSummary()}.",
                                            )
                                            null
                                        }
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserClearDataDialog(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    bookmarkTickState: MutableState<Int>,
    showClearDataDialogState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
) {
    var bookmarkTick by bookmarkTickState
    var showClearDataDialog by showClearDataDialogState
    var libraryTick by libraryTickState
        if (showClearDataDialog) {
            var clearHistory by remember { mutableStateOf(true) }
            var clearCookies by remember { mutableStateOf(false) }
            var clearCache by remember { mutableStateOf(false) }
            var clearPermissions by remember { mutableStateOf(false) }
            var clearDownloads by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showClearDataDialog = false },
                title = { Text("Clear browsing data for all sites") },
                text = {
                    Column {
                        Text(
                            "This clears data for every site, not only " +
                                "the page you are viewing. Passwords, " +
                                "bookmarks and downloaded files stay.",
                        )
                        Row(
                            Modifier.fillMaxWidth().clickable { clearHistory = !clearHistory },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = clearHistory, onCheckedChange = { clearHistory = it })
                            Text("History")
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { clearCookies = !clearCookies },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = clearCookies, onCheckedChange = { clearCookies = it })
                            Text("Cookies and site data")
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { clearCache = !clearCache },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = clearCache, onCheckedChange = { clearCache = it })
                            Text("Saved page files (cache)")
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { clearPermissions = !clearPermissions },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = clearPermissions,
                                onCheckedChange = { clearPermissions = it },
                            )
                            Text("Site permissions")
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { clearDownloads = !clearDownloads },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = clearDownloads,
                                onCheckedChange = { clearDownloads = it },
                            )
                            Text("Downloads list")
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            session.clearBrowsingData(
                                history = clearHistory,
                                cookiesAndSiteData = clearCookies,
                                cache = clearCache,
                                sitePermissions = clearPermissions,
                                downloadsList = clearDownloads,
                            )
                            libraryTick++
                            bookmarkTick++
                            showClearDataDialog = false
                            browserToast(context, "Browsing data cleared")
                        },
                        enabled = clearHistory || clearCookies || clearCache ||
                            clearPermissions || clearDownloads,
                    ) { Text("Clear") }
                },
                dismissButton = {
                    TextButton(onClick = { showClearDataDialog = false }) { Text("Cancel") }
                },
            )
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserShortcutEditorOverlay(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    shortcutTickState: MutableState<Int>,
    shortcutDraftState: MutableState<ShortcutDraft?>,
) {
    var libraryTick by libraryTickState
    var shortcutTick by shortcutTickState
    var shortcutDraft by shortcutDraftState
        shortcutDraft?.let { draft ->
            ShortcutEditorSheet(
                draft = draft,
                bookmarks = remember(libraryTick, shortcutTick) {
                    session.store?.bookmarks().orEmpty()
                },
                history = remember(libraryTick, shortcutTick) {
                    session.store?.history().orEmpty()
                },
                duplicateOf = { url -> session.store?.shortcutForUrl(url) },
                onDismiss = { shortcutDraft = null },
                onSave = { name, url ->
                    val store = session.store
                    if (store == null) {
                        browserToast(context, "Shortcuts are not available.")
                    } else if (draft.id == null) {
                        when (store.addShortcut(name, url)) {
                            ShortcutAddResult.ADDED ->
                                browserToast(context, "Shortcut added")
                            ShortcutAddResult.UPDATED_EXISTING ->
                                browserToast(context, "Shortcut updated")
                            ShortcutAddResult.INVALID ->
                                browserToast(context, "Enter a web address, like example.com")
                        }
                    } else {
                        when (store.editShortcut(draft.id, name, url)) {
                            ShortcutEditResult.UPDATED ->
                                browserToast(context, "Shortcut saved")
                            ShortcutEditResult.MERGED_DUPLICATE ->
                                browserToast(
                                    context,
                                    "Saved. The duplicate shortcut was removed.",
                                )
                            ShortcutEditResult.NOT_FOUND ->
                                browserToast(context, "That shortcut is gone.")
                            ShortcutEditResult.INVALID ->
                                browserToast(context, "Enter a web address, like example.com")
                        }
                    }
                    shortcutTick++
                    shortcutDraft = null
                },
            )
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserShortcutMenuOverlay(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    shortcutTickState: MutableState<Int>,
    shortcutDraftState: MutableState<ShortcutDraft?>,
    shortcutMenuForState: MutableState<ShortcutEntry?>,
    shortcuts: List<ShortcutEntry>,
) {
    var shortcutTick by shortcutTickState
    var shortcutDraft by shortcutDraftState
    var shortcutMenuFor by shortcutMenuForState
        shortcutMenuFor?.let { entry ->
            val index = shortcuts.indexOfFirst { it.id == entry.id }
            AlertDialog(
                onDismissRequest = { shortcutMenuFor = null },
                title = { Text(entry.name, maxLines = 1) },
                text = {
                    Column {
                        Text(
                            AddressInput.hostOf(entry.url).ifBlank { entry.url },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            onClick = {
                                shortcutMenuFor = null
                                shortcutDraft = ShortcutDraft(
                                    entry.id, entry.name, entry.url,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Edit", modifier = Modifier.fillMaxWidth()) }
                        TextButton(
                            onClick = {
                                session.store?.moveShortcut(entry.id, -1)
                                shortcutTick++
                                shortcutMenuFor = null
                            },
                            enabled = index > 0,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "Move earlier",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        TextButton(
                            onClick = {
                                session.store?.moveShortcut(entry.id, 1)
                                shortcutTick++
                                shortcutMenuFor = null
                            },
                            enabled = index in 0 until shortcuts.lastIndex,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "Move later",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        TextButton(
                            onClick = {
                                session.store?.removeShortcut(entry.id)
                                shortcutTick++
                                shortcutMenuFor = null
                                browserToast(context, "Shortcut deleted")
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "Delete",
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { shortcutMenuFor = null }) {
                        Text("Cancel")
                    }
                },
            )
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserLongPressSheet(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    activeTab: com.example.byokchat.browser.TabInfo?,
    activeMode: TabMode,
    bookmarkTickState: MutableState<Int>,
    longPressLinkState: MutableState<LongPressTarget?>,
    goTo: (String) -> Unit,
) {
    var bookmarkTick by bookmarkTickState
    var longPressLink by longPressLinkState
        longPressLink?.let { target ->
            val link = target.linkUrl
            val image = target.imageUrl
            ModalBottomSheet(
                onDismissRequest = { longPressLink = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                        .navigationBarsPadding().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        listOfNotNull(link, image).distinct().joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val actions = LongPressMenu.actions(
                        target,
                        allowBookmark = activeMode != TabMode.INCOGNITO,
                    )
                    actions.forEachIndexed { index, action ->
                        if (action == LongPressAction.OPEN_IMAGE && index > 0) {
                            HorizontalDivider()
                        }
                        TextButton(
                            onClick = {
                                longPressLink = null
                                when (action) {
                                    LongPressAction.OPEN_LINK -> link?.let { goTo(it) }
                                    LongPressAction.OPEN_LINK_NEW_TAB -> link?.let {
                                        scope.launch {
                                            session.openUserTab(
                                                activeMode, it, activeTab?.id,
                                            )
                                        }
                                    }
                                    LongPressAction.DOWNLOAD_LINK ->
                                        link?.let { session.downloadFromLongPress(it) }
                                    LongPressAction.BOOKMARK_LINK -> link?.let {
                                        session.store?.addBookmark(
                                            it,
                                            target.linkText.ifBlank { AddressInput.hostOf(it) },
                                        )
                                        bookmarkTick++
                                        browserToast(context, "Bookmark saved")
                                    }
                                    LongPressAction.COPY_LINK_ADDRESS -> link?.let {
                                        clipboard.setText(AnnotatedString(it))
                                        browserToast(context, "Link copied")
                                    }
                                    LongPressAction.COPY_LINK_TEXT -> {
                                        clipboard.setText(AnnotatedString(target.linkText))
                                        browserToast(context, "Link text copied")
                                    }
                                    LongPressAction.SHARE_LINK -> link?.let {
                                        shareLink(context, it, target.linkText.ifBlank { null })
                                    }
                                    LongPressAction.OPEN_IMAGE -> image?.let { goTo(it) }
                                    LongPressAction.OPEN_IMAGE_NEW_TAB -> image?.let {
                                        scope.launch {
                                            session.openUserTab(
                                                activeMode, it, activeTab?.id,
                                            )
                                        }
                                    }
                                    LongPressAction.DOWNLOAD_IMAGE ->
                                        image?.let { session.downloadFromLongPress(it) }
                                    LongPressAction.COPY_IMAGE_ADDRESS -> image?.let {
                                        clipboard.setText(AnnotatedString(it))
                                        browserToast(context, "Image address copied")
                                    }
                                    LongPressAction.SHARE_IMAGE ->
                                        image?.let { shareLink(context, it, null) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(action.label, modifier = Modifier.fillMaxWidth()) }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserFullscreenOverlay(
    session: com.example.byokchat.browser.BrowserSession,
    overlaysHiddenForScreenshotState: State<Boolean>,
    fullscreenViewState: State<View?>,
) {
    val overlaysHiddenForScreenshot by overlaysHiddenForScreenshotState
    val fullscreenView by fullscreenViewState
        fullscreenView?.let { view ->
            Surface(
                color = MaterialTheme.colorScheme.scrim,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize()) {
                    key(view) {
                        AndroidView(
                            factory = {
                                (view.parent as? ViewGroup)?.removeView(view)
                                view
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (!overlaysHiddenForScreenshot) IconButton(
                        onClick = { session.exitFullscreen() },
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
        }
}
