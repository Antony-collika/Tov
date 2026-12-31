package com.example.byokchat.browser

import android.os.Looper
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

internal fun WebViewDriver.blockedCountOnPage(): Int = blockedOnPage.get()

internal fun WebViewDriver.applyAdBlock() {
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        applyAdBlock(wv)
    } else {
        wv.post { applyAdBlock(wv) }
    }
}

internal fun WebViewDriver.cosmeticScript(): String =
    CosmeticScript.script(adBlockAllowlistProvider())

internal fun WebViewDriver.applyAdBlock(wv: WebView) {
    if (adBlockEnabled || hideNotices) {
        AdBlockManager.init(context)
        AdBlockManager.ensureUpdating()
    }
    applyCosmeticBridge(wv)
    if (!documentStartSupported) return
    val key = "$adBlockEnabled|$hideNotices|$convenienceCosmeticScriptBridge|" +
        adBlockAllowlistProvider().sorted()
    if (convenienceCosmeticScriptBridge &&
        (adBlockEnabled || hideNotices) &&
        (cosmeticHandler == null || cosmeticKey != key)
    ) {
        runCatching { cosmeticHandler?.remove() }
        cosmeticHandler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(wv, cosmeticScript(), setOf("*"))
        }.getOrNull()
        cosmeticKey = key
    } else if ((!convenienceCosmeticScriptBridge ||
            (!adBlockEnabled && !hideNotices)) && cosmeticHandler != null
    ) {
        runCatching { cosmeticHandler?.remove() }
        cosmeticHandler = null
        cosmeticKey = null
    }
}

internal fun WebViewDriver.applyCosmeticBridge(wv: WebView) {
    if (!convenienceCosmeticScriptBridge ||
        (!adBlockEnabled && !hideNotices)
    ) {
        if (cosmeticBridgeInstalled) {
            removePageBridge(wv, "tovCosmetic")
            cosmeticBridgeInstalled = false
        }
        return
    }
    if (cosmeticBridgeInstalled || !webMessageListenerSupported) return
    cosmeticBridgeInstalled = runCatching {
        WebViewCompat.addWebMessageListener(
            wv, "tovCosmetic", setOf("*"),
        ) { _, message, sourceOrigin, _, replyProxy ->
            val data = message.data ?: return@addWebMessageListener
            if (data.length > 256 * 1024) return@addWebMessageListener
            val originHost = sourceOrigin.host?.lowercase() ?: ""
            cosmeticExecutor.execute {
                val reply = runCatching {
                    cosmeticReply(data, originHost)
                }.getOrNull()
                if (reply != null) {
                    runCatching { replyProxy.postMessage(reply) }
                }
            }
        }
        true
    }.getOrDefault(false)
}

internal fun WebViewDriver.cosmeticReply(data: String, originHost: String): String? {
    if (!convenienceCosmeticScriptBridge) return null
    if (!adBlockEnabled && !hideNotices) return null
    if (originHost.isBlank()) return null
    if (CloudflareChallenge.isChallengeHost(originHost)) return null
    if (AdBlock.isAllowlisted(originHost, adBlockAllowlistProvider())) return null
    val msg = runCatching { org.json.JSONObject(data) }.getOrNull() ?: return null
    val claimedUrl = msg.optString("u")
    val pageUrl = if (AddressInput.hostOf(claimedUrl) == originHost) {
        claimedUrl
    } else {
        "https://$originHost/"
    }
    if (CloudflareChallenge.isChallengeUrl(pageUrl)) return null
    return when (msg.optString("k")) {
        "page" -> {
            val page = AdBlockManager.cosmeticPage(
                pageUrl, adBlockEnabled, hideNotices,
            )
            org.json.JSONObject()
                .put("k", "page")
                .put("ready", page.ready)
                .put("css", page.css)
                .put("generichide", page.generichide)
                .put("procedural", org.json.JSONArray(page.procedural))
                .toString()
        }
        "generic" -> {
            fun tokens(name: String): List<String> {
                val array = msg.optJSONArray(name) ?: return emptyList()
                val raw = ArrayList<String>(array.length())
                for (i in 0 until array.length()) {
                    array.optString(i).takeIf { it.isNotEmpty() }?.let { raw += it }
                }
                return CosmeticBridge.validateTokens(raw)
            }
            val css = AdBlockManager.genericCss(
                pageUrl, adBlockEnabled, hideNotices,
                tokens("c"), tokens("i"),
            )
            org.json.JSONObject()
                .put("k", "generic")
                .put("css", css)
                .toString()
        }
        else -> null
    }
}

internal fun WebViewDriver.applyCosmeticFallback(view: WebView, url: String) {
    if (webMessageListenerSupported) return
    if (!convenienceCosmeticScriptBridge) return
    if (!adBlockEnabled && !hideNotices) return
    if (CloudflareChallenge.isChallengeUrl(url)) return
    val host = AddressInput.hostOf(url)
    if (host.isBlank()) return
    if (AdBlock.isAllowlisted(host, adBlockAllowlistProvider())) return
    cosmeticExecutor.execute {
        val page = AdBlockManager.cosmeticPage(url, adBlockEnabled, hideNotices)
        val script = CosmeticScript.fallbackScript(page.css)
        if (script.isNotEmpty()) {
            view.post { runCatching { view.evaluateJavascript(script, null) } }
        }
    }
}

internal fun WebViewDriver.applyMediaSignal(wv: WebView) {
    if (!convenienceMediaPlaybackTracking) {
        if (mediaBridgeInstalled) {
            removePageBridge(wv, "tovMedia")
            mediaBridgeInstalled = false
        }
        runCatching { mediaSignalHandler?.remove() }
        mediaSignalHandler = null
        return
    }
    if (!mediaBridgeInstalled && runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }.getOrDefault(false)
    ) {
        mediaBridgeInstalled = runCatching {
            WebViewCompat.addWebMessageListener(wv, "tovMedia", setOf("*")) { _, message, _, _, _ ->
                when (message.data) {
                    "playing" -> onMediaPlaybackSignal?.invoke(true)
                    "stopped", "metadata" -> onMediaPlaybackSignal?.invoke(false)
                }
            }
            true
        }.getOrDefault(false)
    }
    if (documentStartSupported && mediaSignalHandler == null) {
        mediaSignalHandler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(wv, MEDIA_SIGNAL_JS, setOf("*"))
        }.getOrNull()
    }
}

internal fun WebViewDriver.blockedResponse(requestType: String): WebResourceResponse {
    if (requestType == "image") {
        return WebResourceResponse(
            "image/gif", null, 200, "OK",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(TRANSPARENT_GIF),
        )
    }
    val mime = when (requestType) {
        "script" -> "application/javascript"
        "stylesheet" -> "text/css"
        "subdocument" -> "text/html"
        else -> "text/plain"
    }
    return WebResourceResponse(
        mime, "utf-8", 403, "Blocked",
        mapOf("Cache-Control" to "no-store"),
        null,
    )
}

internal fun WebViewDriver.applyYouTubeAdBlock() {
    val wv = webView ?: return
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        applyYouTubeAdBlock(wv)
    } else {
        wv.post { applyYouTubeAdBlock(wv) }
    }
}

internal fun WebViewDriver.applyYouTubeAdBlock(wv: WebView) {
    if (!documentStartSupported) return
    val rules = if (youtubeAdBlock) {
        YoutubeAdBlock.YOUTUBE_HOSTS
            .filterNot { AdBlock.isAllowlisted(it, adBlockAllowlistProvider()) }
            .map { "https://$it" }.toSet()
    } else {
        emptySet()
    }
    if (rules == adBlockOriginRules && (rules.isEmpty() || adBlockHandler != null)) {
        return
    }
    runCatching { adBlockHandler?.remove() }
    adBlockHandler = null
    adBlockOriginRules = rules
    if (rules.isNotEmpty()) {
        adBlockHandler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                wv, YoutubeAdBlock.SCRIPT, rules,
            )
        }.getOrNull()
        if (adBlockHandler == null) adBlockOriginRules = emptySet()
    }
}
