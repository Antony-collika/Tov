package com.example.byokchat.browser

import android.content.Context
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
