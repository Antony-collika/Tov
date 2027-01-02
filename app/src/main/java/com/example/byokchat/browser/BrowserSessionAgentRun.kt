package com.example.byokchat.browser

import android.content.ClipboardManager
import android.content.Context
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.tools.BelowFoldMerger
import com.example.byokchat.tools.LoginFieldInfo
import com.example.byokchat.tools.FreshRef
import com.example.byokchat.tools.MediaStatusLine
import com.example.byokchat.tools.SnapshotReadiness
import com.example.byokchat.tools.PageStateInfo
import com.example.byokchat.tools.PageStateProbe
import com.example.byokchat.tools.OverlayDetector
import com.example.byokchat.tools.StateLine
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.tools.SnapshotBuilder
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.security.MessageDigest


internal class QuickBatchContext(
    val baseline: ActionEventBaseline,
    val clipboardWatch: ClipboardWatch,
    val urlBefore: String,
)

internal fun BrowserSession.signalActionExecuted() {
    runCatching { onAgentActionExecuted?.invoke(currentConversationId) }
}

fun BrowserSession.browserSettings(): BrowserSettings = store?.settings() ?: BrowserSettings()

fun BrowserSession.autoScreenshotAfterMotionConfig(): AutoScreenshotAfterMotionConfig =
    AutoScreenshotAfterMotionPolicy.config(browserSettings())

suspend fun BrowserSession.verificationPageQuiet(): Boolean {
    if (takeoverPause != null) return true
    val tab = agentTab() ?: return false
    val state = probePageState(tab) ?: return false
    return SnapshotReadiness.settled(
        state.loaded, state.quietMs, settleQuietMs,
        state.viewportWidth, state.viewportHeight,
    )
}

fun BrowserSession.quickBatchActionEnabled(): Boolean =
    browserSettings().quickBatchActionEnabled

fun BrowserSession.fieldFillingRules(): List<FieldFillingRule> =
    store?.fieldFillingRules() ?: inMemoryFieldRules

fun BrowserSession.saveFieldFillingRule(rule: FieldFillingRule) {
    if (store != null) {
        store.saveFieldFillingRule(rule)
    } else {
        inMemoryFieldRules =
            inMemoryFieldRules.filterNot { it.id == rule.id } + rule
    }
}

fun BrowserSession.deleteFieldFillingRule(id: String) {
    if (store != null) {
        store.deleteFieldFillingRule(id)
    } else {
        inMemoryFieldRules =
            inMemoryFieldRules.filterNot { it.id == id }
    }
}

suspend fun BrowserSession.focusedField(): FieldIdentity? {
    val tab = agentTab() ?: return null
    return runCatching { driverFor(tab).focusedField() }.getOrNull()
}

suspend fun BrowserSession.beginQuickBatch() {
    if (quickBatchActive) return
    val tab = agentTab()
    val context = if (tab == null) {
        null
    } else {
        QuickBatchContext(
            baseline = captureActionBaseline(tab),
            clipboardWatch = ClipboardWatch(appContext),
            urlBefore = runCatching { driverFor(tab).currentUrl() }
                .getOrDefault(tab.url),
        )
    }
    quickBatchContext = context
    quickBatchActive = true
}

fun BrowserSession.cancelQuickBatch() {
    quickBatchContext?.clipboardWatch?.stop()
    quickBatchContext = null
    quickBatchActive = false
}

suspend fun BrowserSession.settleAfterQuickBatch(): BrowserSnapshot {
    val context = quickBatchContext
    quickBatchContext = null
    quickBatchActive = false
    try {
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        ensureAgentTask(createTabIfMissing = false)
        val tab = agentTab() ?: return noAiTabSnapshot()
        val settle = settleForRead(tab)
        val urlAfter = runCatching { driverFor(tab).currentUrl() }
            .getOrDefault(tab.url)
        val hostAfter = hostOf(urlAfter)
        val hostBefore = context?.let { hostOf(it.urlBefore) }
        if (hostAfter.isNotBlank() && hostAfter != hostBefore) {
            val access = ensureSiteAccess(
                hostAfter,
                objectDetail = "The page moved to $hostAfter.",
            )
            if (!access.isApproved) {
                run {
                    if (awaitAgentDriving() == null) {
                        runCatching { driverFor(tab).goBack() }
                    }
                    return errorSnapshot(
                        "The batch was delivered and led to " +
                            "$hostAfter. " + siteDeniedMessage(hostAfter),
                    )
                }
            }
        }
        awaitAgentDriving()?.let { return errorSnapshot(it) }
        val navigated = context == null ||
            (urlAfter.isNotBlank() && urlAfter != context.urlBefore)
        val mediaNote = if (navigated) {
            runCatching { driverFor(tab).autoPlayGatedMedia() }
                .getOrNull()
        } else {
            null
        }
        val actionEvents = if (context == null) {
            emptyList()
        } else {
            ActionEventDiff.diff(
                context.baseline,
                captureActionBaseline(tab),
                clipboardListenerFired = context.clipboardWatch.fired,
            )
        }
        val note = listOfNotNull(
            if (context != null && navigated) {
                "navigated: ${context.urlBefore} -> $urlAfter"
            } else {
                null
            },
            mediaNote,
        ).joinToString("\n").ifBlank { null }
        return scanCurrentTab(
            "batch" to null,
            settle = settle,
            note = note,
            forceFull = true,
            actionEvents = actionEvents,
            deliveredAction = true,
        )
    } finally {
        context?.clipboardWatch?.stop()
    }
}

suspend fun <T> BrowserSession.withFullFinalBatchSnapshot(
    block: suspend () -> T,
): T {
    forceFullNextSnapshot = true
    try {
        return block()
    } finally {
        forceFullNextSnapshot = false
    }
}

suspend fun BrowserSession.freshRef(ref: Int): FreshRef? {
    if (!quickBatchActive) return null
    val tab = agentTab() ?: return FreshRef(exists = false, entry = null)
    val entry = currentRefs().firstOrNull { it.ref == ref }
        ?: return FreshRef(exists = false, entry = null)
    val probe = driverFor(tab).probeRefElement(entry.element.selector)
        ?: return null
    if (!probe.exists) return FreshRef(exists = false, entry = null)
    return FreshRef(
        exists = true,
        entry = entry.copy(
            element = entry.element.copy(
                label = probe.label.ifBlank { entry.element.label },
                type = probe.type.ifBlank { entry.element.type },
                isPassword = probe.sensitiveKind == "password",
                isLocked = probe.locked,
                sensitiveKind = probe.sensitiveKind,
                placeholder = probe.identity.placeholder
                    .ifBlank { entry.element.placeholder },
                fieldName = probe.identity.name
                    .ifBlank { entry.element.fieldName },
                fieldId = probe.identity.id
                    .ifBlank { entry.element.fieldId },
                ariaLabel = probe.identity.ariaLabel
                    .ifBlank { entry.element.ariaLabel },
                autocomplete = probe.identity.autocomplete
                    .ifBlank { entry.element.autocomplete },
            ),
        ),
    )
}

internal suspend fun BrowserSession.quickDeliveredSnapshot(
    tab: TabState,
    url: String,
    title: String,
    note: String?,
    effect: BrowserEffect,
    changed: Boolean = false,
): BrowserSnapshot = BrowserSnapshot(
    url = url,
    title = title,
    snapshotText = "",
    changed = changed,
    error = null,
    tabs = tabs.value,
    stateLine = "state: quick batch action delivered; page settle " +
        "and snapshot deferred to the end of the batch",
    note = note,
    tabId = tab.id,
    effect = effect,
    presentation = runCatching { driverFor(tab).presentation() }
        .getOrDefault(BrowserPresentation.DETACHED),
)

internal fun BrowserSession.rememberPendingUpload(tab: TabState, selector: String) {
    pendingUploadTabId = tab.id
    pendingUploadSelector = selector
    pendingUploadUrl = tab.url
}

internal fun BrowserSession.clearPendingUpload(tabId: String? = null) {
    if (tabId != null && pendingUploadTabId != tabId) return
    pendingUploadTabId = null
    pendingUploadSelector = null
    pendingUploadUrl = ""
}

internal suspend fun BrowserSession.installFilePickHook(tab: TabState) {
    runCatching {
        driverFor(tab).evaluateJs(UploadTargeting.PICK_HOOK_JS, 3_000)
    }
}

internal fun BrowserSession.uploadInputInfo(entry: RefEntry): UploadInputInfo =
    UploadInputInfo(
        ref = entry.ref,
        selector = entry.element.selector,
        label = entry.element.label,
        accept = entry.element.accept,
        multiple = entry.element.multiple,
        disabled = entry.element.disabled,
        hidden = entry.element.hidden,
    )

internal fun BrowserSession.capturePendingUpload(tab: TabState, ask: FileChooserAsk) {
    pendingUploadReadJob = scope.launch {
        val picked = runCatching {
            unquoteJsResult(
                driverFor(tab).evaluateJs(UploadTargeting.READ_PENDING_JS, 3_000),
            )
        }.getOrDefault("")
        val inputs = tab.lastEntries
            .filter { it.element.type == "file" }
            .map { uploadInputInfo(it) }
        val selector = when {
            inputs.any { it.selector == picked } -> picked
            else -> UploadTargeting.uniqueChooserMatch(
                inputs, ask.acceptTypes, ask.allowMultiple,
            )?.selector ?: picked
        }
        if (selector.isNotBlank()) rememberPendingUpload(tab, selector)
    }
}

internal fun BrowserSession.appendNotice(text: String) {
    agentTabNotice = listOfNotNull(agentTabNotice, text).joinToString("\n")
}

internal fun BrowserSession.consumeNotice(): String? = agentTabNotice.also { agentTabNotice = null }

internal fun BrowserSession.noAiTabSnapshot(): BrowserSnapshot {
    val active = viewedTab()
    val error = when {
        active != null && active.mode == TabMode.INCOGNITO ->
            "No AI tab is open, and the tab on screen is incognito, so it was not read. " +
                "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab."
        active != null && active.mode == TabMode.USER ->
            "No AI tab is open, and the tab on screen is the user's own private tab, " +
                "so it was not read. Next step: web_url (action 'current_tab' or 'new_tab') to open an " +
                "AI tab, or ask the user to enable With AI on their tab."
        else ->
            "No AI tab is open, so there is no page to read. Next step: " +
                "web_url (action 'current_tab' or 'new_tab') to open an AI tab."
    }
    return errorSnapshot(error)
}

fun BrowserSession.consumeSelectedTextForAi() {
    _selectedTextForAi.value = null
}

internal fun BrowserSession.blankSnapshot(): BrowserSnapshot =
    BrowserSnapshot("", "", "", false, null, tabs.value)

internal fun BrowserSession.errorSnapshot(error: String, changed: Boolean = false): BrowserSnapshot {
    val tab = agentTab()
    val stateLine = if (tab != null) {
        StateLine.build(
            loaded = !tab.loading,
            presentation = null,
            inViewCount = 0,
            belowTotal = 0,
        ) + if (_ownership.value == BrowserOwnership.Stopped || stopGuardActive()) {
            " \u00b7 browsing task stopped"
        } else {
            ""
        }
    } else {
        val aiTabs = tabsMap.values.count { it.mode == TabMode.AI_COLLAB }
        buildString {
            append(
                if (aiTabs == 0) "state: no AI tab open · presentation: not shared"
                else "state: AI tab not selected ($aiTabs AI tab(s) open) · presentation: not shared",
            )
            when {
                _ownership.value == BrowserOwnership.Stopped || stopGuardActive() ->
                    append(" · browsing task stopped")
                _ownership.value == BrowserOwnership.UserDriving ->
                    append(" · user is driving")
                else -> Unit
            }
        }
    }
    return BrowserSnapshot(
        tab?.url ?: "", tab?.title ?: "", "", changed, error, tabs.value,
        stateLine = stateLine, note = consumeNotice(), tabId = tab?.id,
        effect = BrowserEffect.REFUSED,
        presentation = if (tab == null) BrowserPresentation.NOT_SHARED
        else BrowserPresentation.DETACHED,
    )
}

internal fun BrowserSession.hostOf(url: String): String = try {
    normalizeBrowserHost(URI(url).host ?: "")
} catch (e: Exception) {
    ""
}

internal fun BrowserSession.originOf(url: String): String = try {
    val uri = URI(url)
    val port = if (uri.port == -1) "" else ":${uri.port}"
    "${uri.scheme?.lowercase()}://${uri.host?.lowercase()}$port"
} catch (e: Exception) {
    ""
}

internal fun BrowserSession.urlWithoutQuery(url: String): String = url.substringBefore('?').substringBefore('#')

internal fun BrowserSession.sameUrl(a: String, b: String): Boolean =
    a.trimEnd('/') == b.trimEnd('/')

internal class ScanResult(
    val url: String,
    val title: String,
    val entries: List<RefEntry>,
    val belowEntries: List<RefEntry>,
    val belowTotal: Int,
    val pageState: PageStateInfo?,
    val overlayCoverage: Double = 0.0,
    val overlayVideo: Boolean = false,
    val mediaLine: String? = null,
    val extraStateLines: List<String> = emptyList(),
    val presentation: BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT,
    val textBlocksCapped: Boolean = false,
    val loginFields: List<LoginFieldInfo> = emptyList(),
) {
    val allEntries: List<RefEntry> get() = entries + belowEntries
    val needsLoginDetails: Boolean
        get() = allEntries.any { it.element.isLocked }
}

internal class SettleOutcome(
    val settled: Boolean,
    val waitedMs: Long,
    val pageState: PageStateInfo?,
    val stillUpdating: Boolean = false,
    val reason: String = if (settled) "settled" else "still loading",
)

internal suspend fun BrowserSession.scanEntries(): ScanResult? {
    val tab = agentTab() ?: return null
    val driver = ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
    runCatching { driver.ensureViewport() }
    val presentation = runCatching { driver.presentation() }
        .getOrDefault(BrowserPresentation.DETACHED)
    val page = try {
        withTimeoutOrNull(SCAN_TIMEOUT_MS) { driver.scanPage() }
            ?: throw BrowserActionError(
                "The page did not answer within ${SCAN_TIMEOUT_MS / 1000} seconds " +
                    "when read (it may be busy or still loading). " +
                    "Wait a moment and read the page again.",
            )
    } catch (e: BrowserActionError) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw BrowserActionError(
            "Could not read the page: ${e.message ?: e.javaClass.simpleName}",
        )
    }
    val url = runCatching { driver.currentUrl() }.getOrDefault(tab.url)
    val title = runCatching { driver.currentTitle() }.getOrDefault(tab.title)
    tab.url = url
    tab.title = title
    val (belowItems, belowTotal) = BelowFoldMerger.mergeWithTotal(page.below)
    val all = tab.refMap.snapshot(page.elements + belowItems)
    tab.lastEntries = all
    tab.lastLoginFields = page.loginFields
    val pageState = PageStateInfo(
        readyState = page.readyState,
        quietMs = 0,
        viewportWidth = page.viewportWidth,
        viewportHeight = page.viewportHeight,
    ).takeIf { page.readyState.isNotBlank() || page.viewportWidth > 0 || page.viewportHeight > 0 }
    return ScanResult(
        url = url,
        title = title,
        entries = all.filter { !it.element.compact },
        belowEntries = all.filter { it.element.compact },
        belowTotal = belowTotal,
        pageState = pageState,
        overlayCoverage = page.overlayCoverage,
        overlayVideo = page.overlayVideo,
        mediaLine = MediaStatusLine.line(page),
        extraStateLines = buildList {
            if (page.fullscreen ||
                (_fullscreenView.value != null && fullscreenTabId == tab.id)
            ) {
                add("fullscreen: the page is in fullscreen")
            }
            _permissionAsk.value?.takeIf { it.tabId == tab.id }?.let { ask ->
                val kinds = ask.resources.mapNotNull { resourceKind(it) }
                    .map { it.name.lowercase().replace('_', ' ') }
                    .distinct()
                add(
                    "permission: ${kinds.joinToString(", ").ifBlank { "site" }} " +
                        "request from ${AddressInput.hostOf(ask.origin)} is waiting " +
                        "for the user; do not retry until they answer",
                )
            }
            _geolocationAsk.value?.takeIf { it.tabId == tab.id }?.let { ask ->
                add(
                    "permission: location request from " +
                        "${AddressInput.hostOf(ask.origin)} is waiting for the user; " +
                        "do not retry until they answer",
                )
            }
        },
        presentation = presentation,
        textBlocksCapped = page.textBlocksCapped,
        loginFields = page.loginFields,
    )
}

internal suspend fun BrowserSession.probePageState(
    tab: TabState,
    budgetMs: Long = SETTLE_UNKNOWN_MS,
): PageStateInfo? = try {
    runCatching { driverFor(tab).ensureViewport() }
    val raw = withTimeoutOrNull(budgetMs.coerceAtLeast(1)) {
        driverFor(tab).evaluateJs(PageStateProbe.PROBE_JS)
    } ?: return null
    PageStateProbe.parse(raw)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

internal fun BrowserSession.settleReason(state: PageStateInfo?): String = when {
    state == null -> "page state could not be read"
    !state.loaded -> "still loading (readyState=${state.readyState})"
    !state.hasViewport -> "loaded but viewport has no size"
    else -> "loaded but DOM did not go quiet"
}

internal suspend fun BrowserSession.awaitSettled(
    tab: TabState,
    deadlineMs: Long? = null,
    actionStartMs: Long = System.currentTimeMillis(),
): SettleOutcome {
    val start = System.currentTimeMillis()
    val deadline = deadlineMs ?: (start + settleTimeoutMs)
    var lastState: PageStateInfo? = null
    var unknownSince: Long? = null
    while (true) {
        val now = System.currentTimeMillis()
        val remaining = deadline - now
        if (remaining <= 0) {
            return SettleOutcome(false, now - start, lastState, reason = settleReason(lastState))
        }
        val state = probePageState(
            tab,
            budgetMs = minOf(SETTLE_UNKNOWN_MS, remaining),
        )
        val after = System.currentTimeMillis()
        val waited = after - start
        if (state == null) {
            val since = unknownSince ?: after.also { unknownSince = it }
            if (after - since >= settleUnknownMs || after >= deadline) {
                return SettleOutcome(false, waited, lastState, reason = "page state could not be read")
            }
            delay(minOf(settlePollMs, (deadline - after).coerceAtLeast(1)))
            continue
        }
        unknownSince = null
        lastState = state
        val quietSinceAction = after - actionStartMs >= settleQuietMs
        if (quietSinceAction && SnapshotReadiness.settled(
                state.loaded, state.quietMs, settleQuietMs,
                state.viewportWidth, state.viewportHeight,
            )
        ) {
            return SettleOutcome(true, waited, state, reason = "loaded and DOM quiet")
        }
        if (quietSinceAction && SnapshotReadiness.loadedAcceptable(
                state.loaded, waited, settleLoadedAcceptMs,
                state.viewportWidth, state.viewportHeight,
            )
        ) {
            return SettleOutcome(true, waited, state, stillUpdating = true, reason = "loaded but DOM still updating")
        }
        if (after >= deadline) {
            return SettleOutcome(false, waited, state, reason = settleReason(state))
        }
        delay(minOf(settlePollMs, (deadline - after).coerceAtLeast(1)))
    }
}

internal suspend fun BrowserSession.settleForRead(tab: TabState): SettleOutcome? {
    if (tab.url.isBlank() || tab.url == "about:blank") {
        if (tab.pendingRestoreUrl == null) return null
    }
    if (tab.discarded || tab.pendingRestoreUrl != null) {
        ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
        if (tab.loading) {
            val outcome = SettleOutcome(
                false, settleTimeoutMs, probePageState(tab),
                reason = "restored page did not finish loading",
            )
            handleUnsettled(tab, outcome)
            return outcome
        }
    }
    val deadline = System.currentTimeMillis() + settleTimeoutMs
    val outcome = awaitSettled(
        tab,
        deadlineMs = deadline,
        actionStartMs = System.currentTimeMillis() - settleQuietMs,
    )
    handleUnsettled(tab, outcome)
    tab.loading = !outcome.settled && outcome.pageState?.loaded != true
    updateTabsFlow()
    return outcome
}

internal suspend fun BrowserSession.scanCurrentTab(
    actionKey: Pair<String, Int?>?,
    settle: SettleOutcome? = null,
    note: String? = null,
    forceFull: Boolean = false,
    effectHint: BrowserEffect? = null,
    actionEvents: List<BrowserActionEvent> = emptyList(),
    deliveredAction: Boolean = false,
): BrowserSnapshot {
    val tabBefore = agentTab() ?: return noAiTabSnapshot()
    val previousUrl = tabBefore.url
    val previousDelivered = tabBefore.lastDeliveredSnapshotText
    val scanned = try {
        scanEntries()
    } catch (e: BrowserActionError) {
        val cause = e.message ?: "Could not read the page."
        if (deliveredAction && actionKey != null) {
            return BrowserSnapshot(
                tabBefore.url, tabBefore.title, "", changed = false,
                error = null, tabs = tabs.value,
                note = listOfNotNull(
                    note,
                    "${actionKey.first.replace('_', ' ')} delivered; " +
                        "the page state could not be read afterwards: $cause " +
                        "Do not repeat the action; read the page to check its state.",
                ).joinToString("\n"),
                tabId = tabBefore.id,
                effect = BrowserEffect.DELIVERED,
            )
        }
        return errorSnapshot(cause)
    } ?: return noAiTabSnapshot()
    val tab = agentTab() ?: return noAiTabSnapshot()
    val (fullText, longBlocks) = SnapshotBuilder.buildWithBlocks(
        scanned.url, scanned.title, scanned.entries,
        belowEntries = scanned.belowEntries, belowTotal = scanned.belowTotal,
        textBlocksCapped = scanned.textBlocksCapped,
    )
    val delivery = SnapshotDelta.deliver(
        previousDelivered, fullText,
        forceFull || forceFullNextSnapshot,
    )
    forceFullNextSnapshot = false
    val changed = delivery.changed
    computeChanged(tab, actionKey, fullText)
    tab.lastDeliveredSnapshotText = fullText
    val pageState = scanned.pageState ?: settle?.pageState
    val loaded = pageState?.loaded ?: !tab.loading
    val presentation = scanned.presentation
    val navigated = scanned.url.isNotBlank() && previousUrl.isNotBlank() &&
        scanned.url != previousUrl
    val effect = effectHint ?: when {
        actionKey == null -> BrowserEffect.READ
        navigated -> BrowserEffect.NAVIGATED
        actionEvents.isNotEmpty() -> BrowserEffect.EVENT
        changed -> BrowserEffect.PAGE_CHANGED
        actionKey != null -> BrowserEffect.DELIVERED
        else -> BrowserEffect.READ
    }
    val effectiveNote = listOfNotNull(
        consumeNotice(),
        note,
        if (actionKey != null) {
            ActionEventDiff.renderEffect(
                action = actionKey.first.replace('_', ' '),
                events = actionEvents,
                pageChanged = changed,
                navigated = navigated,
            )
        } else null,
    ).joinToString("\n").ifBlank { null }
    if (pageState != null && SnapshotReadiness.notReady(
            pageState.viewportWidth, pageState.viewportHeight, scanned.entries.size,
        )
    ) {
        return BrowserSnapshot(
            scanned.url, scanned.title, delivery.text, changed,
            if (deliveredAction) null else SnapshotReadiness.NOT_READY_ERROR,
            tabs.value,
            stateLine = buildString {
                append(
                    "state: not ready · presentation: ${presentation.label} " +
                        "(viewport has no size) · 0 elements in view · " +
                        "${scanned.belowTotal} more below",
                )
                scanned.mediaLine?.let { append("\n").append(it) }
                scanned.extraStateLines.forEach { append("\n").append(it) }
                popupEvents.drainLines().forEach { append("\n").append(it) }
            },
            note = if (deliveredAction) {
                listOfNotNull(
                    effectiveNote,
                    "The page state could not be read afterwards: " +
                        "${SnapshotReadiness.NOT_READY_ERROR} " +
                        "Do not repeat the action; read the page to check its state.",
                ).joinToString("\n")
            } else effectiveNote,
            tabId = tab.id,
            effect = if (deliveredAction) BrowserEffect.DELIVERED
                else BrowserEffect.REFUSED,
            presentation = presentation,
            longBlocks = longBlocks,
            needsLoginDetails = scanned.needsLoginDetails,
        )
    }
    val stateLine = buildString {
        append(
            StateLine.build(
                loaded = loaded,
                stillLoadingWaitedSec = if (settle != null && !settle.settled) {
                    (settle.waitedMs / 1000).toInt().coerceAtLeast(1)
                } else null,
                presentation = presentation.label,
                inViewCount = scanned.entries.size,
                belowTotal = scanned.belowTotal,
            ),
        )
        if (settle != null) {
            append(" · readiness: ${settle.reason}")
            if (!settle.settled) {
                append("; snapshot may be incomplete, do not treat it as final")
            }
        }
        if (scanned.url.isBlank() || scanned.url == "about:blank") {
            append(
                "\nThis AI tab is blank: no page is open in it yet. " +
                    "Next step: web_url action 'current_tab' to open a page; do not probe further.",
            )
        }
        scanned.mediaLine?.let { append("\n").append(it) }
        scanned.extraStateLines.forEach { append("\n").append(it) }
        StateLine.emptyReason(loaded, presentation.label, scanned.entries.size, scanned.belowTotal)
            ?.let { append("\n").append(it) }
        OverlayDetector.line(scanned.overlayCoverage, scanned.overlayVideo)
            ?.let { append("\n").append(it) }
        tab.pendingRedirectLine?.let {
            append("\n").append(it)
            tab.pendingRedirectLine = null
        }
        popupEvents.drainLines().forEach { append("\n").append(it) }
        synchronized(downloadLines) {
            while (downloadLines.isNotEmpty()) {
                append("\n").append(downloadLines.removeFirst())
            }
        }
    }
    val snap = BrowserSnapshot(
        scanned.url, scanned.title, delivery.text, changed, null, tabs.value,
        stateLine = stateLine, note = effectiveNote, tabId = tab.id,
        effect = effect, presentation = presentation,
        longBlocks = longBlocks,
        needsLoginDetails = scanned.needsLoginDetails,
    )
    updateTabsFlow()
    detectLogin(tab, scanned.allEntries, scanned.url, scanned.loginFields)
    return snap
}

internal fun BrowserSession.computeChanged(tab: TabState, actionKey: Pair<String, Int?>?, text: String): Boolean {
    val sameText = tab.lastSnapshotText == text
    if (actionKey != null && tab.lastActionKey == actionKey && sameText) {
        tab.noChangeCount++
        _noChangeRepeatCount.value = tab.noChangeCount
    } else {
        tab.noChangeCount = 0
        _noChangeRepeatCount.value = 0
    }
    tab.lastActionKey = actionKey ?: tab.lastActionKey
    tab.lastSnapshotText = text
    return !sameText
}

internal fun BrowserSession.recordFailure(tab: TabState, key: String, cause: String) {
    if (tab.failureKey == key) tab.failureCount++ else {
        tab.failureKey = key
        tab.failureCount = 1
    }
    tab.failureCause = cause
}

internal fun BrowserSession.clearFailure(tab: TabState, key: String) {
    if (tab.failureKey == key) {
        tab.failureKey = null
        tab.failureCount = 0
        tab.failureCause = null
    }
}

internal fun BrowserSession.stopGuardActive(): Boolean =
    stoppedForRunKey != null &&
        (stoppedForRunKey!!.isEmpty() || stoppedForRunKey == lastAgentRunKey)

internal fun BrowserSession.syncAgentWebSessionTouchLock() {
    drivers.entries.forEach { (tabId, driver) ->
        driver.setAgentWebSessionTouchLocked(
            tabId == viewedTabIdInternal &&
                AgentWebSessionPolicy.isAgentUsingWebOnViewedTab(
                    taskActive = _taskBrief.value != null,
                    ownership = _ownership.value,
                    viewedTabId = viewedTabIdInternal,
                    agentTabId = agentTabIdInternal,
                ),
        )
    }
}

suspend fun BrowserSession.awaitTakeoverResumed(runKey: String): Long {
    val startedAt = System.currentTimeMillis()
    awaitingUser {
        combine(_takeoverPause, _ownership, _taskBrief) { pause, ownership, task ->
            pause == null || (pause.runKey != null && pause.runKey != runKey) ||
                task == null || ownership == BrowserOwnership.Stopped
        }.first { it }
    }
    return System.currentTimeMillis() - startedAt
}

fun BrowserSession.takeoverPausedSubAgent(): Pair<String, Long>? {
    val pause = takeoverPause ?: return null
    val runKey = pause.runKey ?: return null
    if (!runKey.startsWith("sub:")) return null
    val agentId = runKey.removePrefix("sub:").substringBefore(':')
    return agentId to pause.startedAtMs
}

fun BrowserSession.liveTaskForTab(tabId: String?): LiveBrowserTask? {
    if (tabId == null || _taskBrief.value == null) return null
    val live = _liveBrowserTask.value ?: return null
    if (live.tabId != tabId) return null
    if (browserOwnerRunKey != null && live.runKey != browserOwnerRunKey) {
        return null
    }
    return live
}

internal fun BrowserSession.syncLiveTaskTab() {
    val live = _liveBrowserTask.value ?: return
    if (_taskBrief.value == null) return
    if (live.tabId != agentTabIdInternal) {
        _liveBrowserTask.value = live.copy(tabId = agentTabIdInternal)
    }
    _liveBrowserTask.value?.let { noteLiveBrowserTaskForPreview(it) }
}

fun BrowserSession.enqueueDirectOrder(
    tabId: String?,
    kind: DirectOrderKind,
    userText: String,
    pageContent: String? = null,
    pageUrl: String = "",
    imagePaths: List<String> = emptyList(),
    expectedRunKey: String? = null,
): DirectBrowserOrder? {
    val live = liveTaskForTab(tabId) ?: return null
    if (expectedRunKey != null && live.runKey != expectedRunKey) return null
    if (userText.isBlank() && pageContent.isNullOrBlank() &&
        imagePaths.isEmpty()
    ) {
        return null
    }
    val order = DirectBrowserOrder(
        id = java.util.UUID.randomUUID().toString(),
        runKey = live.runKey,
        conversationId = live.conversationId,
        turnId = live.turnId,
        turnNo = live.turnNo,
        agentId = live.agentId,
        agentName = live.agentName,
        kind = kind,
        userText = userText,
        pageContent = pageContent,
        pageUrl = pageUrl,
        imagePaths = imagePaths,
    )
    synchronized(directOrdersLock) {
        directOrdersByRun.getOrPut(live.runKey) { mutableListOf() } += order
    }
    auditLog.log(
        sessionId, "direct_order",
        mapOf("kind" to kind.name, "agent" to live.agentName),
    )
    return order
}

fun BrowserSession.hasDirectOrders(runKey: String): Boolean =
    synchronized(directOrdersLock) {
        directOrdersByRun[runKey]?.any { !it.delivered } == true
    }

fun BrowserSession.drainDirectOrders(
    runKey: String,
): List<DirectBrowserOrder> = synchronized(directOrdersLock) {
    val orders = directOrdersByRun[runKey] ?: return emptyList()
    val pending = orders.filter { !it.delivered }
    if (pending.isEmpty()) return emptyList()
    val deliveredIds = pending.map { it.id }.toSet()
    for (i in orders.indices) {
        if (orders[i].id in deliveredIds) {
            orders[i] = orders[i].copy(delivered = true)
        }
    }
    pending.map { it.copy(delivered = true) }
}

fun BrowserSession.finishDirectOrders(
    runKey: String,
): List<DirectBrowserOrder> = synchronized(directOrdersLock) {
    directOrdersByRun.remove(runKey)?.toList() ?: emptyList()
}

internal suspend fun BrowserSession.awaitAgentDriving(): String? {
    var waited = false
    while (true) {
        when {
            _ownership.value == BrowserOwnership.Stopped || stopGuardActive() ->
                return STOPPED_MESSAGE
            takeoverPause != null && _taskBrief.value != null -> {
                waited = true
                awaitingUser {
                    combine(_takeoverPause, _ownership, _taskBrief) { pause, ownership, task ->
                        pause == null || task == null ||
                            ownership == BrowserOwnership.Stopped
                    }.first { it }
                }
                if (_taskBrief.value == null ||
                    _ownership.value == BrowserOwnership.Stopped
                ) {
                    return STOPPED_MESSAGE
                }
            }
            _ownership.value == BrowserOwnership.CheckingChanges -> {
                waited = true
                awaitingUser {
                    withTimeoutOrNull(approvalTimeoutMs) {
                        _ownership.first {
                            it != BrowserOwnership.CheckingChanges
                        }
                    }
                } ?: return "The browser was handed back but checking " +
                    "what changed did not finish, so this step was not done."
            }
            _ownership.value == BrowserOwnership.UserDriving &&
                (_taskBrief.value != null || takeoverActive) -> {
                waited = true
                val generation = taskGeneration
                val next = awaitingUser {
                    withTimeoutOrNull(approvalTimeoutMs) {
                        _ownership.first {
                            it != BrowserOwnership.UserDriving
                        }
                    }
                } ?: return "The agent waited ${approvalTimeoutMs / 60000} " +
                    "minutes while you were driving and stopped waiting, " +
                    "so this step was not done. Hand back or ask again."
                if (generation != taskGeneration || _taskBrief.value == null) {
                    return STOPPED_MESSAGE
                }
                if (next == BrowserOwnership.Paused && takeoverActive &&
                    _takeoverExpired.value
                ) {
                    val after = awaitingUser {
                        withTimeoutOrNull(approvalTimeoutMs) {
                            _ownership.first {
                                it != BrowserOwnership.Paused
                            }
                        }
                    } ?: return "The takeover timed out and the agent " +
                        "stopped waiting, so this step was not done. " +
                        "Hand back or ask again."
                    if (generation != taskGeneration ||
                        _taskBrief.value == null
                    ) {
                        return STOPPED_MESSAGE
                    }
                    if (after == BrowserOwnership.Stopped) {
                        return STOPPED_MESSAGE
                    }
                }
            }
            waited && _taskBrief.value == null -> return STOPPED_MESSAGE
            else -> return null
        }
    }
}

internal suspend fun BrowserSession.heldTaskDescription(): String {
    val live = _liveBrowserTask.value
    if (live == null) return "another agent task"
    val title = runCatching {
        conversationTitle?.invoke(live.conversationId)
    }.getOrNull()
    return "${live.agentName} in session " +
        LiveTaskText.sessionTurnLabel(title, live.turnNo)
}

suspend fun BrowserSession.beginAgentRun(
    runKey: String?,
    conversationId: String? = null,
    explicitUserTask: Boolean = false,
    taskStartedAtMs: Long = 0L,
    agentId: String? = null,
    agentName: String = "Main",
    turnId: String = "",
    turnNo: Int = 0,
): String? {
    val ownerKey = conversationId?.let { "conversation:$it" } ?: runKey
    var waitedForTakeover = false
    var waitedSameOwnerPause = false
    while (true) {
        val pause = takeoverPause
        if (pause == null || _taskBrief.value == null) break
        if (runKey != null && runKey == pause.runKey) {
            awaitTakeoverResumed(runKey)
            if (_taskBrief.value == null ||
                _ownership.value == BrowserOwnership.Stopped
            ) {
                return STOPPED_MESSAGE
            }
            continue
        }
        val explicitNewTask = explicitUserTask &&
            taskStartedAtMs > pause.startedAtMs &&
            ownerKey != null && ownerKey == browserOwnerKey
        if (!explicitNewTask) {
            waitedForTakeover = true
            if (ownerKey != null && ownerKey == browserOwnerKey) {
                waitedSameOwnerPause = true
            }
            if (conversationId != null &&
                ownerKey != browserOwnerKey
            ) {
                val held = heldTaskDescription()
                _heldBrowserTaskNotices.value =
                    _heldBrowserTaskNotices.value + (conversationId to
                        BrowserWaiting(
                            "The browser is held by $held, and the " +
                                "user is driving it. This web work " +
                                "will start after the user hands " +
                                "back, or after that task is stopped.",
                            conversationId,
                            canStopBrowserTask = true,
                        ))
            }
            try {
                awaitingUser {
                    _takeoverPause.first { it == null }
                }
            } finally {
                if (conversationId != null) {
                    _heldBrowserTaskNotices.value =
                        _heldBrowserTaskNotices.value - conversationId
                }
            }
            continue
        }
        val pausedRunKey = pause.runKey
        val previousRunKey = lastAgentRunKey
        val previousOwnerRunKey = browserOwnerRunKey
        if (runKey != null) {
            lastAgentRunKey = runKey
            browserOwnerRunKey = runKey
        }
        val stopped = if (pausedRunKey == null || pausedRunKey == runKey) {
            true
        } else {
            try {
                onUserStopBrowser?.invoke(pausedRunKey) ?: true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }
        if (!stopped) {
            lastAgentRunKey = previousRunKey
            browserOwnerRunKey = previousOwnerRunKey
            return "The previous web agent did not stop, so this web action " +
                "was not run. The user is still driving the browser; do not " +
                "retry in a loop."
        }
        if (takeoverPause == pause) {
            takeoverPause = null
            takeoverActive = false
            timerJob?.cancel()
            _takeoverExpired.value = false
            _loginManualTyping.value = false
            _ownership.value = BrowserOwnership.AgentDriving
            updateTabsFlow()
        }
        break
    }
    if (waitedForTakeover && waitedSameOwnerPause &&
        _taskBrief.value == null &&
        lastTaskEndKind == AgentRunEnd.USER_STOP
    ) {
        return STOPPED_MESSAGE
    }
    if (browserOwnerKey != null && ownerKey != null &&
        browserOwnerKey != ownerKey && _taskBrief.value != null
    ) {
        return "The browser is held by ${heldTaskDescription()}, so this " +
            "web action was not run. Do not retry in a loop; wait for " +
            "that task to finish, or tell the user they can stop that " +
            "task in the browser."
    }
    val previousRunKey = lastAgentRunKey
    if (runKey != null) lastAgentRunKey = runKey
    if (conversationId != null) currentConversationId = conversationId
    if (ownerKey != null) {
        browserOwnerKey = ownerKey
        browserOwnerRunKey = runKey
    }
    val isNewRun = runKey != null && runKey != previousRunKey
    if (isNewRun) lockedAttemptCounter.reset(runKey)
    if (isNewRun && runKey != stoppedForRunKey) {
        val wasStopped = _ownership.value == BrowserOwnership.Stopped
        stoppedForRunKey = null
        if (wasStopped) startTask("Browsing task")
    }
    if (runKey != null && conversationId != null) {
        val previous = _liveBrowserTask.value
        _liveBrowserTask.value = LiveBrowserTask(
            runKey = runKey,
            conversationId = conversationId,
            turnId = turnId.ifBlank {
                previous?.takeIf { it.runKey == runKey }?.turnId ?: ""
            },
            turnNo = if (turnNo != 0) turnNo
            else previous?.takeIf { it.runKey == runKey }?.turnNo ?: 0,
            agentId = agentId,
            agentName = agentName,
            tabId = agentTabIdInternal,
        )
        _liveBrowserTask.value?.let { noteLiveBrowserTaskForPreview(it) }
    }
    return null
}

fun BrowserSession.reopenAfterStop() {
    if (_ownership.value != BrowserOwnership.Stopped) return
    stoppedForRunKey = null
    _liveBrowserTask.value = null
    _taskBrief.value = null
    _ownership.value = BrowserOwnership.Paused
    auditLog.log(sessionId, "reopen_after_stop", emptyMap())
}

internal fun BrowserSession.ensureAgentTask(createTabIfMissing: Boolean = true) {
    if (takeoverPause != null && _taskBrief.value != null) return
    if (_ownership.value == BrowserOwnership.UserDriving && takeoverActive &&
        _taskBrief.value != null
    ) return
    val startingTask = _taskBrief.value == null
    if (startingTask) {
        _taskBrief.value = "Browsing task"
        sessionId = auditLog.startSession()
        auditLog.log(sessionId, "task_start", mapOf("implicit" to "true"))
        appendNotice(browserGlance())
        viewedTab()?.takeIf { isAgentVisible(it) }?.let { setAgentTab(it) }
    }
    if (_ownership.value != BrowserOwnership.AgentDriving) {
        _ownership.value = BrowserOwnership.AgentDriving
    }
    val existing = agentTab()
    if (existing != null) {
        setAgentTab(existing)
        if (startingTask && viewedTab()?.mode != TabMode.AI_COLLAB) {
            appendNotice(
                "Continuing on the AI tab in the background; the tab on screen " +
                    "was not read or switched.",
            )
        }
        updateTabsFlow()
        return
    }
    if (createTabIfMissing) {
        val tab = TabState(newTabId(), TabMode.AI_COLLAB)
        tab.ownerConversationId = currentConversationId
        tabsMap[tab.id] = tab
        showNewAgentTab(tab)
        appendNotice(
            "A new AI tab was created for this task and shown on screen.",
        )
        updateTabsFlow()
        persistSession()
    }
}

internal suspend fun BrowserSession.act(
    action: String,
    ref: Int?,
    auditDetail: () -> Map<String, String> = { emptyMap() },
    reportNavigation: Boolean = false,
    actionParams: String = "",
    targetNote: () -> String? = { null },
    block: suspend (TabState) -> Unit,
): BrowserSnapshot {
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    ensureAgentTask(createTabIfMissing = false)
    if (!awaitLoginGateIfNeeded()) return errorSnapshot(loginTimeoutMessage())
    awaitAgentDriving()?.let { return errorSnapshot(it) }
    val tab = agentTab()
        ?: return noAiTabSnapshot()
    ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
    val failureKey = "$action:${ref ?: ""}:$actionParams:${tab.url}"
    val lockedRefTarget = action in setOf("click", "fill", "select") &&
        ref?.let { tab.refMap.resolve(it)?.isLocked } == true
    if (!lockedRefTarget && tab.failureKey == failureKey &&
        BrowserCircuitBreaker.shouldRefuse(tab.failureCount)
    ) {
        return errorSnapshot(
            BrowserCircuitBreaker.refusal(
                if (ref != null) "$action ref=$ref" else action,
                tab.failureCause ?: "the action could not be delivered",
            ),
        )
    }
    if (quickBatchActive && ref != null) {
        val fresh = freshRef(ref)
        if (fresh != null && !fresh.exists) {
            return errorSnapshot(
                "ref $ref is stale or not found on the current " +
                    "page. Re-read the page to get fresh references.",
            )
        }
        val freshElement = fresh?.entry?.element
        if (freshElement?.isLocked == true) {
            val route = when (action) {
                "fill" -> LockedRoute.FILL
                "select" -> LockedRoute.SELECT
                else -> LockedRoute.REF_TAP
            }
            return errorSnapshot(
                lockedFieldGate(route, freshElement)
                    ?: LockedFieldGate.message(
                        route, "password", attempt = 0,
                    ),
            )
        }
    }
    tab.redirects.reset()
    tab.redirects.record(tab.url)
    val eventBaseline = captureActionBaseline(tab)
    val clipboardWatch = ClipboardWatch(appContext)
    val hostBefore = hostOf(tab.url)
    val urlBefore = runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
    val actionStartMs = System.currentTimeMillis()
    signalActionExecuted()
    try {
        withTimeout(ACTION_TIMEOUT_MS) { block(tab) }
    } catch (e: TimeoutCancellationException) {
        clipboardWatch.stop()
        recordFailure(tab, failureKey, "it timed out after 30 seconds")
        return errorSnapshot("Timed out after 30 seconds while trying to $action.")
    } catch (e: CancellationException) {
        clipboardWatch.stop()
        throw e
    } catch (e: Exception) {
        clipboardWatch.stop()
        if (e !is BrowserActionError || !e.lockedFieldBlocked) {
            recordFailure(
                tab, failureKey,
                e.message ?: "it failed with ${e.javaClass.simpleName}",
            )
        }
        return errorSnapshot(e.message ?: "Could not $action.")
    }
    stepCounter++
    _stepIndex.value = stepCounter
    auditLog.log(sessionId, action, auditDetail())
    if (quickBatchActive) {
        val urlNow = runCatching { driverFor(tab).currentUrl() }
            .getOrDefault(tab.url)
        val hostNow = hostOf(urlNow)
        if (hostNow.isNotBlank() && hostNow != hostBefore) {
            val access = ensureSiteAccess(
                hostNow,
                objectDetail = "The page moved to $hostNow.",
            )
            if (!access.isApproved) {
                run {
                    clipboardWatch.stop()
                    if (awaitAgentDriving() == null) {
                        runCatching { driverFor(tab).goBack() }
                    }
                    return errorSnapshot(
                        "The $action was delivered and led to " +
                            "$hostNow. " + siteDeniedMessage(hostNow),
                    )
                }
            }
        }
        clipboardWatch.stop()
        clearFailure(tab, failureKey)
        val navigatedNow = reportNavigation &&
            urlNow.isNotBlank() && urlNow != urlBefore
        val quickNote = listOfNotNull(
            runCatching { targetNote() }.getOrNull(),
            if (navigatedNow) {
                "navigated: $urlBefore -> $urlNow"
            } else {
                null
            },
        ).joinToString("\n").ifBlank { null }
        return quickDeliveredSnapshot(
            tab = tab,
            url = urlNow,
            title = runCatching { driverFor(tab).currentTitle() }
                .getOrDefault(tab.title),
            note = quickNote,
            effect = if (navigatedNow) {
                BrowserEffect.NAVIGATED
            } else {
                BrowserEffect.DELIVERED
            },
            changed = navigatedNow,
        )
    }
    val settleOutcome = awaitSettled(tab, actionStartMs = actionStartMs)
    handleUnsettled(tab, settleOutcome)
    val urlAfterAction = runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
    val hostAfter = hostOf(urlAfterAction)
    if (hostAfter.isNotBlank() && hostAfter != hostBefore) {
        val access = ensureSiteAccess(
            hostAfter,
            objectDetail = "The page moved to $hostAfter.",
        )
        if (!access.isApproved) {
            run {
                if (awaitAgentDriving() == null) {
                    runCatching { driverFor(tab).goBack() }
                }
                return errorSnapshot(
                    "The $action was delivered and led to $hostAfter. " +
                        siteDeniedMessage(hostAfter),
                )
            }
        }
    }
    awaitAgentDriving()?.let {
        clipboardWatch.stop()
        return errorSnapshot(it)
    }
    val navigated = reportNavigation &&
        urlAfterAction.isNotBlank() && urlAfterAction != urlBefore
    val mediaNote = if (navigated) {
        runCatching { driverFor(tab).autoPlayGatedMedia() }.getOrNull()
    } else null
    val note = listOfNotNull(
        runCatching { targetNote() }.getOrNull(),
        if (navigated) "navigated: $urlBefore -> $urlAfterAction" else null,
        mediaNote,
    ).joinToString("\n").ifBlank { null }
    val eventAfter = captureActionBaseline(tab)
    val actionEvents = ActionEventDiff.diff(
        eventBaseline, eventAfter,
        clipboardListenerFired = clipboardWatch.fired,
    )
    clipboardWatch.stop()
    val snapshot = scanCurrentTab(
        action to ref, settle = settleOutcome, note = note,
        actionEvents = actionEvents, deliveredAction = true,
    )
    if (snapshot.ok) clearFailure(tab, failureKey)
    return snapshot
}

internal suspend fun BrowserSession.captureActionBaseline(tab: TabState): ActionEventBaseline {
    val probe = runCatching { driverFor(tab).actionProbe() }.getOrDefault(ActionProbe())
    return ActionEventBaseline(
        clipboardToken = clipboardToken(),
        mediaPlaying = probe.mediaPlaying,
        mediaState = probe.mediaState,
        mediaMuted = probe.mediaMuted,
        fullscreen = probe.fullscreen ?:
            (_fullscreenView.value != null && fullscreenTabId == tab.id),
        permissionPending = _permissionAsk.value?.tabId == tab.id ||
            _geolocationAsk.value?.tabId == tab.id,
        downloads = store?.downloads()?.associate { it.id to it.status.name } ?: emptyMap(),
        tabIds = tabsMap.keys.toSet(),
        dialogOpen = _jsDialogAsk.value != null,
        fileChooserOpen = _fileChooserAsk.value != null,
        focusedLabel = probe.focusedLabel,
        chosenFileCount = probe.chosenFileCount,
        scrollX = probe.scrollX,
        scrollY = probe.scrollY,
    )
}

internal fun BrowserSession.clipboardToken(): String? {
    val ctx = appContext ?: return null
    return runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return null
        val text = clip.getItemAt(0)?.coerceToText(ctx)?.toString() ?: return null
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

internal class ClipboardWatch(context: Context?) {
    @Volatile var fired: Boolean = false
        private set
    private val manager: ClipboardManager? = context?.let {
        runCatching {
            it.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        }.getOrNull()
    }
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { fired = true }

    init {
        runCatching { manager?.addPrimaryClipChangedListener(listener) }
    }

    fun stop() {
        runCatching { manager?.removePrimaryClipChangedListener(listener) }
    }
}

internal fun BrowserSession.resolveRef(tab: TabState, ref: Int): RefEntry =
    tab.refMap.resolve(ref)?.let { RefEntry(ref, it) }
        ?: throw BrowserActionError(
            "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
        )

internal fun BrowserSession.identityOf(
    element: com.example.byokchat.tools.DistilledElement,
): FieldIdentity = FieldIdentity(
    label = element.label,
    placeholder = element.placeholder,
    name = element.fieldName,
    id = element.fieldId,
    autocomplete = element.autocomplete,
    ariaLabel = element.ariaLabel,
    type = element.type,
    lockedKind = element.sensitiveKind,
    formKey = element.formKey,
    selector = element.selector,
)

internal fun BrowserSession.neverFillError(
    element: com.example.byokchat.tools.DistilledElement,
): BrowserActionError? {
    val result = FieldFillingRules.decide(
        identityOf(element), fieldFillingRules(), siteGranted = true,
    )
    return if (result.decision == FillGateDecision.NEVER) {
        BrowserActionError(
            "Your field filling rule says never fill " +
                "\"${result.rule?.label ?: element.label}\".",
        )
    } else {
        null
    }
}

internal fun BrowserSession.lockedFieldGate(
    route: LockedRoute,
    lockedKind: String?,
): String? {
    if (lockedKind == null) return null
    val attempt = lockedAttemptCounter.record(
        browserOwnerRunKey ?: lastAgentRunKey,
    )
    auditLog.log(
        sessionId, "locked_field_blocked",
        mapOf(
            "route" to route.name.lowercase(),
            "kind" to lockedKind,
            "attempts" to attempt.toString(),
        ),
    )
    if (attempt >= LockedFieldGate.MAX_ATTEMPTS) {
        val message = LockedFieldGate.stopMessage()
        _notice.value = BrowserNotice(message)
        stop()
        return message
    }
    return LockedFieldGate.message(route, lockedKind, attempt)
}

internal fun BrowserSession.lockedFieldGate(
    route: LockedRoute,
    identity: FieldIdentity,
): String? = lockedFieldGate(
    route,
    identity.lockedKind,
)

internal fun BrowserSession.lockedFieldGate(
    route: LockedRoute,
    element: com.example.byokchat.tools.DistilledElement,
): String? = lockedFieldGate(
    route,
    if (element.isLocked) {
        element.sensitiveKind ?: "password"
    } else {
        null
    },
)

suspend fun BrowserSession.currentUrl(): String {
    val tab = agentTab() ?: return ""
    if (tab.discarded || tab.pendingRestoreUrl != null) return tab.url
    return runCatching { driverFor(tab).currentUrl() }.getOrDefault(tab.url)
}

suspend fun BrowserSession.currentTitle(): String {
    val tab = agentTab() ?: return ""
    if (tab.discarded || tab.pendingRestoreUrl != null) return tab.title
    return runCatching { driverFor(tab).currentTitle() }.getOrDefault(tab.title)
}

fun BrowserSession.currentUrlNow(): String = agentTab()?.url ?: ""

fun BrowserSession.currentTitleNow(): String = agentTab()?.title ?: ""

fun BrowserSession.currentRefs(): List<RefEntry> = agentTab()?.lastEntries ?: emptyList()

suspend fun BrowserSession.resolvePickedRefs(picked: List<PickedElement>): Map<String, Int> {
    val viewed = viewedTab() ?: return emptyMap()
    if (viewed.mode != TabMode.AI_COLLAB || agentTab()?.id != viewed.id) {
        return emptyMap()
    }
    val scanned = runCatching { scanEntries() }.getOrNull() ?: return emptyMap()
    return picked.mapNotNull { el ->
        ElementPickerText.resolveRef(el, scanned.allEntries)?.let { el.id to it }
    }.toMap()
}

suspend fun BrowserSession.startTask(taskBrief: String) {
    if (takeoverPause != null && _taskBrief.value != null) return
    if (_ownership.value == BrowserOwnership.UserDriving && takeoverActive &&
        _taskBrief.value != null
    ) return
    takeoverActive = false
    takeoverPause = null
    _liveBrowserTask.value = null
    lockedAttemptCounter.reset(browserOwnerRunKey ?: lastAgentRunKey)
    taskGeneration++
    loginGate?.complete(LoginResolution.Skipped)
    loginGate = null
    passwordController.agentStopped()
    _loginManualTyping.value = false
    _pendingScriptApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
    _pendingScriptApproval.value = null
    _pendingSiteApproval.value?.result?.complete(null)
    _pendingSiteApproval.value = null
    _pendingSensitiveApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
    _pendingSensitiveApproval.value = null
    _pendingOnboarding.value?.result?.complete(null)
    _pendingOnboarding.value = null
    _pendingLoginOffer.value?.result?.complete(null)
    _pendingLoginOffer.value = null
    _pendingUserScriptApproval.value?.result?.complete(UserScriptApprovalOutcome.Cancelled)
    _pendingUserScriptApproval.value = null
    timerJob?.cancel()
    _takeoverExpired.value = false
    stepCounter = 0
    _stepIndex.value = 0
    _noChangeRepeatCount.value = 0
    tabsMap.values.filter { it.mode == TabMode.AI_COLLAB }.forEach { tab ->
        tab.refMap.reset()
        tab.lastEntries = emptyList()
        tab.lastSnapshotText = null
        tab.lastDeliveredSnapshotText = null
        tab.lastActionKey = null
        tab.noChangeCount = 0
        tab.failureKey = null
        tab.failureCount = 0
    }
    sessionId = auditLog.startSession()
    _taskBrief.value = taskBrief
    _ownership.value = BrowserOwnership.AgentDriving
    appendNotice(browserGlance())
    ensureAgentTask()
    updateTabsFlow()
}

fun BrowserSession.endAgentRun(runKey: String?, kind: AgentRunEnd) {
    if (runKey != null && browserOwnerRunKey != null && runKey != browserOwnerRunKey &&
        _taskBrief.value != null
    ) {
        syncAgentWebSessionTouchLock()
        return
    }
    if (_taskBrief.value == null && _ownership.value != BrowserOwnership.AgentDriving &&
        _ownership.value != BrowserOwnership.Stopped
    ) {
        if (runKey == lastAgentRunKey) lastAgentRunKey = null
        syncAgentWebSessionTouchLock()
        return
    }
    closeBrowserTask(kind)
}

internal fun BrowserSession.closeBrowserTask(kind: AgentRunEnd) {
    finishBrowserPreview(kind)
    lastTaskEndKind = kind
    _lastTaskFinishedAt.value =
        if (kind == AgentRunEnd.NORMAL) System.currentTimeMillis() else null
    taskGeneration++
    loginGate?.complete(LoginResolution.Skipped)
    loginGate = null
    passwordController.agentStopped()
    _loginManualTyping.value = false
    _pendingScriptApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
    _pendingScriptApproval.value = null
    _pendingSiteApproval.value?.result?.complete(null)
    _pendingSiteApproval.value = null
    _pendingSensitiveApproval.value?.result?.complete(ApprovalOutcome.Cancelled)
    _pendingSensitiveApproval.value = null
    _pendingOnboarding.value?.result?.complete(null)
    _pendingOnboarding.value = null
    _pendingLoginOffer.value?.result?.complete(null)
    _pendingLoginOffer.value = null
    _pendingUserScriptApproval.value?.result?.complete(UserScriptApprovalOutcome.Cancelled)
    _pendingUserScriptApproval.value = null
    timerJob?.cancel()
    _takeoverExpired.value = false
    takeoverActive = false
    takeoverPause = null
    browserOwnerKey = null
    browserOwnerRunKey = null
    _liveBrowserTask.value = null
    _heldBrowserTaskNotices.value = emptyMap()
    _taskBrief.value = null
    stepCounter = 0
    _stepIndex.value = 0
    drivers.values.forEach {
        runCatching { it.releaseVirtualScreen() }
    }
    val aiTabs = tabsMap.values.filter { it.mode == TabMode.AI_COLLAB }
    aiTabs.forEach { tab ->
        tab.refMap.reset()
        tab.lastEntries = emptyList()
    }
    if (aiTabs.isNotEmpty()) {
        updateTabsFlow()
        persistSession()
    }
    _ownership.value = BrowserOwnership.Paused
    syncAgentWebSessionTouchLock()
    updateTabsFlow()
    auditLog.log(sessionId, "task_end", mapOf("kind" to kind.name))
    agentTab()?.let { captureStateForPersistence(it, force = true) }
    scheduleDiscardPass()
}

fun BrowserSession.takeOver() {
    if (_taskBrief.value == null || _ownership.value == BrowserOwnership.Stopped ||
        _ownership.value == BrowserOwnership.CheckingChanges
    ) return
    val existingPause = takeoverPause
    if (_ownership.value == BrowserOwnership.UserDriving &&
        existingPause != null && !existingPause.manualLogin
    ) return
    pausedStepIndex = stepCounter
    pausedUrl = agentTab()?.url ?: ""
    pausedTitle = agentTab()?.title ?: ""
    takeoverActive = true
    takeoverPause = TakeoverPause(
        existingPause?.runKey ?: browserOwnerRunKey ?: lastAgentRunKey,
        tabId = agentTab()?.id ?: existingPause?.tabId,
        agentName = _liveBrowserTask.value?.agentName
            ?: existingPause?.agentName,
    )
    _takeoverSecondsRemaining.value = TAKEOVER_SECONDS
    _takeoverExpired.value = false
    _ownership.value = BrowserOwnership.UserDriving
    updateTabsFlow()
    auditLog.log(sessionId, "takeover", mapOf("step" to pausedStepIndex.toString()))
    timerJob?.cancel()
    if (autoTickTimer) {
        timerJob = scope.launch {
            while (true) {
                delay(1000)
                tickTimerOnce()
                if (_ownership.value != BrowserOwnership.UserDriving) break
            }
        }
    }
}

fun BrowserSession.tickTimerOnce() {
    synchronized(timerLock) {
        if (_ownership.value != BrowserOwnership.UserDriving) return
        val remaining = (_takeoverSecondsRemaining.value - 1).coerceAtLeast(0)
        _takeoverSecondsRemaining.value = remaining
        if (remaining <= 0) {
            timerJob?.cancel()
            _takeoverExpired.value = true
            _ownership.value = BrowserOwnership.Paused
            syncAgentWebSessionTouchLock()
            auditLog.log(sessionId, "takeover_timed_out", emptyMap())
        }
    }
}

suspend fun BrowserSession.handBack(): HandbackState {
    val beforeUrl = pausedUrl
    val beforeTitle = pausedTitle
    val wasDriving = _taskBrief.value != null && takeoverActive &&
        (_ownership.value == BrowserOwnership.UserDriving ||
            (_ownership.value == BrowserOwnership.Paused && _takeoverExpired.value))
    if (!wasDriving) {
        val snap = runCatching { scanCurrentTab(null) }.getOrNull()
        return HandbackState(
            urlBefore = beforeUrl,
            urlAfter = snap?.url ?: "",
            titleBefore = beforeTitle,
            titleAfter = snap?.title ?: "",
            samePage = sameUrl(snap?.url ?: "", beforeUrl),
            loginDetected = snap?.needsLoginDetails == true,
            resumedStepIndex = stepCounter,
            summary = "No live agent task is waiting, so there is nothing to hand back.",
        )
    }
    val pauseAtStart = takeoverPause
    timerJob?.cancel()
    _takeoverExpired.value = false
    takeoverActive = false
    agentTab()?.let { setAgentTab(it) }
    _ownership.value = BrowserOwnership.CheckingChanges
    syncAgentWebSessionTouchLock()
    val snap = scanCurrentTab(null)
    if (takeoverPause != pauseAtStart ||
        _ownership.value != BrowserOwnership.CheckingChanges
    ) {
        return HandbackState(
            urlBefore = beforeUrl,
            urlAfter = snap.url,
            titleBefore = beforeTitle,
            titleAfter = snap.title,
            samePage = sameUrl(snap.url, beforeUrl),
            loginDetected = snap.needsLoginDetails,
            resumedStepIndex = stepCounter,
            summary = "The browsing task changed while handing back, so " +
                "the agent was not put back in control.",
        )
    }
    val same = sameUrl(snap.url, beforeUrl)
    val loginDetected = snap.needsLoginDetails
    val summary = buildString {
        if (same) {
            append("Same page as before")
            if (beforeTitle.isNotBlank()) append(" (\"$beforeTitle\")")
            append(".")
        } else {
            append("The page changed from ${beforeUrl.ifBlank { "(blank)" }} to ${snap.url.ifBlank { "(blank)" }}.")
        }
        if (loginDetected) append(" A sign-in form is showing.")
    }
    takeoverPause = null
    _ownership.value = BrowserOwnership.AgentDriving
    updateTabsFlow()
    auditLog.log(sessionId, "handback", mapOf("same_page" to same.toString(), "step" to pausedStepIndex.toString()))
    return HandbackState(
        urlBefore = beforeUrl,
        urlAfter = snap.url,
        titleBefore = beforeTitle,
        titleAfter = snap.title,
        samePage = same,
        loginDetected = loginDetected,
        resumedStepIndex = pausedStepIndex,
        summary = summary.toString(),
    )
}

internal fun BrowserSession.stopBrowserTaskNow(): String? {
    takeoverActive = false
    takeoverPause = null
    val runKey = browserOwnerRunKey ?: lastAgentRunKey
    stoppedForRunKey = runKey ?: ""
    closeBrowserTask(AgentRunEnd.USER_STOP)
    _noChangeRepeatCount.value = 0
    tabsMap.values.forEach { tab ->
        tab.lastSnapshotText = null
        tab.lastDeliveredSnapshotText = null
        tab.lastActionKey = null
        tab.noChangeCount = 0
        tab.failureKey = null
        tab.failureCount = 0
    }
    auditLog.log(sessionId, "task_stopped", emptyMap())
    return runKey
}

fun BrowserSession.stop() {
    val runKey = stopBrowserTaskNow()
    scope.launch { runCatching { onUserStopBrowser?.invoke(runKey) } }
}

suspend fun BrowserSession.gateLiveTabTakeaway(
    tabId: String,
    kind: LiveTabTakeawayKind,
): Boolean {
    val live = liveTaskForTab(tabId) ?: return true
    if (_liveTabTakeawayAsk.value != null) return false
    val ask = LiveTabTakeawayAsk(
        tabId = tabId,
        kind = kind,
        agentName = live.agentName,
        sessionTitle = null,
        turnNo = live.turnNo,
    )
    _liveTabTakeawayAsk.value = ask
    val stopTask = try {
        val title = runCatching {
            conversationTitle?.invoke(live.conversationId)
        }.getOrNull()
        if (_liveTabTakeawayAsk.value?.result === ask.result) {
            _liveTabTakeawayAsk.value = ask.copy(sessionTitle = title)
        }
        ask.result.await()
    } finally {
        if (_liveTabTakeawayAsk.value?.result === ask.result) {
            _liveTabTakeawayAsk.value = null
        }
    }
    if (!stopTask) {
        if (tabsMap.containsKey(tabId) &&
            viewedTabIdInternal != tabId
        ) {
            switchTabByUser(tabId)
        }
        return false
    }
    if (liveTaskForTab(tabId)?.runKey != live.runKey) return true
    val runKey = stopBrowserTaskNow()
    val stopped = try {
        onUserStopBrowser?.invoke(runKey) ?: true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
    if (!stopped) {
        _notice.value = BrowserNotice(
            "The current task did not stop, so the tab was left as it is.",
        )
        return false
    }
    return true
}

fun BrowserSession.answerLiveTabTakeaway(stopTask: Boolean) {
    _liveTabTakeawayAsk.value?.result?.complete(stopTask)
}
