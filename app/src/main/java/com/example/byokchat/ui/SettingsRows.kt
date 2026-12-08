package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.example.byokchat.container
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Shared row + bottom-sheet helpers for the rebuilt settings screens
 * (05/12/2026): the same pattern as the Sub-agent config screen
 * (AgentSettingsScreen) — a short list of solid white cards, each row a
 * title + current value + chevron, editing in a bottom sheet. No long
 * explanations on the main screens; text is neutral only (dark title,
 * dark/grey value), except error red for genuine error states and
 * destructive actions.
 */

/** One row in a settings card: title + current value + chevron, no description line.
 * onClick is last so call sites can use a trailing lambda for it. */
@Composable
fun SettingsRow(
    title: String,
    value: String,
    valueColor: Color = Color.Unspecified,
    titleFontFamily: FontFamily = FontFamily.Default,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            fontFamily = titleFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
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

/** An action row: title only, no value, no chevron (e.g. "+ Add folder"). */
@Composable
fun SettingsActionRow(
    title: String,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SettingsRowDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * A bare Settings-style card shell: the same surface, border and shape
 * as the Settings cards (SettingsScreen) — for content that is not a
 * plain title/value row, e.g. the RCP cards. Spacing between cards is
 * the caller's job.
 */
@Composable
fun SettingsCardShell(content: @Composable () -> Unit) {
    val cardAlpha by LocalContext.current.container.settings.cardTransparency.collectAsState()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = TovShapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = cardAlpha),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { content() }
}

/** Sheet header: centred title + X close button at the right. */
@Composable
fun SettingsSheetHeader(title: String, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(48.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
            Icon(Icons.Default.Close, contentDescription = "Close")
        }
    }
}

/** A full-width, left-aligned text action inside a management sheet. */
@Composable
fun SettingsSheetAction(
    text: String,
    color: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text, color = color, modifier = Modifier.fillMaxWidth())
    }
}

/** One key-value line inside a read-only sheet. */
@Composable
fun SettingsSheetKeyValue(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One-line preview of a long text: its first line, or "(empty)" when blank. */
fun settingsFirstLinePreview(text: String): String {
    val line = text.lineSequence().firstOrNull()?.trim().orEmpty()
    return line.ifEmpty { "(empty)" }
}

/**
 * Choice sheet: a vertical list of options, the current one marked with
 * a ✓. Tapping one applies it at once (the caller closes the sheet).
 * Pass selected = null when there is no current value (an action list).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsChoiceSheet(
    title: String,
    options: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SettingsSheetHeader(title, onDismiss)
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options) { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(option) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            option,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        if (option == selected) {
                            Text(
                                "✓",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Text field sheet: one text field + Clear and Save buttons. For API
 * keys (password = true) the field is masked with a Show/Hide toggle.
 * Clear only empties the field; Save persists whatever is in it
 * (empty = not set).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsTextFieldSheet(
    title: String,
    initialText: String,
    label: String,
    password: Boolean,
    showClear: Boolean = true,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by remember(initialText) { mutableStateOf(initialText) }
    var showText by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader(title, onDismiss)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                visualTransformation = if (password && !showText) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
                ),
                trailingIcon = if (password) {
                    {
                        TextButton(onClick = { showText = !showText }) {
                            Text(if (showText) "Hide" else "Show")
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showClear) {
                    OutlinedButton(
                        onClick = { text = "" },
                        modifier = Modifier.weight(1f),
                    ) { Text("Clear") }
                }
                Button(
                    onClick = { onSave(text) },
                    modifier = Modifier.weight(1f),
                ) { Text("Save") }
            }
        }
    }
}

/**
 * Stepper sheet: − / + buttons, a large number, a "Range …" line and
 * Done. The value is clamped to [min, max] by the buttons; Done saves
 * whatever is shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsStepperSheet(
    title: String,
    value: Int,
    min: Int,
    max: Int,
    unit: String,
    onDone: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var current by remember(value) { mutableStateOf(value) }
    val rangeText = if (unit.isBlank()) "Range $min–$max" else "Range $min–$max $unit"
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SettingsSheetHeader(title, onDismiss)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                IconButton(
                    onClick = { if (current > min) current-- },
                    enabled = current > min,
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "Decrease")
                }
                Text(
                    current.toString(),
                    style = MaterialTheme.typography.displaySmall,
                )
                IconButton(
                    onClick = { if (current < max) current++ },
                    enabled = current < max,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Increase")
                }
            }
            Text(
                rangeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { onDone(current) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) { Text("Done") }
        }
    }
}

/** Unit of the size sheet: KB or MB (08/12/2026, Duy — the "Max text file size" setting). */
enum class SizeUnit(val label: String, val bytes: Long) {
    KB("KB", 1024L),
    MB("MB", 1024L * 1024L),
}

/** Which unit a stored byte value is shown in: MB when it is an exact number of MB, else KB. */
fun sizeSheetUnit(bytes: Int): SizeUnit =
    if (bytes > 0 && bytes % (1024 * 1024) == 0) SizeUnit.MB else SizeUnit.KB

/** The number shown for a stored byte value in a unit (whole units only — the sheet only saves whole KB/MB). */
fun sizeSheetNumber(bytes: Int, unit: SizeUnit): Long = bytes / unit.bytes

/**
 * Size sheet: a number field + a KB/MB unit dropdown, a hint line about
 * the units, and Save (08/12/2026, Duy — mirrors the "root folder total
 * size" dialog). Save is disabled until the number is a positive
 * integer; a number above [maxBytes] is clamped to it on save.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSizeSheet(
    title: String,
    valueBytes: Int,
    maxBytes: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var unit by remember(valueBytes) { mutableStateOf(sizeSheetUnit(valueBytes)) }
    // Keyed on valueBytes only: switching units converts the typed number by hand (see below),
    // it must not reset the field to the stored value.
    var text by remember(valueBytes) { mutableStateOf(sizeSheetNumber(valueBytes, sizeSheetUnit(valueBytes)).toString()) }
    var unitMenuOpen by remember { mutableStateOf(false) }
    // Long so typing a huge number never overflows; Save clamps to maxBytes.
    val number = text.toLongOrNull()
    val valid = number != null && number >= 1
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader(title, onDismiss)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { c -> c.isDigit() } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Box {
                    OutlinedButton(onClick = { unitMenuOpen = true }) {
                        Text(unit.label)
                        Icon(Icons.Default.ArrowDropDown, contentDescription = "Change unit")
                    }
                    DropdownMenu(
                        expanded = unitMenuOpen,
                        onDismissRequest = { unitMenuOpen = false },
                    ) {
                        SizeUnit.values().forEach { option -> 
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = {
                                    // Keep the same byte value when switching units if it converts cleanly.
                                    val bytes = (text.toLongOrNull() ?: 0L) * unit.bytes
                                    unit = option
                                    text = (bytes / option.bytes).toString()
                                    unitMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }
            Text(
                "Enter a positive integer. 1 KB = 1,024 bytes; 1 MB = 1,024 KB. Maximum ${formatSizeUnitMax(maxBytes)}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    val bytes = ((number ?: 1L) * unit.bytes).coerceAtMost(maxBytes.toLong()).toInt()
                    onSave(bytes)
                },
                enabled = valid,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) { Text("Save") }
        }
    }
}

/** "2 MB" for the size sheet hint — the max is always a whole number of MB in practice. */
private fun formatSizeUnitMax(maxBytes: Int): String =
    if (maxBytes % (1024 * 1024) == 0) "${maxBytes / (1024 * 1024)} MB" else "${maxBytes / 1024} KB"

/** Confirm sheet: a short message with Cancel and a danger action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsConfirmSheet(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSheetHeader(title, onDismiss)
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) { Text("Cancel") }
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.weight(1f),
                ) { Text(confirmLabel) }
            }
        }
    }
}
