package com.example.byokchat.browser

import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.tools.FindMatcher
import com.example.byokchat.tools.OverlayDetector
import com.example.byokchat.tools.StateLine
import com.example.byokchat.tools.SnapshotBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.URI
import java.security.MessageDigest
import okhttp3.Call


suspend fun BrowserSession.navigate(url: String, agentDriven: Boolean = true): BrowserSnapshot {
    val raw = url.trim()
    if (raw.isEmpty()) return errorSnapshot("Give a web address to open.")
    if (_ownership.value == BrowserOwnership.Stopped) {
        if (agentDriven) return errorSnapshot(STOPPED_MESSAGE)
        _ownership.value = BrowserOwnership.UserDriving
    }
    if (agentDriven) {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask()
        if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
        awaitAgentDriving()?.let { return errorSnapshot(it) }
    }
    val tab = if (agentDriven) {
        agentTab()
            ?: return noAiTabSnapshot()
    } else {
        viewedTab() ?: return errorSnapshot("No tab is open.")
    }
    if (raw.equals("back", ignoreCase = true)) return back(agentDriven)
    if (raw.equals("forward", ignoreCase = true)) return forward(agentDriven)
    val full = when {
        raw.contains("://") || raw.startsWith("about:") -> raw
        agentDriven -> "https://$raw"
        else -> AddressInput.resolve(raw, browserSettings().searchEngine)
            ?: return errorSnapshot("Give a web address to open.")
    }
    val uri = try {
        URI(full)
    } catch (e: Exception) {
        return errorSnapshot("That web address does not look valid: $raw")
    }
    val scheme = uri.scheme?.lowercase()
    if (scheme !in setOf("https", "http", "about")) {
        return errorSnapshot("Only web addresses (http or https) can be opened here.")
    }
    val host = normalizeBrowserHost(uri.host ?: "")
    if (scheme != "about" && host.isBlank()) {
        return errorSnapshot("That web address does not look valid: $raw")
    }
    if (agentDriven && host.isNotBlank()) {
        val sensitiveNames = SensitiveUrlQuery.sensitiveNames(full)
        if (sensitiveNames.isNotEmpty()) {
            val approval = requestSensitiveApproval(
                actionLabel =
                    "Open a page whose address carries " +
                        "sensitive details?",
                detail = "Address: " +
                    SensitiveUrlQuery.maskedUrl(full) +
                    "\nSensitive details in the address: " +
                    sensitiveNames.joinToString(", ") +
                    ". Opening it sends those values to $host.",
            )
            auditLog.log(
                sessionId, "sensitive_query",
                mapOf(
                    "host" to host,
                    "names" to sensitiveNames.joinToString(","),
                    "approved" to approval.isApproved.toString(),
                ),
            )
            if (!approval.isApproved) {
                return errorSnapshot(
                    approval.resultText()
                        ?: "The page was not opened because its " +
                            "address carries sensitive details " +
                            "and it was not approved.",
                )
            }
            awaitAgentDriving()?.let { return errorSnapshot(it) }
        }
        val access = ensureSiteAccess(
            host,
            objectDetail = "Page: " +
                SensitiveUrlQuery.maskedUrl(full),
        )
        if (!access.isApproved) {
            return errorSnapshot(
                access.resultText() ?: siteDeniedMessage(host),
            )
        }
        awaitAgentDriving()?.let { return errorSnapshot(it) }
    }
    val driver = ensureTabLive(
        tab, agentDriven = agentDriven,
        timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
    )
    val previousUrl = tab.url
    tab.redirects.reset()
    tab.redirects.record(previousUrl)
    tab.refMap.reset()
    tab.lastSnapshotText = null
    tab.lastDeliveredSnapshotText = null
    tab.lastActionKey = null
    tab.noChangeCount = 0
    _noChangeRepeatCount.value = 0
    tab.pendingRestoreUrl = null
    tab.loading = true
    tab.error = null
    updateTabsFlow()
    val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
    var stillLoading = false
    val result = try {
        if (agentDriven) {
            signalActionExecuted()
            withTimeoutOrNull(settleTimeoutMs) { driver.loadUrl(full) }
                ?: run {
                    stillLoading = true
                    LoadResult(
                        runCatching { driver.currentUrl() }.getOrDefault(full),
                        runCatching { driver.currentTitle() }.getOrDefault(""),
                        true, null,
                    )
                }
        } else {
            withTimeout(ACTION_TIMEOUT_MS) { driver.loadUrl(full) }
        }
    } catch (e: TimeoutCancellationException) {
        LoadResult(full, "", false, "Timed out after 30 seconds while loading $full.")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LoadResult(full, "", false, "Could not load the page: ${e.message ?: e.javaClass.simpleName}")
    }
    tab.loading = stillLoading
    scheduleDiscardPass()
    if (!result.ok) {
        tab.loading = false
        tab.error = result.error
        if (result.url.isNotBlank()) tab.url = result.url
        updateTabsFlow()
        persistSession()
        return errorSnapshot(result.error ?: "Could not load the page.")
    }
    tab.url = result.url.ifBlank { full }
    tab.title = result.title
    val finalHost = hostOf(tab.url)
    if (agentDriven && finalHost.isNotBlank() && finalHost != host) {
        val access = ensureSiteAccess(
            finalHost,
            objectDetail = "Redirect from $host to $finalHost.",
        )
        if (!access.isApproved) {
            run {
                if (awaitAgentDriving() == null) {
                    runCatching {
                        if (previousUrl.isNotBlank()) driver.loadUrl(previousUrl) else driver.loadBlank()
                    }
                }
                return errorSnapshot(siteDeniedMessage(finalHost))
            }
        }
    }
    recordHistory(tab)
    stepCounter++
    _stepIndex.value = stepCounter
    auditLog.log(sessionId, "navigate", mapOf("url" to urlWithoutQuery(full), "host" to host))
    updateTabsFlow()
    persistSession()
    if (!agentDriven) {
        return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
    }
    if (quickBatchActive) {
        return quickDeliveredSnapshot(
            tab = tab,
            url = tab.url,
            title = tab.title,
            note = if (stillLoading) {
                "Navigation is still loading; the page is " +
                    "checked once at the end of the batch."
            } else {
                null
            },
            effect = BrowserEffect.NAVIGATED,
            changed = true,
        )
    }
    val settle = if (stillLoading) {
        SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
    } else {
        awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
    }
    handleUnsettled(tab, settle)
    tab.loading = !settle.settled && settle.pageState?.loaded != true
    updateTabsFlow()
    val mediaNote = runCatching { driver.autoPlayGatedMedia() }.getOrNull()
    return scanCurrentTab(
        "navigate" to null, settle = settle, forceFull = true,
        effectHint = BrowserEffect.NAVIGATED, note = mediaNote,
    )
}

suspend fun BrowserSession.back(agentDriven: Boolean = true): BrowserSnapshot {
    if (agentDriven) {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
    }
    val tab = (if (agentDriven) agentTab() else viewedTab())
        ?: return if (agentDriven) noAiTabSnapshot() else errorSnapshot("No tab is open.")
    val driver = ensureTabLive(
        tab, agentDriven = agentDriven,
        timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
    )
    if (!driverCanGoBack(driver)) {
        return if (agentDriven && quickBatchActive) {
            quickDeliveredSnapshot(
                tab = tab, url = tab.url, title = tab.title,
                note = "No earlier page in history; the page " +
                    "is unchanged.",
                effect = BrowserEffect.DELIVERED,
            )
        } else if (agentDriven) {
            scanCurrentTab(
                null,
                note = "No earlier page in history; the page is unchanged.",
                effectHint = BrowserEffect.DELIVERED,
            )
        } else {
            BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value, tabId = tab.id)
        }
    }
    return afterHistoryMove(tab, driver, "back", agentDriven)
}

suspend fun BrowserSession.forward(agentDriven: Boolean = true): BrowserSnapshot {
    if (agentDriven) {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
    }
    val tab = (if (agentDriven) agentTab() else viewedTab())
        ?: return if (agentDriven) noAiTabSnapshot() else errorSnapshot("No tab is open.")
    val driver = ensureTabLive(
        tab, agentDriven = agentDriven,
        timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
    )
    if (!driverCanGoForward(driver)) {
        return if (agentDriven && quickBatchActive) {
            quickDeliveredSnapshot(
                tab = tab, url = tab.url, title = tab.title,
                note = "No later page in history; the page " +
                    "is unchanged.",
                effect = BrowserEffect.DELIVERED,
            )
        } else if (agentDriven) {
            scanCurrentTab(
                null,
                note = "No later page in history; the page is unchanged.",
                effectHint = BrowserEffect.DELIVERED,
            )
        } else {
            BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value, tabId = tab.id)
        }
    }
    return afterHistoryMove(tab, driver, "forward", agentDriven)
}

suspend fun BrowserSession.reload(agentDriven: Boolean = true): BrowserSnapshot {
    if (agentDriven) {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
    }
    val tab = (if (agentDriven) agentTab() else viewedTab())
        ?: return if (agentDriven) noAiTabSnapshot() else errorSnapshot("No tab is open.")
    val wasDiscardedOrPending = tab.discarded || tab.pendingRestoreUrl != null
    val driver = ensureTabLive(
        tab, agentDriven = agentDriven,
        timeoutMs = if (agentDriven) settleTimeoutMs else ACTION_TIMEOUT_MS,
    )
    tab.redirects.reset()
    tab.redirects.record(tab.url)
    tab.loading = true
    tab.error = null
    updateTabsFlow()
    val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
    var stillLoading = false
    val ok = try {
        if (wasDiscardedOrPending) {
            signalActionExecuted()
            !tab.loading
        } else if (agentDriven) {
            signalActionExecuted()
            withTimeoutOrNull(settleTimeoutMs) {
                driver.reloadPage()
            } ?: run { stillLoading = true; true }
        } else {
            withTimeout(ACTION_TIMEOUT_MS) {
                driver.reloadPage()
            }
        }
    } catch (e: TimeoutCancellationException) {
        false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
    tab.loading = stillLoading
    tab.url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
    tab.title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
    updateTabsFlow()
    persistSession()
    if (!ok) return errorSnapshot(
        "Could not reload the page: the reload did not complete. " +
            "Next step: read the page to check its state, or navigate again.",
    )
    if (!agentDriven) {
        return BrowserSnapshot(tab.url, tab.title, "", false, tab.error, tabs.value)
    }
    if (quickBatchActive) {
        return quickDeliveredSnapshot(
            tab = tab, url = tab.url, title = tab.title,
            note = if (stillLoading) {
                "Reload is still loading; the page is checked " +
                    "once at the end of the batch."
            } else {
                "Page reloaded."
            },
            effect = BrowserEffect.PAGE_CHANGED,
            changed = true,
        )
    }
    val settle = if (stillLoading) {
        SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
    } else {
        awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
    }
    handleUnsettled(tab, settle)
    tab.loading = !settle.settled && settle.pageState?.loaded != true
    updateTabsFlow()
    tab.lastDeliveredSnapshotText = null
    val mediaNote = runCatching { driver.autoPlayGatedMedia() }.getOrNull()
    return scanCurrentTab(
        "navigate" to null, settle = settle, forceFull = true,
        effectHint = BrowserEffect.PAGE_CHANGED,
        note = listOfNotNull(
            if (stillLoading) "Reload is still loading; snapshot may be incomplete." else "Page reloaded.",
            mediaNote,
        ).joinToString("\n"),
    )
}

suspend fun BrowserSession.stopLoading(agentDriven: Boolean = true): BrowserSnapshot {
    if (agentDriven) {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        val tab = agentTab()
            ?: return errorSnapshot(
                "No AI tab is open, so there is no agent page load to stop. " +
                    "The user's own tabs are never touched.",
            )
        val wasLoading = tab.loading
        runCatching { driverFor(tab).stopLoading() }
        tab.loading = false
        updateTabsFlow()
        if (quickBatchActive) {
            return quickDeliveredSnapshot(
                tab = tab, url = tab.url, title = tab.title,
                note = if (wasLoading) {
                    "Loading was stopped; the page may be incomplete."
                } else {
                    "The AI tab was not loading; the page is unchanged."
                },
                effect = if (wasLoading) {
                    BrowserEffect.PAGE_CHANGED
                } else {
                    BrowserEffect.DELIVERED
                },
                changed = wasLoading,
            )
        }
        return scanCurrentTab(
            null,
            note = if (wasLoading) {
                "Loading was stopped; the page may be incomplete. " +
                    "Next step: web_navigation action 'reload' to load it fully, or work with what is shown."
            } else {
                "The AI tab was not loading; the page is unchanged."
            },
            effectHint = if (wasLoading) BrowserEffect.PAGE_CHANGED else BrowserEffect.DELIVERED,
        )
    }
    val tab = viewedTab() ?: return errorSnapshot("No tab is open.")
    runCatching { driverFor(tab).stopLoading() }
    tab.loading = false
    updateTabsFlow()
    return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value, tabId = tab.id)
}

suspend fun BrowserSession.findInPage(query: String) {
    val tab = viewedTab() ?: return
    if (query.isBlank()) {
        _findResult.value = null
        runCatching { driverFor(tab).clearFind() }
        return
    }
    runCatching { driverFor(tab).findInPage(query) }
}

suspend fun BrowserSession.findNext(forward: Boolean) {
    val tab = viewedTab() ?: return
    runCatching { driverFor(tab).findNext(forward) }
}

suspend fun BrowserSession.clearFind() {
    _findResult.value = null
    val tab = viewedTab() ?: return
    runCatching { driverFor(tab).clearFind() }
}

internal suspend fun BrowserSession.driverCanGoBack(driver: BrowserDriver): Boolean =
    runCatching { driver.canGoBack() }.getOrDefault(false)

internal suspend fun BrowserSession.driverCanGoForward(driver: BrowserDriver): Boolean =
    runCatching { driver.canGoForward() }.getOrDefault(false)

internal suspend fun BrowserSession.afterHistoryMove(tab: TabState, driver: BrowserDriver, action: String, agentDriven: Boolean = true): BrowserSnapshot {
    val hostBefore = AddressInput.hostOf(tab.url)
    tab.redirects.reset()
    tab.redirects.record(tab.url)
    tab.refMap.reset()
    tab.lastSnapshotText = null
    tab.lastDeliveredSnapshotText = null
    tab.lastActionKey = null
    tab.noChangeCount = 0
    _noChangeRepeatCount.value = 0
    val settleDeadline = System.currentTimeMillis() + settleTimeoutMs
    var stillLoading = false
    var moved = true
    try {
        if (agentDriven) {
            signalActionExecuted()
            moved = withTimeoutOrNull(settleTimeoutMs) {
                if (action == "back") driver.goBack() else driver.goForward()
            } ?: run { stillLoading = true; true }
        } else {
            moved = withTimeout(ACTION_TIMEOUT_MS) {
                if (action == "back") driver.goBack() else driver.goForward()
            }
        }
    } catch (e: TimeoutCancellationException) {
        return errorSnapshot("Timed out after 30 seconds while going $action.")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return errorSnapshot("Could not go $action: ${e.message ?: e.javaClass.simpleName}")
    }
    tab.url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
    tab.title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
    tab.loading = stillLoading
    if (!moved) return errorSnapshot(
        "Could not go $action: browser history did not move. " +
            "Next step: read the page or navigate directly.",
    )
    if (agentDriven) {
        val hostAfter = AddressInput.hostOf(tab.url)
        if (hostAfter.isNotBlank() &&
            HostFamily.bare(hostAfter) !=
            HostFamily.bare(hostBefore)
        ) {
            val access = ensureSiteAccess(
                hostAfter,
                "Going $action led to $hostAfter.",
            )
            if (!access.isApproved) {
                runCatching {
                    if (action == "back") {
                        driver.goForward()
                    } else {
                        driver.goBack()
                    }
                }
                tab.url = runCatching { driver.currentUrl() }
                    .getOrDefault(tab.url)
                updateTabsFlow()
                return errorSnapshot(
                    "Going $action led to $hostAfter, which " +
                        "was not approved, so the browser " +
                        "moved back. " +
                        (access.resultText() ?: ""),
                )
            }
        }
    }
    stepCounter++
    _stepIndex.value = stepCounter
    auditLog.log(sessionId, action, emptyMap())
    updateTabsFlow()
    persistSession()
    if (!agentDriven) {
        return BrowserSnapshot(tab.url, tab.title, "", false, null, tabs.value)
    }
    if (quickBatchActive) {
        return quickDeliveredSnapshot(
            tab = tab, url = tab.url, title = tab.title,
            note = if (stillLoading) {
                "History move is still loading; the page is " +
                    "checked once at the end of the batch."
            } else {
                null
            },
            effect = BrowserEffect.NAVIGATED,
            changed = true,
        )
    }
    val settle = if (stillLoading) {
        SettleOutcome(false, settleTimeoutMs, probePageState(tab), reason = "navigation still loading")
    } else {
        awaitSettled(tab, deadlineMs = settleDeadline, actionStartMs = settleDeadline - settleTimeoutMs)
    }
    handleUnsettled(tab, settle)
    tab.loading = !settle.settled && settle.pageState?.loaded != true
    updateTabsFlow()
    val mediaNote = runCatching { driver.autoPlayGatedMedia() }.getOrNull()
    return scanCurrentTab(
        "navigate" to null, settle = settle, forceFull = true,
        effectHint = BrowserEffect.NAVIGATED, note = mediaNote,
    )
}

internal fun BrowserSession.auditRead(event: String, url: String, extra: Map<String, String> = emptyMap()) {
    auditLog.log(
        sessionId, event,
        mapOf("host" to hostOf(url), "url" to urlWithoutQuery(url)) + extra,
    )
}

suspend fun BrowserSession.readPage(): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab() ?: return noAiTabSnapshot()
    val settle = if (quickBatchActive) null else settleForRead(tab)
    auditRead("read_page", tab.url)
    return scanCurrentTab(null, settle = settle)
}

suspend fun BrowserSession.find(query: String): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab() ?: return noAiTabSnapshot()
    val settle = if (quickBatchActive) null else settleForRead(tab)
    val scanned = try {
        scanEntries()
    } catch (e: BrowserActionError) {
        return errorSnapshot(e.message ?: "Could not read the page.")
    } ?: return noAiTabSnapshot()
    val matches = FindMatcher.matches(scanned.allEntries, query)
    val matchInView = matches.filter { !it.element.compact }
    val matchBelow = matches.filter { it.element.compact }
    val (text, findBlocks) = if (matches.isEmpty()) {
        ("No matches for \"$query\" in element labels, nearby text, field values or links on this page. " +
            "Do not repeat the same find unchanged; read the page text or try different words.") to
            emptyList()
    } else {
        SnapshotBuilder.buildWithBlocks(
            scanned.url, scanned.title, matchInView,
            belowEntries = matchBelow, belowTotal = matchBelow.size,
            textBlocksCapped = scanned.textBlocksCapped,
        )
    }
    val pageState = scanned.pageState
    val stateLine = buildString {
        append(
            StateLine.build(
                loaded = pageState?.loaded ?: !tab.loading,
                stillLoadingWaitedSec = if (settle != null && !settle.settled) {
                    (settle.waitedMs / 1000).toInt().coerceAtLeast(1)
                } else null,
                presentation = scanned.presentation.label,
                inViewCount = scanned.entries.size,
                belowTotal = scanned.belowTotal,
            ),
        )
        if (settle != null) append(" · readiness: ${settle.reason}")
        scanned.mediaLine?.let { append("\n").append(it) }
        scanned.extraStateLines.forEach { append("\n").append(it) }
        OverlayDetector.line(scanned.overlayCoverage, scanned.overlayVideo)
            ?.let { append("\n").append(it) }
        popupEvents.drainLines().forEach { append("\n").append(it) }
    }
    val visibleMatches = matches.filter { !it.element.isLocked }
    val actionable = visibleMatches.count {
        FindMatcher.isActionable(it.element)
    }
    auditRead(
        "find", scanned.url,
        mapOf("matches" to matches.size.toString()),
    )
    return BrowserSnapshot(
        scanned.url, scanned.title, text, false, null, tabs.value,
        stateLine = stateLine,
        note = listOfNotNull(
            consumeNotice(),
            if (visibleMatches.isNotEmpty()) {
                "${visibleMatches.size} match(es): $actionable actionable, " +
                    "${visibleMatches.size - actionable} text/context only."
            } else null,
        ).joinToString("\n").ifBlank { null },
        tabId = tab.id,
        effect = BrowserEffect.READ,
        presentation = scanned.presentation,
        longBlocks = findBlocks,
        needsLoginDetails = scanned.needsLoginDetails,
    )
}

suspend fun BrowserSession.getText(ref: Int?): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab()
        ?: return noAiTabSnapshot()
    val settle = if (quickBatchActive) null else settleForRead(tab)
    val driver = driverFor(tab)
    if (ref == null) {
        val text = try {
            driver.getPageText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return errorSnapshot("Could not read the page text: ${e.message ?: e.javaClass.simpleName}")
        }
        val note = listOfNotNull(
            consumeNotice(),
            when {
                text.isBlank() &&
                    ((settle != null && !settle.settled) || tab.loading) ->
                    "The page is still loading and has no readable text yet. " +
                        "Next step: wait, then read again."
                text.isBlank() && (tab.url.isBlank() || tab.url == "about:blank") ->
                    "This AI tab is blank: no page is open in it yet. " +
                        "Next step: web_url action 'current_tab' to open a page."
                text.isBlank() ->
                    "The page loaded but has no readable text."
                else -> null
            },
        ).joinToString("\n").ifBlank { null }
        val presentation = runCatching { driver.presentation() }
            .getOrDefault(BrowserPresentation.DETACHED)
        auditRead(
            "get_text", tab.url,
            mapOf("characters" to text.length.toString()),
        )
        return BrowserSnapshot(
            tab.url, tab.title, text.ifBlank { "(no readable text)" },
            false, null, tabs.value,
            stateLine = buildString {
                append(
                    StateLine.build(
                        loaded = settle?.pageState?.loaded ?: !tab.loading,
                        stillLoadingWaitedSec = if (settle != null && !settle.settled) {
                            (settle.waitedMs / 1000).toInt().coerceAtLeast(1)
                        } else null,
                        presentation = presentation.label,
                        inViewCount = 0, belowTotal = 0,
                    ),
                )
                if (settle != null) append(" · readiness: ${settle.reason}")
            },
            note = note, tabId = tab.id,
            effect = BrowserEffect.READ, presentation = presentation,
        )
    }
    val scanned = try {
        scanEntries()
    } catch (e: BrowserActionError) {
        return errorSnapshot(e.message ?: "Could not read the page.")
    } ?: return noAiTabSnapshot()
    val entry = scanned.allEntries.firstOrNull { it.ref == ref }
        ?: return errorSnapshot(
            "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
        )
    if (entry.element.isLocked) return errorSnapshot("That field is locked — its content is never shown.")
    val text = try {
        driver.getElementText(entry.element.selector)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return errorSnapshot("Could not read that element: ${e.message ?: e.javaClass.simpleName}")
    }
    auditRead(
        "get_text", tab.url,
        mapOf(
            "ref" to ref.toString(),
            "characters" to text.length.toString(),
        ),
    )
    return BrowserSnapshot(
        tab.url, tab.title, text.ifBlank { "(that element has no readable text)" },
        false, null, tabs.value, tabId = tab.id,
        stateLine = "state: element text · presentation: ${scanned.presentation.label}",
        note = consumeNotice(),
        effect = BrowserEffect.READ, presentation = scanned.presentation,
    )
}

suspend fun BrowserSession.click(ref: Int): BrowserSnapshot {
    var label = ""
    return act(
        "click", ref,
        auditDetail = { mapOf("ref" to ref.toString(), "label" to label) },
        actionParams = "ref=$ref",
        reportNavigation = true,
        targetNote = {
            if (label.isBlank()) "tapped ref $ref."
            else "tapped ref $ref \"${label.take(120)}\"."
        },
    ) { tab ->
        val entry = resolveRef(tab, ref)
        lockedFieldGate(LockedRoute.REF_TAP, entry.element)
            ?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        if (entry.element.type.lowercase() in
            setOf("checkbox", "radio", "range", "select", "date")
        ) {
            neverFillError(entry.element)?.let { throw it }
        }
        label = entry.element.label
        installFilePickHook(tab)
        driverFor(tab).clickElement(entry.element.selector)
        if (entry.element.type == "file") {
            rememberPendingUpload(tab, entry.element.selector)
        }
    }
}

suspend fun BrowserSession.clickPoint(x: Int, y: Int, target: String? = null): BrowserSnapshot {
    if (!isValidRelativePoint(x, y)) {
        return errorSnapshot(
            "Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height.",
        )
    }
    return act(
        "click_point", null,
        auditDetail = { mapOf("x" to x.toString(), "y" to y.toString()) },
        actionParams = "x=$x,y=$y",
        reportNavigation = true,
        targetNote = {
            if (target.isNullOrBlank()) "tapped the page point."
            else "tapped $target."
        },
    ) { tab ->
        val targetAtPoint = driverFor(tab).tapTargetAt(x, y)
        if (targetAtPoint.locked) {
            lockedFieldGate(
                LockedRoute.POINT_TAP,
                targetAtPoint.identity.lockedKind ?: "password",
            )?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        }
        installFilePickHook(tab)
        driverFor(tab).tapRelativePoint(x, y)
    }
}

suspend fun BrowserSession.tapTargetAt(x: Int, y: Int): TapTarget {
    awaitAgentDriving()?.let { throw IllegalStateException(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab()
        ?: throw IllegalStateException(
            "No AI tab is open, so there is no page to tap. " +
                "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab.",
        )
    return driverFor(tab).tapTargetAt(x, y)
}

suspend fun BrowserSession.fill(ref: Int, text: String): BrowserSnapshot {
    var label = ""
    var finalValue: String? = null
    var sensitive = false
    return act(
        "fill", ref,
        auditDetail = { mapOf("ref" to ref.toString(), "label" to label) },
        actionParams = "ref=$ref,textHash=" + MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(16),
        targetNote = {
            val field = if (label.isBlank()) "ref $ref" else "ref $ref \"${label.take(120)}\""
            when {
                sensitive -> "typed into $field; final value masked (sensitive field)."
                finalValue == null ->
                    "typed into $field; the field's final value could not be read back."
                finalValue == text -> "typed into $field; field now shows \"${finalValue!!.take(120)}\"."
                else -> "typed into $field; field now shows \"${finalValue!!.take(120)}\" " +
                    "(the page changed what was typed)."
            }
        },
    ) { tab ->
        val entry = resolveRef(tab, ref)
        lockedFieldGate(LockedRoute.FILL, entry.element)
            ?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        if (entry.element.type == "file") {
            throw BrowserActionError(
                "That is a file upload input, so text cannot be typed " +
                    "into it. Use web_upload with a playground path " +
                    "and ref=$ref.",
            )
        }
        neverFillError(entry.element)?.let { throw it }
        label = entry.element.label
        sensitive = entry.element.isLocked
        finalValue = driverFor(tab).fillField(entry.element.selector, text)
    }
}

suspend fun BrowserSession.select(ref: Int, values: List<String>): BrowserSnapshot {
    var label = ""
    return act(
        "select", ref,
        auditDetail = { mapOf("ref" to ref.toString(), "label" to label) },
        actionParams = "ref=$ref,values=${values.joinToString(",")}",
    ) { tab ->
        val entry = resolveRef(tab, ref)
        lockedFieldGate(LockedRoute.SELECT, entry.element)
            ?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        if (entry.element.type == "file") {
            throw BrowserActionError(
                "That is a file upload input, not a dropdown. Use " +
                    "web_upload with a playground path and ref=$ref.",
            )
        }
        neverFillError(entry.element)?.let { throw it }
        label = entry.element.label
        driverFor(tab).selectOptions(entry.element.selector, values)
    }
}

internal data class UploadProbe(
    val exists: Boolean,
    val isFile: Boolean,
    val disabled: Boolean,
    val accept: String,
    val multiple: Boolean,
    val hidden: Boolean,
    val label: String,
)

internal suspend fun BrowserSession.probeUploadInput(
    tab: TabState,
    selector: String,
): UploadProbe? {
    val json = try {
        org.json.JSONObject(
            unquoteJsResult(
                driverFor(tab).evaluateJs(
                    UploadTargeting.probeJs(selector), 5_000,
                ),
            ),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return null
    }
    return UploadProbe(
        exists = json.optBoolean("exists"),
        isFile = json.optBoolean("isFile"),
        disabled = json.optBoolean("disabled"),
        accept = json.optString("accept"),
        multiple = json.optBoolean("multiple"),
        hidden = json.optBoolean("hidden"),
        label = json.optString("label"),
    )
}

suspend fun BrowserSession.uploadFromPlayground(
    path: String,
    ref: Int? = null,
): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    val tab = agentTab() ?: return noAiTabSnapshot()
    withTimeoutOrNull(3_000) { pendingUploadReadJob?.join() }
    val fs = playgroundFs ?: return errorSnapshot(
        "Uploads are not available in this browser session.",
    )
    val ctx = appContext ?: return errorSnapshot(
        "Uploads are not available in this browser session.",
    )
    val doc = try {
        fs.requireFile(path)
    } catch (e: Exception) {
        return errorSnapshot(
            "Could not upload '$path': " +
                "${e.message ?: "not found in the playground"} " +
                "Give a path inside a granted playground folder.",
        )
    }
    val fileName = doc.name?.takeIf { it.isNotBlank() }
        ?: path.substringAfterLast('/')
    val size = doc.length()
    if (size > MAX_UPLOAD_BYTES) {
        return errorSnapshot(
            "Could not upload \"$fileName\": it is " +
                "${size / (1024 * 1024)} MB, over the " +
                "${MAX_UPLOAD_BYTES / (1024 * 1024)} MB upload limit.",
        )
    }
    val mime = UploadTargeting.mimeForFile(fileName, doc.type)
    val scanned = try {
        scanEntries()
    } catch (e: BrowserActionError) {
        return errorSnapshot(
            e.message ?: "Could not read the page to find its file inputs.",
        )
    } ?: return noAiTabSnapshot()
    val fileInputs = scanned.allEntries
        .filter { it.element.type == "file" }
        .map { uploadInputInfo(it) }
    val inputsSuffix = if (fileInputs.isEmpty()) {
        " This page has no file input; open the page's upload " +
            "control first, then upload."
    } else {
        " File inputs on this page:\n" + UploadTargeting.listing(fileInputs)
    }
    val pendingSelector = pendingUploadSelector?.takeIf {
        pendingUploadTabId == tab.id && sameUrl(pendingUploadUrl, tab.url)
    }
    if (pendingSelector == null) clearPendingUpload()
    val chosen: UploadInputInfo = when {
        ref != null -> {
            val entry = scanned.allEntries.firstOrNull { it.ref == ref }
                ?: return errorSnapshot(
                    "ref $ref is stale or not found on the current " +
                        "page. Re-read the page to get fresh " +
                        "references." + inputsSuffix,
                )
            if (entry.element.type != "file") {
                return errorSnapshot(
                    "ref $ref is ${entry.element.role} " +
                        "\"${entry.element.label}\", not a file " +
                        "upload input, so no file was attached." +
                        inputsSuffix,
                )
            }
            uploadInputInfo(entry)
        }
        pendingSelector != null ->
            fileInputs.firstOrNull { it.selector == pendingSelector }
                ?: UploadInputInfo(
                    ref = null,
                    selector = pendingSelector,
                    label = "",
                    accept = "",
                    multiple = false,
                    disabled = false,
                    hidden = false,
                )
        fileInputs.size == 1 -> fileInputs.single()
        fileInputs.isEmpty() -> return errorSnapshot(
            "Could not upload \"$fileName\": this page has no file " +
                "input. Open the page's upload control first, " +
                "then upload.",
        )
        else -> return errorSnapshot(
            "Could not upload \"$fileName\": this page has " +
                "${fileInputs.size} file inputs and none was " +
                "chosen, so no file was attached. Pass ref for " +
                "the input you want, or click that input's upload " +
                "button first and then upload with no ref.\n" +
                UploadTargeting.listing(fileInputs),
        )
    }
    val probe = probeUploadInput(tab, chosen.selector)
    if (probe == null || !probe.exists) {
        if (ref == null) clearPendingUpload()
        return errorSnapshot(
            "Could not upload \"$fileName\": the chosen file " +
                "input ${UploadTargeting.describe(chosen)} is no " +
                "longer on the page. Re-read the page and pass " +
                "the ref of a current file input." + inputsSuffix,
        )
    }
    if (!probe.isFile) {
        return errorSnapshot(
            "Could not upload \"$fileName\": " +
                "${UploadTargeting.describe(chosen)} is no longer " +
                "a file input on the page, so no file was " +
                "attached." + inputsSuffix,
        )
    }
    val target = chosen.copy(
        label = chosen.label.ifBlank { probe.label }
            .ifBlank { "File upload" },
        accept = probe.accept,
        multiple = probe.multiple,
        disabled = probe.disabled,
        hidden = probe.hidden,
    )
    if (target.disabled) {
        return errorSnapshot(
            "Could not upload \"$fileName\": the file input " +
                "${UploadTargeting.describe(target)} is disabled, " +
                "so it cannot take a file. Something else on " +
                "the page must be done first, or choose another " +
                "file input." + inputsSuffix,
        )
    }
    if (!UploadTargeting.acceptMatches(target.accept, fileName, mime)) {
        return errorSnapshot(
            "Could not upload \"$fileName\" ($mime): the file " +
                "input ${UploadTargeting.describe(target)} only " +
                "accepts ${target.accept}. Choose a file of an " +
                "accepted type, or pass the ref of a different " +
                "file input." + inputsSuffix,
        )
    }
    val outcome = requestUploadApproval(
        hostOf(tab.url), fileName, target.label,
    )
    outcome.resultText()?.let { return errorSnapshot(it) }
    var attachedHidden = target.hidden
    var attachedMultiple = target.multiple
    val snapshot = act(
        "upload", target.ref,
        auditDetail = {
            mapOf(
                "path" to path,
                "file" to fileName,
                "input" to target.label,
                "ref" to (target.ref?.toString() ?: "clicked"),
            )
        },
        actionParams = "path=$path,ref=${target.ref ?: ""}",
        targetNote = {
            buildString {
                append(
                    "uploaded \"$fileName\" to the file input " +
                        "${UploadTargeting.describe(target)}.",
                )
                if (attachedHidden) {
                    append(
                        " The input itself is hidden behind the " +
                            "page's upload button, which is " +
                            "normal for upload controls.",
                    )
                }
                if (attachedMultiple) {
                    append(
                        " That input accepts multiple files; " +
                            "the one file was attached.",
                    )
                }
            }
        },
    ) { actTab ->
        val bytes = ctx.contentResolver.openInputStream(doc.uri)
            ?.use { it.readBytes() }
            ?: throw IllegalStateException(
                "Could not upload \"$fileName\": the playground " +
                    "file could not be opened.",
            )
        if (bytes.size > MAX_UPLOAD_BYTES) {
            throw IllegalStateException(
                "Could not upload \"$fileName\": it is over the " +
                    "${MAX_UPLOAD_BYTES / (1024 * 1024)} MB " +
                    "upload limit.",
            )
        }
        val base64 = java.util.Base64.getEncoder().encodeToString(bytes)
        val result = unquoteJsResult(
            driverFor(actTab).evaluateJs(
                UploadTargeting.attachJs(
                    target.selector, fileName, mime, base64,
                ),
                30_000,
            ),
        )
        when {
            result.startsWith("ok:") -> {
                val parts = result.split(":")
                attachedHidden = parts.getOrNull(2) == "1"
                attachedMultiple = parts.getOrNull(3) == "1"
                if (parts.getOrNull(1)?.toIntOrNull() != 1) {
                    throw IllegalStateException(
                        "Could not upload \"$fileName\": the page " +
                            "did not keep the file in " +
                            "${UploadTargeting.describe(target)}.",
                    )
                }
            }
            result == "not-found" -> throw IllegalStateException(
                "Could not upload \"$fileName\": the file input " +
                    "${UploadTargeting.describe(target)} is no " +
                    "longer on the page. Re-read the page and " +
                    "pass the ref of a current file input.",
            )
            result == "not-file" -> throw IllegalStateException(
                "Could not upload \"$fileName\": " +
                    "${UploadTargeting.describe(target)} is no " +
                    "longer a file input on the page.",
            )
            result == "disabled" -> throw IllegalStateException(
                "Could not upload \"$fileName\": the file input " +
                    "${UploadTargeting.describe(target)} is " +
                    "disabled, so it cannot take a file.",
            )
            result.startsWith("error:") -> throw IllegalStateException(
                "Could not upload \"$fileName\" to " +
                    "${UploadTargeting.describe(target)}: the " +
                    "page refused the file " +
                    "(${result.removePrefix("error:")}).",
            )
            else -> throw IllegalStateException(
                "Could not upload \"$fileName\": the page did " +
                    "not accept the file.",
            )
        }
    }
    if (snapshot.ok) clearPendingUpload()
    return snapshot
}

suspend fun BrowserSession.scroll(direction: String, amount: Int = 0): BrowserSnapshot {
    val dir = direction.lowercase()
    if (dir !in setOf("up", "down")) {
        return errorSnapshot("Scroll direction must be up or down.")
    }
    var position: ScrollPosition? = null
    return act(
        "scroll", null,
        auditDetail = { mapOf("direction" to dir, "amount" to amount.toString()) },
        actionParams = "direction=$dir,amount=$amount",
        targetNote = { position?.render(dir) },
    ) { tab ->
        position = driverFor(tab).scroll(dir, amount)
    }
}

suspend fun BrowserSession.scrollToY(targetY: Int): BrowserSnapshot {
    if (targetY < 0) {
        return errorSnapshot("Scroll target_y cannot be negative.")
    }
    var position: ScrollPosition? = null
    return act(
        "scroll", null,
        auditDetail = { mapOf("target_y" to targetY.toString()) },
        actionParams = "target_y=$targetY",
        targetNote = { position?.render("down") },
    ) { tab ->
        position = driverFor(tab).scrollToY(targetY)
    }
}

suspend fun BrowserSession.key(keys: String): BrowserSnapshot =
    act(
        "key", null, auditDetail = { mapOf("keys" to keys) },
        actionParams = "keys=$keys",
    ) { tab ->
        if (!KeyGate.isEscape(keys)) {
            driverFor(tab).focusedField()?.let { focused ->
                lockedFieldGate(LockedRoute.KEY, focused)
                    ?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
            }
        }
        installFilePickHook(tab)
        driverFor(tab).pressKeys(keys)
    }

suspend fun BrowserSession.wait(seconds: Int): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab() ?: return noAiTabSnapshot()
    if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    val secs = seconds.coerceIn(0, 30)
    if (secs > 0) delay(secs * 1000L)
    stepCounter++
    _stepIndex.value = stepCounter
    auditLog.log(sessionId, "wait", mapOf("seconds" to secs.toString()))
    if (quickBatchActive) {
        return quickDeliveredSnapshot(
            tab = tab, url = tab.url, title = tab.title,
            note = listOfNotNull(
                "Waited $secs second(s).",
                if (secs != seconds) {
                    "Wait was clamped to $secs second(s) (allowed 0-30)."
                } else {
                    null
                },
            ).joinToString(" "),
            effect = BrowserEffect.READ,
        )
    }
    val settle = settleForRead(tab)
    return scanCurrentTab(
        "wait" to null, settle = settle,
        note = if (secs != seconds) "Wait was clamped to $secs second(s) (allowed 0-30)." else null,
        effectHint = BrowserEffect.READ,
    )
}

suspend fun BrowserSession.screenshotForUser(): ByteArray {
    val tab = viewedTab()
        ?: throw IllegalStateException("No tab is open, so there is no page to screenshot.")
    if (tab.url.isBlank() || tab.url == "about:blank") {
        throw IllegalStateException("This tab is blank, so there is nothing to screenshot yet. Open a page first.")
    }
    val driver = ensureTabLive(tab, agentDriven = false)
    return withPageOverlaysHidden { driver.screenshotChecked().bytes }
}

internal suspend fun <T> BrowserSession.withPageOverlaysHidden(block: suspend () -> T): T {
    if (_pageOverlaysHiddenForScreenshot.value) return block()
    _pageOverlaysHiddenForScreenshot.value = true
    try {
        delay(OVERLAY_HIDE_SETTLE_MS)
        return block()
    } finally {
        _pageOverlaysHiddenForScreenshot.value = false
    }
}

suspend fun BrowserSession.pageTextForUser(): String {
    val tab = viewedTab()
        ?: throw IllegalStateException("No tab is open, so there is no page text to send.")
    return try {
        ensureTabLive(tab, agentDriven = false).getPageText()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IllegalStateException(
            "Could not read this page's text: ${e.message ?: e.javaClass.simpleName}",
        )
    }
}

data class BrowserPreviewCapture(
    val bytes: ByteArray,
    val url: String,
    val progress: Int,
    val loading: Boolean,
)

suspend fun BrowserSession.browserPreviewCapture(): BrowserPreviewCapture? {
    if (!screenshotMutex.tryLock()) return null
    try {
        return browserPreviewCaptureLocked()
    } finally {
        screenshotMutex.unlock()
    }
}

private suspend fun BrowserSession.browserPreviewCaptureLocked(): BrowserPreviewCapture? {
    val tab = agentTab() ?: return null
    if (tab.url.isBlank() || tab.url == "about:blank") return null
    val driver = driverFor(tab)
    val presentation = runCatching { driver.presentation() }
        .getOrDefault(BrowserPresentation.DETACHED)
    val shot = if (presentation == BrowserPresentation.FULL) {
        withPageOverlaysHidden {
            driver.screenshotChecked(
                allowRedraw = false,
                drawGrid = false,
                maskSensitiveFields = false,
            )
        }
    } else {
        driver.screenshotVirtual(maskSensitiveFields = false, drawGrid = false)
    }
    return BrowserPreviewCapture(
        bytes = shot.bytes,
        url = tab.url,
        progress = tab.progress,
        loading = tab.loading,
    )
}

suspend fun BrowserSession.screenshotForAgent(): DriverScreenshot =
    screenshotMutex.withLock { screenshotForAgentLocked() }

private suspend fun BrowserSession.screenshotForAgentLocked(): DriverScreenshot {
    awaitAgentDriving()?.let { throw IllegalStateException(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab()
        ?: throw IllegalStateException(
            "No AI tab is open, so there is no page to screenshot; the user's own " +
                "tab was not captured. Next step: web_url (action 'current_tab' or 'new_tab') to " +
                "open an AI tab, or ask the user to enable With AI on their tab.",
        )
    if ((tab.url.isBlank() || tab.url == "about:blank") && tab.pendingRestoreUrl == null) {
        throw IllegalStateException(
            "This AI tab is blank: no page is open in it yet, so there is nothing " +
                "to screenshot. Next step: web_url action 'current_tab' to open a page.",
        )
    }
    val settle = settleForRead(tab)
    val presentation = runCatching { driverFor(tab).presentation() }
        .getOrDefault(BrowserPresentation.DETACHED)
    val shot = if (presentation == BrowserPresentation.FULL) {
        val captured = withPageOverlaysHidden {
            driverFor(tab).screenshotChecked(allowRedraw = false, drawGrid = true)
        }
        if (captured.captureMethod != "pixelcopy") {
            throw IllegalStateException(
                "PixelCopy did not capture the visible AI tab (capture returned ${captured.captureMethod}).",
            )
        }
        captured
    } else {
        driverFor(tab).screenshotVirtual()
    }
    auditRead(
        "screenshot", tab.url,
        mapOf("masked_fields" to shot.maskedFieldCount.toString()),
    )
    drivers.forEach { (id, driver) ->
        if (id != tab.id) runCatching { driver.discardKeptScreenshot() }
    }
    return shot.copy(
        stateLine = buildString {
            append("capture: ${shot.captureMethod}")
            append(" · presentation: ${presentation.label}")
            append(" · attempts: ${shot.attempts}")
            append(" · visual wait: ${shot.waitedMs}ms")
            if (settle != null) {
                append(" · readiness: ${settle.reason}")
                if (!settle.settled) append("; image may be incomplete")
            }
            ScreenshotImageReadiness.incompleteCause(
                shot.loadingImageCount, shot.imageRetakes,
            )?.let { append(" · $it") }
            if (shot.horizontalScrollCss > 0) {
                append(
                    " · page is scrolled sideways by " +
                        "${shot.horizontalScrollCss} CSS px",
                )
            }
        },
    )
}

suspend fun BrowserSession.screenshotFullPageForAgent(): DriverFullPageScreenshot =
    screenshotMutex.withLock { screenshotFullPageForAgentLocked() }

private suspend fun BrowserSession.screenshotFullPageForAgentLocked(): DriverFullPageScreenshot {
    awaitAgentDriving()?.let { throw IllegalStateException(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab()
        ?: throw IllegalStateException(
            "No AI tab is open, so there is no page to screenshot; the user's own " +
                "tab was not captured. Next step: web_url (action 'current_tab' or 'new_tab') to " +
                "open an AI tab, or ask the user to enable With AI on their tab.",
        )
    if ((tab.url.isBlank() || tab.url == "about:blank") && tab.pendingRestoreUrl == null) {
        throw IllegalStateException(
            "This AI tab is blank: no page is open in it yet, so there is nothing " +
                "to screenshot. Next step: web_url action 'current_tab' to open a page.",
        )
    }
    settleForRead(tab)
    val presentation = runCatching { driverFor(tab).presentation() }
        .getOrDefault(BrowserPresentation.DETACHED)
    val shot = if (presentation == BrowserPresentation.FULL) {
        withPageOverlaysHidden { driverFor(tab).screenshotFullPage() }
    } else {
        driverFor(tab).screenshotFullPage()
    }
    auditRead(
        "screenshot_full_page", tab.url,
        mapOf(
            "images" to shot.images.size.toString(),
            "masked_fields" to shot.maskedFieldCount.toString(),
        ),
    )
    return shot
}

suspend fun BrowserSession.zoomForAgent(col: Int, row: Int): DriverScreenshot = zoomForAgentRegion(col, row, col, row)

suspend fun BrowserSession.zoomForAgentRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
    awaitAgentDriving()?.let { throw IllegalStateException(it) }
    ensureAgentTask(createTabIfMissing = false)
    val tab = agentTab() ?: throw IllegalStateException(
        "No AI tab is open, so there is no page to zoom. Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab.",
    )
    if (tab.discarded) {
        throw IllegalStateException(
            "The kept screenshot was released when this tab's page was " +
                "discarded to save memory. Call web_screenshot again, then zoom.",
        )
    }
    auditRead("zoom", tab.url)
    return driverFor(tab).screenshotZoomRegion(col0, row0, col1, row1)
}

suspend fun BrowserSession.dragPoint(
    fromX: Int, fromY: Int, toX: Int, toY: Int, target: String? = null,
): BrowserSnapshot =
    act(
        "drag_point", null,
        auditDetail = { mapOf("from" to "$fromX,$fromY", "to" to "$toX,$toY") },
        actionParams = "from=$fromX,$fromY,to=$toX,$toY",
        reportNavigation = true,
        targetNote = {
            if (target.isNullOrBlank()) "dragged on the page." else "dragged $target."
        },
    ) { tab ->
        val fromTarget = driverFor(tab).tapTargetAt(fromX, fromY)
        if (fromTarget.locked) {
            lockedFieldGate(
                LockedRoute.DRAG_START,
                fromTarget.identity.lockedKind ?: "password",
            )?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        }
        val toTarget = driverFor(tab).tapTargetAt(toX, toY)
        if (toTarget.locked) {
            lockedFieldGate(
                LockedRoute.DRAG_END,
                toTarget.identity.lockedKind ?: "password",
            )?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        }
        driverFor(tab).dragRelativePoint(fromX, fromY, toX, toY)
    }

suspend fun BrowserSession.swipePoint(
    x: Int, y: Int, direction: String, target: String? = null,
): BrowserSnapshot =
    act(
        "swipe_point", null,
        auditDetail = { mapOf("from" to "$x,$y", "direction" to direction) },
        actionParams = "from=$x,$y,direction=$direction",
        reportNavigation = true,
        targetNote = {
            if (target.isNullOrBlank()) "swiped $direction on the page."
            else "swiped $direction from $target."
        },
    ) { tab ->
        val fromTarget = driverFor(tab).tapTargetAt(x, y)
        if (fromTarget.locked) {
            lockedFieldGate(
                LockedRoute.SWIPE,
                fromTarget.identity.lockedKind ?: "password",
            )?.let { throw BrowserActionError(it, lockedFieldBlocked = true) }
        }
        driverFor(tab).swipeRelativePoint(x, y, direction)
    }
