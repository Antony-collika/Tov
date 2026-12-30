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
import com.example.byokchat.browser.DownloadFolderPick
import com.example.byokchat.browser.DownloadFolders
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.resolveDownloadFolderAsk
import com.example.byokchat.browser.resolveDownloadWarning
import com.example.byokchat.browser.GeolocationAsk
import com.example.byokchat.browser.SafeBrowsingText
import com.example.byokchat.browser.PermissionAsk
import com.example.byokchat.browser.FileChooserAsk
import com.example.byokchat.browser.UserScriptApprovalDecision
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.container
import kotlinx.coroutines.launch
import com.example.byokchat.browser.clearExternalLink
import com.example.byokchat.browser.resolveFileChooser
import com.example.byokchat.browser.resolveGeolocationAsk
import com.example.byokchat.browser.resolveJsDialog
import com.example.byokchat.browser.resolvePermissionAsk
import com.example.byokchat.browser.resolveSafeBrowsingAsk
import com.example.byokchat.browser.resolveScriptApproval
import com.example.byokchat.browser.resolveSensitiveApproval
import com.example.byokchat.browser.resolveSiteApproval
import com.example.byokchat.browser.resolveOnboarding
import com.example.byokchat.browser.resolveLoginOffer
import com.example.byokchat.browser.AgentWebOnboardingChoice
import com.example.byokchat.browser.browserSettings
import com.example.byokchat.browser.resolveUserScriptApproval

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
    val pendingOnboarding by session.pendingOnboarding.collectAsState()
    val pendingLoginOffer by session.pendingLoginOffer.collectAsState()
    val minimizedState = rememberMinimizedApprovalState()
    val pendingUserScript by session.pendingUserScriptApproval.collectAsState()
    val passwordBoxes by session.passwordBoxes.collectAsState()
    val loginManualTyping by session.loginManualTyping.collectAsState()
    val downloadFolderAsk by session.downloadFolderAsk.collectAsState()
    val permissionAsk by session.permissionAsk.collectAsState()
    val geolocationAsk by session.geolocationAsk.collectAsState()
    val fileChooserAsk by session.fileChooserAsk.collectAsState()
    val jsDialogAsk by session.jsDialogAsk.collectAsState()
    val externalLink by session.externalLink.collectAsState()
    val safeBrowsingAsk by session.safeBrowsingAsk.collectAsState()
    val downloadWarningAsk by session.downloadWarningAsk.collectAsState()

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
            when (val pick = DownloadFolders.acceptTreeUri(context, uri)) {
                is DownloadFolderPick.Rejected -> Toast.makeText(
                    context, pick.message, Toast.LENGTH_LONG,
                ).show()
                is DownloadFolderPick.Accepted ->
                    session.resolveDownloadFolderAsk(pick.folder)
            }
        }
    }

    pendingOnboarding?.let { req ->
        val onboardingState = remember(req) {
            AgentWebOnboardingState(req.initialDurationDays)
        }
        MinimizableApproval(
            id = "onboarding-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            AgentWebOnboardingDialog(
                state = onboardingState,
                onDone = { days ->
                    session.resolveOnboarding(
                        AgentWebOnboardingChoice(days),
                    )
                },
                onSkip = { session.resolveOnboarding(null) },
                onMinimize = minimize,
            )
        }
    }

    pendingSite?.let { req ->
        val choiceState = rememberSiteModeChoiceState(
            key = req,
            initialMode = com.example.byokchat.browser.SiteMode.BALANCED,
            initialCustomLevels = null,
            initialIncludeSubdomains = true,
            initialDurationDays = req.initialDurationDays,
        )
        MinimizableApproval(
            id = "site-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            SiteModeChoiceDialog(
                host = req.host,
                state = choiceState,
                confirmLabel = null,
                denyLabel = "Deny access",
                onConfirm = { session.resolveSiteApproval(it) },
                onDeny = { session.resolveSiteApproval(null) },
                onMinimize = minimize,
                subheading = if (req.expired) {
                    "Your previous permission expired. " +
                        "Manage permissions on this site"
                } else {
                    "Manage permissions on this site"
                },
            )
        }
    }

    pendingLoginOffer?.let { req ->
        val current = req.currentProfile
        val choiceState = rememberSiteModeChoiceState(
            key = req,
            initialMode = current?.mode
                ?: com.example.byokchat.browser.SiteMode.BALANCED,
            initialCustomLevels = current?.customLevels,
            initialIncludeSubdomains =
                current?.includeSubdomains ?: true,
            initialDurationDays = current?.durationDays
                ?: session.browserSettings()
                    .sitePermissionDurationDays,
        )
        MinimizableApproval(
            id = "login-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            SiteModeChoiceDialog(
                host = req.host,
                state = choiceState,
                confirmLabel = "Save",
                denyLabel = "Keep current",
                heading = "Permissions for ${req.host}",
                onConfirm = { session.resolveLoginOffer(it) },
                onDeny = { session.resolveLoginOffer(null) },
                onMinimize = minimize,
                contextText = "You just signed in to ${req.host}. " +
                    "The agent now works with your signed-in " +
                    "account there. Change what it may do on " +
                    "this site, or keep the current permissions.",
            )
        }
    }

    pendingScript?.let { req ->
        var showDetails by remember(req) { mutableStateOf(false) }
        var denying by remember(req) { mutableStateOf(false) }
        MinimizableApproval(
            id = "script-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            if (denying) {
                DenialReasonDialog(
                    onSend = { reason ->
                        session.resolveScriptApproval(false, reason)
                    },
                    onCancel = { denying = false },
                )
            } else AlertDialog(
                onDismissRequest = { },
                properties = AgentPromptDialogProperties,
                title = {
                    ApprovalDialogTitle("Allow this script?", minimize)
                },
                text = {
                    Column(
                        Modifier
                            .heightIn(max = 520.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement =
                            Arrangement.spacedBy(12.dp),
                    ) {
                        if (req.detail.isNotBlank()) {
                            Text(
                                req.detail,
                                style =
                                    MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            Text(
                                BrowserUiText.scriptDialogText(
                                    req.explanation, req.reason,
                                ),
                            )
                        }
                        if (!req.verdictClean) {
                            Text(
                                "Warning: this script looks risky. " +
                                    (req.reason
                                        ?: "It could not be verified " +
                                        "as safe.") +
                                    " Run it only if you trust " +
                                    "what it will do.",
                                style =
                                    MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Text(
                                "Checked independently — nothing " +
                                    "looks harmful.",
                                style =
                                    MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                            )
                        }
                        Row(
                            Modifier.clickable {
                                showDetails = !showDetails
                            },
                            verticalAlignment =
                                Alignment.CenterVertically,
                        ) {
                            Text(
                                "See technical details",
                                style =
                                    MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (showDetails) {
                            Text(
                                req.code,
                                fontFamily = FontFamily.Monospace,
                                style =
                                    MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                                    .verticalScroll(
                                        rememberScrollState(),
                                    ),
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            session.resolveScriptApproval(true)
                        },
                    ) {
                        Text(
                            if (req.verdictClean) {
                                "Run it"
                            } else {
                                "Run it anyway"
                            },
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { denying = true }) {
                        Text("Skip this step")
                    }
                },
            )
        }
    }

    pendingSensitive?.let { req ->
        var alwaysAsk by remember(req) { mutableStateOf(false) }
        var denying by remember(req) { mutableStateOf(false) }
        MinimizableApproval(
            id = "sensitive-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            if (denying) {
                DenialReasonDialog(
                    onSend = { reason ->
                        session.resolveSensitiveApproval(
                            false,
                            denialReason = reason,
                            alwaysAsk = alwaysAsk,
                        )
                    },
                    onCancel = { denying = false },
                )
            } else AlertDialog(
                onDismissRequest = { },
                properties = AgentPromptDialogProperties,
                title = {
                    ApprovalDialogTitle("Allow this step?", minimize)
                },
                text = {
                    Column(
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            req.actionLabel,
                            fontWeight = FontWeight.Bold,
                        )
                        if (req.detail.isNotBlank()) {
                            Text(
                                req.detail,
                                style =
                                    MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 300.dp)
                                    .verticalScroll(
                                        rememberScrollState(),
                                    ),
                            )
                        }
                        if (req.alwaysAskLabel != null) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        alwaysAsk = !alwaysAsk
                                    },
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = alwaysAsk,
                                    onCheckedChange = {
                                        alwaysAsk = it
                                    },
                                )
                                Text(
                                    "Always ask for fields like this",
                                    style = MaterialTheme.typography
                                        .bodyMedium,
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            session.resolveSensitiveApproval(
                                true, alwaysAsk = alwaysAsk,
                            )
                        },
                    ) { Text(req.allowLabel) }
                },
                dismissButton = {
                    TextButton(onClick = { denying = true }) {
                        Text("Don't allow")
                    }
                },
            )
        }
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
        var denying by remember(req) { mutableStateOf(false) }
        MinimizableApproval(
            id = "user-script-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
        if (denying) {
            DenialReasonDialog(
                onSend = { reason -> session.resolveUserScriptApproval(null, reason) },
                onCancel = { denying = false },
            )
        } else AlertDialog(
            onDismissRequest = { },
            properties = AgentPromptDialogProperties,
            title = {
                ApprovalDialogTitle("Save this script?", minimize)
            },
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
                        if (!req.verdictClean) {
                            Text(
                                "Warning: this script looks risky. " +
                                    (req.reason
                                        ?: "It could not be verified " +
                                        "as safe.") +
                                    " Save it only if you trust " +
                                    "what it will do.",
                                style =
                                    MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            "After you save it, running it follows " +
                                "each site's Scripts permission. " +
                                "A new or changed script always " +
                                "asks again. You can change or " +
                                "delete it later in Browser " +
                                "settings, under Saved scripts.",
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
    }

    passwordBoxes.values.firstOrNull { it.agentWaiting }
        ?.takeIf { !loginManualTyping }?.let { box ->
            PasswordBoxDialog(
                box = box,
                session = session,
                onOpenBrowser = onOpenBrowser,
            )
        }

    downloadFolderAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { },
            properties = AgentPromptDialogProperties,
            title = {
                Text(
                    if (ask.owner == DownloadOwner.AGENT) {
                        "Where should agent downloads be saved?"
                    } else "Where should your downloads be saved?",
                )
            },
            text = {
                Text("\"${ask.fileName}\" is ready to download.")
            },
            confirmButton = {
                Button(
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
                ) { Text("Choose folder") }
            },
            dismissButton = {
                TextButton(onClick = { session.resolveDownloadFolderAsk(null) }) {
                    Text("Cancel download")
                }
            },
        )
    }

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
            onDismissRequest = { },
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
            onDismissRequest = { },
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

    jsDialogAsk?.let { ask ->
        var promptValue by remember(ask) { mutableStateOf(ask.defaultValue ?: "") }
        AlertDialog(
            onDismissRequest = { },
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

    safeBrowsingAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { },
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

    downloadWarningAsk?.let { ask ->
        AlertDialog(
            onDismissRequest = { },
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

    externalLink?.let { link ->
        AlertDialog(
            onDismissRequest = { },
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
