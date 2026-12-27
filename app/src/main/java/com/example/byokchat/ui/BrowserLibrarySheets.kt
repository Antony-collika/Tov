package com.example.byokchat.ui

import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.resolveDownloadPrompt
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserHistorySheet(
    session: com.example.byokchat.browser.BrowserSession,
    showHistorySheetState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
    goTo: (String) -> Unit,
) {
    var showHistorySheet by showHistorySheetState
    var libraryTick by libraryTickState
        if (showHistorySheet) {
            var historyQuery by remember { mutableStateOf("") }
            ModalBottomSheet(
                onDismissRequest = { showHistorySheet = false },
                sheetState = rememberModalBottomSheetState(
                    skipPartiallyExpanded = true,
                ),
            ) {
                Column(
                    Modifier.fillMaxWidth().fillMaxHeight(0.96f)
                        .navigationBarsPadding().imePadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "History",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            session.store?.clearHistory(0)
                            libraryTick++
                        }) { Text("Clear all") }
                        IconButton(onClick = { showHistorySheet = false }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Close history",
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = historyQuery,
                        onValueChange = { historyQuery = it },
                        singleLine = true,
                        placeholder = { Text("Search history") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null)
                        },
                        trailingIcon = if (historyQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { historyQuery = "" }) {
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
                    val entries = remember(historyQuery, libraryTick) {
                        val store = session.store
                        if (historyQuery.isBlank()) {
                            store?.history().orEmpty()
                        } else {
                            store?.searchHistory(historyQuery).orEmpty()
                        }
                    }
                    if (entries.isEmpty()) {
                        Text(
                            "No pages here yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(
                            entries,
                            key = { it.url + "|" + it.visitedAt },
                        ) { entry ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        showHistorySheet = false
                                        goTo(entry.url)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val favicon = remember(entry.url, libraryTick) {
                                    storedFavicon(session.store, entry.url)
                                }
                                FaviconOrLetter(
                                    bitmap = favicon,
                                    label = entry.title.ifBlank { entry.url },
                                    size = 36.dp,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        entry.title.ifBlank { entry.url },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography
                                            .bodyMedium,
                                    )
                                    Text(
                                        entry.url,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography
                                            .bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        session.store?.deleteHistory(
                                            entry.url, entry.visitedAt,
                                        )
                                        libraryTick++
                                    },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription =
                                            "Remove from history",
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserBookmarksSheet(
    session: com.example.byokchat.browser.BrowserSession,
    bookmarkTickState: MutableState<Int>,
    showBookmarksSheetState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
    goTo: (String) -> Unit,
) {
    var bookmarkTick by bookmarkTickState
    var showBookmarksSheet by showBookmarksSheetState
    var libraryTick by libraryTickState
        if (showBookmarksSheet) {
            var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
            ModalBottomSheet(
                onDismissRequest = { showBookmarksSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Bookmarks", style = MaterialTheme.typography.titleMedium)
                    val bookmarks = remember(libraryTick, bookmarkTick) {
                        session.store?.bookmarks().orEmpty()
                    }
                    if (bookmarks.isEmpty()) {
                        Text(
                            "No bookmarks yet. Use \"Bookmark this page\" to save one.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        bookmarks.forEach { bookmark ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        showBookmarksSheet = false
                                        goTo(bookmark.url)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        bookmark.title.ifBlank { bookmark.url },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        AddressInput.hostOf(bookmark.url).ifBlank { bookmark.url },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { renameTarget = bookmark.url to bookmark.title },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Rename bookmark")
                                }
                                IconButton(
                                    onClick = {
                                        session.store?.removeBookmark(bookmark.url)
                                        bookmarkTick++
                                        libraryTick++
                                    },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete bookmark")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
            renameTarget?.let { (url, oldTitle) ->
                var newTitle by remember(url) { mutableStateOf(oldTitle) }
                AlertDialog(
                    onDismissRequest = { renameTarget = null },
                    title = { Text("Rename bookmark") },
                    text = {
                        OutlinedTextField(
                            value = newTitle,
                            onValueChange = { newTitle = it },
                            singleLine = true,
                            label = { Text("Name") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    confirmButton = {
                        Button(onClick = {
                            session.store?.renameBookmark(url, newTitle.trim())
                            renameTarget = null
                            libraryTick++
                        }) { Text("Save") }
                    },
                    dismissButton = {
                        TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
                    },
                )
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BoxScope.BrowserDownloadPromptSheet(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    downloadPromptState: State<com.example.byokchat.browser.DownloadPromptRequest?>,
    promptFolderState: MutableState<com.example.byokchat.browser.DownloadFolder?>,
    chooseDownloadFolder: (DownloadOwner) -> Unit,
) {
    val downloadPrompt by downloadPromptState
    var promptFolder by promptFolderState
        downloadPrompt?.let { req ->
            var promptName by remember(req) { mutableStateOf(req.fileName) }
            val selectedFolder = promptFolder ?: req.defaultFolder
            ModalBottomSheet(
                onDismissRequest = {
                    promptFolder = null
                    session.resolveDownloadPrompt(null)
                },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .navigationBarsPadding(),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Name",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (req.totalBytes > 0) {
                            Text(
                                com.example.byokchat.browser.DownloadPresentation
                                    .sizeText(req.totalBytes),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = promptName,
                        onValueChange = { promptName = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (req.warning != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            req.warning,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { chooseDownloadFolder(DownloadOwner.USER) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Download location",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(selectedFolder.relativePath)
                        }
                        IconButton(onClick = { chooseDownloadFolder(DownloadOwner.USER) }) {
                            Icon(Icons.Default.Folder, contentDescription = "Choose folder")
                        }
                        IconButton(onClick = {
                            browserToast(context, "Saved to ${selectedFolder.relativePath}")
                        }) {
                            Icon(Icons.Default.Info, contentDescription = "Location info")
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = {
                                val choice = com.example.byokchat.browser
                                    .DownloadPromptChoice(
                                        promptName.ifBlank { req.fileName },
                                        selectedFolder,
                                    )
                                promptFolder = null
                                session.resolveDownloadPrompt(choice)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Download") }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
}
