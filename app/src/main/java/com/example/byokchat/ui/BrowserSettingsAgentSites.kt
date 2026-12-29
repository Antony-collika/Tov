package com.example.byokchat.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.ScriptScopeLevel
import com.example.byokchat.browser.SiteMode
import com.example.byokchat.browser.SiteModeChoice
import com.example.byokchat.browser.SiteModeTable
import com.example.byokchat.browser.deleteFieldFillingRule
import com.example.byokchat.browser.revokeSitePermissionProfile
import com.example.byokchat.browser.saveFieldFillingRule
import com.example.byokchat.browser.sitePermissionProfiles
import com.example.byokchat.browser.updateSitePermissionProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentPermissionsSettingsPage(
    settingsPageState: MutableState<BrowserSettingsPage>,
    draftState: MutableState<BrowserSettings>,
    saveSettings: (BrowserSettings) -> Unit,
    savedScriptCount: Int,
    siteProfileCount: Int,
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
                        BrowserSettingsPage.AGENT_SITES ->
                            "$siteProfileCount"
                        BrowserSettingsPage.AGENT_FIELD_RULES ->
                            "${fieldFillingRules.size}"
                        BrowserSettingsPage.SAVED_SCRIPTS ->
                            when (savedScriptCount) {
                                0 -> "None yet"
                                1 -> "1 saved"
                                else -> "$savedScriptCount saved"
                            }
                        else -> ""
                    },
                ) { settingsPage = page }
            }
    }
    BrowserSettingsCard {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Default mode for new sites",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            SiteModeCards(
                selectedMode = draft.defaultSiteMode,
                customLevels = null,
                onSelect = { mode ->
                    draft = draft.copy(defaultSiteMode = mode)
                    saveSettings(draft)
                },
            )
            Text(
                "This site permission lasts",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 60, 90).forEach { days ->
                    val selected =
                        draft.sitePermissionDurationDays == days
                    TextButton(
                        onClick = {
                            draft = draft.copy(
                                sitePermissionDurationDays = days,
                            )
                            saveSettings(draft)
                        },
                    ) {
                        Text(
                            "$days days",
                            fontWeight = if (selected) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                        )
                    }
                }
            }
            Text(
                "Changing the duration applies to new grants " +
                    "and to a site the next time you save its " +
                    "permissions. Sites already granted keep " +
                    "their current expiry. Payment, deletion " +
                    "and transfer always ask. Password, " +
                    "one-time-code and card fields stay locked.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PermissionColorLegend()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserAgentSitesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
) {
    var libraryTick by libraryTickState
    val profiles = remember(libraryTick) {
        session.sitePermissionProfiles()
    }
    var openHost by remember { mutableStateOf<String?>(null) }
    if (profiles.isEmpty()) {
        BrowserSettingsCard {
            Text(
                "No sites yet. When the agent first opens a " +
                    "site, you choose its mode there.",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    profiles.forEach { profile ->
        val open = openHost == profile.host
        val choiceState = rememberSiteModeChoiceState(
            key = profile.host + profile.updatedAt,
            initialMode = profile.mode,
            initialCustomLevels = profile.customLevels,
            initialIncludeSubdomains = profile.includeSubdomains,
        )
        BrowserSettingsCard {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            openHost = if (open) {
                                null
                            } else {
                                profile.host
                            }
                        },
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            profile.host,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            profile.mode.label +
                                if (profile.includeSubdomains) {
                                    " · subdomains allowed"
                                } else {
                                    " · this host only"
                                } +
                                " · until " +
                                SimpleDateFormat(
                                    "d MMM yyyy", Locale.US,
                                ).format(Date(profile.expiresAt)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                    }
                    Text(if (open) "Close" else "Edit")
                }
                if (open) {
                    if (choiceState.modifying) {
                        SitePermissionModifyTable(
                            levels = if (
                                choiceState.selectedMode ==
                                SiteMode.CUSTOM
                            ) {
                                SiteModeTable.complete(
                                    choiceState.customLevels.orEmpty(),
                                )
                            } else {
                                SiteModeTable.levels(
                                    choiceState.selectedMode,
                                )
                            },
                            onChange = { changed ->
                                choiceState.customLevels = changed
                                choiceState.selectedMode =
                                    SiteModeTable.modeFor(changed)
                                if (choiceState.selectedMode !=
                                    SiteMode.CUSTOM
                                ) {
                                    choiceState.customLevels = null
                                }
                            },
                        )
                        TextButton(
                            onClick = {
                                choiceState.modifying = false
                            },
                        ) { Text("Back") }
                    } else {
                        SiteModeCards(
                            selectedMode = choiceState.selectedMode,
                            customLevels = choiceState.customLevels,
                            onSelect = { mode ->
                                choiceState.selectedMode = mode
                                choiceState.customLevels = null
                            },
                        )
                        TextButton(
                            onClick = {
                                choiceState.modifying = true
                            },
                        ) { Text("click here to modify") }
                    }
                    AlsoAllowSubdomainsRow(
                        checked = choiceState.includeSubdomains,
                        onChange = {
                            choiceState.includeSubdomains = it
                        },
                    )
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                session.updateSitePermissionProfile(
                                    profile.host,
                                    SiteModeChoice(
                                        mode =
                                            choiceState.selectedMode,
                                        customLevels = if (
                                            choiceState.selectedMode ==
                                            SiteMode.CUSTOM
                                        ) {
                                            SiteModeTable.complete(
                                                choiceState.customLevels
                                                    .orEmpty(),
                                            )
                                        } else {
                                            null
                                        },
                                        includeSubdomains =
                                            choiceState
                                                .includeSubdomains,
                                    ),
                                )
                                libraryTick++
                                openHost = null
                            },
                        ) { Text("Save") }
                        TextButton(
                            onClick = {
                                session
                                    .revokeSitePermissionProfile(
                                        profile.host,
                                    )
                                libraryTick++
                                openHost = null
                            },
                        ) { Text("Revoke") }
                    }
                }
            }
        }
    }
}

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
