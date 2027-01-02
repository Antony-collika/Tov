package com.example.byokchat.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.AutoScreenshotAfterMotionPolicy
import com.example.byokchat.data.BROWSER_PREVIEW_INTERVALS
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
        PermissionDialogShell(
            dismissible = true,
            onDismiss = { confirmClearLog = false },
            footer = {
                PermissionDecisionButtons(
                    denyLabel = "Cancel",
                    allowLabel = "Clear log",
                    onDeny = { confirmClearLog = false },
                    onAllow = {
                        session.clearAgentLog()
                        logTick++
                        confirmClearLog = false
                    },
                    allowDanger = true,
                    denyDanger = false,
                )
            },
        ) {
            PermissionDialogHeader(title = "Clear agent log")
            PermissionText(
                "Delete every agent log entry? " +
                    "This cannot be undone.",
                PermissionTokens.bodySmall,
            )
        }
    }
}


@Composable
internal fun ColumnScope.BrowserPreviewSettingsPage(
    intervalSeconds: Int,
    onSelect: (Int) -> Unit,
) {
    SectionTitle("Update preview every")
    BrowserSettingsCard {
        BROWSER_PREVIEW_INTERVALS.forEachIndexed { index, seconds ->
            if (index > 0) SettingsRowDivider()
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { onSelect(seconds) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = intervalSeconds == seconds,
                    onClick = { onSelect(seconds) },
                )
                Text(
                    if (seconds == 1) "1 second" else "$seconds seconds",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (intervalSeconds == seconds) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Normal
                    },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        BrowserSettingsFootnote(
            "Shorter intervals can make the agent's browsing less smooth.",
        )
    }
}
