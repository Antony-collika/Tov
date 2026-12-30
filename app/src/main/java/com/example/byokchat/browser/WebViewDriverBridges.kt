package com.example.byokchat.browser

import android.os.Looper
import android.webkit.WebView
import androidx.webkit.WebViewCompat

internal fun WebViewDriver.setPageDownloadHandlerImpl(
    handler: ((data: String, reply: (String) -> Unit) -> Unit)?,
) {
    pageDownloadHandler = handler
}

internal fun WebViewDriver.applyPageDownloadBridge(wv: WebView) {
    if (pageDownloadBridgeInstalled || !webMessageListenerSupported) return
    pageDownloadBridgeInstalled = runCatching {
        WebViewCompat.addWebMessageListener(
            wv, "tovDownload", setOf("*"),
        ) { _, message, _, isMainFrame, replyProxy ->
            if (!isMainFrame) return@addWebMessageListener
            val data = message.data ?: return@addWebMessageListener
            if (data.length > 400 * 1024) return@addWebMessageListener
            pageDownloadHandler?.invoke(data) { reply ->
                runCatching { replyProxy.postMessage(reply) }
            }
        }
        true
    }.getOrDefault(false)
}

internal fun WebViewDriver.applyPasswordCapture() {
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        applyPasswordCapture(wv)
    } else {
        wv.post { applyPasswordCapture(wv) }
    }
}

internal fun WebViewDriver.applyPasswordCapture(wv: WebView) {
    applyPasswordBridge(wv)
    if (!documentStartSupported) return
    val key = if (passwordCaptureEnabled) {
        passwordOfferEnabled.toString()
    } else {
        null
    }
    if (key != null && passwordCaptureKey != key) {
        runCatching { passwordCaptureHandler?.remove() }
        passwordCaptureHandler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                CloudflareChallenge.guarded(
                    PasswordCaptureScript.script(
                        passwordToken, passwordOfferEnabled,
                    ),
                ),
                setOf("*"),
            )
        }.getOrNull()
        passwordCaptureKey = if (passwordCaptureHandler != null) {
            key
        } else {
            null
        }
    } else if (key == null && passwordCaptureHandler != null) {
        runCatching { passwordCaptureHandler?.remove() }
        passwordCaptureHandler = null
        passwordCaptureKey = null
    }
}

internal fun WebViewDriver.applyPasswordBridge(wv: WebView) {
    if (!passwordCaptureEnabled) return
    if (passwordBridgeInstalled || !webMessageListenerSupported) return
    passwordBridgeInstalled = runCatching {
        WebViewCompat.addWebMessageListener(
            wv, "tovPasswords", setOf("*"),
        ) { _, message, sourceOrigin, isMainFrame, _ ->
            if (!isMainFrame || !passwordCaptureEnabled) {
                return@addWebMessageListener
            }
            val data = message.data ?: return@addWebMessageListener
            if (data.length > 64 * 1024) return@addWebMessageListener
            runCatching {
                onPasswordMessage?.invoke(
                    data,
                    passwordToken,
                    sourceOrigin.scheme.orEmpty(),
                    sourceOrigin.host.orEmpty(),
                    sourceOrigin.port,
                )
            }
        }
        true
    }.getOrDefault(false)
}

internal fun WebViewDriver.applyAutoRunScripts() {
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        applyAutoRunScripts(wv)
    } else {
        wv.post { applyAutoRunScripts(wv) }
    }
}

internal fun WebViewDriver.applyAutoRunScripts(wv: WebView) {
    applyAutoRunBridge(wv)
    if (!documentStartSupported) return
    val desired = runCatching { autoRunProvider() }
        .getOrDefault(emptyList())
        .associateBy { it.key }
    val stale = autoRunHandlers.keys.filter { it !in desired }
    stale.forEach { key ->
        runCatching { autoRunHandlers.remove(key)?.remove() }
    }
    for ((key, registration) in desired) {
        if (key in autoRunHandlers) continue
        val handler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                wv, CloudflareChallenge.guarded(registration.js),
                registration.originRules,
            )
        }.getOrNull()
        if (handler != null) autoRunHandlers[key] = handler
    }
}

internal fun WebViewDriver.applyAutoRunBridge(wv: WebView) {
    if (autoRunBridgeInstalled || !webMessageListenerSupported) return
    autoRunBridgeInstalled = runCatching {
        WebViewCompat.addWebMessageListener(
            wv, "tovAutoRun", setOf("*"),
        ) { _, message, sourceOrigin, _, _ ->
            val data = message.data ?: return@addWebMessageListener
            if (data.length > 4096) return@addWebMessageListener
            val originHost = sourceOrigin.host?.lowercase() ?: ""
            runCatching { onAutoRunReport?.invoke(data, originHost) }
        }
        true
    }.getOrDefault(false)
}
