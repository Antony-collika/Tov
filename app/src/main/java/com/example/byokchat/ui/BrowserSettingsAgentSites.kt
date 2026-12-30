package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.ScriptScopeLevel
import com.example.byokchat.browser.SiteMode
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
    PermissionSettingsCard {
        BrowserSettingsHierarchy.agentPermissionPages
            .forEachIndexed { index, page ->
                if (index > 0) PermissionDivider()
                PermissionNavRow(
                    title = page.title,
                    value = when (page) {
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
                    onClick = { settingsPage = page },
                )
            }
    }
    PermissionSettingsCard {
        PermissionText(
            "New site permission lasts",
            PermissionTokens.heading,
        )
        DurationPills(
            selectedDays = draft.sitePermissionDurationDays,
            onSelect = { days ->
                draft = draft.copy(
                    sitePermissionDurationDays = days,
                )
                saveSettings(draft)
            },
        )
        PermissionText(
            "Balanced is selected for each new site. This " +
                "duration applies to new sites only. Sites " +
                "you already allowed keep their own expiry; " +
                "change a site's own duration in Sites and " +
                "permissions.",
            PermissionTokens.bodySmall,
            color = PermissionTokens.muted,
        )
        PermissionGreyNotes(SitePermissionShortNotes)
        PermissionText(
            "Which rule wins",
            PermissionTokens.heading,
        )
        PermissionGreyNotes(AgentAccessPriorityNotes)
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
        PermissionSettingsCard {
            PermissionText(
                "No sites yet. When the agent first opens a " +
                    "site, you choose its mode there.",
                PermissionTokens.bodySmall,
                color = PermissionTokens.muted,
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
            initialDurationDays = profile.durationDays,
        )
        PermissionSettingsCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PermissionText(
                    profile.host,
                    PermissionTokens.heading,
                    Modifier.weight(1f),
                    maxLines = 1,
                )
                Surface(
                    shape = RoundedCornerShape(
                        PermissionTokens.pillRadius,
                    ),
                    color = siteModeCardColor(profile.mode),
                    border = BorderStroke(
                        1.dp,
                        siteModeBorderColor(profile.mode),
                    ),
                ) {
                    PermissionText(
                        profile.mode.label,
                        PermissionTokens.caption,
                        Modifier.padding(
                            horizontal = 8.dp,
                            vertical = 3.dp,
                        ),
                        color = PermissionTokens.ink,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                TextButton(
                    onClick = {
                        openHost = if (open) null else profile.host
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    PermissionText(
                        if (open) "Close" else "Edit",
                        PermissionTokens.bodySmall,
                        color = PermissionTokens.teal,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (!open) {
                ActionLevelChips(
                    profile.levels,
                    mode = if (profile.mode == SiteMode.CUSTOM) {
                        choiceState.baseMode
                    } else {
                        profile.mode
                    },
                )
                PermissionColorLegend()
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    PermissionText(
                        "Mode: ${profile.mode.label}" +
                            if (profile.mode == SiteMode.CUSTOM) {
                                " (based on " +
                                    "${choiceState.baseMode.label})"
                            } else {
                                ""
                            },
                        PermissionTokens.bodySmall,
                    )
                    PermissionText(
                        if (profile.includeSubdomains) {
                            "Subdomains allowed"
                        } else {
                            "Subdomains not allowed"
                        },
                        PermissionTokens.bodySmall,
                    )
                    PermissionText(
                        "This site lasts " +
                            "${profile.durationDays} days",
                        PermissionTokens.bodySmall,
                    )
                    PermissionText(
                        "Expires " + SimpleDateFormat(
                            "d MMM yyyy",
                            Locale.US,
                        ).format(Date(profile.expiresAt)),
                        PermissionTokens.bodySmall,
                        color = PermissionTokens.muted,
                    )
                }
                PermissionPillButton(
                    label = "Revoke",
                    onClick = {
                        session.revokeSitePermissionProfile(
                            profile.host,
                        )
                        libraryTick++
                    },
                    filled = false,
                )
            } else {
                if (choiceState.modifying) {
                    SitePermissionModifyContent(
                        profile.host,
                        choiceState,
                    )
                } else {
                    AlsoAllowSubdomainsRow(
                        host = profile.host,
                        checked = choiceState.includeSubdomains,
                        onChange = {
                            choiceState.includeSubdomains = it
                        },
                    )
                    SiteDurationPicker(
                        selectedDays = choiceState.durationDays,
                        onSelect = {
                            choiceState.durationDays = it
                        },
                    )
                    SiteModeCards(
                        selectedMode = choiceState.selectedMode,
                        customLevels = choiceState.customLevels,
                        onSelect = { choiceState.selectMode(it) },
                        baseMode = choiceState.baseMode,
                    )
                    CustomModeCaption(choiceState)
                    PermissionColorLegend()
                    Text(
                        "click here to modify",
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .clickable {
                                choiceState.modifying = true
                            }
                            .padding(vertical = 2.dp),
                        style = PermissionTokens.bodySmall,
                        color = PermissionTokens.teal,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = TextDecoration.Underline,
                    )
                }
                PermissionDecisionButtons(
                    denyLabel = "Revoke",
                    allowLabel = "Save",
                    onDeny = {
                        session.revokeSitePermissionProfile(
                            profile.host,
                        )
                        libraryTick++
                        openHost = null
                    },
                    onAllow = {
                        session.updateSitePermissionProfile(
                            profile.host,
                            choiceState.toChoice(),
                        )
                        libraryTick++
                        openHost = null
                    },
                )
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
                    id = java.util.UUID.randomUUID().toString(),
                    label = label,
                    action = action,
                    createdAt = System.currentTimeMillis(),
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
    PermissionSettingsCard {
        PermissionNavRow(
            title = "Save agent downloads to",
            value = agentSettingsFolder?.relativePath
                ?: "Not chosen yet",
            onClick = {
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
    PermissionSettingsCard {
        PermissionNavRow(
            title = when {
                savedScriptCount == 0 -> "No saved scripts yet"
                savedScriptCount == 1 -> "1 saved script"
                else -> "$savedScriptCount saved scripts"
            },
            value = "Open",
            onClick = { showUserScriptsSheet = true },
        )
        PermissionText(
            "Approval covers the exact code, sites and " +
                "parameters. Tap a script to modify, " +
                "revoke or reapprove it.",
            PermissionTokens.caption,
        )
    }
    PermissionSettingsCard {
        PermissionText(
            "AI written script scope",
            PermissionTokens.heading,
        )
        ScriptScopeLevel.entries.forEachIndexed { index, level ->
            if (index > 0) PermissionDivider()
            PermissionChoiceRow(
                title = level.label,
                selected = draft.scriptScope == level,
                onClick = {
                    saveSettings(draft.copy(scriptScope = level))
                },
            )
        }
    }
}
