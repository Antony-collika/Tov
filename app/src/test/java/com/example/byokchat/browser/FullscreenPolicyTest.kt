package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenPolicyTest {
    @Test
    fun landscapeVideoRequestsLandscape() {
        val probe = FullscreenProbe(kind = "video", videoWidth = 1920, videoHeight = 1080)
        assertEquals(
            FullscreenOrientation.LANDSCAPE,
            FullscreenPolicy.orientationForProbe(probe, false, false),
        )
    }

    @Test
    fun portraitVideoRequestsPortraitNotLandscape() {
        val probe = FullscreenProbe(kind = "video", videoWidth = 1080, videoHeight = 1920)
        assertEquals(
            FullscreenOrientation.PORTRAIT,
            FullscreenPolicy.orientationForProbe(probe, false, false),
        )
    }

    @Test
    fun squareAndNonVideoDoNotForceOrientation() {
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            FullscreenPolicy.orientationForProbe(
                FullscreenProbe(kind = "video", videoWidth = 1000, videoHeight = 1000),
                false,
                false,
            ),
        )
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            FullscreenPolicy.orientationForProbe(
                FullscreenProbe(kind = "other"),
                false,
                false,
            ),
        )
    }

    @Test
    fun unknownVideoSizeFollowsLandscapeConvention() {
        assertEquals(
            FullscreenOrientation.LANDSCAPE,
            FullscreenPolicy.orientationForProbe(
                FullscreenProbe(kind = "video"),
                false,
                false,
            ),
        )
    }

    @Test
    fun rotationAndAgentDrivingDoNotLockOrientation() {
        val probe = FullscreenProbe(kind = "video", videoWidth = 1920, videoHeight = 1080)
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            FullscreenPolicy.orientationForProbe(probe, true, false),
        )
        assertEquals(
            FullscreenOrientation.UNSPECIFIED,
            FullscreenPolicy.orientationForProbe(probe, false, true),
        )
    }

    @Test
    fun rotateToLandscapeEntersOnlyFromPortrait() {
        assertEquals(
            FullscreenPolicy.RotationAction.ENTER,
            FullscreenPolicy.rotationAction(
                DeviceOrientation.PORTRAIT,
                DeviceOrientation.LANDSCAPE,
                fullscreenActive = false,
                immersiveActive = false,
                autoByRotation = false,
                agentDrivingViewedTab = false,
            ),
        )
        assertEquals(
            FullscreenPolicy.RotationAction.NONE,
            FullscreenPolicy.rotationAction(
                null,
                DeviceOrientation.LANDSCAPE,
                fullscreenActive = false,
                immersiveActive = false,
                autoByRotation = false,
                agentDrivingViewedTab = false,
            ),
        )
        assertEquals(
            FullscreenPolicy.RotationAction.NONE,
            FullscreenPolicy.rotationAction(
                DeviceOrientation.LANDSCAPE,
                DeviceOrientation.LANDSCAPE,
                fullscreenActive = false,
                immersiveActive = false,
                autoByRotation = false,
                agentDrivingViewedTab = false,
            ),
        )
    }

    @Test
    fun rotateToLandscapeDoesNotEnterWhileAgentDrivesViewedTab() {
        assertEquals(
            FullscreenPolicy.RotationAction.NONE,
            FullscreenPolicy.rotationAction(
                DeviceOrientation.PORTRAIT,
                DeviceOrientation.LANDSCAPE,
                fullscreenActive = false,
                immersiveActive = false,
                autoByRotation = false,
                agentDrivingViewedTab = true,
            ),
        )
    }

    @Test
    fun rotateBackToPortraitExitsAutoFullscreenOnly() {
        assertEquals(
            FullscreenPolicy.RotationAction.EXIT,
            FullscreenPolicy.rotationAction(
                DeviceOrientation.LANDSCAPE,
                DeviceOrientation.PORTRAIT,
                fullscreenActive = true,
                immersiveActive = true,
                autoByRotation = true,
                agentDrivingViewedTab = false,
            ),
        )
        assertEquals(
            FullscreenPolicy.RotationAction.EXIT,
            FullscreenPolicy.rotationAction(
                DeviceOrientation.LANDSCAPE,
                DeviceOrientation.PORTRAIT,
                fullscreenActive = false,
                immersiveActive = true,
                autoByRotation = false,
                agentDrivingViewedTab = false,
            ),
        )
        assertEquals(
            FullscreenPolicy.RotationAction.NONE,
            FullscreenPolicy.rotationAction(
                DeviceOrientation.LANDSCAPE,
                DeviceOrientation.PORTRAIT,
                fullscreenActive = true,
                immersiveActive = false,
                autoByRotation = false,
                agentDrivingViewedTab = false,
            ),
        )
    }

    @Test
    fun endedOrMissingVideoExitsAutoFullscreenPausedStays() {
        assertTrue(
            FullscreenPolicy.shouldExitAutoFullscreen(
                FullscreenProbe(kind = "video", ended = true),
            ),
        )
        assertTrue(
            FullscreenPolicy.shouldExitAutoFullscreen(FullscreenProbe()),
        )
        assertFalse(
            FullscreenPolicy.shouldExitAutoFullscreen(
                FullscreenProbe(kind = "video", playing = false, ended = false),
            ),
        )
    }

    @Test
    fun parsesProbeJson() {
        val probe = FullscreenPolicy.parseProbe(
            """{"kind":"video","w":1280,"h":720,"playing":true,"ended":false,"requested":true}""",
        )
        assertEquals("video", probe.kind)
        assertEquals(1280, probe.videoWidth)
        assertEquals(720, probe.videoHeight)
        assertTrue(probe.isPlayingVideo)
        assertTrue(probe.requested)
    }
}
