package com.example.byokchat.browser

import android.net.Uri
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.delay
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


internal fun BrowserSession.shouldHoldRedirect(
    tab: TabState,
    url: String,
): Boolean {
    val targetHost = AddressInput.hostOf(url)
    return RedirectGate.decide(
        aiTab = tab.mode == TabMode.AI_COLLAB,
        agentDriving =
            _ownership.value == BrowserOwnership.AgentDriving ||
                _ownership.value == BrowserOwnership.CheckingChanges,
        currentHost = hostOf(tab.url),
        targetUrl = url,
        profiles = sitePermissionProfiles(),
        turnAccessGranted = turnGrants.has(
            currentTurnGrantKey(), targetHost, SiteAction.ACCESS,
        ),
    ) == RedirectGate.Decision.ASK
}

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
            val outcome = ensureSiteAccess(
                host,
                objectDetail = "Redirect from " +
                    hostOf(tab.url).ifBlank { "the current page" } +
                    " to $host.",
                redirectSourceHost = hostOf(tab.url)
                    .takeIf { it.isNotBlank() },
            )
            if (!outcome.isApproved) {
                auditLog.log(
                    sessionId, "redirect_denied",
                    mapOf("host" to host),
                )
                appendNotice(
                    "Redirect to $host was not approved, " +
                        "so it was not loaded.",
                )
            } else {
                auditLog.log(
                    sessionId, "redirect_approved",
                    mapOf("host" to host),
                )
                if (awaitAgentDriving() == null && tab.id in tabsMap) {
                    runCatching { driverFor(tab).loadUrl(url) }
                }
            }
        } finally {
            synchronized(heldRedirectHosts) {
                heldRedirectHosts.remove(host)
            }
        }
    }
}

data class SiteGateOutcome(
    val outcome: ApprovalOutcome,
    val asked: Boolean = false,
)

fun BrowserSession.sitePermissionProfiles():
    List<SitePermissionProfile> =
    store?.sitePermissionProfiles() ?: inMemorySiteProfiles

fun BrowserSession.siteProfileFor(
    host: String,
    includeExpired: Boolean = false,
): SitePermissionProfile? = SitePermissionProfiles.find(
    sitePermissionProfiles(),
    normalizeBrowserHost(host),
    System.currentTimeMillis(),
    includeExpired,
)

fun BrowserSession.hasSitePermissionProfile(host: String): Boolean =
    siteProfileFor(host) != null

fun BrowserSession.saveSitePermissionProfile(
    profile: SitePermissionProfile,
) {
    if (store != null) {
        store.saveSitePermissionProfile(profile)
    } else {
        inMemorySiteProfiles = SitePermissionProfiles.upsert(
            inMemorySiteProfiles, profile,
        )
    }
    auditLog.log(
        sessionId, "site_permission_saved",
        mapOf(
            "host" to profile.host,
            "mode" to profile.mode.name,
            "subdomains" to profile.includeSubdomains.toString(),
        ),
    )
}

fun BrowserSession.revokeSitePermissionProfile(host: String) {
    val root = HostFamily.bare(normalizeBrowserHost(host))
    if (store != null) {
        store.removeSitePermissionProfile(root)
    } else {
        inMemorySiteProfiles = inMemorySiteProfiles.filterNot {
            HostFamily.bare(it.host) == root
        }
    }
    auditLog.log(
        sessionId, "site_permission_revoked", mapOf("host" to root),
    )
}

fun BrowserSession.updateSitePermissionProfile(
    host: String,
    choice: SiteModeChoice,
): SitePermissionProfile {
    val now = System.currentTimeMillis()
    val existing = siteProfileFor(host, includeExpired = true)
    val durationDays = SitePermissionProfiles.normalizeDurationDays(
        choice.durationDays ?: existing?.durationDays
            ?: browserSettings().sitePermissionDurationDays,
    )
    val profile = SitePermissionProfile(
        host = HostFamily.bare(normalizeBrowserHost(host)),
        mode = choice.mode,
        customLevels = if (choice.mode == SiteMode.CUSTOM) {
            choice.levels
        } else {
            null
        },
        includeSubdomains = choice.includeSubdomains,
        createdAt = existing?.createdAt?.takeIf { it > 0 } ?: now,
        updatedAt = now,
        expiresAt = SitePermissionProfiles.expiryFrom(
            now, durationDays,
        ),
        durationDays = durationDays,
    )
    saveSitePermissionProfile(profile)
    turnGrants.grant(
        currentTurnGrantKey(), profile, profile.thisTurnActions(),
    )
    return profile
}

internal fun BrowserSession.currentTurnGrantKey(): TurnGrantKey {
    val live = _liveBrowserTask.value
    if (live != null) {
        return TurnGrantKey(
            live.conversationId,
            live.turnId.ifBlank { live.runKey },
        )
    }
    return TurnGrantKey(
        currentConversationId ?: "browser",
        browserOwnerRunKey ?: lastAgentRunKey ?: "task",
    )
}

internal fun BrowserSession.approvalContextDetail(
    host: String,
    actionLabel: String,
    objectDetail: String,
    consequence: String,
    why: String,
): String = buildString {
    append("Site: ").append(host.ifBlank { "this site" })
    val task = _taskBrief.value?.takeIf { it.isNotBlank() }
    val agentName = _liveBrowserTask.value?.agentName
    if (task != null || agentName != null) {
        append("\nAgent task: ")
        if (agentName != null) append(agentName).append(" — ")
        append(task ?: "Browsing task")
    }
    append("\nAction: ").append(actionLabel)
    if (objectDetail.isNotBlank()) {
        val known = listOf(
            "File: ", "Upload input: ", "Saved script: ",
            "Warning: ", "On: ",
        )
        objectDetail.trim().lines().forEach { line ->
            append("\n")
            if (known.none { line.startsWith(it) }) {
                append("On: ")
            }
            append(line)
        }
    }
    append("\nIf you allow: ").append(consequence)
    append("\nWhy asking: ").append(why)
}

suspend fun BrowserSession.ensureAgentWebOnboarding() {
    if (agentWebOnboardingShown) return
    val settings = browserSettings()
    if (settings.agentWebOnboardingDone) {
        agentWebOnboardingShown = true
        return
    }
    agentWebOnboardingShown = true
    store?.saveSettings(
        settings.copy(agentWebOnboardingDone = true),
    )
    cachedGateSettings = null
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    val choice = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) {
                return@withLock null
            }
            val req = AgentWebOnboardingRequest(
                initialDurationDays =
                    settings.sitePermissionDurationDays,
            )
            _pendingOnboarding.value = req
            try {
                val remaining =
                    (deadline - System.currentTimeMillis())
                        .coerceAtLeast(1)
                awaitingUser {
                    withTimeoutOrNull(remaining) { req.result.await() }
                }
            } finally {
                if (_pendingOnboarding.value == req) {
                    _pendingOnboarding.value = null
                }
            }
        }
    }
    if (choice != null) {
        val current = browserSettings()
        store?.saveSettings(
            current.copy(
                agentWebOnboardingDone = true,
                sitePermissionDurationDays =
                    SitePermissionProfiles.normalizeDurationDays(
                        choice.durationDays,
                    ),
            ),
        )
        cachedGateSettings = null
    }
    auditLog.log(
        sessionId, "agent_web_onboarding_done",
        mapOf("chosen" to (choice != null).toString()),
    )
}

fun BrowserSession.markAgentWebOnboardingDone() {
    agentWebOnboardingShown = true
    val current = browserSettings()
    if (!current.agentWebOnboardingDone) {
        saveBrowserSettings(
            current.copy(agentWebOnboardingDone = true),
        )
    }
}

fun BrowserSession.resolveOnboarding(
    choice: AgentWebOnboardingChoice?,
) {
    _pendingOnboarding.value?.result?.complete(choice)
}

internal suspend fun BrowserSession.requestSiteModeChoice(
    host: String,
    expired: Boolean,
    redirectSourceHost: String? = null,
): SiteModeChoice? {
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    val choice = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) {
                return@withLock null
            }
            val req = SiteApprovalRequest(
                host = host,
                initialDurationDays =
                    siteProfileFor(host, includeExpired = true)
                        ?.durationDays
                        ?: browserSettings()
                            .sitePermissionDurationDays,
                expired = expired,
                redirectSourceHost = redirectSourceHost,
            )
            _pendingSiteApproval.value = req
            try {
                val remaining =
                    (deadline - System.currentTimeMillis())
                        .coerceAtLeast(1)
                awaitingUser {
                    withTimeoutOrNull(remaining) { req.result.await() }
                }
            } finally {
                if (_pendingSiteApproval.value == req) {
                    _pendingSiteApproval.value = null
                }
            }
        }
    }
    auditLog.log(
        sessionId, "site_permission_answered",
        mapOf(
            "host" to host,
            "mode" to (choice?.mode?.name ?: "denied"),
            "expired" to expired.toString(),
        ),
    )
    return choice
}

fun BrowserSession.resolveSiteApproval(choice: SiteModeChoice?) {
    _pendingSiteApproval.value?.result?.complete(choice)
}

internal suspend fun BrowserSession.ensureSiteProfile(
    host: String,
    redirectSourceHost: String? = null,
): SitePermissionProfile? {
    val norm = normalizeBrowserHost(host)
    if (norm.isBlank()) return null
    ensureAgentWebOnboarding()
    siteProfileFor(norm)?.let { return it }
    val expired = siteProfileFor(norm, includeExpired = true)
    val choice = requestSiteModeChoice(
        HostFamily.bare(norm),
        expired = expired != null,
        redirectSourceHost = redirectSourceHost,
    ) ?: return null
    return updateSitePermissionProfile(norm, choice)
}

suspend fun BrowserSession.gateSiteAction(
    host: String,
    action: SiteAction,
    actionLabel: String,
    objectDetail: String = "",
    consequence: String,
    alwaysAskLabel: String? = null,
    presentation: ApprovalPresentation =
        ApprovalPresentation.STEP,
): SiteGateOutcome {
    val norm = normalizeBrowserHost(host)
    if (norm.isBlank()) {
        return SiteGateOutcome(ApprovalOutcome.Approved)
    }
    val profile = ensureSiteProfile(norm)
        ?: return SiteGateOutcome(
            ApprovalOutcome.Denied(
                "The user did not choose permissions for $norm, " +
                    "so this step was not done.",
            ),
            asked = true,
        )
    val key = currentTurnGrantKey()
    val decision = SiteGate.decide(
        profile, action,
        turnGranted = turnGrants.has(key, norm, action),
        now = System.currentTimeMillis(),
    )
    return when (decision) {
        SiteGateDecision.ALLOW ->
            SiteGateOutcome(ApprovalOutcome.Approved)
        SiteGateDecision.BLOCK -> SiteGateOutcome(
            ApprovalOutcome.SystemDenied(
                "${action.label} is set to Block for " +
                    "${profile.host}, so this step was not done. " +
                    "The user can change it in Browser settings, " +
                    "under Agent access.",
            ),
        )
        SiteGateDecision.ASK_THIS_TURN_GROUP -> {
            val actions = profile.thisTurnActions()
            val outcome = requestApproval(
                actionLabel = actionLabel,
                host = norm,
                allowLabel = "Allow for this turn",
                alwaysAskLabel = alwaysAskLabel,
                presentation = ApprovalPresentation.THIS_TURN,
                thisTurnActions = actions,
                detail = approvalContextDetail(
                    host = norm,
                    actionLabel = actionLabel,
                    objectDetail = objectDetail,
                    consequence = consequence +
                        " This also allows, for this turn only: " +
                        actions.joinToString(", ") { it.label } +
                        ".",
                    why = "These actions are set to This turn " +
                        "for ${profile.host}, and this turn has " +
                        "not been allowed yet.",
                ),
            )
            if (outcome.isApproved) {
                turnGrants.grant(key, profile, actions)
            }
            SiteGateOutcome(outcome, asked = true)
        }
        SiteGateDecision.ASK_ONCE -> {
            val outcome = requestApproval(
                actionLabel = actionLabel,
                host = norm,
                allowLabel = "Allow once",
                alwaysAskLabel = alwaysAskLabel,
                presentation = if (
                    presentation == ApprovalPresentation.STEP
                ) {
                    ApprovalPresentation.ONCE
                } else {
                    presentation
                },
                detail = approvalContextDetail(
                    host = norm,
                    actionLabel = actionLabel,
                    objectDetail = objectDetail,
                    consequence = consequence,
                    why = "${action.label} is set to Always ask for " +
                        "${profile.host}, so it asks every time.",
                ),
            )
            SiteGateOutcome(outcome, asked = true)
        }
        SiteGateDecision.ASK_NEW_SITE -> SiteGateOutcome(
            ApprovalOutcome.Denied(
                "Permissions for $norm expired, so this step " +
                    "was not done.",
            ),
            asked = true,
        )
    }
}

suspend fun BrowserSession.ensureSiteAccess(
    host: String,
    objectDetail: String = "",
    redirectSourceHost: String? = null,
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    if (norm.isNotBlank() &&
        ensureSiteProfile(norm, redirectSourceHost) == null
    ) {
        return ApprovalOutcome.Denied(
            "The user did not choose permissions for $norm, " +
                "so this step was not done.",
        )
    }
    return gateSiteAction(
    host = host,
    action = SiteAction.ACCESS,
    actionLabel = "Open ${normalizeBrowserHost(host)}",
    objectDetail = objectDetail,
    consequence = "The agent opens and reads this site.",
).outcome
}

internal suspend fun BrowserSession.requestFixedApproval(
    host: String,
    kind: FixedAskKind,
    actionLabel: String,
    objectDetail: String = "",
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    if (norm.isNotBlank() && ensureSiteProfile(norm) == null) {
        return ApprovalOutcome.Denied(
            "The user did not choose permissions for $norm, " +
                "so this step was not done.",
        )
    }
    return requestApproval(
        actionLabel = actionLabel,
        host = norm.ifBlank { null },
        allowLabel = "Allow once",
        presentation = when (kind) {
            FixedAskKind.PAYMENT -> ApprovalPresentation.PAYMENT
            FixedAskKind.DELETION -> ApprovalPresentation.DELETION
            FixedAskKind.TRANSFER -> ApprovalPresentation.TRANSFER
        },
        detail = approvalContextDetail(
            host = norm,
            actionLabel = actionLabel,
            objectDetail = objectDetail,
            consequence = when (kind) {
                FixedAskKind.PAYMENT ->
                    "The payment step goes ahead on this site."
                FixedAskKind.DELETION ->
                    "The deletion step goes ahead on this site."
                FixedAskKind.TRANSFER ->
                    "The transfer step goes ahead on this site."
            },
            why = "${kind.label} always asks, in every mode. " +
                "This cannot be changed in site permissions.",
        ),
    )
}

suspend fun BrowserSession.requestSensitiveApproval(
    actionLabel: String,
    detail: String = "",
): ApprovalOutcome = requestApproval(
    actionLabel = actionLabel,
    host = null,
    allowLabel = "Allow once",
    detail = detail,
)

suspend fun BrowserSession.requestFillApproval(
    host: String,
    actionLabel: String,
    detail: String = "",
    items: List<FillApprovalItem> = emptyList(),
    formApproval: Boolean = false,
    formPreApproved: Boolean = false,
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    val rules = fieldFillingRules()
    val profile = siteProfileFor(norm)
    val results = items.map {
        FieldFillingRules.decide(
            it.identity, rules, siteGranted = profile != null,
        )
    }
    items.firstOrNull { it.identity.isLocked }
        ?.let {
            return ApprovalOutcome.SystemDenied(
                lockedFieldGate(
                    LockedRoute.FILL,
                    it.identity.lockedKind ?: "password",
                ) ?: LockedFieldGate.message(
                    LockedRoute.FILL, "password", attempt = 0,
                ),
            )
        }
    results.firstOrNull { it.decision == FillGateDecision.NEVER }
        ?.let {
            return ApprovalOutcome.SystemDenied(
                "Your field filling rule says never fill " +
                    "\"${it.rule?.label ?: "this field"}\".",
            )
        }
    if (formPreApproved) return ApprovalOutcome.Approved
    val askRule = items.zip(results).firstOrNull {
        it.second.decision == FillGateDecision.ASK &&
            it.second.rule?.action ==
            FieldRuleAction.ASK_EVERY_TIME
    }
    if (askRule != null) {
        if (ensureSiteProfile(norm) == null) {
            return ApprovalOutcome.Denied(
                "The user did not choose permissions for $norm, " +
                    "so the field was not filled.",
            )
        }
        return requestApproval(
            actionLabel = actionLabel,
            host = norm,
            allowLabel = "Allow once",
            presentation = ApprovalPresentation.FILL,
            detail = approvalContextDetail(
                host = norm,
                actionLabel = actionLabel,
                objectDetail = detail,
                consequence = "The field is filled on this site.",
                why = "Your field filling rule says ask every " +
                    "time for \"${askRule.second.rule?.label}\". " +
                    "Field filling rules win over the site mode.",
            ),
        )
    }
    val allowRule = results.any {
        it.decision == FillGateDecision.ALLOW && it.rule != null
    }
    if (allowRule && items.isNotEmpty() &&
        results.all { it.decision == FillGateDecision.ALLOW }
    ) {
        return if (ensureSiteProfile(norm) != null) {
            ApprovalOutcome.Approved
        } else {
            ApprovalOutcome.Denied(
                "The user did not choose permissions for $norm, " +
                    "so the field was not filled.",
            )
        }
    }
    val alwaysAskLabel = items.firstOrNull()
        ?.identity?.displayLabel
    return gateSiteAction(
        host = norm,
        action = SiteAction.FILL,
        actionLabel = actionLabel,
        objectDetail = detail,
        consequence = if (formApproval || items.size > 1) {
            "The fields in this form are filled on this site."
        } else {
            "The field is filled on this site."
        },
        alwaysAskLabel = alwaysAskLabel,
        presentation = ApprovalPresentation.FILL,
    ).outcome
}

internal suspend fun BrowserSession.requestUploadApproval(
    host: String,
    fileName: String,
    targetLabel: String,
): ApprovalOutcome = gateSiteAction(
    host = host,
    action = SiteAction.UPLOAD,
    actionLabel = "Upload \"$fileName\" to " +
        normalizeBrowserHost(host).ifBlank { "this site" },
    objectDetail = "File: $fileName\nUpload input: $targetLabel",
    consequence = "Only this playground file is attached " +
        "to the upload input. It is sent when the page " +
        "submits it.",
    presentation = ApprovalPresentation.UPLOAD,
).outcome

internal suspend fun BrowserSession.requestDownloadGate(
    host: String,
    fileName: String,
    objectDetail: String,
    warning: String?,
): Boolean {
    val gate = gateSiteAction(
        host = host,
        action = SiteAction.DOWNLOAD,
        actionLabel = "Download \"$fileName\" from " +
            normalizeBrowserHost(host).ifBlank { "this site" },
        objectDetail = objectDetail +
            if (warning != null) "\nWarning: $warning" else "",
        consequence = "The file is downloaded to the agent " +
            "download folder.",
        presentation = ApprovalPresentation.DOWNLOAD,
    )
    if (!gate.outcome.isApproved) return false
    if (warning != null && !gate.asked) {
        val outcome = requestApproval(
            actionLabel = "Download \"$fileName\"?",
            host = normalizeBrowserHost(host),
            allowLabel = "Download anyway",
            detail = approvalContextDetail(
                host = normalizeBrowserHost(host),
                actionLabel = "Download \"$fileName\"",
                objectDetail = objectDetail + "\nWarning: $warning",
                consequence = "The file is downloaded to the " +
                    "agent download folder.",
                why = "This kind of file can be dangerous, " +
                    "so it warns every time, even when " +
                    "downloads are allowed on this site.",
            ),
        )
        return outcome.isApproved
    }
    return true
}

internal suspend fun BrowserSession.requestApproval(
    actionLabel: String,
    host: String?,
    allowLabel: String = "Allow once",
    detail: String = "",
    alwaysAskLabel: String? = null,
    presentation: ApprovalPresentation =
        ApprovalPresentation.STEP,
    thisTurnActions: List<SiteAction> = emptyList(),
): ApprovalOutcome {
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    var alwaysAsk = false
    val outcome = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) {
                return@withLock ApprovalOutcome.Cancelled
            }
            val req = SensitiveApprovalRequest(
                actionLabel = actionLabel,
                detail = detail,
                host = host,
                allowLabel = allowLabel,
                alwaysAskLabel = alwaysAskLabel,
                presentation = presentation,
                thisTurnActions = thisTurnActions,
            )
            _pendingSensitiveApproval.value = req
            auditLog.log(
                sessionId, "approval_requested",
                mapOf("label" to actionLabel),
            )
            try {
                val remaining =
                    (deadline - System.currentTimeMillis())
                        .coerceAtLeast(1)
                awaitingUser {
                    withTimeoutOrNull(remaining) { req.result.await() }
                }
            } finally {
                alwaysAsk = req.alwaysAsk
                if (_pendingSensitiveApproval.value == req) {
                    _pendingSensitiveApproval.value = null
                }
            }
        }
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
    }
    val answered = outcome ?: ApprovalOutcome.TimedOut(approvalTimeoutMs)
    auditLog.log(
        sessionId, "approval_answered",
        mapOf("approved" to answered.isApproved.toString()),
    )
    return answered
}

fun BrowserSession.resolveSensitiveApproval(
    approved: Boolean,
    denialReason: String? = null,
    alwaysAsk: Boolean = false,
) {
    _pendingSensitiveApproval.value?.let { req ->
        req.alwaysAsk = alwaysAsk
        req.result.complete(
            if (approved) ApprovalOutcome.Approved
            else ApprovalOutcome.Denied(denialReason),
        )
    }
}

suspend fun BrowserSession.requestScriptApproval(
    explanation: String,
    verdictClean: Boolean,
    reason: String?,
    code: String,
    host: String = "",
    scriptName: String = "",
): ApprovalOutcome {
    val norm = normalizeBrowserHost(host)
    if (norm.isNotBlank()) {
        val profile = ensureSiteProfile(norm)
            ?: return ApprovalOutcome.Denied(
                "The user did not choose permissions for $norm, " +
                    "so the script was not run.",
            )
        if (profile.level(SiteAction.SCRIPTS) ==
            PermissionLevel.BLOCK
        ) {
            return ApprovalOutcome.SystemDenied(
                "Scripts are set to Block for ${profile.host}, " +
                    "so this script was not run. The user can " +
                    "change it in Browser settings, under " +
                    "Agent access.",
            )
        }
    } else {
        ensureAgentWebOnboarding()
    }
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    val label = if (scriptName.isNotBlank()) {
        "Run script \"$scriptName\""
    } else {
        "Run a script on ${norm.ifBlank { "this site" }}"
    }
    val outcome = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) {
                return@withLock ApprovalOutcome.Cancelled
            }
            val req = ScriptApprovalRequest(
                explanation = explanation,
                verdictClean = verdictClean,
                reason = reason,
                code = code,
                detail = approvalContextDetail(
                    host = norm,
                    actionLabel = label,
                    objectDetail = explanation,
                    consequence = "The script runs on this page. " +
                        "It can read and change what is on " +
                        "the page.",
                    why = "New or changed scripts always ask " +
                        "again, even when Scripts is set to " +
                        "This site.",
                ),
            )
            _pendingScriptApproval.value = req
            auditLog.log(
                sessionId, "script_approval_requested",
                mapOf("clean" to verdictClean.toString()),
            )
            try {
                val remaining =
                    (deadline - System.currentTimeMillis())
                        .coerceAtLeast(1)
                awaitingUser {
                    withTimeoutOrNull(remaining) { req.result.await() }
                }
            } finally {
                if (_pendingScriptApproval.value == req) {
                    _pendingScriptApproval.value = null
                }
            }
        }
    }
    val answered = outcome ?: ApprovalOutcome.TimedOut(approvalTimeoutMs)
    auditLog.log(
        sessionId, "script_approval_answered",
        mapOf("approved" to answered.isApproved.toString()),
    )
    return answered
}

fun BrowserSession.resolveScriptApproval(
    approved: Boolean,
    denialReason: String? = null,
) {
    _pendingScriptApproval.value?.result?.complete(
        if (approved) ApprovalOutcome.Approved
        else ApprovalOutcome.Denied(denialReason),
    )
}

suspend fun BrowserSession.requestSavedScriptGate(
    host: String,
    scriptName: String,
): ApprovalOutcome = gateSiteAction(
    host = host,
    action = SiteAction.SCRIPTS,
    actionLabel = "Run saved script \"$scriptName\"",
    objectDetail = "Saved script: $scriptName",
    consequence = "The saved script runs on this page.",
).outcome

internal fun BrowserSession.onLoginSuccess(
    tabId: String,
    host: String,
    incognito: Boolean,
) {
    if (incognito) return
    val norm = HostFamily.bare(normalizeBrowserHost(host))
    if (norm.isBlank()) return
    val key = "$tabId|$norm"
    synchronized(loginOfferKeys) {
        if (!loginOfferKeys.add(key)) return
    }
    scope.launch {
        try {
            val deadline =
                System.currentTimeMillis() + approvalTimeoutMs
            while (System.currentTimeMillis() < deadline) {
                val saveBox = passwordBoxes.value[tabId]
                val busy = _pendingSiteApproval.value != null ||
                    _pendingSensitiveApproval.value != null ||
                    _pendingScriptApproval.value != null ||
                    _pendingOnboarding.value != null ||
                    _pendingLoginOffer.value != null
                if (saveBox?.kind != PasswordBoxKind.SAVE && !busy) {
                    break
                }
                delay(300)
            }
            if (tabId !in tabsMap) return@launch
            val generation = taskGeneration
            val choice = withTimeoutOrNull(approvalTimeoutMs) {
                approvalMutex.withLock {
                    if (generation != taskGeneration &&
                        _taskBrief.value != null
                    ) {
                        return@withLock null
                    }
                    val req = LoginPermissionOfferRequest(
                        host = norm,
                        currentProfile = siteProfileFor(
                            norm, includeExpired = true,
                        ),
                    )
                    _pendingLoginOffer.value = req
                    try {
                        awaitingUser {
                            withTimeoutOrNull(approvalTimeoutMs) {
                                req.result.await()
                            }
                        }
                    } finally {
                        if (_pendingLoginOffer.value == req) {
                            _pendingLoginOffer.value = null
                        }
                    }
                }
            }
            if (choice != null) {
                updateSitePermissionProfile(norm, choice)
            }
            auditLog.log(
                sessionId, "login_permission_offer_answered",
                mapOf(
                    "host" to norm,
                    "changed" to (choice != null).toString(),
                ),
            )
        } finally {
            synchronized(loginOfferKeys) { loginOfferKeys.remove(key) }
        }
    }
}

fun BrowserSession.resolveLoginOffer(choice: SiteModeChoice?) {
    _pendingLoginOffer.value?.result?.complete(choice)
}

suspend fun BrowserSession.requestUserScriptApproval(
    draft: UserScriptDraft,
    explanation: String = "",
    verdictClean: Boolean = true,
    reason: String? = null,
): UserScriptApprovalOutcome {
    ensureAgentWebOnboarding()
    val generation = taskGeneration
    val deadline = System.currentTimeMillis() + approvalTimeoutMs
    val outcome = withTimeoutOrNull(approvalTimeoutMs) {
        approvalMutex.withLock {
            if (generation != taskGeneration) {
                return@withLock UserScriptApprovalOutcome.Cancelled
            }
            val req = UserScriptApprovalRequest(
                draft,
                explanation = explanation,
                verdictClean = verdictClean,
                reason = reason,
            )
            _pendingUserScriptApproval.value = req
            auditLog.log(
                sessionId, "user_script_approval_requested",
                mapOf("name" to draft.name),
            )
            try {
                val remaining =
                    (deadline - System.currentTimeMillis())
                        .coerceAtLeast(1)
                awaitingUser {
                    withTimeoutOrNull(remaining) { req.result.await() }
                }
            } finally {
                if (_pendingUserScriptApproval.value == req) {
                    _pendingUserScriptApproval.value = null
                }
            }
        }
    }
    val answered = outcome
        ?: UserScriptApprovalOutcome.TimedOut(approvalTimeoutMs)
    auditLog.log(
        sessionId, "user_script_approval_answered",
        mapOf(
            "name" to draft.name,
            "approved" to
                (answered is UserScriptApprovalOutcome.Approved)
                    .toString(),
        ),
    )
    return answered
}

fun BrowserSession.resolveUserScriptApproval(
    decision: UserScriptApprovalDecision?,
    denialReason: String? = null,
) {
    _pendingUserScriptApproval.value?.result?.complete(
        if (decision != null) {
            UserScriptApprovalOutcome.Approved(decision)
        } else {
            UserScriptApprovalOutcome.Denied(denialReason)
        },
    )
}

internal fun BrowserSession.siteDeniedMessage(host: String): String =
    "The user did not approve browsing $host, so the page was not opened. " +
        "Do not retry this site; ask the user, or continue on an approved site."

suspend fun BrowserSession.requestClickOrSendApproval(
    ctx: ActionContext,
    actionLabel: String,
    detail: String = "",
): ApprovalOutcome {
    val fixed = FixedAskClassifier.classify(ctx)
    if (fixed != null) {
        return requestFixedApproval(
            host = ctx.host,
            kind = fixed,
            actionLabel = actionLabel,
            objectDetail = detail,
        )
    }
    val action = FixedAskClassifier.actionFor(ctx)
    return gateSiteAction(
        host = ctx.host,
        action = action,
        actionLabel = actionLabel,
        objectDetail = detail,
        consequence = if (action == SiteAction.SEND) {
            "The form or message is sent on this site."
        } else {
            "The control is clicked on this site."
        },
    ).outcome
}

suspend fun BrowserSession.ensureCurrentSiteAccess(): ApprovalOutcome {
    val tab = agentTab() ?: return ApprovalOutcome.Approved
    val host = hostOf(tab.url)
    if (host.isBlank()) return ApprovalOutcome.Approved
    return ensureSiteAccess(
        host,
        objectDetail = "Page: ${tab.title.ifBlank { host }}",
    )
}

fun BrowserSession.adBlockAllowlist(): Set<String> =
    adBlockAllowlistCache ?: (store?.adBlockAllowlist() ?: emptySet())
        .also { adBlockAllowlistCache = it }

fun BrowserSession.isAdBlockAllowlisted(host: String): Boolean =
    AdBlock.isAllowlisted(host, adBlockAllowlist())

fun BrowserSession.setAdBlockAllowlisted(
    host: String,
    allowlisted: Boolean,
) {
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
    return (drivers[tab.id] as? WebViewDriver)
        ?.blockedCountOnPage() ?: 0
}
