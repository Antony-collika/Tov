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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import com.example.byokchat.chat.TypingLog
import com.example.byokchat.chat.PendingTextFile
import com.example.byokchat.chat.formatFileSize
import com.example.byokchat.ui.theme.tovExtraColors
import java.io.File

/**
 * The message box. One rounded block: the text field on top, and below it one row with
 * "+" (attach), the model name, and the send / stop button.
 */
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
    onPickCamera: () -> Unit,
    /** Text files attached in the composer (08/12/2026, Duy). */
    textFiles: List<PendingTextFile>,
    onRemoveTextFile: (PendingTextFile) -> Unit,
    onPickTextFile: () -> Unit,
    modelLabel: String,
    modelMissing: Boolean,
    onPickModel: () -> Unit,
    inputFocus: FocusRequester,
    // Renamed 03/12/2026 (was isOcean): Ocean and Forest both draw art
    // behind the chat, so the bar must be transparent for both.
    hasArtBackground: Boolean = false,
) {
    val context = LocalContext.current
    var attachMenu by remember { mutableStateOf(false) }
    var viewerIndex by remember { mutableStateOf<Int?>(null) }
    // Ocean (spec §4, D16): the outer bar is transparent, so the waves
    // background shows around the input card — no straight cut line
    // across the screen. The input card itself is a rounded card on the
    // waves. Forest is the same (the hills show around the card).
    // Light/Dark keep the solid bar as before.
    Surface(
        color = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
        tonalElevation = if (hasArtBackground) 0.dp else 3.dp,
    ) {
        // As a Scaffold bottomBar it must handle the navigation bar and the keyboard itself (order matters).
        // Không chừa hở trên (Duy 03/12/2026, như app Claude): mép trên
        // của thẻ nhập chạm thẳng vào vùng cuộn — chữ bị nuốt trực tiếp,
        // không có khoảng hở khi cuộn.
        // Đáy ô nhập (03/12/2026): thẻ phải nằm hẳn trên mép đáy. Đo trên
        // máy: navigationBarsPadding() về đây gần như bằng 0 nên thẻ chỉ
        // cách mép đúng 8dp đệm của chính nó, trông như bị mép nuốt mất.
        // Giữ navigationBarsPadding() cho máy nào báo đệm thật, và nâng
        // đệm đáy lên 16dp (cùng khoảng thở như màn Members) để thẻ luôn
        // nằm rõ trên mép đáy, mọi theme, mọi máy.
        Column(Modifier.navigationBarsPadding().imePadding().padding(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
            if (images.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    images.forEachIndexed { idx, path ->
                        // 76dp box: the picture sits bottom-left, the remove button's 48dp touch area sits top-right.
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
                                // Only the small circle is drawn; the IconButton around it gives the standard 48dp touch target.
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
            // Chip cho file text đính kèm (08/12/2026, Duy): tên + dung
            // lượng, bấm × để gỡ. Nội dung file không hiện ở đây.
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
            Surface(
                shape = TovShapes.sheet,
                color = tovExtraColors().chatInputBackground,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    TextField(
                        value = draft,
                        // Typing log hook (temporary diagnostic):
                        // timings/metadata only, never the text.
                        onValueChange = { new ->
                            TypingLog.onDraftChange(context, draft, new)
                            onDraft(new)
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                        placeholder = { Text("Ask anything") },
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
                            IconButton(onClick = { attachMenu = true }) { Icon(Icons.Default.Add, contentDescription = "Attach image") }
                            DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                                DropdownMenuItem(text = { Text("Choose from gallery") }, onClick = { attachMenu = false; onPickGallery() })
                                DropdownMenuItem(text = { Text("Take photo") }, onClick = { attachMenu = false; onPickCamera() })
                                DropdownMenuItem(text = { Text("Add text file") }, onClick = { attachMenu = false; onPickTextFile() })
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
                        // One button, toggling state: while generating with
                        // nothing typed it is Stop; as soon as there is a
                        // draft (or images) it becomes Send, and sending
                        // while generating stops the old turn and sends the
                        // new message in the same tap.
                        if (generating && draft.isBlank() && images.isEmpty() && textFiles.isEmpty()) {
                            FilledIconButton(onClick = onStop) {
                                Box(Modifier.size(14.dp).background(MaterialTheme.colorScheme.onPrimary, TovShapes.extraSmall))
                            }
                        } else {
                            // Send button (Duy 02/12/2026, D19): round button,
                            // arrow inside. Empty: light background (surface)
                            // + dark arrow (onPrimaryContainer). Has text or
                            // an image: coloured background (primary) + light
                            // arrow (onPrimary). Never greyed out — the
                            // button is always enabled and always shows one
                            // of these two states; an empty tap is a no-op.
                            val hasContent = draft.isNotBlank() || images.isNotEmpty() || textFiles.isNotEmpty()
                            FilledIconButton(
                                onClick = { if (hasContent) { TypingLog.onSend(context, draft.length); onSend() } },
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
