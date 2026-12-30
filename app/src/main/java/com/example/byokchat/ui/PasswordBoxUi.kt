package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.BrowserSession
import com.example.byokchat.browser.LoginResolution
import com.example.byokchat.browser.PasswordBox
import com.example.byokchat.browser.PasswordBoxKind
import com.example.byokchat.browser.beginManualLogin
import com.example.byokchat.browser.dismissPasswordBox
import com.example.byokchat.browser.fillPasswordBox
import com.example.byokchat.browser.neverSavePasswordBox
import com.example.byokchat.browser.resolveLogin
import com.example.byokchat.browser.savePasswordBox
import kotlinx.coroutines.launch

@Composable
fun PasswordBoxDialog(
    box: PasswordBox,
    session: BrowserSession,
    onOpenBrowser: () -> Unit,
    onMinimize: (() -> Unit)? = null,
) {
    PermissionDialogShell {
        PermissionDialogHeader(
            title = passwordBoxTitle(box),
            subtitle = box.host,
            onMinimize = onMinimize,
        )
        PasswordBoxContent(
            box = box,
            session = session,
            onOpenBrowser = onOpenBrowser,
        )
    }
}

@Composable
fun PasswordBoxCard(
    box: PasswordBox,
    session: BrowserSession,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = PermissionTokens.surface,
        shape = RoundedCornerShape(PermissionTokens.cardRadius),
        border = BorderStroke(1.dp, PermissionTokens.border),
        shadowElevation = 8.dp,
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(PermissionTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(
                PermissionTokens.sectionGap,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PermissionText(
                    passwordBoxTitle(box),
                    PermissionTokens.heading,
                    Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        session.dismissPasswordBox(box.tabId)
                    },
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Dismiss",
                        tint = PermissionTokens.muted,
                    )
                }
            }
            PasswordBoxContent(
                box = box,
                session = session,
                onOpenBrowser = {},
            )
        }
    }
}

private fun passwordBoxTitle(box: PasswordBox): String =
    when (box.kind) {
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

    Column(
        verticalArrangement = Arrangement.spacedBy(
            PermissionTokens.sectionGap,
        ),
    ) {
        when (box.kind) {
            PasswordBoxKind.FILL -> {
                PermissionContextRows(
                    buildList {
                        add(
                            PermissionContextRowData(
                                "Site",
                                box.host,
                            ),
                        )
                        if (box.incognito) {
                            add(
                                PermissionContextRowData(
                                    "On",
                                    "Incognito tab",
                                ),
                            )
                        }
                    },
                )
                box.usernames.forEach { username ->
                    PermissionPillButton(
                        label = "Fill for " +
                            username.ifBlank { "saved account" },
                        onClick = { fill(username) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                PermissionPillButton(
                    label = "Not now",
                    onClick = {
                        session.dismissPasswordBox(box.tabId)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    filled = false,
                    danger = false,
                )
            }
            PasswordBoxKind.LOGIN -> {
                if (box.usernames.isNotEmpty()) {
                    PermissionContextRows(
                        listOf(
                            PermissionContextRowData(
                                "Site",
                                box.host,
                            ),
                            PermissionContextRowData(
                                "Action",
                                if (box.usernames.size == 1) {
                                    "Saved account: " +
                                        box.usernames.single()
                                } else {
                                    "Saved accounts for ${box.host}"
                                },
                            ),
                        ),
                    )
                }
                if (box.lookalike) {
                    PermissionWarningBlock(
                        "This address looks very similar to a " +
                            "site you already trust. Double-check " +
                            "it before signing in.",
                    )
                }
                if (box.warning != null) {
                    PermissionWarningBlock(box.warning)
                }
                if (box.fillAvailable) {
                    box.usernames.forEach { username ->
                        PermissionPillButton(
                            label = "Fill for " +
                                username.ifBlank {
                                    "saved account"
                                },
                            onClick = { fill(username) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (box.agentWaiting) {
                    PermissionDecisionButtons(
                        denyLabel = "Skip login",
                        allowLabel = "I'll type it myself",
                        onDeny = {
                            scope.launch {
                                session.resolveLogin(
                                    LoginResolution.Skipped,
                                )
                            }
                        },
                        onAllow = {
                            session.beginManualLogin()
                            onOpenBrowser()
                        },
                    )
                } else {
                    PermissionPillButton(
                        label = "Dismiss",
                        onClick = {
                            session.dismissPasswordBox(box.tabId)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        filled = false,
                        danger = false,
                    )
                }
            }
            PasswordBoxKind.SAVE -> {
                PermissionContextRows(
                    buildList {
                        add(
                            PermissionContextRowData(
                                "Site",
                                box.host,
                            ),
                        )
                        add(
                            PermissionContextRowData(
                                "Action",
                                when {
                                    box.saveUsername != null ->
                                        box.saveUsername
                                    box.update ->
                                        "Choose the account to " +
                                            "update for ${box.host}"
                                    else -> box.host
                                },
                            ),
                        )
                        if (box.incognito) {
                            add(
                                PermissionContextRowData(
                                    "Why asking",
                                    "Incognito: saving keeps " +
                                        "this password after " +
                                        "the tab closes.",
                                ),
                            )
                        }
                    },
                )
                if (box.saveUsername == null &&
                    box.usernames.size > 1
                ) {
                    box.usernames.forEach { username ->
                        PermissionChoiceRow(
                            title = username.ifBlank {
                                "No username"
                            },
                            selected = chosenUsername == username,
                            onClick = { chosenUsername = username },
                        )
                    }
                }
                PermissionDecisionButtons(
                    denyLabel = "Not now",
                    allowLabel = if (box.update) "Update" else "Save",
                    onDeny = {
                        session.dismissPasswordBox(box.tabId)
                    },
                    onAllow = {
                        session.savePasswordBox(
                            box.tabId,
                            if (box.saveUsername == null) {
                                chosenUsername
                            } else {
                                null
                            },
                        )
                    },
                    denyDanger = false,
                )
                PermissionPillButton(
                    label = "Never",
                    onClick = {
                        session.neverSavePasswordBox(box.tabId)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    filled = false,
                )
            }
        }
        error?.let { message ->
            PermissionText(
                message,
                PermissionTokens.bodySmall,
                color = PermissionTokens.red,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
