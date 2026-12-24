package com.example.byokchat.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.webkit.PermissionRequest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.DownloadFolder
import com.example.byokchat.browser.DownloadFolderKind
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.GeolocationAsk
import com.example.byokchat.browser.SafeBrowsingText
import com.example.byokchat.browser.LoginResolution
import com.example.byokchat.browser.PermissionAsk
import com.example.byokchat.browser.FileChooserAsk
import com.example.byokchat.browser.SiteApproval
import com.example.byokchat.browser.UserScriptApprovalDecision
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.container
import kotlinx.coroutines.launch

/**
 * Every prompt an agent can be waiting on lives at the app root
 * (Duy, 21/12/2026): it shows on whatever screen is open, and an
 * outside tap, Back or swipe never answers it — the user must tap
 * one of its buttons, so an accidental touch is never read as a
 * refusal. Rendered exactly once here; BrowserScreen keeps no
 * copies, so a prompt never duplicates. Checkpoints are unchanged:
 * nothing auto-approves, script code stays behind technical
 * details, and no secret value is shown.
 */
internal val AgentPromptDialogProperties = DialogProperties(
    dismissOnBackPress = false,
    dismissOnClickOutside = false,
)

@Composable
fun BrowserApprovalHost(onOpenBrowser: () -> Unit = {}) {
    val context = LocalContext.current
    val session = context.container.browserSession
    val scope = rememberCoroutineScope()
    val pendingScript by session.pendingScriptApproval.collectAsState()
    val pendingSite by session.pendingSiteApproval.collectAsState()
    val pendingSensitive by session.pendingSensitiveApproval.collectAsState()
    val pendingDownload by session.pendingDownloadApproval.collectAsState()
    val pendingUserScript by session.pendingUserScriptApproval.collectAsState()
    val loginNeeded by session.loginNeeded.collectAsState()
    val loginManualTyping by session.loginManualTyping.collectAsState()
    val downloadFolderAsk by session.downloadFolderAsk.collectAsState()
    val permissionAsk by session.permissionAsk.collectAsState()
    val geolocationAsk by session.geolocationAsk.collectAsState()
    val fileChooserAsk by session.fileChooserAsk.collectAsState()
    val jsDialogAsk by session.jsDialogAsk.collectAsState()
    val externalLink by session.externalLink.collectAsState()
    val safeBrowsingAsk by session.safeBrowsingAsk.collectAsState()
    val downloadWarningAsk by session.downloadWarningAsk.collectAsState()

    // System pickers/permissions for the prompts below. Cancelling a
    // system picker is an explicit system choice; the folder ask
    // itself stays open afterwards so a button still decides it.
    var pendingPermissionRemember by remember { mutableStateOf<Boolean?>(null) }
    var pendingGeolocationRemember by remember { mutableStateOf<Boolean?>(null) }
    var pendingPermissionAsk by remember { mutableStateOf<PermissionAsk?>(null) }
    var pendingGeolocationAsk by remember { mutableStateOf<GeolocationAsk?>(null) }
    var pendingFileChooserAsk by remember { mutableStateOf<FileChooserAsk?>(null) }
    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val allGranted = grants.values.all { it }
        pendingPermissionRemember?.let { remember ->
            pendingPermissionRemember = null
            session.resolvePermissionAsk(remember, allGranted, pendingPermissionAsk)
            pendingPermissionAsk = null
            if (!allGranted) {
                Toast.makeText(
                    context,
                    "Permission not given, so the site can't use it.",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        pendingGeolocationRemember?.let { remember ->
            pendingGeolocationRemember = null
            session.resolveGeolocationAsk(remember, allGranted, pendingGeolocationAsk)
            pendingGeolocationAsk = null
            if (!allGranted) {
                Toast.makeText(
                    context, "Location permission not given.", Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        session.resolveFileChooser(
            if (uris.isEmpty()) null else uris.toTypedArray(),
            pendingFileChooserAsk,
        )
        pendingFileChooserAsk = null
    }
    LaunchedEffect(fileChooserAsk) {
        val ask = fileChooserAsk ?: return@LaunchedEffect
        pendingFileChooserAsk = ask
        val types = ask.acceptTypes.filter { it.isNotBlank() }
            .ifEmpty { listOf("*/*") }.toTypedArray()
        runCatching { fileChooserLauncher.launch(types) }
            .onFailure { session.resolveFileChooser(null, ask) }
    }
    val downloadFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val label = runCatching {
                androidx.documentfile.provider.DocumentFile
                    .fromTreeUri(context, uri)?.name
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Chosen folder"
            session.resolveDownloadFolderAsk(
                DownloadFolder(
                    DownloadFolderKind.CHOSEN_FOLDER, uri.toString(), label,
                ),
            )
        }
        // Cancelled picker: the ask stays open for a button choice.
    }

    pendingScript?.let { req ->
        var showDetails by remember(req) { mutableStateOf(false) }
        // Skip opens the optional reason box (audit item 2); Cancel
        // there returns to this approval. A risky verdict has no
        // Run path — its button only closes the system block, so it
        // never asks for a denial reason.
        var denying by remember(req) { mutableStateOf(false) }
        if (denying) {
            DenialReasonDialog(
                onSend = { reason -> session.resolveScriptApproval(false, reason) },
                onCancel = { denying = false },
            )
        } else AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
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
                if (BrowserUiText.isScriptRunAllowed(req.verdictClean)) {
                    TextButton(onClick = { denying = true }) {
                        Text("Skip this step")
                    }
                } else {
                    TextButton(onClick = { session.resolveScriptApproval(false) }) {
                        Text("Close")
                    }
                }
            },
        )
    }

    pendingSite?.let { req ->
        var includeSubdomains by remember(req) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Let the web agent use ${req.host}? Always allow lasts 90 days.")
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
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Let the web agent download from ${req.host}? Always allow lasts 90 days.")
                    if (req.warning != null) {
                        Text(
                            req.warning,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            "This warning shows every time for this kind " +
                                "of file, even on an always-allowed site.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
        // Don't allow opens the optional reason box (audit item 2);
        // Cancel there returns to this approval.
        var denying by remember(req) { mutableStateOf(false) }
        if (denying) {
            DenialReasonDialog(
                onSend = { reason ->
                    session.resolveSensitiveApproval(false, denialReason = reason)
                },
                onCancel = { denying = false },
            )
        } else AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("Allow this step?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(req.actionLabel)
                    if (req.detail.isNotBlank()) {
                        // The content behind the action: recipient,
                        // amount, text to fill/send, consequence.
                        Text(
                            req.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                    if (req.fillHost != null || req.sendHost != null) {
                        Text(
                            if (req.fillHost != null) {
                                "Always allow lasts 90 days and covers ordinary fields on ${req.fillHost} only. " +
                                    "Password, one-time-code and payment fields stay locked, " +
                                    "personal fields still ask, and submitting still asks " +
                                    "separately. You can undo it in Browser settings."
                            } else {
                                "Always allow lasts 90 days and covers sending and submitting on ${req.sendHost} only. " +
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
                                onClick = { denying = true },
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
                    TextButton(onClick = { denying = true }) {
                        Text("Don't allow")
                    }
                }
            },
        )
    }

    pendingUserScript?.let { req ->
        val draft = req.draft
        var allSites by remember(req) { mutableStateOf(draft.allSites) }
        var includeSubdomains by remember(req) {
            mutableStateOf(draft.includeSubdomains)
        }
        var sitesText by remember(req) { mutableStateOf(draft.sites.joinToString("\n")) }
        var showDetails by remember(req) { mutableStateOf(false) }
        val rawSites = sitesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val invalidSites = if (allSites) emptyList() else UserScripts.invalidSites(rawSites)
        val scopeValid = allSites ||
            (invalidSites.isEmpty() && UserScripts.normalizeSites(rawSites).isNotEmpty())
        // Don't save opens the optional reason box (audit item 2);
        // Cancel there returns to this approval, scope edits kept.
        var denying by remember(req) { mutableStateOf(false) }
        if (denying) {
            DenialReasonDialog(
                onSend = { reason -> session.resolveUserScriptApproval(null, reason) },
                onCancel = { denying = false },
            )
        } else AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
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
                        if (req.explanation.isNotBlank()) {
                            Text(
                                "Checker: " + req.explanation,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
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
                        includeSubdomains = includeSubdomains,
                        onIncludeSubdomainsChange = {
                            includeSubdomains = it
                        },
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
                                includeSubdomains = includeSubdomains,
                            ),
                        )
                    },
                    enabled = scopeValid,
                ) { Text("Save script") }
            },
            dismissButton = {
                TextButton(onClick = { denying = true }) {
                    Text("Don't save")
                }
            },
        )
    }

    // ---------- Login (masked account only, never a password) ----------
    // While the user types it themselves this dialog stays away and
    // Browser's banner carries Done/Skip, so the page + keyboard are
    // usable and the agent stays paused until Done.
    loginNeeded?.takeIf { !loginManualTyping }?.let { event ->
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("Sign in to ${event.host}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (event.maskedUsername != null) {
                        Text("Saved account: ${event.maskedUsername}")
                    }
                    if (event.isLookalike) {
                        Text(
                            "This address looks very similar to a site you already " +
                                "trust. Double-check it before signing in.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (event.warning != null) {
                        Text(
                            event.warning,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (event.hasVaultLogin && event.warning == null) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val result = session.fillLoginFromVault()
                                    if (!result.ok) {
                                        Toast.makeText(
                                            context,
                                            result.error
                                                ?: "Could not sign in with the saved account.",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Use saved login") }
                    }
                    OutlinedButton(
                        onClick = {
                            session.beginManualLogin()
                            onOpenBrowser()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("I'll type it myself") }
                    TextButton(
                        onClick = {
                            scope.launch { session.resolveLogin(LoginResolution.Skipped) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Skip login") }
                }
            },
            confirmButton = {},
        )
    }

    // ---------- First-download folder ask ----------
    downloadFolderAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = {
                Text(
                    if (ask.owner == DownloadOwner.AGENT) {
                        "Where should agent downloads be saved?"
                    } else "Where should your downloads be saved?",
                )
            },
            text = {
                Text(
                    "\"${ask.fileName}\" is ready to download. Choose a folder once; " +
                        if (ask.owner == DownloadOwner.AGENT) {
                            "every later agent download uses it. Your own downloads " +
                                "keep their separate folder. "
                        } else {
                            "every later download of yours uses it. The agent's " +
                                "downloads keep their separate folder. "
                        } +
                        "You can change it in Browser settings.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        session.resolveDownloadFolderAsk(
                            DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS),
                        )
                    },
                ) { Text("Downloads folder") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            runCatching { downloadFolderLauncher.launch(null) }
                                .onFailure {
                                    Toast.makeText(
                                        context,
                                        "Could not open the folder picker.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                        },
                    ) { Text("Choose folder…") }
                    TextButton(onClick = { session.resolveDownloadFolderAsk(null) }) {
                        Text("Cancel download")
                    }
                }
            },
        )
    }

    // ---------- Site permission ask (camera / microphone / DRM / MIDI) ----------
    permissionAsk?.let { ask ->
        val host = AddressInput.hostOf(ask.origin).ifBlank { ask.origin }
        val plainNames = ask.resources.map { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "microphone"
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
                    "protected media (DRM) for video playback"
                PermissionRequest.RESOURCE_MIDI_SYSEX -> "MIDI devices"
                else -> "device features"
            }
        }.distinct()
        fun allow(remember: Boolean) {
            val needed = ask.resources.mapNotNull { resource ->
                when (resource) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                        Manifest.permission.RECORD_AUDIO
                    else -> null
                }
            }.distinct().toTypedArray()
            if (needed.isEmpty()) {
                session.resolvePermissionAsk(remember = remember, allowed = true)
            } else {
                pendingPermissionRemember = remember
                pendingPermissionAsk = ask
                runCatching { runtimePermissionLauncher.launch(needed) }
                    .onFailure {
                        pendingPermissionRemember = null
                        session.resolvePermissionAsk(remember = remember, allowed = false)
                    }
            }
        }
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("Allow $host to use your ${plainNames.joinToString(" and ")}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (ask.incognito) {
                        Text(
                            "Incognito: this choice is not saved.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { allow(remember = false) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Allow once") }
                    if (!ask.incognito) {
                        Button(
                            onClick = { allow(remember = true) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Always allow") }
                    }
                    TextButton(
                        onClick = {
                            session.resolvePermissionAsk(remember = false, allowed = false)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Don't allow") }
                }
            },
            confirmButton = {},
        )
    }

    // ---------- Geolocation ask ----------
    geolocationAsk?.let { ask ->
        val host = AddressInput.hostOf(ask.origin).ifBlank { ask.origin }
        fun allow(remember: Boolean) {
            pendingGeolocationRemember = remember
            pendingGeolocationAsk = ask
            runCatching {
                runtimePermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
            }.onFailure {
                pendingGeolocationRemember = null
                session.resolveGeolocationAsk(remember = remember, allowed = false)
            }
        }
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("Allow $host to see your location?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (ask.incognito) {
                        Text(
                            "Incognito: this choice is not saved.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { allow(remember = false) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Allow once") }
                    if (!ask.incognito) {
                        Button(
                            onClick = { allow(remember = true) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Always allow") }
                    }
                    TextButton(
                        onClick = {
                            session.resolveGeolocationAsk(remember = false, allowed = false)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Don't allow") }
                }
            },
            confirmButton = {},
        )
    }

    // ---------- Page dialog (alert / confirm / prompt / leave page) ----------
    jsDialogAsk?.let { ask ->
        var promptValue by remember(ask) { mutableStateOf(ask.defaultValue ?: "") }
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = {
                Text(
                    when {
                        ask.kind == "beforeunload" -> "Leave this page?"
                        ask.host.isNotBlank() -> "Message from ${ask.host}"
                        else -> "Message from the page"
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (ask.host.isNotBlank()) {
                        Text(
                            "Site: ${ask.host}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        ask.message.ifBlank {
                            if (ask.kind == "beforeunload") {
                                "Changes you made may not be saved."
                            } else {
                                ""
                            }
                        },
                    )
                    if (ask.kind == "prompt") {
                        OutlinedTextField(
                            value = promptValue,
                            onValueChange = { promptValue = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        session.resolveJsDialog(
                            true,
                            if (ask.kind == "prompt") promptValue else null,
                        )
                    },
                ) {
                    Text(if (ask.kind == "beforeunload") "Leave" else "OK")
                }
            },
            dismissButton = {
                if (ask.kind != "alert") {
                    TextButton(onClick = { session.resolveJsDialog(false) }) {
                        Text(if (ask.kind == "beforeunload") "Stay" else "Cancel")
                    }
                }
            },
        )
    }

    // ---------- Safe Browsing warning ----------
    safeBrowsingAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("This page was reported as unsafe") },
            text = {
                Text(SafeBrowsingText.warningText(ask.url, ask.threatType))
            },
            confirmButton = {
                Button(onClick = { session.resolveSafeBrowsingAsk(false) }) {
                    Text("Go back")
                }
            },
            dismissButton = {
                TextButton(onClick = { session.resolveSafeBrowsingAsk(true) }) {
                    Text("Continue anyway")
                }
            },
        )
    }

    // ---------- Download risk warning (retry) ----------
    downloadWarningAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("Download ${ask.fileName}?") },
            text = { Text(ask.warning) },
            confirmButton = {
                Button(onClick = { session.resolveDownloadWarning(true) }) {
                    Text("Download anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { session.resolveDownloadWarning(false) }) {
                    Text("Cancel")
                }
            },
        )
    }

    // ---------- Link that opens in another app ----------
    externalLink?.let { link ->
        AlertDialog(
            onDismissRequest = { /* must choose a button */ },
            properties = AgentPromptDialogProperties,
            title = { Text("Open in another app?") },
            text = { Text(link, maxLines = 3) },
            confirmButton = {
                Button(onClick = {
                    session.clearExternalLink()
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                    }.onFailure {
                        Toast.makeText(
                            context, "No app found to open that link.", Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) { Text("Open") }
            },
            dismissButton = {
                TextButton(onClick = { session.clearExternalLink() }) { Text("Cancel") }
            },
        )
    }
}
