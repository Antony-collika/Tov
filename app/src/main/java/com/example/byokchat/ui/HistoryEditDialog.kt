package com.example.byokchat.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * Short explanation shown only when the history-editing switch is
 * turned on. Confirming enables editing for this conversation;
 * cancelling leaves the switch off.
 */
@Composable
fun HistoryEditWarningDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit history?") },
        text = {
            Text(
                "Edited history will be sent to the model. Earlier reasoning " +
                    "and finished tool rounds will be cut from what it reads."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Continue") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
