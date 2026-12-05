package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.NoteEntity
import com.example.byokchat.data.TodoEntity
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Màn "Notes & to-dos" (rebuilt 05/12/2026, Sub-agent pattern): to-dos
 * and long-term notes live in two cards. A to-do row is a checkbox +
 * text + delete; a note row is title + first-line preview + chevron,
 * opening a bottom sheet to read, edit or delete it. No explanation
 * paragraphs. Data flow unchanged: notes and to-dos still come from
 * the DB, and the AI's todo/note tools write to the same tables.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(onBack: () -> Unit) {
    val db = LocalContext.current.container.db
    val scope = rememberCoroutineScope()
    val notes by remember { db.notes().observeAll() }.collectAsState(initial = emptyList())
    val todos by remember { db.todos().observeAll() }.collectAsState(initial = emptyList())
    var openSheet by remember { mutableStateOf<NotesSheet?>(null) }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Notes & to-dos") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                item { SectionTitle("To-dos (${todos.size})") }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        shape = TovShapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column {
                            if (todos.isEmpty()) {
                                Text(
                                    "No to-dos yet.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                            } else {
                                todos.forEachIndexed { index, t ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 56.dp)
                                            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = t.done,
                                            onCheckedChange = { scope.launch { db.todos().upsert(t.copy(done = it)) } },
                                        )
                                        Text(
                                            t.text,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(onClick = { openSheet = NotesSheet.DeleteTodo(t) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete to-do")
                                        }
                                    }
                                    if (index != todos.lastIndex) SettingsRowDivider()
                                }
                            }
                        }
                    }
                }
                item {
                    TextButton(
                        onClick = { openSheet = NotesSheet.AddTodo },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("+ Add to-do") }
                }
                item { SectionTitle("Long-term notes (${notes.size})") }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        shape = TovShapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column {
                            if (notes.isEmpty()) {
                                Text(
                                    "No notes yet.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                            } else {
                                notes.forEachIndexed { index, n ->
                                    SettingsRow(
                                        title = n.title,
                                        value = settingsFirstLinePreview(n.content),
                                    ) { openSheet = NotesSheet.ViewNote(n) }
                                    if (index != notes.lastIndex) SettingsRowDivider()
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }

        // One overlay at a time.
        when (val sheet = openSheet) {
            NotesSheet.AddTodo -> SettingsTextFieldSheet(
                title = "Add to-do",
                initialText = "",
                label = "To-do",
                password = false,
                showClear = false,
                onSave = { text ->
                    if (text.isNotBlank()) {
                        scope.launch {
                            db.todos().upsert(
                                TodoEntity(
                                    UUID.randomUUID().toString().take(8),
                                    text.trim(),
                                    false,
                                    System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            is NotesSheet.ViewNote -> NoteViewSheet(
                note = sheet.note,
                onEdit = { openSheet = NotesSheet.EditNote(sheet.note) },
                onDelete = { openSheet = NotesSheet.DeleteNote(sheet.note) },
                onDismiss = { openSheet = null },
            )
            is NotesSheet.EditNote -> key(sheet.note.id) {
                TwoLevelTextSheet(
                    title = "Note",
                    initialText = sheet.note.content,
                    placeholder = "Note",
                    onDone = { content ->
                        scope.launch {
                            db.notes().upsert(
                                sheet.note.copy(
                                    content = content,
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                        openSheet = null
                    },
                    onDismiss = { openSheet = null },
                )
            }
            is NotesSheet.DeleteNote -> SettingsConfirmSheet(
                title = "Delete this note?",
                message = "\"${sheet.note.title}\" will be deleted.",
                confirmLabel = "Delete",
                onConfirm = {
                    scope.launch { db.notes().delete(sheet.note.id) }
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            is NotesSheet.DeleteTodo -> SettingsConfirmSheet(
                title = "Delete to-do?",
                message = "\"${sheet.todo.text}\" will be deleted.",
                confirmLabel = "Delete",
                onConfirm = {
                    scope.launch { db.todos().delete(sheet.todo.id) }
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            null -> {}
        }
    }
}

/** Which overlay is open on the Notes & to-dos screen. */
private sealed class NotesSheet {
    data object AddTodo : NotesSheet()
    data class ViewNote(val note: NoteEntity) : NotesSheet()
    data class EditNote(val note: NoteEntity) : NotesSheet()
    data class DeleteNote(val note: NoteEntity) : NotesSheet()
    data class DeleteTodo(val todo: TodoEntity) : NotesSheet()
}

/** A note opened from the list: the full text, with Edit and Delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteViewSheet(
    note: NoteEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader(note.title, onDismiss)
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(note.content, style = MaterialTheme.typography.bodyMedium)
            }
            SettingsSheetAction("Edit", onClick = onEdit)
            SettingsSheetAction(
                "Delete",
                color = MaterialTheme.colorScheme.error,
                onClick = onDelete,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
