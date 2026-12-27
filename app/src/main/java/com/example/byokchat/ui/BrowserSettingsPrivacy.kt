package com.example.byokchat.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.example.byokchat.AppContainer
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.AdBlockManager
import com.example.byokchat.browser.AdBlockingPolicy
import com.example.byokchat.browser.PrivacyMode
import com.example.byokchat.container
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserPrivacySettingsPage(
    settingsPageState: MutableState<BrowserSettingsPage>,
    passwordsNavState: MutableState<PasswordsNav>,
    draftState: MutableState<BrowserSettings>,
    saveSettings: (BrowserSettings) -> Unit,
    sitePermissions: List<com.example.byokchat.browser.SitePermissionEntry>,
    popupAllowSites: List<String>,
    strictWhitelist: List<String>,
    knownHosts: List<String>,
    savedPasswordCount: Int,
    showStrictPopupState: MutableState<Boolean>,
) {
    var settingsPage by settingsPageState
    var passwordsNav by passwordsNavState
    var draft by draftState
    var showStrictPopup by showStrictPopupState
    BrowserSettingsCard {
        SettingsRow(
            "Passwords",
            passwordCountLabel(savedPasswordCount),
        ) {
            passwordsNav = PasswordsNav.List
            settingsPage =
                BrowserSettingsPage.PASSWORDS
        }
        SettingsRowDivider()
        BrowserToggleRow(
            "Offer to save passwords", null,
            draft.offerToSavePasswords,
        ) {
            saveSettings(
                draft.copy(offerToSavePasswords = it),
            )
        }
        SettingsRowDivider()
        BrowserToggleRow(
            "Autofill", null,
            draft.passwordAutofill,
        ) {
            saveSettings(
                draft.copy(passwordAutofill = it),
            )
        }
    }
    SectionTitle("Privacy mode")
    BrowserSettingsCard {
        BrowserChoiceRow(
            "Normal",
            selected = draft.privacyMode ==
                PrivacyMode.NORMAL,
        ) {
            saveSettings(
                draft.copy(
                    privacyMode = PrivacyMode.NORMAL,
                ),
            )
        }
        SettingsRowDivider()
        BrowserChoiceRow(
            "Strict",
            selected = draft.privacyMode ==
                PrivacyMode.STRICT,
        ) {
            if (draft.privacyMode !=
                PrivacyMode.STRICT
            ) {
                showStrictPopup = true
            }
        }
        if (draft.privacyMode == PrivacyMode.STRICT) {
            SettingsRowDivider()
            SettingsRow(
                "Sites using Normal rules",
                if (strictWhitelist.isEmpty()) {
                    "None"
                } else {
                    "${strictWhitelist.size} sites"
                },
            ) {
                settingsPage =
                    BrowserSettingsPage
                        .SITES_NORMAL_RULES
            }
        }
    }
    if (showStrictPopup) {
        AlertDialog(
            onDismissRequest = {
                showStrictPopup = false
            },
            title = { Text("Turn on Strict?") },
            text = {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "• Other sites' cookies " +
                            "are blocked",
                    )
                    Text(
                        "• HTTP addresses are " +
                            "upgraded to HTTPS",
                    )
                    Text(
                        "• Mixed content is blocked",
                    )
                    Text(
                        "• The Global Privacy " +
                            "Control signal is sent",
                    )
                    Text(
                        "• Tracking parameters " +
                            "are removed from " +
                            "addresses",
                    )
                    Text(
                        "Some sites may not work " +
                            "correctly. You can " +
                            "let a site keep " +
                            "Normal rules.",
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showStrictPopup = false
                    saveSettings(
                        draft.copy(
                            privacyMode =
                                PrivacyMode.STRICT,
                        ),
                    )
                }) { Text("Turn on Strict") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showStrictPopup = false
                }) { Text("Cancel") }
            },
        )
    }
    SectionTitle("Blocking")
    BrowserSettingsCard {
        BrowserToggleRow(
            "Block ads and trackers", null,
            draft.adBlock,
        ) { saveSettings(draft.copy(adBlock = it)) }
        SettingsRowDivider()
        SettingsRow(
            "Filter lists",
            AdBlockingPolicy.filterListsLabel(
                draft.adBlock,
                AdBlockManager.enabledListCount(),
            ),
        ) {
            settingsPage =
                BrowserSettingsPage.FILTER_LISTS
        }
        SettingsRowDivider()
        BrowserToggleRow(
            "Block pop-ups", null, draft.blockPopups,
        ) {
            saveSettings(
                draft.copy(blockPopups = it),
            )
        }
        SettingsRowDivider()
        BrowserToggleRow(
            "Block tab-under redirects", null,
            draft.blockTabUnderRedirects,
        ) {
            saveSettings(
                draft.copy(
                    blockTabUnderRedirects = it,
                ),
            )
        }
    }
    SectionTitle("Cookies")
    BrowserSettingsCard {
        BrowserToggleRow(
            "Hide cookie notices",
            if (draft.adBlock) {
                null
            } else {
                "Block ads and trackers is off"
            },
            AdBlockingPolicy.effectiveHideNotices(
                draft.adBlock, draft.hideNotices,
            ),
            enabled = draft.adBlock,
        ) {
            saveSettings(
                draft.copy(hideNotices = it),
            )
        }
        SettingsRowDivider()
        if (draft.privacyMode == PrivacyMode.STRICT) {
            BrowserToggleRow(
                "Block other site's cookies",
                "Blocked by Strict",
                checked = AdBlockingPolicy
                    .blockOtherSiteCookiesChecked(
                        strict = true,
                        blockSelected = draft
                            .blockThirdPartyCookies,
                    ),
                enabled = false,
            ) {}
        } else {
            BrowserToggleRow(
                "Block other site's cookies", null,
                AdBlockingPolicy
                    .blockOtherSiteCookiesChecked(
                        strict = false,
                        blockSelected = draft
                            .blockThirdPartyCookies,
                    ),
            ) {
                saveSettings(
                    draft.copy(
                        blockThirdPartyCookies = it,
                    ),
                )
            }
        }
    }
    SectionTitle("Site data and permissions")
    BrowserSettingsCard {
        SettingsRow(
            "Clear site data",
            "${knownHosts.size} sites",
        ) {
            settingsPage =
                BrowserSettingsPage.CLEAR_SITE_DATA
        }
        SettingsRowDivider()
        SettingsRow(
            "Site permissions",
            "${
                (sitePermissions.map { it.host } +
                    popupAllowSites).distinct().size
            } sites",
        ) {
            settingsPage =
                BrowserSettingsPage.SITE_PERMISSIONS
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserPasswordsSettingsPage(
    container: AppContainer,
    session: com.example.byokchat.browser.BrowserSession,
    passwordsNavState: MutableState<PasswordsNav>,
) {
    var passwordsNav by passwordsNavState
    BrowserPasswordsScreen(
        vault = container.browserVault,
        nav = passwordsNav,
        onNavChange = { passwordsNav = it },
        faviconForHost = { host ->
            storedFavicon(
                session.store, "https://$host",
            )
        },
    )
}
