package com.example.byokchat.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.downloadGrants
import com.example.byokchat.browser.revokeDownloadGrant
import com.example.byokchat.browser.ScriptScopeLevel
import java.util.UUID
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.deleteFieldFillingRule
import com.example.byokchat.browser.exportApprovedHosts
import com.example.byokchat.browser.importApprovedHosts
import com.example.byokchat.browser.revokeFillGrant
import com.example.byokchat.browser.revokeHostApproval
import com.example.byokchat.browser.revokeSendGrant
import com.example.byokchat.browser.revokeUploadGrant
import com.example.byokchat.browser.saveFieldFillingRule

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentPermissionsSettingsPage(
    settingsPageState: MutableState<BrowserSettingsPage>,
    draftState: MutableState<BrowserSettings>,
    savedScriptCount: Int,
    grantHosts: Set<String>,
    approved: List<String>,
    fillGrantHosts: Set<String>,
    sendGrantHosts: Set<String>,
    uploadGrantHosts: Set<String>,
    fieldFillingRules: List<com.example.byokchat.browser.FieldFillingRule>,
) {
    var settingsPage by settingsPageState
    var draft by draftState
    BrowserSettingsCard {
        BrowserSettingsHierarchy.agentPermissionPages
            .forEachIndexed { index, page ->
                if (index > 0) SettingsRowDivider()
                SettingsRow(
                    page.title,
                    when (page) {
                        BrowserSettingsPage.AGENT_USE_SITES ->
                            "${approved.size}"
                        BrowserSettingsPage.AGENT_FILL_SITES ->
                            "${fillGrantHosts.size}"
                        BrowserSettingsPage.AGENT_SEND_SITES ->
                            "${sendGrantHosts.size}"
                        BrowserSettingsPage.AGENT_DOWNLOAD_SITES ->
                            "${grantHosts.size}"
                        BrowserSettingsPage.AGENT_UPLOAD_SITES ->
                            "${uploadGrantHosts.size}"
                        BrowserSettingsPage.AGENT_FIELD_RULES ->
                            "${fieldFillingRules.size}"
                        BrowserSettingsPage.AGENT_SENSITIVE_ACTIONS ->
                            "Always ask"
                        BrowserSettingsPage.SAVED_SCRIPTS ->
                            when (savedScriptCount) {
                                0 -> "None yet"
                                1 -> "1 saved"
                                else -> "$savedScriptCount saved"
                            }
                        BrowserSettingsPage.AGENT_ACTION_CHECKER ->
                            if (draft.actionCheckerEnabled) {
                                "On"
                            } else {
                                "Off"
                            }
                        else -> ""
                    },
                ) { settingsPage = page }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentUseSitesSettingsPage(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    libraryTickState: MutableState<Int>,
    approved: List<String>,
    subdomainHosts: Set<String>,
    whitelistTextState: MutableState<String>,
    whitelistResultState: MutableState<String?>,
    agentUseExpiry: Map<String, String>,
) {
    var libraryTick by libraryTickState
    var whitelistText by whitelistTextState
    var whitelistResult by whitelistResultState
    AgentSiteListCard(
        footnote = "The agent may use these sites without asking. " +
            "Always allow lasts 90 days, then you are " +
            "asked again. Remove a site to be asked again.",
        emptyText = "No sites approved yet.",
        hosts = approved,
        subdomainHosts = subdomainHosts,
        onRemove = { host ->
            session.revokeHostApproval(host)
            libraryTick++
        },
        expiryByHost = agentUseExpiry,
    )
    BrowserSettingsCard {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Paste a list of sites, one per line. Start a line with *. to include subdomains.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = whitelistText,
                onValueChange = { whitelistText = it },
                placeholder = { Text("example.com\n*.wikipedia.org") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val result = session.importApprovedHosts(whitelistText)
                        whitelistResult = buildString {
                            append("Added ${result.imported.size} site(s).")
                            if (result.invalid.isNotEmpty()) {
                                append("\nCould not read these lines:\n")
                                append(result.invalid.joinToString("\n"))
                            }
                        }
                        if (result.invalid.isEmpty()) whitelistText = ""
                        libraryTick++
                    },
                    enabled = whitelistText.isNotBlank(),
                ) { Text("Import list") }
                OutlinedButton(onClick = {
                    whitelistText = session.exportApprovedHosts()
                    whitelistResult = null
                }) { Text("Show current list") }
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(session.exportApprovedHosts()))
                    browserToast(context, "Site list copied")
                }) { Text("Copy list") }
            }
            whitelistResult?.let { result ->
                Text(result, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentFillSitesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    fillExpiry: Map<String, String>,
    fillGrants: Pair<Set<String>, Set<String>>,
    fillGrantHosts: Set<String>,
) {
    var libraryTick by libraryTickState
    AgentSiteListCard(
        footnote = "Fields on these sites fill without asking, " +
            "unless a field filling rule says ask or never. " +
            "Password, one-time-code, payment and identity " +
            "fields stay locked; submitting asks separately.",
        emptyText = "No fill sites approved yet. The agent asks before " +
            "filling.",
        hosts = fillGrantHosts,
        subdomainHosts = fillGrants.second,
        onRemove = { host ->
            session.revokeFillGrant(host)
            libraryTick++
        },
        expiryByHost = fillExpiry,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentSendSitesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    sendExpiry: Map<String, String>,
    sendGrants: Pair<Set<String>, Set<String>>,
    sendGrantHosts: Set<String>,
) {
    var libraryTick by libraryTickState
    AgentSiteListCard(
        footnote = "Sending and submitting on these sites happens without " +
            "asking. Payment, delete and other sensitive actions " +
            "still ask every time.",
        emptyText = "No send sites approved yet. The agent asks before " +
            "sending or submitting, with an Always allow choice.",
        hosts = sendGrantHosts,
        subdomainHosts = sendGrants.second,
        onRemove = { host ->
            session.revokeSendGrant(host)
            libraryTick++
        },
        expiryByHost = sendExpiry,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentDownloadSitesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    downloadGrants: Pair<Set<String>, Set<String>>,
    grantHosts: Set<String>,
    downloadExpiry: Map<String, String>,
) {
    var libraryTick by libraryTickState
    AgentSiteListCard(
        footnote = "The agent may download from these sites without asking. " +
            "Always allow lasts 90 days, then you are asked again. " +
            "Risky files still warn every time.",
        emptyText = "No download sites approved yet. The agent asks before each download.",
        hosts = grantHosts,
        subdomainHosts = downloadGrants.second,
        onRemove = { host ->
            session.revokeDownloadGrant(host)
            libraryTick++
        },
        expiryByHost = downloadExpiry,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentUploadSitesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    uploadGrants: Pair<Set<String>, Set<String>>,
    uploadGrantHosts: Set<String>,
    uploadExpiry: Map<String, String>,
) {
    var libraryTick by libraryTickState
    AgentSiteListCard(
        footnote = "The agent may upload playground files to " +
            "these sites without asking. Always allow " +
            "lasts 90 days, then you are asked again.",
        emptyText = "No upload sites approved yet. The agent asks before " +
            "uploading.",
        hosts = uploadGrantHosts,
        subdomainHosts = uploadGrants.second,
        onRemove = { host ->
            session.revokeUploadGrant(host)
            libraryTick++
        },
        expiryByHost = uploadExpiry,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentFieldRulesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    fieldFillingRules: List<com.example.byokchat.browser.FieldFillingRule>,
) {
    var libraryTick by libraryTickState
    FieldFillingRulesCard(
        rules = fieldFillingRules,
        onAdd = { label, action ->
            session.saveFieldFillingRule(
                com.example.byokchat.browser.FieldFillingRule(
                    id = java.util.UUID.randomUUID()
                        .toString(),
                    label = label,
                    action = action,
                    createdAt = System
                        .currentTimeMillis(),
                ),
            )
            libraryTick++
        },
        onDelete = { id ->
            session.deleteFieldFillingRule(id)
            libraryTick++
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentSensitiveActionsSettingsPage(
) {
    SensitiveActionsCard()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentDownloadsSettingsPage(
    chooseDownloadFolder: (DownloadOwner) -> Unit,
    agentSettingsFolder: com.example.byokchat.browser.DownloadFolder?,
) {
    BrowserSettingsCard {
        DownloadFolderSettingsRow(
            title = "Save agent downloads to",
            folderPath = agentSettingsFolder?.relativePath,
            onChooseFolder = {
                chooseDownloadFolder(DownloadOwner.AGENT)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserSavedScriptsSettingsPage(
    showUserScriptsSheetState: MutableState<Boolean>,
    draftState: MutableState<BrowserSettings>,
    saveSettings: (BrowserSettings) -> Unit,
    savedScriptCount: Int,
) {
    var showUserScriptsSheet by showUserScriptsSheetState
    var draft by draftState
    BrowserSettingsCard {
        SettingsRow(
            when {
                savedScriptCount == 0 -> "No saved scripts yet"
                savedScriptCount == 1 -> "1 saved script"
                else -> "$savedScriptCount saved scripts"
            },
            "Open",
        ) { showUserScriptsSheet = true }
        BrowserSettingsFootnote(
            "Approval covers the exact code, sites and " +
                "parameters. Tap a script to modify, " +
                "revoke or reapprove it.",
        )
    }
    SectionTitle("AI written script scope")
    BrowserSettingsCard {
        ScriptScopeLevel.entries.forEachIndexed { index, level ->
            if (index > 0) SettingsRowDivider()
            BrowserChoiceRow(
                level.label,
                selected = draft.scriptScope == level,
            ) { saveSettings(draft.copy(scriptScope = level)) }
        }
    }
}
