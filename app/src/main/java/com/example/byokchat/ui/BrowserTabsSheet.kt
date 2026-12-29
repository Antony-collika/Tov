package com.example.byokchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.AppContainer
import com.example.byokchat.R
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.TabGridPolicy
import com.example.byokchat.browser.TabMode
import com.example.byokchat.container
import kotlinx.coroutines.launch
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.lastClosedTab
import com.example.byokchat.browser.liveTaskForTab
import com.example.byokchat.browser.tabFavicon
import com.example.byokchat.browser.closeTabByUser
import com.example.byokchat.browser.openUserTab
import com.example.byokchat.browser.reopenClosedTab
import com.example.byokchat.browser.switchTabByUser

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserTabsSheet(
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    tabsState: State<List<com.example.byokchat.browser.TabInfo>>,
    showTabsSheetState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
) {
    val tabs by tabsState
    var showTabsSheet by showTabsSheetState
    var libraryTick by libraryTickState
        if (showTabsSheet) {
            var tabQuery by remember { mutableStateOf("") }
            var undoClosedUrl by remember { mutableStateOf<String?>(null) }
            BackHandler { showTabsSheet = false }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(
                    Modifier.fillMaxSize().statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Tabs",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            showTabsSheet = false
                            scope.launch { session.openUserTab(TabMode.USER) }
                        }) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = "New tab",
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                showTabsSheet = false
                                scope.launch {
                                    session.openUserTab(TabMode.INCOGNITO)
                                }
                            },
                            enabled = session.incognitoSupported,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_incognito),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Incognito", maxLines = 1)
                        }
                        IconButton(onClick = { showTabsSheet = false }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Close tab list",
                            )
                        }
                    }
                    if (!session.incognitoSupported) {
                        Text(
                            "Incognito tabs are not available on this device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tabQuery,
                        onValueChange = { tabQuery = it },
                        singleLine = true,
                        placeholder = { Text("Search your tabs") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null)
                        },
                        trailingIcon = if (tabQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { tabQuery = "" }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear search",
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    val shownTabs = TabGridPolicy.filterTabs(tabs, tabQuery)
                    if (shownTabs.isEmpty()) {
                        Text(
                            "No tabs match.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        items(shownTabs, key = { it.id }) { tab ->
                            val favicon = remember(tab.id, tab.url, libraryTick) {
                                session.tabFavicon(tab.id)
                                    ?: if (tab.mode == TabMode.INCOGNITO) {
                                        null
                                    } else {
                                        storedFavicon(session.store, tab.url)
                                    }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme
                                    .surfaceContainerLow,
                                shape = MaterialTheme.shapes.large,
                                border = if (tab.isActive) {
                                    BorderStroke(
                                        2.dp,
                                        MaterialTheme.colorScheme.primary,
                                    )
                                } else {
                                    BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        showTabsSheet = false
                                        scope.launch {
                                            session.switchTabByUser(tab.id)
                                        }
                                    },
                            ) {
                                Column(
                                    Modifier.padding(12.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                    ) {
                                        FaviconOrLetter(
                                            bitmap = favicon,
                                            label = tab.name,
                                            size = 36.dp,
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        ModeIcon(
                                            tab.mode,
                                            contentDescription =
                                                modeLabel(tab.mode),
                                            modifier = Modifier.size(18.dp),
                                            tint = if (tab.isActive) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            },
                                        )
                                        Spacer(Modifier.weight(1f))
                                        if (tab.loading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    val before =
                                                        session.lastClosedTab()
                                                    session.closeTabByUser(tab.id)
                                                    val after =
                                                        session.lastClosedTab()
                                                    undoClosedUrl =
                                                        if (after != null &&
                                                            after != before
                                                        ) {
                                                            after.url
                                                        } else {
                                                            null
                                                        }
                                                    libraryTick++
                                                }
                                            },
                                            modifier = Modifier.size(36.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = "Close tab",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        tab.name,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (tab.isActive) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        },
                                        style = MaterialTheme.typography
                                            .bodyMedium,
                                    )
                                    Text(
                                        AddressInput.hostOf(tab.url).ifBlank {
                                            if (tab.mode == TabMode.INCOGNITO) {
                                                "Incognito"
                                            } else {
                                                "New tab"
                                            }
                                        } + if (tab.discarded) {
                                            " · Paused to save memory"
                                        } else {
                                            ""
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    val closedTab = session.lastClosedTab()
                        ?.takeIf { it.url == undoClosedUrl }
                    if (closedTab != null) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            color = MaterialTheme.colorScheme
                                .surfaceContainerLow,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(
                                    horizontal = 12.dp, vertical = 4.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Closed " + closedTab.title.ifBlank {
                                        AddressInput.hostOf(closedTab.url)
                                            .ifBlank { closedTab.url }
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    scope.launch {
                                        session.reopenClosedTab(activate = false)
                                        undoClosedUrl = null
                                        libraryTick++
                                    }
                                }) { Text("Undo") }
                            }
                        }
                    }
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserBriefTargetSheet(
    container: AppContainer,
    scope: kotlinx.coroutines.CoroutineScope,
    resolvedCidState: MutableState<String?>,
    lastSentAtState: MutableState<Long>,
    selectingState: MutableState<Boolean>,
    briefTargetState: MutableState<BriefTarget?>,
    briefInputState: MutableState<String>,
    clearSelection: () -> Unit,
) {
    var resolvedCid by resolvedCidState
    var lastSentAt by lastSentAtState
    var selecting by selectingState
    var briefTarget by briefTargetState
    var briefInput by briefInputState
    val liveTask by container.browserSession.liveBrowserTask.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
        briefTarget?.let { target ->
            val recipient = liveTask?.let {
                container.browserSession.liveTaskForTab(target.tabId)
            }?.agentName
            ModalBottomSheet(
                onDismissRequest = { briefTarget = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .navigationBarsPadding().imePadding()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            target.preview,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    OutlinedTextField(
                        value = briefInput,
                        onValueChange = { briefInput = it },
                        placeholder = {
                            Text(
                                if (recipient != null) {
                                    "Tell $recipient what to do with this…"
                                } else {
                                    "Tell AI to do something with this…"
                                },
                            )
                        },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 16.dp),
                    ) {
                        TextButton(onClick = { briefTarget = null }) { Text("Back") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = {
                            val input = briefInput
                            val text = BrowserUiText.briefMessage(
                                input, target.preview, target.url, target.tabIdentity,
                                fullContent = target.fullContent,
                            )
                            val imagePaths = target.imagePath?.let { listOf(it) } ?: emptyList()
                            briefTarget = null
                            briefInput = ""
                            selecting = false
                            clearSelection()
                            scope.launch {
                                val order = routeDirectBrowserOrder(
                                    container = container,
                                    tabId = target.tabId,
                                    kind = target.kind,
                                    userText = input.trim(),
                                    pageContent = if (
                                        target.kind ==
                                        com.example.byokchat.browser
                                            .DirectOrderKind.SCREENSHOT
                                    ) {
                                        null
                                    } else if (target.fullContent) {
                                        target.preview
                                    } else {
                                        target.preview.trim().take(4000)
                                    },
                                    pageUrl = target.url,
                                    imagePaths = imagePaths,
                                )
                                if (order != null) {
                                    resolvedCid = order.conversationId
                                    lastSentAt = System.currentTimeMillis()
                                    browserToast(
                                        context,
                                        "Sent to ${order.agentName}.",
                                    )
                                } else {
                                    val cid = sendToMain(
                                        container, resolvedCid, text, imagePaths,
                                    )
                                    if (cid != null) {
                                        resolvedCid = cid
                                        lastSentAt =
                                            System.currentTimeMillis()
                                    }
                                }
                            }
                        }) {
                            Text(
                                if (recipient != null) "Send to $recipient"
                                else "Send to Main",
                            )
                        }
                    }
                }
            }
        }
}
