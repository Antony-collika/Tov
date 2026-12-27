package com.example.byokchat.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal suspend fun WebViewDriver.awaitLoad(deferred: CompletableDeferred<LoadResult>, url: String): LoadResult =
    withTimeoutOrNull(LOAD_TIMEOUT_MS) { deferred.await() }
        ?: run {
            pendingLoad.compareAndSet(deferred, null)
            LoadResult(url, "", false, "Timed out after 30 seconds while loading $url.")
        }

internal suspend fun WebViewDriver.loadUrlImpl(url: String): LoadResult {
    val deferred = CompletableDeferred<LoadResult>()
    val target = PrivacyPolicy.navigationUrl(
        url, privacyMode, strictWhitelistProvider(),
    )
    if (PrivacyPolicy.isHttp(url) && PrivacyPolicy.isHttps(target)) {
        lastUpgradeFromUrl = url
        lastUpgradeAtMs = System.currentTimeMillis()
    }
    withContext(Dispatchers.Main) {
        pendingLoad.set(deferred)
        val wv = getOrCreate()
        wv.settings.mediaPlaybackRequiresUserGesture = false
        applySitePrivacy(wv, target)
        val headers = PrivacyPolicy.gpcHeaders(
            target, privacyMode, strictWhitelistProvider(),
        )
        if (headers.isEmpty()) {
            wv.loadUrl(target)
        } else {
            wv.loadUrl(target, headers)
        }
    }
    return awaitLoad(deferred, target)
}

internal suspend fun WebViewDriver.loadBlankImpl() {
    runCatching { loadUrl("about:blank") }
}

internal suspend fun WebViewDriver.reloadPageImpl(): Boolean {
    val deferred = CompletableDeferred<LoadResult>()
    val url = currentUrl()
    withContext(Dispatchers.Main) {
        pendingLoad.set(deferred)
        val wv = getOrCreate()
        wv.settings.mediaPlaybackRequiresUserGesture = false
        wv.reload()
    }
    return awaitLoad(deferred, url).ok
}

internal suspend fun WebViewDriver.stopLoadingImpl() {
    withContext(Dispatchers.Main) { webView?.stopLoading() }
    pendingLoad.getAndSet(null)?.complete(
        LoadResult(currentUrl(), currentTitle(), false, "Loading stopped."),
    )
}

internal suspend fun WebViewDriver.findInPageImpl(query: String) {
    withContext(Dispatchers.Main) { getOrCreate().findAllAsync(query) }
}

internal suspend fun WebViewDriver.findNextImpl(forward: Boolean) {
    withContext(Dispatchers.Main) { webView?.findNext(forward) }
}

internal suspend fun WebViewDriver.clearFindImpl() {
    withContext(Dispatchers.Main) { webView?.clearMatches() }
}

internal suspend fun WebViewDriver.currentUrlImpl(): String = withContext(Dispatchers.Main) { webView?.url ?: "" }

internal suspend fun WebViewDriver.currentTitleImpl(): String = withContext(Dispatchers.Main) { webView?.title ?: "" }

internal suspend fun WebViewDriver.evaluateJsImpl(script: String, timeoutMs: Long): String {
    val result = withTimeoutOrNull(timeoutMs.coerceAtLeast(1)) {
        withContext(Dispatchers.Main) {
            val wv = getOrCreate()
            suspendCancellableCoroutine { cont ->
                wv.evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value ?: "null")
                }
            }
        }
    }
    return result ?: throw IllegalStateException(
        "The page did not answer within ${timeoutMs / 1000} seconds " +
            "(it may be busy or still loading).",
    )
}

internal suspend fun WebViewDriver.goBackImpl(): Boolean {
    val can = withContext(Dispatchers.Main) { getOrCreate().canGoBack() }
    if (!can) return false
    val deferred = CompletableDeferred<LoadResult>()
    withContext(Dispatchers.Main) {
        pendingLoad.set(deferred)
        getOrCreate().goBack()
    }
    awaitLoad(deferred, currentUrl())
    return true
}

internal suspend fun WebViewDriver.goForwardImpl(): Boolean {
    val can = withContext(Dispatchers.Main) { getOrCreate().canGoForward() }
    if (!can) return false
    val deferred = CompletableDeferred<LoadResult>()
    withContext(Dispatchers.Main) {
        pendingLoad.set(deferred)
        getOrCreate().goForward()
    }
    awaitLoad(deferred, currentUrl())
    return true
}

internal suspend fun WebViewDriver.canGoBackImpl(): Boolean = withContext(Dispatchers.Main) { getOrCreate().canGoBack() }

internal suspend fun WebViewDriver.canGoForwardImpl(): Boolean = withContext(Dispatchers.Main) { getOrCreate().canGoForward() }
