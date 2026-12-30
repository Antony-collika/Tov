package com.example.byokchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.FieldFillingRule
import com.example.byokchat.browser.FieldFillingRules
import com.example.byokchat.browser.FieldRuleAction
import com.example.byokchat.browser.PermissionLevel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FieldFillingRulesCard(
    rules: List<FieldFillingRule>,
    onAdd: (String, FieldRuleAction) -> Unit,
    onDelete: (String) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var action by remember {
        mutableStateOf(FieldRuleAction.ASK_EVERY_TIME)
    }
    PermissionSettingsCard {
        PermissionText(
            "Add a rule",
            PermissionTokens.heading,
        )
        PermissionTextField(
            value = label,
            onValueChange = { label = it },
            label = "Field label",
            singleLine = true,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(
                PermissionTokens.chipGap,
            ),
            verticalArrangement = Arrangement.spacedBy(
                PermissionTokens.chipGap,
            ),
        ) {
            FieldFillingRules.SUGGESTIONS.forEach { suggestion ->
                PermissionChip(
                    label = suggestion,
                    background = PermissionTokens.greyBlock,
                    textColor = PermissionTokens.ink,
                    onClick = { label = suggestion },
                )
            }
        }
        FieldRuleAction.entries.forEach { choice ->
            PermissionChoiceRow(
                title = choice.label,
                selected = action == choice,
                onClick = { action = choice },
            )
        }
        PermissionPillButton(
            label = "Add rule",
            onClick = {
                onAdd(label.trim(), action)
                label = ""
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = label.isNotBlank(),
        )
        PermissionDivider()
        FixedPermissionRow(
            label = "Password · OTP · card",
            pill = "Blocked",
            level = PermissionLevel.BLOCK,
        )
        if (rules.isEmpty()) {
            PermissionText(
                "No rules yet.",
                PermissionTokens.bodySmall,
                color = PermissionTokens.muted,
            )
        }
        rules.forEach { rule ->
            PermissionDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = PermissionTokens.rowMinHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PermissionText(
                    rule.label,
                    PermissionTokens.body,
                    Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold,
                )
                PermissionChip(
                    label = rule.action.label,
                    background = when (rule.action) {
                        FieldRuleAction.ASK_EVERY_TIME ->
                            permissionLevelChipColor(
                                PermissionLevel.ONCE,
                            )
                        FieldRuleAction.ALLOW_ON_APPROVED_SITES ->
                            permissionLevelChipColor(
                                PermissionLevel.THIS_SITE,
                            )
                        FieldRuleAction.NEVER_FILL ->
                            permissionLevelChipColor(
                                PermissionLevel.BLOCK,
                            )
                    },
                    textColor = when (rule.action) {
                        FieldRuleAction.ASK_EVERY_TIME ->
                            permissionLevelTextColor(
                                PermissionLevel.ONCE,
                            )
                        FieldRuleAction.ALLOW_ON_APPROVED_SITES ->
                            permissionLevelTextColor(
                                PermissionLevel.THIS_SITE,
                            )
                        FieldRuleAction.NEVER_FILL ->
                            permissionLevelTextColor(
                                PermissionLevel.BLOCK,
                            )
                    },
                )
                TextButton(onClick = { onDelete(rule.id) }) {
                    PermissionText(
                        "Delete",
                        PermissionTokens.bodySmall,
                        color = PermissionTokens.red,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
