package com.example.byokchat.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import com.example.byokchat.browser.BookmarkEntry
import com.example.byokchat.browser.HistoryEntry
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.Shortcuts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

internal data class ShortcutDraft(
    val id: String?,
    val name: String,
    val url: String,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShortcutGrid(
    shortcuts: List<ShortcutEntry>,
    faviconFor: (ShortcutEntry) -> Bitmap?,
    refreshKey: Int,
    onOpen: (ShortcutEntry) -> Unit,
    onAdd: () -> Unit,
    onLongPress: (ShortcutEntry) -> Unit,
) {
    val cells: List<ShortcutEntry?> = shortcuts + listOf(null)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.chunked(5).forEach { rowCells ->
            Row(Modifier.fillMaxWidth()) {
                rowCells.forEach { entry ->
                  key(entry?.id ?: "add-shortcut") {
                    Box(
                        Modifier.weight(1f),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        if (entry == null) {
                            Column(
                                Modifier.combinedClickable(
                                    onClick = onAdd,
                                ).padding(vertical = 2.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier.size(48.dp).background(
                                        MaterialTheme.colorScheme
                                            .surfaceContainerHigh,
                                        CircleShape,
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = "Add shortcut",
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Add",
                                    maxLines = 1,
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                )
                            }
                        } else {
                            val favicon = remember(
                                entry.id, entry.url, refreshKey,
                            ) { faviconFor(entry) }
                            Column(
                                Modifier.combinedClickable(
                                    onClick = { onOpen(entry) },
                                    onLongClick = { onLongPress(entry) },
                                ).padding(vertical = 2.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally,
                            ) {
                                FaviconOrLetter(
                                    bitmap = favicon,
                                    label = entry.name,
                                    size = 48.dp,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    entry.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                )
                            }
                        }
                    }
                  }
                }
                repeat(5 - rowCells.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShortcutEditorSheet(
    draft: ShortcutDraft,
    bookmarks: List<BookmarkEntry>,
    history: List<HistoryEntry>,
    duplicateOf: (String) -> ShortcutEntry?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String) -> Unit,
) {
    var name by remember(draft) { mutableStateOf(draft.name) }
    var url by remember(draft) { mutableStateOf(draft.url) }
    var pickHistory by remember(draft) { mutableStateOf(false) }
    var pickQuery by remember(draft) { mutableStateOf("") }
    val normalized = Shortcuts.normalizeUrl(url)
    val duplicate = normalized?.let { duplicateOf(it) }
        ?.takeIf { it.id != draft.id }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (draft.id == null) "Shortcuts" else "Edit shortcut",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "Shown on the new-tab page and when you tap the address.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Display name") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                singleLine = true,
                label = { Text("Web address") },
                placeholder = { Text("example.com") },
                isError = url.isNotBlank() && normalized == null,
                supportingText = when {
                    url.isNotBlank() && normalized == null -> {
                        { Text("Enter a web address, like example.com") }
                    }
                    duplicate != null -> {
                        {
                            Text(
                                "This address already has a shortcut " +
                                    "(${duplicate.name}). Saving updates it.",
                            )
                        }
                    }
                    else -> null
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(name, url) },
                    enabled = normalized != null,
                ) { Text("Save") }
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { pickHistory = false },
                    label = { Text("Bookmarks") },
                    leadingIcon = if (!pickHistory) {
                        {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                )
                AssistChip(
                    onClick = { pickHistory = true },
                    label = { Text("History") },
                    leadingIcon = if (pickHistory) {
                        {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
            OutlinedTextField(
                value = pickQuery,
                onValueChange = { pickQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        if (pickHistory) {
                            "Search history"
                        } else {
                            "Search bookmarks"
                        },
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            val picks: List<Pair<String, String>> = if (pickHistory) {
                history.map { it.title.ifBlank { it.url } to it.url }
            } else {
                bookmarks.map { it.title.ifBlank { it.url } to it.url }
            }.filter { (title, pickUrl) ->
                pickQuery.isBlank() ||
                    title.contains(pickQuery, ignoreCase = true) ||
                    pickUrl.contains(pickQuery, ignoreCase = true)
            }.take(30)
            if (picks.isEmpty()) {
                Text(
                    if (pickHistory) {
                        "No history pages match."
                    } else {
                        "No bookmarks match."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            picks.forEach { (title, pickUrl) ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            name = title
                            url = pickUrl
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (pickHistory) {
                            Icons.Default.History
                        } else {
                            Icons.Default.Star
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            AddressInput.hostOf(pickUrl)
                                .ifBlank { pickUrl },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
