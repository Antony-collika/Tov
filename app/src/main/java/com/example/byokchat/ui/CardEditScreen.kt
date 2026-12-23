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
import com.example.byokchat.data.ProviderType
import com.example.byokchat.chat.SubAgentRunner
import com.example.byokchat.tools.SubAgentTools
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val VARS_HELP = "You can use {date}, {time}, {model} and {provider} — they are replaced when sending. " +
    "Note: {time} changes every minute, so the AI's cache is not reused while it is in the prompt."

/** Nội dung giải thích sau icon ⓘ (06/12/2026, Duy): các dòng này dời
 * khỏi màn chính, chỉ hiện khi bấm ⓘ. */
private const val FILE_HELP = "Re-read on every send. Saving here writes back to the file."
private const val ROLE_SYSTEM_HELP = "Sent as part of the system prompt."
private const val ROLE_USER_HELP = "Sent as a message from you, at this card's position in the list."

/** File mẫu vừa tạo, đang chờ hỏi có thay prompt không. */
private data class CreatedTemplate(val uri: String, val content: String, val pathText: String)

/** Hàng nhãn trên một ô dài: tên + icon ⓘ + (tùy chọn) nút mở rộng toàn màn hình. */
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

/** Sửa một thẻ trong Request panel (Đợt C). */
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
    // Đợt D: file mà thẻ trỏ tới (trống = không trỏ file).
    var file by remember(cardId) { mutableStateOf(card?.file.orEmpty()) }
    var fileError by remember(cardId) { mutableStateOf<String?>(null) }
    // RCP (17/11/2026): thẻ System/Free nhập một chiều từ file ngoài,
    // như cấu hình sub-agent — ghi chú hiện khi file vừa điền vào ô text.
    var syncNote by remember(cardId) { mutableStateOf<String?>(null) }
    // RCP (17/11/2026): thẻ Tools chọn trong app — UID các tool đã chọn
    // (thứ tự offer tính lúc gửi theo nhóm + registry, không phải thứ tự
    // tích). Thẻ chưa có lựa chọn đã lưu thì mặc định chọn hết (xem
    // RequestCard.effectiveSelectedToolUids); bỏ hết tick rồi Save thì
    // lưu rỗng = 0 tools, khác với chưa lưu (sửa 17/11/2026).
    val allToolUids = remember { container.registry.all.map { it.uid } }
    val initialSelectedUids = remember(cardId) {
        if (card?.kind == CardKind.TOOLS) card.effectiveSelectedToolUids(allToolUids).toSet()
        else card?.selectedToolUids?.toSet().orEmpty()
    }
    var selectedUids by remember(cardId) { mutableStateOf(initialSelectedUids) }
    var showToolPicker by remember(cardId) { mutableStateOf(false) }
    // Đợt 6: thẻ Metadata — giá trị lưu toàn cục ở SettingsRepository (trừ
    // max tokens, theo từng provider). Chỉ hiện trường nào hãng đang dùng
    // hỗ trợ; trường hãng không có thì ẩn, không gửi bừa.
    val savedMetadata = container.settings.metadata.value
    val currentProvider = container.settings.currentModelProvider()
    val providerType = currentProvider?.type
    val currentModel = container.settings.currentModel.value
    var effort by remember(cardId) { mutableStateOf(savedMetadata.effort) }
    var stopText by remember(cardId) { mutableStateOf(savedMetadata.stopSequences.joinToString("\n")) }
    // Đặt tên + icon tự động (28/11/2026): option toàn app, mặc định tắt,
    // lưu ở SettingsRepository (không phải trong thẻ — thẻ chỉ là chỗ mở màn).
    var autoName by remember(cardId) { mutableStateOf(container.settings.autoNameConversations.value) }
    // Model cho request phụ đặt tên (29/11/2026, Duy): null = theo model
    // chính đang chọn (mặc định); chọn tay thì lưu cặp (provider, model).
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
    // Hộp ⓘ (06/12/2026, Duy): giải thích dài dời khỏi màn chính, bấm
    // icon mới xem — (tiêu đề, nội dung); null = không mở hộp nào.
    var infoDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    // Ô text dài mở rộng toàn màn hình (06/12/2026, Duy): true = đang
    // mở dialog toàn màn hình cho ô System prompt / Text.
    var textExpanded by remember { mutableStateOf(false) }
    // Tạo mẫu (06/12/2026, Duy): file vừa tạo đang chờ hỏi có thay
    // prompt không; đường dẫn file vừa tạo để báo trong popup.
    var templateAsk by remember { mutableStateOf<CreatedTemplate?>(null) }
    var templateCreatedPath by remember { mutableStateOf<String?>(null) }

    /**
     * RCP (17/11/2026): thẻ System/Free nhập một chiều từ file ngoài,
     * như cấu hình sub-agent — CHỈ ở đây, không watcher: lúc mở màn,
     * đọc file một lần; nội dung khác văn bản đã lưu thì file thắng và
     * điền vào ô text; lỗi đọc thì báo lỗi, giữ văn bản đã lưu. Save
     * không ghi lại file (Duy 07/12/2026). Đọc lại file mỗi lần gửi
     * (resolveFiles) vẫn là lưới an toàn.
     */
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

    /** Đọc file vừa chọn và điền nội dung vào ô text (như agent: 'Filled from the linked file.'). */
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
    // Đợt fix 11/11/2026 (I1): file thẻ trỏ tới có thể ở bất cứ đâu, đuôi
    // bất kỳ — không còn kiểm tra đuôi .md nữa.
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
    // Thẻ Time/Last turn không có gì để Save (sửa trực tiếp hoặc chỉ đọc).
    // Thẻ Tools CÓ Save (danh sách file) từ Đợt E.
    val hasSave = card != null && card.kind != CardKind.TIME && card.kind != CardKind.LAST_TURN

    BackHandler(enabled = dirty) { confirmDiscard = true }
    val goBack: () -> Unit = { if (dirty) confirmDiscard = true else onBack() }

    /** Lưu nội dung thẻ đã sửa (trừ Metadata — xem save()). */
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
                // RCP (17/11/2026): thẻ System/Free luôn giữ liên kết file
                // đã chọn (trống = không trỏ file). Thẻ Tools lưu danh sách
                // uid đã chọn (nhóm + registry); file cũ (nếu thẻ cũ còn
                // trỏ) thì bỏ — đường gửi không đọc file nữa.
                file = if (c.kind == CardKind.TOOLS) null
                else file.trim().ifEmpty { null },
                selectedToolUids = if (c.kind == CardKind.TOOLS) {
                    // Đợt wake/tools (06/12/2026): 2 tool sub-only không
                    // bao giờ lưu vào lựa chọn của thẻ — dọn cả dữ liệu cũ
                    // còn kẹt wake_agent từ trước khi sheet hiện nó ra.
                    container.registry.all.map { tool -> tool.uid }
                        .filter {
                            it in selectedUids &&
                                it != SubAgentTools.WAKE_TOOL_UID &&
                                it != SubAgentRunner.SEND_TOOL_UID
                        }
                } else it.selectedToolUids,
            )
        }
        if (goBack) onBack()
    }

    fun save() {
        val c = card ?: return
        // One-way import (Duy 07/12/2026): thẻ System/Free có file thì
        // Save chỉ lưu văn bản vào thẻ — không ghi lại file nữa.
        // Đợt 6: thẻ Metadata không lưu vào thẻ (thẻ chỉ là vị trí cố định):
        // giá trị lưu toàn cục ở SettingsRepository, max tokens lưu theo
        // provider đang dùng (như màn sửa provider).
        if (c.kind == CardKind.METADATA) {
            container.settings.setMetadata(
                MetadataParams(
                    effort = effort,
                    stopSequences = stopLines.take(4),
                    // Legacy reasoning switches are ignored; automatic
                    // history-integrity policy decides resend/cut.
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

    /**
     * Tạo file mẫu MỚI trong Storage/template/ rồi (tùy prompt đang có
     * gì) trỏ thẻ tới URI của file đó (chỉ thẻ System/Free — thẻ Tools
     * không còn file nữa, RCP 17/11/2026). Tên gốc: thẻ System là
     * `system_prompt.md`, thẻ Free là `<tên-thẻ>_template.md`; trùng tên
     * thì tự thêm số, vd system_prompt_(01).md — KHÔNG dùng lại hay ghi
     * đè file cũ (quyết định 13/11/2026). Thẻ lưu URI content:// của
     * file (đường file ngoài đã có sẵn), không lưu đường dẫn tương đối
     * trong playground.
     *
     * Luồng (Duy, 06/12/2026): tạo file xong báo bằng popup kèm đường
     * dẫn. Prompt đang trống thì tự link file mẫu và hiện chữ lên.
     * Prompt đã có chữ thì HỎI có thay prompt bằng default prompt
     * không — Không: chỉ tạo file + báo đã tạo, không đè prompt cũ;
     * Có: link vào file mới và điền chữ mẫu. Không đoán ý user nữa.
     */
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
                // Quyền đọc file con trong cây Storage: thường đã có sẵn từ
                // quyền của cả cây; giữ thêm cho chắc — lỗi ở đây không phải
                // lỗi (handoff §4.9), chỉ cần đọc lại được là đủ.
                runCatching { container.fs.takeCardFilePermission(doc.uri) }
                container.fs.readCardFile(uriString)
                // Đường dẫn hiện cho user: tên thư mục storage + đường dẫn
                // tương đối trong đó (vd "Tov storage/template/system_prompt.md").
                val folderName = container.fs.sessionRootOrNull()?.name ?: "storage"
                uriString to "$folderName/$relPath"
            }.onSuccess { (uriString, pathText) ->
                withContext(Dispatchers.Main) {
                    fileError = null
                    if (text.isBlank()) {
                        // Prompt trống: link luôn file mẫu và hiện chữ lên.
                        file = uriString
                        text = content
                        syncNote = "Filled from the new template file."
                        templateCreatedPath = pathText
                    } else {
                        // Prompt đã có chữ: hỏi trước, không đoán.
                        templateAsk = CreatedTemplate(uriString, content, pathText)
                    }
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { fileError = e.message ?: "Could not create the file." }
            }
        }
    }

    /** Mở file đã trỏ bằng app ngoài (trình soạn .md) — dùng helper chung (OpenFile.kt). */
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
                // Round 2 (D28, Duy 02/12/2026): 8dp at the top, like the
                // other sub-screens — the first row used to sit flush
                // against the top bar (0dp).
                // P1 (Duy 07/12/2026): imePadding so the inline System
                // prompt / Text fields can be scrolled above the keyboard
                // — without it they slide under it on edge-to-edge
                // (adjustResize no longer shrinks the window). The
                // full-screen dialog already has imePadding; this is only
                // for the inline fields.
                Modifier.fillMaxSize().padding(padding).padding(start = 16.dp, end = 16.dp, top = 8.dp).verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (card.kind) {
                    CardKind.METADATA -> {
                        // Metadata is a list, like the agent settings screen:
                        // one row per setting, each opening an editor sheet.
                        // Edits only touch the draft; the top-bar Save writes
                        // to SettingsRepository (see save()).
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
                        // Đợt 8: ô Name (lưu vào label đã có; tên hiện trên Panel).
                        // Hộp nhập (06/12/2026, Duy): nền là màu thẻ, như 2 ô
                        // màn Members — chữ luôn nằm trên nền ô nhập.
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
                        // RCP (17/11/2026): không còn chọn 1 trong 2 nguồn nữa —
                        // luôn có ô text VÀ mục File, nhập một chiều: mở màn
                        // thì file điền vào ô, Save chỉ lưu trong app.
                        // Ô cao 10 dòng, có nút mở rộng toàn màn hình (06/12/2026).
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
                        // RCP (17/11/2026): như thẻ System — luôn có ô text VÀ
                        // mục File, nhập một chiều.
                        // Ô cao 10 dòng, có nút mở rộng toàn màn hình (06/12/2026).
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
                        // Đợt 4: đường vào màn Messages — quản lý từng lượt của cuộc này.
                        if (onOpenMessages != null) {
                            Text("Messages of this chat", style = MaterialTheme.typography.labelLarge)
                            OutlinedButton(onClick = onOpenMessages) { Text("Manage messages of this chat") }
                        }
                    }
                    CardKind.TOOLS -> {
                        // RCP (17/11/2026): thẻ Tools chỉ chọn trong app — danh
                        // sách uid, KHÔNG còn file tools.md. Hai tầng tách riêng:
                        // tầng quyền ở Settings/Manage Tools, tầng chọn ở đây.
                        // Chưa có lựa chọn đã lưu thì mặc định chọn hết; bỏ hết
                        // tick rồi Save thì không offer tool nào (như tắt thẻ).
                        TextButton(onClick = { showToolPicker = true }) { Text("Choose tools") }
                        if (showToolPicker) {
                            ToolPickerSheet(
                                // Đợt wake/tools (06/12/2026): sheet hiện
                                // TẤT CẢ tools — wake_agent và send_message
                                // vẫn hiện nhưng khóa xám không tích được
                                // (sub-only); picker tự trừ chúng khỏi tập
                                // chọn nên khóa là thật trong code.
                                tools = container.registry.all,
                                selected = selectedUids,
                                onSelectionChange = { selectedUids = it },
                                onDismiss = { showToolPicker = false },
                                isMain = true,
                            )
                        }
                        val namesByUid = container.registry.all.associate { it.uid to it.defaultName }
                        Text(
                            toolSelectionSummary(selectedUids, namesByUid),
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
            // Metadata editor sheets — outside the scrolling list, so the
            // bottom sheets are not clipped by it.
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

        // Hộp hỏi khi Back mà chưa lưu (Duy, 30/11/2026): 3 lựa chọn —
        // Save (lưu rồi thoát), Discard (thoát không lưu), Cancel (ở lại
        // sửa tiếp). Chạm ngoài hộp / nút Back của máy = Cancel (ở lại).
        // Nút Save khóa khi chưa hợp lệ, giống nút Save góc phải trên, nên
        // không bao giờ lưu trạng thái sai hay thoát mà chưa lưu xong; ô
        // nào sai đã đánh dấu đỏ trong form. Tiêu đề và câu mô tả giữ
        // nguyên.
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

        // Hộp giải thích sau icon ⓘ (06/12/2026, Duy).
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

        // Hỏi có thay prompt bằng default prompt không (06/12/2026, Duy):
        // file mẫu đã tạo rồi; Không = chỉ tạo file, giữ prompt cũ (vẫn
        // báo đã tạo); Có = link vào file mới và điền chữ mẫu. Chạm ngoài
        // hộp / Back = Không thay.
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

        // Popup báo đã tạo file mẫu, kèm đường dẫn (06/12/2026, Duy).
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

        // Ô text dài mở rộng toàn màn hình (06/12/2026, Duy): sửa thẳng
        // vào nháp của màn, Done chỉ thu lại (vẫn phải Save mới lưu).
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
    // Card form (Duy 02/12/2026): the row is a SettingsCard-style card, so
    // its white ListItem background no longer covers the Ocean scene. The
    // Switch stays the only control — the card itself is not clickable.
    // bottomPadding: the Metadata list has no spacing of its own (dividers
    // only), so its cards need the 10dp gap here; the History list already
    // has spacedBy(12.dp), so its cards use the default 0dp.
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

/** Which editor sheet is open on the reorganized Metadata screen. */
private enum class MetadataSheet { EFFORT, MAX_TOKENS, STOP_PHRASES }

/** One row in the Metadata list: title + current value + chevron, no description line. */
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

/** Effort sheet: pick one reasoning level. Selecting applies it to the draft at once. */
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

/** Longest-answer sheet: one number field + Done. Only numbers of 256 or more are accepted. */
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

/**
 * Thẻ Time: BẬT = chèn dòng giờ vào cuối system; TẮT = không chèn
 * (Đợt 2, quyết định 1). Không còn chọn mode cho time.now ở đây: mode
 * AUTO/ASK/OFF vẫn tồn tại cho các tool khác ở tầng quản lý tool, nhưng
 * thẻ Time không ghi vào ToolPrefs nữa.
 */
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

/** Nội dung mẫu cho file .md mới của thẻ (Đợt D). */
private fun templateText(kind: CardKind): String = when (kind) {
    CardKind.SYSTEM -> "# System prompt\n\nWrite the instructions for the AI here. This file is read again on every send, so edits take effect immediately.\n\nYou can use {date}, {time}, {model} and {provider}.\n"
    else -> "# Note for the AI\n\nWrite here what the AI should know. This file is read again on every send.\n"
}

/**
 * Chọn tên file mẫu chưa trùng trong thư mục template (logic thuần, có test
 * riêng — quyết định 13/11/2026: mỗi lần bấm "Create template" là một file
 * mới). Tên gốc còn trống thì dùng luôn; trùng thì thêm số, vd
 * tools_template.md → tools_template_(01).md → _(02)... Số đệm 2 chữ số.
 */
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

/**
 * Mục "File" trong màn sửa thẻ System/Free (Đợt D, nút "Change file" thêm ở
 * Đợt 8). Đợt fix 11/11/2026 (A1): theo mẫu FPilot — không còn ô gõ đường
 * dẫn tay (khi đã chọn file thì ô đó vẫn còn là điểm Duy chê); chỉ hiện tên
 * file đã chọn dạng chữ + các nút TextButton xếp dọc (Choose/Change file,
 * Open file chỉ khi đã có file, Create template).
 */
@Composable
private fun FileSection(
    file: String,
    fileError: String?,
    onCreateTemplate: () -> Unit,
    onOpenFile: () -> Unit,
    /** File vừa chọn bằng hộp chọn của hệ thống (URI file ngoài, hoặc đường dẫn tương đối trong playground — thẻ cũ). */
    onFilePicked: (String) -> Unit,
    /** File đã chọn không dùng được (không giữ được quyền, ...). */
    onPickError: (String) -> Unit,
    /** Gỡ liên kết file (null = không cho gỡ); văn bản trong thẻ giữ nguyên. */
    onUnlink: (() -> Unit)? = null,
    /** Mở hộp giải thích về mục File (icon ⓘ). */
    onInfoClick: () -> Unit,
) {
    val fs = LocalContext.current.container.fs
    val pickFile = rememberCardFilePicker(onPicked = onFilePicked, onPickError = onPickError)
    // Đợt fix 11/11/2026 (I1): tên hiển thị của file ngoài (URI) phải tra
    // qua nhà cung cấp nên đọc nền; chưa tra xong thì hiện đoạn cuối của
    // giá trị đã lưu.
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

