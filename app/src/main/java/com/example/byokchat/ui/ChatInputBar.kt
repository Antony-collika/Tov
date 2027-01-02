package com.example.byokchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import com.example.byokchat.chat.PendingTextFile
import com.example.byokchat.chat.formatFileSize
import com.example.byokchat.ui.theme.tovExtraColors
import java.io.File

@Composable
internal fun InputBar(
    draft: String,
    onDraft: (String) -> Unit,
    images: List<String>,
    onRemoveImage: (String) -> Unit,
    generating: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickGallery: () -> Unit,
    subAgents: List<GroupMember>,
    onOpenMembers: () -> Unit,
    servingAgentName: String? = null,
    onSelectAgent: (String) -> Unit = {},
    onClearServingAgent: () -> Unit = {},
    textFiles: List<PendingTextFile>,
    onRemoveTextFile: (PendingTextFile) -> Unit,
    onPickTextFile: () -> Unit,
    modelLabel: String,
    modelMissing: Boolean,
    onPickModel: () -> Unit,
    inputFocus: FocusRequester,
    hasArtBackground: Boolean = false,
) {
    val context = LocalContext.current
    var attachMenu by remember { mutableStateOf(false) }
    var attachSubAgents by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    Surface(
        color = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
        tonalElevation = if (hasArtBackground) 0.dp else 3.dp,
    ) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
            if (images.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    images.forEachIndexed { idx, path ->
                        Box(Modifier.size(76.dp)) {
                            AsyncImage(
                                model = File(path),
                                contentDescription = "Image waiting to be sent",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.align(Alignment.BottomStart).size(64.dp).clip(TovShapes.medium).clickable { viewerIndex = idx },
                            )
                            IconButton(
                                onClick = { onRemoveImage(path) },
                                modifier = Modifier.align(Alignment.TopEnd),
                            ) {
                                Box(
                                    Modifier.size(22.dp).background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove image",
                                        tint = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (textFiles.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    textFiles.forEach { file ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = TovShapes.small,
                        ) {
                            Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Text(
                                    "${file.name} · ${formatFileSize(file.sizeBytes)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(start = 4.dp),
                                    maxLines = 1,
                                )
                                IconButton(onClick = { onRemoveTextFile(file) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove file", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
            if (servingAgentName != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .padding(start = 4.dp, bottom = 8.dp)
                        .height(32.dp)
                        .widthIn(max = 280.dp),
                ) {
                    Row(
                        Modifier.padding(start = 14.dp, end = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Talk to $servingAgentName",
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(onClick = onClearServingAgent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Talk to Main again",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            Surface(
                shape = TovShapes.sheet,
                color = tovExtraColors().chatInputBackground,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    TextField(
                        value = draft,
                        onValueChange = { new -> onDraft(new) },
                        modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                        placeholder = { Text(if (servingAgentName != null) "Ask $servingAgentName anything" else "Ask anything") },
                        maxLines = 6,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            IconButton(onClick = { attachMenu = true; attachSubAgents = false }) {
                                TovLineIconView(
                                    TovLineIcon.Plus,
                                    "Add photo, attach file or open Sub-agents",
                                    MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            if (attachMenu) {
                                TovMenuPopup(
                                    alignment = Alignment.BottomStart,
                                    offset = IntOffset(0, with(density) { (-56).dp.roundToPx() }),
                                    onDismiss = { attachMenu = false; attachSubAgents = false },
                                ) {
                                    if (!attachSubAgents) {
                                        TovMenuRow(
                                            icon = TovLineIcon.Photo,
                                            label = "Add photo",
                                            onClick = { attachMenu = false; onPickGallery() },
                                        )
                                        TovMenuRow(
                                            icon = TovLineIcon.Clip,
                                            label = "Attach file",
                                            onClick = { attachMenu = false; onPickTextFile() },
                                        )
                                        TovMenuRow(
                                            icon = TovLineIcon.People,
                                            label = "Sub-agents",
                                            showChevron = true,
                                            onClick = { attachSubAgents = true },
                                        )
                                    } else {
                                        TovMenuHeader("SUB-AGENTS") { attachSubAgents = false }
                                        TovMenuRow(
                                            icon = TovLineIcon.People,
                                            label = "Members",
                                            onClick = {
                                                attachMenu = false
                                                attachSubAgents = false
                                                onOpenMembers()
                                            },
                                        )
                                        TovMenuDivider()
                                        if (subAgents.isEmpty()) {
                                            TovMenuEmptyRow("No sub-agents")
                                        } else {
                                            subAgents.forEach { agent ->
                                                TovMenuAgentRow(agent.name, agent.role) {
                                                    attachMenu = false
                                                    attachSubAgents = false
                                                    onSelectAgent(agent.id)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            AssistChip(
                                onClick = onPickModel,
                                label = { Text(modelLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                colors = if (modelMissing) {
                                    AssistChipDefaults.assistChipColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        labelColor = MaterialTheme.colorScheme.onErrorContainer,
                                        trailingIconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                } else {
                                    AssistChipDefaults.assistChipColors()
                                },
                                modifier = Modifier.widthIn(max = 260.dp),
                            )
                        }
                        if (generating && draft.isBlank() && images.isEmpty() && textFiles.isEmpty()) {
                            FilledIconButton(onClick = onStop) {
                                Box(Modifier.size(14.dp).background(MaterialTheme.colorScheme.onPrimary, TovShapes.extraSmall))
                            }
                        } else {
                            val hasContent = draft.isNotBlank() || images.isNotEmpty() || textFiles.isNotEmpty()
                            FilledIconButton(
                                onClick = { if (hasContent) onSend() },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = if (hasContent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    contentColor = if (hasContent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                            }
                        }
                    }
                }
            }
        }
    }
    viewerIndex?.let { idx -> ImageViewerDialog(images.map { File(it) }, idx) { viewerIndex = null } }
}
