package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.NoteEntity
import com.example.byokchat.data.TodoEntity
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(onBack: () -> Unit) {
    val db = LocalContext.current.container.db
    val cardAlpha by LocalContext.current.container.settings.cardTransparency.collectAsState()
    val scope = rememberCoroutineScope()
    val notes by remember { db.notes().observeAll() }.collectAsState(initial = emptyList())
    val todos by remember { db.todos().observeAll() }.collectAsState(initial = emptyList())
    var openNote by remember { mutableStateOf<NoteEntity?>(null) }
    var deleteNote by remember { mutableStateOf<NoteEntity?>(null) }
    var deleteTodo by remember { mutableStateOf<TodoEntity?>(null) }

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
                if (todos.isEmpty()) item { Text("No to-dos yet.", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                items(todos, key = { "t_" + it.id }) { t ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        shape = TovShapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = cardAlpha),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        ListItem(
                            modifier = Modifier.fillMaxWidth(),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            leadingContent = {
                                Checkbox(checked = t.done, onCheckedChange = { scope.launch { db.todos().upsert(t.copy(done = it)) } })
                            },
                            headlineContent = { Text(t.text) },
                            trailingContent = {
                                IconButton(onClick = { deleteTodo = t }) { Icon(Icons.Default.Delete, contentDescription = "Delete to-do") }
                            },
                        )
                    }
                }
                item { SectionTitle("Long-term notes (${notes.size})") }
                if (notes.isEmpty()) item { Text("No notes yet.", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                items(notes, key = { "n_" + it.id }) { n ->
                    Surface(
                        onClick = { openNote = n },
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        shape = TovShapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = cardAlpha),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        ListItem(
                            modifier = Modifier.fillMaxWidth(),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text(n.title) },
                            supportingContent = { Text(n.content.replace("\n", " "), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            trailingContent = {
                                IconButton(onClick = { deleteNote = n }) { Icon(Icons.Default.Delete, contentDescription = "Delete note") }
                            },
                        )
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }

        openNote?.let { n ->
            AlertDialog(
                onDismissRequest = { openNote = null },
                title = { Text(n.title) },
                text = { Text(n.content) },
                confirmButton = { TextButton(onClick = { openNote = null }) { Text("Close") } },
            )
        }
        deleteNote?.let { n ->
            ConfirmDialog("Delete note?", "\"${n.title}\" will be deleted.", "Delete",
                onConfirm = { scope.launch { db.notes().delete(n.id) }; deleteNote = null },
                onDismiss = { deleteNote = null })
        }
        deleteTodo?.let { t ->
            ConfirmDialog("Delete to-do?", "\"${t.text}\" will be deleted.", "Delete",
                onConfirm = { scope.launch { db.todos().delete(t.id) }; deleteTodo = null },
                onDismiss = { deleteTodo = null })
    }
    }
}
