package com.example.byokchat.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.container
import com.example.byokchat.data.CustomHeader
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.ProviderType
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Provider settings (redesigned 06/12/2026, Duy): the provider is set up,
 * not "edited" — title "Provider settings" (new: "Add provider"). Two
 * summary cards open bottom sheets (~75% of the screen, like the tool
 * picker): Provider info (type, name, key, base URL, Advanced headers)
 * and Configuration (context limit, max reply length). Fetch models and
 * Delete sit at the end, in that order. No "Use as default" — the user
 * picks the model on the chat screen, and there is no disable, so the
 * default/active concept is gone entirely (Duy 06/12/2026). Save stays
 * in the top bar; Back with unsaved changes asks Save | Discard | Cancel.
 */
private enum class ProviderSheet { INFO, CONFIG }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderEditScreen(providerId: String?, newType: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val settings = context.container.settings
    val existing: ProviderConfig? = remember { providerId?.let { settings.provider(it) } }
    val type = existing?.type ?: runCatching { ProviderType.valueOf(newType ?: "") }.getOrDefault(ProviderType.OPENAI)
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf(existing?.name ?: type.label.substringBefore(" (")) }
    var apiKey by remember { mutableStateOf(existing?.apiKey ?: "") }
    var showKey by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf(existing?.baseUrl ?: "") }
    val models = remember { mutableStateListOf<String>().apply { addAll(existing?.models ?: emptyList()) } }
    var contextText by remember { mutableStateOf(existing?.contextTokens?.takeIf { it > 0 }?.toString() ?: "") }
    var maxOutText by remember { mutableStateOf((existing?.maxOutputTokens ?: 8192).toString()) }
    // Đợt 7: include_usage theo từng provider — chỉ có ý nghĩa với loại
    // Custom (OpenAI Responses và Gemini tự gửi usage).
    // Provider mới mặc định bật.
    var includeUsage by remember { mutableStateOf(existing?.includeUsage ?: true) }
    // Header HTTP tùy chỉnh (mục Advanced): mở sẵn khi provider đã có
    // header, thu gọn khi chưa có.
    val headers = remember { mutableStateListOf<CustomHeader>().apply { addAll(existing?.customHeaders ?: emptyList()) } }
    var advancedExpanded by remember { mutableStateOf(existing?.customHeaders?.isNotEmpty() == true) }
    var fetching by remember { mutableStateOf(false) }
    /** Kết quả lần fetch gần nhất: null = chưa fetch. */
    var fetchMessage by remember { mutableStateOf<String?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var openSheet by remember { mutableStateOf<ProviderSheet?>(null) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    fun buildConfig(): ProviderConfig {
        val list = models.toList()
        return ProviderConfig(
            id = existing?.id ?: UUID.randomUUID().toString(),
            type = type,
            name = name.trim().ifBlank { type.label },
            apiKey = apiKey.trim(),
            baseUrl = baseUrl.trim(),
            models = list,
            contextTokens = contextText.trim().toIntOrNull() ?: 0,
            maxOutputTokens = maxOutText.trim().toIntOrNull()?.coerceAtLeast(256) ?: 8192,
            includeUsage = includeUsage,
            // Hàng có tên rỗng thì bỏ; tên và giá trị đều trim.
            customHeaders = headers.map { CustomHeader(it.name.trim(), it.value.trim()) }.filter { it.name.isNotBlank() },
        )
    }

    // Hộp Save | Discard | Cancel khi Back mà chưa lưu (quy tắc chung
    // 06/12/2026, như màn sửa thẻ): Save khóa khi chưa hợp lệ, giống
    // nút Save góc phải trên.
    val saveValid = (type != ProviderType.CUSTOM && apiKey.isNotBlank()) ||
        (type == ProviderType.CUSTOM && baseUrl.trim().startsWith("http"))
    val dirty = name != (existing?.name ?: type.label.substringBefore(" (")) ||
        apiKey != (existing?.apiKey ?: "") ||
        baseUrl != (existing?.baseUrl ?: "") ||
        models.toList() != (existing?.models ?: emptyList<String>()) ||
        contextText != (existing?.contextTokens?.takeIf { it > 0 }?.toString() ?: "") ||
        maxOutText != ((existing?.maxOutputTokens ?: 8192).toString()) ||
        includeUsage != (existing?.includeUsage ?: true) ||
        headers.toList() != (existing?.customHeaders ?: emptyList<CustomHeader>())
    BackHandler(enabled = dirty) { confirmDiscard = true }
    val goBack: () -> Unit = { if (dirty) confirmDiscard = true else onDone() }

    fun save() {
        val cfg = buildConfig()
        when {
            type == ProviderType.CUSTOM && !cfg.baseUrl.startsWith("http") ->
                toast("The Custom type needs a server address starting with http:// or https://")
            type != ProviderType.CUSTOM && cfg.apiKey.isBlank() ->
                toast("Please enter an API key.")
            else -> {
                settings.saveProvider(cfg)
                onDone()
            }
        }
    }

    fun fetchModels() {
        val cfg = buildConfig()
        if (cfg.effectiveBaseUrl().isBlank()) {
            toast("Enter the server address first.")
            return
        }
        scope.launch {
            fetching = true
            try {
                val list = ProviderFactory.create(cfg).listModels().distinct()
                models.clear()
                models.addAll(list)
                fetchFailed = false
                fetchMessage = "Fetched ${list.size} models. Pick a model in the chat input bar."
            } catch (e: Exception) {
                fetchFailed = true
                fetchMessage = "Failed to fetch models" + (e.message?.let { ": $it" } ?: "")
            } finally {
                fetching = false
            }
        }
    }

    // Tóm tắt cho 2 thẻ: tên · loại (+ số header), context · max reply.
    val displayName = name.trim().ifBlank { type.label }
    val infoSummary = displayName + " · " + type.label +
        if (headers.isNotEmpty()) " · ${headers.size} header(s)" else ""
    val configSummary = (if (contextText.isBlank()) "Auto context" else "$contextText tokens") +
        " · " + (if (maxOutText.isBlank()) "8192" else maxOutText) + " max reply"

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text(if (existing == null) "Add provider" else "Provider settings") },
                    navigationIcon = {
                        IconButton(onClick = goBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        TextButton(onClick = { save() }) { Text("Save", fontWeight = FontWeight.Bold) }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsCardShell {
                    SettingsRow(
                        title = "Provider info",
                        value = infoSummary,
                        onClick = { openSheet = ProviderSheet.INFO },
                    )
                }
                SettingsCardShell {
                    SettingsRow(
                        title = "Configuration",
                        value = configSummary,
                        onClick = { openSheet = ProviderSheet.CONFIG },
                    )
                }
                Button(
                    enabled = !fetching,
                    onClick = ::fetchModels,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (fetching) CircularProgressIndicator(Modifier.padding(end = 8.dp).heightIn(max = 18.dp), strokeWidth = 2.dp)
                    Text("Fetch models")
                }
                fetchMessage?.let { msg ->
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (fetchFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
                if (existing != null) {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Delete this provider", color = MaterialTheme.colorScheme.error) }
                }
                // Đáy cuộn (03/12/2026): một khoảng trống duy nhất NẰM TRONG
                // khung cuộn, như màn Members — mục cuối nằm hẳn trên dải đáy
                // trong mọi trường hợp (mới/cũ, OpenAI hay không).
                Spacer(Modifier.height(16.dp))
            }
        }

        when (openSheet) {
            ProviderSheet.INFO -> ProviderInfoSheet(
                type = type,
                name = name,
                onNameChange = { name = it },
                apiKey = apiKey,
                onApiKeyChange = { apiKey = it },
                showKey = showKey,
                onToggleShowKey = { showKey = !showKey },
                baseUrl = baseUrl,
                onBaseUrlChange = { baseUrl = it },
                effectiveBaseUrl = existing?.effectiveBaseUrl() ?: ProviderConfig("", type, "").effectiveBaseUrl(),
                headers = headers,
                advancedExpanded = advancedExpanded,
                onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                onDismiss = { openSheet = null },
            )
            ProviderSheet.CONFIG -> ProviderConfigSheet(
                type = type,
                contextText = contextText,
                onContextTextChange = { contextText = it },
                maxOutText = maxOutText,
                onMaxOutTextChange = { maxOutText = it },
                includeUsage = includeUsage,
                onIncludeUsageChange = { includeUsage = it },
                onDismiss = { openSheet = null },
            )
            null -> {}
        }
    }

    if (confirmDelete && existing != null) {
        ConfirmDialog(
            title = "Delete provider?",
            message = "\"${existing.name}\" and its saved API key will be removed from this device. Existing conversations are kept.",
            confirmLabel = "Delete",
            onConfirm = { settings.deleteProvider(existing.id); confirmDelete = false; onDone() },
            onDismiss = { confirmDelete = false },
        )
    }

    // Hộp hỏi khi Back mà chưa lưu (Duy, 06/12/2026): 3 lựa chọn —
    // Save (lưu rồi thoát), Discard (thoát không lưu), Cancel (ở lại
    // sửa tiếp). Chạm ngoài hộp / nút Back của máy = Cancel (ở lại).
    // Nút Save khóa khi chưa hợp lệ, giống nút Save góc phải trên.
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Your edits to this provider have not been saved.") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        enabled = saveValid,
                        onClick = { confirmDiscard = false; save() },
                    ) { Text("Save", fontWeight = FontWeight.Bold) }
                    TextButton(onClick = { confirmDiscard = false; onDone() }) {
                        Text("Discard")
                    }
                    TextButton(onClick = { confirmDiscard = false }) {
                        Text("Cancel")
                    }
                }
            },
        )
    }
}

/**
 * Sheet Provider info (~75% chiều cao màn hình, như sheet chọn tools):
 * các trường sửa thẳng vào nháp của màn (chưa lưu cho tới khi bấm Save
 * trên thanh top); nút Save ở đáy sheet chỉ đóng sheet lại. Loại
 * provider cố định lúc tạo (chọn ở danh sách provider) nên chỉ hiện,
 * không sửa được.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderInfoSheet(
    type: ProviderType,
    name: String,
    onNameChange: (String) -> Unit,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    showKey: Boolean,
    onToggleShowKey: () -> Unit,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    effectiveBaseUrl: String,
    headers: SnapshotStateList<CustomHeader>,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.75f).navigationBarsPadding(),
        ) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsSheetHeader("Provider info", onDismiss)
                SettingsRow(title = "Type", value = type.label)
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = onApiKeyChange,
                    label = { Text(if (type == ProviderType.CUSTOM) "API key (leave empty if the server does not need one)" else "API key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton(onClick = onToggleShowKey) { Text(if (showKey) "Hide" else "Show") } },
                    supportingText = { Text("Encrypted and stored only on this device.") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = onBaseUrlChange,
                    label = { Text(if (type == ProviderType.CUSTOM) "Server address (required)" else "Server address (optional)") },
                    placeholder = { Text(effectiveBaseUrl) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Advanced: header HTTP tùy chỉnh, gửi kèm mọi request tới
                // provider này (giống FPilot). Mở sẵn khi đã có header.
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onToggleAdvanced() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Advanced", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Icon(
                        if (advancedExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (advancedExpanded) "Collapse" else "Expand",
                    )
                }
                if (advancedExpanded) {
                    Text("Custom HTTP headers", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Sent on every request to this provider",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    headers.forEachIndexed { index, header ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = header.name,
                                onValueChange = { headers[index] = header.copy(name = it) },
                                label = { Text("Header name") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = header.value,
                                onValueChange = { headers[index] = header.copy(value = it) },
                                label = { Text("Value") },
                                singleLine = true,
                                modifier = Modifier.weight(1.2f).padding(start = 8.dp),
                            )
                            IconButton(onClick = { headers.removeAt(index) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove header")
                            }
                        }
                    }
                    TextButton(onClick = { headers.add(CustomHeader("", "")) }) { Text("+ Add row") }
                }
            }
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) { Text("Save") }
        }
    }
}

/**
 * Sheet Configuration (~75% chiều cao màn hình, như sheet chọn tools):
 * giới hạn context, độ dài trả lời tối đa, và (chỉ loại Custom) xin
 * số token thật. Sửa thẳng vào nháp của màn; nút Save ở đáy sheet chỉ
 * đóng sheet lại.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderConfigSheet(
    type: ProviderType,
    contextText: String,
    onContextTextChange: (String) -> Unit,
    maxOutText: String,
    onMaxOutTextChange: (String) -> Unit,
    includeUsage: Boolean,
    onIncludeUsageChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.75f).navigationBarsPadding(),
        ) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsSheetHeader("Configuration", onDismiss)
                OutlinedTextField(
                    value = contextText,
                    onValueChange = { onContextTextChange(it.filter(Char::isDigit)) },
                    label = { Text("Context limit (tokens) – leave empty to auto-detect") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = maxOutText,
                    onValueChange = { onMaxOutTextChange(it.filter(Char::isDigit)) },
                    label = { Text("Maximum reply length (tokens)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                // Chỉ loại Custom mới có trường này: OpenAI Responses tự
                // gửi usage trong event response.completed, Gemini tự gửi
                // usage nên không cần xin thêm, ẩn hẳn để user không nhầm.
                if (type == ProviderType.CUSTOM) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Ask for real token counts")
                            Text(
                                "Shows real token counts in the log. Turn it off if requests fail.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = includeUsage, onCheckedChange = onIncludeUsageChange)
                    }
                }
            }
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) { Text("Save") }
        }
    }
}
