package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.Role
import com.example.byokchat.ai.ToolDef
import com.example.byokchat.chat.AssembledMessage
import com.example.byokchat.chat.AssembledRequest
import com.example.byokchat.chat.SystemSource
import com.example.byokchat.chat.TokenEstimator
import com.example.byokchat.container
import com.example.byokchat.data.ProviderType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** Văn bản dài thì thu gọn, bấm để đọc hết (dùng chung cho Inspector và Request log). */
@Composable
internal fun ExpandableText(text: String, previewChars: Int = 500) {
    var expanded by remember { mutableStateOf(false) }
    val shown = if (expanded || text.length <= previewChars) text else text.take(previewChars) + "…"
    Column {
        Text(shown, style = MaterialTheme.typography.bodySmall)
        if (text.length > previewChars) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Show less" else "Show all (${text.length} characters)")
            }
        }
    }
}

/** "Preview request": đúng thứ sẽ gửi cho AI ở lần gửi kế tiếp, kèm nhãn nguồn và token ước lượng. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestInspectorScreen(conversationId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val clipboard = LocalClipboardManager.current
    val vm: ChatViewModel = viewModel(key = conversationId, factory = viewModelFactory {
        initializer { ChatViewModel(container, conversationId) }
    })
    var preview by remember { mutableStateOf<PreviewResult?>(null) }
    var loading by remember { mutableStateOf(true) }
    // Bố cục không hợp lệ thì Inspector hiện request của bố cục mặc định + báo lỗi.
    val layoutError by container.layoutStore.layoutError.collectAsState()
    val fileErrors by container.layoutStore.fileErrors.collectAsState()
    LaunchedEffect(conversationId) {
        preview = vm.previewAssembled()
        loading = false
    }
    // Đọc DB trực tiếp (xem ChatViewModel.previewAssembled) nên một lần gọi là đủ.
    val ready = preview as? PreviewResult.Ready
    val assembled = ready?.request

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Preview request") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = {
                        val a = assembled
                        if (a != null && ready != null) {
                            TextButton(onClick = { clipboard.setText(AnnotatedString(inspectorMarkdown(a, ready))) }) { Text("Copy") }
                        }
                    },
                )
            },
        ) { padding ->
            val p = preview
            when {
                loading -> Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) { Text("Loading…") }
                p is PreviewResult.Unavailable -> Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                    Text(
                        when (p.reason) {
                            PreviewUnavailable.CONVERSATION_NOT_FOUND ->
                                "This chat no longer exists, so there is nothing to preview."
                            PreviewUnavailable.NO_PROVIDER ->
                                "No AI provider is selected yet, so there is nothing to send. " +
                                    "Go to Settings → AI providers to add one, then tap the model name in the message box to choose a model."
                            PreviewUnavailable.PROVIDER_UNAVAILABLE ->
                                "The selected provider is no longer available (it may have been deleted). " +
                                    "Tap the model name in the message box to choose another one."
                            PreviewUnavailable.NO_MODEL ->
                                "No model is selected yet, so there is nothing to send. " +
                                    "Tap the model name in the message box to choose one."
                        }
                    )
                    if (fileErrors.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(fileErrors.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                }
                else -> Column(Modifier.fillMaxSize().padding(padding)) {
                    if (layoutError != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(
                                "Request panel problem: $layoutError Showing the default layout instead.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    if (fileErrors.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(
                                fileErrors.joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    InspectorContent(assembled!!, ready!!, Modifier.weight(1f))
                }
            }
    }
    }
}

/** Đợt provider 12/11/2026: dòng stop sequences — Responses API (OpenAI) không có param stop nên không gửi. */
private fun stopLine(metadata: MetadataParams, type: ProviderType): String =
    if (type == ProviderType.OPENAI) "Stop sequences: not sent — the Responses API doesn't support stop phrases"
    else "Stop sequences: " + if (metadata.stopSequences.isEmpty()) "none" else metadata.stopSequences.joinToString(", ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InspectorContent(a: AssembledRequest, ready: PreviewResult.Ready, modifier: Modifier = Modifier) {
    val providerName = ready.providerName
    val model = ready.model
    val metadata = ready.metadata
    val type = ready.providerType
    // Nhãn lượt lấy từ số lượt ổn định (Đợt 4) mà RequestAssembler tính từ
    // turnNo đã lưu, không đếm lại theo vị trí: tin user thứ k lấy số thứ k.
    // Lượt bị cắt (đứng đầu danh sách) giữ số của nó.
    var userIndex = 0
    var current = 0
    val numbered = a.messages.map { m ->
        if (m.message.role == Role.USER && m.message.modelVisible) {
            current = a.turnNumbers.getOrNull(userIndex)?.takeIf { it > 0 } ?: (userIndex + 1)
            userIndex++
        }
        current to m
    }
    val sentGroups = numbered.filter { it.second.sent }.groupBy({ it.first }, { it.second })
    val droppedGroups = numbered.filter { !it.second.sent && !it.second.message.reasoningCut }
        .groupBy({ it.first }, { it.second })
    val cutGroups = numbered.filter { !it.second.sent && it.second.message.reasoningCut }
        .groupBy({ it.first }, { it.second })
    // Hub (06/12/2026, Duy): màn hình chỉ còn thẻ Summary + thẻ Sections;
    // từng mục mở ra bottom sheet riêng. Tool không còn nằm trong
    // Messages — có khu vực Toolbox riêng.
    var openSheet by remember { mutableStateOf<InspectorSheet?>(null) }
    var selectedTool by remember { mutableStateOf<ToolDef?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Đợt 6: hiện đúng metadata lần gửi này dùng — cùng giá trị
    // ChatEngine gửi. Tool luôn được gửi đủ, với mọi hãng.
    // Đợt provider 12/11/2026 (Q6): truyền model để hiện đúng effort hãng
    // thực sự gửi (model không hỗ trợ effort thì không gửi).
    val effortValue = metadata.effortValueFor(type, model)
    val metadataRows = buildList {
        add("Model" to model)
        add(
            "Reasoning effort" to metadata.effectiveEffort(type).name.lowercase() +
                (if (effortValue != null) " (${metadata.effortFieldName(type)}: $effortValue)" else " (not sent — the provider uses its default)")
        )
        add("Max output tokens" to ready.maxOutputTokens.toString())
        add("Stream" to "On")
        add("Stop sequences" to if (metadata.stopSequences.isEmpty()) "None" else metadata.stopSequences.joinToString(", "))
        if (type == ProviderType.OPENAI) add("Request format" to "Responses API")
        add("Reasoning" to "Automatic by history integrity")
        add(
            "Earlier reasoning cut" to
                if (a.messages.any { it.message.reasoningCut }) "Yes — after history edit" else "No"
        )
        add("Tools offered" to "${a.toolDefs.size} tools")
    }
    val systemValue = if (a.systemParts.isEmpty()) "No prompt"
        else if (a.systemParts.size == 1) "1 part" else "${a.systemParts.size} parts"
    // Chỉ đếm tin user + assistant — tin tool không nằm trong Messages nữa.
    val sentVisible = sentGroups.values.flatten().count { it.message.role != Role.TOOL }
    val messagesValue = when {
        sentGroups.isEmpty() -> "No messages"
        sentGroups.size == 1 -> "Turn T${sentGroups.keys.first()} · $sentVisible"
        else -> "${sentGroups.size} turns · $sentVisible"
    }
    val messagesTitle = if (sentGroups.size == 1) "Messages — Turn T${sentGroups.keys.first()}" else "Messages"

    LazyColumn(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        item { InspectorSectionTitle("Summary") }
        item {
            SettingsCardShell {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SettingsSheetKeyValue("Provider", providerName)
                    SettingsRowDivider()
                    SettingsSheetKeyValue("Model", model)
                    SettingsRowDivider()
                    SettingsSheetKeyValue(
                        "Estimated tokens",
                        "${formatTokens(a.estimatedTokens)} " +
                            "(system ${formatTokens(TokenEstimator.text(a.system))} · " +
                            "history ${formatTokens(a.historyTokens)})",
                    )
                }
            }
        }
        item { InspectorSectionTitle("Sections") }
        item {
            SettingsCardShell {
                Column {
                    SettingsRow(title = "Metadata", value = "${metadataRows.size} fields") { openSheet = InspectorSheet.METADATA }
                    SettingsRowDivider()
                    SettingsRow(title = "System", value = systemValue) { openSheet = InspectorSheet.SYSTEM }
                    SettingsRowDivider()
                    SettingsRow(title = "Messages", value = messagesValue) { openSheet = InspectorSheet.MESSAGES }
                    SettingsRowDivider()
                    SettingsRow(title = "Toolbox", value = "${a.toolDefs.size} tools") { openSheet = InspectorSheet.TOOLBOX }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    // Bottom sheets cho từng mục trong thẻ Sections.
    val sheet = openSheet
    if (sheet != null) {
        ModalBottomSheet(
            onDismissRequest = { openSheet = null; selectedTool = null },
            sheetState = sheetState,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (sheet) {
                    InspectorSheet.METADATA -> {
                        SettingsSheetHeader("Metadata", onDismiss = { openSheet = null })
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            items(metadataRows) { (label, value) ->
                                SettingsSheetKeyValue(label, value)
                            }
                        }
                    }
                    InspectorSheet.SYSTEM -> {
                        SettingsSheetHeader("System", onDismiss = { openSheet = null })
                        if (a.systemParts.isEmpty()) {
                            Text("No system prompt.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                                items(a.systemParts) { part ->
                                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(
                                                if (part.source == SystemSource.USER_PROMPT) "You wrote" else "Added by the app",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            ExpandableText(part.text)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    InspectorSheet.MESSAGES -> {
                        SettingsSheetHeader(messagesTitle, onDismiss = { openSheet = null })
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            // Đợt provider 12/11/2026: OpenAI gửi dạng items của Responses API,
                            // không phải danh sách message thường — ghi rõ để user không nhầm.
                            if (type == ProviderType.OPENAI) {
                                item {
                                    Text(
                                        "Reasoning, messages and tool calls are replayed in order.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (sentGroups.isEmpty()) {
                                item { Text("No messages will be sent.", style = MaterialTheme.typography.bodySmall) }
                            } else {
                                sentGroups.forEach { (t, msgs) ->
                                    val visible = msgs.filter { it.message.role != Role.TOOL }
                                    if (visible.isNotEmpty()) {
                                        item { Text("Turn T$t", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                                        items(visible) { m -> MessageCard(t, m, type, a.toolDefs.isNotEmpty()) }
                                    }
                                }
                                item {
                                    Text(
                                        "Tool definitions are not part of Messages — see the Toolbox section.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(vertical = 8.dp),
                                    )
                                }
                            }
                            if (droppedGroups.isNotEmpty()) {
                                item {
                                    Spacer(Modifier.height(8.dp))
                                    Text("Not sent (over budget)", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "The oldest turns are left out so the chat fits the limit.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                droppedGroups.forEach { (t, msgs) ->
                                    val visible = msgs.filter { it.message.role != Role.TOOL }
                                    if (visible.isNotEmpty()) {
                                        item { Text("Turn T$t (not sent)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                                        items(visible) { m -> MessageCard(t, m, type, a.toolDefs.isNotEmpty()) }
                                    }
                                }
                            }
                            if (cutGroups.isNotEmpty()) {
                                item {
                                    Spacer(Modifier.height(8.dp))
                                    Text("Cut after history edit", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Retained in the app and logs, but not sent to the model. Edited questions and answers above are sent.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                cutGroups.forEach { (t, msgs) ->
                                    item { Text("Turn T$t (reasoning/tool rounds cut)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                                    items(msgs) { m -> MessageCard(t, m, type, a.toolDefs.isNotEmpty()) }
                                }
                            }
                        }
                    }
                    InspectorSheet.TOOLBOX -> {
                        val selected = selectedTool
                        if (selected == null) {
                            SettingsSheetHeader("Toolbox — ${a.toolDefs.size} tools", onDismiss = { openSheet = null })
                            if (a.toolDefs.isEmpty()) {
                                Text("No tools will be offered.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                                    items(a.toolDefs) { t ->
                                        Row(
                                            Modifier.fillMaxWidth().clickable { selectedTool = t }.padding(vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                t.name,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Icon(
                                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    "Tap a tool to see its description and parameters.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        } else {
                            ToolboxToolDetail(
                                tool = selected,
                                onBack = { selectedTool = null },
                                onDismiss = { openSheet = null; selectedTool = null },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/**
 * Preview phải thể hiện đúng lần gửi tiếp theo sẽ gửi (quyết định Duy
 * 12/11/2026): suy luận của một lượt chỉ được coi là "sẽ gửi" khi hãng
 * thật sự gửi lại nó — cùng luật với code gửi (ResponsesProvider cho
 * OpenAI, OpenAiProvider cho Custom). Trả null khi lượt này không có suy
 * luận để hiện. Gemini thought signatures are shown as sent/cut too.
 */
internal enum class ReasoningSendStatus {
    SENT,
    /** Pre-edit reasoning/tool rounds cut by history-integrity policy. */
    NOT_SENT_CUT_AFTER_EDIT,
    /** OpenAI replay no longer matches current assistant text. */
    NOT_SENT_REPLAY_MISMATCH,
    /** Custom: request không có tools nên reasoning_content không được gửi. */
    NOT_SENT_NO_TOOLS,
    /** Suy luận đã lưu là của hãng khác, hãng này không gửi lại được. */
    NOT_SENT_OTHER_PROVIDER,
    /** Chỉ còn chữ suy luận đọc được, không có item suy luận để gửi lại (OpenAI). */
    NOT_SENT_NO_REPLAY,
    /** Cả tin nhắn này cũng không được gửi (vượt ngân sách / ngoài số lượt). */
    NOT_SENT_MESSAGE_DROPPED,
}

/** Item có type cho trước có trong replay JSON đã lưu không (OpenAI). */
private fun replayHasItemType(replay: String?, itemType: String): Boolean {
    if (replay == null) return false
    val items = runCatching { Json.parseToJsonElement(replay).jsonArray }.getOrNull() ?: return false
    return items.any { (it as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == itemType }
}

/** Message text inside stored OpenAI replay, or null when replay has no message item. */
private fun replayMessageText(replay: String?): String? {
    if (replay == null) return null
    val items = runCatching { Json.parseToJsonElement(replay).jsonArray }.getOrNull() ?: return null
    val texts = items.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        if (o["type"]?.jsonPrimitive?.contentOrNull != "message") return@mapNotNull null
        val content = o["content"] as? kotlinx.serialization.json.JsonArray ?: return@mapNotNull ""
        content.joinToString("") { part ->
            (part as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
        }
    }
    return if (texts.isEmpty()) null else texts.joinToString("")
}

/**
 * Suy luận của tin này có được gửi ở lần gửi tiếp theo không — cùng luật
 * với code gửi, để Preview không nói sai:
 * - OpenAI (Responses): intact/future-epoch reasoning items resend
 *   automatically; pre-edit items are cut. Chỉ item của
 *   hãng openai mới dùng được. Replay JSON được ghi cho mọi câu trả lời
 *   (kể cả khi không suy luận) nên phải kiểm tra trong đó thật sự có item
 *   reasoning thì mới coi là "đã suy luận".
 * - Custom (Chat Completions): gửi reasoningText làm reasoning_content chỉ
 *   khi request có tools và suy luận là của hãng tương thích. Custom không
 *   dùng replay JSON.
 * - Gemini: thought signature resends when intact/future-epoch, cut after edit.
 */
internal fun reasoningSendStatus(
    m: AssembledMessage,
    type: ProviderType,
    toolsOffered: Boolean,
): ReasoningSendStatus? {
    val msg = m.message
    val hasText = !msg.reasoningText.isNullOrBlank()
    val replayHasReasoning = replayHasItemType(msg.reasoningReplay, "reasoning")
    val hasGeminiSignature = !msg.thoughtSignature.isNullOrBlank() ||
        msg.toolCalls.any { !it.signature.isNullOrBlank() }
    if (!hasText && !replayHasReasoning && !hasGeminiSignature) return null
    if (msg.reasoningCut) return ReasoningSendStatus.NOT_SENT_CUT_AFTER_EDIT
    if (!m.sent) return ReasoningSendStatus.NOT_SENT_MESSAGE_DROPPED
    return when (type) {
        ProviderType.OPENAI -> {
            if (!hasText && !replayHasReasoning) return null
            if (msg.reasoningProvider != "openai") return ReasoningSendStatus.NOT_SENT_OTHER_PROVIDER
            val replayText = replayMessageText(msg.reasoningReplay)
            if (replayText != null && replayText != msg.text) {
                return ReasoningSendStatus.NOT_SENT_REPLAY_MISMATCH
            }
            if (replayText == null && msg.text.isNotBlank() && msg.reasoningReplay != null) {
                return ReasoningSendStatus.NOT_SENT_REPLAY_MISMATCH
            }
            if (!replayHasReasoning) return ReasoningSendStatus.NOT_SENT_NO_REPLAY
            ReasoningSendStatus.SENT
        }
        ProviderType.CUSTOM -> {
            if (!hasText) return null // Custom không dùng replay JSON.
            if (msg.reasoningProvider != "custom" && msg.reasoningProvider != "deepseek") return ReasoningSendStatus.NOT_SENT_OTHER_PROVIDER
            if (!toolsOffered) return ReasoningSendStatus.NOT_SENT_NO_TOOLS
            ReasoningSendStatus.SENT
        }
        ProviderType.GEMINI -> if (hasGeminiSignature) ReasoningSendStatus.SENT else null
    }
}

/** Lý do suy luận không được gửi, để hiện trong Preview (chỉ gọi khi không gửi). */
internal fun reasoningNotSentReason(status: ReasoningSendStatus, dropReason: String?): String = when (status) {
    ReasoningSendStatus.SENT -> "" // Không dùng — chỉ gọi khi status != SENT.
    ReasoningSendStatus.NOT_SENT_CUT_AFTER_EDIT -> "cut after history edit"
    ReasoningSendStatus.NOT_SENT_REPLAY_MISMATCH -> "saved replay does not match the current text"
    ReasoningSendStatus.NOT_SENT_NO_TOOLS -> "no tools offered, so reasoning isn't sent back"
    ReasoningSendStatus.NOT_SENT_OTHER_PROVIDER -> "saved reasoning is from another provider"
    ReasoningSendStatus.NOT_SENT_NO_REPLAY -> "no saved reasoning to send back"
    ReasoningSendStatus.NOT_SENT_MESSAGE_DROPPED -> "this message isn't sent (${dropReason ?: "dropped"})"
}

@Composable
private fun MessageCard(turn: Int, m: AssembledMessage, type: ProviderType, toolsOffered: Boolean) {
    val msg = m.message
    val label = when (msg.role) {
        Role.USER -> "user"
        Role.ASSISTANT -> "assistant" + if (msg.toolCalls.isNotEmpty()) " · calls ${msg.toolCalls.joinToString { it.name }}" else ""
        Role.TOOL -> "tool" + (msg.toolName?.let { " · $it" } ?: "") + if (msg.isError) " · error" else ""
    }
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "T$turn · $label" + if (!m.sent) " · not sent (${m.dropReason ?: "dropped"})" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (msg.toolCalls.isNotEmpty() && msg.text.isBlank()) {
                msg.toolCalls.forEach { tc -> Text("${tc.name}(${tc.argsJson})", style = MaterialTheme.typography.bodySmall) }
            } else {
                ExpandableText(msg.text)
            }
            // Suy luận của lượt này — chỉ hiện là "được gửi" khi lần gửi tiếp
            // theo thật sự gửi lại nó (xem reasoningSendStatus). Không được
            // gửi thì ghi rõ lý do thay vì im lặng bỏ qua hay nói sai là đã gửi.
            when (val status = reasoningSendStatus(m, type, toolsOffered)) {
                null -> Unit
                ReasoningSendStatus.SENT -> {
                    if (!msg.reasoningText.isNullOrBlank()) {
                        Text("Suy luận", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        ExpandableText(msg.reasoningText)
                    } else {
                        Text(
                            if (type == ProviderType.GEMINI) "Thought signature — sent back to Gemini." else "Thinking was used in this turn — sent back to the provider, no readable summary.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                else -> {
                    val reason = reasoningNotSentReason(status, m.dropReason)
                    if (!msg.reasoningText.isNullOrBlank()) {
                        Text("Suy luận — not sent: $reason", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        ExpandableText(msg.reasoningText)
                    } else {
                        Text(
                            if (type == ProviderType.GEMINI) "Thought signature — not sent: $reason." else "Thinking was used in this turn — not sent: $reason.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

/** Mục nào trong thẻ Sections đang mở thành bottom sheet. */
private enum class InspectorSheet { METADATA, SYSTEM, MESSAGES, TOOLBOX }

/**
 * Tiêu đề nhóm trong màn Preview (Summary / Sections): cùng kiểu với
 * SectionTitle nhưng không thụt thêm 16dp — nhãn thẳng hàng với thẻ.
 */
@Composable
private fun InspectorSectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

/** Chi tiết một tool trong sheet Toolbox: mô tả + parameters (JSON). */
@Composable
private fun ToolboxToolDetail(tool: ToolDef, onBack: () -> Unit, onDismiss: () -> Unit) {
    var showParams by remember(tool) { mutableStateOf(false) }
    val pretty = remember(tool.schema) {
        Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), tool.schema)
    }
    SettingsSheetHeader(tool.name, onDismiss = onDismiss)
    Row(Modifier.fillMaxWidth()) {
        TextButton(onClick = onBack) { Text("‹ Toolbox") }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(tool.description, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
    TextButton(onClick = { showParams = !showParams }) {
        Text(if (showParams) "Hide parameters" else "Show parameters")
    }
    if (showParams) ExpandableText(pretty, previewChars = 1000)
}

/** Bản Markdown để Copy: cùng nội dung với màn hình, để đối chiếu với Request log. */
private fun inspectorMarkdown(a: AssembledRequest, ready: PreviewResult.Ready): String = buildString {
    val providerName = ready.providerName
    val model = ready.model
    val metadata = ready.metadata
    val type = ready.providerType
    appendLine("# Preview request")
    appendLine("Provider: $providerName · Model: $model")
    appendLine("Estimated tokens: ${a.estimatedTokens} (history ${a.historyTokens})")
    appendLine()
    appendLine("## Metadata")
    // Đợt provider 12/11/2026 (Q6): truyền model để hiện đúng effort hãng thực sự gửi.
    val effortValue = metadata.effortValueFor(type, model)
    appendLine("Model: $model")
    appendLine("Reasoning effort: ${metadata.effectiveEffort(type).name.lowercase()}" + (if (effortValue != null) " (${metadata.effortFieldName(type)}: $effortValue)" else " (not sent — the provider uses its default)"))
    appendLine("Max output tokens: ${ready.maxOutputTokens}")
    appendLine("Stream: on (always on)")
    appendLine(stopLine(metadata, type))
    if (type == ProviderType.OPENAI) appendLine("Request format: Responses API — reasoning, messages and tool calls are sent as items in order")
    appendLine("Reasoning: automatic by history integrity")
    appendLine("Earlier reasoning cut: " + if (a.messages.any { it.message.reasoningCut }) "yes — after history edit" else "no")
    appendLine("Tools: ${a.toolDefs.size} tool(s) offered")
    appendLine()
    appendLine("## System")
    if (a.systemParts.isEmpty()) appendLine("(no system prompt)") else {
        a.systemParts.forEach { part ->
            appendLine("### " + if (part.source == SystemSource.USER_PROMPT) "You wrote" else "Added by the app")
            appendLine(part.text)
        }
    }
    appendLine()
    appendLine("## Messages")
    // Nhãn lượt lấy từ số lượt ổn định (Đợt 4), cùng cách đánh số với màn hình.
    // Tool không nằm trong Messages nữa (06/12/2026, Duy) — xem mục Tools.
    var userIndex = 0
    var current = 0
    a.messages.filter { it.message.role != Role.TOOL && it.sent }.forEach { m ->
        if (m.message.role == Role.USER && m.message.modelVisible) {
            current = a.turnNumbers.getOrNull(userIndex)?.takeIf { it > 0 } ?: (userIndex + 1)
            userIndex++
        }
        val turn = current
        val label = when (m.message.role) {
            Role.USER -> "user"
            Role.ASSISTANT -> "assistant"
            Role.TOOL -> "tool" + (m.message.toolName?.let { " ($it)" } ?: "")
        }
        appendLine("### T$turn · $label" + if (!m.sent) " · not sent (${m.dropReason ?: "dropped"})" else "")
        appendLine(m.message.text)
        // Suy luận của lượt này — cùng luật hiển thị với màn hình (xem
        // reasoningSendStatus): chỉ ghi "sent back" khi lần gửi tiếp theo
        // thật sự gửi lại nó, không được gửi thì ghi rõ lý do.
        when (val status = reasoningSendStatus(m, type, a.toolDefs.isNotEmpty())) {
            null -> Unit
            ReasoningSendStatus.SENT -> {
                if (!m.message.reasoningText.isNullOrBlank()) {
                    appendLine("Suy luận:")
                    appendLine(m.message.reasoningText)
                } else {
                    appendLine(if (type == ProviderType.GEMINI) "(Thought signature — sent back to Gemini.)" else "(Thinking was used in this turn — sent back to the provider, no readable summary.)")
                }
            }
            else -> {
                val reason = reasoningNotSentReason(status, m.dropReason)
                if (!m.message.reasoningText.isNullOrBlank()) {
                    appendLine("Suy luận — not sent: $reason")
                    appendLine(m.message.reasoningText)
                } else {
                    appendLine(if (type == ProviderType.GEMINI) "(Thought signature — not sent: $reason.)" else "(Thinking was used in this turn — not sent: $reason.)")
                }
            }
        }
    }
    val cut = a.messages.filter { !it.sent && it.message.reasoningCut }
    if (cut.isNotEmpty()) {
        appendLine()
        appendLine("## Cut after history edit (retained in app/logs, not sent)")
        cut.forEach { m ->
            appendLine("### ${m.message.role.name.lowercase()}" + (m.message.toolName?.let { " · $it" } ?: ""))
            if (m.message.toolCalls.isNotEmpty()) {
                m.message.toolCalls.forEach { tc -> appendLine("${tc.name}(${tc.argsJson})") }
            }
            if (m.message.text.isNotBlank()) appendLine(m.message.text)
            if (!m.message.reasoningText.isNullOrBlank()) {
                appendLine("Reasoning — not sent: cut after history edit")
                appendLine(m.message.reasoningText)
            }
        }
    }
    if (a.droppedTurnIds.isNotEmpty()) {
        appendLine()
        appendLine("## Not sent (over budget)")
        appendLine(a.droppedTurnIds.joinToString())
    }
    appendLine()
    appendLine("## Tools")
    a.toolDefs.forEach { t ->
        appendLine("### ${t.name}")
        appendLine(t.description)
        appendLine("Parameters: ${t.schema}")
    }
}
