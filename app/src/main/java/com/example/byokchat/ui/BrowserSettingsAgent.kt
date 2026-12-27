package com.example.byokchat.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.AutoScreenshotAfterMotionPolicy
import com.example.byokchat.browser.BrowserSettings
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.agentLogBytes
import com.example.byokchat.browser.agentLogEntries
import com.example.byokchat.browser.clearAgentLog

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentEfficiencySettingsPage(
    draftState: MutableState<BrowserSettings>,
    saveSettings: (BrowserSettings) -> Unit,
) {
    var draft by draftState
    SectionTitle("Image in tool result")
    BrowserSettingsCard {
        BrowserToggleRow(
            title = "Screenshot after motion",
            description = "When a cell click, drag, swipe or scroll " +
                "follows a result that included an image, attach " +
                "a verification screenshot to its result.",
            checked = draft.autoScreenshotAfterMotionEnabled,
        ) { enabled ->
            saveSettings(
                draft.copy(
                    autoScreenshotAfterMotionEnabled = enabled,
                ),
            )
        }
        SettingsRowDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                "Check page every: " +
                    "${formatVerificationSecondsSetting(draft.autoScreenshotCheckIntervalSeconds)} seconds",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Wait this long after the motion, then check " +
                    "whether the page has gone quiet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = draft.autoScreenshotCheckIntervalSeconds.toFloat(),
                onValueChange = { value ->
                    draft = draft.copy(
                        autoScreenshotCheckIntervalSeconds =
                            AutoScreenshotAfterMotionPolicy
                                .normalizeIntervalSeconds(
                                    value.toDouble(),
                                ),
                    )
                },
                onValueChangeFinished = { saveSettings(draft) },
                valueRange = AutoScreenshotAfterMotionPolicy
                    .INTERVAL_MIN_SECONDS.toFloat()..
                    AutoScreenshotAfterMotionPolicy
                        .INTERVAL_MAX_SECONDS.toFloat(),
                steps = 8,
                enabled = draft.autoScreenshotAfterMotionEnabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SettingsRowDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                "Rechecks: ${draft.autoScreenshotRechecks}",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "How many wait-and-check rounds before the " +
                    "final 3-second wait. Longest wait: " +
                    "${formatVerificationSecondsSetting(draft.autoScreenshotCheckIntervalSeconds)}" +
                    " x ${draft.autoScreenshotRechecks} + 3 = " +
                    "${formatVerificationSecondsSetting(AutoScreenshotAfterMotionPolicy.timeoutSeconds(draft.autoScreenshotCheckIntervalSeconds, draft.autoScreenshotRechecks))}" +
                    " seconds.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = draft.autoScreenshotRechecks.toFloat(),
                onValueChange = { value ->
                    draft = draft.copy(
                        autoScreenshotRechecks =
                            AutoScreenshotAfterMotionPolicy
                                .normalizeRechecks(
                                    value.toInt(),
                                ),
                    )
                },
                onValueChangeFinished = { saveSettings(draft) },
                valueRange = AutoScreenshotAfterMotionPolicy
                    .RECHECKS_MIN.toFloat()..
                    AutoScreenshotAfterMotionPolicy
                        .RECHECKS_MAX.toFloat(),
                steps = AutoScreenshotAfterMotionPolicy.RECHECKS_MAX -
                    AutoScreenshotAfterMotionPolicy.RECHECKS_MIN - 1,
                enabled = draft.autoScreenshotAfterMotionEnabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        BrowserSettingsFootnote(
            "If the page goes quiet at a check, the screenshot " +
                "is taken then. If not, the app waits the final " +
                "3 seconds and captures anyway, noting the page " +
                "may still be changing.",
        )
    }
    SectionTitle("Quick batch action")
    BrowserSettingsCard {
        BrowserToggleRow(
            title = "Quick batch action",
            description = "Run the actions in one web_batch " +
                "call back to back, and settle and check " +
                "the page once after the last action. " +
                "Faster, but a page change mid-batch can " +
                "move later targets; a failure names its " +
                "step and later steps do not run. " +
                "Approval prompts and quick checks, such " +
                "as the element existing or text landing " +
                "in a field, still run at each step.",
            checked = draft.quickBatchActionEnabled,
        ) { enabled ->
            saveSettings(
                draft.copy(
                    quickBatchActionEnabled = enabled,
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentActionCheckerSettingsPage(
    draftState: MutableState<BrowserSettings>,
    saveSettings: (BrowserSettings) -> Unit,
) {
    var draft by draftState
    SectionTitle("Action checker")
    BrowserSettingsCard {
        BrowserToggleRow(
            title = "Check unclear actions with AI",
            description = "Unclear actions are judged " +
                "ordinary, ask, or block. The checker " +
                "never grants rights.",
            checked = draft.actionCheckerEnabled,
        ) { enabled ->
            saveSettings(
                draft.copy(
                    actionCheckerEnabled = enabled,
                ),
            )
        }
        BrowserSettingsFootnote(
            "Checker verdicts are written to " +
                "the agent log.",
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentLogSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
) {
    var logTick by remember { mutableStateOf(0) }
    var confirmClearLog by remember {
        mutableStateOf(false)
    }
    val entries = remember(logTick) {
        session.agentLogEntries()
    }
    val logBytes = remember(logTick) {
        session.agentLogBytes()
    }
    SectionTitle("Agent log")
    BrowserSettingsCard {
        BrowserSettingsFootnote(
            "Actions the agent took in the browser " +
                "and files it read. Kept for 30 days, " +
                "up to 5 MB; older entries are " +
                "removed automatically. Passwords, " +
                "codes and page content are not " +
                "recorded. Size now: " +
                "${logBytes / 1024} KB.",
        )
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            TextButton(onClick = {
                confirmClearLog = true
            }) { Text("Clear log") }
        }
    }
    BrowserSettingsCard {
        if (entries.isEmpty()) {
            BrowserSettingsFootnote("No entries yet.")
        } else {
            Column(
                Modifier.padding(
                    horizontal = 16.dp, vertical = 8.dp,
                ),
                verticalArrangement =
                    Arrangement.spacedBy(6.dp),
            ) {
                entries.forEach { entry ->
                    Text(
                        entry.displayLine(),
                        style = MaterialTheme
                            .typography.bodySmall,
                    )
                }
            }
        }
    }
    if (confirmClearLog) {
        AlertDialog(
            onDismissRequest = {
                confirmClearLog = false
            },
            title = { Text("Clear agent log") },
            text = {
                Text(
                    "Delete every agent log entry? " +
                        "This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    session.clearAgentLog()
                    logTick++
                    confirmClearLog = false
                }) { Text("Clear log") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmClearLog = false
                }) { Text("Cancel") }
            },
        )
    }
}
