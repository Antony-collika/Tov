package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.browser.PermissionLevel
import com.example.byokchat.browser.SiteAction
import com.example.byokchat.browser.SiteMode
import com.example.byokchat.browser.SiteModeChoice
import com.example.byokchat.browser.SiteModeTable
import kotlin.math.roundToInt

fun permissionLevelColor(level: PermissionLevel): Color =
    when (level) {
        PermissionLevel.THIS_SITE -> Color(0xFF2E9E4F)
        PermissionLevel.THIS_TURN -> Color(0xFF2F6FDE)
        PermissionLevel.ONCE -> Color(0xFFE3B505)
        PermissionLevel.BLOCK -> Color(0xFFD64545)
    }

@Composable
fun PermissionLevelChip(level: PermissionLevel) {
    Box(
        Modifier
            .width(34.dp)
            .height(14.dp)
            .background(
                permissionLevelColor(level),
                RoundedCornerShape(7.dp),
            ),
    )
}

@Composable
fun SiteModeCards(
    selectedMode: SiteMode,
    customLevels: Map<SiteAction, PermissionLevel>?,
    onSelect: (SiteMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            SiteMode.RELAXED,
            SiteMode.BALANCED,
            SiteMode.STRICT,
        ).forEach { mode ->
            val selected = selectedMode == mode ||
                selectedMode == SiteMode.CUSTOM &&
                customLevels != null &&
                SiteModeTable.modeFor(customLevels) == mode
            val levels = if (
                selectedMode == SiteMode.CUSTOM && selected &&
                customLevels != null
            ) {
                SiteModeTable.complete(customLevels)
            } else {
                SiteModeTable.levels(mode)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (selected) 1f else 0.45f)
                    .clickable { onSelect(mode) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    if (selected) 2.dp else 1.dp,
                    if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
            ) {
                Column(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (selectedMode == SiteMode.CUSTOM &&
                                selected
                            ) {
                                "Custom"
                            } else {
                                mode.label
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    SiteAction.entries.chunked(2).forEach { pair ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.spacedBy(12.dp),
                        ) {
                            pair.forEach { action ->
                                Row(
                                    Modifier.weight(1f),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                    horizontalArrangement =
                                        Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        action.label,
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                    )
                                    PermissionLevelChip(
                                        levels.getValue(action),
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Box(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionLevelDropdown(
    level: PermissionLevel,
    onChange: (PermissionLevel) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            modifier = Modifier.clickable { expanded = true },
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PermissionLevelChip(level)
                Text(level.label, fontSize = 13.sp, maxLines = 1)
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = "Choose",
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
                            PermissionLevelChip(choice)
                            Text(choice.label)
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
fun SitePermissionModifyTable(
    levels: Map<SiteAction, PermissionLevel>,
    onChange: (Map<SiteAction, PermissionLevel>) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SiteAction.entries.forEach { action ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    action.label,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                PermissionLevelDropdown(
                    level = levels.getValue(action),
                    onChange = { level ->
                        onChange(levels + (action to level))
                    },
                )
            }
        }
    }
}

@Composable
fun AlsoAllowSubdomainsRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(
            "Also allow subdomains of this site",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun PermissionColorLegend() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PermissionLevel.entries.forEach { level ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PermissionLevelChip(level)
                Text(
                    when (level) {
                        PermissionLevel.THIS_SITE ->
                            "This site — allowed on this site " +
                                "until the permission expires."
                        PermissionLevel.THIS_TURN ->
                            "This turn — asks once for the group " +
                                "at the start of a new turn."
                        PermissionLevel.ONCE ->
                            "Once — asks every single time."
                        PermissionLevel.BLOCK ->
                            "Block — never allowed."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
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
            Text("Minimize")
        }
    }
}

class SiteModeChoiceState(
    initialMode: SiteMode,
    initialCustomLevels: Map<SiteAction, PermissionLevel>?,
    initialIncludeSubdomains: Boolean,
) {
    var selectedMode by mutableStateOf(initialMode)
    var customLevels by mutableStateOf(
        initialCustomLevels?.let { SiteModeTable.complete(it) },
    )
    var includeSubdomains by mutableStateOf(initialIncludeSubdomains)
    var modifying by mutableStateOf(false)
}

@Composable
fun rememberSiteModeChoiceState(
    key: Any?,
    initialMode: SiteMode,
    initialCustomLevels: Map<SiteAction, PermissionLevel>?,
    initialIncludeSubdomains: Boolean,
): SiteModeChoiceState = remember(key) {
    SiteModeChoiceState(
        initialMode, initialCustomLevels, initialIncludeSubdomains,
    )
}

@Composable
fun SiteModeChoiceDialog(
    host: String,
    state: SiteModeChoiceState,
    confirmLabel: String,
    denyLabel: String,
    onConfirm: (SiteModeChoice) -> Unit,
    onDeny: () -> Unit,
    onMinimize: () -> Unit,
    contextText: String? = null,
) {
    val levels = if (state.selectedMode == SiteMode.CUSTOM) {
        SiteModeTable.complete(state.customLevels.orEmpty())
    } else {
        SiteModeTable.levels(state.selectedMode)
    }
    AlertDialog(
        onDismissRequest = { },
        properties = AgentPromptDialogProperties,
        title = {
            ApprovalDialogTitle(host, onMinimize)
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (contextText != null) {
                    Text(
                        contextText,
                        style = MaterialTheme.typography.bodyMedium,
                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.modifying) {
                    Text(
                        "Custom",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    SitePermissionModifyTable(
                        levels = levels,
                        onChange = { changed ->
                            state.customLevels = changed
                            state.selectedMode =
                                SiteModeTable.modeFor(changed)
                            if (state.selectedMode != SiteMode.CUSTOM) {
                                state.customLevels = null
                            }
                        },
                    )
                    TextButton(onClick = { state.modifying = false }) {
                        Text("Back")
                    }
                } else {
                    SiteModeCards(
                        selectedMode = state.selectedMode,
                        customLevels = state.customLevels,
                        onSelect = { mode ->
                            state.selectedMode = mode
                            state.customLevels = null
                        },
                    )
                    TextButton(onClick = { state.modifying = true }) {
                        Text("click here to modify")
                    }
                }
                AlsoAllowSubdomainsRow(
                    checked = state.includeSubdomains,
                    onChange = { state.includeSubdomains = it },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        SiteModeChoice(
                            mode = state.selectedMode,
                            customLevels =
                                if (state.selectedMode == SiteMode.CUSTOM) {
                                    levels
                                } else {
                                    null
                                },
                            includeSubdomains =
                                state.includeSubdomains,
                        ),
                    )
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDeny) { Text(denyLabel) }
        },
    )
}

class AgentWebOnboardingState(
    initialMode: SiteMode,
    initialDurationDays: Int,
) {
    var step by mutableStateOf(0)
    var selectedMode by mutableStateOf(initialMode)
    var durationDays by mutableStateOf(initialDurationDays)
}

@Composable
fun AgentWebOnboardingDialog(
    state: AgentWebOnboardingState,
    onDone: (SiteMode, Int) -> Unit,
    onSkip: () -> Unit,
    onMinimize: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { },
        properties = AgentPromptDialogProperties,
        title = {
            ApprovalDialogTitle(
                "Before the agent uses websites",
                onMinimize,
            )
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Step ${state.step + 1} of 3",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (state.step) {
                    0 -> {
                        Text(
                            "The agent can open pages, click, fill " +
                                "forms, send, upload, download and " +
                                "run scripts on sites you allow. " +
                                "A website can also try to trick " +
                                "the agent with text on the page, " +
                                "so permissions matter.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        PermissionColorLegend()
                        Text(
                            "Warning: if you are signed in to a " +
                                "site, the agent works with your " +
                                "signed-in account on that site. " +
                                "It can see and do what your " +
                                "account can see and do there.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            "You can change permissions later in " +
                                "Browser settings, under Agent " +
                                "access. Payment, deletion and " +
                                "transfer always ask. Password, " +
                                "one-time-code and card fields " +
                                "stay locked.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    1 -> {
                        Text(
                            "Default mode for new sites",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        SiteModeCards(
                            selectedMode = state.selectedMode,
                            state.customLevels = null,
                            onSelect = { state.selectedMode = it },
                        )
                        Text(
                            "This site permission lasts",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(30, 60, 90).forEach { days ->
                                val selected =
                                    state.durationDays == days
                                Surface(
                                    modifier = Modifier
                                        .clickable {
                                            state.durationDays = days
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme
                                            .primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme
                                            .surfaceContainerLow
                                    },
                                    border = BorderStroke(
                                        if (selected) 2.dp else 1.dp,
                                        if (selected) {
                                            MaterialTheme.colorScheme
                                                .primary
                                        } else {
                                            MaterialTheme.colorScheme
                                                .outlineVariant
                                        },
                                    ),
                                ) {
                                    Text(
                                        "$days days",
                                        Modifier.padding(
                                            horizontal = 14.dp,
                                            vertical = 10.dp,
                                        ),
                                        fontWeight = if (selected) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Text(
                            "No permission table can cover every " +
                                "grey area on every website. A " +
                                "button with a harmless name can " +
                                "still do something important, " +
                                "and the app cannot always tell. " +
                                "Choose modes you are comfortable " +
                                "with, and check the site when " +
                                "you are unsure.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (state.step < 2) {
                        state.step += 1
                    } else {
                        onDone(state.selectedMode, state.durationDays)
                    }
                },
            ) {
                Text(
                    if (state.step < 2) {
                        "Next"
                    } else {
                        "I understand"
                    },
                )
            }
        },
        dismissButton = {
            Row {
                if (state.step > 0) {
                    TextButton(
                        onClick = { state.step -= 1 },
                    ) { Text("Back") }
                }
                TextButton(onClick = onSkip) { Text("Skip") }
            }
        },
    )
}
