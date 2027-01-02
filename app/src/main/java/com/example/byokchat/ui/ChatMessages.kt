package com.example.byokchat.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.byokchat.chat.extractFileBlocks
import com.example.byokchat.chat.ActiveToolPhase
import com.example.byokchat.chat.AgentActivityStatus
import com.example.byokchat.container
import kotlinx.coroutines.delay
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.images
import com.example.byokchat.util.TextUtil
import java.io.File
import com.example.byokchat.ui.theme.TovColors
import com.example.byokchat.ui.theme.userBubbleBrush

internal data class EditState(val messageId: String, val turnId: String, val text: String, val regen: Boolean, val allowBlank: Boolean)

internal class Actions(
    val copy: (String) -> Unit,
    val edit: (MessageEntity) -> Unit,
    val editRegen: (MessageEntity) -> Unit,
    val regen: (MessageEntity) -> Unit,
    val delete: (MessageEntity) -> Unit,
    val branch: (MessageEntity) -> Unit,
    val addGhostTurn: (MessageEntity) -> Unit = {},
)

private const val LOCKED_NOTE = "Locked while the AI is answering."
private const val HISTORY_EDIT_LOCKED_NOTE = "Turn on Edit history to use the greyed actions."

@Composable
private fun ActionIcon(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun highlighted(text: String, hl: Highlight?): AnnotatedString {
    if (hl == null || hl.query.isEmpty()) return AnnotatedString(text)
    val hits = TextUtil.findAll(text, hl.query)
    return buildAnnotatedString {
        append(text)
        hits.forEachIndexed { i, s ->
            val c = if (i == hl.currentOccurrence) TovColors.SearchCurrentHighlight else TovColors.SearchHighlight
            addStyle(SpanStyle(background = c, color = TovColors.OnSearchHighlight), s, minOf(text.length, s + hl.query.length))
        }
    }
}

@Composable
private fun EditedLabel() {
    Text("edited", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun GhostLabel() {
    Text("ghost turn", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MessageLabels(m: MessageEntity) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (m.ghost) GhostLabel()
        if (m.edited) EditedLabel()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UserMessage(
    m: MessageEntity,
    generating: Boolean,
    hl: Highlight?,
    actions: Actions,
    historyEditingEnabled: Boolean,
    isTailTurn: Boolean,
    turnLabel: String? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var selectOpen by remember { mutableStateOf(false) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    val imgs = remember(m.imagePaths) { m.images() }
    val (displayText, fileBlocks) = remember(m.text) { extractFileBlocks(m.text) }
    val annotated = remember(displayText, hl) { highlighted(displayText, hl) }
    val haptic = LocalHapticFeedback.current
    var pressOffset by remember { mutableStateOf<Offset?>(null) }
    val density = LocalDensity.current
    val menuOffset = with(density) { pressOffset?.let { DpOffset(it.x.toDp(), it.y.toDp()) } ?: DpOffset.Zero }
    Column(
        Modifier.fillMaxWidth().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    pressOffset = awaitFirstDown(requireUnconsumed = false).position
                }
            }
        },
        horizontalAlignment = Alignment.End,
    ) {
        if (turnLabel != null) {
            Text(turnLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (menuOpen) {
            Box(Modifier.align(Alignment.Start)) {
                val items = buildList {
                    if (m.text.isNotBlank()) {
                        add(MenuAction(Icons.Default.ContentCopy, "Copy") { actions.copy(m.text) })
                        add(MenuAction(Icons.Default.SelectAll, "Select text") { selectOpen = true })
                    }
                    add(MenuAction(Icons.Default.Edit, "Edit message", enabled = !generating && historyEditingEnabled) { actions.edit(m) })
                    add(MenuAction(Icons.Default.Autorenew, "Edit & regenerate", enabled = !generating && historyEditingEnabled) { actions.editRegen(m) })
                    add(MenuAction(Icons.Default.Refresh, "Regenerate", enabled = !generating) { actions.regen(m) })
                    add(MenuAction(Icons.Default.Delete, "Delete", enabled = !generating && (historyEditingEnabled || isTailTurn), destructive = true) { actions.delete(m) })
                }
                MessageMenuDropdown(items, if (generating) LOCKED_NOTE else if (!historyEditingEnabled) HISTORY_EDIT_LOCKED_NOTE else null, offset = menuOffset) { menuOpen = false }
            }
        }
        Box(
            modifier = Modifier.widthIn(max = 300.dp).combinedClickable(
                onClick = {},
                onLongClickLabel = "Message options",
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                },
            ).clip(TovShapes.bubbleMine).background(userBubbleBrush(), TovShapes.bubbleMine),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (imgs.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        imgs.forEachIndexed { idx, path ->
                            AsyncImage(
                                model = File(path),
                                contentDescription = "Attached image",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(96.dp).clip(TovShapes.medium).clickable { viewerIndex = idx },
                            )
                        }
                    }
                }
                if (fileBlocks.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        fileBlocks.forEach { block ->
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                shape = TovShapes.small,
                                modifier = Modifier.clickable { actions.copy(block.content) },
                            ) {
                                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
                                    Text(block.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (displayText.isNotEmpty()) {
                    Text(annotated, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        if (m.ghost || m.edited) MessageLabels(m)
    }
    viewerIndex?.let { idx -> ImageViewerDialog(imgs.map { File(it) }, idx) { viewerIndex = null } }
    if (selectOpen) SelectTextSheet(displayText, onCopyAll = { actions.copy(m.text) }, onDismiss = { selectOpen = false })
}

internal enum class AssistantMessagePart { WHOLE, HEAD, TAIL }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AssistantMessage(
    m: MessageEntity,
    generating: Boolean,
    historyEditingEnabled: Boolean,
    isTailTurn: Boolean,
    hl: Highlight?,
    actions: Actions,
    workSegments: List<WorkSegment> = emptyList(),
    liveSegmentAnchors: Set<String> = emptySet(),
    workingSenderIds: Set<String?> = emptySet(),
    pillWaitingForName: String? = null,
    fileCards: List<String> = emptyList(),
    senderMember: GroupMember? = null,
    onSenderNameClick: (() -> Unit)? = null,
    errorDismissed: Boolean = false,
    onDismissError: (() -> Unit)? = null,
    showActions: Boolean,
    errorFix: ErrorFix?,
    onErrorFix: (ErrorFix) -> Unit,
    liveText: String? = null,
    errorExplanation: String? = null,
    onRetryError: (() -> Unit)? = null,
    reducedRetryLabel: String? = null,
    onReducedRetry: (() -> Unit)? = null,
    showNewChat: Boolean = false,
    onNewChat: (() -> Unit)? = null,
    browserPreview: (@Composable () -> Unit)? = null,
    part: AssistantMessagePart = AssistantMessagePart.WHOLE,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val openFile: (String) -> Unit = { path ->
        openFileAt(context, context.container.fs, path, onError = { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        })
    }
    var selectText by remember { mutableStateOf<String?>(null) }
    val haptic = LocalHapticFeedback.current
    var pressOffset by remember { mutableStateOf<Offset?>(null) }
    var boxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current
    val menuOffset = with(density) { pressOffset?.let { DpOffset(it.x.toDp(), it.y.toDp()) } ?: DpOffset.Zero }
    val shownText = if (liveText != null && liveText.length >= m.text.length) liveText else m.text
    val openMenu: (Offset?) -> Unit = { offset ->
        if (offset != null) pressOffset = offset
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menuOpen = true
    }
    Box(
        Modifier.fillMaxWidth()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        pressOffset = awaitFirstDown(requireUnconsumed = false).position
                    }
                }
            }
            .onGloballyPositioned { boxCoords = it },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClickLabel = "Message options",
                    onLongClick = { openMenu(pressOffset) },
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (part != AssistantMessagePart.TAIL &&
                (workSegments.isNotEmpty() || shownText.isNotEmpty() ||
                    m.status == "streaming" || browserPreview != null)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (senderMember != null) {
                        Text(
                            senderMember.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = memberColor(senderMember),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                                .then(if (onSenderNameClick != null) Modifier.clickable(onClick = onSenderNameClick) else Modifier),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Text(
                        formatClock(m.createdAt),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                workSegments.forEach { segment ->
                    WorkStream(
                        segment,
                        generating = segment.sender in workingSenderIds,
                        conversationId = m.conversationId,
                        liveSegment = segment.anchorId in liveSegmentAnchors,
                        finalTextStreaming = m.status == "streaming" && shownText.isNotEmpty(),
                        waitingForName = pillWaitingForName,
                        senderMember = senderMember,
                    )
                }
                if (workSegments.isEmpty() && m.status == "streaming") {
                    LiveAnswerStatusLine(
                        conversationId = m.conversationId,
                        sender = m.sender,
                        writing = shownText.isNotEmpty(),
                    )
                }
            }
            if (part != AssistantMessagePart.TAIL) {
                browserPreview?.invoke()
            }
            if (part != AssistantMessagePart.HEAD && shownText.isNotEmpty()) {
                if (!m.taskTitle.isNullOrBlank()) {
                    Text(
                        "↩ ${m.taskTitle}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MarkdownBody(
                    shownText, color = MaterialTheme.colorScheme.onSurface, highlight = hl,
                    onLongPress = openMenu, anchorCoordinates = boxCoords,
                    streaming = m.status == "streaming",
                )
            }
            if (part != AssistantMessagePart.HEAD && fileCards.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fileCards.forEach { path ->
                        FileCard(path, onOpen = { openFile(path) })
                    }
                }
            }
            if (part != AssistantMessagePart.HEAD &&
                m.status == "error" && !errorDismissed
            ) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = TovShapes.medium) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val err = m.error ?: "Something went wrong."
                                val nl = err.indexOf('\n')
                                if (nl < 0) {
                                    Text(err, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                                } else {
                                    Text(err.substring(0, nl), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        err.substring(nl + 1).trim(),
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.7f),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            IconButton(onClick = { onDismissError?.invoke() }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss error", modifier = Modifier.size(20.dp))
                            }
                        }
                        if (errorExplanation != null) {
                            Text(
                                errorExplanation,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(onClick = { onRetryError?.invoke() ?: actions.regen(m) }, enabled = !generating) { Text("Retry") }
                            if (errorFix != null) {
                                OutlinedButton(onClick = { onErrorFix(errorFix) }) { Text(errorFix.label()) }
                            }
                        }
                        if (reducedRetryLabel != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = { onReducedRetry?.invoke() }, enabled = !generating) { Text(reducedRetryLabel) }
                            }
                        }
                        if (showNewChat && onNewChat != null) {
                            OutlinedButton(onClick = onNewChat, enabled = !generating) { Text("Start a new chat") }
                        }
                    }
                }
            }
            if (part != AssistantMessagePart.HEAD &&
                m.status != "streaming" && m.status != "error"
            ) {
                if (showActions) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (shownText.isNotBlank()) ActionIcon(Icons.Default.ContentCopy, "Copy", true) { actions.copy(shownText) }
                        ActionIcon(Icons.Default.Refresh, "Regenerate", !generating) { actions.regen(m) }
                        ActionIcon(Icons.Default.CallSplit, "Branch in new chat", !generating) { actions.branch(m) }
                        Spacer(Modifier.weight(1f))
                        if (m.ghost || m.edited) MessageLabels(m)
                    }
                } else if (m.ghost || m.edited) {
                    MessageLabels(m)
                }
            } else if (part != AssistantMessagePart.HEAD &&
                (m.ghost || m.edited)
            ) {
                MessageLabels(m)
            }
        }
        if (menuOpen) {
            Box(Modifier.align(Alignment.TopStart)) {
                val items = buildList {
                    if (shownText.isNotBlank()) {
                        add(MenuAction(Icons.Default.ContentCopy, "Copy") { actions.copy(shownText) })
                        add(MenuAction(Icons.Default.SelectAll, "Select text") { selectText = shownText })
                        if (m.status != "error") {
                            add(MenuAction(Icons.Default.Edit, "Edit message", enabled = !generating && historyEditingEnabled) { actions.edit(m) })
                        }
                    }
                    if (m.status != "error") {
                        add(MenuAction(Icons.Default.CallSplit, "Branch in new chat", enabled = !generating) { actions.branch(m) })
                    }
                    add(MenuAction(Icons.Default.Add, "Add ghost turn", enabled = !generating && historyEditingEnabled) { actions.addGhostTurn(m) })
                    add(MenuAction(Icons.Default.Refresh, "Regenerate", enabled = !generating) { actions.regen(m) })
                    add(MenuAction(Icons.Default.Delete, "Delete", enabled = !generating && (historyEditingEnabled || isTailTurn), destructive = true) { actions.delete(m) })
                }
                MessageMenuDropdown(items, if (generating) LOCKED_NOTE else if (!historyEditingEnabled) HISTORY_EDIT_LOCKED_NOTE else null, offset = menuOffset) { menuOpen = false }
            }
        }
    }
    selectText?.let { snap -> SelectTextSheet(snap, onCopyAll = { actions.copy(snap) }, onDismiss = { selectText = null }) }
}

@Composable
private fun FileCard(path: String, onOpen: () -> Unit) {
    val name = path.substringAfterLast('/')
    val ext = name.substringAfterLast('.', "").lowercase()
    val typeLabel = when (ext) {
        "md" -> "Markdown"
        "txt" -> "Text"
        "csv" -> "CSV"
        "json" -> "JSON"
        "" -> "File"
        else -> ext.uppercase()
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = TovShapes.large,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(TovShapes.medium).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    typeLabel,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageEditSheet(
    state: EditState,
    saveLabel: String,
    onChange: (String) -> Unit,
    onSave: (EditState) -> Unit,
    onCancel: () -> Unit,
) {
    var full by remember { mutableStateOf(false) }
    val canSave = state.text.isNotBlank() || state.allowBlank
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.75f).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Edit message", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { full = true }) {
                    Icon(Icons.Default.OpenInFull, contentDescription = "Expand")
                }
                IconButton(onClick = onCancel) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            OutlinedTextField(
                value = state.text,
                onValueChange = onChange,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = { Text("Edit message (text only; images stay the same)") },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("Cancel") }
                TextButton(onClick = { onSave(state) }, enabled = canSave) { Text(saveLabel, fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (full) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { full = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.systemBarsPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Edit message", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { full = false }) { Text("Collapse") }
                    }
                    OutlinedTextField(value = state.text, onValueChange = onChange, modifier = Modifier.weight(1f).fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                        TextButton(onClick = { full = false; onCancel() }) { Text("Cancel") }
                        TextButton(onClick = { full = false; onSave(state) }, enabled = canSave) { Text(saveLabel, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

internal data class GhostTurnState(val turnId: String, val userText: String, val assistantText: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GhostTurnSheet(
    state: GhostTurnState,
    onUserChange: (String) -> Unit,
    onAssistantChange: (String) -> Unit,
    onSave: (GhostTurnState) -> Unit,
    onCancel: () -> Unit,
) {
    val canSave = state.userText.isNotBlank() || state.assistantText.isNotBlank()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.75f).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Add ghost turn", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onCancel) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            Text(
                "Inserts a turn right after this one, as if the assistant already said it. Either field may be left empty, but at least one needs text.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.userText,
                onValueChange = onUserChange,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = { Text("User message") },
            )
            OutlinedTextField(
                value = state.assistantText,
                onValueChange = onAssistantChange,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = { Text("Assistant message") },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("Cancel") }
                TextButton(onClick = { onSave(state) }, enabled = canSave) { Text("Save", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun LiveAnswerStatusLine(
    conversationId: String,
    sender: String?,
    writing: Boolean,
) {
    val container = LocalContext.current.container
    val activeTools by container.agentActivity.activeTools.collectAsState()
    val activeTool = AgentActivityStatus.latest(
        activeTools,
        conversationId = conversationId,
        agentId = sender,
        filterAgent = true,
    )
    var tick by remember { mutableStateOf(AgentStatus.tickAt(System.currentTimeMillis())) }
    LaunchedEffect(activeTool?.id) {
        while (activeTool == null) {
            tick = AgentStatus.tickAt(System.currentTimeMillis())
            delay(AgentStatus.ROTATION_MS)
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(
            when {
                activeTool?.phase == ActiveToolPhase.WAITING_APPROVAL ->
                    "Waiting for your approval"
                activeTool != null -> activeTool.phrase
                writing -> "I'm writing ✍️"
                else -> AgentStatus.wordAt(AgentStatusMode.WORKING, tick)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
