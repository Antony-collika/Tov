package com.example.byokchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Bottom sheet for editing a long text (Description for Main, System
 * prompt, Metadata stop phrases, Note, tool description). Mirrors
 * MessageEditSheet (ChatMessages.kt) exactly: a real Material3
 * ModalBottomSheet at 75% of the screen, an Expand button that opens
 * the same editor full screen, and Cancel + Save in a bottom row.
 * The old two-level self-drawn sheet is gone: it sized itself from the
 * screen height and never read the IME insets, so the keyboard covered
 * the bottom of the field once the app went edge-to-edge (adjustResize
 * no longer shrinks the window). A real ModalBottomSheet handles the
 * keyboard in its own dialog window, so the field and the buttons stay
 * above the keyboard and the field scrolls with the cursor.
 * No autofocus: the keyboard only opens when the user taps the field.
 *
 * @param subtitle one short line shown under the title (null = no line).
 * @param validate returns an error message for the current text, or null
 * when it is valid; while an error is shown the field is marked red and
 * Save is disabled. Defaults to always valid.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TwoLevelTextSheet(
    title: String,
    initialText: String,
    placeholder: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    validate: (String) -> String? = { null },
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    val errorText = validate(text)
    val canSave = errorText == null
    var full by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.75f).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { full = true }) {
                    Icon(Icons.Default.OpenInFull, contentDescription = "Expand")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                placeholder = { Text(placeholder) },
                isError = errorText != null,
                supportingText = { if (errorText != null) Text(errorText) },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(onClick = { onSave(text) }, enabled = canSave) { Text("Save", fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (full) {
        Dialog(
            onDismissRequest = { full = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.systemBarsPadding().imePadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { full = false }) { Text("Collapse") }
                    }
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        placeholder = { Text(placeholder) },
                        isError = errorText != null,
                        supportingText = { if (errorText != null) Text(errorText) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                        TextButton(onClick = { full = false; onDismiss() }) { Text("Cancel") }
                        TextButton(onClick = { full = false; onSave(text) }, enabled = canSave) { Text("Save", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}
