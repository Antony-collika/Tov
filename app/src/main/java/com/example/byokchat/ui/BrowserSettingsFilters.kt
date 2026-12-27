package com.example.byokchat.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.HostFamily
import com.example.byokchat.browser.AdBlockManager
import com.example.byokchat.browser.AdBlockingPolicy
import com.example.byokchat.browser.AdFilterLists
import com.example.byokchat.browser.FilterEngineBucket
import com.example.byokchat.browser.FilterListGroup
import com.example.byokchat.browser.FilterListPolicy
import com.example.byokchat.browser.NormalRulesSearch
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.setStrictWhitelistHost

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserFilterListsSettingsPage(
    context: Context,
    settingsPageState: MutableState<BrowserSettingsPage>,
    draftState: MutableState<BrowserSettings>,
    filterStatusesState: State<Map<String, com.example.byokchat.browser.FilterListStatus>>,
    customFilterListsState: State<List<com.example.byokchat.browser.CustomFilterList>>,
    userFiltersEnabledState: State<Boolean>,
    filterSearchState: MutableState<String>,
    showAddFilterUrlState: MutableState<Boolean>,
    addFilterUrlTextState: MutableState<String>,
    addFilterErrorState: MutableState<String?>,
    addingFilterListState: MutableState<Boolean>,
    importFilterFile: androidx.activity.compose.ManagedActivityResultLauncher<Array<String>, Uri?>,
) {
    var settingsPage by settingsPageState
    var draft by draftState
    val filterStatuses by filterStatusesState
    val customFilterLists by customFilterListsState
    val userFiltersEnabled by userFiltersEnabledState
    var filterSearch by filterSearchState
    var showAddFilterUrl by showAddFilterUrlState
    var addFilterUrlText by addFilterUrlTextState
    var addFilterError by addFilterErrorState
    var addingFilterList by addingFilterListState
    if (!draft.adBlock) {
        BrowserSettingsFootnote(
            "Block ads and trackers is off",
        )
    }
    val nowMs = System.currentTimeMillis()
    val deviceLanguage = remember {
        java.util.Locale.getDefault().language
    }
    BrowserSettingsCard {
        OutlinedTextField(
            value = filterSearch,
            onValueChange = { filterSearch = it },
            label = { Text("Search lists") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    for (group in FilterListGroup.entries) {
        val defs = AdFilterLists.inGroup(group)
            .filter {
                FilterListPolicy.matches(
                    it, filterSearch,
                )
            }
        if (defs.isEmpty()) continue
        SectionTitle(group.title)
        BrowserSettingsCard {
            defs.forEachIndexed { index, def ->
                if (index > 0) SettingsRowDivider()
                val status = filterStatuses[def.id]
                Row(
                    Modifier.fillMaxWidth()
                        .padding(
                            horizontal = 16.dp,
                            vertical = 8.dp,
                        ),
                    verticalAlignment =
                        Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            def.name + if (
                                FilterListPolicy
                                    .isSuggested(
                                        def,
                                        deviceLanguage,
                                    )
                            ) {
                                " · Suggested"
                            } else {
                                ""
                            },
                            style = MaterialTheme
                                .typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            def.description,
                            style = MaterialTheme
                                .typography.bodySmall,
                            color = MaterialTheme
                                .colorScheme
                                .onSurfaceVariant,
                        )
                        if (status != null) {
                            Text(
                                FilterListPolicy
                                    .metaLine(
                                        status, nowMs,
                                    ),
                                style = MaterialTheme
                                    .typography
                                    .bodySmall,
                                color = MaterialTheme
                                    .colorScheme
                                    .onSurfaceVariant,
                            )
                            val waitingFor = when {
                                !status.enabled ||
                                    !draft.adBlock ->
                                    null
                                def.bucket ==
                                    FilterEngineBucket
                                        .NOTICES &&
                                    !draft.hideNotices ->
                                    "Waiting for Hide " +
                                        "cookie notices"
                                else -> null
                            }
                            if (waitingFor != null) {
                                Text(
                                    waitingFor,
                                    style = MaterialTheme
                                        .typography
                                        .bodySmall,
                                    color = MaterialTheme
                                        .colorScheme
                                        .onSurfaceVariant,
                                )
                            }
                            status.lastError?.let { error ->
                                Text(
                                    error,
                                    style =
                                        MaterialTheme
                                            .typography
                                            .bodySmall,
                                    color =
                                        MaterialTheme
                                            .colorScheme
                                            .error,
                                )
                            }
                        }
                    }
                    if (status?.downloading == true) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    } else if (
                        draft.adBlock &&
                        status?.lastError != null &&
                        status.enabled
                    ) {
                        TextButton(onClick = {
                            AdBlockManager
                                .updateListNow(def.id)
                        }) { Text("Retry") }
                    }
                    Switch(
                        checked = AdBlockingPolicy
                            .listChecked(
                                draft.adBlock,
                                status?.enabled
                                    ?: def
                                        .defaultEnabled,
                            ),
                        onCheckedChange = { on ->
                            AdBlockManager
                                .setListEnabled(
                                    def.id, on,
                                )
                        },
                        enabled = draft.adBlock,
                    )
                }
            }
        }
    }
    val visibleCustom = customFilterLists.filter {
        filterSearch.isBlank() ||
            it.name.contains(
                filterSearch, ignoreCase = true,
            ) || (it.url?.contains(
                filterSearch, ignoreCase = true,
            ) == true)
    }
    if (visibleCustom.isNotEmpty()) {
        SectionTitle("Your lists")
        BrowserSettingsCard {
            visibleCustom.forEachIndexed { index, custom ->
                if (index > 0) SettingsRowDivider()
                val status = filterStatuses[custom.id]
                Row(
                    Modifier.fillMaxWidth()
                        .padding(
                            horizontal = 16.dp,
                            vertical = 8.dp,
                        ),
                    verticalAlignment =
                        Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            custom.name,
                            style = MaterialTheme
                                .typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            custom.url
                                ?: "Imported from file",
                            style = MaterialTheme
                                .typography.bodySmall,
                            color = MaterialTheme
                                .colorScheme
                                .onSurfaceVariant,
                            maxLines = 1,
                            overflow =
                                TextOverflow.Ellipsis,
                        )
                        if (status != null) {
                            Text(
                                FilterListPolicy
                                    .metaLine(
                                        status, nowMs,
                                    ),
                                style = MaterialTheme
                                    .typography
                                    .bodySmall,
                                color = MaterialTheme
                                    .colorScheme
                                    .onSurfaceVariant,
                            )
                            status.lastError?.let { error ->
                                Text(
                                    error,
                                    style =
                                        MaterialTheme
                                            .typography
                                            .bodySmall,
                                    color =
                                        MaterialTheme
                                            .colorScheme
                                            .error,
                                )
                            }
                        }
                    }
                    TextButton(onClick = {
                        AdBlockManager
                            .removeCustomList(custom.id)
                    }) { Text("Remove") }
                    Switch(
                        checked = AdBlockingPolicy
                            .listChecked(
                                draft.adBlock,
                                custom.enabled,
                            ),
                        onCheckedChange = { on ->
                            AdBlockManager
                                .setListEnabled(
                                    custom.id, on,
                                )
                        },
                        enabled = draft.adBlock,
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    if (filterSearch.isBlank() ||
        "user filters".contains(
            filterSearch.lowercase(),
        )
    ) {
    BrowserSettingsCard {
        if (filterSearch.isBlank() &&
            draft.adBlock
        ) {
        SettingsActionRow("+ Add from URL") {
            addFilterError = null
            showAddFilterUrl = true
        }
        SettingsRowDivider()
        SettingsActionRow("+ Add from file") {
            addFilterError = null
            importFilterFile.launch(arrayOf("*/*"))
        }
        SettingsRowDivider()
        }
        SettingsRow(
            "User filters",
            (if (!draft.adBlock) {
                "Off"
            } else if (userFiltersEnabled) {
                "On"
            } else {
                "Off"
            }) + (
                filterStatuses[
                    AdBlockManager.USER_FILTERS_ID
                ]?.let { status ->
                    " · " + FilterListPolicy
                        .metaLine(status, nowMs)
                } ?: ""
                ),
        ) {
            settingsPage =
                BrowserSettingsPage.USER_FILTERS
        }
    }
    }
    if (addingFilterList) {
        BrowserSettingsFootnote("Adding list…")
    }
    addFilterError?.let { error ->
        Text(
            error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(
                horizontal = 16.dp, vertical = 8.dp,
            ),
        )
    }
    if (showAddFilterUrl) {
        AlertDialog(
            onDismissRequest = {
                if (!addingFilterList) {
                    showAddFilterUrl = false
                }
            },
            title = { Text("Add from URL") },
            text = {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Paste the address of a " +
                            "filter list.",
                    )
                    OutlinedTextField(
                        value = addFilterUrlText,
                        onValueChange = {
                            addFilterUrlText = it
                        },
                        label = {
                            Text("https://…")
                        },
                        singleLine = true,
                        modifier =
                            Modifier.fillMaxWidth(),
                    )
                    addFilterError?.let { error ->
                        Text(
                            error,
                            color = MaterialTheme
                                .colorScheme.error,
                            style = MaterialTheme
                                .typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        addingFilterList = true
                        addFilterError = null
                        AdBlockManager
                            .addCustomListFromUrl(
                                addFilterUrlText,
                            ) { error ->
                                Handler(
                                    Looper
                                        .getMainLooper(),
                                ).post {
                                    addingFilterList =
                                        false
                                    if (error == null) {
                                        showAddFilterUrl =
                                            false
                                        addFilterUrlText =
                                            ""
                                        browserToast(
                                            context,
                                            "Filter " +
                                                "list " +
                                                "added.",
                                        )
                                    } else {
                                        addFilterError =
                                            error
                                    }
                                }
                            }
                    },
                    enabled = !addingFilterList &&
                        addFilterUrlText.isNotBlank(),
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAddFilterUrl = false
                    },
                    enabled = !addingFilterList,
                ) { Text("Cancel") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserUserFiltersSettingsPage(
    context: Context,
    draftState: MutableState<BrowserSettings>,
    userFiltersEnabledState: State<Boolean>,
    userFiltersDraftState: MutableState<String>,
) {
    var draft by draftState
    val userFiltersEnabled by userFiltersEnabledState
    var userFiltersDraft by userFiltersDraftState
    if (!draft.adBlock) {
        BrowserSettingsFootnote(
            "Block ads and trackers is off",
        )
    }
    BrowserSettingsCard {
        BrowserSettingsFootnote(
            "One rule per line, Adblock Plus syntax.",
        )
        OutlinedTextField(
            value = userFiltersDraft,
            onValueChange = {
                userFiltersDraft = it
            },
            placeholder = {
                Text("||ads.example.com^")
            },
            minLines = 8,
            maxLines = 16,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SettingsRowDivider()
        BrowserToggleRow(
            "Use my rules", null,
            AdBlockingPolicy.listChecked(
                draft.adBlock, userFiltersEnabled,
            ),
            enabled = draft.adBlock,
        ) {
            AdBlockManager.setUserFiltersEnabled(it)
        }
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
        ) {
            Button(
                onClick = {
                    AdBlockManager.saveUserFilters(
                        userFiltersDraft,
                    ) { error ->
                        Handler(
                            Looper.getMainLooper(),
                        ).post {
                            browserToast(
                                context,
                                error
                                    ?: "Rules saved.",
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserNormalRulesSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    strictWhitelist: List<String>,
    currentSiteHost: String,
    knownHosts: List<String>,
    normalRulesSearchState: MutableState<String>,
) {
    var libraryTick by libraryTickState
    var normalRulesSearch by normalRulesSearchState
    BrowserSettingsFootnote(
        "These sites keep Normal rules while " +
            "Strict is on.",
    )
    if (strictWhitelist.isEmpty()) {
        BrowserSettingsCard {
            BrowserSettingsFootnote(
                "No sites yet. Every site uses " +
                    "Strict rules.",
            )
        }
    } else {
        BrowserSettingsCard {
            strictWhitelist.forEachIndexed { index, host ->
                if (index > 0) SettingsRowDivider()
                Row(
                    Modifier.fillMaxWidth()
                        .padding(
                            horizontal = 16.dp,
                            vertical = 8.dp,
                        ),
                    verticalAlignment =
                        Alignment.CenterVertically,
                ) {
                    Text(
                        host,
                        style = MaterialTheme
                            .typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        session
                            .setStrictWhitelistHost(
                                host, false,
                            )
                        libraryTick++
                    }) { Text("Remove") }
                }
            }
        }
    }
    SectionTitle("Add a site")
    BrowserSettingsCard {
        OutlinedTextField(
            value = normalRulesSearch,
            onValueChange = {
                normalRulesSearch = it
            },
            label = { Text("Search sites") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        val candidates = NormalRulesSearch.candidates(
            knownHosts, strictWhitelist,
            normalRulesSearch,
        )
        if (candidates.isEmpty()) {
            BrowserSettingsFootnote(
                if (normalRulesSearch.isBlank()) {
                    "No more known sites."
                } else {
                    "No sites match " +
                        "“$normalRulesSearch”."
                },
            )
        }
        candidates.forEach { host ->
            SettingsRowDivider()
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        session
                            .setStrictWhitelistHost(
                                host, true,
                            )
                        libraryTick++
                    }
                    .padding(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ),
                verticalAlignment =
                    Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        host,
                        style = MaterialTheme
                            .typography.bodyMedium,
                    )
                    if (HostFamily.bare(
                            currentSiteHost,
                        ) == host
                    ) {
                        Text(
                            "Current site",
                            style = MaterialTheme
                                .typography.bodySmall,
                            color = MaterialTheme
                                .colorScheme
                                .onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "Add",
                    style = MaterialTheme
                        .typography.bodyMedium,
                    color = MaterialTheme
                        .colorScheme.primary,
                )
            }
        }
    }
}
