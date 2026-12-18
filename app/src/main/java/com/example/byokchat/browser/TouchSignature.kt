package com.example.byokchat.browser

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Touch Playground signature (Duy, 18/12/2026): the describable part
 * of a gesture (where, how far, which direction) is a tool parameter;
 * the hard-to-describe part (hold time, pressure, contact area,
 * velocity rhythm, path curvature, natural deviation) is learned
 * from the user's own hand in the playground, per gesture type.
 *
 * Decisions locked 18/12/2026: core tap/swipe/drag must each reach
 * [REQUIRED_SAMPLES] before web_motion unlocks — there is no default
 * template to fall back to. Rotate comes later; multi-finger is not
 * done. One profile. Raw samples: at most [MAX_RAW_SAMPLES] recent
 * per type, deletable as a whole, never exported. Deviation is
 * clamped to a small fixed range on the 0-1000 scale so a learned
 * offset can never slide a tap off a small target.
 */
enum class TouchGesture(val id: String, val label: String, val core: Boolean = false) {
    TAP("tap", "Tap", core = true),
    DOUBLE_TAP("double_tap", "Double tap"),
    LONG_PRESS("long_press", "Long press"),
    SWIPE("swipe", "Swipe", core = true),
    SCROLL("scroll", "Scroll"),
    DRAG("drag", "Drag", core = true),
    PINCH("pinch", "Pinch");

    companion object {
        fun byId(id: String): TouchGesture? = entries.firstOrNull { it.id == id }
        val CORE: List<TouchGesture> = entries.filter { it.core }
    }
}

/** One path point of a raw sample, 0-1000 across the playground scene. */
data class TouchPathPoint(
    /** Fraction of the sample duration, 0..1. */
    val t: Double,
    val x: Double,
    val y: Double,
    val x2: Double? = null,
    val y2: Double? = null,
)

/** One valid playground sample: the raw hand data behind the signature. */
data class TouchSample(
    val gesture: TouchGesture,
    val recordedAtMs: Long,
    val durationMs: Long,
    val pressure: Double = 1.0,
    val contactPx: Double = 6.0,
    /** Landing offset from the target centre, 0-1000 scale. */
    val deviationX: Double = 0.0,
    val deviationY: Double = 0.0,
    /** Double tap: gap between the two taps. Scroll: gap between strokes. */
    val intervalMs: Long = 0L,
    val path: List<TouchPathPoint> = emptyList(),
)

/** The one touch profile. Samples stay on device; the model never sees them. */
data class TouchProfile(
    val samples: List<TouchSample> = emptyList(),
    val hapticsEnabled: Boolean = true,
    /** First time the profile existed; drives the gentle reminder. */
    val createdAtMs: Long = 0L,
) {
    fun count(gesture: TouchGesture): Int = samples.count { it.gesture == gesture }
    fun learned(gesture: TouchGesture): Boolean = count(gesture) >= TouchSignature.REQUIRED_SAMPLES
    /** web_motion unlocks only when every core gesture is learned. */
    val motionUnlocked: Boolean get() = TouchGesture.CORE.all { learned(it) }
    val totalSamples: Int get() = samples.size
}

object TouchSignature {

    const val REQUIRED_SAMPLES = 10
    const val MAX_RAW_SAMPLES = 50
    /** Deviation clamp on the 0-1000 scale (decision 15). */
    const val MAX_DEVIATION = 8.0
    /** Gentle reminder only while there is no signature, after this long. */
    const val REMINDER_AFTER_MS = 14L * 24 * 60 * 60 * 1000

    fun needsReminder(profile: TouchProfile, nowMs: Long): Boolean =
        !profile.motionUnlocked && profile.createdAtMs > 0 &&
            nowMs - profile.createdAtMs >= REMINDER_AFTER_MS

    /** Append a sample, keeping only the [MAX_RAW_SAMPLES] most recent per type. */
    fun addSample(profile: TouchProfile, sample: TouchSample): TouchProfile {
        val same = profile.samples.filter { it.gesture == sample.gesture } + sample
        val kept = same.takeLast(MAX_RAW_SAMPLES)
        val others = profile.samples.filter { it.gesture != sample.gesture }
        return profile.copy(samples = (others + kept).sortedBy { it.recordedAtMs })
    }

    fun clear(profile: TouchProfile): TouchProfile = profile.copy(samples = emptyList())

    // ---------- statistics ----------

    /** Trimmed distribution summary: median and the usual 10-90 range. */
    data class Stats(val median: Double, val low: Double, val high: Double) {
        fun sample(random: Random): Double =
            if (high <= low) median
            else (low + random.nextDouble() * (high - low)).coerceIn(low, high)
    }

    fun stats(values: List<Double>): Stats? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        fun pct(p: Double): Double {
            val idx = (p * (sorted.size - 1)).coerceIn(0.0, (sorted.size - 1).toDouble())
            val lo = idx.toInt()
            val hi = minOf(lo + 1, sorted.lastIndex)
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (idx - lo)
        }
        // Trim the outer deciles so one odd touch cannot pull the signature.
        return Stats(median = pct(0.5), low = pct(0.1), high = pct(0.9))
    }

    private fun statsOf(profile: TouchProfile, gesture: TouchGesture, pick: (TouchSample) -> Double): Stats? =
        stats(profile.samples.filter { it.gesture == gesture }.map(pick))

    // ---------- persistence codec ----------

    fun encode(profile: TouchProfile): String = buildJsonObject {
        put("haptics", profile.hapticsEnabled)
        put("createdAt", profile.createdAtMs)
        put("samples", buildJsonArray {
            profile.samples.forEach { s ->
                add(buildJsonObject {
                    put("g", s.gesture.id)
                    put("at", s.recordedAtMs)
                    put("dur", s.durationMs)
                    put("p", round3(s.pressure))
                    put("c", round3(s.contactPx))
                    put("dx", round3(s.deviationX))
                    put("dy", round3(s.deviationY))
                    put("iv", s.intervalMs)
                    put("path", buildJsonArray {
                        s.path.forEach { pt ->
                            add(buildJsonArray {
                                add(JsonPrimitive(round3(pt.t)))
                                add(JsonPrimitive(round3(pt.x)))
                                add(JsonPrimitive(round3(pt.y)))
                                add(JsonPrimitive(pt.x2?.let { round3(it) } ?: -1.0))
                                add(JsonPrimitive(pt.y2?.let { round3(it) } ?: -1.0))
                            })
                        }
                    })
                })
            }
        })
    }.toString()

    fun decode(raw: String?): TouchProfile {
        if (raw.isNullOrBlank()) return TouchProfile()
        val o = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return TouchProfile()
        val samples = (o["samples"] as? JsonArray).orEmpty().mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val gesture = TouchGesture.byId((s["g"] as? JsonPrimitive)?.contentOrNull ?: "")
                ?: return@mapNotNull null
            fun num(k: String): Double = (s[k] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            fun lng(k: String): Long = (s[k] as? JsonPrimitive)?.longOrNull
                ?: (s[k] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0L
            val path = (s["path"] as? JsonArray).orEmpty().mapNotNull { p ->
                val a = p as? JsonArray ?: return@mapNotNull null
                fun at(i: Int): Double? = (a.getOrNull(i) as? JsonPrimitive)?.doubleOrNull
                val t = at(0) ?: return@mapNotNull null
                val x = at(1) ?: return@mapNotNull null
                val y = at(2) ?: return@mapNotNull null
                TouchPathPoint(
                    t = t.coerceIn(0.0, 1.0), x = x, y = y,
                    x2 = at(3)?.takeIf { it >= 0 }, y2 = at(4)?.takeIf { it >= 0 },
                )
            }
            TouchSample(
                gesture = gesture,
                recordedAtMs = lng("at"),
                durationMs = lng("dur").coerceIn(1, 60_000),
                pressure = num("p").takeIf { it > 0 }?.coerceIn(0.1, 1.0) ?: 1.0,
                contactPx = num("c").takeIf { it > 0 }?.coerceIn(1.0, 40.0) ?: 6.0,
                deviationX = num("dx"), deviationY = num("dy"),
                intervalMs = lng("iv").coerceIn(0, 10_000),
                path = path,
            )
        }
        // Enforce the raw cap per type even for hand-edited data.
        val capped = TouchGesture.entries.flatMap { g ->
            samples.filter { it.gesture == g }.takeLast(MAX_RAW_SAMPLES)
        }.sortedBy { it.recordedAtMs }
        return TouchProfile(
            samples = capped,
            hapticsEnabled = (o["haptics"] as? JsonPrimitive)?.booleanOrNull ?: true,
            createdAtMs = (o["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    // ---------- planning a gesture from the signature ----------

    private val ALLOWED: Map<TouchGesture, Set<String>> = mapOf(
        TouchGesture.TAP to setOf("gesture", "x", "y", "count", "interval_ms"),
        TouchGesture.DOUBLE_TAP to setOf("gesture", "x", "y"),
        TouchGesture.LONG_PRESS to setOf("gesture", "x", "y", "hold_ms"),
        TouchGesture.SWIPE to setOf("gesture", "x1", "y1", "x2", "y2", "speed"),
        TouchGesture.SCROLL to setOf("gesture", "direction", "amount", "x", "y", "speed"),
        TouchGesture.DRAG to setOf("gesture", "x1", "y1", "x2", "y2", "hold_before_ms", "speed"),
        TouchGesture.PINCH to setOf("gesture", "x", "y", "scale"),
    )

    /**
     * Validate [values] for one web_motion call and plan the real
     * touch timeline from the learned signature. Every refusal names
     * the specific parameter or state; nothing falls back to a
     * default template (decision 1).
     */
    fun plan(
        profile: TouchProfile,
        values: JsonObject,
        random: Random = Random,
    ): Pair<PlannedMotion?, String?> {
        val gestureId = (values["gesture"] as? JsonPrimitive)?.contentOrNull
            ?: return null to "Missing parameter \"gesture\". Give one of: " +
                TouchGesture.entries.joinToString(", ") { it.id } + "."
        val gesture = TouchGesture.byId(gestureId)
            ?: return null to "Gesture \"$gestureId\" is not available. Give one of: " +
                TouchGesture.entries.joinToString(", ") { it.id } +
                ". Rotate comes later; multi-finger gestures are not supported."
        if (!profile.motionUnlocked) {
            val missing = TouchGesture.CORE.filter { !profile.learned(it) }
                .joinToString(", ") { "${it.label} ${profile.count(it)}/$REQUIRED_SAMPLES" }
            return null to "web_motion is locked: the user has not finished the Touch " +
                "Playground core yet ($missing). Ask the user to open Browser settings, " +
                "Touch Playground, and practise tap, swipe and drag. " +
                "Meanwhile click by ref with web_click."
        }
        if (!profile.learned(gesture)) {
            return null to "${gesture.label} is not learned yet " +
                "(${profile.count(gesture)}/$REQUIRED_SAMPLES in Touch Playground), " +
                "so it cannot run. Ask the user to practise it there, or use a learned gesture."
        }
        val extra = values.keys - ALLOWED.getValue(gesture)
        if (extra.isNotEmpty()) {
            return null to "Parameter \"${extra.first()}\" does not belong to gesture " +
                "\"${gesture.id}\". Allowed: ${ALLOWED.getValue(gesture).joinToString(", ")}."
        }
        fun num(name: String): Double? = (values[name] as? JsonPrimitive)?.doubleOrNull
        fun coord(name: String): Pair<Double?, String?> {
            val v = num(name)
                ?: return null to "Missing parameter \"$name\" for gesture \"${gesture.id}\" " +
                    "(0-1000 across the viewport, read from the latest screenshot grid)."
            if (v < 0.0 || v > 1000.0) {
                return null to "Parameter \"$name\" must be between 0 and 1000; $v was given."
            }
            return v to null
        }
        fun speedFactor(): Pair<Double, String?> {
            val s = (values["speed"] as? JsonPrimitive)?.contentOrNull ?: return 1.0 to null
            return when (s) {
                "slow" -> 0.6 to null
                "normal" -> 1.0 to null
                "fast" -> 1.6 to null
                else -> 1.0 to "Parameter \"speed\" must be slow, normal or fast; \"$s\" was given."
            }
        }

        val sig = Signature(profile, gesture, random)
        return when (gesture) {
            TouchGesture.TAP -> {
                val (x, ex) = coord("x"); if (ex != null) return null to ex
                val (y, ey) = coord("y"); if (ey != null) return null to ey
                val count = num("count")?.toInt() ?: 1
                if (count !in 1..5) return null to "Parameter \"count\" must be 1 to 5; $count was given."
                val interval = num("interval_ms")?.toLong()
                if (interval != null && interval !in 0..5_000) {
                    return null to "Parameter \"interval_ms\" must be 0 to 5000; $interval was given."
                }
                val frames = mutableListOf<PlannedMotionFrame>()
                var at = 0L
                repeat(count) { i ->
                    val hold = sig.holdMs()
                    frames += sig.tapFrames(x!!, y!!, at, hold)
                    at += hold + (interval ?: sig.intervalMs(default = 220))
                    if (i == count - 1) at -= (interval ?: 0)
                }
                PlannedMotion(gesture.id, frames.last().atMs, 0, frames) to null
            }
            TouchGesture.DOUBLE_TAP -> {
                val (x, ex) = coord("x"); if (ex != null) return null to ex
                val (y, ey) = coord("y"); if (ey != null) return null to ey
                val hold1 = sig.holdMs()
                // Learned rhythm, always under the page's double-tap window.
                val gap = sig.intervalMs(default = 180).coerceIn(60, 350)
                val frames = sig.tapFrames(x!!, y!!, 0, hold1) +
                    sig.tapFrames(x, y, hold1 + gap, sig.holdMs())
                PlannedMotion(gesture.id, frames.last().atMs, 0, frames) to null
            }
            TouchGesture.LONG_PRESS -> {
                val (x, ex) = coord("x"); if (ex != null) return null to ex
                val (y, ey) = coord("y"); if (ey != null) return null to ey
                val minHold = num("hold_ms")?.toLong() ?: 600L
                if (minHold !in 0..10_000) {
                    return null to "Parameter \"hold_ms\" must be 0 to 10000; $minHold was given."
                }
                // At least the requested threshold, plus the natural
                // release lag learned in the playground.
                val hold = maxOf(minHold, 550L) + sig.releaseLagMs()
                val frames = sig.stationaryFrames(x!!, y!!, hold)
                PlannedMotion(gesture.id, hold, 0, frames) to null
            }
            TouchGesture.SWIPE, TouchGesture.DRAG -> {
                val (x1, e1) = coord("x1"); if (e1 != null) return null to e1
                val (y1, e2) = coord("y1"); if (e2 != null) return null to e2
                val (x2, e3) = coord("x2"); if (e3 != null) return null to e3
                val (y2, e4) = coord("y2"); if (e4 != null) return null to e4
                val (speed, es) = speedFactor(); if (es != null) return null to es
                val holdBefore = if (gesture == TouchGesture.DRAG) {
                    num("hold_before_ms")?.toLong() ?: 0L
                } else 0L
                if (holdBefore !in 0..10_000) {
                    return null to "Parameter \"hold_before_ms\" must be 0 to 10000; $holdBefore was given."
                }
                val dist = hypot(x2!! - x1!!, y2!! - y1!!)
                if (dist < 10.0) {
                    return null to "The ${gesture.id} start and end are almost the same point " +
                        "($dist on the 0-1000 scale); give a real distance to travel."
                }
                val duration = sig.travelDurationMs(dist, speed)
                val frames = sig.travelFrames(x1, y1, x2, y2, duration, holdBefore)
                PlannedMotion(gesture.id, holdBefore + duration, holdBefore, frames) to null
            }
            TouchGesture.SCROLL -> {
                val direction = (values["direction"] as? JsonPrimitive)?.contentOrNull
                    ?: return null to "Missing parameter \"direction\" for gesture \"scroll\" " +
                        "(up, down, left or right — the way the content moves)."
                if (direction !in setOf("up", "down", "left", "right")) {
                    return null to "Parameter \"direction\" must be up, down, left or right; " +
                        "\"$direction\" was given."
                }
                val amount = num("amount")
                    ?: return null to "Missing parameter \"amount\" for gesture \"scroll\" " +
                        "(how many screens of content, e.g. 0.5, 1, 2)."
                if (amount <= 0.0 || amount > 10.0) {
                    return null to "Parameter \"amount\" must be above 0 and at most 10 screens; $amount was given."
                }
                val (speed, es) = speedFactor(); if (es != null) return null to es
                val cx = num("x") ?: 500.0
                val cy = num("y") ?: 500.0
                if (cx !in 0.0..1000.0 || cy !in 0.0..1000.0) {
                    return null to "Parameters \"x\" and \"y\" must be between 0 and 1000; ($cx, $cy) was given."
                }
                // direction = content movement (decision 7): content
                // down means the finger swipes up. One stroke covers
                // about 0.7 screen of finger travel; longer scrolls
                // chain strokes at the learned rhythm.
                val strokeTravel = 700.0
                val strokes = maxOf(1, round(amount / 0.7).toInt())
                val perStroke = amount / strokes
                val travel = (perStroke / 0.7 * strokeTravel).coerceIn(120.0, 820.0)
                val frames = mutableListOf<PlannedMotionFrame>()
                var at = 0L
                repeat(strokes) {
                    val (sx, sy, ex2, ey2) = when (direction) {
                        "down" -> listOf(cx, cy + travel / 2, cx, cy - travel / 2)
                        "up" -> listOf(cx, cy - travel / 2, cx, cy + travel / 2)
                        "right" -> listOf(cx + travel / 2, cy, cx - travel / 2, cy)
                        else -> listOf(cx - travel / 2, cy, cx + travel / 2, cy)
                    }
                    val duration = sig.travelDurationMs(travel, speed)
                    frames += sig.travelFrames(
                        sx.coerceIn(20.0, 980.0), sy.coerceIn(20.0, 980.0),
                        ex2.coerceIn(20.0, 980.0), ey2.coerceIn(20.0, 980.0),
                        duration, holdBeforeMs = 0, startAtMs = at,
                    )
                    at += duration + sig.intervalMs(default = 160)
                }
                PlannedMotion(gesture.id, frames.last().atMs, 0, frames) to null
            }
            TouchGesture.PINCH -> {
                val (x, ex) = coord("x"); if (ex != null) return null to ex
                val (y, ey) = coord("y"); if (ey != null) return null to ey
                val scale = num("scale")
                    ?: return null to "Missing parameter \"scale\" for gesture \"pinch\" " +
                        "(above 1 zooms in, below 1 zooms out)."
                if (scale < 0.2 || scale > 5.0 || abs(scale - 1.0) < 0.05) {
                    return null to "Parameter \"scale\" must be 0.2 to 5 and clearly above or " +
                        "below 1; $scale was given."
                }
                val duration = sig.durationMs()
                val startGap = if (scale > 1) 140.0 else (140.0 * scale).coerceAtLeast(60.0)
                val endGap = (startGap * scale).coerceIn(40.0, 760.0)
                val frames = sig.pinchFrames(x!!, y!!, startGap, endGap, duration)
                PlannedMotion(gesture.id, duration, 0, frames) to null
            }
        }
    }

    /** Learned distributions for one gesture, sampled per run. */
    private class Signature(
        profile: TouchProfile,
        private val gesture: TouchGesture,
        private val random: Random,
    ) {
        private val samples = profile.samples.filter { it.gesture == gesture }
        private val duration = stats(samples.map { it.durationMs.toDouble() })
        private val pressure = stats(samples.map { it.pressure })
        private val contact = stats(samples.map { it.contactPx })
        private val deviationX = stats(samples.map { it.deviationX })
        private val deviationY = stats(samples.map { it.deviationY })
        private val interval = stats(samples.map { it.intervalMs.toDouble() }.filter { it > 0 })

        fun durationMs(): Long =
            (duration?.sample(random) ?: 300.0).toLong().coerceIn(40, 5_000)

        /** Tap hold: learned duration, kept in a believable tap range. */
        fun holdMs(): Long = durationMs().coerceIn(30, 320)

        fun intervalMs(default: Long): Long =
            (interval?.sample(random)?.toLong() ?: default).coerceIn(40, 2_000)

        /** Natural lag after a long-press threshold before release. */
        fun releaseLagMs(): Long =
            ((duration?.median ?: 700.0) - 550.0).toLong().coerceIn(40, 450) +
                random.nextLong(0, 60)

        private fun pressureNow(): Double =
            (pressure?.sample(random) ?: 1.0).coerceIn(0.1, 1.0)

        private fun contactNow(): Double =
            (contact?.sample(random) ?: 6.0).coerceIn(1.0, 40.0)

        /** Learned landing offset, clamped small (decision 15). */
        private fun deviation(): Pair<Double, Double> {
            val dx = (deviationX?.sample(random) ?: 0.0).coerceIn(-MAX_DEVIATION, MAX_DEVIATION)
            val dy = (deviationY?.sample(random) ?: 0.0).coerceIn(-MAX_DEVIATION, MAX_DEVIATION)
            return dx to dy
        }

        fun tapFrames(x: Double, y: Double, startAtMs: Long, holdMs: Long): List<PlannedMotionFrame> {
            val (dx, dy) = deviation()
            val px = (x + dx).coerceIn(0.0, 999.0)
            val py = (y + dy).coerceIn(0.0, 999.0)
            val p = pressureNow()
            val c = contactNow()
            // No MOVE: a real tap is down, hold, up at one point.
            return listOf(
                PlannedMotionFrame(startAtMs, px, py, pressure = p, contactPx = c, action = "down"),
                PlannedMotionFrame(startAtMs + holdMs, px, py, pressure = p, contactPx = c, action = "up"),
            )
        }

        fun stationaryFrames(x: Double, y: Double, holdMs: Long): List<PlannedMotionFrame> {
            val (dx, dy) = deviation()
            val px = (x + dx).coerceIn(0.0, 999.0)
            val py = (y + dy).coerceIn(0.0, 999.0)
            val p = pressureNow()
            val c = contactNow()
            // The touch centre wanders a little while holding, as a hand does.
            val frames = mutableListOf(
                PlannedMotionFrame(0, px, py, pressure = p, contactPx = c, action = "down"),
            )
            var at = 120L
            while (at < holdMs - 60) {
                frames += PlannedMotionFrame(
                    at,
                    (px + (random.nextDouble() - 0.5) * 4).coerceIn(0.0, 999.0),
                    (py + (random.nextDouble() - 0.5) * 4).coerceIn(0.0, 999.0),
                    pressure = p, contactPx = c, action = "move",
                )
                at += 110 + random.nextLong(0, 70)
            }
            frames += PlannedMotionFrame(holdMs, px, py, pressure = p, contactPx = c, action = "up")
            return frames
        }

        /**
         * Travel duration from the learned rhythm: samples carry
         * their own distance, so scale by distance ratio, then by
         * the requested speed level. Drag stays controlled (slower,
         * low release velocity); swipe releases while still moving.
         */
        fun travelDurationMs(distance: Double, speed: Double): Long {
            val learnedDist = stats(samples.mapNotNull { s ->
                val first = s.path.firstOrNull() ?: return@mapNotNull null
                val last = s.path.lastOrNull() ?: return@mapNotNull null
                hypot(last.x - first.x, last.y - first.y).takeIf { it > 30 }
            })?.median ?: 500.0
            val base = duration?.median ?: if (gesture == TouchGesture.DRAG) 650.0 else 320.0
            val scaled = base * (distance / learnedDist).coerceIn(0.35, 2.2) / speed
            val jitter = 0.92 + random.nextDouble() * 0.16
            return (scaled * jitter).toLong().coerceIn(90, 4_000)
        }

        /**
         * Path frames from x1,y1 to x2,y2 following the learned
         * curvature and velocity rhythm. The median sample path is
         * expressed along/across its own travel axis and laid onto
         * the requested travel; without a usable path, a smooth
         * ease with a slight bow stands in — still inside the
         * learned timing/pressure/contact distributions.
         */
        fun travelFrames(
            x1: Double, y1: Double, x2: Double, y2: Double,
            durationMs: Long, holdBeforeMs: Long, startAtMs: Long = 0,
        ): List<PlannedMotionFrame> {
            val (dx, dy) = deviation()
            val sx = (x1 + dx).coerceIn(0.0, 999.0)
            val sy = (y1 + dy).coerceIn(0.0, 999.0)
            val ex = (x2 + dx).coerceIn(0.0, 999.0)
            val ey = (y2 + dy).coerceIn(0.0, 999.0)
            val p = pressureNow()
            val c = contactNow()
            val shape = medianShape()
            val steps = maxOf(6, (durationMs / 16).toInt()).coerceAtMost(90)
            val frames = mutableListOf<PlannedMotionFrame>()
            frames += PlannedMotionFrame(startAtMs, sx, sy, pressure = p, contactPx = c, action = "down")
            if (holdBeforeMs > 0) {
                frames += PlannedMotionFrame(
                    startAtMs + holdBeforeMs, sx, sy, pressure = p, contactPx = c, action = "move",
                )
            }
            val travelDx = ex - sx
            val travelDy = ey - sy
            val travelLen = hypot(travelDx, travelDy).coerceAtLeast(1.0)
            val bow = (random.nextDouble() - 0.5) * 14.0
            for (i in 1 until steps) {
                val f = i.toDouble() / steps
                val (along, across) = shape?.invoke(f) ?: (ease(f) to bow * sin(Math.PI * f) / travelLen)
                val px = sx + travelDx * along + (-travelDy / travelLen) * (across * travelLen)
                val py = sy + travelDy * along + (travelDx / travelLen) * (across * travelLen)
                frames += PlannedMotionFrame(
                    startAtMs + holdBeforeMs + (f * durationMs).toLong(),
                    px.coerceIn(0.0, 999.0), py.coerceIn(0.0, 999.0),
                    pressure = p, contactPx = c, action = "move",
                )
            }
            frames += PlannedMotionFrame(
                startAtMs + holdBeforeMs + durationMs, ex, ey,
                pressure = p, contactPx = c, action = "up",
            )
            return frames
        }

        fun pinchFrames(
            cx: Double, cy: Double, startGap: Double, endGap: Double, durationMs: Long,
        ): List<PlannedMotionFrame> {
            val p = pressureNow()
            val c = contactNow()
            val angle = (random.nextDouble() - 0.5) * 0.5
            val ux = kotlin.math.cos(angle)
            val uy = sin(angle)
            fun points(gap: Double): Pair<Pair<Double, Double>, Pair<Double, Double>> {
                val hx = ux * gap / 2
                val hy = uy * gap / 2
                return ((cx - hx).coerceIn(0.0, 999.0) to (cy - hy).coerceIn(0.0, 999.0)) to
                    ((cx + hx).coerceIn(0.0, 999.0) to (cy + hy).coerceIn(0.0, 999.0))
            }
            val frames = mutableListOf<PlannedMotionFrame>()
            val (a0, b0) = points(startGap)
            frames += PlannedMotionFrame(0, a0.first, a0.second, pressure = p, contactPx = c, action = "down")
            // Second finger lands a beat later, as hands do.
            val secondAt = 30 + random.nextLong(0, 60)
            frames += PlannedMotionFrame(
                secondAt, a0.first, a0.second, b0.first, b0.second,
                pressure = p, contactPx = c, action = "pointer_down",
            )
            val steps = maxOf(6, (durationMs / 16).toInt()).coerceAtMost(80)
            for (i in 1 until steps) {
                val f = i.toDouble() / steps
                val gap = startGap + (endGap - startGap) * ease(f)
                val (a, b) = points(gap)
                frames += PlannedMotionFrame(
                    secondAt + (f * durationMs).toLong(), a.first, a.second, b.first, b.second,
                    pressure = p, contactPx = c, action = "move",
                )
            }
            val (a1, b1) = points(endGap)
            val endAt = secondAt + durationMs
            frames += PlannedMotionFrame(
                endAt, a1.first, a1.second, b1.first, b1.second,
                pressure = p, contactPx = c, action = "pointer_up",
            )
            frames += PlannedMotionFrame(
                endAt + 30 + random.nextLong(0, 50), a1.first, a1.second,
                pressure = p, contactPx = c, action = "up",
            )
            return frames
        }

        /**
         * Median learned shape: for progress f, (along fraction,
         * across fraction of travel length). Built from sample paths
         * resampled by their own timing, so the velocity rhythm
         * (fast start, slow arrival for drag) survives.
         */
        private fun medianShape(): ((Double) -> Pair<Double, Double>)? {
            val paths = samples.map { it.path }.filter { it.size >= 3 }
            if (paths.size < 3) return null
            val buckets = 12
            val alongAt = Array(buckets + 1) { mutableListOf<Double>() }
            val acrossAt = Array(buckets + 1) { mutableListOf<Double>() }
            paths.forEach { path ->
                val first = path.first()
                val last = path.last()
                val dx = last.x - first.x
                val dy = last.y - first.y
                val len = hypot(dx, dy)
                if (len < 30) return@forEach
                for (b in 0..buckets) {
                    val f = b.toDouble() / buckets
                    val pt = path.minByOrNull { abs(it.t - f) } ?: continue
                    val rx = pt.x - first.x
                    val ry = pt.y - first.y
                    alongAt[b] += (rx * dx + ry * dy) / (len * len)
                    acrossAt[b] += (-rx * dy + ry * dx) / (len * len)
                }
            }
            if (alongAt[buckets].isEmpty()) return null
            val along = alongAt.map { stats(it)?.median ?: 0.0 }
            val across = acrossAt.map { stats(it)?.median ?: 0.0 }
            return { f ->
                val pos = f.coerceIn(0.0, 1.0) * buckets
                val lo = pos.toInt().coerceAtMost(buckets - 1)
                val frac = pos - lo
                val a = along[lo] + (along[lo + 1] - along[lo]) * frac
                val c = across[lo] + (across[lo + 1] - across[lo]) * frac
                a.coerceIn(-0.05, 1.05) to c.coerceIn(-0.2, 0.2)
            }
        }

        private fun ease(f: Double): Double =
            if (gesture == TouchGesture.DRAG) {
                // Controlled: accelerate, then settle into the target.
                f * f * (3 - 2 * f)
            } else {
                // Swipe/scroll: fast launch, still moving at release.
                1 - (1 - f) * (1 - f)
            }
    }

    private fun round3(v: Double): Double = round(v * 1000) / 1000
}
