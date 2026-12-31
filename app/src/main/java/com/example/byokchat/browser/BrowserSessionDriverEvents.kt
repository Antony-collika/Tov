package com.example.byokchat.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


fun BrowserSession.agentLogEntries(limit: Int = 200) = auditLog.readRecent(limit)

fun BrowserSession.agentLogBytes(): Long = auditLog.totalBytes()

fun BrowserSession.clearAgentLog() = auditLog.clearAll()

fun BrowserSession.pageLogText(): String {
    flushConsoleBatch()
    return pageLog.text()
}

internal fun BrowserSession.flushConsoleBatch() {
    val batch = consoleBatcher.drain()
    if (batch.isEmpty()) return
    val id = sessionId
    scope.launch(Dispatchers.IO) {
        batch.forEach { auditLog.log(id, "console", it) }
    }
}

internal fun BrowserSession.scheduleConsoleFlush() {
    synchronized(consoleFlushLock) {
        if (consoleFlushJob?.isActive == true) return
        consoleFlushJob = scope.launch {
            delay(CONSOLE_FLUSH_DELAY_MS)
            flushConsoleBatch()
        }
    }
}

internal fun BrowserSession.onPageConsole(
    tab: TabState,
    level: String,
    message: String,
    source: String,
    line: Int,
) {
    val host = AddressInput.hostOf(tab.url).ifBlank { AddressInput.hostOf(source) }
    pageLog.add(SharedLogTime.now(), host, level, message)
    val detail = mapOf(
        "host" to host,
        "level" to level.uppercase(),
        "message" to PageLogBuffer.truncate(message),
        "source" to PageLogBuffer.cleanSource(source),
        "line" to line.toString(),
    )
    val full = consoleBatcher.add(detail)
    if (full != null) {
        val id = sessionId
        scope.launch(Dispatchers.IO) {
            full.forEach { auditLog.log(id, "console", it) }
        }
    } else {
        scheduleConsoleFlush()
    }
}

fun BrowserSession.clearNotice() { _notice.value = null }

fun BrowserSession.clearExternalLink() {
    _externalLink.value = synchronized(externalLinkQueue) {
        externalLinkQueue.popHead()
    }
}

fun BrowserSession.enqueueExternalLink(url: String) {
    synchronized(externalLinkQueue) {
        if (externalLinkQueue.enqueue(url)) {
            _externalLink.value = externalLinkQueue.head
        }
    }
}

fun BrowserSession.openNotice(notice: BrowserNotice) {
    val url = notice.openUrl ?: return
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
        enqueueExternalLink(url)
        return
    }
    val tab = notice.openTabId?.let { tabsMap[it] }
    scope.launch {
        if (tab != null && tab.id in tabsMap) {
            runCatching { driverFor(tab).loadUrl(url) }
        } else {
            openUserTab(notice.openMode ?: TabMode.USER, url, notice.openerTabId)
        }
    }
}

internal fun BrowserSession.onDriverEvent(tabId: String, event: DriverEvent) {
    val tab = tabsMap[tabId] ?: return
    when (event) {
        is DriverEvent.Started -> {
            clearPendingUpload(tabId)
            passwordController.onNavigationStarted(tabId, event.url)
            backgroundMedia?.onTabNavigated(tabId)
            tab.loading = true; tab.progress = 0; tab.error = null
            tab.layoutReady = false
            if (event.url.isNotBlank()) {
                if (HostFamily.bare(AddressInput.hostOf(event.url)) !=
                    HostFamily.bare(AddressInput.hostOf(tab.url))
                ) {
                    tab.title = ""
                }
                tab.redirects.record(event.url)
                tab.url = event.url
                tab.desktopSite = effectiveDesktopSite(tab)
                tab.autoRunRanIds.clear()
                tab.autoRunPage = null
                val host = AddressInput.hostOf(event.url)
                tab.autoRunSkipLogged.removeAll {
                    it.split('|').getOrNull(1) != host
                }
                logAutoRunSkips(
                    tab, event.url, AutoRunTiming.EARLY, "load",
                )
                val openerId = tab.openerTabId
                if (openerId != null && !tab.popupDestinationNoted &&
                    (event.url.startsWith("http://") ||
                        event.url.startsWith("https://"))
                ) {
                    tab.popupDestinationNoted = true
                    tabUnderGates[openerId]
                        ?.notePopupDestination(host)
                }
            }
        }
        is DriverEvent.Finished -> {
            tab.loading = false; tab.progress = 100
            tab.layoutReady = true
            tab.renderGoneReloads = 0
            if (event.url.isNotBlank()) {
                tab.url = event.url
            }
            if (event.title.isNotBlank()) tab.title = event.title
            recordHistory(tab)
            passwordController.onPageFinished(tabId, event.url)
            refreshNavState(tab)
            captureStateForPersistence(tab)
            scheduleDiscardPass()
            if (event.url.isNotBlank()) {
                val page = ScriptLifetime.pageOf(event.url)
                if (tab.autoRunPage != null && tab.autoRunPage != page) {
                    tab.autoRunRanIds.clear()
                }
                tab.autoRunPage = page
                fireAutoRunScripts(
                    tab, event.url, AutoRunTiming.AFTER_LOAD, "load",
                )
            }
        }
        is DriverEvent.HistoryChanged -> {
            if (event.url.isNotBlank() && event.url != tab.url) {
                clearPendingUpload(tabId)
                if (HostFamily.bare(AddressInput.hostOf(event.url)) !=
                    HostFamily.bare(AddressInput.hostOf(tab.url))
                ) {
                    tab.title = ""
                }
                tab.redirects.record(event.url)
                tab.url = event.url
                tab.desktopSite = effectiveDesktopSite(tab)
                recordHistory(tab)
                refreshNavState(tab)
                val page = ScriptLifetime.pageOf(event.url)
                if (!tab.loading && tab.autoRunPage != null &&
                    page != tab.autoRunPage
                ) {
                    tab.autoRunPage = page
                    tab.autoRunRanIds.clear()
                    fireAutoRunScripts(tab, event.url, null, "page-change")
                }
            }
        }
        is DriverEvent.TitleChanged -> if (event.title.isNotBlank()) tab.title = event.title
        is DriverEvent.Progress -> {
            tab.progress = event.percent
            tab.loading = event.percent in 1..99
            if (event.percent >= 80) tab.layoutReady = true
        }
        is DriverEvent.PageError -> {
            passwordController.onPageFinished(tabId, event.url)
            tab.loading = false; tab.error = event.message
            tab.layoutReady = true
            if (event.url.isNotBlank()) {
                if (HostFamily.bare(AddressInput.hostOf(event.url)) !=
                    HostFamily.bare(AddressInput.hostOf(tab.url))
                ) {
                    tab.title = ""
                }
                tab.url = event.url
                tab.desktopSite = effectiveDesktopSite(tab)
            }
            if (event.detail.isNotBlank()) {
                auditLog.log(
                    sessionId, "page_error",
                    mapOf("host" to AddressInput.hostOf(event.url), "detail" to event.detail),
                )
            }
        }
        is DriverEvent.ErrorSearch -> {
            val query = AddressInput.hostOf(event.failedUrl)
                .ifBlank { event.failedUrl }
            if (query.isNotBlank()) {
                scope.launch {
                    runCatching {
                        navigate(
                            browserSettings().searchEngine.searchUrl(query),
                            agentDriven = false,
                        )
                    }
                }
            }
        }
        is DriverEvent.HttpError -> {
            tab.error = "The site answered with an error (${event.statusCode})."
        }
        is DriverEvent.SslErrorEvent -> {
            tab.loading = false; tab.error = event.message
            tab.layoutReady = true
            if (event.url.isNotBlank()) {
                if (HostFamily.bare(AddressInput.hostOf(event.url)) !=
                    HostFamily.bare(AddressInput.hostOf(tab.url))
                ) {
                    tab.title = ""
                }
                tab.url = event.url
                tab.desktopSite = effectiveDesktopSite(tab)
            }
        }
        DriverEvent.RenderGone -> {
            backgroundMedia?.onTabClosed(tabId)
            tab.loading = false
            tab.error = "The page stopped unexpectedly. Reload to try again."
            drivers.remove(tabId)
            if (tab.renderGoneReloads < 1 &&
                (tab.url.startsWith("http://") || tab.url.startsWith("https://"))
            ) {
                tab.renderGoneReloads++
                tab.pendingRestoreUrl = tab.url
            }
            _webViewGeneration.value++
            if (_motionRecording.value?.tabId == tabId) {
                onMotionNotice(
                    tabId,
                    "The page stopped, so recording cannot continue. " +
                        "Tap Stop to review the gesture recorded so far.",
                )
            }
        }
        is DriverEvent.Popup -> {
            if (event.url.isNotBlank()) {
                val foreground = BrowserViewport.popupForeground(event.userGesture, event.agentGesture)
                val alwaysAllowed = !event.agentGesture &&
                    isPopupAllowed(AddressInput.hostOf(tab.url), tab.mode)
                val newTabId = createBackgroundTab(
                    tab.mode, event.url, tab.ownerConversationId,
                    watchPopup = !alwaysAllowed && !foreground,
                    openerTabId = tab.id,
                )
                if (alwaysAllowed && event.userGesture) {
                    tabsMap[newTabId]?.let { newTab ->
                        newTab.loading = true
                        scope.launch {
                            runCatching {
                                ensureTabLive(newTab, agentDriven = false)
                            }
                        }
                        requestPopupForeground(newTab)
                    }
                } else if (foreground) {
                    tabsMap[newTabId]?.let { newTab ->
                        newTab.popupAsk = true
                        newTab.loading = true
                        _popupBlockedCard.value = PopupBlockedCard(
                            host = AddressInput.hostOf(event.url)
                                .ifBlank { AddressInput.hostOf(tab.url) },
                            url = event.url,
                            mode = tab.mode,
                            sourceHost = AddressInput.hostOf(tab.url),
                            tabId = newTab.id,
                            loading = true,
                            openerTabId = tab.id,
                        )
                        scope.launch {
                            runCatching {
                                ensureTabLive(newTab, agentDriven = false)
                            }
                        }
                    }
                } else {
                    popupEvents.enqueue(
                        PopupEvent(opened = true, url = event.url, tabId = newTabId),
                    )
                    _notice.value = BrowserNotice("A new tab opened in the background.", actionLabel = "Open", tabId = newTabId)
                }
            }
        }
        DriverEvent.CloseWindow -> {
            val openerId = tab.openerTabId
            scope.launch {
                closeTabInternal(tabId, agentDriven = false)
                val opener = openerId?.let { tabsMap[it] }
                if (opener != null && viewedTabIdInternal != opener.id) {
                    activateTab(opener, agentDriven = false)
                }
                _webViewGeneration.value++
            }
        }
        is DriverEvent.PopupBlocked -> {
            popupEvents.enqueue(PopupEvent(opened = false, url = event.url))
            if (!isPopupAllowed(AddressInput.hostOf(tab.url), tab.mode)) {
                _popupBlockedCard.value = PopupBlockedCard(
                    host = AddressInput.hostOf(event.url)
                        .ifBlank { AddressInput.hostOf(tab.url) },
                    url = event.url,
                    mode = tab.mode,
                    sourceHost = AddressInput.hostOf(tab.url),
                    openerTabId = tab.id,
                )
            }
        }
        is DriverEvent.PopupTabUnderBlocked -> {
            popupEvents.enqueue(
                PopupEvent(opened = false, url = event.url),
            )
            val host = AddressInput.hostOf(event.url)
            _notice.value = BrowserNotice(
                message = if (host.isNotBlank()) {
                    "Blocked a pop-up to $host opened by the same tap."
                } else {
                    "Blocked a pop-up opened by the same tap."
                },
                actionLabel = if (event.url.startsWith("http")) {
                    "Open"
                } else {
                    null
                },
                openUrl = event.url.takeIf { it.startsWith("http") },
                openMode = tab.mode,
                openerTabId = tab.id,
            )
        }
        is DriverEvent.InsecurePage -> {
            _notice.value = BrowserNotice(
                "This page loaded over HTTP, not HTTPS. " +
                    "Strict mode could not upgrade it.",
            )
        }
        is DriverEvent.Download -> startDownload(tab, event)
        is DriverEvent.ExternalLink -> enqueueExternalLink(event.url)
        is DriverEvent.FindResult -> _findResult.value = event.activeMatch to event.totalMatches
        is DriverEvent.Fullscreen -> {
            _fullscreenView.value = event.view
            fullscreenTabId = tabId
            fullscreenExit = event.exit
            fullscreenAutoByRotation =
                pendingRotationFullscreenTabId == tabId ||
                    _rotationImmersiveTabId.value == tabId
            pendingRotationFullscreenTabId = null
            if (fullscreenAutoByRotation) {
                _fullscreenOrientation.value =
                    FullscreenOrientation.UNSPECIFIED
                watchAutoFullscreen(tabId)
            } else {
                probeFullscreenOrientation(tabId)
            }
        }
        DriverEvent.ExitFullscreen -> clearFullscreenState()
    }
    if (tab.popupAsk) refreshPopupCard(tab)
    updateTabsFlow()
    persistSession()
}

internal fun BrowserSession.recordHistory(tab: TabState) {
    if (tab.mode == TabMode.INCOGNITO) return
    val url = tab.url
    if (!url.startsWith("http://") && !url.startsWith("https://")) return
    store?.addHistory(url, tab.title)
}

internal fun BrowserSession.refreshNavState(tab: TabState) {
    val driver = drivers[tab.id] ?: return
    scope.launch {
        tab.canGoBack = runCatching { driver.canGoBack() }.getOrDefault(tab.canGoBack)
        tab.canGoForward = runCatching { driver.canGoForward() }.getOrDefault(tab.canGoForward)
        updateTabsFlow()
    }
}
