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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.ScriptScopeLevel
import com.example.byokchat.browser.deleteFieldFillingRule
import com.example.byokchat.browser.revokeSitePermissionProfile
import com.example.byokchat.browser.saveFieldFillingRule
import com.example.byokchat.browser.sitePermissionProfiles
import com.example.byokchat.browser.updateSitePermissionProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun PermissionWhiteCard(
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, PermissionBorder),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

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
    PermissionWhiteCard {
        Text(
            "New site permission lasts",
            color = PermissionInk,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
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
        Text(
            "Balanced is selected for each new site. This " +
                "duration applies to new sites only. Sites " +
                "you already allowed keep their own expiry; " +
                "change a site's own duration in Sites and " +
                "permissions.",
            color = PermissionMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        PermissionGreyNotes(SitePermissionShortNotes)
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
        PermissionWhiteCard {
            Text(
                "No sites yet. When the agent first opens a " +
                    "site, you choose its mode there.",
                color = PermissionMuted,
                fontSize = 14.sp,
                lineHeight = 20.sp,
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
        PermissionWhiteCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    profile.host,
                    Modifier.weight(1f),
                    color = PermissionInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = siteModeCardColor(profile.mode),
                    border = BorderStroke(
                        1.dp,
                        siteModeBorderColor(profile.mode),
                    ),
                ) {
                    Text(
                        profile.mode.label,
                        Modifier.padding(
                            horizontal = 10.dp,
                            vertical = 4.dp,
                        ),
                        color = PermissionInk,
                        fontSize = 12.sp,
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
                    Text(
                        if (open) "Close" else "Edit",
                        color = PermissionTeal,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (!open) {
                ActionLevelChips(profile.levels)
                PermissionColorLegend()
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        "Mode: ${profile.mode.label}",
                        color = PermissionInk,
                        fontSize = 13.sp,
                    )
                    Text(
                        if (profile.includeSubdomains) {
                            "Subdomains allowed"
                        } else {
                            "This host only"
                        },
                        color = PermissionInk,
                        fontSize = 13.sp,
                    )
                    Text(
                        "This site lasts " +
                            "${profile.durationDays} days",
                        color = PermissionInk,
                        fontSize = 13.sp,
                    )
                    Text(
                        "Expires " + SimpleDateFormat(
                            "d MMM yyyy", Locale.US,
                        ).format(Date(profile.expiresAt)),
                        color = PermissionMuted,
                        fontSize = 13.sp,
                    )
                }
                OutlinedButton(
                    onClick = {
                        session.revokeSitePermissionProfile(
                            profile.host,
                        )
                        libraryTick++
                    },
                    modifier = Modifier.heightIn(min = 46.dp),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.5.dp, PermissionRed),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = PermissionRed,
                        containerColor = Color.White,
                    ),
                ) {
                    Text(
                        "Revoke",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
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
                    )
                    PermissionColorLegend()
                    Text(
                        "click here to modify",
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .clickable {
                                choiceState.modifying = true
                            }
                            .padding(vertical = 4.dp),
                        color = PermissionTeal,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = TextDecoration.Underline,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            session.revokeSitePermissionProfile(
                                profile.host,
                            )
                            libraryTick++
                            openHost = null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.5.dp, PermissionRed),
                        colors =
                            ButtonDefaults.outlinedButtonColors(
                                contentColor = PermissionRed,
                                containerColor = Color.White,
                            ),
                    ) {
                        Text(
                            "Revoke",
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Button(
                        onClick = {
                            session.updateSitePermissionProfile(
                                profile.host,
                                choiceState.toChoice(),
                            )
                            libraryTick++
                            openHost = null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PermissionTeal,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            "Save",
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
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
