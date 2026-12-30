package com.example.byokchat.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

@Composable
fun DenialReasonDialog(
    onSend: (String) -> Unit,
    onCancel: () -> Unit,
    contextTitle: String? = null,
    onMinimize: (() -> Unit)? = null,
) {
    var reason by remember { mutableStateOf("") }
    PermissionDialogShell(
        footer = {
            PermissionDecisionButtons(
                denyLabel = "Cancel",
                allowLabel = "Send",
                onDeny = onCancel,
                onAllow = { onSend(reason.trim()) },
                denyDanger = false,
            )
        },
    ) {
        PermissionDialogHeader(
            title = "Deny this?",
            subtitle = contextTitle,
            onMinimize = onMinimize,
        )
        PermissionTextField(
            value = reason,
            onValueChange = { reason = it },
            label = "Reason (optional)",
            minLines = 2,
        )
    }
}
