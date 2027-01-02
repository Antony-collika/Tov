package com.example.byokchat.browser

import android.webkit.WebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import okhttp3.Call


internal fun BrowserSession.popupAllowedHostsFor(mode: TabMode): Set<String> =
    if (mode == TabMode.INCOGNITO) incognitoPopupAllowHosts.toSet()
    else store?.popupAllowHosts() ?: emptySet()

fun BrowserSession.isPopupAllowed(host: String, mode: TabMode): Boolean =
    PopupAllowlist.matches(host, popupAllowedHostsFor(mode))

fun BrowserSession.popupAllowSites(): List<String> =
    PopupAllowlist.displayHosts(store?.popupAllowHosts() ?: emptySet())

fun BrowserSession.popupAllowGrantEntries(): List<TimedGrant> {
    val st = store ?: return emptyList()
    val byBare = st.grantEntries(GrantKind.POPUP, st.popupAllowHosts())
        .groupBy { HostFamily.bare(it.host) }
    return byBare.map { (bare, entries) ->
        TimedGrant(bare, entries.maxOf { it.grantedAt })
    }.sortedBy { it.host }
}

fun BrowserSession.revokePopupAllow(host: String) {
    store?.setPopupAllowHost(host, false)
}

fun BrowserSession.alwaysAllowPopupsFromCard() {
    val card = _popupBlockedCard.value ?: return
    val source = card.sourceHost.ifBlank { card.host }
    if (source.isNotBlank()) {
        if (card.mode == TabMode.INCOGNITO) {
            incognitoPopupAllowHosts.addAll(HostFamily.variants(source))
        } else {
            store?.setPopupAllowHost(source, true)
        }
    }
    if (card.tabId == null && card.url.isBlank()) {
        _popupBlockedCard.value = null
        _notice.value = BrowserNotice(
            "Pop-ups from ${source.ifBlank { "this site" }} will always be allowed.",
        )
        return
    }
    openPopupCard()
}

fun BrowserSession.ignorePopupCard() {
    val card = _popupBlockedCard.value ?: return
    _popupBlockedCard.value = null
    val tabId = card.tabId ?: return
    popupForegroundJobs.remove(tabId)?.cancel()
    tabsMap[tabId]?.let {
        it.popupAsk = false
        it.foregroundAfterLoad = false
    }
    scope.launch { closeTabInternal(tabId, agentDriven = false) }
}

fun BrowserSession.openPopupCard() {
    val card = _popupBlockedCard.value ?: return
    val tabId = card.tabId
    if (tabId == null) {
        if (card.url.isBlank()) return
        _popupBlockedCard.value = null
        scope.launch { openUserTab(card.mode, card.url, card.openerTabId) }
        return
    }
    val tab = tabsMap[tabId] ?: run {
        _popupBlockedCard.value = null
        return
    }
    if (!requestPopupForeground(tab)) {
        _popupBlockedCard.value = card.copy(
            loading = true, waitingForeground = true,
        )
    }
}

internal fun BrowserSession.popupReady(tab: TabState): Boolean =
    BrowserViewport.popupLayoutReady(
        layoutReady = tab.layoutReady,
        loading = tab.loading,
        url = tab.url,
        hasError = tab.error != null,
    )

internal fun BrowserSession.requestPopupForeground(tab: TabState): Boolean {
    tab.popupAsk = true
    tab.foregroundAfterLoad = true
    if (popupReady(tab)) {
        foregroundPopupTab(tab)
        return true
    }
    if (popupForegroundJobs[tab.id]?.isActive == true) return false
    popupForegroundJobs[tab.id] = scope.launch {
        runCatching { driverFor(tab).ensureViewport() }
        if (tab.pendingRestoreUrl != null) {
            runCatching { ensureTabLive(tab, agentDriven = false) }
        }
        val deadline = System.currentTimeMillis() +
            BrowserViewport.POPUP_FOREGROUND_WAIT_MS
        while (tabsMap[tab.id] === tab && tab.foregroundAfterLoad) {
            if (tab.url.isBlank()) {
                runCatching { drivers[tab.id]?.currentUrl() }
                    .getOrNull()?.takeIf { it.isNotBlank() }
                    ?.let { tab.url = it }
            }
            if (popupReady(tab) ||
                System.currentTimeMillis() >= deadline
            ) {
                foregroundPopupTab(tab)
                break
            }
            delay(100L)
        }
        popupForegroundJobs.remove(tab.id)
    }
    return false
}

internal fun BrowserSession.foregroundPopupTab(tab: TabState) {
    popupForegroundJobs.remove(tab.id)
    tab.popupAsk = false
    tab.foregroundAfterLoad = false
    tab.popupOpenedAtMs = null
    if (_popupBlockedCard.value?.tabId == tab.id) {
        _popupBlockedCard.value = null
    }
    scope.launch { activateTab(tab, agentDriven = false) }
    _webViewGeneration.value++
}

internal fun BrowserSession.refreshPopupCard(tab: TabState) {
    if (tab.foregroundAfterLoad && popupReady(tab)) {
        foregroundPopupTab(tab)
        return
    }
    val card = _popupBlockedCard.value ?: return
    if (card.tabId != tab.id) return
    _popupBlockedCard.value = card.copy(
        host = AddressInput.hostOf(tab.url).ifBlank { card.host },
        url = tab.url.ifBlank { card.url },
        loading = tab.loading,
    )
}

internal fun BrowserSession.persistSession() {
    val st = store ?: return
    st.saveSessionTabs(
        tabsMap.values.mapIndexed { index, tab ->
            PersistedTab(
                id = tab.id, url = tab.url, title = tab.title, mode = tab.mode,
                order = index, lastUsedAt = tab.lastUsedAt,
                desktopSite = tab.desktopSite, isActive = tab.id == viewedTabIdInternal,
                ownerConversationId = tab.ownerConversationId,
                stateBase64 = if (tab.mode == TabMode.INCOGNITO) null
                    else tab.encodedSavedState(),
                scrollX = if (tab.mode == TabMode.INCOGNITO) 0
                    else tab.savedState?.scrollX ?: 0,
                scrollY = if (tab.mode == TabMode.INCOGNITO) 0
                    else tab.savedState?.scrollY ?: 0,
                openerTabId = tab.openerTabId,
            )
        },
    )
}

internal fun BrowserSession.newTabId(): String = UUID.randomUUID().toString().take(8)

internal fun BrowserSession.viewedTab(): TabState? = viewedTabIdInternal?.let { tabsMap[it] }

internal fun BrowserSession.effectiveDesktopSite(tab: TabState): Boolean {
    val host = AddressInput.hostOf(tab.url)
    val settings = browserSettings()
    return if (tab.mode == TabMode.INCOGNITO) {
        tab.desktopSite
    } else if (host.isBlank()) {
        settings.desktopDefault
    } else {
        store?.desktopSiteForHost(host, settings.desktopDefault)
            ?: settings.desktopDefault
    }
}

fun BrowserSession.refreshViewedTabFromLive() {
    val tab = viewedTab() ?: return
    val driver = drivers[tab.id] as? WebViewDriver ?: return
    val live = driver.liveUrlTitle() ?: return
    var changed = false
    if (live.first.isNotBlank() && live.first != tab.url) {
        tab.url = live.first
        tab.title = live.second
        changed = true
    } else if (live.second != tab.title) {
        tab.title = live.second
        changed = true
    }
    val desktop = driver.desktopSite
    if (desktop != tab.desktopSite) {
        tab.desktopSite = desktop
        changed = true
    }
    if (changed) {
        updateTabsFlow()
        persistSession()
    }
}

internal fun BrowserSession.driverFor(tab: TabState): BrowserDriver =
    drivers.getOrPut(tab.id) {
        val profile = if (tab.mode == TabMode.INCOGNITO) incognitoProfile() else null
        profileDriverFactory?.invoke(profile) ?: driverFactory()
    }.also { driver ->
        driver.setMediaAutoplayPolicy(
            mediaAutoplayPolicy(tab.mode, browserSettings().videoAutoplay),
        )
        driver.setAgentWebSessionTouchLocked(
            tab.id == viewedTabIdInternal &&
                AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                    taskActive = _taskBrief.value != null,
                    ownership = _ownership.value,
                    viewedTabId = viewedTabIdInternal,
                    agentTabId = agentTabIdInternal,
                ),
        )
        if (driver is WebViewDriver) {
            val settings = browserSettings()
            if (driver.hasLiveWebView) {
                tab.desktopSite = driver.desktopSite
            } else {
                tab.desktopSite = effectiveDesktopSite(tab)
                driver.desktopSite = tab.desktopSite
            }
            driver.desktopSiteProvider = { host ->
                if (host.isBlank() || tab.mode == TabMode.INCOGNITO) {
                    null
                } else {
                    store?.desktopSiteForHost(
                        host, browserSettings().desktopDefault,
                    )
                }
            }
            driver.userAgentChoice = settings.userAgent
            driver.textZoom = settings.textZoom
            driver.blockThirdPartyCookies = settings.blockThirdPartyCookies
            driver.privacyMode = settings.privacyMode
            driver.passwordOfferEnabled =
                settings.offerToSavePasswords
            driver.passwordAutofillEnabled = settings.passwordAutofill
            driver.onPasswordMessage = { json, token, scheme, host, port ->
                onPasswordPageMessage(tab, json, token, scheme, host, port)
            }
            driver.applyPasswordCapture()
            driver.strictWhitelistProvider = {
                store?.strictWhitelistHosts() ?: emptySet()
            }
            driver.blockPopups = settings.blockPopups
            driver.typingSimulationEnabled = settings.typingSimulationEnabled
            driver.autoTypingGapSpeedMultiplier = settings.autoTypingGapSpeedMultiplier
            driver.autoTypingHesitationSpeedMultiplier =
                settings.autoTypingHesitationSpeedMultiplier
            driver.applyPageConvenienceSettings(settings)
            driver.onAgentTap = { x, y ->
                _agentTapIndicator.value =
                    AgentTapIndicator(tab.id, x, y, ++agentTapSeq, System.currentTimeMillis())
            }
            driver.adBlockAllowlistProvider = { adBlockAllowlist() }
            driver.popupAllowlistProvider = { popupAllowedHostsFor(tab.mode) }
            driver.onCreatePopupTab = { userGesture, agentGesture ->
                createPopupTab(tab, userGesture, agentGesture)
            }
            driver.redirectGate = { url -> shouldHoldRedirect(tab, url) }
            driver.onRedirectHeld = { url -> onRedirectHeld(tab, url) }
            driver.tabUnderHandler = { attempt ->
                onTabUnderAttempt(tab, attempt)
            }
            driver.onSendSelectedText = { text ->
                if (text.isNotBlank()) _selectedTextForAi.value = text
            }
            driver.onEvent = { event -> onDriverEvent(tab.id, event) }
            driver.onPermissionAsk = { ask -> onPermissionAsk(tab, ask) }
            driver.onGeolocationAsk = { ask -> onGeolocationAsk(tab, ask) }
            driver.onSafeBrowsingAsk = { ask ->
                ask.tabId = tab.id
                safeBrowsingQueue.addLast(ask)
                publishDialogHeads()
            }
            driver.onFileChooserAsk = { ask ->
                ask.tabId = tab.id
                if (tab.mode == TabMode.AI_COLLAB) {
                    ask.result(null)
                    capturePendingUpload(tab, ask)
                    appendNotice(
                        "The page asked for a file. Call web_upload with a " +
                            "path inside your playground: with no ref it " +
                            "attaches to the upload input just clicked when " +
                            "that input could be identified; on a page with " +
                            "several file inputs, pass the ref of the file " +
                            "input you want. Files outside the playground " +
                            "cannot be uploaded.",
                    )
                } else {
                    enqueueFileChooserAsk(ask)
                }
            }
            driver.onJsDialogAsk = { ask -> ask.tabId = tab.id; enqueueJsDialogAsk(ask) }
            driver.onConsoleMessage = { level, message, source, line ->
                onPageConsole(tab, level, message, source, line)
            }
            driver.onMediaPlaybackSignal = { playing ->
                onMediaPlaybackSignal(tab, playing)
            }
            driver.autoRunProvider = { earlyAutoRunRegistrations(tab.mode) }
            driver.onAutoRunReport = { json, originHost ->
                onAutoRunReport(tab, json, originHost)
            }
            driver.applyAutoRunScripts()
        }
    }

internal fun BrowserSession.tabProtectReason(tab: TabState): TabProtectReason? {
    val driver = drivers[tab.id]
    return when {
        tab.id == viewedTabIdInternal || tab.id == previewTabId ->
            TabProtectReason.VIEWED
        tab.id == fullscreenTabId -> TabProtectReason.FULLSCREEN
        _motionRecording.value?.tabId == tab.id -> TabProtectReason.RECORDING
        driver?.mediaKeepAlive == true ||
            backgroundMedia?.playingTabIds()?.contains(tab.id) == true ->
            TabProtectReason.MEDIA_PLAYING
        tab.id == agentTabIdInternal && (
            _taskBrief.value != null ||
                _ownership.value == BrowserOwnership.AgentDriving ||
                _ownership.value == BrowserOwnership.CheckingChanges ||
                passwordController.hasBoxOrPending(tab.id) ||
                _pendingScriptApproval.value != null ||
                _pendingSiteApproval.value != null ||
                _pendingSensitiveApproval.value != null ||
                _pendingUserScriptApproval.value != null ||
                _pendingOnboarding.value != null ||
                _pendingLoginOffer.value != null
            ) -> TabProtectReason.AGENT_TASK
        passwordController.hasBoxOrPending(tab.id) ||
            jsDialogQueue.any { it.tabId == tab.id } ||
            permissionQueue.any { it.tabId == tab.id } ||
            geolocationQueue.any { it.tabId == tab.id } ||
            fileChooserQueue.any { it.tabId == tab.id } ->
            TabProtectReason.PENDING_ASK
        downloadTabIds.values.contains(tab.id) -> TabProtectReason.TRANSFER
        driver?.virtualHostedNow == true -> TabProtectReason.VIRTUAL_SCREEN
        tab.loading -> TabProtectReason.LOADING
        tab.popupOpenedAtMs != null -> TabProtectReason.POPUP_WATCH
        else -> null
    }
}

internal fun BrowserSession.scheduleDiscardPass() {
    scope.launch {
        discardMutex.withLock { discardTabsOverLimit() }
    }
}

internal suspend fun BrowserSession.discardTabsOverLimit() {
    val candidates = tabsMap.values.map { tab ->
        TabDiscardCandidate(
            id = tab.id,
            lastUsedAt = tab.lastUsedAt,
            hasLiveWebView = !tab.discarded &&
                drivers[tab.id]?.hasLiveWebView == true,
            protectReason = tabProtectReason(tab),
        )
    }
    for (id in TabDiscardPolicy.selectToDiscard(candidates)) {
        val tab = tabsMap[id] ?: continue
        if (tabProtectReason(tab) != null) continue
        discardTab(tab)
    }
}

internal suspend fun BrowserSession.discardTab(tab: TabState) {
    val driver = drivers[tab.id] ?: return
    val saved = runCatching { driver.saveTabState(includeForm = true) }
        .getOrNull()
    if (saved != null) {
        val previous = tab.savedState
        tab.savedState = if (saved.stateBytes == null &&
            previous?.stateBytes != null && previous.url == saved.url
        ) {
            SavedTabState(
                previous.stateBytes, saved.scrollX, saved.scrollY,
                saved.formJson, saved.url,
            )
        } else {
            saved
        }
    }
    drivers.remove(tab.id)
    backgroundMedia?.onTabClosed(tab.id)
    runCatching { driver.destroy() }
    tab.discarded = true
    tab.loading = false
    tab.refMap.reset()
    tab.lastEntries = emptyList()
    tab.lastSnapshotText = null
    tab.lastDeliveredSnapshotText = null
    auditLog.log(
        sessionId, "tab_discarded",
        mapOf(
            "mode" to tab.mode.name,
            "host" to AddressInput.hostOf(tab.url),
            "stateBytes" to (tab.savedState?.stateBytes?.size ?: 0).toString(),
        ),
    )
    updateTabsFlow()
    persistSession()
}

internal suspend fun BrowserSession.ensureTabLive(
    tab: TabState,
    agentDriven: Boolean,
    timeoutMs: Long = ACTION_TIMEOUT_MS,
): BrowserDriver {
    if (!tab.discarded && tab.pendingRestoreUrl == null) return driverFor(tab)
    return discardMutex.withLock {
        if (!tab.discarded && tab.pendingRestoreUrl == null) {
            return@withLock driverFor(tab)
        }
        val wasDiscarded = tab.discarded
        val url = tab.pendingRestoreUrl ?: tab.url
        val state = tab.savedState
        tab.discarded = false
        tab.pendingRestoreUrl = null
        val driver = driverFor(tab)
        if (url.isBlank() || url == "about:blank") {
            updateTabsFlow()
            return@withLock driver
        }
        tab.loading = true
        updateTabsFlow()
        var fallbackCause: String? = null
        val stateUsable = state != null && state.hasStateBytes &&
            (state.url.isBlank() ||
                AddressInput.hostOf(state.url) == AddressInput.hostOf(url))
        if (stateUsable) {
            val outcome = withTimeoutOrNull(timeoutMs) {
                runCatching { driver.restoreTabState(state!!) }
                    .getOrElse {
                        TabRestoreOutcome(
                            false,
                            it.message ?: it.javaClass.simpleName,
                        )
                    }
            }
            if (outcome?.restored == true) {
                tab.url = runCatching { driver.currentUrl() }
                    .getOrDefault(tab.url)
                tab.title = runCatching { driver.currentTitle() }
                    .getOrDefault(tab.title)
                tab.loading = false
                tab.savedState = tab.savedState?.withoutForm()
                auditLog.log(
                    sessionId, "tab_restored",
                    mapOf(
                        "mode" to tab.mode.name,
                        "host" to AddressInput.hostOf(tab.url),
                        "discarded" to wasDiscarded.toString(),
                    ),
                )
                updateTabsFlow()
                persistSession()
                return@withLock driver
            }
            fallbackCause = outcome?.cause
                ?: "the saved history state did not finish restoring in time"
        } else if (state != null && state.hasStateBytes) {
            fallbackCause = "the saved history state belonged to a different site"
        }
        if (state != null) driver.applyRestoredScrollAndForm(state)
        val loaded = withTimeoutOrNull(timeoutMs) {
            runCatching { driver.loadUrl(url) }.getOrNull()
        }
        tab.loading = loaded == null
        tab.savedState = tab.savedState?.withoutForm()
        tab.url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
        tab.title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
        if (fallbackCause != null) {
            auditLog.log(
                sessionId, "tab_restore_fallback",
                mapOf(
                    "mode" to tab.mode.name,
                    "host" to AddressInput.hostOf(url),
                    "cause" to fallbackCause,
                ),
            )
            val message = "The tab's saved history could not be restored " +
                "($fallbackCause), so the page was loaded fresh."
            if (agentDriven) appendNotice(message)
            else _notice.value = BrowserNotice(message)
        }
        updateTabsFlow()
        persistSession()
        driver
    }
}

internal fun BrowserSession.captureStateForPersistence(tab: TabState, force: Boolean = false) {
    if (tab.mode == TabMode.INCOGNITO || tab.discarded) return
    if (!tab.url.startsWith("http://") && !tab.url.startsWith("https://")) return
    val driver = drivers[tab.id] ?: return
    if (!driver.hasLiveWebView || tab.stateCaptureInFlight) return
    val now = System.currentTimeMillis()
    if (!force && now - tab.lastStateCaptureAt < STATE_CAPTURE_MIN_INTERVAL_MS) {
        return
    }
    tab.stateCaptureInFlight = true
    tab.lastStateCaptureAt = now
    val urlAtCapture = tab.url
    scope.launch {
        try {
            val saved = runCatching { driver.saveTabState(includeForm = false) }
                .getOrNull() ?: return@launch
            if (tabsMap[tab.id] !== tab || tab.discarded) return@launch
            if (AddressInput.hostOf(tab.url) != AddressInput.hostOf(urlAtCapture)) {
                return@launch
            }
            val previous = tab.savedState
            tab.savedState = SavedTabState(
                stateBytes = saved.stateBytes ?: previous?.stateBytes
                    ?.takeIf { previous.url == saved.url },
                scrollX = saved.scrollX,
                scrollY = saved.scrollY,
                formJson = previous?.formJson?.takeIf { previous.url == saved.url },
                url = saved.url,
            )
            persistSession()
        } finally {
            tab.stateCaptureInFlight = false
        }
    }
}

internal fun BrowserSession.incognitoProfile(): String =
    incognitoProfileName ?: ("tov_incognito_" + UUID.randomUUID().toString().take(12)).also {
        incognitoProfileName = it
        store?.addOrphanIncognitoProfile(it)
    }

internal fun BrowserSession.wipeIncognitoIfUnused() {
    if (tabsMap.values.any { it.mode == TabMode.INCOGNITO }) return
    if (downloadCookieProfiles.values.contains(DownloadCookieProfile.INCOGNITO)) {
        return
    }
    val name = incognitoProfileName ?: return
    incognitoProfileName = null
    if (IncognitoProfiles.deleteProfile(name)) {
        store?.removeOrphanIncognitoProfile(name)
    }
}

internal fun BrowserSession.profileKey(tab: TabState): String =
    if (tab.mode == TabMode.INCOGNITO) "incognito" else "normal"

internal fun BrowserSession.toInfo(tab: TabState): TabInfo = with(tab) { TabInfo(
    id = id, url = url, title = title, isActive = id == viewedTabIdInternal,
    mode = mode, loading = loading, progress = progress,
    canGoBack = canGoBack, canGoForward = canGoForward, error = error,
    desktopSite = desktopSite,
    isAgentActive = id == agentTabIdInternal,
    discarded = discarded,
    openerTabId = openerTabId,
) }

internal fun BrowserSession.updateTabsFlow() {
    syncLiveTaskTab()
    syncBrowserPreviewFromTabs()
    _tabs.value = tabsMap.values.map { toInfo(it) }
    _activeTabId.value = viewedTabIdInternal
    _agentTabId.value = agentTabIdInternal
    _taskActive.value = _taskBrief.value != null
    _takeoverActiveFlow.value = takeoverActive
    syncAgentWebSessionTouchLock()
}

internal fun BrowserSession.setAgentTab(tab: TabState?) {
    if (tab?.id != pendingUploadTabId) clearPendingUpload()
    agentTabIdInternal = tab?.takeIf { isAgentVisible(it) }?.id
    tab?.lastUsedAt = System.currentTimeMillis()
    updateTabsFlow()
}

internal fun BrowserSession.showNewAgentTab(tab: TabState) {
    setAgentTab(tab)
    viewedTabIdInternal = tab.id
    tab.lastUsedAt = System.currentTimeMillis()
    _webViewGeneration.value++
    updateTabsFlow()
}

fun BrowserSession.agentTabs(): List<TabInfo> =
    tabsMap.values.filter { isAgentVisible(it) }.map { toInfo(it) }

internal fun BrowserSession.isAgentVisible(tab: TabState): Boolean =
    tab.mode == TabMode.AI_COLLAB

internal fun BrowserSession.agentTab(): TabState? =
    agentTabIdInternal?.let { tabsMap[it] }?.takeIf { isAgentVisible(it) }
        ?: tabsMap.values.filter { isAgentVisible(it) }
            .maxByOrNull { it.lastUsedAt }
            ?.also { agentTabIdInternal = it.id }

fun BrowserSession.browserGlance(): String = com.example.byokchat.tools.BrowserGlance.render(
    agentTabs().map { Triple(it.id, it.url, it.title) },
    agentTab()?.id,
)

fun BrowserSession.isViewedWebViewVirtualHosted(): Boolean {
    val tab = viewedTab() ?: return false
    return drivers[tab.id]?.virtualHostedNow == true
}

fun BrowserSession.reclaimViewedWebView() {
    val tab = viewedTab() ?: return
    runCatching { drivers[tab.id]?.releaseVirtualScreen() }
    runCatching { (drivers[tab.id] as? WebViewDriver)?.prepareReclaimFromPark() }
}

fun BrowserSession.isWebViewLive(view: android.webkit.WebView): Boolean =
    drivers.values.filterIsInstance<WebViewDriver>()
        .any { it.webViewOrNull() === view }

fun BrowserSession.isWebViewVirtualHosted(view: android.webkit.WebView): Boolean =
    drivers.values.filterIsInstance<WebViewDriver>()
        .firstOrNull { it.webViewOrNull() === view }
        ?.virtualHostedNow == true

fun BrowserSession.isWebViewParkedForPlayback(view: android.webkit.WebView): Boolean =
    drivers.values.filterIsInstance<WebViewDriver>()
        .firstOrNull { it.webViewOrNull() === view }
        ?.parkedForPlayback == true

fun BrowserSession.parkWebViewForPlayback(view: android.webkit.WebView) {
    val driver = drivers.values.filterIsInstance<WebViewDriver>()
        .firstOrNull { it.webViewOrNull() === view } ?: return
    runCatching { driver.parkForPlayback(view, fromRelease = true) }
}

suspend fun BrowserSession.activeWebView(): WebView? {
    val tab = viewedTab() ?: return null
    reclaimViewedWebView()
    val driver = driverFor(tab)
    val wv = if (driver is WebViewDriver) driver.ensureCreated() else null
    if (tab.discarded || tab.pendingRestoreUrl != null) {
        scope.launch {
            runCatching { ensureTabLive(tab, agentDriven = false) }
        }
    }
    return wv
}

suspend fun BrowserSession.evaluateForUi(js: String): String {
    val tab = viewedTab() ?: return "null"
    return runCatching { unquoteJsResult(driverFor(tab).evaluateJs(js)) }.getOrDefault("null")
}

suspend fun BrowserSession.evaluateForUi(js: String, tabId: String?): String {
    val tab = tabId?.let { tabsMap[it] } ?: viewedTab() ?: return "null"
    return runCatching { unquoteJsResult(driverFor(tab).evaluateJs(js)) }.getOrDefault("null")
}

suspend fun BrowserSession.newTab(url: String? = null): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    return openTab(mode = TabMode.AI_COLLAB, url = url, agentDriven = true, activate = true)
}

suspend fun BrowserSession.openUserTab(
    mode: TabMode = TabMode.USER,
    url: String? = null,
    openerTabId: String? = null,
): BrowserSnapshot {
    if (mode == TabMode.INCOGNITO && !incognitoSupported) {
        return errorSnapshot(
            "Incognito is not available on this device's WebView, so it is not offered rather than faked.",
        )
    }
    return openTab(
        mode = mode, url = url, agentDriven = false,
        activate = true, openerTabId = openerTabId,
    )
}

internal fun BrowserSession.createPopupTab(source: TabState, userGesture: Boolean, agentGesture: Boolean): WebView? {
    val tab = TabState(newTabId(), source.mode)
    tab.ownerConversationId = source.ownerConversationId
    tab.desktopSite = browserSettings().desktopDefault
    tab.openerTabId = source.id
    tab.loading = true
    tab.popupOpenedAtMs = System.currentTimeMillis()
    tabsMap[tab.id] = tab
    val foreground = BrowserViewport.popupForeground(userGesture, agentGesture)
    val alwaysAllowed = !agentGesture &&
        isPopupAllowed(AddressInput.hostOf(source.url), source.mode)
    if (alwaysAllowed && userGesture) {
        requestPopupForeground(tab)
    } else if (foreground) {
        tab.popupAsk = true
        _popupBlockedCard.value = PopupBlockedCard(
            host = AddressInput.hostOf(source.url),
            url = "",
            mode = source.mode,
            sourceHost = AddressInput.hostOf(source.url),
            tabId = tab.id,
            loading = true,
            openerTabId = source.id,
        )
    } else {
        popupEvents.enqueue(
            PopupEvent(opened = true, url = "", tabId = tab.id),
        )
        _notice.value = BrowserNotice("A new tab opened in the background.", actionLabel = "Open", tabId = tab.id)
        if (!alwaysAllowed) watchPopupTab(tab.id)
    }
    updateTabsFlow()
    persistSession()
    scheduleDiscardPass()
    auditLog.log(sessionId, "new_tab", mapOf("mode" to tab.mode.name, "popup" to "true"))
    return driverFor(tab).popupWebView()
}

internal fun BrowserSession.createBackgroundTab(
    mode: TabMode,
    url: String,
    ownerConversationId: String? = null,
    watchPopup: Boolean = true,
    openerTabId: String? = null,
): String {
    val tab = TabState(newTabId(), mode)
    tab.ownerConversationId = ownerConversationId
    tab.openerTabId = OpenerPolicy.validOpener(
        openerTabId, tab.id, tabsMap.keys.toSet(),
    )
    tab.desktopSite = browserSettings().desktopDefault
    tab.url = url
    tab.pendingRestoreUrl = url
    tab.popupOpenedAtMs = System.currentTimeMillis()
    tab.redirects.record(url)
    tabsMap[tab.id] = tab
    updateTabsFlow()
    persistSession()
    auditLog.log(sessionId, "new_tab", mapOf("mode" to mode.name))
    if (watchPopup) watchPopupTab(tab.id)
    return tab.id
}

internal fun BrowserSession.watchPopupTab(tabId: String) {
    scope.launch {
        val deadline = System.currentTimeMillis() + POPUP_WATCH_MS
        while (System.currentTimeMillis() < deadline) {
            delay(POPUP_WATCH_POLL_MS)
            val tab = tabsMap[tabId] ?: return@launch
            val openedAt = tab.popupOpenedAtMs ?: return@launch
            if (tabId == viewedTabIdInternal || tabId == agentTabIdInternal) return@launch
            val close = RedirectVerdict.shouldClosePopupTab(
                isPopupTab = true,
                isActiveTab = false,
                openedAtMs = openedAt,
                nowMs = System.currentTimeMillis(),
                loading = tab.loading,
                tracker = tab.redirects,
            )
            if (close) {
                val lastUrl = tab.url
                closeTabInternal(tabId, agentDriven = false)
                popupEvents.enqueue(
                    PopupEvent(opened = false, url = lastUrl, closedRedirecting = true),
                )
                _notice.value =
                    BrowserNotice("Closed a background tab that kept redirecting.")
                return@launch
            }
        }
    }
}

internal suspend fun BrowserSession.handleUnsettled(tab: TabState, settle: SettleOutcome) {
    val report = RedirectVerdict.mainTabReport(tab.redirects, settle.settled)
        ?: return
    runCatching { drivers[tab.id]?.stopLoading() }
    tab.loading = false
    tab.pendingRedirectLine = report
}

suspend fun BrowserSession.openTab(
    mode: TabMode,
    url: String?,
    agentDriven: Boolean,
    activate: Boolean,
    openerTabId: String? = null,
    ownerConversationId: String? = null,
): BrowserSnapshot {
    val tab = TabState(newTabId(), mode)
    tab.openerTabId = OpenerPolicy.validOpener(
        openerTabId, tab.id, tabsMap.keys.toSet(),
    )
    if (ownerConversationId != null) {
        tab.ownerConversationId = ownerConversationId
    }
    if (mode == TabMode.AI_COLLAB && agentDriven) {
        tab.ownerConversationId = currentConversationId
    }
    tab.desktopSite = browserSettings().desktopDefault
    tabsMap[tab.id] = tab
    if (activate) {
        if (agentDriven) showNewAgentTab(tab) else viewedTabIdInternal = tab.id
        tab.lastUsedAt = System.currentTimeMillis()
    }
    updateTabsFlow()
    persistSession()
    scheduleDiscardPass()
    auditLog.log(sessionId, "new_tab", mapOf("mode" to mode.name))
    if (url.isNullOrBlank()) {
        val home = if (!agentDriven) browserSettings().homePage else ""
        if (home.isBlank()) {
            if (!agentDriven) return BrowserSnapshot("", "", "", false, null, tabs.value)
            return BrowserSnapshot(
                "", "", "Blank AI tab.", false, null, tabs.value,
                stateLine = "state: blank AI tab, no page open yet · presentation: offscreen layout",
                note = listOfNotNull(
                    consumeNotice(),
                    "A new blank AI tab was created. Next step: web_url action 'current_tab' to open a page.",
                ).joinToString("\n"),
                tabId = tab.id,
            )
        }
        return navigate(home, agentDriven = false)
    }
    if (agentDriven) appendNotice("A new AI tab was created for this task.")
    if (!activate) {
        tab.url = url
        tab.pendingRestoreUrl = url
        updateTabsFlow()
        persistSession()
        return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
    }
    return navigate(url, agentDriven = agentDriven)
}

suspend fun BrowserSession.listTabs(): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    val active = agentTab()
    return BrowserSnapshot(
        active?.url ?: "", active?.title ?: "", "", false, null, tabs.value,
        stateLine = if (agentTabs().isEmpty()) "state: no AI tab open"
        else "state: ${agentTabs().size} AI tab(s) open",
        note = consumeNotice(),
        tabId = active?.id,
        includeTabs = true,
    )
}

suspend fun BrowserSession.switchTab(id: String): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    val tab = tabsMap[id] ?: return errorSnapshot(
        "No AI tab with id $id. Call web_tab action 'list' to see the AI tabs and their ids.",
    )
    if (!isAgentVisible(tab)) {
        return errorSnapshot(
            "That tab is not shared with the AI (it is the user's own tab). " +
                "Use web_tab action 'list' to see the AI tabs you can switch to.",
        )
    }
    ensureAgentTask(createTabIfMissing = false)
    val host = hostOf(tab.url)
    if (host.isNotBlank()) {
        val access = ensureSiteAccess(
            host,
            objectDetail = "Tab: ${tab.title.ifBlank { host }}",
        )
        if (!access.isApproved) {
            return errorSnapshot(
                access.resultText() ?: siteDeniedMessage(host),
            )
        }
    }
    return activateTab(tab, agentDriven = true)
}

suspend fun BrowserSession.switchTabByUser(id: String): BrowserSnapshot {
    val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
    return activateTab(tab, agentDriven = false)
}

internal suspend fun BrowserSession.activateTab(tab: TabState, agentDriven: Boolean): BrowserSnapshot {
    if (!agentDriven && tab.id != viewedTabIdInternal &&
        (fullscreenTabId != null || _rotationImmersiveTabId.value != null)
    ) {
        exitFullscreen()
    }
    tab.popupOpenedAtMs = null
    tab.redirects.reset()
    val leaving = if (agentDriven) agentTab() else viewedTab()
    if (leaving != null && leaving.id != tab.id) {
        captureStateForPersistence(leaving, force = true)
    }
    if (agentDriven) setAgentTab(tab) else viewedTabIdInternal = tab.id
    tab.lastUsedAt = System.currentTimeMillis()
    updateTabsFlow()
    persistSession()
    auditLog.log(sessionId, "switch_tab", mapOf("tab" to tab.id))
    val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
    var stillLoading = false
    if (tab.discarded || tab.pendingRestoreUrl != null) {
        ensureTabLive(
            tab, agentDriven = agentDriven,
            timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
        )
        stillLoading = tab.loading
        recordHistory(tab)
        updateTabsFlow()
        persistSession()
    }
    scheduleDiscardPass()
    if (!agentDriven) {
        return BrowserSnapshot(tab.url, tab.title, "", false, tab.error, tabs.value)
    }
    val settle = if (stillLoading) {
        SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
    } else {
        awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
    }
    handleUnsettled(tab, settle)
    tab.loading = !settle.settled && settle.pageState?.loaded != true
    updateTabsFlow()
    return scanCurrentTab(null, settle = settle)
}

suspend fun BrowserSession.closeTab(id: String): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    val tab = tabsMap[id] ?: return errorSnapshot(
        "No AI tab with id $id. Call web_tab action 'list' to see the AI tabs and their ids.",
    )
    if (!isAgentVisible(tab)) {
        return errorSnapshot(
            "That tab is not shared with the AI (it is the user's own tab), so it " +
                "cannot be closed. Use web_tab action 'list' to see the AI tabs.",
        )
    }
    val host = hostOf(tab.url)
    if (host.isNotBlank()) {
        val gate = gateSiteAction(
            host = host,
            action = SiteAction.CLOSE_TAB,
            actionLabel = "Close tab \"${tab.title.ifBlank { host }}\"",
            objectDetail = "Tab: ${tab.title.ifBlank { host }}" +
                "\nSite: $host",
            consequence = "This AI tab is closed. The page " +
                "itself is not changed.",
        )
        if (!gate.outcome.isApproved) {
            return errorSnapshot(
                gate.outcome.resultText()
                    ?: "The tab was not closed.",
            )
        }
    }
    return closeTabInternal(id, agentDriven = true)
}

suspend fun BrowserSession.closeTabByUser(id: String): BrowserSnapshot {
    val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
    if (!gateLiveTabTakeaway(id, LiveTabTakeawayKind.CLOSE_TAB)) {
        return BrowserSnapshot(
            tab.url, tab.title, "", false, null, tabs.value,
            tabId = tab.id,
        )
    }
    return closeTabInternal(id, agentDriven = false)
}

internal suspend fun BrowserSession.closeTabInternal(
    id: String,
    agentDriven: Boolean,
    preferredNextId: String? = null,
): BrowserSnapshot {
    val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
    if (fullscreenTabId == id || _rotationImmersiveTabId.value == id) {
        exitFullscreen()
    }
    if (tab.mode != TabMode.INCOGNITO && tab.url.isNotBlank()) {
        closedTabs.addLast(
            PersistedTab(
                tab.id, tab.url, tab.title, tab.mode, 0,
                tab.lastUsedAt, tab.desktopSite,
                ownerConversationId = tab.ownerConversationId,
                openerTabId = tab.openerTabId,
            ),
        )
        while (closedTabs.size > 10) closedTabs.removeFirst()
    }
    val wasActive = id == viewedTabIdInternal
    val ids = tabsMap.keys.toList()
    tabsMap.remove(id)
    clearPendingUpload(id)
    passwordController.removeTab(id)
    tabUnderGates.remove(id)
    backgroundMedia?.onTabClosed(id)
    runCatching { drivers.remove(id)?.destroy() }
    if (tabsMap.isEmpty()) {
        val fresh = TabState(newTabId())
        tabsMap[fresh.id] = fresh
        viewedTabIdInternal = fresh.id
    } else if (wasActive) {
        viewedTabIdInternal = TabGridPolicy.viewedAfterClose(
            ids, id, preferredNextId,
        ) ?: tabsMap.keys.first()
    }
    if (agentTabIdInternal == id) {
        agentTabIdInternal = tabsMap.values.filter { isAgentVisible(it) }
            .maxByOrNull { it.lastUsedAt }?.id
    }
    tab.savedState = null
    wipeIncognitoIfUnused()
    updateTabsFlow()
    persistSession()
    scheduleDiscardPass()
    auditLog.log(sessionId, "close_tab", mapOf("tab" to id))
    if (agentDriven) {
        if (agentTabIdInternal == id) agentTabIdInternal = null
        val nextAi = tabsMap.values.filter { isAgentVisible(it) }
            .maxByOrNull { it.lastUsedAt }
            ?: return BrowserSnapshot(
                "", "", "", true, null, tabs.value,
                stateLine = "state: no AI tab open · presentation: not shared",
                note = "Closed the last AI tab. No AI tab is open now; " +
                    "open a new tab or navigate to continue. The user's own tabs are never read.",
                includeTabs = true,
            )
        setAgentTab(nextAi)
        if (nextAi.pendingRestoreUrl != null) return activateTab(nextAi, agentDriven = true)
        val settle = settleForRead(nextAi)
        return scanCurrentTab(null, settle = settle)
    }
    val active = viewedTab()
    if (active != null && active.pendingRestoreUrl != null) {
        return activateTab(active, agentDriven)
    }
    return BrowserSnapshot(
        active?.url ?: "", active?.title ?: "", "", false, null, tabs.value,
        tabId = active?.id,
    )
}

fun BrowserSession.hasClosedTab(): Boolean = closedTabs.isNotEmpty()

fun BrowserSession.lastClosedTab(): PersistedTab? = closedTabs.lastOrNull()

suspend fun BrowserSession.reopenClosedTab(activate: Boolean = true): BrowserSnapshot {
    val closed = closedTabs.removeLastOrNull()
        ?: return errorSnapshot("No recently closed tab.")
    return openTab(
        mode = closed.mode, url = closed.url, agentDriven = false,
        activate = activate, openerTabId = closed.openerTabId,
        ownerConversationId = closed.ownerConversationId,
    )
}

suspend fun BrowserSession.systemBack(): SystemBackAction {
    val tab = viewedTab()
        ?: return SystemBackAction.GO_TO_CHAT
    val agentDrivingWeb = AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
        taskActive = _taskBrief.value != null,
        ownership = _ownership.value,
        viewedTabId = tab.id,
        agentTabId = agentTabIdInternal,
    )
    val driver = drivers[tab.id]
    val canGoBack = if (driver != null) {
        driverCanGoBack(driver)
    } else {
        tab.canGoBack
    }
    val opener = tab.openerTabId?.let { tabsMap[it] }
        ?.takeIf { it.id != tab.id }
    return when (
        SystemBackPolicy.decide(canGoBack, opener != null, agentDrivingWeb)
    ) {
        SystemBackAction.HISTORY_BACK -> {
            back(agentDriven = false)
            SystemBackAction.HISTORY_BACK
        }
        SystemBackAction.CLOSE_TO_OPENER -> {
            if (!gateLiveTabTakeaway(
                    tab.id, LiveTabTakeawayKind.CLOSE_TAB,
                )
            ) {
                return SystemBackAction.KEPT_LIVE_TAB
            }
            closeTabInternal(
                tab.id, agentDriven = false,
                preferredNextId = opener?.id,
            )
            val next = viewedTab()
            if (next != null &&
                (next.discarded || next.pendingRestoreUrl != null)
            ) {
                activateTab(next, agentDriven = false)
            }
            _webViewGeneration.value++
            SystemBackAction.CLOSE_TO_OPENER
        }
        SystemBackAction.GO_TO_CHAT -> SystemBackAction.GO_TO_CHAT
        SystemBackAction.BLOCKED_AGENT_DRIVING ->
            SystemBackAction.BLOCKED_AGENT_DRIVING
        SystemBackAction.KEPT_LIVE_TAB -> SystemBackAction.KEPT_LIVE_TAB
    }
}

fun BrowserSession.tabFavicon(id: String): android.graphics.Bitmap? {
    val tab = tabsMap[id] ?: return null
    val driver = drivers[id] as? WebViewDriver ?: return null
    val host = HostFamily.bare(AddressInput.hostOf(tab.url))
    if (host.isBlank() || HostFamily.bare(driver.faviconHost) != host) {
        return null
    }
    return driver.favicon
}

fun BrowserSession.captureViewedFavicon() {
    val tab = viewedTab() ?: return
    if (tab.mode == TabMode.INCOGNITO) return
    val host = AddressInput.hostOf(tab.url)
    if (host.isBlank()) return
    val driver = drivers[tab.id] as? WebViewDriver ?: return
    if (HostFamily.bare(driver.faviconHost) != HostFamily.bare(host)) return
    val icon = driver.favicon ?: return
    val scaled = if (icon.width > 64 || icon.height > 64) {
        runCatching {
            android.graphics.Bitmap.createScaledBitmap(icon, 64, 64, true)
        }.getOrNull() ?: icon
    } else {
        icon
    }
    val out = java.io.ByteArrayOutputStream()
    val ok = runCatching {
        scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    }.getOrDefault(false)
    if (!ok || out.size() == 0) return
    store?.saveFavicon(host, out.toByteArray())
}

suspend fun BrowserSession.setTabMode(id: String, mode: TabMode): BrowserSnapshot {
    val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
    if (tab.mode == mode) return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
    if (mode == TabMode.INCOGNITO && !incognitoSupported) {
        return errorSnapshot(
            "Incognito is not available on this device's WebView, so it is not offered rather than faked.",
        )
    }
    if (mode != TabMode.AI_COLLAB &&
        !gateLiveTabTakeaway(id, LiveTabTakeawayKind.CHANGE_MODE)
    ) {
        return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
    }
    val profileChanges = (tab.mode == TabMode.INCOGNITO) != (mode == TabMode.INCOGNITO)
    tab.mode = mode
    if (mode != TabMode.AI_COLLAB) {
        tab.ownerConversationId = null
        if (agentTabIdInternal == id) {
            agentTabIdInternal = tabsMap.values.filter { isAgentVisible(it) }
                .maxByOrNull { it.lastUsedAt }?.id
        }
    } else if (agentTabIdInternal == null) {
        agentTabIdInternal = id
    }
    drivers[id]?.setMediaAutoplayPolicy(
        mediaAutoplayPolicy(mode, browserSettings().videoAutoplay),
    )
    if (profileChanges) {
        val url = tab.url
        tab.savedState = null
        tab.discarded = false
        backgroundMedia?.onTabClosed(id)
        runCatching { drivers.remove(id)?.destroy() }
        _webViewGeneration.value++
        tab.refMap.reset()
        tab.lastEntries = emptyList()
        tab.lastSnapshotText = null
        tab.lastDeliveredSnapshotText = null
        wipeIncognitoIfUnused()
        updateTabsFlow()
        persistSession()
        if (id == viewedTabIdInternal && url.isNotBlank() && url != "about:blank") {
            return navigate(url, agentDriven = false)
        }
        tab.pendingRestoreUrl = url.takeIf { it.isNotBlank() }
    }
    updateTabsFlow()
    persistSession()
    auditLog.log(sessionId, "tab_mode", mapOf("tab" to id, "mode" to mode.name))
    return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
}

suspend fun BrowserSession.setDesktopSite(id: String, enabled: Boolean): BrowserSnapshot {
    val tab = tabsMap[id] ?: return errorSnapshot("No tab with id $id.")
    val host = AddressInput.hostOf(tab.url)
    if (host.isNotBlank() && tab.mode != TabMode.INCOGNITO) {
        store?.setDesktopSiteForHost(host, enabled)
    }
    tab.desktopSite = enabled
    (drivers[id] as? WebViewDriver)?.let { driver ->
        driver.desktopSite = enabled
        driver.applyDisplaySettings()
    }
    persistSession()
    updateTabsFlow()
    return reload(agentDriven = false)
}
