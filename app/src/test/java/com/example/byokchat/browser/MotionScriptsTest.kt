package com.example.byokchat.browser

import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionScriptsTest {

    private fun swipeSamples(durationMs: Long = 280): List<RawTouchSample> =
        (0..10).map { i ->
            val f = i / 10.0
            RawTouchSample(
                timeMs = (f * durationMs).toLong(),
                pointers = listOf(0.5 + 0.02 * kotlin.math.sin(f * 3) to 0.8 - 0.5 * f),
                pressure = 1.0,
                contactPx = 6.0,
            )
        }

    @Test
    fun classifiesGesturesFromRealSamples() {
        assertEquals("swipe", MotionScripts.fromSamples(swipeSamples())!!.gesture)
        assertEquals("drag", MotionScripts.fromSamples(swipeSamples(900))!!.gesture)
        val tap = listOf(
            RawTouchSample(0, listOf(0.5 to 0.5)),
            RawTouchSample(90, listOf(0.5 to 0.5)),
        )
        assertEquals("tap", MotionScripts.fromSamples(tap)!!.gesture)
        val hold = listOf(
            RawTouchSample(0, listOf(0.5 to 0.5)),
            RawTouchSample(700, listOf(0.51 to 0.5)),
        )
        assertEquals("hold", MotionScripts.fromSamples(hold)!!.gesture)
        val pinch = (0..5).map { i ->
            val f = i / 5.0
            RawTouchSample(
                (f * 400).toLong(),
                listOf(0.4 - 0.1 * f to 0.5, 0.6 + 0.1 * f to 0.5),
            )
        }
        val profile = MotionScripts.fromSamples(pinch)!!
        assertEquals("pinch", profile.gesture)
        assertTrue(profile.points.any { it.x2 != null })
        assertNull(MotionScripts.fromSamples(emptyList()))
    }

    @Test
    fun profileRoundTripsThroughEditableJson() {
        val profile = MotionScripts.fromSamples(swipeSamples())!!
        val (decoded, error) = MotionScripts.decode(MotionScripts.encode(profile))
        assertNull(error)
        assertEquals(profile.gesture, decoded!!.gesture)
        assertEquals(profile.points.size, decoded.points.size)
        assertEquals(profile.durationMs, decoded.durationMs)
        val (bad, cause) = MotionScripts.decode("not json")
        assertNull(bad)
        assertTrue(cause!!.contains("not readable"))
        val (badGesture, gestureCause) = MotionScripts.decode(
            """{"gesture":"spin","start":[0.5,0.5],"points":[[0,0,0]]}""",
        )
        assertNull(badGesture)
        assertTrue(gestureCause!!.contains("spin"))
    }

    @Test
    fun swipeUpPlanMapsShapeOntoRequestedPoints() {
        // Acceptance: hands-free short-video swipe up, A -> B params.
        val profile = MotionScripts.fromSamples(swipeSamples())!!
        val values = Json.parseToJsonElement(
            """{"from_x":500,"from_y":800,"to_x":500,"to_y":300}""",
        ) as JsonObject
        val (plan, error) = MotionScripts.plan(profile, values, Random(7))
        assertNull(error)
        assertNotNull(plan)
        val first = plan!!.frames.first()
        val last = plan.frames.last()
        assertTrue(first.y > 700)
        assertTrue(last.y < 400)
        assertTrue(plan.frames.zipWithNext().all { (a, b) -> b.atMs >= a.atMs })
    }

    @Test
    fun replayVariesInsideHumanRangeNeverIdentical() {
        val profile = MotionScripts.fromSamples(swipeSamples())!!
        val values = JsonObject(emptyMap())
        val a = MotionScripts.plan(profile, values, Random(1)).first!!
        val b = MotionScripts.plan(profile, values, Random(2)).first!!
        assertNotEquals(a.frames.map { it.x }, b.frames.map { it.x })
        assertTrue(a.frames.all { it.pressure in 0.1..1.0 })
    }

    @Test
    fun planRefusesOutOfRangeParametersWithCause() {
        val profile = MotionScripts.fromSamples(swipeSamples())!!
        val values = Json.parseToJsonElement("""{"from_x":1200}""") as JsonObject
        val (plan, error) = MotionScripts.plan(profile, values, Random(1))
        assertNull(plan)
        assertTrue(error!!.contains("from_x"))
        assertTrue(error.contains("0 and 1000"))
    }

    @Test
    fun motionEntryValidatesAndPersistsWithTag() {
        val profile = MotionScripts.fromSamples(swipeSamples())!!
        val draft = UserScriptDraft(
            name = "Swipe up",
            description = "Recorded swipe.",
            code = MotionScripts.encode(profile),
            params = MotionScripts.defaultParams("swipe"),
            sites = listOf("youtube.com"),
            kind = MotionScripts.KIND_MOTION,
        )
        assertNull(UserScripts.validateDraft(draft))
        val (script, cause) = UserScripts.buildManualScript(
            draft, emptyList(), true, "id-1", 1L,
        )
        assertNull(cause)
        assertEquals(MotionScripts.KIND_MOTION, script!!.kind)
        val restored = UserScripts.decode(UserScripts.encode(listOf(script))).single()
        assertEquals(MotionScripts.KIND_MOTION, restored.kind)
        // Old entries without a tag decode as intent.
        val legacy = UserScripts.decode(
            """[{"id":"a","name":"Old","description":"d","code":"return 1;","sites":["example.com"]}]""",
        ).single()
        assertEquals(MotionScripts.KIND_INTENT, legacy.kind)
        // A motion draft with broken profile is refused with the cause.
        val broken = draft.copy(code = "{}")
        assertTrue(UserScripts.validateDraft(broken)!!.contains("gesture"))
    }

    @Test
    fun intentWrapExposesMotionStep() {
        val script = UserScript(
            id = "i", name = "Flow", description = "d",
            code = "await motion(\"Swipe up\", {from_y: 800, to_y: 300});",
            sites = listOf("youtube.com"),
        )
        val wrapped = UserScripts.wrapCode(script, JsonObject(emptyMap()))
        assertTrue(wrapped.contains("__tovMotionQueue"))
        assertTrue(wrapped.contains("var motion"))
        val request = MotionBridge.parseRequest(
            """{"name":"Swipe up","params":{"from_y":800}}""",
        )
        assertEquals("Swipe up", request!!.name)
        assertTrue(MotionBridge.resolveJs(false, "nope").contains("reject"))
    }

    @Test
    fun asyncHarnessStillPolls() {
        val harness = AsyncScriptRun.harnessJs("(async function (args) {})({})", "run-1")
        assertTrue(harness.contains("__tovScriptRun"))
        val done = AsyncScriptRun.parsePoll(
            """{"state":"done","value":"42","error":"","progress":null}""",
        ) as AsyncScriptRun.Poll.Done
        assertEquals("42", done.value)
        assertEquals(
            AsyncScriptRun.Poll.Missing,
            AsyncScriptRun.parsePoll("garbage"),
        )
        assertTrue(
            SavedScriptRun.canContinueAfterLoad(
                "https://www.youtube.com/watch", "https://youtube.com/",
                listOf("youtube.com"), false,
            ),
        )
    }
}
