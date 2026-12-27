package com.example.byokchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.BrowserSession
import com.example.byokchat.browser.LoginResolution
import com.example.byokchat.browser.PasswordBox
import com.example.byokchat.browser.PasswordBoxKind
import kotlinx.coroutines.launch
import com.example.byokchat.browser.beginManualLogin
import com.example.byokchat.browser.dismissPasswordBox
import com.example.byokchat.browser.neverSavePasswordBox
import com.example.byokchat.browser.savePasswordBox
import com.example.byokchat.browser.fillPasswordBox
import com.example.byokchat.browser.resolveLogin

@Composable
fun PasswordBoxDialog(
    box: PasswordBox,
    session: BrowserSession,
    onOpenBrowser: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        properties = AgentPromptDialogProperties,
        title = { Text(passwordBoxTitle(box)) },
        text = {
            PasswordBoxContent(
                box = box,
                session = session,
                onOpenBrowser = onOpenBrowser,
                showTitle = false,
            )
        },
        confirmButton = {},
    )
}

@Composable
fun PasswordBoxCard(
    box: PasswordBox,
    session: BrowserSession,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        shadowElevation = 8.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    passwordBoxTitle(box),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { session.dismissPasswordBox(box.tabId) }) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss")
                }
            }
            PasswordBoxContent(
                box = box,
                session = session,
                onOpenBrowser = {},
                showTitle = false,
            )
        }
    }
}

private fun passwordBoxTitle(box: PasswordBox): String = when (box.kind) {
    PasswordBoxKind.FILL -> "Fill saved password?"
    PasswordBoxKind.LOGIN -> "Sign in to ${box.host}"
    PasswordBoxKind.SAVE ->
        if (box.update) "Update password?" else "Save password?"
}

@Composable
private fun PasswordBoxContent(
    box: PasswordBox,
    session: BrowserSession,
    onOpenBrowser: () -> Unit,
    showTitle: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember(box.tabId, box.kind, box.host) {
        mutableStateOf<String?>(null)
    }
    var chosenUsername by remember(box.tabId, box.kind, box.host) {
        mutableStateOf(box.saveUsername ?: box.usernames.firstOrNull())
    }

    fun fill(username: String) {
        authenticateDevice(
            context,
            "to fill the saved password for ${box.host}",
        ) { authError ->
            if (authError != null) {
                error = authError
            } else {
                scope.launch {
                    error = session.fillPasswordBox(box.tabId, username)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showTitle) {
            Text(
                passwordBoxTitle(box),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        when (box.kind) {
            PasswordBoxKind.FILL -> {
                Text(
                    "Saved for ${box.host}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (box.incognito) {
                    Text(
                        "Incognito tab",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                box.usernames.forEach { username ->
                    Button(
                        onClick = { fill(username) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Fill for ${username.ifBlank { "saved account" }}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(
                    onClick = { session.dismissPasswordBox(box.tabId) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Not now") }
            }
            PasswordBoxKind.LOGIN -> {
                if (box.usernames.isNotEmpty()) {
                    Text(
                        if (box.usernames.size == 1) {
                            "Saved account: ${box.usernames.single()}"
                        } else {
                            "Saved accounts for ${box.host}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (box.lookalike) {
                    Text(
                        "This address looks very similar to a site you " +
                            "already trust. Double-check it before signing in.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (box.warning != null) {
                    Text(
                        box.warning,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (box.fillAvailable) {
                    box.usernames.forEach { username ->
                        Button(
                            onClick = { fill(username) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "Fill for " +
                                    username.ifBlank { "saved account" },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (box.agentWaiting) {
                    OutlinedButton(
                        onClick = {
                            session.beginManualLogin()
                            onOpenBrowser()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("I'll type it myself") }
                    TextButton(
                        onClick = {
                            scope.launch {
                                session.resolveLogin(LoginResolution.Skipped)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Skip login") }
                } else {
                    TextButton(
                        onClick = { session.dismissPasswordBox(box.tabId) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Dismiss") }
                }
            }
            PasswordBoxKind.SAVE -> {
                Text(
                    when {
                        box.saveUsername != null ->
                            "${box.saveUsername} · ${box.host}"
                        box.update ->
                            "Choose the account to update for ${box.host}"
                        else -> box.host
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (box.incognito) {
                    Text(
                        "Incognito: saving keeps this password after " +
                            "the tab closes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (box.saveUsername == null && box.usernames.size > 1) {
                    box.usernames.forEach { username ->
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = chosenUsername == username,
                                onClick = { chosenUsername = username },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                username.ifBlank { "No username" },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Button(
                    onClick = {
                        session.savePasswordBox(
                            box.tabId,
                            if (box.saveUsername == null) {
                                chosenUsername
                            } else {
                                null
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (box.update) "Update" else "Save") }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { session.neverSavePasswordBox(box.tabId) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Never") }
                    TextButton(
                        onClick = { session.dismissPasswordBox(box.tabId) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Not now") }
                }
            }
        }
        error?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
