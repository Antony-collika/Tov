package com.example.byokchat.browser

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout

enum class BrowserPreviewStatus { WORKING, DONE, STOPPED }

data class BrowserPreviewTask(
    val conversationId: String,
    val runKey: String,
    val agentId: String?,
    val agentName: String,
    val turnId: String,
    val tabId: String?,
    val status: BrowserPreviewStatus,
    val anchorMessageId: String? = null,
    val lastUrl: String = "",
)

internal fun BrowserSession.noteLiveBrowserTaskForPreview(
    live: LiveBrowserTask,
) {
    val current = _browserPreviewTask.value
    val sameTask = current != null &&
        current.runKey == live.runKey &&
        current.conversationId == live.conversationId
    val tabId = live.tabId ?: agentTabIdInternal
        ?: current?.takeIf { sameTask }?.tabId
    val next = BrowserPreviewTask(
        conversationId = live.conversationId,
        runKey = live.runKey,
        agentId = live.agentId,
        agentName = live.agentName,
        turnId = live.turnId,
        tabId = tabId,
        status = BrowserPreviewStatus.WORKING,
        anchorMessageId = current?.takeIf { sameTask }?.anchorMessageId,
        lastUrl = tabId?.let { tabsMap[it]?.url }
            ?.takeIf { it.isNotBlank() }
            ?: current?.takeIf { sameTask }?.lastUrl.orEmpty(),
    )
    if (next != current) _browserPreviewTask.value = next
}

internal fun BrowserSession.syncBrowserPreviewFromTabs() {
    val current = _browserPreviewTask.value ?: return
    val live = _liveBrowserTask.value
    val tabId = when {
        current.status == BrowserPreviewStatus.WORKING &&
            live != null && live.runKey == current.runKey ->
            live.tabId ?: agentTabIdInternal ?: current.tabId
        else -> current.tabId
    }
    val url = tabId?.let { tabsMap[it]?.url }
        ?.takeIf { it.isNotBlank() } ?: current.lastUrl
    val next = current.copy(tabId = tabId, lastUrl = url)
    if (next != current) _browserPreviewTask.value = next
}

internal fun BrowserSession.finishBrowserPreview(kind: AgentRunEnd) {
    val current = _browserPreviewTask.value ?: return
    if (current.status != BrowserPreviewStatus.WORKING) return
    val live = _liveBrowserTask.value
    if (live != null && live.runKey != current.runKey) return
    val tabId = live?.tabId ?: agentTabIdInternal ?: current.tabId
    _browserPreviewTask.value = current.copy(
        tabId = tabId,
        status = if (kind == AgentRunEnd.USER_STOP) {
            BrowserPreviewStatus.STOPPED
        } else {
            BrowserPreviewStatus.DONE
        },
        lastUrl = tabId?.let { tabsMap[it]?.url }
            ?.takeIf { it.isNotBlank() } ?: current.lastUrl,
    )
}

fun BrowserSession.closeBrowserPreview(runKey: String) {
    if (_browserPreviewTask.value?.runKey == runKey) {
        _browserPreviewTask.value = null
    }
}

fun BrowserSession.setBrowserPreviewAnchor(
    runKey: String,
    messageId: String?,
) {
    val current = _browserPreviewTask.value ?: return
    if (current.runKey != runKey) return
    if (current.anchorMessageId == messageId) return
    _browserPreviewTask.value = current.copy(anchorMessageId = messageId)
}

fun BrowserSession.setBrowserPreviewInteractive(
    tabId: String,
    interactive: Boolean,
) {
    val driver = drivers[tabId] as? WebViewDriver ?: return
    if (driver.previewInteractive == interactive) return
    driver.previewInteractive = interactive
    driver.webViewOrNull()?.let { driver.applyKeyboardFocusability(it) }
}

fun BrowserSession.attachAgentPreview(
    host: FrameLayout,
    tabId: String,
    onFrameReady: () -> Unit,
): WebView? {
    val tab = tabsMap[tabId] ?: return null
    if (!isAgentVisible(tab)) return null
    val driver = driverFor(tab) as? WebViewDriver ?: return null
    val wv = driver.getOrCreate()
    previewHost = host
    previewTabId = tabId
    if (wv.parent === host) {
        driver.previewHosted = true
        driver.applyKeyboardFocusability(wv)
        awaitPreviewFrame(host, wv, onFrameReady)
        return wv
    }
    if (driver.virtualHosted) {
        driver.onVirtualReleased = {
            if (previewHost === host && previewTabId == tabId) {
                attachAgentPreview(host, tabId, onFrameReady)
            }
        }
        return wv
    }
    driver.previewHosted = true
    driver.prepareReclaimFromPark()
    (wv.parent as? ViewGroup)?.removeView(wv)
    wv.alpha = 1f
    wv.visibility = View.VISIBLE
    wv.scaleX = 1f
    wv.scaleY = 1f
    wv.translationX = 0f
    wv.translationY = 0f
    wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    (wv as? TovWebView)?.updateActivityContext(host.context)
    host.addView(
        wv,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    driver.applyKeyboardFocusability(wv)
    wv.onResume()
    wv.requestLayout()
    awaitPreviewFrame(host, wv, onFrameReady)
    return wv
}

private fun BrowserSession.awaitPreviewFrame(
    host: FrameLayout,
    wv: WebView,
    onFrameReady: () -> Unit,
) {
    var delivered = false
    fun deliver() {
        if (delivered) return
        delivered = true
        if (previewHost === host && wv.parent === host) onFrameReady()
    }
    wv.invalidate()
    wv.postVisualStateCallback(
        System.nanoTime(),
        object : WebView.VisualStateCallback() {
            override fun onComplete(requestId: Long) = deliver()
        },
    )
    Handler(Looper.getMainLooper()).postDelayed({ deliver() }, 1_500L)
}

fun BrowserSession.detachAgentPreview(host: FrameLayout, tabId: String) {
    if (previewHost === host) {
        previewHost = null
        previewTabId = null
    }
    val tab = tabsMap[tabId] ?: return
    val driver = drivers[tab.id] as? WebViewDriver ?: return
    val wv = driver.webViewOrNull() ?: return
    if (wv.parent !== host) return
    host.removeView(wv)
    driver.previewHosted = false
    driver.previewInteractive = false
    Handler(Looper.getMainLooper()).post {
        if (wv.parent != null || driver.virtualHosted) {
            return@post
        }
        if (!driver.parkForPlayback(wv, fromRelease = true)) {
            val metrics = host.resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            wv.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            wv.layout(0, 0, width, height)
            (wv as? TovWebView)?.releaseActivityContext()
        }
    }
}

fun BrowserSession.isWebViewPreviewHosted(view: WebView): Boolean =
    drivers.values.filterIsInstance<WebViewDriver>()
        .firstOrNull { it.webViewOrNull() === view }
        ?.previewHosted == true

fun BrowserSession.noteWebViewInBrowser(view: WebView) {
    val driver = drivers.values.filterIsInstance<WebViewDriver>()
        .firstOrNull { it.webViewOrNull() === view } ?: return
    if (!driver.previewHosted) return
    driver.previewHosted = false
    driver.previewInteractive = false
    driver.applyKeyboardFocusability(view)
}

fun BrowserSession.showAgentTabInBrowser(tabId: String) {
    val tab = tabsMap[tabId] ?: return
    if (!isAgentVisible(tab)) return
    if (viewedTabIdInternal != tab.id) {
        viewedTabIdInternal = tab.id
        tab.lastUsedAt = System.currentTimeMillis()
        _webViewGeneration.value++
        updateTabsFlow()
        persistSession()
    }
}
