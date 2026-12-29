package com.example.byokchat.browser

import android.net.Uri
import com.example.byokchat.data.isLookalikeHost
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID


fun BrowserSession.resolveSafeBrowsingAsk(proceed: Boolean) {
    val ask = _safeBrowsingAsk.value ?: return
    safeBrowsingQueue.remove(ask)
    publishDialogHeads()
    if (proceed) ask.proceed() else ask.backToSafety()
}

internal fun BrowserSession.onPermissionAsk(tab: TabState, ask: PermissionAsk) {
    ask.tabId = tab.id
    ask.incognito = tab.mode == TabMode.INCOGNITO
    val host = AddressInput.hostOf(ask.origin)
    val remembered = ask.resources.associateWith { resource ->
        val kind = resourceKind(resource)
        val stored = kind?.let {
            store?.sitePermission(host, it, profileKey(tab))
        }
        if (kind == SitePermissionKind.CAMERA ||
            kind == SitePermissionKind.MICROPHONE
        ) {
            IncognitoPermissionPolicy.rememberedDecision(
                ask.incognito, stored,
            )
        } else {
            stored
        }
    }
    when (PermissionAskPolicy.decide(ask.resources, remembered)) {
        PermissionAskPolicy.Decision.GRANT_ALL -> {
            if (tab.mode != TabMode.INCOGNITO && host.isNotBlank() &&
                PermissionAskPolicy.RESOURCE_PROTECTED_MEDIA_ID in ask.resources &&
                store?.sitePermission(
                    host, SitePermissionKind.PROTECTED_MEDIA,
                    profileKey(tab),
                ) == null
            ) {
                store?.setSitePermission(
                    SitePermissionEntry(
                        host, SitePermissionKind.PROTECTED_MEDIA,
                        allowed = true, profile = profileKey(tab),
                        grantedAt = System.currentTimeMillis(),
                    ),
                )
            }
            ask.grant(ask.resources)
        }
        PermissionAskPolicy.Decision.GRANT_PROTECTED_ONLY ->
            ask.grant(
                ask.resources.filter {
                    it == PermissionAskPolicy.RESOURCE_PROTECTED_MEDIA_ID
                },
            )
        PermissionAskPolicy.Decision.DENY -> ask.deny()
        PermissionAskPolicy.Decision.ASK -> enqueuePermissionAsk(ask)
    }
}

internal fun BrowserSession.resourceKind(resource: String): SitePermissionKind? = when (resource) {
    android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> SitePermissionKind.CAMERA
    android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> SitePermissionKind.MICROPHONE
    android.webkit.PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
        SitePermissionKind.PROTECTED_MEDIA
    else -> null
}

fun BrowserSession.resolvePermissionAsk(remember: Boolean, allowed: Boolean, expected: PermissionAsk? = null) {
    val ask = _permissionAsk.value ?: return
    if (expected != null && expected != ask) return
    permissionQueue.remove(ask)
    publishDialogHeads()
    val tab = ask.tabId?.let { tabsMap[it] }
    if (tab != null &&
        IncognitoPermissionPolicy.shouldRemember(
            tab.mode == TabMode.INCOGNITO, remember,
        )
    ) {
        val host = AddressInput.hostOf(ask.origin)
        ask.resources.mapNotNull { resourceKind(it) }.forEach { kind ->
            store?.setSitePermission(
                SitePermissionEntry(
                    host, kind, allowed, profileKey(tab),
                    grantedAt = System.currentTimeMillis(),
                ),
            )
        }
    }
    if (allowed) ask.grant(ask.resources) else ask.deny()
}

internal fun BrowserSession.onGeolocationAsk(tab: TabState, ask: GeolocationAsk) {
    ask.tabId = tab.id
    ask.incognito = tab.mode == TabMode.INCOGNITO
    val host = AddressInput.hostOf(ask.origin)
    val remembered = IncognitoPermissionPolicy.rememberedDecision(
        ask.incognito,
        store?.sitePermission(host, SitePermissionKind.LOCATION, profileKey(tab)),
    )
    when (remembered) {
        true -> ask.answer(true)
        false -> ask.answer(false)
        null -> enqueueGeolocationAsk(ask)
    }
}

fun BrowserSession.resolveGeolocationAsk(remember: Boolean, allowed: Boolean, expected: GeolocationAsk? = null) {
    val ask = _geolocationAsk.value ?: return
    if (expected != null && expected != ask) return
    geolocationQueue.remove(ask)
    publishDialogHeads()
    val tab = ask.tabId?.let { tabsMap[it] }
    if (tab != null &&
        IncognitoPermissionPolicy.shouldRemember(
            tab.mode == TabMode.INCOGNITO, remember,
        )
    ) {
        store?.setSitePermission(
            SitePermissionEntry(
                AddressInput.hostOf(ask.origin),
                SitePermissionKind.LOCATION, allowed, profileKey(tab),
                grantedAt = System.currentTimeMillis(),
            ),
        )
    }
    ask.answer(allowed)
}

fun BrowserSession.resolveFileChooser(uris: Array<android.net.Uri>?, expected: FileChooserAsk? = null) {
    val ask = _fileChooserAsk.value ?: return
    if (expected != null && expected != ask) return
    fileChooserQueue.remove(ask)
    publishDialogHeads()
    ask.result.invoke(uris)
}

fun BrowserSession.resolveJsDialog(confirmed: Boolean, value: String? = null) {
    val ask = _jsDialogAsk.value ?: return
    jsDialogQueue.remove(ask)
    publishDialogHeads()
    if (confirmed) ask.confirm(value) else ask.cancel()
}

internal fun BrowserSession.enqueueJsDialogAsk(ask: JsDialogAsk) {
    jsDialogQueue.addLast(ask)
    publishDialogHeads()
}

internal fun BrowserSession.enqueuePermissionAsk(ask: PermissionAsk) {
    permissionQueue.addLast(ask)
    publishDialogHeads()
}

internal fun BrowserSession.enqueueGeolocationAsk(ask: GeolocationAsk) {
    geolocationQueue.addLast(ask)
    publishDialogHeads()
}

internal fun BrowserSession.enqueueFileChooserAsk(ask: FileChooserAsk) {
    fileChooserQueue.addLast(ask)
    publishDialogHeads()
}

internal fun BrowserSession.publishDialogHeads() {
    _jsDialogAsk.value = jsDialogQueue.firstOrNull()
    _permissionAsk.value = permissionQueue.firstOrNull()
    _geolocationAsk.value = geolocationQueue.firstOrNull()
    _fileChooserAsk.value = fileChooserQueue.firstOrNull()
    _safeBrowsingAsk.value = safeBrowsingQueue.firstOrNull()
    dialogTimeoutJob?.cancel()
    val js = jsDialogQueue.firstOrNull()
    val perm = permissionQueue.firstOrNull()
    val geo = geolocationQueue.firstOrNull()
    val file = fileChooserQueue.firstOrNull()
    val safe = safeBrowsingQueue.firstOrNull()
    if (js == null && perm == null && geo == null && file == null &&
        safe == null
    ) return
    dialogTimeoutJob = scope.launch {
        delay(approvalTimeoutMs)
        when {
            js != null && jsDialogQueue.firstOrNull() == js -> {
                jsDialogQueue.remove(js)
                publishDialogHeads()
                js.cancel()
                _notice.value = BrowserNotice("A page dialog timed out and was dismissed.")
            }
            perm != null && permissionQueue.firstOrNull() == perm -> {
                permissionQueue.remove(perm)
                publishDialogHeads()
                perm.deny()
            }
            geo != null && geolocationQueue.firstOrNull() == geo -> {
                geolocationQueue.remove(geo)
                publishDialogHeads()
                geo.answer(false)
            }
            file != null && fileChooserQueue.firstOrNull() == file -> {
                fileChooserQueue.remove(file)
                publishDialogHeads()
                file.result.invoke(null)
            }
            safe != null && safeBrowsingQueue.firstOrNull() == safe -> {
                safeBrowsingQueue.remove(safe)
                publishDialogHeads()
                safe.backToSafety()
            }
        }
    }
}

fun BrowserSession.fillGrantEntries(): List<TimedGrant> =
    mergedGrantEntries(GrantKind.FILL, fillGrants().first)

fun BrowserSession.sendGrantEntries(): List<TimedGrant> =
    mergedGrantEntries(GrantKind.SEND, sendGrants().first)

fun BrowserSession.agentUseGrantEntries(): List<TimedGrant> =
    mergedGrantEntries(GrantKind.AGENT_USE, approvedHosts())

internal fun BrowserSession.mergedGrantEntries(
    kind: GrantKind,
    hosts: Set<String>,
): List<TimedGrant> {
    val st = store ?: return hosts.sorted().map { TimedGrant(it, 0L) }
    val stored = when (kind) {
        GrantKind.AGENT_USE -> hostPolicy.approvedHosts()
        GrantKind.FILL -> st.fillGrantHosts()
        GrantKind.SEND -> st.sendGrantHosts()
        GrantKind.DOWNLOAD -> st.downloadGrantHosts()
        GrantKind.UPLOAD -> st.uploadGrantHosts()
        else -> hosts
    }
    return st.grantEntries(kind, stored)
        .groupBy { HostFamily.bare(it.host) }
        .map { (bare, entries) ->
            TimedGrant(bare, entries.maxOf { it.grantedAt })
        }
        .sortedBy { it.host }
}

fun BrowserSession.fillGrants(): Pair<Set<String>, Set<String>> =
    (store?.fillGrantHosts() ?: emptySet()) to
        (store?.fillGrantSubdomainRoots() ?: emptySet())

fun BrowserSession.revokeFillGrant(host: String) {
    store?.setFillGrantHost(host, false)
    store?.setFillGrantSubdomains(host, false)
}

fun BrowserSession.sendGrants(): Pair<Set<String>, Set<String>> =
    (store?.sendGrantHosts() ?: emptySet()) to
        (store?.sendGrantSubdomainRoots() ?: emptySet())

fun BrowserSession.revokeSendGrant(host: String) {
    store?.setSendGrantHost(host, false)
    store?.setSendGrantSubdomains(host, false)
}

fun BrowserSession.uploadGrants(): Pair<Set<String>, Set<String>> =
    (store?.uploadGrantHosts() ?: emptySet()) to
        (store?.uploadGrantSubdomainRoots() ?: emptySet())

fun BrowserSession.revokeUploadGrant(host: String) {
    store?.setUploadGrantHost(host, false)
    store?.setUploadGrantSubdomains(host, false)
}

fun BrowserSession.uploadGrantEntries(): List<TimedGrant> =
    mergedGrantEntries(GrantKind.UPLOAD, uploadGrants().first)

suspend fun BrowserSession.requestScriptApproval(
    explanation: String,
    verdictClean: Boolean,
    reason: String?,
    code: String,
): ApprovalOutcome {
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    val outcome = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) return@withLock ApprovalOutcome.Cancelled
            val req = ScriptApprovalRequest(explanation, verdictClean, reason, code)
            _pendingScriptApproval.value = req
            auditLog.log(sessionId, "script_approval_requested", mapOf("clean" to verdictClean.toString()))
            try {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
            } finally {
                if (_pendingScriptApproval.value == req) _pendingScriptApproval.value = null
            }
        }
    }
    val answered = outcome ?: ApprovalOutcome.TimedOut(approvalTimeoutMs)
    auditLog.log(sessionId, "script_approval_answered", mapOf("approved" to answered.isApproved.toString()))
    return answered
}

fun BrowserSession.resolveScriptApproval(approved: Boolean, denialReason: String? = null) {
    _pendingScriptApproval.value?.result?.complete(
        if (approved) ApprovalOutcome.Approved
        else ApprovalOutcome.Denied(denialReason),
    )
}

internal fun BrowserSession.onTabUnderAttempt(
    tab: TabState,
    rawAttempt: TabUnderAttempt,
): TabUnderResult {
    val settings = gateSettings()
    val alwaysAllowed = rawAttempt.popupAlwaysAllowed ||
        isPopupAllowed(rawAttempt.sourceHost, tab.mode)
    val agentDriving =
        _ownership.value == BrowserOwnership.AgentDriving ||
            _ownership.value == BrowserOwnership.CheckingChanges
    val recentUserTouch = rawAttempt.gestureAtMs?.let {
        rawAttempt.nowMs - it <= TabUnderPolicy.WINDOW_MS
    } == true
    val origin = if (tab.mode == TabMode.AI_COLLAB &&
        agentDriving && !recentUserTouch
    ) {
        GestureOrigin.AGENT
    } else {
        rawAttempt.origin
    }
    val attempt = rawAttempt.copy(
        popupAlwaysAllowed = alwaysAllowed,
        origin = origin,
    )
    val enriched = attempt
    val gate = tabUnderGates.getOrPut(tab.id) { TabUnderGate() }
    val result = synchronized(gate) {
        gate.evaluate(enriched, settings.blockTabUnderRedirects)
    }
    if (result.decision != TabUnderDecision.BLOCK) return result
    when {
        attempt.origin == GestureOrigin.AGENT -> {
            appendNotice(
                "An external link (${TabUnderPolicy.schemeOf(attempt.targetUrl)}:) " +
                    "was not opened. External apps are never opened " +
                    "from an agent action.",
            )
        }
        attempt.kind == TabUnderActionKind.MAIN_NAVIGATION -> {
            val host = attempt.targetHost.ifBlank { "another site" }
            _notice.value = BrowserNotice(
                message = "Blocked a redirect to $host. " +
                    "This tab stayed on the page you were on.",
                actionLabel = "Open",
                openUrl = attempt.targetUrl,
                openTabId = tab.id,
                openMode = tab.mode,
            )
        }
        attempt.kind == TabUnderActionKind.EXTERNAL &&
            result.reason != "blocked-scheme" -> {
            val scheme = TabUnderPolicy.schemeOf(attempt.targetUrl)
            _notice.value = BrowserNotice(
                message = if (result.reason == "auto-external") {
                    "Blocked a link that tried to open another " +
                        "app ($scheme:) by itself."
                } else {
                    "Blocked opening another app ($scheme:) " +
                        "from the same tap."
                },
                actionLabel = "Open",
                openUrl = attempt.targetUrl,
                openMode = tab.mode,
            )
        }
        else -> Unit
    }
    return result
}

internal fun BrowserSession.shouldHoldRedirect(tab: TabState, url: String): Boolean =
    RedirectGate.decide(
        aiTab = tab.mode == TabMode.AI_COLLAB,
        agentDriving = _ownership.value == BrowserOwnership.AgentDriving ||
            _ownership.value == BrowserOwnership.CheckingChanges,
        currentHost = hostOf(tab.url),
        targetUrl = url,
        approvedHosts = approvedHosts(),
        subdomainOptIns = subdomainOptIns(),
        onceApprovedHosts = onceApprovedHosts.toSet(),
    ) == RedirectGate.Decision.ASK

internal fun BrowserSession.onRedirectHeld(tab: TabState, url: String) {
    val host = hostOf(url)
    if (host.isBlank()) return
    synchronized(heldRedirectHosts) {
        if (!heldRedirectHosts.add(host)) return
    }
    auditLog.log(
        sessionId, "redirect_held",
        mapOf("host" to host, "from" to hostOf(tab.url)),
    )
    scope.launch {
        try {
            when (requestSiteApproval(host)) {
                SiteApproval.Denied -> {
                    auditLog.log(
                        sessionId, "redirect_denied",
                        mapOf("host" to host),
                    )
                    appendNotice(
                        "Redirect to $host was not approved, " +
                            "so it was not loaded.",
                    )
                }
                else -> {
                    auditLog.log(
                        sessionId, "redirect_approved",
                        mapOf("host" to host),
                    )
                    if (awaitAgentDriving() == null && tab.id in tabsMap) {
                        runCatching { driverFor(tab).loadUrl(url) }
                    }
                }
            }
        } finally {
            synchronized(heldRedirectHosts) {
                heldRedirectHosts.remove(host)
            }
        }
    }
}

suspend fun BrowserSession.requestSiteApproval(host: String): SiteApproval {
    val norm = normalizeBrowserHost(host)
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    var includeSubdomains = false
    val decision = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) return@withLock SiteApproval.Denied
            val req = SiteApprovalRequest(norm, isLookalikeHost(norm, hostPolicy.approvedHosts()))
            _pendingSiteApproval.value = req
            try {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
                    ?: SiteApproval.Denied
            } finally {
                includeSubdomains = req.includeSubdomains
                if (_pendingSiteApproval.value == req) _pendingSiteApproval.value = null
            }
        }
    } ?: SiteApproval.Denied
    applySiteDecision(norm, decision, includeSubdomains)
    auditLog.log(sessionId, "site_approval_answered", mapOf("host" to norm, "decision" to decision.name))
    return decision
}

fun BrowserSession.isHostApproved(host: String): Boolean {
    val h = normalizeBrowserHost(host)
    if (h in onceApprovedHosts) return true
    return HostFamily.matches(h, approvedHosts(), store?.subdomainOptIns() ?: emptySet())
}

fun BrowserSession.approvedHosts(): Set<String> {
    val all = hostPolicy.approvedHosts()
    val st = store ?: return all
    return st.activeGrantHosts(GrantKind.AGENT_USE, all)
}

fun BrowserSession.subdomainOptIns(): Set<String> = store?.subdomainOptIns() ?: emptySet()

fun BrowserSession.adBlockAllowlist(): Set<String> =
    adBlockAllowlistCache ?: (store?.adBlockAllowlist() ?: emptySet())
        .also { adBlockAllowlistCache = it }

fun BrowserSession.isAdBlockAllowlisted(host: String): Boolean =
    AdBlock.isAllowlisted(host, adBlockAllowlist())

fun BrowserSession.setAdBlockAllowlisted(host: String, allowlisted: Boolean) {
    store?.setAdBlockAllowlisted(host, allowlisted)
    adBlockAllowlistCache = store?.adBlockAllowlist() ?: emptySet()
    drivers.values.filterIsInstance<WebViewDriver>().forEach {
        it.applyAdBlock()
        it.applyYouTubeAdBlock()
    }
    refreshAutoRunScripts(stopCurrentRuns = true)
}

fun BrowserSession.blockedCountOnActivePage(): Int {
    val tab = viewedTab() ?: return 0
    return (drivers[tab.id] as? WebViewDriver)?.blockedCountOnPage() ?: 0
}

data class HostImportResult(val imported: List<String>, val invalid: List<String>)

fun BrowserSession.importApprovedHosts(text: String): HostImportResult {
    val parsed = HostListText.parse(text)
    parsed.hosts.forEach { host ->
        HostFamily.variants(host).forEach { hostPolicy.setApproved(it, true) }
        store?.recordGrant(GrantKind.AGENT_USE, HostFamily.variants(host))
    }
    parsed.subdomainRoots.forEach { store?.setSubdomainOptIn(it, true) }
    auditLog.log(
        sessionId, "allowlist_import",
        mapOf("imported" to parsed.hosts.size.toString(), "invalid" to parsed.invalid.size.toString()),
    )
    return HostImportResult(parsed.hosts, parsed.invalid)
}

fun BrowserSession.exportApprovedHosts(): String =
    HostListText.format(hostPolicy.approvedHosts(), store?.subdomainOptIns() ?: emptySet())

fun BrowserSession.revokeHostApproval(host: String) {
    HostFamily.variants(host).forEach { hostPolicy.setApproved(it, false) }
    store?.removeGrant(GrantKind.AGENT_USE, HostFamily.variants(host))
    store?.setSubdomainOptIn(host, false)
    onceApprovedHosts.remove(normalizeBrowserHost(host))
}

internal fun BrowserSession.applySiteDecision(host: String, decision: SiteApproval, includeSubdomains: Boolean = false) {
    when (decision) {
        SiteApproval.ApprovedAlways -> {
            HostFamily.variants(host).forEach { hostPolicy.setApproved(it, true) }
            store?.recordGrant(GrantKind.AGENT_USE, HostFamily.variants(host))
            if (includeSubdomains) store?.setSubdomainOptIn(host, true)
        }
        SiteApproval.ApprovedOnce -> onceApprovedHosts += host
        SiteApproval.Denied -> Unit
    }
}

fun BrowserSession.resolveSiteApproval(decision: SiteApproval, includeSubdomains: Boolean = false) {
    _pendingSiteApproval.value?.let { req ->
        req.includeSubdomains = includeSubdomains
        req.result.complete(decision)
    }
}

suspend fun BrowserSession.requestSensitiveApproval(
    actionLabel: String,
    detail: String = "",
): ApprovalOutcome =
    requestApproval(actionLabel, fillHost = null, detail = detail)

suspend fun BrowserSession.requestFillApproval(
    host: String,
    actionLabel: String,
    detail: String = "",
    items: List<FillApprovalItem> = emptyList(),
    formApproval: Boolean = false,
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    val rules = fieldFillingRules()
    val granted = hasFillGrant(norm)
    val results = items.map {
        FieldFillingRules.decide(it.identity, rules, granted)
    }
    results.firstOrNull { it.decision == FillGateDecision.LOCKED }?.let {
        return ApprovalOutcome.SystemDenied(
            "That field is locked, so it cannot be filled.",
        )
    }
    results.firstOrNull { it.decision == FillGateDecision.NEVER }?.let {
        return ApprovalOutcome.SystemDenied(
            "Your field filling rule says never fill " +
                "\"${it.rule?.label ?: "this field"}\".",
        )
    }
    if (items.isNotEmpty() &&
        results.all { it.decision == FillGateDecision.ALLOW }
    ) {
        return ApprovalOutcome.Approved
    }
    val alwaysAskLabel = items.zip(results)
        .firstOrNull { it.second.decision == FillGateDecision.ASK }
        ?.first?.identity?.displayLabel
    return requestApproval(
        actionLabel,
        fillHost = norm.ifBlank { null },
        detail = detail,
        fillForm = formApproval,
        alwaysAskLabel = alwaysAskLabel,
    )
}

suspend fun BrowserSession.requestSendApproval(
    host: String,
    actionLabel: String,
    detail: String = "",
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    if (norm.isNotBlank() && HostFamily.matches(
            norm,
            store?.sendGrantHosts() ?: emptySet(),
            store?.sendGrantSubdomainRoots() ?: emptySet(),
        )
    ) {
        return ApprovalOutcome.Approved
    }
    return requestApproval(
        actionLabel,
        fillHost = null,
        sendHost = norm.ifBlank { null },
        detail = detail,
    )
}

internal suspend fun BrowserSession.requestUploadApproval(
    host: String,
    fileName: String,
    targetLabel: String,
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    if (norm.isNotBlank() && HostFamily.matches(
            norm,
            store?.uploadGrantHosts() ?: emptySet(),
            store?.uploadGrantSubdomainRoots() ?: emptySet(),
        )
    ) {
        return ApprovalOutcome.Approved
    }
    return requestApproval(
        "Upload \"$fileName\" to ${norm.ifBlank { "this site" }}",
        fillHost = null,
        uploadHost = norm.ifBlank { null },
        detail = "Site: ${norm.ifBlank { "this site" }}\n" +
            "File: $fileName\n" +
            "Upload input: $targetLabel\n" +
            "Only this playground file is uploaded.",
    )
}

internal suspend fun BrowserSession.requestApproval(
    actionLabel: String,
    fillHost: String?,
    sendHost: String? = null,
    uploadHost: String? = null,
    detail: String = "",
    fillForm: Boolean = false,
    alwaysAskLabel: String? = null,
): ApprovalOutcome {
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    var approvedAlways = false
    var includeSubdomains = false
    var alwaysAsk = false
    val outcome = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) return@withLock ApprovalOutcome.Cancelled
            val req = SensitiveApprovalRequest(
                actionLabel, detail = detail,
                fillHost = fillHost, sendHost = sendHost,
                uploadHost = uploadHost, fillForm = fillForm,
                alwaysAskLabel = alwaysAskLabel,
            )
            _pendingSensitiveApproval.value = req
            auditLog.log(sessionId, "sensitive_approval_requested", mapOf("label" to actionLabel))
            try {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
            } finally {
                approvedAlways = req.approvedAlways
                includeSubdomains = req.includeSubdomains
                alwaysAsk = req.alwaysAsk
                if (_pendingSensitiveApproval.value == req) _pendingSensitiveApproval.value = null
            }
        }
    }
    if (outcome?.isApproved == true && approvedAlways && fillHost != null) {
        store?.setFillGrantHost(fillHost, true)
        if (includeSubdomains) store?.setFillGrantSubdomains(fillHost, true)
        auditLog.log(
            sessionId, "fill_grant_saved",
            mapOf("host" to fillHost, "subdomains" to includeSubdomains.toString()),
        )
    }
    if (outcome?.isApproved == true && approvedAlways && sendHost != null) {
        store?.setSendGrantHost(sendHost, true)
        if (includeSubdomains) store?.setSendGrantSubdomains(sendHost, true)
        auditLog.log(
            sessionId, "send_grant_saved",
            mapOf("host" to sendHost, "subdomains" to includeSubdomains.toString()),
        )
    }
    if (outcome?.isApproved == true && approvedAlways && uploadHost != null) {
        store?.setUploadGrantHost(uploadHost, true)
        if (includeSubdomains) store?.setUploadGrantSubdomains(uploadHost, true)
        auditLog.log(
            sessionId, "upload_grant_saved",
            mapOf("host" to uploadHost, "subdomains" to includeSubdomains.toString()),
        )
    }
    if (alwaysAsk && alwaysAskLabel != null) {
        store?.saveFieldFillingRule(
            FieldFillingRule(
                id = UUID.randomUUID().toString(),
                label = alwaysAskLabel,
                action = FieldRuleAction.ASK_EVERY_TIME,
                createdAt = System.currentTimeMillis(),
            ),
        )
        auditLog.log(
            sessionId, "field_rule_saved",
            mapOf("label" to alwaysAskLabel),
        )
    }
    val answered = outcome ?: ApprovalOutcome.TimedOut(approvalTimeoutMs)
    auditLog.log(sessionId, "sensitive_approval_answered", mapOf("approved" to answered.isApproved.toString()))
    return answered
}

fun BrowserSession.resolveSensitiveApproval(
    approved: Boolean,
    approvedAlways: Boolean = false,
    includeSubdomains: Boolean = false,
    denialReason: String? = null,
    alwaysAsk: Boolean = false,
) {
    _pendingSensitiveApproval.value?.let { req ->
        req.approvedAlways = approved && approvedAlways
        req.includeSubdomains = includeSubdomains
        req.alwaysAsk = alwaysAsk
        req.result.complete(
            if (approved) ApprovalOutcome.Approved
            else ApprovalOutcome.Denied(denialReason),
        )
    }
}

suspend fun BrowserSession.requestUserScriptApproval(
    draft: UserScriptDraft,
    explanation: String = "",
    verdictClean: Boolean = true,
): UserScriptApprovalOutcome {
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    val outcome = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) return@withLock UserScriptApprovalOutcome.Cancelled
            val req = UserScriptApprovalRequest(draft, explanation = explanation, verdictClean = verdictClean)
            _pendingUserScriptApproval.value = req
            auditLog.log(
                sessionId, "user_script_approval_requested",
                mapOf("name" to draft.name),
            )
            try {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
                awaitingUser { withTimeoutOrNull(remaining) { req.result.await() } }
            } finally {
                if (_pendingUserScriptApproval.value == req) {
                    _pendingUserScriptApproval.value = null
                }
            }
        }
    }
    val answered = outcome ?: UserScriptApprovalOutcome.TimedOut(approvalTimeoutMs)
    auditLog.log(
        sessionId, "user_script_approval_answered",
        mapOf(
            "name" to draft.name,
            "approved" to (answered is UserScriptApprovalOutcome.Approved).toString(),
        ),
    )
    return answered
}

fun BrowserSession.resolveUserScriptApproval(
    decision: UserScriptApprovalDecision?,
    denialReason: String? = null,
) {
    _pendingUserScriptApproval.value?.result?.complete(
        if (decision != null) UserScriptApprovalOutcome.Approved(decision)
        else UserScriptApprovalOutcome.Denied(denialReason),
    )
}

internal fun BrowserSession.siteDeniedMessage(host: String): String =
    "The user did not approve browsing $host, so the page was not opened. " +
        "Do not retry this site; ask the user, or continue on an approved site."
