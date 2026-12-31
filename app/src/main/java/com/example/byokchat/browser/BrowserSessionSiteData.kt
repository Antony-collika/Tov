package com.example.byokchat.browser

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


internal fun BrowserSession.gateSettings(): BrowserSettings =
    cachedGateSettings ?: browserSettings().also {
        cachedGateSettings = it
    }

fun BrowserSession.strictWhitelistHosts(): List<String> =
    (store?.strictWhitelistHosts() ?: emptySet()).sorted()

fun BrowserSession.setStrictWhitelistHost(host: String, enabled: Boolean) {
    store?.setStrictWhitelistHost(host, enabled)
    drivers.values.filterIsInstance<WebViewDriver>()
        .forEach { it.applyPrivacySettings() }
}

fun BrowserSession.currentSiteHost(): String =
    AddressInput.hostOf(viewedTab()?.url ?: "")

fun BrowserSession.knownHosts(): List<String> {
    val hosts = linkedSetOf<String>()
    fun add(host: String) {
        val bare = HostFamily.bare(host)
        if (bare.isNotBlank()) hosts += bare
    }
    store?.history().orEmpty().forEach {
        add(AddressInput.hostOf(it.url))
    }
    store?.bookmarks().orEmpty().forEach {
        add(AddressInput.hostOf(it.url))
    }
    add(currentSiteHost())
    store?.sitePermissions().orEmpty().forEach { add(it.host) }
    popupAllowSites().forEach { add(it) }
    strictWhitelistHosts().forEach { add(it) }
    store?.adBlockAllowlist().orEmpty().forEach { add(it) }
    return hosts.toList()
}

fun BrowserSession.siteDataSites(onResult: (List<SiteDataSite>) -> Unit) {
    val base = SiteDataPolicy.sites(
        history = store?.history().orEmpty(),
        extraHosts = knownHosts(),
        currentHost = currentSiteHost(),
    )
    val cookieBytes = HashMap<String, Long>()
    runCatching {
        val cm = CookieManager.getInstance()
        for (site in base) {
            var bytes = 0L
            for (variant in HostFamily.variants(site.host)) {
                for (scheme in listOf("https", "http")) {
                    cm.getCookie("$scheme://$variant")?.let {
                        bytes += it.toByteArray(Charsets.UTF_8).size
                    }
                }
            }
            if (bytes > 0) cookieBytes[site.host] = bytes
        }
    }
    val withCookies = base.map {
        it.copy(cookiesBytes = cookieBytes[it.host] ?: 0L)
    }
    runCatching {
        WebStorage.getInstance().getOrigins { origins ->
            val usage = HashMap<String, Long>()
            origins?.forEach { (origin, value) ->
                val host = HostFamily.bare(
                    AddressInput.hostOf(origin.toString()),
                )
                val used = (value as? WebStorage.Origin)
                    ?.usage?.coerceAtLeast(0L) ?: 0L
                if (host.isNotBlank() && used > 0) {
                    usage[host] = (usage[host] ?: 0L) + used
                }
            }
            onResult(
                withCookies.map {
                    it.copy(siteDataBytes = usage[it.host] ?: 0L)
                }.sortedWith(
                    compareByDescending<SiteDataSite> { it.totalBytes }
                        .thenBy { it.host },
                ),
            )
        }
    }.onFailure { onResult(withCookies) }
}

fun BrowserSession.sharedCacheBytes(): Long {
    val dir = appContext?.cacheDir ?: return 0L
    return runCatching {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}

fun BrowserSession.ensureFilterListsReady() {
    appContext?.let { AdBlockManager.init(it) }
    if (browserSettings().adBlock) {
        AdBlockManager.ensureUpdating()
    }
}

fun BrowserSession.saveBrowserSettings(settings: BrowserSettings) {
    val backgroundWasEnabled = browserSettings().backgroundPlayback
    val scriptScopeWas = browserSettings().scriptScope
    store?.saveSettings(settings)
    passwordController.settingsChanged(settings)
    cachedGateSettings = settings
    backgroundPlaybackEnabled = settings.backgroundPlayback
    if (!settings.backgroundPlayback) {
        backgroundMedia?.stopAll()
    } else if (!backgroundWasEnabled) {
        backgroundMedia?.refreshAll()
    }
    drivers.entries.forEach { (tabId, driver) ->
        val mode = tabsMap[tabId]?.mode ?: TabMode.USER
        driver.setMediaAutoplayPolicy(
            mediaAutoplayPolicy(mode, settings.videoAutoplay),
        )
    }
    drivers.values.filterIsInstance<WebViewDriver>().forEach { d ->
        d.userAgentChoice = settings.userAgent
        d.textZoom = settings.textZoom
        d.blockThirdPartyCookies = settings.blockThirdPartyCookies
        d.privacyMode = settings.privacyMode
        d.passwordOfferEnabled = settings.offerToSavePasswords
        d.passwordAutofillEnabled = settings.passwordAutofill
        d.applyPasswordCapture()
        d.blockPopups = settings.blockPopups
        d.typingSimulationEnabled = settings.typingSimulationEnabled
        d.autoTypingGapSpeedMultiplier = settings.autoTypingGapSpeedMultiplier
        d.autoTypingHesitationSpeedMultiplier =
            settings.autoTypingHesitationSpeedMultiplier
        d.applyPageConvenienceSettings(settings, force = true)
    }
    refreshAutoRunScripts()
    if (settings.scriptScope != scriptScopeWas ||
        !PageConveniencePolicy.effective(settings).autoRunScripts
    ) {
        stopAllAutoRunRuns()
    }
    if (settings.troublePauseUntilMs > System.currentTimeMillis() &&
        settings.troublePauseUntilMs != troublePauseArmedUntil
    ) {
        troublePauseTabId = viewedTabIdInternal
    }
    armTroublePauseExpiry(settings)
}

internal fun BrowserSession.armTroublePauseExpiry(settings: BrowserSettings) {
    troublePauseJob?.cancel()
    troublePauseJob = null
    troublePauseArmedUntil = settings.troublePauseUntilMs
    val until = settings.troublePauseUntilMs
    val waitMs = until - System.currentTimeMillis()
    if (until != PageConveniencePolicy.UNTIL_TURNED_BACK_ON && waitMs > 0) {
        if (troublePauseTabId == null) troublePauseTabId = viewedTabIdInternal
        troublePauseJob = scope.launch {
            delay(waitMs)
            if (browserSettings().troublePauseUntilMs == until) {
                val tabId = troublePauseTabId
                saveBrowserSettings(
                    browserSettings().copy(troublePauseUntilMs = 0L),
                )
                if (tabId != null && tabId == viewedTabIdInternal &&
                    ownership.value == BrowserOwnership.UserDriving
                ) {
                    reload(agentDriven = false)
                }
            }
        }
    }
}

fun BrowserSession.clearBrowsingData(
    history: Boolean,
    cookiesAndSiteData: Boolean,
    cache: Boolean,
    sitePermissions: Boolean,
    downloadsList: Boolean,
) {
    if (history) {
        store?.clearHistory(0)
        tabsMap.values.forEach { it.savedState = null }
        drivers.values.filterIsInstance<WebViewDriver>()
            .forEach { it.clearHistory() }
        persistSession()
    }
    if (downloadsList) {
        store?.clearDownloadsList()
        _downloads.value = emptyList()
        _downloadProgress.value = emptyMap()
    }
    if (sitePermissions) store?.clearSitePermissions()
    if (cookiesAndSiteData) {
        runCatching {
            IncognitoProfiles.clearProfileData(null)
            incognitoProfileName?.let { IncognitoProfiles.clearProfileData(it) }
            appContext?.let { WebViewDatabase.getInstance(it).clearFormData() }
        }
        store?.clearLoginSkipKeys()
        store?.clearFavicons()
        loginResolvedKeys.clear()
    }
    if (cache) {
        drivers.values.filterIsInstance<WebViewDriver>().forEach { driver ->
            runCatching { driver.webViewOrNull()?.clearCache(true) }
        }
    }
    auditLog.log(sessionId, "clear_browsing_data", emptyMap())
}

fun BrowserSession.clearSiteData(
    hosts: Collection<String>,
    categories: Set<ClearCategory>,
) {
    val requestedHosts = hosts.map { HostFamily.bare(it) }
        .filter { it.isNotBlank() }.distinct()
    val bareHosts = (requestedHosts + knownHosts().filter { known ->
        requestedHosts.any { known == it || known.endsWith(".$it") }
    }).distinct()
    if (bareHosts.isEmpty() || categories.isEmpty()) return
    if (ClearCategory.COOKIES in categories ||
        ClearCategory.SITE_DATA in categories
    ) {
        runCatching {
            val cm = CookieManager.getInstance()
            for (host in bareHosts) {
                for (variant in HostFamily.variants(host)) {
                    for (scheme in listOf("https", "http")) {
                        if (ClearCategory.COOKIES in categories) {
                            cm.getCookie("$scheme://$variant")
                                ?.split(";")?.forEach { cookie ->
                                    val name = cookie
                                        .substringBefore('=').trim()
                                    if (name.isNotBlank()) {
                                        cm.setCookie(
                                            "$scheme://$variant",
                                            "$name=; Max-Age=0; Path=/",
                                        )
                                    }
                                }
                        }
                        if (ClearCategory.SITE_DATA in categories) {
                            WebStorage.getInstance()
                                .deleteOrigin("$scheme://$variant")
                        }
                    }
                }
            }
            if (ClearCategory.COOKIES in categories) cm.flush()
            if (ClearCategory.SITE_DATA in categories) {
                WebStorage.getInstance().getOrigins { origins ->
                    origins?.keys?.forEach { origin ->
                        val originHost = HostFamily.bare(
                            AddressInput.hostOf(origin.toString()),
                        )
                        if (requestedHosts.any {
                                originHost == it ||
                                    originHost.endsWith(".$it")
                            }
                        ) {
                            WebStorage.getInstance()
                                .deleteOrigin(origin.toString())
                        }
                    }
                }
            }
        }
    }
    if (ClearCategory.HISTORY in categories) {
        store?.deleteHistoryForHosts(bareHosts)
    }
    if (ClearCategory.COOKIES in categories ||
        ClearCategory.SITE_DATA in categories
    ) {
        store?.deleteFaviconsForHosts(bareHosts)
    }
    auditLog.log(
        sessionId, "clear_site_data",
        mapOf(
            "hosts" to bareHosts.size.toString(),
            "categories" to categories.joinToString(",") { it.name },
        ),
    )
}
