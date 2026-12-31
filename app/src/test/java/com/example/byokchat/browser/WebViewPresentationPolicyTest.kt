package com.example.byokchat.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewPresentationPolicyTest {

    @Test
    fun presentsOnlyViewedWebViewInItsHost() {
        assertTrue(present())
        assertFalse(present(browserResumed = false))
        assertFalse(present(isViewedWebView = false))
        assertFalse(present(isLiveWebView = false))
        assertFalse(present(releasing = true))
        assertFalse(present(virtualHosted = true))
        assertFalse(present(parkedForPlayback = true))
        assertFalse(present(parentIsHost = false))
    }

    @Test
    fun attachesOnlyViewedWebViewOutsideVirtualAndParkedHosts() {
        assertTrue(attach())
        assertFalse(attach(browserResumed = false))
        assertFalse(attach(isViewedWebView = false))
        assertFalse(attach(isLiveWebView = false))
        assertFalse(attach(virtualHosted = true))
        assertFalse(attach(parkedForPlayback = true))
        assertFalse(attach(parentIsHost = true))
    }

    @Test
    fun recoversOnlyTrueHostLossForViewedWebView() {
        assertTrue(recover())
        assertFalse(recover(browserResumed = false))
        assertFalse(recover(isViewedWebView = false))
        assertFalse(recover(isLiveWebView = false))
        assertFalse(recover(releasing = true))
        assertFalse(recover(virtualHosted = true))
        assertFalse(recover(parkedForPlayback = true))
        assertFalse(recover(hostAttached = false))
        assertFalse(recover(parentMissing = false))
        assertFalse(recover(alreadyRecovered = true))
    }

    private fun present(
        browserResumed: Boolean = true,
        isViewedWebView: Boolean = true,
        isLiveWebView: Boolean = true,
        releasing: Boolean = false,
        virtualHosted: Boolean = false,
        parkedForPlayback: Boolean = false,
        parentIsHost: Boolean = true,
    ): Boolean = WebViewPresentationPolicy.shouldPresent(
        browserResumed = browserResumed,
        isViewedWebView = isViewedWebView,
        isLiveWebView = isLiveWebView,
        releasing = releasing,
        virtualHosted = virtualHosted,
        parkedForPlayback = parkedForPlayback,
        parentIsHost = parentIsHost,
    )

    private fun attach(
        browserResumed: Boolean = true,
        isViewedWebView: Boolean = true,
        isLiveWebView: Boolean = true,
        virtualHosted: Boolean = false,
        parkedForPlayback: Boolean = false,
        parentIsHost: Boolean = false,
    ): Boolean = WebViewPresentationPolicy.shouldAttachToHost(
        browserResumed = browserResumed,
        isViewedWebView = isViewedWebView,
        isLiveWebView = isLiveWebView,
        virtualHosted = virtualHosted,
        parkedForPlayback = parkedForPlayback,
        parentIsHost = parentIsHost,
    )

    private fun recover(
        browserResumed: Boolean = true,
        isViewedWebView: Boolean = true,
        isLiveWebView: Boolean = true,
        releasing: Boolean = false,
        virtualHosted: Boolean = false,
        parkedForPlayback: Boolean = false,
        hostAttached: Boolean = true,
        parentMissing: Boolean = true,
        alreadyRecovered: Boolean = false,
    ): Boolean = WebViewPresentationPolicy.shouldRecoverHost(
        browserResumed = browserResumed,
        isViewedWebView = isViewedWebView,
        isLiveWebView = isLiveWebView,
        releasing = releasing,
        virtualHosted = virtualHosted,
        parkedForPlayback = parkedForPlayback,
        hostAttached = hostAttached,
        parentMissing = parentMissing,
        alreadyRecovered = alreadyRecovered,
    )
}
