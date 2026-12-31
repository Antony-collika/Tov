package com.example.byokchat.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import java.lang.ref.WeakReference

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

    @Synchronized
    fun current(): Context? = ref?.get()
}

internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper && current !is Activity) {
        current = current.baseContext
    }
    return current as? Activity
}
