package com.example.byokchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.tools.Risk
import com.example.byokchat.tools.ToolMode

@Composable
fun ConfirmationHost() {
    val container = LocalContext.current.container
    val broker = container.confirmations
    val pending by broker.pending.collectAsState()
    val req = pending.firstOrNull() ?: return
    var denying by remember(req.id) { mutableStateOf(false) }
    val minimizedState = rememberMinimizedApprovalState()
    val danger = req.risk == Risk.DELETE
    MinimizableApproval(
        id = "tool-confirmation-${req.id}",
        state = minimizedState,
    ) { minimize ->
        if (denying) {
            DenialReasonDialog(
                contextTitle = if (danger) {
                    "${req.agentName} wants to DELETE data"
                } else {
                    "${req.agentName} asks to use ${req.toolName}"
                },
                onSend = { reason ->
                    broker.resolve(req, false, reason)
                },
                onCancel = { denying = false },
                onMinimize = minimize,
            )
        } else {
            PermissionDialogShell(
                footer = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (danger) {
                            PermissionDecisionButtons(
                                denyLabel = "Deny",
                                allowLabel = "Delete",
                                onDeny = { denying = true },
                                onAllow = {
                                    broker.resolve(req, true)
                                },
                                allowDanger = true,
                            )
                        } else {
                            PermissionDecisionButtons(
                                denyLabel = "Deny",
                                allowLabel = "Allow once",
                                onDeny = { denying = true },
                                onAllow = {
                                    broker.resolve(req, true)
                                },
                            )
                            PermissionPillButton(
                                label = req.allowAllLabel,
                                onClick = {
                                    broker.allowAllInScope(req)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                filled = false,
                                danger = false,
                            )
                            PermissionPillButton(
                                label = if (
                                    container.registry.tool(req.uid)
                                        ?.isGrouped == true
                                ) {
                                    "Always allow this tool group " +
                                        "for all agents"
                                } else {
                                    "Always allow this tool " +
                                        "for all agents"
                                },
                                onClick = {
                                    container.registry.tool(req.uid)
                                        ?.let {
                                            container.registry.setMode(
                                                it,
                                                ToolMode.AUTO,
                                            )
                                        }
                                    broker.resolve(req, true)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                filled = false,
                                danger = false,
                            )
                        }
                    }
                },
            ) {
                PermissionDialogHeader(
                    title = if (danger) {
                        "${req.agentName} wants to DELETE data"
                    } else {
                        "${req.agentName} asks to use ${req.toolName}"
                    },
                    onMinimize = minimize,
                )
                PermissionContextRows(
                    buildList {
                        add(
                            PermissionContextRowData(
                                "Agent task",
                                req.agentName,
                            ),
                        )
                        add(
                            PermissionContextRowData(
                                "Action",
                                req.toolName,
                            ),
                        )
                        if (req.detail.isNotBlank()) {
                            add(
                                PermissionContextRowData(
                                    "On",
                                    req.detail,
                                ),
                            )
                        }
                        if (pending.size > 1) {
                            add(
                                PermissionContextRowData(
                                    "Why asking",
                                    "${pending.size - 1} more " +
                                        "request(s) waiting.",
                                ),
                            )
                        }
                    },
                )
                if (!danger) {
                    PermissionGreyNotes(
                        listOf(
                            "Allow Ask-first covers only tools " +
                                "set to Ask first in this turn " +
                                "or run. It does not cover " +
                                "deleting, browser approvals, " +
                                "or Android permissions. Always " +
                                "allow applies to every agent " +
                                "and can be undone in Settings " +
                                "→ Tools. Deleting is always asked.",
                        ),
                    )
                }
            }
        }
    }
}
