package com.example.byokchat.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * First history-edit warning in a session (14/12/2026). There is no
 * keep-old-reasoning option: edited history and stale reasoning cannot
 * both be the model's reality.
 */
@Composable
fun HistoryEditWarningDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit history?") },
        text = {
            Text(
                "The edited questions and answers will be sent to the model.\n\n" +
                    "Reasoning and finished tool rounds from all existing turns will be cut " +
                    "from what the model reads, so it does not see reasoning about the old " +
                    "history. Tool results that are not in the final answers will no longer " +
                    "be in the model's context.\n\n" +
                    "The working view and logs in the app remain. Reasoning created after " +
                    "this edit will be kept until the next history edit."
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

/** Notice shown when re-entering a session whose history.md was edited outside the app. */
@Composable
fun HistoryEditNoticeDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("History edited outside the app") },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("OK") }
        },
    )
}
