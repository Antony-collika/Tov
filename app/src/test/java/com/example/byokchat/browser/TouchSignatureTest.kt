package com.example.byokchat.browser

import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Touch Playground signature: unlock rule, caps, planning, scroll direction. */
class TouchSignatureTest {

    private fun sample(
        gesture: TouchGesture,
        at: Long = 0,
        duration: Long = 90,
        deviationX: Double = 30.0,
        deviationY: Double = -30.0,
        interval: Long = 180,
    ): TouchSample {
        val path = (0..8).map { i ->
            val f = i / 8.0
            TouchPathPoint(
                t = f,
                x = 500.0,
                y = 800.0 - 500.0 * f,
                x2 = if (gesture == TouchGesture.PINCH) 650.0 else null,
                y2 = if (gesture == TouchGesture.PINCH) 800.0 - 500.0 * f else null,
            )
        }
        return TouchSample(
            gesture = gesture,
            recordedAtMs = at,
            durationMs = duration,
            pressure = 1.0,
            contactPx = 6.0,
            deviationX = deviationX,
            deviationY = deviationY,
            intervalMs = interval,
            path = path,
        )
    }

    private fun learnedProfile(vararg gestures: TouchGesture): TouchProfile {
        var profile = TouchProfile(createdAtMs = 1_000)
        gestures.forEach { g ->
            repeat(TouchSignature.REQUIRED_SAMPLES) { i ->
                profile = TouchSignature.addSample(profile, sample(g, at = i.toLong()))
            }
        }
        return profile
    }

    private fun args(json: String): JsonObject =
        Json.parseToJsonElement(json) as JsonObject

    @Test
    fun coreMustBeLearnedToUnlockNoDefault() {
        val empty = TouchProfile(createdAtMs = 1_000)
        assertFalse(empty.motionUnlocked)
        val (plan, error) = TouchSignature.plan(
            empty, args("""{"gesture":"tap","x":500,"y":500}"""), Random(1),
        )
        assertNull(plan)
        assertTrue(error!!.contains("locked"))
        assertTrue(error.contains("Touch Playground"))

        val partial = learnedProfile(TouchGesture.TAP, TouchGesture.SWIPE)
        assertFalse(partial.motionUnlocked)
        val full = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        assertTrue(full.motionUnlocked)
    }

    @Test
    fun unlearnedGestureRefusedWithCount() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        val (plan, error) = TouchSignature.plan(
            profile, args("""{"gesture":"pinch","x":500,"y":500,"scale":2}"""), Random(1),
        )
        assertNull(plan)
        assertTrue(error!!.contains("Pinch is not learned yet"))
        assertTrue(error.contains("0/10"))
    }

    @Test
    fun rawSamplesCappedAtFiftyPerTypeAndClearable() {
        var profile = TouchProfile(createdAtMs = 1_000)
        repeat(70) { i ->
            profile = TouchSignature.addSample(profile, sample(TouchGesture.TAP, at = i.toLong()))
        }
        assertEquals(50, profile.count(TouchGesture.TAP))
        assertEquals(20L, profile.samples.first().recordedAtMs)
        val cleared = TouchSignature.clear(profile)
        assertEquals(0, cleared.totalSamples)
        assertFalse(cleared.motionUnlocked)
    }

    @Test
    fun codecRoundTripKeepsProfile() {
        val profile = learnedProfile(TouchGesture.TAP).copy(hapticsEnabled = false)
        val decoded = TouchSignature.decode(TouchSignature.encode(profile))
        assertEquals(10, decoded.count(TouchGesture.TAP))
        assertFalse(decoded.hapticsEnabled)
        assertEquals(1_000L, decoded.createdAtMs)
        assertEquals(profile.samples.first().path.size, decoded.samples.first().path.size)
    }

    @Test
    fun tapDeviationClampedSmall() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        repeat(20) { seed ->
            val (plan, error) = TouchSignature.plan(
                profile, args("""{"gesture":"tap","x":500,"y":500}"""), Random(seed),
            )
            assertNull(error)
            assertNotNull(plan)
            val down = plan!!.frames.first { it.action == "down" }
            assertTrue(kotlin.math.abs(down.x - 500) <= TouchSignature.MAX_DEVIATION)
            assertTrue(kotlin.math.abs(down.y - 500) <= TouchSignature.MAX_DEVIATION)
            assertEquals(listOf("down", "up"), plan.frames.map { it.action })
        }
    }

    @Test
    fun doubleTapTwoSequencesWithLearnedGap() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
            TouchGesture.DOUBLE_TAP,
        )
        val (plan, error) = TouchSignature.plan(
            profile, args("""{"gesture":"double_tap","x":500,"y":400}"""), Random(3),
        )
        assertNull(error)
        assertEquals(listOf("down", "up", "down", "up"), plan!!.frames.map { it.action })
        val gap = plan.frames[2].atMs - plan.frames[1].atMs
        assertTrue(gap in 60..350)
    }

    @Test
    fun swipeAndDragTravelWithActions() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        val (swipe, e1) = TouchSignature.plan(
            profile,
            args("""{"gesture":"swipe","x1":500,"y1":800,"x2":500,"y2":300,"speed":"fast"}"""),
            Random(2),
        )
        assertNull(e1)
        assertEquals("down", swipe!!.frames.first().action)
        assertEquals("up", swipe.frames.last().action)
        assertTrue(swipe.frames.size > 4)

        val (drag, e2) = TouchSignature.plan(
            profile,
            args("""{"gesture":"drag","x1":200,"y1":500,"x2":700,"y2":500,"hold_before_ms":400}"""),
            Random(2),
        )
        assertNull(e2)
        assertTrue(drag!!.durationMs >= 400)
        assertEquals("up", drag.frames.last().action)
    }

    @Test
    fun scrollDirectionIsContentMovementAmountInScreens() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
            TouchGesture.SCROLL,
        )
        // Content down = finger swipes up (end y above start y).
        val (down, e1) = TouchSignature.plan(
            profile, args("""{"gesture":"scroll","direction":"down","amount":1}"""), Random(4),
        )
        assertNull(e1)
        val firstDown = down!!.frames.first { it.action == "down" }
        val firstUp = down.frames.first { it.action == "up" }
        assertTrue(firstUp.y < firstDown.y)

        // Reading further down a feed: content up, finger swipes down.
        val (up, e2) = TouchSignature.plan(
            profile, args("""{"gesture":"scroll","direction":"up","amount":2}"""), Random(4),
        )
        assertNull(e2)
        val downs = up!!.frames.filter { it.action == "down" }
        assertTrue(downs.size >= 2)
        val upFirst = up.frames.first { it.action == "up" }
        assertTrue(upFirst.y > downs.first().y)
    }

    @Test
    fun pinchTwoFingerSequence() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
            TouchGesture.PINCH,
        )
        val (plan, error) = TouchSignature.plan(
            profile, args("""{"gesture":"pinch","x":500,"y":500,"scale":2}"""), Random(5),
        )
        assertNull(error)
        val actions = plan!!.frames.map { it.action }
        assertEquals("down", actions.first())
        assertTrue(actions.contains("pointer_down"))
        assertTrue(actions.contains("pointer_up"))
        assertEquals("up", actions.last())
    }

    @Test
    fun parameterErrorsNameTheCause() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        fun errorOf(json: String): String =
            TouchSignature.plan(profile, args(json), Random(1)).second ?: ""

        assertTrue(errorOf("""{"x":1}""").contains("Missing parameter \"gesture\""))
        assertTrue(errorOf("""{"gesture":"rotate","x":1,"y":1}""").contains("Rotate comes later"))
        assertTrue(errorOf("""{"gesture":"tap","y":500}""").contains("Missing parameter \"x\""))
        assertTrue(errorOf("""{"gesture":"tap","x":1200,"y":500}""").contains("between 0 and 1000"))
        assertTrue(
            errorOf("""{"gesture":"tap","x":500,"y":500,"scale":2}""")
                .contains("does not belong"),
        )
        assertTrue(
            errorOf("""{"gesture":"swipe","x1":500,"y1":500,"x2":505,"y2":502}""")
                .contains("almost the same point"),
        )
    }

    @Test
    fun reminderOnlyWithoutSignatureAfterLongTime() {
        val fresh = TouchProfile(createdAtMs = 1_000)
        assertFalse(TouchSignature.needsReminder(fresh, 2_000))
        assertTrue(
            TouchSignature.needsReminder(
                fresh, 1_000 + TouchSignature.REMINDER_AFTER_MS,
            ),
        )
        val learned = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        assertFalse(
            TouchSignature.needsReminder(
                learned, 1_000 + TouchSignature.REMINDER_AFTER_MS * 4,
            ),
        )
    }

    @Test
    fun sameCallNeverIdentical() {
        val profile = learnedProfile(
            TouchGesture.TAP, TouchGesture.SWIPE, TouchGesture.DRAG,
        )
        val plans = (1..8).map { seed ->
            TouchSignature.plan(
                profile,
                args("""{"gesture":"swipe","x1":500,"y1":800,"x2":500,"y2":300}"""),
                Random(seed),
            ).first!!
        }
        val signatures = plans.map { plan ->
            plan.frames.joinToString("|") { "${it.atMs}:${it.x}:${it.y}" }
        }.toSet()
        assertTrue(signatures.size > 1)
    }
}
