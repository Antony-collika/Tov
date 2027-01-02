package com.example.byokchat.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.AppContainer
import com.example.byokchat.browser.sitePermissionProfiles
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.browser.PageConveniencePolicy
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.downloadFolder
import com.example.byokchat.browser.SearchEngine
import com.example.byokchat.browser.GrantExpiry
import com.example.byokchat.browser.AdBlockManager
import com.example.byokchat.browser.AdFilterLists
import com.example.byokchat.browser.ClearCategory
import com.example.byokchat.browser.SiteDataSite
import com.example.byokchat.browser.TimedGrant
import com.example.byokchat.browser.TypingPlanner
import com.example.byokchat.browser.UserAgentChoice
import com.example.byokchat.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.byokchat.browser.browserSettings
import com.example.byokchat.browser.currentSiteHost
import com.example.byokchat.browser.reload
import com.example.byokchat.browser.ensureFilterListsReady
import com.example.byokchat.browser.fieldFillingRules
import com.example.byokchat.browser.knownHosts
import com.example.byokchat.browser.popupAllowGrantEntries
import com.example.byokchat.browser.popupAllowSites
import com.example.byokchat.browser.saveBrowserSettings
import com.example.byokchat.browser.sharedCacheBytes
import com.example.byokchat.browser.strictWhitelistHosts
import com.example.byokchat.browser.siteDataSites

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun BrowserSettingsOverlay(
    context: Context,
    container: AppContainer,
    session: com.example.byokchat.browser.BrowserSession,
    scope: kotlinx.coroutines.CoroutineScope,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    browserSettingsState: MutableState<BrowserSettings>,
    showBrowserSettingsState: MutableState<Boolean>,
    settingsPageState: MutableState<BrowserSettingsPage>,
    passwordsNavState: MutableState<PasswordsNav>,
    showUserScriptsSheetState: MutableState<Boolean>,
    libraryTickState: MutableState<Int>,
    downloadFolderTickState: MutableState<Int>,
    chooseDownloadFolder: (DownloadOwner) -> Unit,
) {
    var browserSettings by browserSettingsState
    var showBrowserSettings by showBrowserSettingsState
    var settingsPage by settingsPageState
    var passwordsNav by passwordsNavState
    var showUserScriptsSheet by showUserScriptsSheetState
    var libraryTick by libraryTickState
    var downloadFolderTick by downloadFolderTickState
        if (showBrowserSettings) {
            val draftState = remember { mutableStateOf(session.browserSettings()) }
            val browserPreviewInterval by container.settings.browserPreviewIntervalSeconds.collectAsState()
            var draft by draftState
            fun saveSettings(updated: BrowserSettings) {
                draft = updated
                browserSettings = updated
                session.saveBrowserSettings(updated)
            }
            val savedScriptCount = remember(libraryTick, showUserScriptsSheet) {
                session.store?.list()?.size ?: 0
            }
            val settingsFolder = remember(libraryTick, downloadFolderTick) {
                session.downloadFolder(DownloadOwner.USER)
            }
            val agentSettingsFolder = remember(libraryTick, downloadFolderTick) {
                session.downloadFolder(DownloadOwner.AGENT)
            }
            val siteProfileCount = remember(libraryTick) {
                session.sitePermissionProfiles().size
            }
            val sitePermissions = remember(libraryTick) {
                session.store?.sitePermissions().orEmpty()
            }
            val popupAllowSites = remember(libraryTick) {
                session.popupAllowSites()
            }
            val popupGrantEntries = remember(libraryTick) {
                session.popupAllowGrantEntries()
            }
            val strictWhitelist = remember(libraryTick) {
                session.strictWhitelistHosts()
            }
            val currentSiteHost = remember(libraryTick) {
                session.currentSiteHost()
            }
            val filterStatusesState = AdBlockManager.statuses.collectAsState()
            val filterStatuses by filterStatusesState
            val customFilterListsState = AdBlockManager.customLists.collectAsState()
            val customFilterLists by customFilterListsState
            val userFiltersEnabledState =
                AdBlockManager.userFiltersEnabled.collectAsState()
            val userFiltersEnabled by userFiltersEnabledState
            val knownHosts = remember(libraryTick) { session.knownHosts() }
            val savedPasswordCount = remember(libraryTick, settingsPage) {
                container.browserVault.listHosts().size
            }
            val showStrictPopupState = remember { mutableStateOf(false) }
            var showStrictPopup by showStrictPopupState
            val filterSearchState = remember { mutableStateOf("") }
            var filterSearch by filterSearchState
            val showAddFilterUrlState = remember { mutableStateOf(false) }
            var showAddFilterUrl by showAddFilterUrlState
            val addFilterUrlTextState = remember { mutableStateOf("") }
            var addFilterUrlText by addFilterUrlTextState
            val addFilterErrorState = remember { mutableStateOf<String?>(null) }
            var addFilterError by addFilterErrorState
            val addingFilterListState = remember { mutableStateOf(false) }
            var addingFilterList by addingFilterListState
            val userFiltersDraftState = remember { mutableStateOf("") }
            var userFiltersDraft by userFiltersDraftState
            val normalRulesSearchState = remember { mutableStateOf("") }
            var normalRulesSearch by normalRulesSearchState
            val clearSearchState = remember { mutableStateOf("") }
            var clearSearch by clearSearchState
            val clearSelectedState = remember { mutableStateOf<Set<String>>(emptySet()) }
            var clearSelected by clearSelectedState
            val clearCategoriesState = remember {
                mutableStateOf(ClearCategory.entries.toSet())
            }
            var clearCategories by clearCategoriesState
            val showClearPopupState = remember { mutableStateOf(false) }
            var showClearPopup by showClearPopupState
            val siteDataSitesState = remember {
                mutableStateOf<List<SiteDataSite>?>(null)
            }
            var siteDataSites by siteDataSitesState
            val sharedCacheBytesState = remember { mutableStateOf(0L) }
            var sharedCacheBytes by sharedCacheBytesState
            LaunchedEffect(settingsPage) {
                if (settingsPage == BrowserSettingsPage.FILTER_LISTS ||
                    settingsPage == BrowserSettingsPage.USER_FILTERS
                ) {
                    session.ensureFilterListsReady()
                }
                if (settingsPage == BrowserSettingsPage.USER_FILTERS) {
                    userFiltersDraft = AdBlockManager.userFiltersText()
                }
                if (settingsPage == BrowserSettingsPage.CLEAR_SITE_DATA) {
                    session.siteDataSites { sites ->
                        Handler(Looper.getMainLooper()).post {
                            siteDataSites = sites
                        }
                    }
                    sharedCacheBytes = withContext(Dispatchers.IO) {
                        session.sharedCacheBytes()
                    }
                }
            }
            val importFilterFile = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    addingFilterList = true
                    addFilterError = null
                    scope.launch {
                        val read = withContext(Dispatchers.IO) {
                            runCatching {
                                var name = uri.lastPathSegment ?: "Imported list"
                                context.contentResolver.query(
                                    uri, null, null, null, null,
                                )?.use { cursor ->
                                    val index = cursor.getColumnIndex(
                                        OpenableColumns.DISPLAY_NAME,
                                    )
                                    if (index >= 0 && cursor.moveToFirst()) {
                                        cursor.getString(index)?.let { name = it }
                                    }
                                }
                                val bytes = context.contentResolver
                                    .openInputStream(uri)?.use { input ->
                                        val out = ByteArrayOutputStream()
                                        val buffer = ByteArray(64 * 1024)
                                        while (true) {
                                            val count = input.read(buffer)
                                            if (count < 0) break
                                            out.write(buffer, 0, count)
                                            if (out.size() >
                                                AdFilterLists.MAX_LIST_BYTES
                                            ) break
                                        }
                                        out.toByteArray()
                                    } ?: error("the file could not be opened")
                                name to String(bytes, Charsets.UTF_8)
                            }
                        }
                        read.onSuccess { (name, text) ->
                            AdBlockManager.addCustomListFromFile(name, text) { error ->
                                Handler(Looper.getMainLooper()).post {
                                    addingFilterList = false
                                    addFilterError = error
                                    if (error == null) {
                                        browserToast(context, "Filter list added.")
                                    }
                                }
                            }
                        }.onFailure { e ->
                            addingFilterList = false
                            addFilterError =
                                "The file could not be read: ${e.message}"
                        }
                    }
                }
            }
            val fieldFillingRules = remember(libraryTick) {
                session.fieldFillingRules()
            }
            val homeDraftState = remember { mutableStateOf(draft.homePage) }
            var homeDraft by homeDraftState
            val showTroublePopupState = remember { mutableStateOf(false) }
            var showTroublePopup by showTroublePopupState
            val troubleMinutesState = remember { mutableStateOf(5) }
            var troubleMinutes by troubleMinutesState
            val nowMsState = remember { mutableStateOf(System.currentTimeMillis()) }
            var nowMs by nowMsState
            LaunchedEffect(draft.troublePauseUntilMs) {
                while (draft.troublePauseUntilMs > System.currentTimeMillis() &&
                    draft.troublePauseUntilMs !=
                    PageConveniencePolicy.UNTIL_TURNED_BACK_ON
                ) {
                    nowMs = System.currentTimeMillis()
                    kotlinx.coroutines.delay(1000)
                }
                nowMs = System.currentTimeMillis()
            }

            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.fillMaxSize()) {
                    TovTopBar(
                        title = { Text(settingsPage.title) },
                        navigationIcon = {
                            IconButton(onClick = {
                                if (settingsPage == BrowserSettingsPage.PASSWORDS &&
                                    passwordsNav != PasswordsNav.List
                                ) {
                                    passwordsNav = passwordsBackTarget(passwordsNav)
                                } else if (settingsPage == BrowserSettingsPage.ROOT) {
                                    showBrowserSettings = false
                                } else {
                                    settingsPage =
                                        BrowserSettingsHierarchy.parentOf(settingsPage)
                                }
                            }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                )
                            }
                        },
                    )
                    Column(
                        Modifier.fillMaxWidth().weight(1f)
                            .padding(top = 8.dp, bottom = 16.dp)
                            .navigationBarsPadding().imePadding()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (settingsPage) {
                            BrowserSettingsPage.ROOT -> {
                                BrowserSettingsHierarchy.groups.forEach { group ->
                                    SectionTitle(group.title)
                                    BrowserSettingsCard {
                                        group.pages.forEachIndexed { index, page ->
                                            if (index > 0) SettingsRowDivider()
                                            SettingsRow(
                                                page.title,
                                                when (page) {
                                                    BrowserSettingsPage.SEARCH_ENGINE ->
                                                        draft.searchEngine.label
                                                    BrowserSettingsPage.PRIVACY ->
                                                        draft.privacyMode.label
                                                    BrowserSettingsPage.DOWNLOADS ->
                                                        settingsFolder?.relativePath ?: ""
                                                    BrowserSettingsPage.HOMEPAGE ->
                                                        draft.homePage
                                                    BrowserSettingsPage.TABS ->
                                                        if (draft.restoreTabs) "On" else "Off"
                                                    BrowserSettingsPage.DISPLAY ->
                                                        "${draft.textZoom}%"
                                                    BrowserSettingsPage.USER_AGENT ->
                                                        draft.userAgent.label
                                                    BrowserSettingsPage.TROUBLE ->
                                                        troublePauseLabel(
                                                            draft.troublePauseUntilMs,
                                                            nowMs,
                                                        )
                                                    BrowserSettingsPage.BROWSER_PREVIEW ->
                                                        "Every $browserPreviewInterval" +
                                                            if (browserPreviewInterval == 1) {
                                                                " second"
                                                            } else {
                                                                " seconds"
                                                            }
                                                    BrowserSettingsPage.AGENT_DOWNLOADS ->
                                                        agentSettingsFolder?.relativePath ?: ""
                                                    BrowserSettingsPage.SAVED_SCRIPTS ->
                                                        when (savedScriptCount) {
                                                            0 -> "None yet"
                                                            1 -> "1 saved"
                                                            else -> "$savedScriptCount saved"
                                                        }
                                                    BrowserSettingsPage.TYPING ->
                                                        if (draft.typingSimulationEnabled) {
                                                            "x${formatTypingSpeed(draft.autoTypingGapSpeedMultiplier)}" +
                                                                " / x${formatTypingSpeed(draft.autoTypingHesitationSpeedMultiplier)}"
                                                        } else {
                                                            "Off"
                                                        }
                                                    BrowserSettingsPage.AGENT_EFFICIENCY ->
                                                        "Image " +
                                                            (if (draft.autoScreenshotAfterMotionEnabled) {
                                                                "on"
                                                            } else {
                                                                "off"
                                                            }) +
                                                            " · Quick batch " +
                                                            (if (draft.quickBatchActionEnabled) {
                                                                "on"
                                                            } else {
                                                                "off"
                                                            })
                                                    else -> ""
                                                },
                                            ) { settingsPage = page }
                                        }
                                    }
                                }
                            }
                            BrowserSettingsPage.SEARCH_ENGINE -> {
                                BrowserSettingsCard {
                                    SearchEngine.entries.forEachIndexed { index, engine ->
                                        if (index > 0) SettingsRowDivider()
                                        BrowserChoiceRow(
                                            engine.label,
                                            selected = draft.searchEngine == engine,
                                        ) { saveSettings(draft.copy(searchEngine = engine)) }
                                    }
                                }
                            }
                            BrowserSettingsPage.PRIVACY -> {
                                BrowserPrivacySettingsPage(
                                    settingsPageState = settingsPageState,
                                    passwordsNavState = passwordsNavState,
                                    draftState = draftState,
                                    saveSettings = ::saveSettings,
                                    sitePermissions = sitePermissions,
                                    popupAllowSites = popupAllowSites,
                                    strictWhitelist = strictWhitelist,
                                    knownHosts = knownHosts,
                                    savedPasswordCount = savedPasswordCount,
                                    showStrictPopupState = showStrictPopupState,
                                )
                            }
                            BrowserSettingsPage.PASSWORDS -> {
                                BrowserPasswordsSettingsPage(
                                    container = container,
                                    session = session,
                                    passwordsNavState = passwordsNavState,
                                )
                            }
                            BrowserSettingsPage.FILTER_LISTS -> {
                                BrowserFilterListsSettingsPage(
                                    context = context,
                                    settingsPageState = settingsPageState,
                                    draftState = draftState,
                                    filterStatusesState = filterStatusesState,
                                    customFilterListsState = customFilterListsState,
                                    userFiltersEnabledState = userFiltersEnabledState,
                                    filterSearchState = filterSearchState,
                                    showAddFilterUrlState = showAddFilterUrlState,
                                    addFilterUrlTextState = addFilterUrlTextState,
                                    addFilterErrorState = addFilterErrorState,
                                    addingFilterListState = addingFilterListState,
                                    importFilterFile = importFilterFile,
                                )
                            }
                            BrowserSettingsPage.USER_FILTERS -> {
                                BrowserUserFiltersSettingsPage(
                                    context = context,
                                    draftState = draftState,
                                    userFiltersEnabledState = userFiltersEnabledState,
                                    userFiltersDraftState = userFiltersDraftState,
                                )
                            }
                            BrowserSettingsPage.SITES_NORMAL_RULES -> {
                                BrowserNormalRulesSettingsPage(
                                    session = session,
                                    libraryTickState = libraryTickState,
                                    strictWhitelist = strictWhitelist,
                                    currentSiteHost = currentSiteHost,
                                    knownHosts = knownHosts,
                                    normalRulesSearchState = normalRulesSearchState,
                                )
                            }
                            BrowserSettingsPage.CLEAR_SITE_DATA -> {
                                BrowserClearSiteDataSettingsPage(
                                    context = context,
                                    session = session,
                                    libraryTickState = libraryTickState,
                                    clearSearchState = clearSearchState,
                                    clearSelectedState = clearSelectedState,
                                    clearCategoriesState = clearCategoriesState,
                                    showClearPopupState = showClearPopupState,
                                    siteDataSitesState = siteDataSitesState,
                                    sharedCacheBytesState = sharedCacheBytesState,
                                )
                            }
                            BrowserSettingsPage.SITE_PERMISSIONS -> {
                                BrowserSitePermissionsSettingsPage(
                                    session = session,
                                    libraryTickState = libraryTickState,
                                    sitePermissions = sitePermissions,
                                    popupAllowSites = popupAllowSites,
                                    popupGrantEntries = popupGrantEntries,
                                )
                            }
                            BrowserSettingsPage.MEDIA -> {
                                BrowserSettingsCard {
                                    BrowserToggleRow(
                                        "Background playback",
                                        "Keep music and video playing with the screen off",
                                        draft.backgroundPlayback,
                                    ) { saveSettings(draft.copy(backgroundPlayback = it)) }
                                    SettingsRowDivider()
                                    BrowserToggleRow(
                                        "Video autoplay",
                                        "Muted video can start by itself, like Chrome. Turn this on to also let video with sound start by itself. Ad videos can autoplay too.",
                                        draft.videoAutoplay,
                                    ) { saveSettings(draft.copy(videoAutoplay = it)) }
                                    SettingsRowDivider()
                                    BrowserToggleRow(
                                        "Block YouTube ads",
                                        "Skip ads in YouTube videos so playback is not interrupted",
                                        draft.youtubeAdBlock,
                                    ) { saveSettings(draft.copy(youtubeAdBlock = it)) }
                                }
                            }
                            BrowserSettingsPage.DOWNLOADS -> {
                                BrowserSettingsCard {
                                    DownloadFolderSettingsRow(
                                        title = "Save your downloads to",
                                        folderPath = settingsFolder?.relativePath,
                                        onChooseFolder = {
                                            chooseDownloadFolder(DownloadOwner.USER)
                                        },
                                    )
                                    SettingsRowDivider()
                                    DownloadFolderSettingsRow(
                                        title = "Save agent downloads to",
                                        folderPath = agentSettingsFolder?.relativePath,
                                        onChooseFolder = {
                                            chooseDownloadFolder(DownloadOwner.AGENT)
                                        },
                                    )
                                }
                            }
                            BrowserSettingsPage.HOMEPAGE -> {
                                BrowserSettingsCard {
                                    Column(
                                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = homeDraft,
                                            onValueChange = { homeDraft = it },
                                            label = { Text("Home page") },
                                            placeholder = { Text("Leave empty for the start page") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Button(
                                            onClick = {
                                                saveSettings(
                                                    draft.copy(homePage = homeDraft.trim()),
                                                )
                                                browserToast(context, "Home page saved")
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Save") }
                                    }
                                }
                            }
                            BrowserSettingsPage.TABS -> {
                                BrowserSettingsCard {
                                    BrowserToggleRow(
                                        "Restore tabs", "Reopen your tabs next time",
                                        draft.restoreTabs,
                                    ) { saveSettings(draft.copy(restoreTabs = it)) }
                                }
                            }
                            BrowserSettingsPage.DISPLAY -> {
                                BrowserSettingsCard {
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                        Text(
                                            "Text size: ${draft.textZoom}%",
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Slider(
                                            value = draft.textZoom.toFloat(),
                                            onValueChange = { value ->
                                                draft = draft.copy(textZoom = value.toInt())
                                            },
                                            onValueChangeFinished = { saveSettings(draft) },
                                            valueRange = 75f..200f,
                                            steps = 24,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    SettingsRowDivider()
                                    BrowserToggleRow(
                                        "Force enable zoom",
                                        "Allow pinch zoom even when a page tries to disable it",
                                        draft.forceEnableZoom,
                                    ) { saveSettings(draft.copy(forceEnableZoom = it)) }
                                    SettingsRowDivider()
                                    BrowserToggleRow(
                                        "Desktop site by default", null, draft.desktopDefault,
                                    ) { saveSettings(draft.copy(desktopDefault = it)) }
                                }
                            }
                            BrowserSettingsPage.USER_AGENT -> {
                                BrowserSettingsCard {
                                    UserAgentChoice.entries.forEachIndexed { index, choice ->
                                        if (index > 0) SettingsRowDivider()
                                        BrowserChoiceRow(
                                            choice.label,
                                            selected = draft.userAgent == choice,
                                        ) { saveSettings(draft.copy(userAgent = choice)) }
                                    }
                                    BrowserSettingsFootnote(
                                        "How sites see this browser. Desktop site overrides " +
                                            "this choice while it is on. Applies to new page " +
                                            "loads — reload a page to see the change there.",
                                    )
                                }
                            }
                            BrowserSettingsPage.TROUBLE -> {
                                BrowserSettingsCard {
                                    BrowserToggleRow(
                                        "Trouble? Turn this off 👉",
                                        troublePauseSubtitle(
                                            draft.troublePauseUntilMs, nowMs,
                                        ),
                                        !PageConveniencePolicy.paused(draft, nowMs),
                                    ) { on ->
                                        if (on) {
                                            saveSettings(
                                                draft.copy(troublePauseUntilMs = 0L),
                                            )
                                            scope.launch {
                                                session.reload(agentDriven = false)
                                            }
                                        } else {
                                            troubleMinutes = 5
                                            showTroublePopup = true
                                        }
                                    }
                                }
                            }
                            BrowserSettingsPage.BROWSER_PREVIEW -> {
                                BrowserPreviewSettingsPage(
                                    intervalSeconds = browserPreviewInterval,
                                    onSelect = container.settings::setBrowserPreviewIntervalSeconds,
                                )
                            }
                            BrowserSettingsPage.AGENT_PERMISSIONS -> {
                                BrowserAgentPermissionsSettingsPage(
                                    settingsPageState = settingsPageState,
                                    draftState = draftState,
                                    saveSettings = ::saveSettings,
                                    savedScriptCount = savedScriptCount,
                                    siteProfileCount = siteProfileCount,
                                    fieldFillingRules = fieldFillingRules,
                                )
                            }
                            BrowserSettingsPage.AGENT_SITES -> {
                                BrowserAgentSitesSettingsPage(
                                    session = session,
                                    libraryTickState = libraryTickState,
                                )
                            }
                            BrowserSettingsPage.AGENT_FIELD_RULES -> {
                                BrowserAgentFieldRulesSettingsPage(
                                    session = session,
                                    libraryTickState = libraryTickState,
                                    fieldFillingRules = fieldFillingRules,
                                )
                            }
                            BrowserSettingsPage.AGENT_DOWNLOADS -> {
                                BrowserAgentDownloadsSettingsPage(
                                    chooseDownloadFolder = chooseDownloadFolder,
                                    agentSettingsFolder = agentSettingsFolder,
                                )
                            }
                            BrowserSettingsPage.SAVED_SCRIPTS -> {
                                BrowserSavedScriptsSettingsPage(
                                    showUserScriptsSheetState = showUserScriptsSheetState,
                                    draftState = draftState,
                                    saveSettings = ::saveSettings,
                                    savedScriptCount = savedScriptCount,
                                )
                            }
                            BrowserSettingsPage.AGENT_EFFICIENCY -> {
                                BrowserAgentEfficiencySettingsPage(
                                    draftState = draftState,
                                    saveSettings = ::saveSettings,
                                )
                            }
                            BrowserSettingsPage.AGENT_LOG -> {
                                BrowserAgentLogSettingsPage(
                                    session = session,
                                )
                            }
                            BrowserSettingsPage.TYPING -> {
                                BrowserSettingsCard {
                                    BrowserToggleRow(
                                        title = "Typing simulation",
                                        description = "Type character by character at a " +
                                            "human rhythm. Off inserts the text at once.",
                                        checked = draft.typingSimulationEnabled,
                                    ) { enabled ->
                                        saveSettings(
                                            draft.copy(
                                                typingSimulationEnabled = enabled,
                                            ),
                                        )
                                    }
                                    SettingsRowDivider()
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                        Text(
                                            "Auto-typing gap speed: " +
                                                "x${formatTypingSpeed(draft.autoTypingGapSpeedMultiplier)}",
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            "Ordinary gaps between characters when the agent " +
                                                "fills a field. x2 halves each gap.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Slider(
                                            value = draft.autoTypingGapSpeedMultiplier.toFloat(),
                                            onValueChange = { value ->
                                                draft = draft.copy(
                                                    autoTypingGapSpeedMultiplier =
                                                        TypingPlanner.normalizeSpeedMultiplier(
                                                            value.toDouble(),
                                                        ),
                                                )
                                            },
                                            onValueChangeFinished = { saveSettings(draft) },
                                            valueRange = TypingPlanner.SPEED_MIN.toFloat()..
                                                TypingPlanner.SPEED_MAX.toFloat(),
                                            steps = TypingPlanner.SPEED_MAX -
                                                TypingPlanner.SPEED_MIN - 1,
                                            enabled = draft.typingSimulationEnabled,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    SettingsRowDivider()
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                        Text(
                                            "Auto-typing hesitation speed: " +
                                                "x${formatTypingSpeed(draft.autoTypingHesitationSpeedMultiplier)}",
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            "Longer hesitation pauses while typing. x2 halves " +
                                                "each pause, without rushing ordinary gaps.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Slider(
                                            value = draft.autoTypingHesitationSpeedMultiplier.toFloat(),
                                            onValueChange = { value ->
                                                draft = draft.copy(
                                                    autoTypingHesitationSpeedMultiplier =
                                                        TypingPlanner.normalizeSpeedMultiplier(
                                                            value.toDouble(),
                                                        ),
                                                )
                                            },
                                            onValueChangeFinished = { saveSettings(draft) },
                                            valueRange = TypingPlanner.SPEED_MIN.toFloat()..
                                                TypingPlanner.SPEED_MAX.toFloat(),
                                            steps = TypingPlanner.SPEED_MAX -
                                                TypingPlanner.SPEED_MIN - 1,
                                            enabled = draft.typingSimulationEnabled,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                        if (showTroublePopup) {
                            AlertDialog(
                                onDismissRequest = { showTroublePopup = false },
                                title = { Text("Turn off for how long?") },
                                text = {
                                    Column {
                                        Text(
                                            "Some conveniences will pause for a while. " +
                                                "This page will reload.",
                                        )
                                        Spacer(Modifier.height(12.dp))
                                        listOf(3, 5, 10, 15, 60, 0).forEach { minutes ->
                                            BrowserChoiceRow(
                                                when (minutes) {
                                                    60 -> "1 hour"
                                                    0 -> "Until I turn it back on"
                                                    else -> "$minutes minutes"
                                                },
                                                selected = troubleMinutes == minutes,
                                            ) { troubleMinutes = minutes }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        val until = if (troubleMinutes == 0) {
                                            PageConveniencePolicy
                                                .UNTIL_TURNED_BACK_ON
                                        } else {
                                            System.currentTimeMillis() +
                                                troubleMinutes * 60_000L
                                        }
                                        showTroublePopup = false
                                        saveSettings(
                                            draft.copy(troublePauseUntilMs = until),
                                        )
                                        scope.launch {
                                            session.reload(agentDriven = false)
                                        }
                                    }) { Text("Turn off") }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = { showTroublePopup = false },
                                    ) { Text("Cancel") }
                                },
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    if (settingsPage ==
                        BrowserSettingsPage.CLEAR_SITE_DATA
                    ) {
                        HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (clearSelected.isEmpty()) {
                                    "Select sites to clear"
                                } else {
                                    "${clearSelected.size} sites selected"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { showClearPopup = true },
                                enabled = clearSelected.isNotEmpty(),
                            ) { Text("Clear…") }
                        }
                    }
                }
            }
        }
}

internal fun troublePauseLabel(untilMs: Long, nowMs: Long): String = when {
    untilMs <= nowMs -> "On"
    untilMs == PageConveniencePolicy.UNTIL_TURNED_BACK_ON ->
        "Off until you turn it back on"
    else -> {
        val seconds = ((untilMs - nowMs + 999) / 1000).coerceAtLeast(0)
        "Off · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')} left"
    }
}

internal fun troublePauseSubtitle(untilMs: Long, nowMs: Long): String =
    if (untilMs <= nowMs) {
        "For pages that won’t load or respond."
    } else {
troublePauseLabel(untilMs, nowMs)
    }
