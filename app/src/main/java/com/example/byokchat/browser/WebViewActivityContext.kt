package com.example.byokchat.browser

import android.content.Context
import java.lang.ref.WeakReference

/**
 * Registry for the currently displayed MainActivity context
 * (B31 trial, 13/12/2026).
 *
 * The browser session lives at app level and the agent can create a
 * tab while the user is in chat, so WebViews used to be created with
 * the application context. In that setup a page's `height: 100dvh`
 * computes to 0 in Tov while other WebView browsers (which create
 * their WebView with the visible activity context) render it fine.
 * This registry lets the driver create each WebView with the visible
 * MainActivity context instead, changing only that one variable.
 *
 * The reference is weak: a destroyed activity is never kept alive by
 * the registry, and a recreated activity (rotation etc.) registers
 * itself over the old entry. Unregistering only clears the entry if
 * it still points at that same activity, so an old activity being
 * destroyed after its replacement registered cannot clear the new
 * one. WebViews created earlier keep the context they were born
 * with; only newly created WebViews pick up the current entry.
 */
object WebViewActivityContext {

    private var ref: WeakReference<Context>? = null

    @Synchronized
    fun register(context: Context) {
        ref = WeakReference(context)
    }

    @Synchronized
    fun unregister(context: Context) {
        if (ref?.get() === context) ref = null
    }

    /** The registered activity context, or null if none is alive. */
    @Synchronized
    fun current(): Context? = ref?.get()
}
