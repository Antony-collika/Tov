package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.byokchat.chat.formatFileSize
import com.example.byokchat.container
import com.example.byokchat.data.MAX_TEXT_FILE_SIZE_LIMIT
import com.example.byokchat.tools.WorkspaceFs
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Màn chi tiết "Select Storage and Playground folder" (rebuilt
 * 05/12/2026, Sub-agent pattern): three short cards — rows only, no
 * inline fields, no explanation paragraphs. Tapping a row opens a
 * bottom sheet to view or edit it. Data flow unchanged:
 * - Select AI playground: each chosen folder is one row ("./name" +
 *   access status); "Add folder" always adds new, never changes a
 *   folder. A duplicate name (even re-picking the same folder) is
 *   reported, not saved. Removing a folder asks first.
 * - Session storage: its own folder holding sessions/<ngày>_<session-id>/
 *   history.md + history.meta.json, notes/, to-dos/, template/
 *   (setting session_storage_uri); with no folder chosen there is no
 *   session root — chat still runs, it just saves no files outside.
 * - Allowed write subfolder: a setting from before, applied INSIDE
 *   each playground folder.
 * - Writing is limited to .md: ALWAYS ON, no switch — txt.* WRITE may
 *   only write .md/.markdown files (ToolRegistry.aiWriteViolation);
 *   other writers keep their own extension (.zip/.json/.csv...) but
 *   must still stay under the allowed subfolder. This screen only
 *   shows information, it does not invent a switch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsStorageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val playgroundUris by settings.playgroundUris.collectAsState()
    val sessionStorageUri by settings.sessionStorageUri.collectAsState()
    val accessible by container.fs.accessible.collectAsState()
    val allowedSubfolder by settings.allowedWriteSubfolder.collectAsState()
    val maxTextFileSizeBytes by settings.maxTextFileSizeBytes.collectAsState()
    var openSheet by remember { mutableStateOf<StorageSheet?>(null) }
    var conflictName by remember { mutableStateOf<String?>(null) }
    var pickError by remember { mutableStateOf<String?>(null) }
    var selfTestResult by remember { mutableStateOf<String?>(null) }
    val pickPlayground = rememberFolderPicker(
        onConflict = { conflictName = it },
        onPickError = { pickError = it },
    )
    val pickSession = rememberSessionFolderPicker()
    // Reading folder names touches the document provider, so it is done off the main thread.
    // Giá trị đầu lấy từ URI đã lưu (tên suy từ URI, chưa biết trạng thái
    // quyền) để các dòng "./tên" hiện ngay từ khung hình đầu thay vì
    // trống rồi mới nhảy ra; tên thật + trạng thái thật về sau qua IO.
    val accessDetails by produceState<List<WorkspaceFs.RootAccess>>(
        playgroundUris.map { raw ->
            WorkspaceFs.RootAccess(raw, container.fs.fallbackRootName(raw), true)
        },
        playgroundUris, accessible,
    ) {
        value = withContext(Dispatchers.IO) { container.fs.accessDetails() }
    }
    val sessionPath by produceState<String?>(
        sessionStorageUri?.let { uri ->
            container.fs.fallbackRootName(uri).takeIf { it.isNotBlank() }?.let { "./$it" }
        },
        sessionStorageUri,
    ) {
        value = withContext(Dispatchers.IO) { container.fs.displaySessionPath() }
    }
    val duplicateNames = remember(accessDetails) { container.fs.duplicateRootNames() }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Storage & playground") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // ---------- Playground folders ----------
                SectionTitle("Playground folders")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        if (playgroundUris.isEmpty()) {
                            Text(
                                "No folder chosen",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        } else {
                            accessDetails.forEachIndexed { index, entry ->
                                SettingsRow(
                                    title = "./${entry.name}",
                                    value = if (entry.ok) "Active" else "Access lost",
                                    valueColor = if (entry.ok) Color.Unspecified else MaterialTheme.colorScheme.error,
                                ) { openSheet = StorageSheet.Folder(entry) }
                                if (index != accessDetails.lastIndex) SettingsRowDivider()
                            }
                        }
                        SettingsRowDivider()
                        SettingsActionRow("+ Add folder") { pickPlayground() }
                        if (playgroundUris.isNotEmpty()) {
                            SettingsRowDivider()
                            SettingsActionRow("Check read/write access") {
                                scope.launch(Dispatchers.IO) {
                                    val lines = accessDetails.map { entry ->
                                        "./${entry.name}: ${container.fs.selfTestFolder(entry.uri.toString())}"
                                    }
                                    withContext(Dispatchers.Main) { selfTestResult = lines.joinToString("\n") }
                                }
                            }
                        }
                    }
                }

                // ---------- Session storage ----------
                SectionTitle("Session storage")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingsRow(
                            title = "Storage folder",
                            value = sessionPath ?: "Not set",
                        ) { openSheet = StorageSheet.Session }
                        if (sessionStorageUri != null) {
                            SettingsRowDivider()
                            SettingsActionRow(
                                "Remove",
                                color = MaterialTheme.colorScheme.error,
                            ) { openSheet = StorageSheet.RemoveSession }
                        }
                    }
                }

                // ---------- Allowed write subfolder ----------
                SectionTitle("Allowed write subfolder")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingsRow(
                            title = "Allowed write subfolder",
                            value = if (allowedSubfolder.isBlank()) "Anywhere" else allowedSubfolder,
                        ) { openSheet = StorageSheet.Subfolder }
                    }
                }

                // ---------- Text file attachments ----------
                // Max size of a text file attached in the chat (08/12/2026,
                // Duy): 100 KB by default, user-selectable up to 2 MB —
                // many models have context windows in the millions.
                SectionTitle("Text file attachments")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingsRow(
                            title = "Max text file size",
                            value = formatFileSize(maxTextFileSizeBytes),
                        ) { openSheet = StorageSheet.TextFileSize }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }

        // One overlay at a time.
        when (val sheet = openSheet) {
            is StorageSheet.Folder -> PlaygroundFolderSheet(
                entry = sheet.entry,
                duplicated = duplicateNames.any { it.equals(sheet.entry.name, ignoreCase = true) },
                onRemove = { openSheet = StorageSheet.RemoveFolder(sheet.entry) },
                onDismiss = { openSheet = null },
            )
            StorageSheet.Session -> SessionStorageSheet(
                sessionPath = sessionPath,
                onChangeFolder = pickSession,
                onDismiss = { openSheet = null },
            )
            StorageSheet.Subfolder -> SettingsTextFieldSheet(
                title = "Allowed write subfolder",
                initialText = allowedSubfolder,
                label = "Subfolder the AI may write in",
                password = false,
                onSave = { settings.setAllowedWriteSubfolder(it); openSheet = null },
                onDismiss = { openSheet = null },
            )
            StorageSheet.TextFileSize -> SettingsSizeSheet(
                title = "Max text file size",
                valueBytes = maxTextFileSizeBytes,
                maxBytes = MAX_TEXT_FILE_SIZE_LIMIT,
                onSave = { settings.setMaxTextFileSizeBytes(it); openSheet = null },
                onDismiss = { openSheet = null },
            )
            is StorageSheet.RemoveFolder -> SettingsConfirmSheet(
                title = "Remove ./${sheet.entry.name} from the AI playground?",
                message = "The app will forget its access to this folder. The files in the folder are not affected.",
                confirmLabel = "Remove",
                onConfirm = {
                    openSheet = null
                    scope.launch(Dispatchers.IO) { container.fs.removeFolder(sheet.entry.uri.toString()) }
                },
                onDismiss = { openSheet = null },
            )
            StorageSheet.RemoveSession -> SettingsConfirmSheet(
                title = "Remove the session storage folder?",
                message = "The app will stop saving chats, notes, to-dos and templates as files. The files in the folder are not affected.",
                confirmLabel = "Remove",
                onConfirm = {
                    openSheet = null
                    scope.launch(Dispatchers.IO) { container.fs.clearSessionStorage() }
                },
                onDismiss = { openSheet = null },
            )
            null -> {}
        }
        conflictName?.let { name ->
            InfoDialog(
                title = "Folder name conflict",
                message = "A folder named $name already exists in your AI playground. Please choose a folder with a different name.",
                onDismiss = { conflictName = null },
            )
        }
        pickError?.let { message ->
            InfoDialog(
                title = "Could not add folder",
                message = message,
                onDismiss = { pickError = null },
            )
        }
        selfTestResult?.let { result ->
            InfoDialog(
                title = "Read/write access",
                message = result,
                onDismiss = { selfTestResult = null },
            )
        }
    }
}

/** Which overlay is open on the Storage & playground screen. */
private sealed class StorageSheet {
    data class Folder(val entry: WorkspaceFs.RootAccess) : StorageSheet()
    data object Session : StorageSheet()
    data object Subfolder : StorageSheet()
    data object TextFileSize : StorageSheet()
    data class RemoveFolder(val entry: WorkspaceFs.RootAccess) : StorageSheet()
    data object RemoveSession : StorageSheet()
}

/** One playground folder: its path and access status, with Remove. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaygroundFolderSheet(
    entry: WorkspaceFs.RootAccess,
    duplicated: Boolean,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader("Playground folder", onDismiss)
            SettingsSheetKeyValue("Path", "./${entry.name}")
            SettingsSheetKeyValue(
                "Status",
                if (entry.ok) "Active — read & write OK" else "Access lost",
            )
            if (duplicated) {
                Text(
                    "Two folders have the same name. Only the first one is used — remove the other one and add it again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (!entry.ok) {
                Text(
                    "Access was lost or this folder no longer exists. Remove it and add it again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            SettingsSheetAction(
                "Remove folder",
                color = MaterialTheme.colorScheme.error,
                onClick = onRemove,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** The session storage folder: what lives in it, with Change folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionStorageSheet(
    sessionPath: String?,
    onChangeFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader("Session storage", onDismiss)
            SettingsSheetKeyValue("Folder", sessionPath ?: "Not set")
            SettingsSheetKeyValue("Chats", "sessions/")
            SettingsSheetKeyValue("Notes", "notes/")
            SettingsSheetKeyValue("To-dos", "to-dos/")
            SettingsSheetKeyValue("Templates", "template/")
            SettingsSheetAction("Change folder", onClick = onChangeFolder)
            Spacer(Modifier.height(8.dp))
        }
    }
}
