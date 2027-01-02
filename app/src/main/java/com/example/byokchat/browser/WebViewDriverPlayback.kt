package com.example.byokchat.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView

internal fun WebViewDriver.setBackgroundPlaybackKeepVisibleImpl(keep: Boolean) {
    backgroundKeepVisible = keep
    val wv = webView as? TovWebView ?: return
    val apply = {
        wv.keepWindowVisible = keep
        if (keep) {
            if (wv.parent == null) parkForPlayback(wv)
        } else if (parkedForPlayback && !virtualHostedNow) {
            unparkForPlayback()
        }
    }
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
        apply()
    } else {
        wv.post { apply() }
    }
}

internal fun WebViewDriver.activityDecorView(wv: WebView): ViewGroup? {
    var ctx: Context? = wv.context
    while (ctx is ContextWrapper && ctx !is Activity) ctx = ctx.baseContext
    val contextActivity = ctx as? Activity
    val activity = contextActivity
        ?.takeUnless { it.isFinishing || it.isDestroyed }
        ?: (WebViewActivityContext.current() as? Activity)
        ?: return null
    if (activity.isFinishing || activity.isDestroyed) return null
    return activity.window?.decorView as? ViewGroup
}

internal fun WebViewDriver.parkForPlayback(view: WebView, fromRelease: Boolean = false): Boolean {
    if (view !== webView) return false
    if (!shouldParkForPlayback(backgroundKeepVisible, virtualHostedNow, previewHosted)) {
        return false
    }
    val decor = activityDecorView(view) ?: return false
    val parent = view.parent as? ViewGroup
    if (!fromRelease && parent != null && parent !== decor &&
        parent.isAttachedToWindow
    ) {
        return false
    }
    if (parkedForPlayback && view.parent === decor && decor.indexOfChild(view) == 0) {
        return true
    }
    val parkWidth = view.width
    val parkHeight = view.height
    val parkLocation = IntArray(2)
    runCatching { view.getLocationInWindow(parkLocation) }
    (view.parent as? ViewGroup)?.removeView(view)
    view.layoutParams = if (parkWidth > 0 && parkHeight > 0) {
        android.widget.FrameLayout.LayoutParams(parkWidth, parkHeight).apply {
            leftMargin = parkLocation[0]
            topMargin = parkLocation[1]
        }
    } else {
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }
    view.alpha = 0f
    view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    parkedForPlayback = true
    applyKeyboardFocusability(view)
    decor.addView(view, 0)
    return true
}

internal fun WebViewDriver.prepareReclaimFromPark() {
    if (!parkedForPlayback) return
    parkedForPlayback = false
    webView?.let { wv ->
        wv.alpha = 1f
        applyKeyboardFocusability(wv)
        wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }
}

internal fun WebViewDriver.unparkForPlayback() {
    val wv = webView ?: run { parkedForPlayback = false; return }
    if (!parkedForPlayback) return
    parkedForPlayback = false
    (wv.parent as? ViewGroup)?.removeView(wv)
    wv.alpha = 1f
    restoreWebViewFullFrame(wv)
    applyKeyboardFocusability(wv)
    wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
}
