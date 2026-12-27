package com.example.byokchat.browser

object MutedAutoplay {

        val INSTALL_JS: String by lazy {
        JsAssets.load("js/muted-autoplay-install.js")
    }

        val DISABLE_JS: String by lazy {
        JsAssets.load("js/muted-autoplay-disable.js")
    }

        val GESTURE_JS: String by lazy {
        JsAssets.load("js/muted-autoplay-gesture.js")
    }

    fun scriptFor(policy: MediaAutoplayPolicy): String = when (policy) {
        MediaAutoplayPolicy.MUTED_ONLY -> INSTALL_JS
        MediaAutoplayPolicy.SOUND_ALLOWED -> DISABLE_JS
    }
}
