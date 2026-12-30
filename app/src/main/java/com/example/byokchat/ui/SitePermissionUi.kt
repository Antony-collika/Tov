package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.browser.PermissionLevel
import com.example.byokchat.browser.SiteAction
import com.example.byokchat.browser.SiteMode
import com.example.byokchat.browser.SiteModeChoice
import com.example.byokchat.browser.SiteModeTable
import com.example.byokchat.browser.SitePermissionProfiles
import kotlin.math.roundToInt

internal val PermissionInk = Color(0xFF111827)
internal val PermissionMuted = Color(0xFF4B5563)
internal val PermissionTeal = Color(0xFF0F766E)
internal val PermissionBorder = Color(0xFFD1D5DB)
internal val PermissionGreyBlock = Color(0xFFF3F4F6)
internal val PermissionSubdomainBlock = Color(0xFFEDF3F5)
internal val PermissionRed = Color(0xFFB91C1C)

fun permissionLevelColor(level: PermissionLevel): Color =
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
        PermissionLevel.BLOCK -> Color(0xFFB91C1C)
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
        SiteMode.BALANCED -> PermissionTeal
        SiteMode.STRICT -> Color(0xFF7C3AED)
        SiteMode.CUSTOM -> PermissionTeal
    }

internal fun siteModeCardColor(mode: SiteMode): Color =
    when (mode) {
        SiteMode.RELAXED -> Color(0xFFFFF7E6)
        SiteMode.BALANCED -> Color(0xFFE6F4F1)
        SiteMode.STRICT -> Color(0xFFF1EAFE)
        SiteMode.CUSTOM -> Color(0xFFE6F4F1)
    }

@Composable
internal fun ActionLevelChips(
    levels: Map<SiteAction, PermissionLevel>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SiteAction.entries.chunked(4).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEach { action ->
                    val level = levels.getValue(action)
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                        color = permissionLevelChipColor(level),
                    ) {
                        Text(
                            action.label,
                            Modifier.padding(
                                horizontal = 4.dp,
                                vertical = 5.dp,
                            ),
                            color = permissionLevelTextColor(level),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SiteModeCards(
    selectedMode: SiteMode,
    customLevels: Map<SiteAction, PermissionLevel>?,
    onSelect: (SiteMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(
            SiteMode.RELAXED,
            SiteMode.BALANCED,
            SiteMode.STRICT,
        ).forEach { mode ->
            val customHere = selectedMode == SiteMode.CUSTOM &&
                customLevels != null &&
                mode == SiteMode.BALANCED
            val selected = selectedMode == mode || customHere
            val shownMode = if (customHere) SiteMode.CUSTOM else mode
            val levels = if (customHere) {
                SiteModeTable.complete(customLevels)
            } else {
                SiteModeTable.levels(mode)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (selected) 1f else 0.55f)
                    .clickable { onSelect(mode) },
                shape = RoundedCornerShape(18.dp),
                color = if (selected) {
                    siteModeCardColor(shownMode)
                } else {
                    Color.White
                },
                border = BorderStroke(
                    if (selected) 2.dp else 1.dp,
                    if (selected) {
                        siteModeBorderColor(shownMode)
                    } else {
                        PermissionBorder
                    },
                ),
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        shownMode.label,
                        color = PermissionInk,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    ActionLevelChips(levels)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionColorLegend() {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PermissionLevel.entries.forEach { level ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(
                            permissionLevelColor(level),
                            CircleShape,
                        ),
                )
                Text(
                    level.label,
                    color = PermissionInk,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun AlsoAllowSubdomainsRow(
    host: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
        shape = RoundedCornerShape(14.dp),
        color = PermissionSubdomainBlock,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onChange,
                colors = CheckboxDefaults.colors(
                    checkedColor = PermissionTeal,
                    uncheckedColor = PermissionMuted,
                    checkmarkColor = Color.White,
                ),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "Also allow subdomains",
                    color = PermissionInk,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "e.g. checkout.$host",
                    color = PermissionMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun DurationPills(
    selectedDays: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SitePermissionProfiles.DURATION_DAYS.forEach { days ->
            val selected = selectedDays == days
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(days) },
                shape = RoundedCornerShape(999.dp),
                color = if (selected) PermissionTeal else Color.White,
                border = BorderStroke(
                    1.dp,
                    if (selected) PermissionTeal else PermissionBorder,
                ),
            ) {
                Text(
                    "$days days",
                    Modifier.padding(vertical = 10.dp),
                    color = if (selected) Color.White else PermissionInk,
                    fontSize = 14.sp,
                    fontWeight = if (selected) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun SiteDurationPicker(
    selectedDays: Int,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "This site lasts",
            color = PermissionInk,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        DurationPills(selectedDays, onSelect)
    }
}

@Composable
internal fun PermissionGreyNotes(lines: List<String>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = PermissionGreyBlock,
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            lines.forEach { line ->
                Text(
                    line,
                    color = PermissionInk,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

internal val SitePermissionShortNotes = listOf(
    "Pay · delete · transfer: always ask, in every mode.",
    "Checkout, place order, subscribe, book, donate and " +
        "withdraw follow Click / Send above.",
    "Password · OTP · card: blocked in every mode.",
)

internal val SitePermissionModifyNotes = SitePermissionShortNotes +
    listOf(
        "New or changed scripts ask again before they run.",
        "Dangerous scripts get a strong warning and you " +
            "decide, except hard-locked fields stay blocked.",
    )

@Composable
fun PermissionLevelDropdown(
    level: PermissionLevel,
    onChange: (PermissionLevel) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val textColor = permissionLevelTextColor(level)
    Box {
        Surface(
            modifier = Modifier.clickable { expanded = true },
            shape = RoundedCornerShape(999.dp),
            color = Color.White,
            border = BorderStroke(1.5.dp, textColor),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    level.label,
                    color = textColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = "Choose",
                    tint = textColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            PermissionLevel.entries.forEach { choice ->
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .background(
                                        permissionLevelColor(choice),
                                        CircleShape,
                                    ),
                            )
                            Text(
                                choice.label,
                                color =
                                    permissionLevelTextColor(choice),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onChange(choice)
                    },
                )
            }
        }
    }
}

@Composable
internal fun FixedPermissionRow(
    label: String,
    pill: String,
    pillColor: Color,
    pillTextColor: Color,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            color = PermissionInk,
            fontSize = 15.sp,
        )
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = pillColor,
        ) {
            Text(
                pill,
                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                color = pillTextColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun SitePermissionModifyTable(
    levels: Map<SiteAction, PermissionLevel>,
    onChange: (Map<SiteAction, PermissionLevel>) -> Unit,
) {
    Column {
        SiteAction.entries.forEach { action ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    action.label,
                    Modifier.weight(1f),
                    color = PermissionInk,
                    fontSize = 15.sp,
                )
                PermissionLevelDropdown(
                    level = levels.getValue(action),
                    onChange = { level ->
                        onChange(levels + (action to level))
                    },
                )
            }
        }
        FixedPermissionRow(
            label = "Pay · delete · transfer",
            pill = "Always ask",
            pillColor = Color(0xFFFEF3C7),
            pillTextColor = Color(0xFF92400E),
        )
        FixedPermissionRow(
            label = "Password · OTP · card",
            pill = "Blocked",
            pillColor = Color(0xFFFEE2E2),
            pillTextColor = PermissionRed,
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

@Composable
fun ApprovalDialogTitle(
    title: String,
    onMinimize: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onMinimize) {
            Text("Minimize", color = PermissionTeal)
        }
    }
}

class SiteModeChoiceState(
    initialMode: SiteMode,
    initialCustomLevels: Map<SiteAction, PermissionLevel>?,
    initialIncludeSubdomains: Boolean,
    initialDurationDays: Int =
        SitePermissionProfiles.DEFAULT_DURATION_DAYS,
) {
    var selectedMode by mutableStateOf(initialMode)
    var customLevels by mutableStateOf(
        initialCustomLevels?.let { SiteModeTable.complete(it) },
    )
    var includeSubdomains by mutableStateOf(initialIncludeSubdomains)
    var durationDays by mutableStateOf(
        SitePermissionProfiles.normalizeDurationDays(
            initialDurationDays,
        ),
    )
    var baseMode by mutableStateOf(
        if (initialMode == SiteMode.CUSTOM) {
            SiteMode.BALANCED
        } else {
            initialMode
        },
    )
    var modifying by mutableStateOf(false)

    val levels: Map<SiteAction, PermissionLevel>
        get() = if (selectedMode == SiteMode.CUSTOM) {
            SiteModeTable.complete(customLevels.orEmpty())
        } else {
            SiteModeTable.levels(selectedMode)
        }

    fun selectMode(mode: SiteMode) {
        selectedMode = mode
        customLevels = null
        if (mode != SiteMode.CUSTOM) baseMode = mode
    }

    fun applyLevels(changed: Map<SiteAction, PermissionLevel>) {
        val mode = SiteModeTable.modeFor(changed)
        selectedMode = mode
        if (mode == SiteMode.CUSTOM) {
            customLevels = SiteModeTable.complete(changed)
        } else {
            customLevels = null
            baseMode = mode
        }
    }

    fun resetToBase() {
        selectedMode = baseMode
        customLevels = null
    }

    fun toChoice(): SiteModeChoice = SiteModeChoice(
        mode = selectedMode,
        customLevels = if (selectedMode == SiteMode.CUSTOM) {
            levels
        } else {
            null
        },
        includeSubdomains = includeSubdomains,
        durationDays = durationDays,
    )
}

@Composable
fun rememberSiteModeChoiceState(
    key: Any?,
    initialMode: SiteMode,
    initialCustomLevels: Map<SiteAction, PermissionLevel>?,
    initialIncludeSubdomains: Boolean,
    initialDurationDays: Int =
        SitePermissionProfiles.DEFAULT_DURATION_DAYS,
): SiteModeChoiceState = remember(key) {
    SiteModeChoiceState(
        initialMode,
        initialCustomLevels,
        initialIncludeSubdomains,
        initialDurationDays,
    )
}

@Composable
internal fun SitePermissionModifyContent(
    host: String,
    state: SiteModeChoiceState,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AlsoAllowSubdomainsRow(
            host = host,
            checked = state.includeSubdomains,
            onChange = { state.includeSubdomains = it },
        )
        SiteDurationPicker(
            selectedDays = state.durationDays,
            onSelect = { state.durationDays = it },
        )
        Text(
            if (state.selectedMode == SiteMode.CUSTOM) {
                "Custom"
            } else {
                state.selectedMode.label
            },
            color = PermissionInk,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        SitePermissionModifyTable(
            levels = state.levels,
            onChange = { state.applyLevels(it) },
        )
        PermissionGreyNotes(SitePermissionModifyNotes)
        Text(
            "Reset to ${state.baseMode.label}",
            Modifier
                .align(Alignment.CenterHorizontally)
                .clickable { state.resetToBase() }
                .padding(vertical = 4.dp),
            color = PermissionTeal,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textDecoration = TextDecoration.Underline,
        )
        OutlinedButton(
            onClick = { state.modifying = false },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, PermissionTeal),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = PermissionTeal,
            ),
        ) {
            Text("Back", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun PermissionDialogShell(
    footer: @Composable (ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color.White,
        ) {
            Column(Modifier.heightIn(max = 680.dp)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(12.dp),
                ) {
                    content()
                }
                if (footer != null) {
                    Column(
                        Modifier.padding(
                            start = 18.dp,
                            end = 18.dp,
                            top = 4.dp,
                            bottom = 18.dp,
                        ),
                        verticalArrangement =
                            Arrangement.spacedBy(4.dp),
                    ) {
                        footer()
                    }
                }
            }
        }
    }
}

@Composable
fun SiteModeChoiceDialog(
    host: String,
    state: SiteModeChoiceState,
    confirmLabel: String?,
    denyLabel: String,
    onConfirm: (SiteModeChoice) -> Unit,
    onDeny: () -> Unit,
    onMinimize: () -> Unit,
    heading: String = "Agent wants to use $host",
    subheading: String = "Manage permissions on this site",
    contextText: String? = null,
) {
    PermissionDialogShell(
        footer = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.5.dp, PermissionRed),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = PermissionRed,
                        containerColor = Color.White,
                    ),
                    contentPadding = PaddingValues(
                        horizontal = 8.dp,
                        vertical = 10.dp,
                    ),
                ) {
                    Text(
                        denyLabel,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
                Button(
                    onClick = { onConfirm(state.toChoice()) },
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PermissionTeal,
                        contentColor = Color.White,
                    ),
                    contentPadding = PaddingValues(
                        horizontal = 8.dp,
                        vertical = 10.dp,
                    ),
                ) {
                    Text(
                        confirmLabel
                            ?: "Allow with ${state.selectedMode.label}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    heading,
                    color = PermissionInk,
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    subheading,
                    color = PermissionMuted,
                    fontSize = 14.sp,
                )
            }
            TextButton(
                onClick = onMinimize,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    "Minimize",
                    color = PermissionTeal,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        if (contextText != null) {
            Text(
                contextText,
                color = PermissionInk,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
        if (state.modifying) {
            SitePermissionModifyContent(host, state)
        } else {
            AlsoAllowSubdomainsRow(
                host = host,
                checked = state.includeSubdomains,
                onChange = { state.includeSubdomains = it },
            )
            SiteModeCards(
                selectedMode = state.selectedMode,
                customLevels = state.customLevels,
                onSelect = { state.selectMode(it) },
            )
            PermissionColorLegend()
            SiteDurationPicker(
                selectedDays = state.durationDays,
                onSelect = { state.durationDays = it },
            )
            Text(
                "click here to modify",
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .clickable { state.modifying = true }
                    .padding(vertical = 4.dp),
                color = PermissionTeal,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textDecoration = TextDecoration.Underline,
            )
            PermissionGreyNotes(SitePermissionShortNotes)
        }
    }
}
class AgentWebOnboardingState(
    initialDurationDays: Int,
) {
    var step by mutableStateOf(0)
    var durationDays by mutableStateOf(
        SitePermissionProfiles.normalizeDurationDays(
            initialDurationDays,
        ),
    )
}

@Composable
fun AgentWebOnboardingDialog(
    state: AgentWebOnboardingState,
    onDone: (Int) -> Unit,
    onSkip: () -> Unit,
    onMinimize: () -> Unit,
) {
    PermissionDialogShell(
        footer = {
            Button(
                onClick = {
                    if (state.step < 2) {
                        state.step += 1
                    } else {
                        onDone(state.durationDays)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PermissionTeal,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    if (state.step < 2) "Next" else "I understand",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                if (state.step > 0) {
                    TextButton(onClick = { state.step -= 1 }) {
                        Text("Back", color = PermissionMuted)
                    }
                }
                TextButton(onClick = onSkip) {
                    Text("Skip", color = PermissionMuted)
                }
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Agent access",
                    color = PermissionInk,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "First time",
                    color = PermissionTeal,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            TextButton(
                onClick = onMinimize,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    "Minimize",
                    color = PermissionTeal,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(3) { index ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(6.dp)
                        .background(
                            if (index <= state.step) {
                                PermissionTeal
                            } else {
                                Color(0xFFE5E7EB)
                            },
                            RoundedCornerShape(999.dp),
                        ),
                )
            }
        }
        when (state.step) {
            0 -> {
                PermissionGreyNotes(
                    listOf(
                        "The agent can open, click, fill, send, " +
                            "upload, download and run scripts " +
                            "only on sites you allow. Text on a " +
                            "page can try to trick it, so each " +
                            "new site asks first.",
                        "Pay · delete · transfer always ask. " +
                            "Password · OTP · card stay blocked.",
                    ),
                )
                PermissionColorLegend()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFFF7E6),
                ) {
                    Text(
                        "Signed-in warning: where you are " +
                            "signed in, the agent works with " +
                            "your account and can see and do " +
                            "what your account can.",
                        Modifier.padding(14.dp),
                        color = Color(0xFF92400E),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Text(
                    "Change anything later in Settings → " +
                        "Agent access.",
                    color = PermissionMuted,
                    fontSize = 14.sp,
                )
            }
            1 -> {
                Text(
                    "How long a site permission lasts",
                    color = PermissionInk,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                DurationPills(
                    selectedDays = state.durationDays,
                    onSelect = { state.durationDays = it },
                )
                PermissionGreyNotes(
                    listOf(
                        "Balanced is selected for each new " +
                            "site. You can change the mode and " +
                            "the duration for each site when " +
                            "it asks, or later in Settings → " +
                            "Agent access.",
                        "This duration applies to new sites. " +
                            "Sites you already allowed keep " +
                            "their own expiry.",
                    ),
                )
            }
            else -> {
                Text(
                    "Grey areas",
                    color = PermissionInk,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                PermissionGreyNotes(
                    listOf(
                        "No permission table can cover every " +
                            "grey area on every website. A " +
                            "button with a harmless name can " +
                            "still do something important, and " +
                            "the app cannot always tell.",
                        "Choose modes you are comfortable " +
                            "with, and check the site yourself " +
                            "when you are unsure.",
                    ),
                )
            }
        }
    }
}
