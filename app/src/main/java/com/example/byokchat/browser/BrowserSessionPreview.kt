package com.example.byokchat.browser

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import kotlinx.coroutines.sync.withLock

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

suspend fun BrowserSession.browserPreviewFinalCapture(tabId: String): ByteArray? =
    screenshotMutex.withLock {
        val tab = tabsMap[tabId] ?: return@withLock null
        if (!isAgentVisible(tab)) return@withLock null
        if (tab.url.isBlank() || tab.url == "about:blank") return@withLock null
        val driver = driverFor(tab)
        val presentation = runCatching { driver.presentation() }
            .getOrDefault(BrowserPresentation.DETACHED)
        val shot = if (presentation.isShownFrame) {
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
        shot.bytes
    }
