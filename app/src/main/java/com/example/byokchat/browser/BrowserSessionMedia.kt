package com.example.byokchat.browser

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch


internal suspend fun BrowserSession.probePageMedia(tabId: String): PageMedia? {
    val tab = tabsMap[tabId] ?: return null
    val driver = drivers[tabId] ?: return null
    val raw = runCatching { driver.evaluateJs(MEDIA_PROBE_JS) }.getOrNull()
        ?: return null
    return parsePageMediaProbe(
        json = unquoteJsResult(raw),
        tabId = tab.id,
        incognito = tab.mode == TabMode.INCOGNITO,
        host = AddressInput.hostOf(tab.url),
    )
}

internal suspend fun BrowserSession.probeAllPageMedia(): List<PageMedia> =
    tabsMap.keys.mapNotNull { probePageMedia(it) }

internal fun BrowserSession.onMediaPlaybackSignal(tab: TabState, playing: Boolean) {
    if (!backgroundPlaybackEnabled) return
    if (playing) drivers[tab.id]?.setBackgroundPlaybackKeepVisible(true)
    backgroundMedia?.onPlaybackSignal(tab.id, playing)
    if (!playing) scheduleDiscardPass()
}

internal suspend fun BrowserSession.controlPageMedia(tabId: String, control: MediaControl, seekSec: Double?) {
    val driver = drivers[tabId] ?: return
    if (control == MediaControl.PAUSE || control == MediaControl.STOP) {
        driver.noteExplicitUserMediaPause()
    }
    when (control) {
        MediaControl.NEXT ->
            driver.dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
        MediaControl.PREVIOUS ->
            driver.dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        else -> driver.evaluateJs(mediaControlJs(control, seekSec))
    }
}

fun BrowserSession.exitFullscreen() {
    val exit = fullscreenExit
    clearFullscreenState()
    exit?.invoke()
}

internal fun BrowserSession.clearFullscreenState() {
    fullscreenExit = null
    _fullscreenView.value = null
    fullscreenTabId = null
    fullscreenAutoByRotation = false
    pendingRotationFullscreenTabId = null
    _rotationImmersiveTabId.value = null
    _fullscreenOrientation.value = FullscreenOrientation.UNSPECIFIED
    autoFullscreenWatchJob?.cancel()
    autoFullscreenWatchJob = null
}

fun BrowserSession.exitRotationImmersive() {
    exitFullscreen()
}

fun BrowserSession.onBrowserScreenLeft() {
    lastBrowserOrientation = null
    if (_fullscreenView.value != null || _rotationImmersiveTabId.value != null) {
        exitFullscreen()
    }
}

internal fun BrowserSession.agentUsingWebOnTab(tabId: String?): Boolean =
    AgentWebSessionPolicy.isAgentUsingWebOnTab(
        taskActive = _taskBrief.value != null,
        ownership = _ownership.value,
        tabId = tabId,
        agentTabId = agentTabIdInternal,
    )

fun BrowserSession.onBrowserOrientationChanged(current: DeviceOrientation) {
    val previous = lastBrowserOrientation
    lastBrowserOrientation = current
    val viewedId = viewedTabIdInternal
    val action = FullscreenPolicy.rotationAction(
        previous = previous,
        current = current,
        fullscreenActive = _fullscreenView.value != null,
        immersiveActive = _rotationImmersiveTabId.value != null,
        autoByRotation = fullscreenAutoByRotation,
        agentDrivingViewedTab = agentUsingWebOnTab(viewedId),
    )
    when (action) {
        FullscreenPolicy.RotationAction.ENTER -> {
            val tab = viewedTab() ?: return
            enterRotationFullscreen(tab)
        }
        FullscreenPolicy.RotationAction.EXIT -> exitFullscreen()
        FullscreenPolicy.RotationAction.NONE -> Unit
    }
}

internal fun BrowserSession.enterRotationFullscreen(tab: TabState) {
    pendingRotationFullscreenTabId = tab.id
    scope.launch {
        val raw = runCatching {
            unquoteJsResult(
                driverFor(tab).evaluateJs(
                    FullscreenPolicy.REQUEST_ROTATION_FULLSCREEN_JS,
                    3_000,
                ),
            )
        }.getOrDefault("")
        val probe = FullscreenPolicy.parseProbe(raw)
        if (!probe.isPlayingVideo || viewedTabIdInternal != tab.id ||
            agentUsingWebOnTab(tab.id) ||
            lastBrowserOrientation != DeviceOrientation.LANDSCAPE
        ) {
            if (pendingRotationFullscreenTabId == tab.id) {
                pendingRotationFullscreenTabId = null
            }
            return@launch
        }
        fullscreenAutoByRotation = _fullscreenView.value != null &&
            fullscreenTabId == tab.id
        _rotationImmersiveTabId.value = tab.id
        _fullscreenOrientation.value = FullscreenOrientation.UNSPECIFIED
        watchAutoFullscreen(tab.id)
    }
}

internal fun BrowserSession.watchAutoFullscreen(tabId: String) {
    autoFullscreenWatchJob?.cancel()
    autoFullscreenWatchJob = scope.launch {
        while (true) {
            delay(1_500)
            val active = _rotationImmersiveTabId.value == tabId ||
                (fullscreenAutoByRotation && fullscreenTabId == tabId)
            if (!active) return@launch
            val tab = tabsMap[tabId] ?: run {
                exitFullscreen()
                return@launch
            }
            val raw = runCatching {
                unquoteJsResult(
                    driverFor(tab).evaluateJs(FullscreenPolicy.PROBE_JS, 3_000),
                )
            }.getOrDefault("")
            if (raw.isBlank()) continue
            val probe = FullscreenPolicy.parseProbe(raw)
            if (FullscreenPolicy.shouldExitAutoFullscreen(probe)) {
                exitFullscreen()
                return@launch
            }
        }
    }
}

internal fun BrowserSession.exitAutoFullscreenIfAgentDriving() {
    val immersiveTabId = _rotationImmersiveTabId.value
    if (immersiveTabId != null && agentUsingWebOnTab(immersiveTabId)) {
        _rotationImmersiveTabId.value = null
        if (_fullscreenView.value == null) {
            fullscreenAutoByRotation = false
            pendingRotationFullscreenTabId = null
            autoFullscreenWatchJob?.cancel()
            autoFullscreenWatchJob = null
        }
        return
    }
    if (fullscreenAutoByRotation && agentUsingWebOnTab(fullscreenTabId)) {
        _fullscreenOrientation.value = FullscreenOrientation.UNSPECIFIED
    }
}

internal fun BrowserSession.probeFullscreenOrientation(tabId: String) {
    val tab = tabsMap[tabId] ?: return
    scope.launch {
        val raw = runCatching {
            unquoteJsResult(
                driverFor(tab).evaluateJs(FullscreenPolicy.PROBE_JS, 3_000),
            )
        }.getOrDefault("")
        if (fullscreenTabId != tabId || _fullscreenView.value == null) {
            return@launch
        }
        val probe = FullscreenPolicy.parseProbe(raw)
        _fullscreenOrientation.value = FullscreenPolicy.orientationForProbe(
            probe = probe,
            autoByRotation = fullscreenAutoByRotation,
            agentDrivingTab = agentUsingWebOnTab(tabId),
        )
    }
}
