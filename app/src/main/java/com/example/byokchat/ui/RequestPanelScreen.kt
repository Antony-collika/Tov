package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.CardKind
import com.example.byokchat.data.HistoryPolicy
import com.example.byokchat.data.RequestCard
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestPanelScreen(
    conversationId: String?,
    onBack: () -> Unit,
    onEditCard: (String) -> Unit,
    onOpenTools: () -> Unit,
    onOpenInspector: (() -> Unit)?,
    onOpenRequestLog: (() -> Unit)?,
) {
    val context = LocalContext.current
    val container = context.container
    val store = container.layoutStore
    val layout by store.storedLayout.collectAsState()
    val layoutError by store.layoutError.collectAsState()
    val fileErrors by store.fileErrors.collectAsState()
    val metadata by container.settings.metadata.collectAsState()
    val autoNameEnabled by container.settings.autoNameConversations.collectAsState()
    val model by container.settings.currentModel.collectAsState()
    val currentProvider = container.settings.currentModelProvider()
    var confirmReset by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    val hasSystem = layout.cards.any { it.kind == CardKind.SYSTEM }
    val hasTime = layout.cards.any { it.kind == CardKind.TIME }
    val hasTools = layout.cards.any { it.kind == CardKind.TOOLS }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var cardFileNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(layout) {
        val sources = layout.cards.mapNotNull { it.file }
        val missing = sources.filter { it !in cardFileNames }
        if (missing.isEmpty()) return@LaunchedEffect
        val resolved = withContext(Dispatchers.IO) {
            missing.associateWith { container.fs.cardFileDisplayName(it) }
        }
        cardFileNames = cardFileNames + resolved
    }
    fun deleteWithUndo(card: RequestCard) {
        val index = layout.cards.indexOfFirst { it.id == card.id }
        if (index < 0) return
        store.deleteCard(card.id)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Card deleted",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) store.insertCard(card, index)
        }
    }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Request Control Panel") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (layoutError != null) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Text(
                                "Layout problem: $layoutError Your saved tool choices stay in effect until you fix it.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                if (fileErrors.isNotEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Text(
                                fileErrors.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                items(layout.cards, key = { it.id }) { card ->
                    val index = layout.cards.indexOf(card)
                    val row: @Composable () -> Unit = {
                        CardRow(
                            card = card,
                            isFirst = index == 0,
                            isLast = index == layout.cards.lastIndex,
                            summary = cardSummary(
                                card, metadata, model, currentProvider,
                                toolNames = container.registry.effectiveMainToolUids(
                                    store.effectiveLayout.value.toolsCard()
                                        ?.takeIf { it.enabled }
                                        ?.effectiveSelectedToolUids(container.registry.all.map { tool -> tool.uid })
                                        .orEmpty(),
                                ).associateWith { uid ->
                                    container.registry.tool(uid)?.defaultName ?: uid
                                },
                                autoNameEnabled = autoNameEnabled,
                            ) { cardFileNames[it] ?: fileName(it) },
                            onToggle = { store.updateCard(card.id) { it.copy(enabled = !it.enabled) } },
                            onMoveUp = { store.moveCard(card.id, up = true) },
                            onMoveDown = { store.moveCard(card.id, up = false) },
                            onEdit = { onEditCard(card.id) },
                        )
                    }
                    if (card.isFixed()) {
                        Box(Modifier.animateItem()) { SettingsCardShell { row() } }
                    } else {
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                if (value == SwipeToDismissBoxValue.EndToStart) {
                                    deleteWithUndo(card)
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                        SwipeToDismissBox(
                            state = dismissState,
                            modifier = Modifier.animateItem(),
                            enableDismissFromStartToEnd = false,
                            enableDismissFromEndToStart = true,
                            backgroundContent = {
                                if (dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = TovShapes.large,
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        Box(
                                            Modifier.fillMaxSize().padding(end = 20.dp),
                                            contentAlignment = Alignment.CenterEnd,
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                    }
                                }
                            },
                        ) { SettingsCardShell { row() } }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                item {
                    Spacer(Modifier.height(8.dp))
                    Box {
                        TextButton(onClick = { showAddMenu = true }) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add card")
                        }
                        DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                            if (!hasSystem) {
                                DropdownMenuItem(
                                    text = { Text("System card") },
                                    onClick = { showAddMenu = false; onEditCard(store.addCard(CardKind.SYSTEM)) },
                                )
                            }
                            if (!hasTime) {
                                DropdownMenuItem(
                                    text = { Text("Time card") },
                                    onClick = { showAddMenu = false; onEditCard(store.addCard(CardKind.TIME)) },
                                )
                            }
                            if (!hasTools) {
                                DropdownMenuItem(
                                    text = { Text("Tools card") },
                                    onClick = { showAddMenu = false; onEditCard(store.addCard(CardKind.TOOLS)) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Free card (you choose the role)") },
                                onClick = { showAddMenu = false; onEditCard(store.addCard(CardKind.FREE)) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().clickable { advancedExpanded = !advancedExpanded }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Advanced",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (advancedExpanded) "Collapse advanced" else "Expand advanced",
                        )
                    }
                    if (advancedExpanded) {
                        SettingsCardShell {
                            Column {
                                if (onOpenInspector != null) {
                                    AdvancedRow(label = "Preview", onClick = onOpenInspector)
                                    SettingsRowDivider()
                                }
                                if (onOpenRequestLog != null) {
                                    AdvancedRow(label = "Log", onClick = onOpenRequestLog)
                                    SettingsRowDivider()
                                }
                                AdvancedRow(label = "Reset", onClick = { confirmReset = true })
                            }
                        }
                    }
                }
            }
        }

        if (confirmReset) {
            ConfirmDialog(
                title = "Reset the request panel?",
                message = "The card list returns to the default (Metadata, System, Time, Tools, History, Last turn). Your system prompt text is kept.",
                confirmLabel = "Reset",
                onConfirm = { confirmReset = false; store.reset() },
                onDismiss = { confirmReset = false },
            )
    }
    }
}

@Composable
private fun AdvancedRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun cardSummary(
    card: RequestCard,
    metadata: com.example.byokchat.ai.MetadataParams,
    model: String?,
    provider: com.example.byokchat.data.ProviderConfig?,
    toolNames: Map<String, String> = emptyMap(),
    autoNameEnabled: Boolean = false,
    fileDisplayName: (String) -> String = ::fileName,
): String = when (card.kind) {
    CardKind.METADATA -> {
        metadata.summary(model.orEmpty(), provider?.maxOutputTokens ?: 8192, provider?.type) +
            if (autoNameEnabled) " · auto-name on" else ""
    }
    CardKind.SYSTEM -> card.file?.let { "File: ${fileDisplayName(it)}" }
        ?: card.text.lineSequence().firstOrNull()?.take(80)?.ifBlank { "(no system prompt)" }
        ?: "(no system prompt)"
    CardKind.TIME -> {
        "Adds \"Current time: YYYY-MM-DD HH:MM\" at the end of the system prompt when on. " +
            "When off, no time is added — the model can still call the time.now tool."
    }
    CardKind.FREE -> (if (card.role.name == "USER") "User" else "System") + " · " +
        (card.file?.let { "File: ${fileDisplayName(it)}" }
            ?: card.text.lineSequence().firstOrNull()?.take(80)?.ifBlank { "(empty)" } ?: "(empty)")
    CardKind.HISTORY -> {
        val base = when (card.policy) {
            HistoryPolicy.BUDGET -> "Cut the oldest turns to fit the token budget"
            HistoryPolicy.LAST_N -> "Keep only the last ${card.lastTurns.coerceAtLeast(1)} turns"
            HistoryPolicy.NO_CUT -> "Send all history, no cutting"
        }
        val extras = listOfNotNull(
            ("shortens tool results older than " +
                "${card.compactToolResultsAfterTurns.coerceIn(1, 100)} turns")
                .takeIf { card.compactToolResults },
            "turn tags".takeIf { card.turnTags },
            "includes error turns".takeIf { card.includeErrorTurns },
        )
        if (extras.isEmpty()) base else base + " · " + extras.joinToString(" · ")
    }
    CardKind.LAST_TURN -> "Your latest message and the tool round in progress. Always sent."
    CardKind.TOOLS -> {
        val effective = toolNames.keys.toList()
        when {
            effective.isEmpty() ->
                "No tools — nothing is offered to the model."
            card.selectedToolUids == null ->
                "All ${effective.size} tools — tap Edit to choose fewer."
            else -> {
                val names = effective.map { toolNames[it] ?: it }
                val noun = if (names.size == 1) "tool" else "tools"
                "${names.size} $noun: ${names.joinToString(", ")}"
            }
        }
    }
}

private fun fileName(path: String): String = path.substringAfterLast('/').ifEmpty { path }

@Composable
private fun CardRow(
    card: RequestCard,
    isFirst: Boolean,
    isLast: Boolean,
    summary: String,
    onToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                cardIcon(card.kind),
                contentDescription = null,
                modifier = Modifier.padding(top = 2.dp).size(28.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                Modifier.weight(1f).padding(start = 16.dp).clickable(onClick = onEdit),
            ) {
                Text(
                    card.displayName(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (card.kind == CardKind.METADATA) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit")
                }
            }
        }
        if (card.kind != CardKind.METADATA && card.kind != CardKind.LAST_TURN) {
            Row(
                Modifier.padding(start = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(enabled = !isFirst, onClick = onMoveUp) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move up")
                }
                IconButton(enabled = !isLast, onClick = onMoveDown) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move down")
                }
                if (card.kind != CardKind.HISTORY) {
                    SmallSwitch(checked = card.enabled, onToggle = onToggle)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit")
                }
            }
        }
    }
}

private fun cardIcon(kind: CardKind): ImageVector = when (kind) {
    CardKind.METADATA -> Icons.Default.Layers
    CardKind.SYSTEM -> Icons.Default.Settings
    CardKind.TIME -> Icons.Default.Schedule
    CardKind.TOOLS -> Icons.Default.Build
    CardKind.HISTORY -> Icons.Default.History
    CardKind.LAST_TURN -> Icons.Default.PlayArrow
    CardKind.FREE -> Icons.Default.Description
}

@Composable
private fun SmallSwitch(checked: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier.size(48.dp).clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            modifier = Modifier.scale(0.8f),
        )
    }
}
