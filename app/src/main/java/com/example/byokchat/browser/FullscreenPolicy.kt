package com.example.byokchat.browser

enum class FullscreenOrientation { UNSPECIFIED, LANDSCAPE, PORTRAIT }

enum class DeviceOrientation { PORTRAIT, LANDSCAPE, UNKNOWN }

data class FullscreenProbe(
    val kind: String = "none",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val requested: Boolean = false,
) {
    val isVideo: Boolean get() = kind == "video"
    val isPlayingVideo: Boolean get() = isVideo && playing && !ended
}

object FullscreenPolicy {
    enum class RotationAction { NONE, ENTER, EXIT }

    fun orientationForProbe(
        probe: FullscreenProbe,
        autoByRotation: Boolean,
        agentDrivingTab: Boolean,
    ): FullscreenOrientation {
        if (autoByRotation || agentDrivingTab) {
            return FullscreenOrientation.UNSPECIFIED
        }
        if (!probe.isVideo) return FullscreenOrientation.UNSPECIFIED
        if (probe.videoWidth <= 0 || probe.videoHeight <= 0) {
            return FullscreenOrientation.LANDSCAPE
        }
        val ratio = probe.videoWidth.toDouble() / probe.videoHeight.toDouble()
        return when {
            ratio > 1.05 -> FullscreenOrientation.LANDSCAPE
            ratio < 0.95 -> FullscreenOrientation.PORTRAIT
            else -> FullscreenOrientation.UNSPECIFIED
        }
    }

    fun rotationAction(
        previous: DeviceOrientation?,
        current: DeviceOrientation,
        fullscreenActive: Boolean,
        immersiveActive: Boolean,
        autoByRotation: Boolean,
        agentDrivingViewedTab: Boolean,
    ): RotationAction = when {
        previous == DeviceOrientation.PORTRAIT &&
            current == DeviceOrientation.LANDSCAPE &&
            !fullscreenActive && !immersiveActive &&
            !agentDrivingViewedTab -> RotationAction.ENTER
        previous == DeviceOrientation.LANDSCAPE &&
            current == DeviceOrientation.PORTRAIT &&
            (immersiveActive || (fullscreenActive && autoByRotation)) ->
            RotationAction.EXIT
        else -> RotationAction.NONE
    }

    fun shouldExitAutoFullscreen(probe: FullscreenProbe): Boolean =
        !probe.isVideo || probe.ended

    fun parseProbe(raw: String): FullscreenProbe {
        fun stringField(name: String): String =
            Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(raw)
                ?.groupValues?.getOrNull(1) ?: ""
        fun intField(name: String): Int =
            Regex("\"$name\"\\s*:\\s*(-?\\d+)").find(raw)
                ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        fun boolField(name: String): Boolean =
            Regex("\"$name\"\\s*:\\s*(true|false)").find(raw)
                ?.groupValues?.getOrNull(1) == "true"
        return FullscreenProbe(
            kind = stringField("kind").ifBlank { "none" },
            videoWidth = intField("w"),
            videoHeight = intField("h"),
            playing = boolField("playing"),
            ended = boolField("ended"),
            requested = boolField("requested"),
        )
    }

        val PROBE_JS: String by lazy {
        JsAssets.load("js/fullscreen-probe.js")
    }

        val REQUEST_ROTATION_FULLSCREEN_JS: String by lazy {
        JsAssets.load("js/fullscreen-request-rotation.js")
    }
}
