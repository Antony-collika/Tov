package com.example.byokchat.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.SitePermissionKind
import com.example.byokchat.browser.GrantExpiry
import com.example.byokchat.browser.ClearCategory
import com.example.byokchat.browser.FilterListPolicy
import com.example.byokchat.browser.SiteDataPolicy
import com.example.byokchat.browser.SiteDataSite
import com.example.byokchat.browser.TimedGrant
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.clearSiteData
import com.example.byokchat.browser.revokePopupAllow
import com.example.byokchat.browser.siteDataSites

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserClearSiteDataSettingsPage(
    context: Context,
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    clearSearchState: MutableState<String>,
    clearSelectedState: MutableState<Set<String>>,
    clearCategoriesState: MutableState<Set<ClearCategory>>,
    showClearPopupState: MutableState<Boolean>,
    siteDataSitesState: MutableState<List<SiteDataSite>?>,
    sharedCacheBytesState: MutableState<Long>,
) {
    var libraryTick by libraryTickState
    var clearSearch by clearSearchState
    var clearSelected by clearSelectedState
    var clearCategories by clearCategoriesState
    var showClearPopup by showClearPopupState
    var siteDataSites by siteDataSitesState
    var sharedCacheBytes by sharedCacheBytesState
    val sites = siteDataSites
    BrowserSettingsCard {
        OutlinedTextField(
            value = clearSearch,
            onValueChange = { clearSearch = it },
            label = { Text("Search sites") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    if (sites == null) {
        BrowserSettingsFootnote("Loading sites…")
    } else if (sites.isEmpty()) {
        BrowserSettingsCard {
            BrowserSettingsFootnote(
                "No site data yet.",
            )
        }
    } else {
        val visible = SiteDataPolicy.search(
            sites, clearSearch,
        )
        val totalBytes = sites.sumOf {
            it.totalBytes
        } + sharedCacheBytes
        SectionTitle("Sites")
        BrowserSettingsCard {
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        clearSelected =
                            if (clearSelected.size ==
                                sites.size
                            ) {
                                emptySet()
                            } else {
                                sites.map { it.host }
                                    .toSet()
                            }
                    }
                    .padding(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ),
                verticalAlignment =
                    Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = clearSelected.size ==
                        sites.size &&
                        sites.isNotEmpty(),
                    onCheckedChange = { on ->
                        clearSelected = if (on) {
                            sites.map { it.host }
                                .toSet()
                        } else {
                            emptySet()
                        }
                    },
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        "Select all",
                        style = MaterialTheme
                            .typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "${sites.size} sites · " +
                            FilterListPolicy
                                .formatBytes(
                                    totalBytes,
                                ) + " in total",
                        style = MaterialTheme
                            .typography.bodySmall,
                        color = MaterialTheme
                            .colorScheme
                            .onSurfaceVariant,
                    )
                }
            }
            if (visible.isEmpty()) {
                SettingsRowDivider()
                BrowserSettingsFootnote(
                    "No sites match " +
                        "“$clearSearch”.",
                )
            }
            visible.forEach { site ->
                SettingsRowDivider()
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            clearSelected =
                                if (site.host in
                                    clearSelected
                                ) {
                                    clearSelected -
                                        site.host
                                } else {
                                    clearSelected +
                                        site.host
                                }
                        }
                        .padding(
                            horizontal = 16.dp,
                            vertical = 8.dp,
                        ),
                    verticalAlignment =
                        Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = site.host in
                            clearSelected,
                        onCheckedChange = { on ->
                            clearSelected = if (on) {
                                clearSelected +
                                    site.host
                            } else {
                                clearSelected -
                                    site.host
                            }
                        },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            site.host,
                            style = MaterialTheme
                                .typography
                                .bodyMedium,
                        )
                        Text(
                            FilterListPolicy
                                .formatBytes(
                                    site.totalBytes,
                                ) + " · " +
                                "${site.visits} " +
                                "visits" +
                                if (site.isCurrentSite) {
                                    " · Current site"
                                } else {
                                    ""
                                },
                            style = MaterialTheme
                                .typography.bodySmall,
                            color = MaterialTheme
                                .colorScheme
                                .onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (showClearPopup) {
            val selectedSites = sites.filter {
                it.host in clearSelected
            }
            AlertDialog(
                onDismissRequest = {
                    showClearPopup = false
                },
                title = {
                    Text(
                        "What do you want " +
                            "to clear?",
                    )
                },
                text = {
                    Column {
                        Text(
                            "${selectedSites.size} " +
                                "sites selected",
                            style = MaterialTheme
                                .typography.bodySmall,
                            color = MaterialTheme
                                .colorScheme
                                .onSurfaceVariant,
                        )
                        for (category in
                            ClearCategory.entries.filter {
                                it != ClearCategory.CACHED_FILES
                            }
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        clearCategories =
                                            if (category in
                                                clearCategories
                                            ) {
                                                clearCategories -
                                                    category
                                            } else {
                                                clearCategories +
                                                    category
                                            }
                                    }
                                    .padding(
                                        vertical = 4.dp,
                                    ),
                                verticalAlignment =
                                    Alignment
                                        .CenterVertically,
                            ) {
                                Checkbox(
                                    checked =
                                        category in
                                            clearCategories,
                                    onCheckedChange =
                                        { on ->
                                            clearCategories =
                                                if (on) {
                                                    clearCategories +
                                                        category
                                                } else {
                                                    clearCategories -
                                                        category
                                                }
                                        },
                                )
                                Column(
                                    Modifier
                                        .weight(1f),
                                ) {
                                    Text(
                                        category.label,
                                        style =
                                            MaterialTheme
                                                .typography
                                                .bodyLarge,
                                    )
                                    if (category ==
                                        ClearCategory
                                            .CACHED_FILES
                                    ) {
                                        Text(
                                            "For all " +
                                                "sites",
                                            style =
                                                MaterialTheme
                                                    .typography
                                                    .bodySmall,
                                            color =
                                                MaterialTheme
                                                    .colorScheme
                                                    .onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    FilterListPolicy
                                        .formatBytes(
                                            SiteDataPolicy
                                                .categoryBytes(
                                                    category,
                                                    selectedSites,
                                                    sharedCacheBytes,
                                                ),
                                        ),
                                    style =
                                        MaterialTheme
                                            .typography
                                            .bodyMedium,
                                    color =
                                        MaterialTheme
                                            .colorScheme
                                            .onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            session.clearSiteData(
                                clearSelected,
                                clearCategories,
                            )
                            showClearPopup = false
                            clearSelected = emptySet()
                            siteDataSites = null
                            libraryTick++
                            session.siteDataSites {
                                refreshed ->
                                Handler(
                                    Looper
                                        .getMainLooper(),
                                ).post {
                                    siteDataSites =
                                        refreshed
                                }
                            }
                            browserToast(
                                context,
                                "Site data cleared.",
                            )
                        },
                        enabled =
                            clearCategories
                                .isNotEmpty(),
                    ) { Text("Clear") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showClearPopup = false
                    }) { Text("Cancel") }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserSitePermissionsSettingsPage(
    session: com.example.byokchat.browser.BrowserSession,
    libraryTickState: MutableState<Int>,
    sitePermissions: List<com.example.byokchat.browser.SitePermissionEntry>,
    popupAllowSites: List<String>,
    popupGrantEntries: List<TimedGrant>,
) {
    var libraryTick by libraryTickState
    Row(
        Modifier.fillMaxWidth().padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { SectionTitle("Site permissions") }
        if (sitePermissions.isNotEmpty()) {
            TextButton(onClick = {
                session.store?.clearSitePermissions()
                libraryTick++
            }) { Text("Clear all") }
        }
    }
    BrowserSettingsCard {
        if (sitePermissions.isEmpty()) {
            BrowserSettingsFootnote(
                "No site permissions saved.",
            )
        }
        sitePermissionsByKind(sitePermissions)
            .forEachIndexed { groupIndex, (kind, entries) ->
                if (groupIndex > 0) SettingsRowDivider()
                Text(
                    when (kind) {
                        SitePermissionKind.CAMERA -> "Camera"
                        SitePermissionKind.MICROPHONE -> "Microphone"
                        SitePermissionKind.LOCATION -> "Location"
                        SitePermissionKind.NOTIFICATIONS -> "Notifications"
                        SitePermissionKind.PROTECTED_MEDIA -> "Protected media (DRM)"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(
                        start = 16.dp, top = 12.dp, bottom = 4.dp,
                    ),
                )
                entries.forEach { permission ->
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                permission.host,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                (if (permission.allowed) {
                                    "Allowed"
                                } else {
                                    "Not allowed"
                                }) + if (permission.profile == "incognito") {
                                    " · Incognito"
                                } else {
                                    ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (permission.allowed &&
                                permission.grantedAt > 0
                            ) {
                                val label = GrantExpiry.expiryLabel(
                                    permission.grantedAt,
                                    System.currentTimeMillis(),
                                )
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (
                                        "expiring soon" in label
                                    ) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    },
                                )
                            }
                        }
                        TextButton(onClick = {
                            session.store?.removeSitePermission(
                                permission.host,
                                permission.kind,
                                permission.profile,
                            )
                            libraryTick++
                        }) { Text("Remove") }
                    }
                }
            }
    }
    SectionTitle("Sites allowed to open pop-ups")
    BrowserSettingsCard {
        BrowserSettingsFootnote(
"Remove a site to be asked again.",
        )
        if (popupAllowSites.isEmpty()) {
            BrowserSettingsFootnote(
                "No sites allowed yet.",
            )
        }
        popupGrantEntries.forEachIndexed { index, entry ->
            if (index > 0) SettingsRowDivider()
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.host,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (entry.grantedAt > 0) {
                        val label = GrantExpiry.expiryLabel(
                            entry.grantedAt,
                            System.currentTimeMillis(),
                        )
                        Text(
                            label,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (
                                "expiring soon" in label
                            ) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme
                                    .onSurfaceVariant
                            },
                        )
                    }
                }
                TextButton(onClick = {
                    session.revokePopupAllow(entry.host)
                    libraryTick++
                }) { Text("Remove") }
            }
        }
    }
}
