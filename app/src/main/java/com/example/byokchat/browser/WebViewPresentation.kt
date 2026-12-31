package com.example.byokchat.browser

object WebViewPresentationPolicy {
    fun shouldPresent(
        browserResumed: Boolean,
        isViewedWebView: Boolean,
        isLiveWebView: Boolean,
        releasing: Boolean,
        virtualHosted: Boolean,
        parkedForPlayback: Boolean,
        parentIsHost: Boolean,
    ): Boolean = browserResumed && isViewedWebView && isLiveWebView &&
        !releasing && !virtualHosted && !parkedForPlayback && parentIsHost

    fun shouldAttachToHost(
        browserResumed: Boolean,
        isViewedWebView: Boolean,
        isLiveWebView: Boolean,
        virtualHosted: Boolean,
        parkedForPlayback: Boolean,
        parentIsHost: Boolean,
    ): Boolean = browserResumed && isViewedWebView && isLiveWebView &&
        !virtualHosted && !parkedForPlayback && !parentIsHost

    fun shouldRecoverHost(
        browserResumed: Boolean,
        isViewedWebView: Boolean,
        isLiveWebView: Boolean,
        releasing: Boolean,
        virtualHosted: Boolean,
        parkedForPlayback: Boolean,
        hostAttached: Boolean,
        parentMissing: Boolean,
        alreadyRecovered: Boolean,
    ): Boolean = browserResumed && isViewedWebView && isLiveWebView &&
        !releasing && !virtualHosted && !parkedForPlayback && hostAttached &&
        parentMissing && !alreadyRecovered
}
