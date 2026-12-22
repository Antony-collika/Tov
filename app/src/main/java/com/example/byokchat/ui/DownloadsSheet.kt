package com.example.byokchat.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.byokchat.browser.DownloadEntry
import com.example.byokchat.browser.DownloadPresentation
import com.example.byokchat.browser.DownloadProgress
import com.example.byokchat.browser.DownloadStatus
import java.io.File

/**
 * The Downloads list, redesigned after the browsers people know:
 * Chrome's row (file name, source host and size, progress with
 * percent, inline Cancel, tap to open, clear finished), Orbit's
 * speed and time-left line, and Via/Soul's compact single list.
 * In-progress downloads sit above finished ones; each row shows
 * only the actions that make sense for its state.
 *
 * There is no Pause button: the engine keeps no partial file a
 * later resume could continue, so the honest pair is Cancel
 * while running and Retry afterwards (http downloads only).
 *
 * Layout is designed at 360dp first: the name column flexes, the
 * meta/progress lines wrap, and actions sit on their own row so
 * nothing is squeezed off the edge. Colours come from the theme
 * tokens only. All strings are English.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsSheet(
    downloads: List<DownloadEntry>,
    progress: Map<String, DownloadProgress>,
    folderLabel: String?,
    onDismiss: () -> Unit,
    onChooseFolder: () -> Unit,
    onUseDeviceDownloads: () -> Unit,
    onCancel: (DownloadEntry) -> Unit,
    onRetry: (DownloadEntry) -> Unit,
    onRemove: (DownloadEntry) -> Unit,
    onClearFinished: () -> Unit,
) {
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    val running = downloads.filter { it.status == DownloadStatus.RUNNING }
    val finished = downloads.filter { DownloadPresentation.isFinished(it) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Downloads",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (finished.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text("Clear finished")
                    }
                }
            }

            // Where downloads go: one shared folder, changeable here.
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("Save downloads to", style = MaterialTheme.typography.bodyMedium)
                Text(
                    folderLabel ?: "Not chosen yet — the first download will ask",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onUseDeviceDownloads) {
                        Text("Downloads folder")
                    }
                    TextButton(onClick = onChooseFolder) {
                        Text("Choose folder…")
                    }
                }
            }

            HorizontalDivider()

            if (downloads.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Nothing downloaded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Files you download will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    if (running.isNotEmpty()) {
                        item { SectionHeader("In progress") }
                        items(running, key = { it.id }) { entry ->
                            DownloadRow(
                                entry = entry,
                                progress = progress[entry.id],
                                onOpen = {},
                                onCancel = { onCancel(entry) },
                                onRetry = {},
                                onRemove = {},
                            )
                        }
                    }
                    if (finished.isNotEmpty()) {
                        item { SectionHeader("Finished") }
                        items(finished, key = { it.id }) { entry ->
                            DownloadRow(
                                entry = entry,
                                progress = null,
                                onOpen = { openDownload(context, entry) },
                                onCancel = {},
                                onRetry = { onRetry(entry) },
                                onRemove = { onRemove(entry) },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear finished downloads?") },
            text = {
                Text(
                    "This removes finished downloads from the list. " +
                        "The files stay on your device.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmClear = false
                    onClearFinished()
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun DownloadRow(
    entry: DownloadEntry,
    progress: DownloadProgress?,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    val canOpen = DownloadPresentation.canOpen(entry)
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = canOpen, onClick = onOpen)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        StatusIcon(entry.status)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.fileName.ifBlank { "Download" },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            val meta = DownloadPresentation.metaText(entry)
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (entry.status) {
                DownloadStatus.RUNNING -> {
                    Spacer(Modifier.height(6.dp))
                    val fraction = DownloadPresentation.percent(
                        progress?.downloadedBytes ?: entry.downloadedBytes,
                        progress?.totalBytes ?: entry.totalBytes,
                    )
                    val downloaded = progress?.downloadedBytes ?: entry.downloadedBytes
                    if (fraction != null && downloaded > 0L) {
                        LinearProgressIndicator(
                            progress = { fraction / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        // No byte yet: indeterminate, never a
                        // determinate 0% that looks stuck.
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        DownloadPresentation.progressText(entry, progress),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DownloadStatus.DONE -> Text(
                    "Done",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                    Text(
                        if (entry.error.isNotBlank()) {
                            "${DownloadPresentation.statusText(entry)} · ${entry.error}"
                        } else {
                            DownloadPresentation.statusText(entry)
                        },
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (entry.status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            // Actions on their own row: at 360dp they never squeeze
            // the file name, and each state shows only its own.
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (entry.status) {
                    DownloadStatus.RUNNING -> TextButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                    DownloadStatus.DONE -> if (canOpen) {
                        TextButton(onClick = onOpen) { Text("Open") }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED ->
                        if (DownloadPresentation.canRetry(entry)) {
                            TextButton(onClick = onRetry) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Retry")
                            }
                        }
                }
                if (DownloadPresentation.isFinished(entry)) {
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Remove from list",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(status: DownloadStatus) {
    val icon: ImageVector
    val container: androidx.compose.ui.graphics.Color
    val content: androidx.compose.ui.graphics.Color
    when (status) {
        DownloadStatus.RUNNING -> {
            icon = Icons.Default.Download
            container = MaterialTheme.colorScheme.primaryContainer
            content = MaterialTheme.colorScheme.onPrimaryContainer
        }
        DownloadStatus.DONE -> {
            icon = Icons.Default.Check
            container = MaterialTheme.colorScheme.secondaryContainer
            content = MaterialTheme.colorScheme.onSecondaryContainer
        }
        DownloadStatus.FAILED -> {
            icon = Icons.Default.Warning
            container = MaterialTheme.colorScheme.errorContainer
            content = MaterialTheme.colorScheme.onErrorContainer
        }
        DownloadStatus.CANCELLED -> {
            icon = Icons.Default.Close
            container = MaterialTheme.colorScheme.surfaceVariant
            content = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = content)
    }
}

/** Open a finished download with whatever app handles its type. */
internal fun openDownload(context: Context, entry: DownloadEntry) {
    val uri: Uri? = when {
        entry.path.startsWith("content://") -> Uri.parse(entry.path)
        entry.path.isNotBlank() -> {
            val file = File(entry.path)
            if (file.exists()) {
                runCatching {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file,
                    )
                }.getOrNull()
            } else {
                null
            }
        }
        else -> null
    }
    if (uri == null) {
        Toast.makeText(
            context,
            "That file could not be found. It may have been moved or deleted.",
            Toast.LENGTH_SHORT,
        ).show()
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(
            uri,
            entry.mimeType.substringBefore(';').trim()
                .ifBlank { context.contentResolver.getType(uri) ?: "*/*" },
        )
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "No app found to open that file.", Toast.LENGTH_SHORT)
            .show()
    }
}
