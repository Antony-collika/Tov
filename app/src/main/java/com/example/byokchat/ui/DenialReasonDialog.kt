package com.example.byokchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Denial reason box (audit item 2, 23/12/2026), following the
 * Hand-back pattern: tapping Deny / Don't allow / Skip opens this
 * box instead of denying at once. The reason is optional — Send
 * with an empty box confirms the denial with no reason, Send with
 * text passes it to the agent as `Reason: "..."`. Cancel returns
 * to the original approval, which is still waiting; an outside tap
 * or Back never answers either dialog.
 */
@Composable
fun DenialReasonDialog(
    onSend: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var reason by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { /* must choose Send or Cancel */ },
        properties = AgentPromptDialogProperties,
        title = { Text("Deny this?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    placeholder = { Text("Reason (optional)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSend(reason.trim()) }) { Text("Send") }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel") }
        },
    )
}
