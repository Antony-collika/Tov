package com.example.byokchat.ui

import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.byokchat.ai.REQUEST_LOG_KIND_NAMING
import com.example.byokchat.ai.RequestLogEntry
import com.example.byokchat.ai.toMarkdown
import com.example.byokchat.container
import com.example.byokchat.util.fmtTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nhật ký request/response: mỗi lần gọi model một mục, ghi ra file trong bộ
 * nhớ riêng của app. Đợt fix 11/11/2026 (F1–F4): log theo từng chat — mở
 * một chat thì chỉ thấy log của chat đó (kèm số lượt), sao chép cả một lượt
 * (request + response) và xuất cả chat ra file .md khi user yêu cầu.
 * `conversationId = null` = mục cũ ghi trước khi log theo chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestLogScreen(conversationId: String? = null, onBack: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val logEnabled by settings.requestLogEnabled.collectAsState()
    var entries by remember { mutableStateOf<List<RequestLogEntry>>(emptyList()) }
    var selectedEntry by remember { mutableStateOf<RequestLogEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val detailSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun refresh() {
        scope.launch(Dispatchers.IO) { entries = container.requestLog.entries(conversationId) }
    }
    LaunchedEffect(conversationId) { refresh() }

    // F4: xuất cả chat ra file .md — user chọn chỗ lưu bằng hộp chọn file
    // của hệ thống; đọc lại log lúc ghi để luôn lấy bản mới nhất.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val current = container.requestLog.entries(conversationId)
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val text = buildString {
                    append("# Request log")
                    if (conversationId == null) append(" (older logs)")
                    append("\n\nExported $date.\n\n")
                    append(current.joinToString("\n\n---\n\n") { it.toMarkdown() })
                    append("\n")
                }
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    ?: error("Could not open the file")
            }.isSuccess
            launch(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    if (ok) "Log exported" else "Export failed",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Log") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = {
                        if (entries.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                                    exportLauncher.launch(
                                        if (conversationId == null) "request-log-older-$date.md"
                                        else "request-log-$date.md",
                                    )
                                },
                            ) { Text("Export") }
                        }
                    },
                )
            },
        ) { padding ->
            // Đáy cuộn (03/12/2026): khoảng trống NẰM TRONG khung cuộn,
            // như màn Members — thẻ cuối nằm hẳn trên dải đáy.
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                item {
                    Text(
                        "Log",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                }
                item {
                    SettingsCardShell {
                        ListItem(
                            modifier = Modifier.fillMaxWidth(),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("Log") },
                            trailingContent = {
                                Switch(checked = logEnabled, onCheckedChange = { settings.setRequestLogEnabled(it) })
                            },
                        )
                    }
                }
                item {
                    Text(
                        "Entries",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                    )
                }
                item {
                    SettingsCardShell {
                        Column {
                            when {
                                !logEnabled -> {
                                    Text(
                                        "Log is off",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                                entries.isEmpty() -> {
                                    Text(
                                        "No entries",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                                else -> {
                                    entries.forEachIndexed { index, e ->
                                        SettingsRow(title = entryRowLabel(e), value = entryRowValue(e)) { selectedEntry = e }
                                        if (index < entries.lastIndex) SettingsRowDivider()
                                    }
                                }
                            }
                        }
                    }
                }
                if (entries.isNotEmpty()) {
                    item {
                        TextButton(
                            onClick = { confirmClear = true },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) {
                            Text("Clear log", color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        if (confirmClear) {
            SettingsConfirmSheet(
                title = "Clear the log?",
                message = "All ${entries.size} logged request(s) will be deleted from this device.",
                confirmLabel = "Clear",
                onConfirm = {
                    confirmClear = false
                    scope.launch(Dispatchers.IO) {
                        container.requestLog.clear(conversationId)
                        withContext(Dispatchers.Main) {
                            entries = emptyList()
                            Toast.makeText(context, "Log cleared", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onDismiss = { confirmClear = false },
            )
        }
        val detail = selectedEntry
        if (detail != null) {
            ModalBottomSheet(
                onDismissRequest = { selectedEntry = null },
                sheetState = detailSheetState,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SettingsSheetHeader(entryDetailTitle(detail), onDismiss = { selectedEntry = null })
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        item { SettingsSheetKeyValue("Provider", detail.provider) }
                        item { SettingsSheetKeyValue("Model", detail.model) }
                        item { SettingsSheetKeyValue("Status", "HTTP ${detail.httpStatus ?: "?"}") }
                        item { SettingsSheetKeyValue("Prompt tokens", detail.usage?.inputTokens?.toString() ?: "not reported") }
                        item { SettingsSheetKeyValue("Completion tokens", detail.usage?.outputTokens?.toString() ?: "not reported") }
                        if (detail.error != null) {
                            item {
                                Text(
                                    "Error: ${detail.error}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (detail.note != null) {
                            item { Text(detail.note, style = MaterialTheme.typography.bodySmall) }
                        }
                        item {
                            Spacer(Modifier.height(8.dp))
                            Text("Request", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            ExpandableText(detail.requestBody, previewChars = 2000)
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(detail.requestBody))
                                    refresh()
                                },
                            ) { Text("Copy request") }
                        }
                        item {
                            Text("Response", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            if (detail.responseText.isNullOrBlank()) {
                                Text("(no response recorded)", style = MaterialTheme.typography.bodySmall)
                            } else {
                                ExpandableText(detail.responseText, previewChars = 2000)
                            }
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(detail.toMarkdown()))
                                    refresh()
                                },
                            ) { Text("Copy turn") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** Giờ chỉ (HH:mm) cho hàng mục trong thẻ Entries. */
private fun timeOnly(ms: Long): String =
    if (ms <= 0) "?" else SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))

/** Nhãn một hàng mục: "Naming · Turn 1 · 16:17" (thẻ naming riêng 29/11/2026). */
private fun entryRowLabel(e: RequestLogEntry): String = buildString {
    if (e.kind == REQUEST_LOG_KIND_NAMING) append("Naming · ")
    if (e.turnNo != null) append("Turn ${e.turnNo} · ")
    append(timeOnly(e.timeMillis))
}

/** Giá trị một hàng mục: "HTTP 200 · 2.1k tok" (token thật hãng báo). */
private fun entryRowValue(e: RequestLogEntry): String {
    val http = "HTTP ${e.httpStatus ?: "?"}"
    val u = e.usage ?: return "$http · [usage] not reported"
    val total = (u.inputTokens ?: 0) + (u.outputTokens ?: 0)
    return "$http · ${formatTokens(total)} tok"
}

/** Tiêu đề sheet chi tiết: "Turn 1 · 2026-12-04 16:17". */
private fun entryDetailTitle(e: RequestLogEntry): String = buildString {
    if (e.kind == REQUEST_LOG_KIND_NAMING) append("Naming · ")
    if (e.turnNo != null) append("Turn ${e.turnNo} · ")
    append(fmtTime(e.timeMillis))
}
