package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.util.TextUtil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryBottomSheet(
    messages: List<MessageEntity>,
    senderName: (MessageEntity) -> String,
    editEnabled: Boolean,
    generating: Boolean,
    historyFileAvailable: Boolean,
    onToggleEdit: (Boolean) -> Unit,
    onOpenHistoryFile: () -> Unit,
    onEdit: (MessageEntity) -> Unit,
    onDelete: (MessageEntity) -> Unit,
    onJump: (MessageEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val shown = remember(messages, query) {
        val folded = TextUtil.fold(query)
        if (folded.isBlank()) messages
        else messages.filter { TextUtil.fold(it.text).contains(folded) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.78f)
                .padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("History", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search in this chat") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpenHistoryFile, enabled = historyFileAvailable) {
                    Text("Open history.md")
                }
                Column(Modifier.weight(1f)) {
                    Text("Edit history", fontSize = 15.sp)
                    if (!editEnabled) {
                        Text(
                            "Locked. Turn on to edit or delete.",
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(checked = editEnabled, onCheckedChange = onToggleEdit)
            }
            if (generating) {
                Text(
                    "An answer is being written. Editing is paused until it is finished.",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (shown.isEmpty()) {
                Text(
                    if (messages.isEmpty()) "No messages yet." else "No messages match your search.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.id }) { m ->
                    Card(Modifier.fillMaxWidth().clickable { onJump(m) }) {
                        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    senderName(m),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    formatClock(m.createdAt),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                IconButton(
                                    enabled = editEnabled && !generating,
                                    onClick = { onEdit(m) },
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit message")
                                }
                                IconButton(
                                    enabled = editEnabled && !generating,
                                    onClick = { onDelete(m) },
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete turn")
                                }
                            }
                            Text(
                                m.text.replace('\n', ' ').trim().ifBlank {
                                    if (m.status == "streaming") "Answering…" else "(empty message)"
                                },
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
