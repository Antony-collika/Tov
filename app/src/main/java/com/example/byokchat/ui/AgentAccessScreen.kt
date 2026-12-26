package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.FieldFillingRule
import com.example.byokchat.browser.FieldFillingRules
import com.example.byokchat.browser.FieldRuleAction
import com.example.byokchat.browser.SensitiveActions
import com.example.byokchat.ui.theme.TovShapes

@Composable
private fun AgentAccessCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = TovShapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column { content() } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FieldFillingRulesCard(
    rules: List<FieldFillingRule>,
    onAdd: (String, FieldRuleAction) -> Unit,
    onDelete: (String) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var action by remember { mutableStateOf(FieldRuleAction.ASK_EVERY_TIME) }
    AgentAccessCard {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Field label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FieldFillingRules.SUGGESTIONS.forEach { suggestion ->
                    OutlinedButton(onClick = { label = suggestion }) {
                        Text(suggestion)
                    }
                }
            }
            FieldRuleAction.entries.forEach { choice ->
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { action = choice },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        choice.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (action == choice) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (action == choice) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Button(
                onClick = {
                    onAdd(label.trim(), action)
                    label = ""
                },
                enabled = label.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Add rule") }
        }
        if (rules.isEmpty()) {
            Text(
                "No rules yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        rules.forEach { rule ->
            SettingsRowDivider()
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        rule.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        rule.action.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onDelete(rule.id) }) {
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
fun SensitiveActionsCard() {
    AgentAccessCard {
        SettingsRow("Always ask", "On") {}
        SensitiveActions.LABELS.forEach { label ->
            SettingsRowDivider()
            SettingsRow(label, "Ask every time") {}
        }
    }
}
