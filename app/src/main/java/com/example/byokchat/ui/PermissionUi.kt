package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.browser.PermissionLevel
import com.example.byokchat.browser.SiteAction
import com.example.byokchat.browser.SiteMode
import kotlin.math.roundToInt

internal object PermissionTokens {
    val ink = Color(0xFF111827)
    val muted = Color(0xFF4B5563)
    val faint = Color(0xFF6B7280)
    val teal = Color(0xFF0F766E)
    val red = Color(0xFFB91C1C)
    val border = Color(0xFFD1D5DB)
    val surface = Color.White
    val greyBlock = Color(0xFFF3F4F6)
    val subdomainBlock = Color(0xFFEDF3F5)
    val warningBlock = Color(0xFFFFF7E6)
    val warningInk = Color(0xFF92400E)
    val track = Color(0xFFE5E7EB)
    val unselectedCard = Color(0xFFFCFCFD)
    val mutedChip = Color(0xFFF1F3F5)
    val dialogRadius = 24.dp
    val cardRadius = 16.dp
    val blockRadius = 12.dp
    val pillRadius = 999.dp
    val dialogPadding = 14.dp
    val cardPadding = 12.dp
    val sectionGap = 10.dp
    val rowGap = 6.dp
    val chipGap = 5.dp
    val buttonHeight = 46.dp
    val rowMinHeight = 44.dp
    val fontFamily = FontFamily.Default
    val title = TextStyle(
        fontFamily = fontFamily,
        fontSize = 18.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.Bold,
        color = ink,
    )
    val heading = TextStyle(
        fontFamily = fontFamily,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Bold,
        color = ink,
    )
    val body = TextStyle(
        fontFamily = fontFamily,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        color = ink,
    )
    val bodySmall = TextStyle(
        fontFamily = fontFamily,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = ink,
    )
    val caption = TextStyle(
        fontFamily = fontFamily,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = muted,
    )
    val button = TextStyle(
        fontFamily = fontFamily,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Bold,
    )
    val chip = TextStyle(
        fontFamily = fontFamily,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val modeName = TextStyle(
        fontFamily = fontFamily,
        fontSize = 15.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Bold,
        color = ink,
    )
}

internal fun permissionLevelColor(level: PermissionLevel): Color =
    when (level) {
        PermissionLevel.THIS_SITE -> Color(0xFF16A34A)
        PermissionLevel.THIS_TURN -> Color(0xFF2563EB)
        PermissionLevel.ONCE -> Color(0xFFD97706)
        PermissionLevel.BLOCK -> Color(0xFFDC2626)
    }

internal fun permissionLevelTextColor(level: PermissionLevel): Color =
    when (level) {
        PermissionLevel.THIS_SITE -> Color(0xFF166534)
        PermissionLevel.THIS_TURN -> Color(0xFF1D4ED8)
        PermissionLevel.ONCE -> Color(0xFF92400E)
        PermissionLevel.BLOCK -> PermissionTokens.red
    }

internal fun permissionLevelChipColor(level: PermissionLevel): Color =
    when (level) {
        PermissionLevel.THIS_SITE -> Color(0xFFDCFCE7)
        PermissionLevel.THIS_TURN -> Color(0xFFDBEAFE)
        PermissionLevel.ONCE -> Color(0xFFFEF3C7)
        PermissionLevel.BLOCK -> Color(0xFFFEE2E2)
    }

internal fun siteModeBorderColor(mode: SiteMode): Color =
    when (mode) {
        SiteMode.RELAXED -> Color(0xFFC2410C)
        SiteMode.BALANCED -> PermissionTokens.teal
        SiteMode.STRICT -> Color(0xFF7C3AED)
        SiteMode.CUSTOM -> PermissionTokens.teal
    }

internal fun siteModeCardColor(mode: SiteMode): Color =
    when (mode) {
        SiteMode.RELAXED -> PermissionTokens.warningBlock
        SiteMode.BALANCED -> Color(0xFFE6F4F1)
        SiteMode.STRICT -> Color(0xFFF1EAFE)
        SiteMode.CUSTOM -> Color(0xFFE6F4F1)
    }

internal fun modeChipRows(
    mode: SiteMode,
): List<List<SiteAction>> = listOf(
    listOf(
        SiteAction.ACCESS,
        SiteAction.CLICK,
        SiteAction.FILL,
        SiteAction.SEND,
    ),
    if (mode == SiteMode.STRICT) {
        listOf(
            SiteAction.CLOSE_TAB,
            SiteAction.UPLOAD,
            SiteAction.DOWNLOAD,
            SiteAction.SCRIPTS,
        )
    } else {
        listOf(
            SiteAction.UPLOAD,
            SiteAction.DOWNLOAD,
            SiteAction.SCRIPTS,
            SiteAction.CLOSE_TAB,
        )
    },
)

internal fun permissionLevelMeaning(level: PermissionLevel): String =
    when (level) {
        PermissionLevel.THIS_SITE ->
            "allowed on this site until it expires"
        PermissionLevel.THIS_TURN ->
            "asks once, then allowed for this turn"
        PermissionLevel.ONCE -> "asks every time"
        PermissionLevel.BLOCK -> "never allowed"
    }

internal data class PermissionContextRowData(
    val label: String,
    val value: String,
)

private val approvalDetailLabels = listOf(
    "Site",
    "Agent task",
    "Action",
    "On",
    "If you allow",
    "Why asking",
    "File",
    "Upload input",
    "Saved script",
    "Warning",
)

internal fun parseApprovalDetail(
    detail: String,
): List<PermissionContextRowData> {
    val rows = mutableListOf<PermissionContextRowData>()
    detail.lines().map { it.trim() }.filter { it.isNotEmpty() }
        .forEach { line ->
            val label = approvalDetailLabels.firstOrNull {
                line.startsWith("$it: ")
            }
            when {
                label != null -> rows += PermissionContextRowData(
                    label,
                    line.removePrefix("$label: "),
                )
                line.startsWith("Redirect from ") ->
                    rows += PermissionContextRowData("On", line)
                rows.isNotEmpty() -> {
                    val last = rows.removeLast()
                    rows += last.copy(value = last.value + "\n" + line)
                }
                else -> rows += PermissionContextRowData("Action", line)
            }
        }
    return rows
}

@Composable
internal fun PermissionText(
    text: String,
    style: TextStyle = PermissionTokens.body,
    modifier: Modifier = Modifier,
    color: Color = style.color,
    fontWeight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = style,
        color = color,
        fontWeight = fontWeight,
        maxLines = maxLines,
        textAlign = textAlign,
    )
}

@Composable
internal fun PermissionPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
) {
    val accent = if (danger) {
        PermissionTokens.red
    } else {
        PermissionTokens.teal
    }
    if (filled) {
        Button(
            onClick = onClick,
            modifier = modifier.heightIn(
                min = PermissionTokens.buttonHeight,
            ),
            enabled = enabled,
            shape = RoundedCornerShape(PermissionTokens.pillRadius),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = Color.White,
                disabledContainerColor = PermissionTokens.track,
                disabledContentColor = PermissionTokens.faint,
            ),
            contentPadding = PaddingValues(
                horizontal = 8.dp,
                vertical = 8.dp,
            ),
        ) {
            PermissionText(
                label,
                PermissionTokens.button,
                textAlign = TextAlign.Center,
            )
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.heightIn(
                min = PermissionTokens.buttonHeight,
            ),
            enabled = enabled,
            shape = RoundedCornerShape(PermissionTokens.pillRadius),
            border = BorderStroke(1.5.dp, accent),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = accent,
                containerColor = PermissionTokens.surface,
                disabledContentColor = PermissionTokens.faint,
            ),
            contentPadding = PaddingValues(
                horizontal = 8.dp,
                vertical = 8.dp,
            ),
        ) {
            PermissionText(
                label,
                PermissionTokens.button,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun PermissionDecisionButtons(
    denyLabel: String,
    allowLabel: String,
    onDeny: () -> Unit,
    onAllow: () -> Unit,
    modifier: Modifier = Modifier,
    allowEnabled: Boolean = true,
    allowDanger: Boolean = false,
    denyDanger: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionPillButton(
            label = denyLabel,
            onClick = onDeny,
            modifier = Modifier.weight(1f),
            filled = false,
            danger = denyDanger,
        )
        PermissionPillButton(
            label = allowLabel,
            onClick = onAllow,
            modifier = Modifier.weight(1f),
            filled = true,
            danger = allowDanger,
            enabled = allowEnabled,
        )
    }
}

@Composable
internal fun PermissionContextRows(
    rows: List<PermissionContextRowData>,
) {
    if (rows.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PermissionTokens.blockRadius),
        color = PermissionTokens.greyBlock,
    ) {
        Column(
            Modifier.padding(PermissionTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(
                PermissionTokens.rowGap,
            ),
        ) {
            rows.forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PermissionText(
                        row.label,
                        PermissionTokens.bodySmall,
                        Modifier.widthIn(min = 76.dp, max = 96.dp),
                        color = PermissionTokens.muted,
                        fontWeight = FontWeight.SemiBold,
                    )
                    PermissionText(
                        row.value,
                        PermissionTokens.bodySmall,
                        Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PermissionDialogShell(
    footer: @Composable (ColumnScope.() -> Unit)? = null,
    dismissible: Boolean = false,
    onDismiss: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = dismissible,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            shape = RoundedCornerShape(PermissionTokens.dialogRadius),
            color = PermissionTokens.surface,
        ) {
            Column(Modifier.heightIn(max = 680.dp)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(PermissionTokens.dialogPadding),
                    verticalArrangement = Arrangement.spacedBy(
                        PermissionTokens.sectionGap,
                    ),
                ) {
                    content()
                }
                if (footer != null) {
                    Column(
                        Modifier.padding(
                            start = PermissionTokens.dialogPadding,
                            end = PermissionTokens.dialogPadding,
                            top = 2.dp,
                            bottom = PermissionTokens.dialogPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        footer()
                    }
                }
            }
        }
    }
}

@Composable
internal fun PermissionDialogHeader(
    title: String,
    subtitle: String? = null,
    onMinimize: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PermissionText(title, PermissionTokens.title)
            if (subtitle != null) {
                PermissionText(
                    subtitle,
                    PermissionTokens.bodySmall,
                    color = PermissionTokens.muted,
                )
            }
        }
        if (onMinimize != null) {
            TextButton(
                onClick = onMinimize,
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                PermissionText(
                    "Minimize",
                    PermissionTokens.bodySmall,
                    color = PermissionTokens.teal,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun PermissionSettingsCard(
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
        shape = RoundedCornerShape(PermissionTokens.cardRadius),
        color = PermissionTokens.surface,
        border = BorderStroke(1.dp, PermissionTokens.border),
    ) {
        Column(
            Modifier.padding(PermissionTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(
                PermissionTokens.sectionGap,
            ),
        ) {
            content()
        }
    }
}

@Composable
internal fun PermissionNavRow(
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = PermissionTokens.rowMinHeight)
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PermissionText(
            title,
            PermissionTokens.body,
            Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold,
        )
        PermissionText(
            value,
            PermissionTokens.bodySmall,
            color = PermissionTokens.muted,
            maxLines = 1,
        )
        PermissionText(
            "›",
            PermissionTokens.heading,
            color = PermissionTokens.muted,
        )
    }
}

@Composable
internal fun PermissionDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(PermissionTokens.border),
    )
}

@Composable
internal fun PermissionSwitchRow(
    title: String,
    description: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = PermissionTokens.rowMinHeight)
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PermissionText(
                title,
                PermissionTokens.body,
                color = if (enabled) {
                    PermissionTokens.ink
                } else {
                    PermissionTokens.faint
                },
                fontWeight = FontWeight.SemiBold,
            )
            if (description != null) {
                PermissionText(
                    description,
                    PermissionTokens.caption,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onChange else null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PermissionTokens.teal,
                checkedBorderColor = PermissionTokens.teal,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = PermissionTokens.track,
                uncheckedBorderColor = PermissionTokens.border,
                disabledCheckedTrackColor =
                    PermissionTokens.teal.copy(alpha = 0.4f),
                disabledUncheckedTrackColor = PermissionTokens.greyBlock,
            ),
        )
    }
}

@Composable
internal fun PermissionCheckboxRow(
    title: String,
    description: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
        shape = RoundedCornerShape(PermissionTokens.blockRadius),
        color = PermissionTokens.subdomainBlock,
    ) {
        Row(
            Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onChange,
                colors = CheckboxDefaults.colors(
                    checkedColor = PermissionTokens.teal,
                    uncheckedColor = PermissionTokens.muted,
                    checkmarkColor = Color.White,
                ),
            )
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                PermissionText(
                    title,
                    PermissionTokens.body,
                    fontWeight = FontWeight.SemiBold,
                )
                if (description != null) {
                    PermissionText(
                        description,
                        PermissionTokens.caption,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PermissionChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = PermissionTokens.rowMinHeight)
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(
                    if (selected) {
                        PermissionTokens.teal
                    } else {
                        PermissionTokens.surface
                    },
                    CircleShape,
                )
                .border(
                    1.5.dp,
                    if (selected) {
                        PermissionTokens.teal
                    } else {
                        PermissionTokens.border
                    },
                    CircleShape,
                )
                .padding(2.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                PermissionText(
                    "✓",
                    PermissionTokens.caption,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Box(
                    Modifier
                        .size(16.dp)
                        .background(
                            PermissionTokens.surface,
                            CircleShape,
                        ),
                )
            }
        }
        PermissionText(
            title,
            PermissionTokens.body,
            Modifier.weight(1f),
            fontWeight = if (selected) {
                FontWeight.Bold
            } else {
                FontWeight.Normal
            },
        )
    }
}

@Composable
internal fun PermissionTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    singleLine: Boolean = false,
    minLines: Int = 1,
    monospace: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            PermissionText(label, PermissionTokens.bodySmall)
        },
        placeholder = placeholder?.let {
            { PermissionText(it, PermissionTokens.bodySmall) }
        },
        supportingText = supportingText?.let {
            { PermissionText(it, PermissionTokens.caption) }
        },
        singleLine = singleLine,
        minLines = minLines,
        textStyle = PermissionTokens.bodySmall.copy(
            fontFamily = if (monospace) {
                FontFamily.Monospace
            } else {
                PermissionTokens.fontFamily
            },
        ),
        shape = RoundedCornerShape(PermissionTokens.blockRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = PermissionTokens.ink,
            unfocusedTextColor = PermissionTokens.ink,
            focusedContainerColor = PermissionTokens.surface,
            unfocusedContainerColor = PermissionTokens.surface,
            focusedBorderColor = PermissionTokens.teal,
            unfocusedBorderColor = PermissionTokens.border,
            focusedLabelColor = PermissionTokens.teal,
            unfocusedLabelColor = PermissionTokens.muted,
            cursorColor = PermissionTokens.teal,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PermissionChip(
    label: String,
    background: Color,
    textColor: Color,
    muted: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = if (onClick != null) {
            Modifier.clickable { onClick() }
        } else {
            Modifier
        },
        shape = RoundedCornerShape(PermissionTokens.pillRadius),
        color = if (muted) PermissionTokens.mutedChip else background,
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = PermissionTokens.chip,
            color = if (muted) {
                textColor.copy(alpha = 0.55f)
            } else {
                textColor
            },
            maxLines = 1,
            softWrap = false,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PermissionLegend(
    withMeanings: Boolean = false,
) {
    if (withMeanings) {
        Column(
            verticalArrangement = Arrangement.spacedBy(
                PermissionTokens.rowGap,
            ),
        ) {
            PermissionLevel.entries.forEach { level ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(
                                permissionLevelColor(level),
                                CircleShape,
                            ),
                    )
                    PermissionText(
                        level.label,
                        PermissionTokens.bodySmall,
                        Modifier.widthIn(min = 72.dp),
                        fontWeight = FontWeight.SemiBold,
                    )
                    PermissionText(
                        permissionLevelMeaning(level),
                        PermissionTokens.bodySmall,
                        Modifier.weight(1f),
                        color = PermissionTokens.muted,
                    )
                }
            }
        }
    } else {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PermissionLevel.entries.forEach { level ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(
                                permissionLevelColor(level),
                                CircleShape,
                            ),
                    )
                    PermissionText(
                        level.label,
                        PermissionTokens.caption,
                        color = PermissionTokens.ink,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PermissionWarningBlock(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PermissionTokens.blockRadius),
        color = PermissionTokens.warningBlock,
    ) {
        PermissionText(
            text,
            PermissionTokens.bodySmall,
            Modifier.padding(PermissionTokens.cardPadding),
            color = PermissionTokens.warningInk,
            fontWeight = FontWeight.Medium,
        )
    }
}

class MinimizedApprovalState {
    var minimizedId by mutableStateOf<String?>(null)
    var offsetX by mutableStateOf(0f)
    var offsetY by mutableStateOf(0f)

    fun minimize(id: String) {
        minimizedId = id
    }

    fun restore(id: String) {
        if (minimizedId == id) minimizedId = null
    }

    fun isMinimized(id: String): Boolean = minimizedId == id
}

@Composable
fun rememberMinimizedApprovalState(): MinimizedApprovalState =
    remember { MinimizedApprovalState() }

@Composable
fun MinimizableApproval(
    id: String,
    state: MinimizedApprovalState,
    onMinimize: () -> Unit = {},
    content: @Composable (minimize: () -> Unit) -> Unit,
) {
    if (state.isMinimized(id)) {
        Box(Modifier.fillMaxSize()) {
            FloatingActionButton(
                onClick = { state.restore(id) },
                shape = CircleShape,
                containerColor = PermissionTokens.surface,
                contentColor = PermissionTokens.ink,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 96.dp)
                    .offset {
                        IntOffset(
                            state.offsetX.roundToInt(),
                            state.offsetY.roundToInt(),
                        )
                    }
                    .pointerInput(id) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            state.offsetX += drag.x
                            state.offsetY += drag.y
                        }
                    },
            ) {
                Text("⚠️", fontSize = 22.sp)
            }
        }
    } else {
        content {
            state.minimize(id)
            onMinimize()
        }
    }
}
