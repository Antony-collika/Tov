package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.SiteApproval
import com.example.byokchat.browser.UserScriptApprovalDecision
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.container

/**
 * Agent web approvals at the app root (Duy, 14/12/2026): script, new
 * site and sensitive-action decisions can be made from chat without
 * opening Browser. Rendered exactly once here — BrowserScreen no
 * longer renders its own copies, so the dialog never duplicates.
 * Checkpoints are unchanged: nothing auto-approves, script code stays
 * behind technical details, and no secret value is shown.
 */
@Composable
fun BrowserApprovalHost() {
    val session = LocalContext.current.container.browserSession
    val pendingScript by session.pendingScriptApproval.collectAsState()
    val pendingSite by session.pendingSiteApproval.collectAsState()
    val pendingSensitive by session.pendingSensitiveApproval.collectAsState()
    val pendingDownload by session.pendingDownloadApproval.collectAsState()
    val pendingUserScript by session.pendingUserScriptApproval.collectAsState()

    pendingScript?.let { req ->
        var showDetails by remember(req) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { /* the user must choose Run or Skip */ },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(BrowserUiText.scriptDialogText(req.explanation, req.reason))
                    if (!req.verdictClean) {
                        Text(
                            "Checked independently — this step looks risky, so it can't run.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            "Checked independently — nothing looks harmful.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        Modifier.clickable { showDetails = !showDetails },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "See technical details",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (showDetails) {
                        Text(
                            req.code,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth()
                                .height(160.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = {
                if (BrowserUiText.isScriptRunAllowed(req.verdictClean)) {
                    Button(onClick = { session.resolveScriptApproval(true) }) {
                        Text("Run it")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { session.resolveScriptApproval(false) }) {
                    Text("Skip this step")
                }
            },
        )
    }

    pendingSite?.let { req ->
        var includeSubdomains by remember(req) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = {
                session.resolveSiteApproval(SiteApproval.Denied, includeSubdomains)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Let the web agent use ${req.host}?")
                    if (req.isLookalike) {
                        Text(
                            "This address looks very similar to a site you already trust. Double-check it before allowing it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { includeSubdomains = !includeSubdomains },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = includeSubdomains,
                            onCheckedChange = { includeSubdomains = it },
                        )
                        Text(
                            "Also allow subdomains of this site",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Button(
                            onClick = {
                                session.resolveSiteApproval(
                                    SiteApproval.ApprovedOnce, includeSubdomains,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Approve once") }
                        Button(
                            onClick = {
                                session.resolveSiteApproval(
                                    SiteApproval.ApprovedAlways, includeSubdomains,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Always allow") }
                        TextButton(
                            onClick = {
                                session.resolveSiteApproval(
                                    SiteApproval.Denied, includeSubdomains,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Don't allow") }
                    }
                }
            },
            confirmButton = {},
        )
    }

    pendingDownload?.let { req ->
        var includeSubdomains by remember(req) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = {
                session.resolveDownloadApproval(SiteApproval.Denied, includeSubdomains)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Let the web agent download from ${req.host}?")
                    Text(
                        buildString {
                            append(req.fileName)
                            if (req.mimeType.isNotBlank()) append(" · ${req.mimeType}")
                            if (req.contentLength > 0) {
                                append(" · ${req.contentLength / 1024} KB")
                            }
                            append("\nTab: ${req.tabName}")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { includeSubdomains = !includeSubdomains },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = includeSubdomains,
                            onCheckedChange = { includeSubdomains = it },
                        )
                        Text(
                            "Also allow subdomains of this site",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Button(
                            onClick = {
                                session.resolveDownloadApproval(
                                    SiteApproval.ApprovedOnce, includeSubdomains,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Approve once") }
                        Button(
                            onClick = {
                                session.resolveDownloadApproval(
                                    SiteApproval.ApprovedAlways, includeSubdomains,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Always allow downloads") }
                        TextButton(
                            onClick = {
                                session.resolveDownloadApproval(
                                    SiteApproval.Denied, includeSubdomains,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Don't allow") }
                    }
                }
            },
            confirmButton = {},
        )
    }

    pendingSensitive?.let { req ->
        var includeSubdomains by remember(req) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { session.resolveSensitiveApproval(false) },
            title = { Text("Allow this step?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(req.actionLabel)
                    if (req.fillHost != null || req.sendHost != null) {
                        Text(
                            if (req.fillHost != null) {
                                "Always allow covers ordinary fields on ${req.fillHost} only. " +
                                    "Password, one-time-code and payment fields stay locked, " +
                                    "personal fields still ask, and submitting still asks " +
                                    "separately. You can undo it in Browser settings."
                            } else {
                                "Always allow covers sending and submitting on ${req.sendHost} only. " +
                                    "Payment, delete and other sensitive actions still ask " +
                                    "every time. You can undo it in Browser settings."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { includeSubdomains = !includeSubdomains },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = includeSubdomains,
                                onCheckedChange = { includeSubdomains = it },
                            )
                            Text(
                                "Also allow subdomains of this site",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Button(
                                onClick = { session.resolveSensitiveApproval(true) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Allow once") }
                            Button(
                                onClick = {
                                    session.resolveSensitiveApproval(
                                        approved = true,
                                        approvedAlways = true,
                                        includeSubdomains = includeSubdomains,
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Always allow on this site") }
                            TextButton(
                                onClick = { session.resolveSensitiveApproval(false) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Don't allow") }
                        }
                    }
                }
            },
            confirmButton = {
                if (req.fillHost == null && req.sendHost == null) {
                    Button(onClick = { session.resolveSensitiveApproval(true) }) {
                        Text("Allow")
                    }
                }
            },
            dismissButton = {
                if (req.fillHost == null && req.sendHost == null) {
                    TextButton(onClick = { session.resolveSensitiveApproval(false) }) {
                        Text("Don't allow")
                    }
                }
            },
        )
    }

    pendingUserScript?.let { req ->
        val draft = req.draft
        var allSites by remember(req) { mutableStateOf(draft.allSites) }
        var sitesText by remember(req) { mutableStateOf(draft.sites.joinToString("\n")) }
        var showDetails by remember(req) { mutableStateOf(false) }
        val rawSites = sitesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val invalidSites = if (allSites) emptyList() else UserScripts.invalidSites(rawSites)
        val scopeValid = allSites ||
            (invalidSites.isEmpty() && UserScripts.normalizeSites(rawSites).isNotEmpty())
        AlertDialog(
            onDismissRequest = { session.resolveUserScriptApproval(null) },
            title = { Text("Save this script?") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(draft.name, fontWeight = FontWeight.SemiBold)
                        Text(draft.description, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (draft.params.isEmpty()) {
                                "No parameters."
                            } else {
                                "Parameters: " + draft.params.joinToString(", ") { param ->
                                    "${param.name} (${param.type}" +
                                        (if (param.required) ", required" else "") + ")" +
                                        (if (param.description.isNotBlank()) {
                                            " — ${param.description}"
                                        } else {
                                            ""
                                        })
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "After you save it, the agent can run it without asking " +
                                "again, only within the sites below. You can change " +
                                "or delete it later in Browser settings, under " +
                                "Saved scripts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    UserScriptScopeEditor(
                        allSites = allSites,
                        onAllSitesChange = { allSites = it },
                        sitesText = sitesText,
                        onSitesTextChange = { sitesText = it },
                    )
                    if (!scopeValid) {
                        Text(
                            if (invalidSites.isNotEmpty()) {
                                "These are not site hosts: " +
                                    invalidSites.joinToString(", ") +
                                    ". Write hosts like youtube.com."
                            } else {
                                "Add at least one site, or allow all sites."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(
                        Modifier.clickable { showDetails = !showDetails },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "See technical details",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (showDetails) {
                        Text(
                            draft.code,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth()
                                .height(160.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        session.resolveUserScriptApproval(
                            UserScriptApprovalDecision(
                                sites = if (allSites) emptyList()
                                else UserScripts.normalizeSites(rawSites),
                                allSites = allSites,
                            ),
                        )
                    },
                    enabled = scopeValid,
                ) { Text("Save script") }
            },
            dismissButton = {
                TextButton(onClick = { session.resolveUserScriptApproval(null) }) {
                    Text("Don't save")
                }
            },
        )
    }
}
