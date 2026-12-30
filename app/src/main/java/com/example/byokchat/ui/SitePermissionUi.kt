package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.PermissionLevel
import com.example.byokchat.browser.SiteAction
import com.example.byokchat.browser.SiteMode
import com.example.byokchat.browser.SiteModeChoice
import com.example.byokchat.browser.SiteModeTable
import com.example.byokchat.browser.SitePermissionProfiles

@Composable
internal fun ActionLevelChip(
    action: SiteAction,
    level: PermissionLevel,
    muted: Boolean = false,
) {
    PermissionChip(
        label = action.label,
        background = permissionLevelChipColor(level),
        textColor = permissionLevelTextColor(level),
        muted = muted,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionLevelChips(
    levels: Map<SiteAction, PermissionLevel>,
    mode: SiteMode = SiteMode.BALANCED,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(
            PermissionTokens.chipGap,
        ),
    ) {
        modeChipRows(mode).forEach { row ->
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    PermissionTokens.chipGap,
                ),
                verticalArrangement = Arrangement.spacedBy(
                    PermissionTokens.chipGap,
                ),
            ) {
                row.forEach { action ->
                    ActionLevelChip(action, levels.getValue(action))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SiteModeCards(
    selectedMode: SiteMode,
    customLevels: Map<SiteAction, PermissionLevel>?,
    onSelect: (SiteMode) -> Unit,
    baseMode: SiteMode = SiteMode.BALANCED,
) {
    val modes = buildList {
        add(SiteMode.RELAXED)
        add(SiteMode.BALANCED)
        add(SiteMode.STRICT)
        if (selectedMode == SiteMode.CUSTOM || customLevels != null) {
            add(SiteMode.CUSTOM)
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        modes.forEach { mode ->
            val selected = selectedMode == mode
            val levels = if (mode == SiteMode.CUSTOM) {
                SiteModeTable.complete(customLevels.orEmpty())
            } else {
                SiteModeTable.levels(mode)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(mode) },
                shape = RoundedCornerShape(
                    PermissionTokens.cardRadius,
                ),
                color = if (selected) {
                    siteModeCardColor(mode)
                } else {
                    PermissionTokens.unselectedCard
                },
                border = BorderStroke(
                    if (selected) 2.dp else 1.dp,
                    if (selected) {
                        siteModeBorderColor(mode)
                    } else {
                        PermissionTokens.border
                    },
                ),
                shadowElevation = if (selected) 3.dp else 0.dp,
            ) {
                Column(
                    Modifier.padding(
                        horizontal = 10.dp,
                        vertical = 8.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(
                        PermissionTokens.chipGap,
                    ),
                ) {
                    modeChipRows(
                        if (mode == SiteMode.CUSTOM) {
                            baseMode
                        } else {
                            mode
                        },
                    ).forEachIndexed { rowIndex, row ->
                        FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(
                                    PermissionTokens.chipGap,
                                ),
                            verticalArrangement =
                                Arrangement.spacedBy(
                                    PermissionTokens.chipGap,
                                ),
                        ) {
                            if (rowIndex == 0) {
                                PermissionText(
                                    mode.label,
                                    PermissionTokens.modeName,
                                    Modifier
                                        .widthIn(min = 62.dp)
                                        .padding(end = 2.dp)
                                        .align(Alignment.CenterVertically),
                                    color = if (selected) {
                                        PermissionTokens.ink
                                    } else {
                                        PermissionTokens.faint
                                    },
                                    maxLines = 1,
                                )
                            }
                            row.forEach { action ->
                                Box(
                                    Modifier.align(
                                        Alignment.CenterVertically,
                                    ),
                                ) {
                                    ActionLevelChip(
                                        action,
                                        levels.getValue(action),
                                        muted = !selected,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionColorLegend() {
    PermissionLegend()
}

@Composable
fun AlsoAllowSubdomainsRow(
    host: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    PermissionCheckboxRow(
        title = "Also allow subdomains",
        description = "e.g. checkout.$host",
        checked = checked,
        onChange = onChange,
    )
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
                shape = RoundedCornerShape(
                    PermissionTokens.pillRadius,
                ),
                color = if (selected) {
                    PermissionTokens.teal
                } else {
                    PermissionTokens.surface
                },
                border = BorderStroke(
                    1.dp,
                    if (selected) {
                        PermissionTokens.teal
                    } else {
                        PermissionTokens.border
                    },
                ),
            ) {
                PermissionText(
                    "$days days",
                    PermissionTokens.bodySmall,
                    Modifier.padding(vertical = 8.dp),
                    color = if (selected) {
                        Color.White
                    } else {
                        PermissionTokens.ink
                    },
                    fontWeight = if (selected) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                    maxLines = 1,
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
    Column(
        verticalArrangement = Arrangement.spacedBy(
            PermissionTokens.rowGap,
        ),
    ) {
        PermissionText(
            "This site lasts",
            PermissionTokens.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
        DurationPills(selectedDays, onSelect)
    }
}

@Composable
internal fun PermissionGreyNotes(lines: List<String>) {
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
            lines.forEach { line ->
                PermissionText(line, PermissionTokens.bodySmall)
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

internal val AgentAccessPriorityNotes = listOf(
    "Hard-locked fields (password, OTP, card) are always blocked.",
    "Pay, delete and transfer always ask.",
    "Field filling rules win over the site mode.",
    "The site mode decides the rest. A dangerous download " +
        "still warns.",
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
            shape = RoundedCornerShape(PermissionTokens.pillRadius),
            color = permissionLevelChipColor(level),
            border = BorderStroke(1.5.dp, textColor),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                PermissionText(
                    level.label,
                    PermissionTokens.bodySmall,
                    color = textColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = "Choose",
                    tint = textColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = PermissionTokens.surface,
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
                            PermissionText(
                                choice.label,
                                PermissionTokens.bodySmall,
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
    level: PermissionLevel,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PermissionText(
            label,
            PermissionTokens.body,
            Modifier.weight(1f),
        )
        PermissionChip(
            label = pill,
            background = permissionLevelChipColor(level),
            textColor = permissionLevelTextColor(level),
        )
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
                    .heightIn(min = 42.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PermissionText(
                    action.label,
                    PermissionTokens.body,
                    Modifier.weight(1f),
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
            level = PermissionLevel.ONCE,
        )
        FixedPermissionRow(
            label = "Password · OTP · card",
            pill = "Blocked",
            level = PermissionLevel.BLOCK,
        )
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
            SiteModeTable.closestMode(
                SiteModeTable.complete(initialCustomLevels.orEmpty()),
            )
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
        if (mode == SiteMode.CUSTOM) {
            if (customLevels == null) customLevels = levels
            selectedMode = SiteMode.CUSTOM
            return
        }
        selectedMode = mode
        baseMode = mode
    }

    fun applyLevels(changed: Map<SiteAction, PermissionLevel>) {
        val mode = SiteModeTable.modeFor(changed)
        if (selectedMode != SiteMode.CUSTOM &&
            mode == SiteMode.CUSTOM
        ) {
            baseMode = selectedMode
        }
        selectedMode = mode
        if (mode == SiteMode.CUSTOM) {
            customLevels = SiteModeTable.complete(changed)
        } else {
            baseMode = mode
        }
    }

    fun resetToBase() {
        selectedMode = baseMode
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
internal fun CustomModeCaption(state: SiteModeChoiceState) {
    if (state.selectedMode == SiteMode.CUSTOM) {
        PermissionText(
            "Custom — based on ${state.baseMode.label}. " +
                "Editing any row makes this Custom.",
            PermissionTokens.bodySmall,
            color = PermissionTokens.teal,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun SitePermissionModifyContent(
    host: String,
    state: SiteModeChoiceState,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(
            PermissionTokens.sectionGap,
        ),
    ) {
        PermissionText(host, PermissionTokens.heading)
        AlsoAllowSubdomainsRow(
            host = host,
            checked = state.includeSubdomains,
            onChange = { state.includeSubdomains = it },
        )
        SiteDurationPicker(
            selectedDays = state.durationDays,
            onSelect = { state.durationDays = it },
        )
        PermissionText(
            if (state.selectedMode == SiteMode.CUSTOM) {
                "Custom"
            } else {
                state.selectedMode.label
            },
            PermissionTokens.heading,
        )
        CustomModeCaption(state)
        if (state.selectedMode != SiteMode.CUSTOM) {
            PermissionText(
                "Editing any row makes this Custom.",
                PermissionTokens.caption,
            )
        }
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
            style = PermissionTokens.bodySmall,
            color = PermissionTokens.teal,
            fontWeight = FontWeight.SemiBold,
            textDecoration = TextDecoration.Underline,
        )
        PermissionPillButton(
            label = "‹ Modes",
            onClick = { state.modifying = false },
            modifier = Modifier.fillMaxWidth(),
            filled = false,
        )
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
    redirectSourceHost: String? = null,
) {
    PermissionDialogShell(
        footer = {
            PermissionDecisionButtons(
                denyLabel = denyLabel,
                allowLabel = confirmLabel
                    ?: "Allow with ${state.selectedMode.label}",
                onDeny = onDeny,
                onAllow = { onConfirm(state.toChoice()) },
            )
        },
    ) {
        PermissionDialogHeader(
            title = heading,
            subtitle = subheading,
            onMinimize = onMinimize,
        )
        if (redirectSourceHost != null &&
            redirectSourceHost.isNotBlank()
        ) {
            PermissionText(
                "Redirected from $redirectSourceHost",
                PermissionTokens.bodySmall,
                color = PermissionTokens.warningInk,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (contextText != null) {
            PermissionText(contextText, PermissionTokens.bodySmall)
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
                baseMode = state.baseMode,
            )
            CustomModeCaption(state)
            PermissionColorLegend()
            Text(
                "click here to modify",
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .clickable { state.modifying = true }
                    .padding(vertical = 2.dp),
                style = PermissionTokens.bodySmall,
                color = PermissionTokens.teal,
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
            if (state.step > 0) {
                PermissionDecisionButtons(
                    denyLabel = "Back",
                    allowLabel = if (state.step < 2) {
                        "Next"
                    } else {
                        "I understand"
                    },
                    onDeny = { state.step -= 1 },
                    onAllow = {
                        if (state.step < 2) {
                            state.step += 1
                        } else {
                            onDone(state.durationDays)
                        }
                    },
                    denyDanger = false,
                )
            } else {
                PermissionPillButton(
                    label = "Next",
                    onClick = { state.step += 1 },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onSkip) {
                    PermissionText(
                        "Skip",
                        PermissionTokens.bodySmall,
                        color = PermissionTokens.muted,
                    )
                }
            }
        },
    ) {
        PermissionDialogHeader(
            title = "Agent access",
            subtitle = "First time",
            onMinimize = onMinimize,
        )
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
                                PermissionTokens.teal
                            } else {
                                PermissionTokens.track
                            },
                            RoundedCornerShape(
                                PermissionTokens.pillRadius,
                            ),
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
                PermissionLegend(withMeanings = true)
                PermissionWarningBlock(
                    "Signed-in warning: where you are signed " +
                        "in, the agent works with your account " +
                        "and can see and do what your account " +
                        "can. Only tabs marked With AI are " +
                        "open to the agent.",
                )
                PermissionText(
                    "Change anything later in Settings → " +
                        "Agent access.",
                    PermissionTokens.bodySmall,
                    color = PermissionTokens.muted,
                )
            }
            1 -> {
                PermissionText(
                    "How long a site permission lasts",
                    PermissionTokens.heading,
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
                PermissionText(
                    "Grey areas",
                    PermissionTokens.heading,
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
