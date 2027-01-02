package com.example.byokchat.browser

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun WebViewDriver.applyPendingRestoredState(view: WebView, url: String) {
    val state = pendingRestoredState ?: return
    if (url.isBlank() || url == "about:blank") return
    pendingRestoredState = null
    val savedHost = AddressInput.hostOf(state.url)
    if (savedHost.isNotBlank() && savedHost != AddressInput.hostOf(url)) return
    val effective = if (state.formAppliesTo(url)) state else state.withoutForm()
    if (effective.scrollX == 0 && effective.scrollY == 0 &&
        effective.formJson == null
    ) return
    runCatching {
        view.evaluateJavascript(restoredScrollAndFormJs(effective), null)
    }
}

internal fun WebViewDriver.discardKeptScreenshotImpl() {
    val old = keptScreenshot
    keptScreenshot = null
    if (old != null && !old.isRecycled) old.recycle()
}

internal fun WebViewDriver.keepScreenshotOriginal(
    bitmap: Bitmap,
    maskedFieldCount: Int,
    uninspectableFrameCount: Int = 0,
) {
    val copy = runCatching {
        bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }.getOrNull() ?: return
    val old = keptScreenshot
    keptScreenshot = copy
    keptMaskedFieldCount = maskedFieldCount
    keptUninspectableFrameCount = uninspectableFrameCount
    if (old != null && old !== copy && !old.isRecycled) old.recycle()
}

internal fun WebViewDriver.webViewOrNull(): WebView? = webView

internal suspend fun WebViewDriver.ensureCreated(): WebView = withContext(Dispatchers.Main) { getOrCreate() }

internal suspend fun WebViewDriver.ensureViewportImpl() {
    withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        if (wv.width > 0 && wv.height > 0) return@withContext
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        wv.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY),
        )
        wv.layout(0, 0, width, height)
    }
}

internal suspend fun WebViewDriver.presentationImpl(): BrowserPresentation = withContext(Dispatchers.Main) {
    val wv = webView ?: return@withContext BrowserPresentation.DETACHED
    if (parkedForPlayback) return@withContext BrowserPresentation.OFFSCREEN_LAYOUT
    val fullyVisible = if (previewHosted && wv.width > 0 && wv.height > 0) {
        val frame = android.graphics.Rect()
        wv.getWindowVisibleDisplayFrame(frame)
        val location = IntArray(2)
        wv.getLocationOnScreen(location)
        location[0] >= frame.left && location[1] >= frame.top &&
            location[0] + wv.width <= frame.right &&
            location[1] + wv.height <= frame.bottom
    } else {
        true
    }
    PresentationClassifier.classify(
        virtualHosted = virtualHosted && virtualPresentation?.isShowing == true,
        shown = wv.isShown,
        windowVisible = wv.windowVisibility == View.VISIBLE,
        widthPx = wv.width,
        heightPx = wv.height,
        previewHosted = previewHosted,
        fullyVisible = fullyVisible,
    )
}

internal fun WebViewDriver.emit(event: DriverEvent) {
    runCatching { onEvent?.invoke(event) }
}

internal fun WebViewDriver.webViewCreationContext(): Context =
    WebViewActivityContext.current() ?: context.applicationContext

internal fun WebViewDriver.getOrCreate(): WebView {
    webView?.let { return it }
    val wv = TovWebView(webViewCreationContext())
    wv.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    val profile = profileName
    if (profile != null && IncognitoProfiles.supported()) {
        runCatching { WebViewCompat.setProfile(wv, profile) }
    }
    wv.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            lastAttachAtMs = System.currentTimeMillis()
        }

        override fun onViewDetachedFromWindow(view: View) = Unit
    })
    applyKeyboardFocusability(wv)
    wv.onSendSelectedText = { text -> onSendSelectedText?.invoke(text) }
    wv.keepWindowVisible = backgroundKeepVisible
    with(wv.settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        loadWithOverviewMode = true
        useWideViewPort = true
        setSupportMultipleWindows(true)
        javaScriptCanOpenWindowsAutomatically = false
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        cacheMode = WebSettings.LOAD_DEFAULT
        mediaPlaybackRequiresUserGesture = false
    }
    defaultUserAgent = wv.settings.userAgentString
    applyPageDownloadBridge(wv)
    applyPasswordCapture(wv)
    applyDisplaySettings(wv)
    applyYouTubeAdBlock(wv)
    applyAdBlock(wv)
    applyMediaSignal(wv)
    applyMutedAutoplay(wv)
    applyAutoRunScripts(wv)
    wv.setOnTouchListener { _, event ->
        onUserWebTouch(event)
        if (!agentTouchActive && event.actionMasked == MotionEvent.ACTION_DOWN) {
            lastUserTouchAtMs = System.currentTimeMillis()
        }
        trackUserMediaTouch(event)
        captureMotionTouch(event)
        false
    }
    SafeBrowsingSupport.enable(wv)
    applyPrivacySettings(wv)
    wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
        emit(DriverEvent.Download(url ?: "", userAgent ?: "", contentDisposition ?: "", mimeType ?: "", contentLength))
    }
    wv.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
        if (isDoneCounting) emit(DriverEvent.FindResult(activeMatchOrdinal, numberOfMatches))
    }
    wv.webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, startedFavicon: Bitmap?) {
            val startedHost = AddressInput.hostOf(url)
            if (HostFamily.bare(startedHost) != HostFamily.bare(faviconHost)) {
                favicon = null
                faviconHost = ""
            }
            if (startedFavicon != null) {
                favicon = startedFavicon
                faviconHost = startedHost
            }
            desktopSiteProvider(startedHost)?.let { desired ->
                if (desired != desktopSite) {
                    desktopSite = desired
                    applyDisplaySettings(view)
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastDesktopReloadAtMs > 10000L) {
                        desktopReloadCount = 0
                    }
                    if ((url.startsWith("http://") || url.startsWith("https://")) &&
                        desktopReloadCount < 2
                    ) {
                        lastDesktopReloadUrl = url
                        lastDesktopReloadAtMs = nowMs
                        desktopReloadCount++
                        view.post { runCatching { view.reload() } }
                    }
                }
            }
            currentPageHost = startedHost
            currentPageUrl = url
            blockedOnPage.set(0)
            applySitePrivacy(view, url)
            if (!documentStartSupported && conveniencePrivacyScript && strictFor(url)) {
                runCatching {
                    view.evaluateJavascript(
                        PrivacyPolicy.gpcScript(strictWhitelistProvider()),
                        null,
                    )
                }
            }
            if (PrivacyPolicy.staysHttpInStrict(
                    url, privacyMode, strictWhitelistProvider(),
                ) && url != lastInsecureWarnedUrl
            ) {
                lastInsecureWarnedUrl = url
                emit(DriverEvent.InsecurePage(url))
            }
            if (youtubeAdBlock && !documentStartSupported &&
                YoutubeAdBlock.isYouTubeUrl(url) &&
                !AdBlock.isAllowlisted(
                    AddressInput.hostOf(url), adBlockAllowlistProvider(),
                )
            ) {
                runCatching { view.evaluateJavascript(YoutubeAdBlock.SCRIPT, null) }
            }
            if (convenienceCosmeticScriptBridge && (adBlockEnabled || hideNotices) && !documentStartSupported) {
                runCatching { view.evaluateJavascript(cosmeticScript(), null) }
            }
            if (!desktopSite &&
                (convenienceOverflowLayoutFix || convenienceOverflowWatchers) &&
                !documentStartSupported
            ) {
                runCatching {
                    view.evaluateJavascript(
                        HorizontalOverflowGuard.installJs(
                            convenienceOverflowLayoutFix,
                            convenienceOverflowWatchers,
                        ),
                        null,
                    )
                }
            }
            if (!documentStartSupported &&
                BrowserViewport.needsScript(desktopSite, forceEnableZoom)
            ) {
                runCatching {
                    view.evaluateJavascript(
                        BrowserViewport.script(desktopSite, forceEnableZoom),
                        null,
                    )
                }
            }
            applyCosmeticFallback(view, url)
            if (!documentStartSupported && passwordCaptureEnabled) {
                runCatching {
                    view.evaluateJavascript(
                        PasswordCaptureScript.script(
                            passwordToken, passwordOfferEnabled,
                        ),
                        null,
                    )
                }
            }
            if (!documentStartSupported && convenienceMediaPlaybackTracking) {
                runCatching { view.evaluateJavascript(MEDIA_SIGNAL_JS, null) }
            }
            if (!documentStartSupported && convenienceMediaAutoplayControl) {
                if (mediaAutoplayPolicy == MediaAutoplayPolicy.MUTED_ONLY) {
                    runCatching {
                        view.evaluateJavascript(MutedAutoplay.INSTALL_JS, null)
                    }
                }
            }
            if (!documentStartSupported && convenienceAutoRunScripts) {
                runCatching {
                    autoRunProvider().forEach { registration ->
                        runCatching {
                            view.evaluateJavascript(registration.js, null)
                        }
                    }
                }
            }
            emit(DriverEvent.Started(url))
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            if (!adBlockEnabled || request.isForMainFrame) return null
            val url = request.url.toString()
            val requestType = RequestTypeMapper.requestType(
                url, request.requestHeaders, request.method ?: "GET",
            )
            val block = AdBlockManager.shouldBlock(
                url = url,
                sourceUrl = currentPageUrl,
                pageHost = currentPageHost,
                pageUrl = currentPageUrl,
                requestType = requestType,
                method = request.method ?: "GET",
                allowlist = adBlockAllowlistProvider(),
            )
            if (!block) return null
            blockedOnPage.incrementAndGet()
            return blockedResponse(requestType)
        }

        override fun onPageFinished(view: WebView, url: String) {
            currentPageHost = AddressInput.hostOf(url)
            currentPageUrl = url
            applyCosmeticFallback(view, url)
            if (convenienceMediaPlaybackTracking) {
                runCatching { view.evaluateJavascript(MEDIA_SIGNAL_JS, null) }
            }
            applyPendingRestoredState(view, url)
            emit(DriverEvent.Finished(url, view.title ?: ""))
            pendingLoad.getAndSet(null)?.complete(LoadResult(url, view.title ?: "", true, null))
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            currentPageHost = AddressInput.hostOf(url)
            currentPageUrl = url
            emit(DriverEvent.HistoryChanged(url))
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                val failedUrl = request.url.toString()
                val msg = plainLoadError(error.errorCode)
                emit(
                    DriverEvent.PageError(
                        failedUrl, msg,
                        detail = "code=${error.errorCode} ${error.description ?: ""}".trim(),
                    ),
                )
                pendingLoad.getAndSet(null)?.complete(
                    LoadResult(failedUrl, view.title ?: "", false, msg),
                )
                showErrorPage(view, failedUrl, msg)
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            if (request.isForMainFrame) {
                emit(DriverEvent.HttpError(request.url.toString(), errorResponse.statusCode))
            }
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            val url = error.url ?: view.url ?: ""
            val msg = "The site's security certificate could not be verified, so the page was not loaded."
            emit(DriverEvent.SslErrorEvent(url, msg))
            pendingLoad.getAndSet(null)?.complete(LoadResult(url, view.title ?: "", false, msg))
            showErrorPage(view, url, msg)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            emit(DriverEvent.RenderGone)
            pendingLoad.getAndSet(null)?.complete(
                LoadResult(view.url ?: "", "", false, "The page stopped unexpectedly. Reload to try again."),
            )
            if (webView === view) {
                webView = null
                adBlockHandler = null
                mutedAutoplayHandler = null
                mutedAutoplayApplied = null
                cosmeticHandler = null
                cosmeticKey = null
                gpcHandler = null
                gpcKey = null
                cosmeticBridgeInstalled = false
                passwordBridgeInstalled = false
                passwordCaptureHandler = null
                passwordCaptureKey = null
                autoRunHandlers.clear()
                autoRunBridgeInstalled = false
                pageDownloadBridgeInstalled = false
                mediaBridgeInstalled = false
                mediaSignalHandler = null
                overflowGuardHandler = null
                overflowGuardApplied = null
                viewportScriptHandler = null
                viewportScriptApplied = null
                pageConvenienceApplied = null
            }
            runCatching { view.destroy() }
            return true
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (url == ErrorPage.RETRY_URL) {
                val target = lastFailedUrl
                if (target.isNotBlank()) view.loadUrl(target)
                return true
            }
            if (url == ErrorPage.SEARCH_URL) {
                emit(DriverEvent.ErrorSearch(lastFailedUrl))
                return true
            }
            val scheme = request.url.scheme?.lowercase()
            val tabUnder = tabUnderHandler
            if (tabUnder != null && scheme !in setOf("about", "data", "blob")) {
                val isWeb = scheme == "http" || scheme == "https"
                val refererHost = request.requestHeaders
                    ?.entries?.firstOrNull {
                        it.key.equals("Referer", ignoreCase = true)
                    }?.value?.let { AddressInput.hostOf(it) }
                val attempt = TabUnderAttempt(
                    kind = when {
                        !isWeb -> TabUnderActionKind.EXTERNAL
                        request.isForMainFrame ->
                            TabUnderActionKind.MAIN_NAVIGATION
                        else -> TabUnderActionKind.IFRAME_NAVIGATION
                    },
                    sourceHost = refererHost?.takeIf { it.isNotBlank() }
                        ?: AddressInput.hostOf(view.url ?: currentPageUrl),
                    targetUrl = url,
                    targetHost = if (isWeb) {
                        AddressInput.hostOf(url)
                    } else {
                        TabUnderPolicy.externalHostOf(url)
                    },
                    hasGesture = request.hasGesture(),
                    isRedirect = request.isRedirect(),
                    isMainFrame = request.isForMainFrame,
                    method = request.method ?: "GET",
                    origin = tabUnderOrigin(request.hasGesture()),
                    gestureAtMs = tabUnderGestureAtMs(),
                )
                val verdict = runCatching { tabUnder(attempt) }
                    .getOrNull()
                if (verdict?.decision == TabUnderDecision.BLOCK) {
                    return true
                }
            }
            if ((scheme == "http" || scheme == "https") &&
                request.isForMainFrame &&
                (request.method ?: "GET").equals("GET", ignoreCase = true)
            ) {
                val gate = redirectGate
                if (gate != null && runCatching { gate(url) }
                        .getOrDefault(false)
                ) {
                    onRedirectHeld?.invoke(url)
                    return true
                }
                val transformed = PrivacyPolicy.navigationUrl(
                    url, privacyMode, strictWhitelistProvider(),
                )
                if (transformed != url) {
                    val upgraded = PrivacyPolicy.isHttp(url) &&
                        PrivacyPolicy.isHttps(transformed)
                    val redirectBack = upgraded &&
                        url == lastUpgradeFromUrl &&
                        System.currentTimeMillis() - lastUpgradeAtMs < 15_000
                    if (!redirectBack) {
                        if (upgraded) {
                            lastUpgradeFromUrl = url
                            lastUpgradeAtMs = System.currentTimeMillis()
                        }
                        applySitePrivacy(view, transformed)
                        view.loadUrl(
                            transformed,
                            PrivacyPolicy.gpcHeaders(
                                transformed, privacyMode,
                                strictWhitelistProvider(),
                            ),
                        )
                        return true
                    }
                }
            }
            return when (scheme) {
                "http", "https", "about", "data", "blob" -> false
                "file", "content", "javascript" -> true
                else -> {
                    emit(DriverEvent.ExternalLink(url))
                    true
                }
            }
        }

        override fun onSafeBrowsingHit(
            view: WebView,
            request: WebResourceRequest,
            threatType: Int,
            callback: SafeBrowsingResponse,
        ) {
            val ask = onSafeBrowsingAsk
            if (ask == null) {
                runCatching { callback.backToSafety(false) }
                return
            }
            ask(
                SafeBrowsingAsk(
                    url = request.url.toString(),
                    threatType = threatType,
                    backToSafety = {
                        runCatching { callback.backToSafety(false) }
                    },
                    proceed = {
                        runCatching { callback.proceed(false) }
                    },
                ),
            )
        }
    }
    wv.webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            runCatching {
                onConsoleMessage?.invoke(
                    consoleMessage.messageLevel()?.name ?: "LOG",
                    consoleMessage.message() ?: "",
                    consoleMessage.sourceId() ?: "",
                    consoleMessage.lineNumber(),
                )
            }
            return true
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            emit(DriverEvent.Progress(newProgress))
        }

        override fun onReceivedTitle(view: WebView, title: String) {
            emit(DriverEvent.TitleChanged(title))
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap) {
            val iconHost = AddressInput.hostOf(view.url ?: currentPageUrl)
            if (HostFamily.bare(iconHost) != HostFamily.bare(currentPageHost)) {
                return
            }
            favicon = icon
            faviconHost = iconHost
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            val sourceHost = AddressInput.hostOf(view.url ?: "")
            val alwaysAllowed = PopupAllowlist.matches(
                sourceHost, popupAllowlistProvider(),
            )
            val blockedBySettings =
                blockPopups && !isUserGesture && !alwaysAllowed
            val verdict = tabUnderHandler?.let { handler ->
                runCatching {
                    handler(
                        TabUnderAttempt(
                            kind = TabUnderActionKind.POPUP,
                            sourceHost = sourceHost,
                            hasGesture = isUserGesture,
                            isMainFrame = true,
                            origin = tabUnderOrigin(isUserGesture),
                            gestureAtMs = tabUnderGestureAtMs(),
                            popupAlwaysAllowed = alwaysAllowed,
                            popupBlockedBySettings = blockedBySettings,
                        ),
                    )
                }.getOrNull()
            }
            if (verdict?.decision == TabUnderDecision.BLOCK) {
                if (verdict.reason == "popup-blocked-no-gesture") {
                    emit(DriverEvent.PopupBlocked(""))
                    return false
                }
                return capturePopupUrl(resultMsg, blankValue = "") { url ->
                    emit(DriverEvent.PopupTabUnderBlocked(url))
                }
            }
            if (verdict == null && blockedBySettings) {
                emit(DriverEvent.PopupBlocked(""))
                return false
            }
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val popupView = onCreatePopupTab?.invoke(isUserGesture, agentTouchActive)
            if (popupView != null) {
                transport.webView = popupView
                resultMsg.sendToTarget()
                return true
            }
            return capturePopupUrl(resultMsg, blankValue = "about:blank") { url ->
                emit(DriverEvent.Popup(url, isUserGesture, agentTouchActive))
            }
        }

        private fun capturePopupUrl(
            resultMsg: Message,
            blankValue: String,
            report: (String) -> Unit,
        ): Boolean {
            val transport = resultMsg.obj as? WebView.WebViewTransport
                ?: return false
            val popup = WebView(webViewCreationContext())
            popup.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            popup.settings.javaScriptEnabled = true
            SafeBrowsingSupport.enable(popup)
            var reported = false
            fun reportOnce(url: String) {
                if (reported) return
                reported = true
                report(url)
                runCatching { popup.stopLoading(); popup.destroy() }
            }
            popup.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    reportOnce(request.url.toString())
                    return true
                }

                override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                    if (url.isNotBlank() && url != "about:blank") reportOnce(url)
                }
            }
            popup.postDelayed({ reportOnce(blankValue) }, 1500)
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            emit(DriverEvent.CloseWindow)
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val ask = onPermissionAsk
            if (ask == null) {
                request.deny()
                return
            }
            ask(
                PermissionAsk(
                    origin = request.origin?.toString() ?: "",
                    resources = request.resources.toList(),
                    grant = { granted -> runCatching { request.grant(granted.toTypedArray()) } },
                    deny = { runCatching { request.deny() } },
                ),
            )
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String,
            callback: GeolocationPermissions.Callback,
        ) {
            val ask = onGeolocationAsk
            if (ask == null) {
                callback.invoke(origin, false, false)
                return
            }
            ask(GeolocationAsk(origin) { allow -> callback.invoke(origin, allow, false) })
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            val ask = onFileChooserAsk ?: return false
            ask(
                FileChooserAsk(
                    acceptTypes = fileChooserParams.acceptTypes.toList(),
                    allowMultiple = fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE,
                    result = { uris -> runCatching { filePathCallback.onReceiveValue(uris) } },
                ),
            )
            return true
        }

        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
            val ask = onJsDialogAsk ?: return false
            ask(JsDialogAsk("alert", message, null, { result.confirm() }, { result.cancel() }, AddressInput.hostOf(url)))
            return true
        }

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
            val ask = onJsDialogAsk ?: return false
            ask(JsDialogAsk("confirm", message, null, { result.confirm() }, { result.cancel() }, AddressInput.hostOf(url)))
            return true
        }

        override fun onJsPrompt(
            view: WebView,
            url: String,
            message: String,
            defaultValue: String?,
            result: JsPromptResult,
        ): Boolean {
            val ask = onJsDialogAsk ?: return false
            ask(
                JsDialogAsk(
                    "prompt", message, defaultValue,
                    { value -> result.confirm(value ?: "") },
                    { result.cancel() },
                    AddressInput.hostOf(url),
                ),
            )
            return true
        }

        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
            val ask = onJsDialogAsk ?: return false
            ask(JsDialogAsk("beforeunload", message, null, { result.confirm() }, { result.cancel() }, AddressInput.hostOf(url)))
            return true
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            emit(DriverEvent.Fullscreen(view) { runCatching { callback.onCustomViewHidden() } })
        }

        override fun onHideCustomView() {
            emit(DriverEvent.ExitFullscreen)
        }
    }
    webView = wv
    return wv
}

internal fun WebViewDriver.plainLoadError(code: Int): String = when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> "The site could not be found. Check the address or your connection."
    WebViewClient.ERROR_CONNECT -> "Could not connect to the site. Check your connection and try again."
    WebViewClient.ERROR_TIMEOUT -> "The site took too long to answer. Try again."
    WebViewClient.ERROR_IO -> "The connection was interrupted while loading. Try again."
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "A secure connection to the site could not be made."
    else -> "Could not load the page. Check your connection and try again."
}

internal fun WebViewDriver.showErrorPage(view: WebView, failedUrl: String, message: String) {
    if (failedUrl.isBlank() || failedUrl.startsWith("tov-error:")) return
    lastFailedUrl = failedUrl
    runCatching {
        view.loadDataWithBaseURL(
            failedUrl, ErrorPage.html(message, failedUrl),
            "text/html", "utf-8", failedUrl,
        )
    }
}
