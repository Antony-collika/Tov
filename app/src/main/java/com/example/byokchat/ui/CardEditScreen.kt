package com.example.byokchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.ReasoningEffort
import com.example.byokchat.data.CardKind
import com.example.byokchat.data.RequestCard
import com.example.byokchat.data.FreeRole
import com.example.byokchat.data.HistoryPolicy
import com.example.byokchat.tools.ToolAudience
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val VARS_HELP = "You can use {date}, {time}, {model} and {provider} — they are replaced when sending. " +
    "Note: {time} changes every minute, so the AI's cache is not reused while it is in the prompt."

private const val FILE_HELP = "Re-read on every send. Saving here writes back to the file."
private const val ROLE_SYSTEM_HELP = "Sent as part of the system prompt."
private const val ROLE_USER_HELP = "Sent as a message from you, at this card's position in the list."

private data class CreatedTemplate(val uri: String, val content: String, val pathText: String)

@Composable
private fun FieldHeader(
    title: String,
    onInfoClick: (() -> Unit)? = null,
    onExpandClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (onInfoClick != null) {
            IconButton(onClick = onInfoClick, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Info, contentDescription = "About $title", modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        if (onExpandClick != null) {
            IconButton(onClick = onExpandClick, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.OpenInFull, contentDescription = "Expand", modifier = Modifier.size(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardEditScreen(
    cardId: String,
    onBack: () -> Unit,
    onOpenMessages: (() -> Unit)? = null,
    conversationId: String? = null,
) {
    val context = LocalContext.current
    val container = context.container
    val store = container.layoutStore
    val layout by store.storedLayout.collectAsState()
    val card = layout.card(cardId)

    var text by remember(cardId) { mutableStateOf(card?.text.orEmpty()) }
    var label by remember(cardId) { mutableStateOf(card?.label.orEmpty()) }
    var role by remember(cardId) { mutableStateOf(card?.role ?: FreeRole.SYSTEM) }
    var policy by remember(cardId) { mutableStateOf(card?.policy ?: HistoryPolicy.BUDGET) }
    var lastTurns by remember(cardId) { mutableStateOf(card?.lastTurns?.toString() ?: "10") }
    var compact by remember(cardId) { mutableStateOf(card?.compactToolResults ?: false) }
    var compactAfterTurns by remember(cardId) {
        mutableStateOf((card?.compactToolResultsAfterTurns ?: 5).toString())
    }
    var turnTags by remember(cardId) { mutableStateOf(card?.turnTags ?: false) }
    var includeErrors by remember(cardId) { mutableStateOf(card?.includeErrorTurns ?: false) }
    val historyEditingEnabled by container.settings.historyEditingEnabled.collectAsState()
    var confirmHistoryEditing by remember(cardId) { mutableStateOf(false) }
    var file by remember(cardId) { mutableStateOf(card?.file.orEmpty()) }
    var fileError by remember(cardId) { mutableStateOf<String?>(null) }
    var syncNote by remember(cardId) { mutableStateOf<String?>(null) }
    val allToolUids = remember { container.registry.all.map { it.uid } }
    val initialSelectedUids = remember(cardId) {
        if (card?.kind == CardKind.TOOLS) card.effectiveSelectedToolUids(allToolUids).toSet()
        else card?.selectedToolUids?.toSet().orEmpty()
    }
    var selectedUids by remember(cardId) { mutableStateOf(initialSelectedUids) }
    var toolSelectionChanged by remember(cardId) { mutableStateOf(false) }
    var showToolPicker by remember(cardId) { mutableStateOf(false) }
    val savedMetadata = container.settings.metadata.value
    val currentProvider = container.settings.currentModelProvider()
    val providerType = currentProvider?.type
    val currentModel = container.settings.currentModel.value
    var effort by remember(cardId) { mutableStateOf(savedMetadata.effort) }
    var stopText by remember(cardId) { mutableStateOf(savedMetadata.stopSequences.joinToString("\n")) }
    var autoName by remember(cardId) { mutableStateOf(container.settings.autoNameConversations.value) }
    var namingModel by remember(cardId) { mutableStateOf(container.settings.namingModel.value) }
    var showNamingModelPicker by remember(cardId) { mutableStateOf(false) }
    var openMetadataSheet by remember(cardId) { mutableStateOf<MetadataSheet?>(null) }
    val providers by container.settings.providers.collectAsState()
    var maxTokens by remember(cardId) { mutableStateOf((currentProvider?.maxOutputTokens ?: 8192).toString()) }
    val stopLines = stopText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    val stopsValid = stopLines.size <= 4
    val maxTokensValid = currentProvider == null || maxTokens.toIntOrNull()?.let { it >= 256 } == true
    var confirmDiscard by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var infoDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var textExpanded by remember { mutableStateOf(false) }
    var templateAsk by remember { mutableStateOf<CreatedTemplate?>(null) }
    var templateCreatedPath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(cardId) {
        val c = card ?: return@LaunchedEffect
        if (c.kind != CardKind.SYSTEM && c.kind != CardKind.FREE) return@LaunchedEffect
        val path = c.file?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val content = withContext(Dispatchers.IO) {
            runCatching { container.fs.readCardFile(path) }
        }
        content.onSuccess {
            if (it != c.text) {
                text = it
                syncNote = "Updated from the linked file."
            }
        }.onFailure { e ->
            fileError = "${friendlyCardFileReadError(e)} Showing the saved text."
        }
    }

    fun fillTextFromFile(path: String) {
        scope.launch(Dispatchers.IO) {
            val content = runCatching { container.fs.readCardFile(path) }
            withContext(Dispatchers.Main) {
                content.onSuccess {
                    text = it
                    syncNote = "Filled from the linked file."
                }.onFailure { e ->
                    fileError = friendlyCardFileReadError(e)
                }
            }
        }
    }

    val lastTurnsValid = lastTurns.toIntOrNull()?.let { it in 1..100 } == true
    val compactAfterTurnsValid =
        compactAfterTurns.toIntOrNull()?.let { it in 1..100 } == true
    val dirty = card != null && (
        text != card.text || label != card.label || role != card.role || policy != card.policy ||
            lastTurns != card.lastTurns.toString() || compact != card.compactToolResults ||
            compactAfterTurns != card.compactToolResultsAfterTurns.toString() ||
            turnTags != card.turnTags || includeErrors != card.includeErrorTurns ||
            file.trim() != (card.file ?: "") ||
            selectedUids != initialSelectedUids ||
            effort != savedMetadata.effort || stopText != savedMetadata.stopSequences.joinToString("\n") ||
            autoName != container.settings.autoNameConversations.value ||
            namingModel != container.settings.namingModel.value ||
            (currentProvider != null && maxTokens != currentProvider.maxOutputTokens.toString())
        )
    val saveValid = (card?.kind != CardKind.HISTORY || policy != HistoryPolicy.LAST_N || lastTurnsValid) &&
        (card?.kind != CardKind.HISTORY || !compact || compactAfterTurnsValid) &&
        stopsValid && maxTokensValid
    val hasSave = card != null && card.kind != CardKind.TIME && card.kind != CardKind.LAST_TURN

    BackHandler(enabled = dirty) { confirmDiscard = true }
    val goBack: () -> Unit = { if (dirty) confirmDiscard = true else onBack() }

    fun saveCard(c: RequestCard, goBack: Boolean = true) {
        store.updateCard(c.id) {
            it.copy(
                text = text,
                label = label.trim(),
                role = role,
                policy = policy,
                lastTurns = lastTurns.toIntOrNull()?.coerceIn(1, 100) ?: c.lastTurns,
                compactToolResults = compact,
                compactToolResultsAfterTurns =
                    compactAfterTurns.toIntOrNull()?.coerceIn(1, 100)
                        ?: c.compactToolResultsAfterTurns,
                turnTags = turnTags,
                includeErrorTurns = includeErrors,
                file = if (c.kind == CardKind.TOOLS) null
                else file.trim().ifEmpty { null },
                selectedToolUids = if (c.kind == CardKind.TOOLS) {
                    if (c.selectedToolUids == null && !toolSelectionChanged) null
                    else container.registry.all.map { tool -> tool.uid }
                        .filter {
                            it in selectedUids &&
                                it !in com.example.byokchat.tools.ToolOfferGate.excludedFor(ToolAudience.MAIN)
                        }
                } else it.selectedToolUids,
            )
        }
        if (goBack) onBack()
    }

    fun save() {
        val c = card ?: return
        if (c.kind == CardKind.METADATA) {
            container.settings.setMetadata(
                MetadataParams(
                    effort = effort,
                    stopSequences = stopLines.take(4),
                )
            )
            container.settings.setAutoNameConversations(autoName)
            container.settings.setNamingModel(namingModel?.first, namingModel?.second)
            val cfg = currentProvider
            val max = maxTokens.toIntOrNull()
            if (cfg != null && max != null && max >= 256 && max != cfg.maxOutputTokens) {
                container.settings.saveProvider(cfg.copy(maxOutputTokens = max))
            }
            onBack()
            return
        }
        saveCard(c)
    }

    fun createTemplate() {
        val c = card ?: return
        val (baseName, content) = when (c.kind) {
            CardKind.SYSTEM -> "system_prompt.md" to templateText(c.kind)
            else -> {
                val slug = label.trim().lowercase()
                    .replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "free-card" }
                "${slug}_template.md" to templateText(c.kind)
            }
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (container.fs.sessionRootOrNull() == null) {
                    error("Choose a Session storage folder first (Settings → Select Storage and Playground folder).")
                }
                val relPath = "template/" + uniqueTemplateName(baseName) { name ->
                    container.fs.findSession("template/$name") != null
                }
                container.fs.writeSessionText(relPath, content)
                val doc = container.fs.findSession(relPath)
                    ?: error("Could not find the created file.")
                val uriString = doc.uri.toString()
                runCatching { container.fs.takeCardFilePermission(doc.uri) }
                container.fs.readCardFile(uriString)
                val folderName = container.fs.sessionRootOrNull()?.name ?: "storage"
                uriString to "$folderName/$relPath"
            }.onSuccess { (uriString, pathText) ->
                withContext(Dispatchers.Main) {
                    fileError = null
                    if (text.isBlank()) {
                        file = uriString
                        text = content
                        syncNote = "Filled from the new template file."
                        templateCreatedPath = pathText
                    } else {
                        templateAsk = CreatedTemplate(uriString, content, pathText)
                    }
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { fileError = e.message ?: "Could not create the file." }
            }
        }
    }

    fun openFile() {
        openFileAt(context, container.fs, file.trim(), onError = { fileError = it })
    }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text(card?.displayName() ?: "Card") },
                    navigationIcon = {
                        IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = {
                        if (hasSave) {
                            TextButton(enabled = dirty && saveValid, onClick = ::save) { Text("Save", fontWeight = FontWeight.Bold) }
                        }
                    },
                )
            },
        ) { padding ->
            if (card == null) {
                Text("This card was not found.", modifier = Modifier.padding(padding).padding(16.dp))
                return@Scaffold
            }
            Column(
                Modifier.fillMaxSize().padding(padding).padding(start = 16.dp, end = 16.dp, top = 8.dp).verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (card.kind) {
                    CardKind.METADATA -> {
                        Column(Modifier.fillMaxWidth()) {
                            MetadataRow(
                                title = "Model",
                                value = currentModel ?: "no model",
                                sub = "Chosen in the chat input bar",
                                onClick = null,
                            )
                            MetadataDivider()
                            MetadataRow(
                                title = "Effort",
                                value = effort.name.lowercase(),
                                onClick = { openMetadataSheet = MetadataSheet.EFFORT },
                            )
                            MetadataDivider()
                            if (currentProvider != null) {
                                MetadataRow(
                                    title = "Longest answer",
                                    value = "$maxTokens tokens",
                                    onClick = { openMetadataSheet = MetadataSheet.MAX_TOKENS },
                                )
                            } else {
                                MetadataRow(
                                    title = "Longest answer",
                                    value = "(no provider)",
                                    onClick = null,
                                )
                            }
                            MetadataDivider()
                            MetadataRow(
                                title = "Stop phrases",
                                value = stopLines.firstOrNull() ?: "(none)",
                                onClick = { openMetadataSheet = MetadataSheet.STOP_PHRASES },
                            )
                            MetadataDivider()
                            MetadataRow(
                                title = "Reasoning",
                                value = "Automatic",
                                onClick = null,
                            )
                            MetadataDivider()
                            SwitchRow(
                                title = "Auto-name new chats",
                                desc = null,
                                checked = autoName,
                                onChange = { autoName = it },
                                bottomPadding = 10.dp,
                            )
                            if (autoName) {
                                MetadataDivider()
                                val namingLabel = namingModel?.let { (pid, m) ->
                                    container.settings.provider(pid)?.let { "${it.name} — $m" } ?: m
                                } ?: "Same as main model" + (currentModel?.let { " ($it)" } ?: "")
                                MetadataRow(
                                    title = "Naming model",
                                    value = namingLabel,
                                    onClick = { showNamingModelPicker = true },
                                )
                            }
                        }
                    }
                    CardKind.SYSTEM -> {
                        OutlinedTextField(
                            value = label,
                            onValueChange = { label = it },
                            label = { Text("Card name") },
                            singleLine = true,
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FieldHeader(
                            title = "System prompt",
                            onInfoClick = { infoDialog = "System prompt" to VARS_HELP },
                            onExpandClick = { textExpanded = true },
                        )
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            minLines = 10,
                            maxLines = 10,
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (syncNote != null) {
                            Text(syncNote!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        FileSection(
                            file = file,
                            fileError = fileError,
                            onCreateTemplate = ::createTemplate,
                            onOpenFile = ::openFile,
                            onFilePicked = { file = it; fileError = null; fillTextFromFile(it) },
                            onPickError = { fileError = it },
                            onUnlink = { file = ""; fileError = null; syncNote = "File unlinked — the text above is used." },
                            onInfoClick = { infoDialog = "File" to FILE_HELP },
                        )
                    }
                    CardKind.FREE -> {
                        OutlinedTextField(
                            value = label,
                            onValueChange = { label = it },
                            label = { Text("Card name") },
                            singleLine = true,
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FieldHeader(
                            title = "Role",
                            onInfoClick = {
                                infoDialog = "Role" to if (role == FreeRole.SYSTEM) ROLE_SYSTEM_HELP else ROLE_USER_HELP
                            },
                        )
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            FreeRole.entries.forEachIndexed { index, r ->
                                SegmentedButton(
                                    selected = role == r,
                                    onClick = { role = r },
                                    shape = SegmentedButtonDefaults.itemShape(index = index, count = FreeRole.entries.size),
                                    label = { Text(if (r == FreeRole.SYSTEM) "System" else "User") },
                                )
                            }
                        }
                        FieldHeader(
                            title = "Text",
                            onInfoClick = { infoDialog = "Text" to VARS_HELP },
                            onExpandClick = { textExpanded = true },
                        )
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            minLines = 10,
                            maxLines = 10,
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (syncNote != null) {
                            Text(syncNote!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        FileSection(
                            file = file,
                            fileError = fileError,
                            onCreateTemplate = ::createTemplate,
                            onOpenFile = ::openFile,
                            onFilePicked = { file = it; fileError = null; fillTextFromFile(it) },
                            onPickError = { fileError = it },
                            onUnlink = { file = ""; fileError = null; syncNote = "File unlinked — the text above is used." },
                            onInfoClick = { infoDialog = "File" to FILE_HELP },
                        )
                    }
                    CardKind.TIME -> TimeCardEditor()
                    CardKind.HISTORY -> {
                        Text("How much history to send", style = MaterialTheme.typography.labelLarge)
                        PolicyOption(
                            selected = policy == HistoryPolicy.BUDGET,
                            title = "Fit the token budget",
                            onClick = { policy = HistoryPolicy.BUDGET },
                        )
                        PolicyOption(
                            selected = policy == HistoryPolicy.LAST_N,
                            title = "Last N turns",
                            onClick = { policy = HistoryPolicy.LAST_N },
                        )
                        if (policy == HistoryPolicy.LAST_N) {
                            OutlinedTextField(
                                value = lastTurns,
                                onValueChange = { lastTurns = it.filter { ch -> ch.isDigit() }.take(3) },
                                label = { Text("Number of turns") },
                                singleLine = true,
                                isError = !lastTurnsValid,
                                supportingText = { if (!lastTurnsValid) Text("Enter a number from 1 to 100.") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = TovShapes.large,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        PolicyOption(
                            selected = policy == HistoryPolicy.NO_CUT,
                            title = "Send everything",
                            onClick = { policy = HistoryPolicy.NO_CUT },
                        )
                        SwitchRow(
                            title = "Shorten old tool results",
                            desc = null,
                            checked = compact,
                            onChange = { compact = it },
                        )
                        if (compact) {
                            OutlinedTextField(
                                value = compactAfterTurns,
                                onValueChange = {
                                    compactAfterTurns =
                                        it.filter { ch -> ch.isDigit() }.take(3)
                                },
                                label = { Text("Shorten results older than (turns)") },
                                singleLine = true,
                                isError = !compactAfterTurnsValid,
                                supportingText = {
                                    Text(
                                        if (!compactAfterTurnsValid) {
                                            "Enter a number from 1 to 100."
                                        } else {
                                            "One turn is your message plus the " +
                                                "reply, including tool rounds. " +
                                                "Results exactly this many turns " +
                                                "old stay full; the latest turn " +
                                                "always stays full."
                                        },
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                ),
                                shape = TovShapes.large,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        SwitchRow(
                            title = "Tag turns",
                            desc = null,
                            checked = turnTags,
                            onChange = { turnTags = it },
                        )
                        SwitchRow(
                            title = "Include error turns",
                            desc = null,
                            checked = includeErrors,
                            onChange = { includeErrors = it },
                        )
                        SwitchRow(
                            title = "Edit history",
                            desc = null,
                            checked = historyEditingEnabled,
                            onChange = { enabled ->
                                if (enabled) {
                                    confirmHistoryEditing = true
                                } else {
                                    container.settings.setHistoryEditingEnabled(false)
                                }
                            },
                        )
                        if (onOpenMessages != null) {
                            Text("Messages of this chat", style = MaterialTheme.typography.labelLarge)
                            OutlinedButton(onClick = onOpenMessages) { Text("Manage messages of this chat") }
                        }
                    }
                    CardKind.TOOLS -> {
                        TextButton(onClick = { showToolPicker = true }) { Text("Choose tools") }
                        if (showToolPicker) {
                            ToolPickerSheet(
                                tools = container.registry.all,
                                selected = selectedUids,
                                onSelectionChange = { selectedUids = it; toolSelectionChanged = true },
                                onDismiss = { showToolPicker = false },
                                blockedReasons = container.registry.all.mapNotNull { tool ->
                                    container.registry.offerBlockReason(tool, ToolAudience.MAIN)
                                        ?.let { tool.uid to it }
                                }.toMap(),
                            )
                        }
                        val effectiveUids = container.registry.effectiveMainToolUids(selectedUids).toSet()
                        val namesByUid = container.registry.all.associate { it.uid to it.defaultName }
                        Text(
                            toolSelectionSummary(effectiveUids, namesByUid),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    CardKind.LAST_TURN -> {
                        Text(
                            "Your latest message and the tool round in progress.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
            if (card.kind == CardKind.METADATA) {
                when (openMetadataSheet) {
                    MetadataSheet.EFFORT -> EffortSheet(
                        current = effort,
                        options = savedMetadata.effortOptionsFor(providerType),
                        onSelect = { effort = it; openMetadataSheet = null },
                        onDismiss = { openMetadataSheet = null },
                    )
                    MetadataSheet.MAX_TOKENS -> MaxTokensSheet(
                        initialMaxTokens = maxTokens,
                        providerName = currentProvider?.name ?: "",
                        onDone = { maxTokens = it; openMetadataSheet = null },
                        onDismiss = { openMetadataSheet = null },
                    )
                    MetadataSheet.STOP_PHRASES -> TwoLevelTextSheet(
                        title = "Stop phrases",
                        initialText = stopText,
                        placeholder = "Type a phrase…",
                        subtitle = "One phrase per line, up to 4.",
                        validate = { text ->
                            val count = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.count()
                            if (count > 4) "At most 4 phrases." else null
                        },
                        onSave = { stopText = it; openMetadataSheet = null },
                        onDismiss = { openMetadataSheet = null },
                    )
                    null -> {}
                }
                if (showNamingModelPicker) {
                    ModelPickerSheet(
                        providers = providers,
                        providerId = namingModel?.first ?: currentProvider?.id ?: "",
                        model = namingModel?.second ?: currentModel ?: "",
                        refreshing = false,
                        onSelect = { pid, m -> namingModel = pid to m; showNamingModelPicker = false },
                        onTogglePin = { pid, m ->
                            val cfg = container.settings.provider(pid)
                            if (cfg != null) {
                                val pinned = if (m in cfg.pinnedModels) cfg.pinnedModels - m else cfg.pinnedModels + m
                                container.settings.saveProvider(cfg.copy(pinnedModels = pinned))
                            }
                        },
                        onConnect = { showNamingModelPicker = false },
                        onDismiss = { showNamingModelPicker = false },
                        onFollowMain = { namingModel = null; showNamingModelPicker = false },
                        followMainSelected = namingModel == null,
                    )
                }
            }
        }

        if (confirmDiscard) {
            AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                title = { Text("Discard changes?") },
                text = { Text("Your edits to this card have not been saved.") },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            enabled = saveValid,
                            onClick = { confirmDiscard = false; save() },
                        ) { Text("Save", fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { confirmDiscard = false; onBack() }) {
                            Text("Discard")
                        }
                        TextButton(onClick = { confirmDiscard = false }) {
                            Text("Cancel")
                        }
                    }
                },
            )
        }

        if (confirmHistoryEditing) {
            HistoryEditWarningDialog(
                onConfirm = {
                    confirmHistoryEditing = false
                    container.settings.setHistoryEditingEnabled(true)
                },
                onDismiss = { confirmHistoryEditing = false },
            )
        }

        if (infoDialog != null) {
            AlertDialog(
                onDismissRequest = { infoDialog = null },
                title = { Text(infoDialog!!.first) },
                text = { Text(infoDialog!!.second) },
                confirmButton = {
                    TextButton(onClick = { infoDialog = null }) { Text("Close") }
                },
            )
        }

        if (templateAsk != null) {
            val created = templateAsk!!
            AlertDialog(
                onDismissRequest = { templateCreatedPath = created.pathText; templateAsk = null },
                title = { Text("Replace the prompt?") },
                text = { Text("Created ${created.pathText}. Replace the current prompt with the default prompt?") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            file = created.uri
                            text = created.content
                            syncNote = "Filled from the new template file."
                            templateAsk = null
                        },
                    ) { Text("Replace", fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { templateCreatedPath = created.pathText; templateAsk = null }) {
                        Text("Keep current prompt")
                    }
                },
            )
        }

        if (templateCreatedPath != null) {
            AlertDialog(
                onDismissRequest = { templateCreatedPath = null },
                title = { Text("Template created") },
                text = { Text("Created $templateCreatedPath in your storage folder.") },
                confirmButton = {
                    TextButton(onClick = { templateCreatedPath = null }) { Text("OK") }
                },
            )
        }

        if (textExpanded) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { textExpanded = false },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (card?.kind == CardKind.SYSTEM) "System prompt" else "Text",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { textExpanded = false }) { Text("Collapse") }
                        }
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                            TextButton(onClick = { textExpanded = false }) { Text("Done") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PolicyOption(selected: Boolean, title: String, desc: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (desc != null) {
                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit, bottomPadding: Dp = 0.dp) {
    val cardAlpha by LocalContext.current.container.settings.cardTransparency.collectAsState()
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = bottomPadding),
        shape = TovShapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = cardAlpha),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        ListItem(
            modifier = Modifier.fillMaxWidth(),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(title) },
            supportingContent = desc?.let { value -> { Text(value) } },
            trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        )
    }
}

private enum class MetadataSheet { EFFORT, MAX_TOKENS, STOP_PHRASES }

@Composable
private fun MetadataRow(
    title: String,
    value: String,
    onClick: (() -> Unit)?,
    sub: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sub != null) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        if (onClick != null) {
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun MetadataDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EffortSheet(
    current: ReasoningEffort,
    options: List<ReasoningEffort>,
    onSelect: (ReasoningEffort) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Effort",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            LazyColumn(Modifier.height(420.dp)) {
                items(options) { option ->
                    PolicyOption(
                        selected = current == option,
                        title = option.name.lowercase(),
                        desc = when (option) {
                            ReasoningEffort.NONE -> "As little thinking as the provider allows."
                            ReasoningEffort.MINIMAL -> "The least thinking."
                            ReasoningEffort.LOW -> "A little thinking — faster answers."
                            ReasoningEffort.MEDIUM -> "Balanced (default)."
                            ReasoningEffort.HIGH -> "More thinking."
                            ReasoningEffort.XHIGH -> "Very deep thinking."
                            ReasoningEffort.MAX -> "Maximum thinking."
                        },
                        onClick = { onSelect(option) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaxTokensSheet(
    initialMaxTokens: String,
    providerName: String,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var maxTokens by remember(initialMaxTokens) { mutableStateOf(initialMaxTokens) }
    val valid = maxTokens.toIntOrNull()?.let { it >= 256 } == true
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Longest answer",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            OutlinedTextField(
                value = maxTokens,
                onValueChange = { maxTokens = it.filter { ch -> ch.isDigit() }.take(7) },
                label = { Text("Longest answer (tokens)") },
                singleLine = true,
                isError = !valid,
                supportingText = {
                    if (!valid) Text("Enter a number of 256 or more.")
                    else Text("Saved for this provider ($providerName). At least 256.")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = valid,
                onClick = { onDone(maxTokens) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) { Text("Done") }
        }
    }
}

@Composable
private fun TimeCardEditor() {
    Text(
        "Adds the current date and time to the system prompt.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        "When this card is on, the time line changes every minute, so the cache can't be reused.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
    Text(
        "Turn the card on or off with the switch on the Request panel.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun templateText(kind: CardKind): String = when (kind) {
    CardKind.SYSTEM -> "# System prompt\n\nWrite the instructions for the AI here. This file is read again on every send, so edits take effect immediately.\n\nYou can use {date}, {time}, {model} and {provider}.\n"
    else -> "# Note for the AI\n\nWrite here what the AI should know. This file is read again on every send.\n"
}

internal fun uniqueTemplateName(baseName: String, exists: (String) -> Boolean): String {
    if (!exists(baseName)) return baseName
    val dot = baseName.lastIndexOf('.')
    val (stem, ext) = if (dot > 0) baseName.substring(0, dot) to baseName.substring(dot) else baseName to ""
    for (i in 1..9999) {
        val candidate = stem + "_(" + i.toString().padStart(2, '0') + ")" + ext
        if (!exists(candidate)) return candidate
    }
    error("Too many template files named like $baseName.")
}

@Composable
private fun FileSection(
    file: String,
    fileError: String?,
    onCreateTemplate: () -> Unit,
    onOpenFile: () -> Unit,
    onFilePicked: (String) -> Unit,
    onPickError: (String) -> Unit,
    onUnlink: (() -> Unit)? = null,
    onInfoClick: () -> Unit,
) {
    val fs = LocalContext.current.container.fs
    val pickFile = rememberCardFilePicker(onPicked = onFilePicked, onPickError = onPickError)
    var displayName by remember(file) { mutableStateOf(file.substringAfterLast('/').ifEmpty { file }) }
    LaunchedEffect(file) {
        if (file.isNotBlank()) displayName = withContext(Dispatchers.IO) { fs.cardFileDisplayName(file) }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("File", style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = onInfoClick, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Info, contentDescription = "About File", modifier = Modifier.size(20.dp))
        }
    }
    if (file.isBlank()) {
        Text(
            "(no file chosen)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Text(displayName, style = MaterialTheme.typography.bodyMedium)
    }
    Column {
        TextButton(onClick = { pickFile.launch(arrayOf("*/*")) }) {
            Text(if (file.isBlank()) "Choose file" else "Change file")
        }
        if (file.isNotBlank()) {
            TextButton(onClick = onOpenFile) { Text("Open file") }
            if (onUnlink != null) {
                TextButton(onClick = onUnlink) { Text("Unlink file") }
            }
        }
        TextButton(onClick = onCreateTemplate) { Text("Create template") }
    }
    if (fileError != null) {
        Text(fileError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}
