package com.example.byokchat.ui

import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.data.ConversationEntity
import com.example.byokchat.data.displayTitle
import com.example.byokchat.backup.ApplyResult
import com.example.byokchat.backup.BackupOpenError
import com.example.byokchat.backup.ConflictChoice
import com.example.byokchat.backup.CurrentBackupState
import com.example.byokchat.backup.RestorePlan
import com.example.byokchat.backup.applyRestorePlan
import com.example.byokchat.backup.buildBackupZip
import com.example.byokchat.backup.collectBackupData
import com.example.byokchat.backup.computeRestorePlan
import com.example.byokchat.backup.encodeBackupData
import com.example.byokchat.backup.encryptBackupFile
import com.example.byokchat.backup.isBackupFile
import com.example.byokchat.backup.needsReview
import com.example.byokchat.backup.openBackupFile
import com.example.byokchat.container
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(onBack: () -> Unit, onOpenArchived: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val scope = rememberCoroutineScope()
    val playgroundUris by container.settings.playgroundUris.collectAsState()
    val sessionStorageUri by container.settings.sessionStorageUri.collectAsState()
    val playgroundPaths by produceState<List<String>>(emptyList(), playgroundUris) {
        value = withContext(Dispatchers.IO) { container.fs.playgroundDisplayPaths() }
    }
    val sessionPath by produceState<String?>(null, sessionStorageUri) {
        value = withContext(Dispatchers.IO) { container.fs.displaySessionPath() }
    }

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showExportPassword by remember { mutableStateOf(false) }
    var pendingEnvelope by remember { mutableStateOf<String?>(null) }
    var pendingPassword by remember { mutableStateOf<CharArray?>(null) }
    var plan by remember { mutableStateOf<RestorePlan?>(null) }
    val decisions = remember { mutableStateMapOf<String, ConflictChoice>() }
    var done by remember { mutableStateOf<ApplyResult?>(null) }
    var openSheet by remember { mutableStateOf<BackupSheet?>(null) }
    val archived by container.db.conversations().observeArchived().collectAsState(initial = emptyList())
    var pendingImages by remember { mutableStateOf<Map<String, ByteArray>>(emptyMap()) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun backupFileName(): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        return "tov-backup-$date.tovbackup"
    }

    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val password = pendingPassword
        pendingPassword = null
        if (uri == null || password == null) {
            busy = false
            return@rememberLauncherForActivityResult
        }
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val (data, imageBytes) = collectBackupData(
                    db = container.db,
                    settings = container.settings,
                    registry = container.registry,
                    agentStore = container.agentStore,
                    playgroundFolderNames = playgroundPaths,
                    sessionFolderName = sessionPath,
                )
                val zip = buildBackupZip(encodeBackupData(data), imageBytes)
                val envelope = encryptBackupFile(zip, password)
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(envelope.toByteArray(Charsets.UTF_8))
                } ?: error("Could not open the file")
            }.isSuccess
            withContext(Dispatchers.Main) {
                busy = false
                if (ok) toast("Backup saved") else error = "Backup failed. Try again."
            }
        }
    }

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch(Dispatchers.IO) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull()
            if (text.isNullOrBlank() || !isBackupFile(text)) {
                withContext(Dispatchers.Main) {
                    busy = false
                    error = "This is not a Tov backup file."
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                busy = false
                pendingEnvelope = text
            }
        }
    }

    fun applyRestore(toApply: RestorePlan) {
        busy = true
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                applyRestorePlan(
                    db = container.db,
                    settings = container.settings,
                    registry = container.registry,
                    agentStore = container.agentStore,
                    imagesDir = File(context.filesDir, "images"),
                    plan = toApply,
                    decisions = decisions.toMap(),
                    images = pendingImages,
                )
            }
            withContext(Dispatchers.Main) {
                busy = false
                result.onSuccess {
                    pendingImages = emptyMap()
                    plan = null
                    done = it
                }.onFailure {
                    error = "Restore failed: ${it.message ?: it.javaClass.simpleName}"
                }
            }
        }
    }

    fun startRestore(password: CharArray) {
        val envelope = pendingEnvelope ?: return
        pendingEnvelope = null
        busy = true
        scope.launch(Dispatchers.IO) {
            val opened = runCatching { openBackupFile(envelope, password) }
            val planned: Pair<RestorePlan, Map<String, ByteArray>>? = opened.getOrNull()?.let { (data, images) ->
                runCatching {
                    val current = CurrentBackupState(
                        providers = container.settings.providers.value,
                        activeProviderId = container.settings.activeProviderId.value,
                        currentModelProviderId = container.settings.currentModelProviderId.value,
                        currentModel = container.settings.currentModel.value,
                        metadata = container.settings.metadata.value,
                        searchKeys = container.settings.searchKeysSnapshot(),
                        searchProvider = container.settings.searchProvider.value,
                        youtubeKey = container.settings.youtubeApiKey.value,
                        toolPrefs = container.registry.toolPrefsSnapshot(),
                        toolNames = container.registry.all.associate {
                            it.uid to container.registry.effectiveName(it)
                        },
                        toolDescriptions = container.registry.all.associate {
                            it.uid to container.registry.effectiveDescription(it)
                        },
                        agents = container.agentStore.team.value.agents,
                        defaultPrompt = container.settings.defaultSystemPrompt.value,
                        conversationIds = container.db.conversations().getAllIds().toSet(),
                        noteIds = container.db.notes().all().map { it.id }.toSet(),
                        todoIds = container.db.todos().all().map { it.id }.toSet(),
                    )
                    val computed = computeRestorePlan(current, data)
                    val imageMap = computed.newImageEntries.mapNotNull { entry ->
                        images[entry]?.let { entry to it }
                    }.toMap()
                    computed to imageMap
                }.getOrNull()
            }
            val failure = opened.exceptionOrNull()
                ?.let { (it as? BackupOpenError)?.message ?: "Could not open the backup file." }
            withContext(Dispatchers.Main) {
                busy = false
                if (planned != null) {
                    val (computed, imageMap) = planned
                    pendingImages = imageMap
                    if (!computed.needsReview()) {
                        applyRestore(computed)
                    } else {
                        decisions.clear()
                        computed.conflicts.forEach { decisions[it.id] = ConflictChoice.KEEP_CURRENT }
                        plan = computed
                    }
                } else {
                    error = failure ?: "Could not read the backup contents."
                }
            }
        }
    }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Backup") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                val currentPlan = plan
                val result = done
                when {
                    result != null -> {
                        Text("Restore done", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Added ${result.newChats} chat(s), ${result.newProviders} provider(s), " +
                                "${result.newAgents} sub-agent(s).",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (result.skipped.isNotEmpty()) {
                            Text(
                                "Could not restore: ${result.skipped.joinToString(", ")}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            "Pick the folders again in Settings → Select Storage and Playground folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Done") }
                    }
                    currentPlan != null -> {
                        RestoreReview(
                            plan = currentPlan,
                            decisions = decisions,
                            onDecision = { id, choice -> decisions[id] = choice },
                            onApply = { applyRestore(currentPlan) },
                            onCancel = { plan = null; pendingImages = emptyMap() },
                            busy = busy,
                        )
                    }
                    else -> {
                        SectionTitle("Data")
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = TovShapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column {
                                SettingsRow(title = "Archived chats", value = "") {
                                    openSheet = BackupSheet.ARCHIVED
                                }
                                SettingsRowDivider()
                                SettingsRow(title = "Backup data", value = "") {
                                    openSheet = BackupSheet.BACKUP
                                }
                                SettingsRowDivider()
                                SettingsRow(title = "Restore data", value = "") {
                                    openSheet = BackupSheet.RESTORE
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        when (openSheet) {
            BackupSheet.ARCHIVED -> ArchivedInfoSheet(
                count = archived.size,
                onViewArchived = { openSheet = null; onOpenArchived() },
                onDismiss = { openSheet = null },
            )
            BackupSheet.BACKUP -> BackupInfoSheet(
                onBackUpNow = { openSheet = null; showExportPassword = true },
                onDismiss = { openSheet = null },
            )
            BackupSheet.RESTORE -> RestoreInfoSheet(
                onChooseFile = { openSheet = null; openLauncher.launch(arrayOf("*/*")) },
                onDismiss = { openSheet = null },
            )
            null -> {}
        }

        if (showExportPassword) {
            BackupPasswordDialog(
                title = "Set the backup password",
                confirmLabel = "Backup",
                needConfirm = true,
                onDismiss = { showExportPassword = false },
                onConfirm = { password ->
                    showExportPassword = false
                    pendingPassword = password
                    busy = true
                    createLauncher.launch(backupFileName())
                },
            )
        }
        val envelope = pendingEnvelope
        if (envelope != null) {
            BackupPasswordDialog(
                title = "Enter the backup password",
                confirmLabel = "Open backup",
                needConfirm = false,
                onDismiss = { pendingEnvelope = null },
                onConfirm = { password -> startRestore(password) },
            )
        }
        error?.let { message ->
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text("Backup") },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } },
            )
    }
    }
}

private enum class BackupSheet { ARCHIVED, BACKUP, RESTORE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchivedInfoSheet(
    count: Int,
    onViewArchived: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader("Archived chats", onDismiss)
            SettingsSheetKeyValue("Archived chats", count.toString())
            SettingsSheetAction("View archived chats", onClick = onViewArchived)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackupInfoSheet(
    onBackUpNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader("Backup data", onDismiss)
            Text("Included", style = MaterialTheme.typography.titleSmall)
            listOf(
                "Providers & keys",
                "Sub-agents",
                "Chats",
                "Notes",
                "Tool edits",
                "Default system prompt",
            ).forEach { item ->
                Text("✓ $item", style = MaterialTheme.typography.bodyMedium)
            }
            Text("Not included", style = MaterialTheme.typography.titleSmall)
            listOf(
                "Request panel",
                "Theme",
                "Limits",
                "Request log",
                "Playground files",
            ).forEach { item ->
                Text("— $item", style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = onBackUpNow,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) { Text("Back up now") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreInfoSheet(
    onChooseFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader("Restore data", onDismiss)
            Text(
                "Pick a backup file to restore. New items are added; nothing is replaced.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = onChooseFile,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) { Text("Choose file…") }
        }
    }
}

@Composable
private fun RestoreReview(
    plan: RestorePlan,
    decisions: Map<String, ConflictChoice>,
    onDecision: (String, ConflictChoice) -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
    busy: Boolean,
) {
    val date = if (plan.backupCreatedAt > 0) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(plan.backupCreatedAt))
    } else {
        "Unknown date"
    }
    Text("Restore backup from $date", style = MaterialTheme.typography.titleMedium)
    if (plan.appendLines.isNotEmpty() || plan.silentLines.isNotEmpty()) {
        Text("Will be added", style = MaterialTheme.typography.titleSmall)
        (plan.appendLines + plan.silentLines).forEach { line ->
            Text("• $line", style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (plan.skippedLines.isNotEmpty()) {
        Text("Skipped", style = MaterialTheme.typography.titleSmall)
        plan.skippedLines.forEach { line ->
            Text(
                "• $line",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (plan.conflicts.isNotEmpty()) {
        Text(
            "Decide — keep what is on this device, or use the backup's:",
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { plan.conflicts.forEach { onDecision(it.id, ConflictChoice.KEEP_CURRENT) } },
                modifier = Modifier.weight(1f),
            ) { Text("Keep all current") }
            OutlinedButton(
                onClick = { plan.conflicts.forEach { onDecision(it.id, ConflictChoice.USE_BACKUP) } },
                modifier = Modifier.weight(1f),
            ) { Text("Use all backup") }
        }
        plan.conflicts.forEach { conflict ->
            val choice = decisions[conflict.id] ?: ConflictChoice.KEEP_CURRENT
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(conflict.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    "Current: ${conflict.currentSummary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Backup: ${conflict.backupSummary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = choice == ConflictChoice.KEEP_CURRENT,
                        onClick = { onDecision(conflict.id, ConflictChoice.KEEP_CURRENT) },
                        role = Role.RadioButton,
                    ).padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = choice == ConflictChoice.KEEP_CURRENT,
                        onClick = { onDecision(conflict.id, ConflictChoice.KEEP_CURRENT) },
                    )
                    Text("Keep current", modifier = Modifier.clickable { onDecision(conflict.id, ConflictChoice.KEEP_CURRENT) })
                }
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = choice == ConflictChoice.USE_BACKUP,
                        onClick = { onDecision(conflict.id, ConflictChoice.USE_BACKUP) },
                        role = Role.RadioButton,
                    ).padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = choice == ConflictChoice.USE_BACKUP,
                        onClick = { onDecision(conflict.id, ConflictChoice.USE_BACKUP) },
                    )
                    Text("Use backup", modifier = Modifier.clickable { onDecision(conflict.id, ConflictChoice.USE_BACKUP) })
                }
            }
            HorizontalDivider()
        }
    }
    if (plan.folderReminder.isNotEmpty()) {
        Text(
            "After restoring, pick these folders again in Settings → Select Storage and " +
                "Playground folder — the backup cannot restore folder permissions: " +
                plan.folderReminder.joinToString(", "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Button(onClick = onApply, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text("Restore with these choices")
    }
    OutlinedButton(onClick = onCancel, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text("Cancel")
    }
}

@Composable
private fun BackupPasswordDialog(
    title: String,
    confirmLabel: String,
    needConfirm: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var mismatch by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Any password works — short or long, any characters. There are no rules; you decide.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "If you forget the password, the backup cannot be opened. It holds your API keys — keep it private.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; mismatch = false },
                    label = { Text("Password") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPassword) "Hide password" else "Show password",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (needConfirm) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; mismatch = false },
                        label = { Text("Repeat password") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (mismatch) {
                    Text(
                        "The two passwords do not match.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.isNotEmpty() && (!needConfirm || confirm.isNotEmpty()),
                onClick = {
                    if (needConfirm && password != confirm) {
                        mismatch = true
                        return@TextButton
                    }
                    onConfirm(password.toCharArray())
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchivedChatsScreen(onBack: () -> Unit, onOpenConversation: (String) -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val archived by container.db.conversations().observeArchived().collectAsState(initial = emptyList())
    val lastMessages by container.db.messages().observeLastMessages().collectAsState(initial = emptyList())
    val previews = remember(lastMessages) { lastMessages.associate { it.conversationId to previewOf(it.text) } }
    var hidden by remember { mutableStateOf<Set<String>>(emptySet()) }
    val commitScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    val visible = remember(archived, hidden) { archived.filter { it.id !in hidden } }

    fun deleteWithUndo(ids: List<String>) {
        if (ids.isEmpty()) return
        ids.forEach { container.engine.stop(it) }
        hidden = hidden + ids
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            var undone = false
            try {
                val result = snackbar.showSnackbar(
                    message = if (ids.size == 1) "Conversation deleted" else "${ids.size} conversations deleted",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short,
                )
                undone = result == SnackbarResult.ActionPerformed
            } finally {
                if (undone) {
                    hidden = hidden - ids.toSet()
                } else {
                    commitScope.launch {
                        ids.forEach { container.conversations.delete(it) }
                        withContext(Dispatchers.Main) { hidden = hidden - ids.toSet() }
                    }
                }
            }
        }
    }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Archived chat") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (visible.isEmpty()) {
                    Text(
                        "No archived chats yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                } else {
                    ArchivedSection(
                        archived = visible,
                        previews = previews,
                        onOpenConversation = onOpenConversation,
                        onRename = { id, title -> scope.launch { container.conversations.rename(id, title) } },
                        onTogglePin = { id, pinned -> scope.launch { container.db.conversations().setPinned(id, pinned) } },
                        onUnarchive = { id -> scope.launch { container.db.conversations().setArchived(id, false) } },
                        onDelete = { ids -> deleteWithUndo(ids) },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
    }
    }
}

@Composable
private fun ArchivedSection(
    archived: List<ConversationEntity>,
    previews: Map<String, String>,
    onOpenConversation: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onTogglePin: (String, Boolean) -> Unit,
    onUnarchive: (String) -> Unit,
    onDelete: (List<String>) -> Unit,
) {
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }

    fun exitSelection() {
        selecting = false
        selected = emptySet()
    }

    Column(Modifier.fillMaxWidth()) {
        if (selecting) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${selected.size} selected",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = selected.isNotEmpty(),
                    onClick = { val ids = selected.toList(); exitSelection(); onDelete(ids) },
                ) { Text("Delete") }
                TextButton(onClick = { exitSelection() }) { Text("Cancel") }
            }
        }
        archived.forEachIndexed { index, c ->
            ArchivedRow(
                conversation = c,
                preview = previews[c.id],
                selecting = selecting,
                checked = c.id in selected,
                onToggleChecked = { selected = if (c.id in selected) selected - c.id else selected + c.id },
                onOpen = { onOpenConversation(c.id) },
                onRename = { renameTarget = c },
                onTogglePin = { onTogglePin(c.id, !c.pinned) },
                onStartSelecting = { selecting = true; selected = setOf(c.id) },
                onUnarchive = { onUnarchive(c.id) },
                onDelete = { onDelete(listOf(c.id)) },
            )
            if (index != archived.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }

    renameTarget?.let { c ->
        TextEditDialog(
            title = "Rename conversation",
            initial = displayTitle(c.title),
            onConfirm = { onRename(c.id, it); renameTarget = null },
            onDismiss = { renameTarget = null },
        )
    }
}

@Composable
private fun ArchivedRow(
    conversation: ConversationEntity,
    preview: String?,
    selecting: Boolean,
    checked: Boolean,
    onToggleChecked: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onStartSelecting: () -> Unit,
    onUnarchive: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { if (selecting) onToggleChecked() else onOpen() }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Checkbox(checked = checked, onCheckedChange = null)
        } else {
            ChatBubbleIcon(Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
            Text(
                displayTitle(conversation.title),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!preview.isNullOrEmpty()) {
                Text(
                    preview,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!selecting) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(
                        text = { Text(if (conversation.pinned) "Unpin" else "Pin") },
                        onClick = { menu = false; onTogglePin() },
                    )
                    DropdownMenuItem(text = { Text("Select") }, onClick = { menu = false; onStartSelecting() })
                    DropdownMenuItem(text = { Text("Unarchive") }, onClick = { menu = false; onUnarchive() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}
