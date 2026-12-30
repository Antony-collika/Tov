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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.AgentWebOnboardingChoice
import com.example.byokchat.browser.ApprovalPresentation
import com.example.byokchat.browser.DownloadFolderPick
import com.example.byokchat.browser.DownloadFolders
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.FileChooserAsk
import com.example.byokchat.browser.GeolocationAsk
import com.example.byokchat.browser.PermissionAsk
import com.example.byokchat.browser.PermissionLevel
import com.example.byokchat.browser.SafeBrowsingText
import com.example.byokchat.browser.SiteMode
import com.example.byokchat.browser.UserScriptApprovalDecision
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.browser.browserSettings
import com.example.byokchat.browser.clearExternalLink
import com.example.byokchat.browser.resolveDownloadFolderAsk
import com.example.byokchat.browser.resolveDownloadWarning
import com.example.byokchat.browser.resolveFileChooser
import com.example.byokchat.browser.resolveGeolocationAsk
import com.example.byokchat.browser.resolveJsDialog
import com.example.byokchat.browser.resolveLoginOffer
import com.example.byokchat.browser.resolveOnboarding
import com.example.byokchat.browser.resolvePermissionAsk
import com.example.byokchat.browser.resolveSafeBrowsingAsk
import com.example.byokchat.browser.resolveScriptApproval
import com.example.byokchat.browser.resolveSensitiveApproval
import com.example.byokchat.browser.resolveSiteApproval
import com.example.byokchat.browser.resolveUserScriptApproval
import com.example.byokchat.container

internal val AgentPromptDialogProperties = DialogProperties(
    dismissOnBackPress = false,
    dismissOnClickOutside = false,
)

internal fun approvalTitle(
    presentation: ApprovalPresentation,
): String = when (presentation) {
    ApprovalPresentation.THIS_TURN -> "Allow this-turn access again?"
    ApprovalPresentation.PAYMENT -> "Allow this payment?"
    ApprovalPresentation.DELETION -> "Allow this deletion?"
    ApprovalPresentation.TRANSFER -> "Allow this transfer?"
    ApprovalPresentation.UPLOAD -> "Allow this upload?"
    ApprovalPresentation.DOWNLOAD -> "Allow this download?"
    ApprovalPresentation.FILL -> "Allow filling this field?"
    ApprovalPresentation.ONCE -> "Allow this step?"
    ApprovalPresentation.STEP -> "Allow this step?"
}

internal fun approvalAllowLabel(
    presentation: ApprovalPresentation,
    fallback: String,
): String = when (presentation) {
    ApprovalPresentation.THIS_TURN -> "Allow for this turn"
    ApprovalPresentation.PAYMENT -> "Allow payment"
    ApprovalPresentation.DELETION -> "Allow deletion"
    ApprovalPresentation.TRANSFER -> "Allow transfer"
    ApprovalPresentation.UPLOAD -> "Allow upload"
    ApprovalPresentation.DOWNLOAD -> fallback
    ApprovalPresentation.FILL -> "Allow filling"
    ApprovalPresentation.ONCE -> fallback
    ApprovalPresentation.STEP -> fallback
}

@Composable
private fun TechnicalDetails(
    code: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.clickable { onToggle() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionText(
            "See technical details",
            PermissionTokens.bodySmall,
            color = PermissionTokens.teal,
            fontWeight = FontWeight.SemiBold,
        )
    }
    if (expanded) {
        Text(
            code,
            fontFamily = FontFamily.Monospace,
            style = PermissionTokens.caption,
            color = PermissionTokens.ink,
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .verticalScroll(rememberScrollState()),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserApprovalHost(onOpenBrowser: () -> Unit = {}) {
    val context = LocalContext.current
    val session = context.container.browserSession
    val pendingScript by session.pendingScriptApproval.collectAsState()
    val pendingSite by session.pendingSiteApproval.collectAsState()
    val pendingSensitive by
        session.pendingSensitiveApproval.collectAsState()
    val pendingOnboarding by session.pendingOnboarding.collectAsState()
    val pendingLoginOffer by session.pendingLoginOffer.collectAsState()
    val minimizedState = rememberMinimizedApprovalState()
    val pendingUserScript by
        session.pendingUserScriptApproval.collectAsState()
    val passwordBoxes by session.passwordBoxes.collectAsState()
    val loginManualTyping by session.loginManualTyping.collectAsState()
    val downloadFolderAsk by session.downloadFolderAsk.collectAsState()
    val permissionAsk by session.permissionAsk.collectAsState()
    val geolocationAsk by session.geolocationAsk.collectAsState()
    val fileChooserAsk by session.fileChooserAsk.collectAsState()
    val jsDialogAsk by session.jsDialogAsk.collectAsState()
    val externalLink by session.externalLink.collectAsState()
    val safeBrowsingAsk by session.safeBrowsingAsk.collectAsState()
    val downloadWarningAsk by
        session.downloadWarningAsk.collectAsState()

    var pendingPermissionRemember by
        remember { mutableStateOf<Boolean?>(null) }
    var pendingGeolocationRemember by
        remember { mutableStateOf<Boolean?>(null) }
    var pendingPermissionAsk by
        remember { mutableStateOf<PermissionAsk?>(null) }
    var pendingGeolocationAsk by
        remember { mutableStateOf<GeolocationAsk?>(null) }
    var pendingFileChooserAsk by
        remember { mutableStateOf<FileChooserAsk?>(null) }
    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val allGranted = grants.values.all { it }
        pendingPermissionRemember?.let { remember ->
            pendingPermissionRemember = null
            session.resolvePermissionAsk(
                remember,
                allGranted,
                pendingPermissionAsk,
            )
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
            session.resolveGeolocationAsk(
                remember,
                allGranted,
                pendingGeolocationAsk,
            )
            pendingGeolocationAsk = null
            if (!allGranted) {
                Toast.makeText(
                    context,
                    "Location permission not given.",
                    Toast.LENGTH_SHORT,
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
            when (
                val pick = DownloadFolders.acceptTreeUri(context, uri)
            ) {
                is DownloadFolderPick.Rejected -> Toast.makeText(
                    context,
                    pick.message,
                    Toast.LENGTH_LONG,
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
            initialMode = SiteMode.BALANCED,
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
                redirectSourceHost = req.redirectSourceHost,
            )
        }
    }

    pendingLoginOffer?.let { req ->
        val current = req.currentProfile
        val choiceState = rememberSiteModeChoiceState(
            key = req,
            initialMode = current?.mode ?: SiteMode.BALANCED,
            initialCustomLevels = current?.customLevels,
            initialIncludeSubdomains =
                current?.includeSubdomains ?: true,
            initialDurationDays = current?.durationDays
                ?: session.browserSettings()
                    .sitePermissionDurationDays,
        )
        var changing by remember(req) { mutableStateOf(false) }
        MinimizableApproval(
            id = "login-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            if (!changing) {
                PermissionDialogShell(
                    footer = {
                        PermissionDecisionButtons(
                            denyLabel = "Keep current",
                            allowLabel = "Change permissions",
                            onDeny = {
                                session.resolveLoginOffer(null)
                            },
                            onAllow = { changing = true },
                            denyDanger = false,
                        )
                    },
                ) {
                    PermissionDialogHeader(
                        title =
                            "Change agent permissions for this site?",
                        onMinimize = minimize,
                    )
                    PermissionContextRows(
                        listOf(
                            PermissionContextRowData(
                                "Site",
                                req.host,
                            ),
                            PermissionContextRowData(
                                "Signed in",
                                "You just signed in to ${req.host}. " +
                                    "The agent now works with " +
                                    "your signed-in account there.",
                            ),
                            PermissionContextRowData(
                                "Current",
                                current?.let {
                                    "${it.mode.label} · " +
                                        if (it.includeSubdomains) {
                                            "subdomains allowed"
                                        } else {
                                            "this host only"
                                        }
                                } ?: "No site permission yet",
                            ),
                        ),
                    )
                }
            } else {
                SiteModeChoiceDialog(
                    host = req.host,
                    state = choiceState,
                    confirmLabel = "Save",
                    denyLabel = "Keep current",
                    heading = "Permissions for ${req.host}",
                    onConfirm = { session.resolveLoginOffer(it) },
                    onDeny = { session.resolveLoginOffer(null) },
                    onMinimize = minimize,
                    contextText = "You just signed in to " +
                        "${req.host}. The agent now works with " +
                        "your signed-in account there.",
                )
            }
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
                    contextTitle = "Allow this script?",
                    onSend = { reason ->
                        session.resolveScriptApproval(false, reason)
                    },
                    onCancel = { denying = false },
                    onMinimize = minimize,
                )
            } else {
                PermissionDialogShell(
                    footer = {
                        PermissionDecisionButtons(
                            denyLabel = "Skip this step",
                            allowLabel = if (req.verdictClean) {
                                "Run it"
                            } else {
                                "Run it anyway"
                            },
                            onDeny = { denying = true },
                            onAllow = {
                                session.resolveScriptApproval(true)
                            },
                        )
                    },
                ) {
                    PermissionDialogHeader(
                        title = "Allow this script?",
                        onMinimize = minimize,
                    )
                    if (req.detail.isNotBlank()) {
                        PermissionContextRows(
                            parseApprovalDetail(req.detail),
                        )
                    } else {
                        PermissionText(
                            BrowserUiText.scriptDialogText(
                                req.explanation,
                                req.reason,
                            ),
                            PermissionTokens.bodySmall,
                        )
                    }
                    if (!req.verdictClean) {
                        PermissionWarningBlock(
                            "Warning: this script looks risky. " +
                                (req.reason
                                    ?: "It could not be verified " +
                                    "as safe.") +
                                " Run it only if you trust " +
                                "what it will do.",
                        )
                    } else {
                        PermissionText(
                            "Checked independently — nothing " +
                                "looks harmful.",
                            PermissionTokens.bodySmall,
                            color = PermissionTokens.muted,
                        )
                    }
                    TechnicalDetails(req.code, showDetails) {
                        showDetails = !showDetails
                    }
                }
            }
        }
    }

    pendingSensitive?.let { req ->
        var alwaysAsk by remember(req) { mutableStateOf(false) }
        var denying by remember(req) { mutableStateOf(false) }
        val thisTurn =
            req.presentation == ApprovalPresentation.THIS_TURN
        MinimizableApproval(
            id = "sensitive-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            if (denying) {
                DenialReasonDialog(
                    contextTitle = approvalTitle(req.presentation),
                    onSend = { reason ->
                        session.resolveSensitiveApproval(
                            false,
                            denialReason = reason,
                            alwaysAsk = alwaysAsk,
                        )
                    },
                    onCancel = { denying = false },
                    onMinimize = minimize,
                )
            } else {
                PermissionDialogShell(
                    footer = {
                        PermissionDecisionButtons(
                            denyLabel = if (thisTurn) {
                                "Block this turn"
                            } else {
                                "Don't allow"
                            },
                            allowLabel = approvalAllowLabel(
                                req.presentation,
                                req.allowLabel,
                            ),
                            onDeny = { denying = true },
                            onAllow = {
                                session.resolveSensitiveApproval(
                                    true,
                                    alwaysAsk = alwaysAsk,
                                )
                            },
                        )
                    },
                ) {
                    PermissionDialogHeader(
                        title = approvalTitle(req.presentation),
                        subtitle = req.host,
                        onMinimize = minimize,
                    )
                    if (thisTurn &&
                        req.thisTurnActions.isNotEmpty()
                    ) {
                        FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(
                                    PermissionTokens.chipGap,
                                ),
                            verticalArrangement =
                                Arrangement.spacedBy(
                                    PermissionTokens.chipGap,
                                ),
                        ) {
                            req.thisTurnActions.forEach { action ->
                                ActionLevelChip(
                                    action,
                                    PermissionLevel.THIS_TURN,
                                )
                            }
                        }
                        PermissionColorLegend()
                    }
                    PermissionText(
                        req.actionLabel,
                        PermissionTokens.heading,
                    )
                    if (req.detail.isNotBlank()) {
                        PermissionContextRows(
                            parseApprovalDetail(req.detail),
                        )
                    }
                    if (req.alwaysAskLabel != null) {
                        PermissionCheckboxRow(
                            title = "Always ask for fields like this",
                            description = req.alwaysAskLabel,
                            checked = alwaysAsk,
                            onChange = { alwaysAsk = it },
                        )
                    }
                }
            }
        }
    }

    pendingUserScript?.let { req ->
        val draft = req.draft
        var allSites by remember(req) { mutableStateOf(draft.allSites) }
        var includeSubdomains by remember(req) {
            mutableStateOf(draft.includeSubdomains)
        }
        var sitesText by remember(req) {
            mutableStateOf(draft.sites.joinToString("\n"))
        }
        var showDetails by remember(req) { mutableStateOf(false) }
        val rawSites = sitesText.lines().map { it.trim() }
            .filter { it.isNotEmpty() }
        val invalidSites = if (allSites) {
            emptyList()
        } else {
            UserScripts.invalidSites(rawSites)
        }
        val scopeValid = allSites ||
            (invalidSites.isEmpty() &&
                UserScripts.normalizeSites(rawSites).isNotEmpty())
        var denying by remember(req) { mutableStateOf(false) }
        MinimizableApproval(
            id = "user-script-${System.identityHashCode(req)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            if (denying) {
                DenialReasonDialog(
                    contextTitle = "Save this script?",
                    onSend = { reason ->
                        session.resolveUserScriptApproval(null, reason)
                    },
                    onCancel = { denying = false },
                    onMinimize = minimize,
                )
            } else {
                PermissionDialogShell(
                    footer = {
                        PermissionDecisionButtons(
                            denyLabel = "Don't save",
                            allowLabel = "Save script",
                            onDeny = { denying = true },
                            onAllow = {
                                session.resolveUserScriptApproval(
                                    UserScriptApprovalDecision(
                                        sites = if (allSites) {
                                            emptyList()
                                        } else {
                                            UserScripts
                                                .normalizeSites(rawSites)
                                        },
                                        allSites = allSites,
                                        includeSubdomains =
                                            includeSubdomains,
                                    ),
                                )
                            },
                            allowEnabled = scopeValid,
                        )
                    },
                ) {
                    PermissionDialogHeader(
                        title = "Save this script?",
                        onMinimize = minimize,
                    )
                    PermissionContextRows(
                        buildList {
                            add(
                                PermissionContextRowData(
                                    "Action",
                                    draft.name,
                                ),
                            )
                            if (draft.description.isNotBlank()) {
                                add(
                                    PermissionContextRowData(
                                        "On",
                                        draft.description,
                                    ),
                                )
                            }
                            add(
                                PermissionContextRowData(
                                    "If you allow",
                                    if (draft.params.isEmpty()) {
                                        "The script is saved with " +
                                            "no parameters."
                                    } else {
                                        "Parameters: " +
                                            draft.params.joinToString(
                                                ", ",
                                            ) { param ->
                                                "${param.name} " +
                                                    "(${param.type}" +
                                                    if (param.required) {
                                                        ", required"
                                                    } else {
                                                        ""
                                                    } + ")" +
                                                    if (
                                                        param.description
                                                            .isNotBlank()
                                                    ) {
                                                        " — " +
                                                            param.description
                                                    } else {
                                                        ""
                                                    }
                                            }
                                    },
                                ),
                            )
                            add(
                                PermissionContextRowData(
                                    "Why asking",
                                    "After you save it, running " +
                                        "it follows each site's " +
                                        "Scripts permission. A new " +
                                        "or changed script always " +
                                        "asks again.",
                                ),
                            )
                        },
                    )
                    if (req.explanation.isNotBlank()) {
                        PermissionText(
                            "Checker: " + req.explanation,
                            PermissionTokens.bodySmall,
                        )
                    }
                    if (!req.verdictClean) {
                        PermissionWarningBlock(
                            "Warning: this script looks risky. " +
                                (req.reason
                                    ?: "It could not be verified " +
                                    "as safe.") +
                                " Save it only if you trust " +
                                "what it will do.",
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
                        PermissionText(
                            if (invalidSites.isNotEmpty()) {
                                "These are not site hosts: " +
                                    invalidSites.joinToString(", ") +
                                    ". Write hosts like youtube.com."
                            } else {
                                "Add at least one site, or " +
                                    "allow all sites."
                            },
                            PermissionTokens.bodySmall,
                            color = PermissionTokens.red,
                        )
                    }
                    TechnicalDetails(draft.code, showDetails) {
                        showDetails = !showDetails
                    }
                }
            }
        }
    }

    passwordBoxes.values.firstOrNull { it.agentWaiting }
        ?.takeIf { !loginManualTyping }?.let { box ->
            MinimizableApproval(
                id = "password-${box.tabId}-${box.kind}",
                state = minimizedState,
                onMinimize = onOpenBrowser,
            ) { minimize ->
                PasswordBoxDialog(
                    box = box,
                    session = session,
                    onOpenBrowser = onOpenBrowser,
                    onMinimize = minimize,
                )
            }
        }

    downloadFolderAsk?.let { ask ->
        MinimizableApproval(
            id = "download-folder-${ask.fileName}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    PermissionDecisionButtons(
                        denyLabel = "Cancel download",
                        allowLabel = "Choose folder",
                        onDeny = {
                            session.resolveDownloadFolderAsk(null)
                        },
                        onAllow = {
                            runCatching {
                                downloadFolderLauncher.launch(null)
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    "Could not open the folder picker.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                },
            ) {
                PermissionDialogHeader(
                    title = if (ask.owner == DownloadOwner.AGENT) {
                        "Where should agent downloads be saved?"
                    } else {
                        "Where should your downloads be saved?"
                    },
                    onMinimize = minimize,
                )
                PermissionContextRows(
                    listOf(
                        PermissionContextRowData(
                            "File",
                            ask.fileName,
                        ),
                    ),
                )
            }
        }
    }

    permissionAsk?.let { ask ->
        val host = AddressInput.hostOf(ask.origin)
            .ifBlank { ask.origin }
        val plainNames = ask.resources.map { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "camera"
                PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                    "microphone"
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
                    "protected media (DRM) for video playback"
                PermissionRequest.RESOURCE_MIDI_SYSEX ->
                    "MIDI devices"
                else -> "device features"
            }
        }.distinct()
        fun allow(remember: Boolean) {
            val needed = ask.resources.mapNotNull { resource ->
                when (resource) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                        Manifest.permission.CAMERA
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                        Manifest.permission.RECORD_AUDIO
                    else -> null
                }
            }.distinct().toTypedArray()
            if (needed.isEmpty()) {
                session.resolvePermissionAsk(
                    remember = remember,
                    allowed = true,
                )
            } else {
                pendingPermissionRemember = remember
                pendingPermissionAsk = ask
                runCatching {
                    runtimePermissionLauncher.launch(needed)
                }.onFailure {
                    pendingPermissionRemember = null
                    session.resolvePermissionAsk(
                        remember = remember,
                        allowed = false,
                    )
                }
            }
        }
        MinimizableApproval(
            id = "device-permission-${ask.origin}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PermissionDecisionButtons(
                            denyLabel = "Don't allow",
                            allowLabel = "Allow once",
                            onDeny = {
                                session.resolvePermissionAsk(
                                    remember = false,
                                    allowed = false,
                                )
                            },
                            onAllow = { allow(remember = false) },
                        )
                        if (!ask.incognito) {
                            PermissionPillButton(
                                label = "Always allow",
                                onClick = { allow(remember = true) },
                                modifier = Modifier.fillMaxWidth(),
                                filled = false,
                                danger = false,
                            )
                        }
                    }
                },
            ) {
                PermissionDialogHeader(
                    title = "Allow $host to use your " +
                        plainNames.joinToString(" and ") + "?",
                    onMinimize = minimize,
                )
                PermissionContextRows(
                    buildList {
                        add(PermissionContextRowData("Site", host))
                        add(
                            PermissionContextRowData(
                                "Action",
                                "Use your " +
                                    plainNames.joinToString(" and "),
                            ),
                        )
                        if (ask.incognito) {
                            add(
                                PermissionContextRowData(
                                    "Why asking",
                                    "Incognito: this choice " +
                                        "is not saved.",
                                ),
                            )
                        }
                    },
                )
            }
        }
    }

    geolocationAsk?.let { ask ->
        val host = AddressInput.hostOf(ask.origin)
            .ifBlank { ask.origin }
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
                session.resolveGeolocationAsk(
                    remember = remember,
                    allowed = false,
                )
            }
        }
        MinimizableApproval(
            id = "geolocation-${ask.origin}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PermissionDecisionButtons(
                            denyLabel = "Don't allow",
                            allowLabel = "Allow once",
                            onDeny = {
                                session.resolveGeolocationAsk(
                                    remember = false,
                                    allowed = false,
                                )
                            },
                            onAllow = { allow(remember = false) },
                        )
                        if (!ask.incognito) {
                            PermissionPillButton(
                                label = "Always allow",
                                onClick = { allow(remember = true) },
                                modifier = Modifier.fillMaxWidth(),
                                filled = false,
                                danger = false,
                            )
                        }
                    }
                },
            ) {
                PermissionDialogHeader(
                    title = "Allow $host to see your location?",
                    onMinimize = minimize,
                )
                PermissionContextRows(
                    buildList {
                        add(PermissionContextRowData("Site", host))
                        add(
                            PermissionContextRowData(
                                "Action",
                                "See your location",
                            ),
                        )
                        if (ask.incognito) {
                            add(
                                PermissionContextRowData(
                                    "Why asking",
                                    "Incognito: this choice " +
                                        "is not saved.",
                                ),
                            )
                        }
                    },
                )
            }
        }
    }

    jsDialogAsk?.let { ask ->
        var promptValue by remember(ask) {
            mutableStateOf(ask.defaultValue ?: "")
        }
        MinimizableApproval(
            id = "js-dialog-${System.identityHashCode(ask)}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    if (ask.kind == "alert") {
                        PermissionPillButton(
                            label = "OK",
                            onClick = {
                                session.resolveJsDialog(true)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        PermissionDecisionButtons(
                            denyLabel = if (
                                ask.kind == "beforeunload"
                            ) {
                                "Stay"
                            } else {
                                "Cancel"
                            },
                            allowLabel = if (
                                ask.kind == "beforeunload"
                            ) {
                                "Leave"
                            } else {
                                "OK"
                            },
                            onDeny = {
                                session.resolveJsDialog(false)
                            },
                            onAllow = {
                                session.resolveJsDialog(
                                    true,
                                    if (ask.kind == "prompt") {
                                        promptValue
                                    } else {
                                        null
                                    },
                                )
                            },
                            denyDanger = false,
                        )
                    }
                },
            ) {
                PermissionDialogHeader(
                    title = when {
                        ask.kind == "beforeunload" ->
                            "Leave this page?"
                        ask.host.isNotBlank() ->
                            "Message from ${ask.host}"
                        else -> "Message from the page"
                    },
                    onMinimize = minimize,
                )
                if (ask.host.isNotBlank()) {
                    PermissionContextRows(
                        listOf(
                            PermissionContextRowData(
                                "Site",
                                ask.host,
                            ),
                        ),
                    )
                }
                PermissionText(
                    ask.message.ifBlank {
                        if (ask.kind == "beforeunload") {
                            "Changes you made may not be saved."
                        } else {
                            ""
                        }
                    },
                    PermissionTokens.body,
                )
                if (ask.kind == "prompt") {
                    PermissionTextField(
                        value = promptValue,
                        onValueChange = { promptValue = it },
                        label = "Answer",
                        singleLine = true,
                    )
                }
            }
        }
    }

    safeBrowsingAsk?.let { ask ->
        MinimizableApproval(
            id = "safe-browsing-${ask.url}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    PermissionDecisionButtons(
                        denyLabel = "Continue anyway",
                        allowLabel = "Go back",
                        onDeny = {
                            session.resolveSafeBrowsingAsk(true)
                        },
                        onAllow = {
                            session.resolveSafeBrowsingAsk(false)
                        },
                    )
                },
            ) {
                PermissionDialogHeader(
                    title = "This page was reported as unsafe",
                    onMinimize = minimize,
                )
                PermissionWarningBlock(
                    SafeBrowsingText.warningText(
                        ask.url,
                        ask.threatType,
                    ),
                )
            }
        }
    }

    downloadWarningAsk?.let { ask ->
        MinimizableApproval(
            id = "download-warning-${ask.fileName}",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    PermissionDecisionButtons(
                        denyLabel = "Cancel",
                        allowLabel = "Download anyway",
                        onDeny = {
                            session.resolveDownloadWarning(false)
                        },
                        onAllow = {
                            session.resolveDownloadWarning(true)
                        },
                    )
                },
            ) {
                PermissionDialogHeader(
                    title = "Download ${ask.fileName}?",
                    onMinimize = minimize,
                )
                PermissionWarningBlock(ask.warning)
            }
        }
    }

    externalLink?.let { link ->
        MinimizableApproval(
            id = "external-link-$link",
            state = minimizedState,
            onMinimize = onOpenBrowser,
        ) { minimize ->
            PermissionDialogShell(
                footer = {
                    PermissionDecisionButtons(
                        denyLabel = "Cancel",
                        allowLabel = "Open",
                        onDeny = { session.clearExternalLink() },
                        onAllow = {
                            session.clearExternalLink()
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(link),
                                    ),
                                )
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    "No app found to open that link.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        denyDanger = false,
                    )
                },
            ) {
                PermissionDialogHeader(
                    title = "Open in another app?",
                    onMinimize = minimize,
                )
                PermissionContextRows(
                    listOf(
                        PermissionContextRowData("On", link),
                    ),
                )
            }
        }
    }
}
