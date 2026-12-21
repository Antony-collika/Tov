package com.example.byokchat.browser

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * Motion layer of the saved-script store (Duy, 17/12/2026 evening).
 *
 * The store holds two kinds, tagged on every entry:
 *  - intent: a semantic program (steps, order, conditions) written as
 *    JavaScript by the AI or by the user. Easy to write as code.
 *  - motion: a recorded human movement skill (swipe, drag, tap/hold,
 *    pinch). This is what code cannot invent without many trials —
 *    the same lesson as the finger tap — so it is recorded from a
 *    real hand instead.
 *
 * A motion entry is a FIXED recording of the whole manipulation:
 * every touch segment, gap, path, timing, pressure and contact,
 * replayed exactly as recorded (Duy, 20/12/2026). The only run
 * parameters are the start cell and sub-region position; replay translates the whole
 * recording to that start and changes nothing else. It is general
 * by construction — tap, double-tap, drag, pinch, sequences — not
 * optimised for swipe or any one gesture.
 *
 * The profile is stored as readable JSON in the entry's code field,
 * so it stays editable in the same form as an intent script.
 */

/** One recorded sample. x/y are viewport fractions relative to the first touch point. */
data class MotionPoint(
    /** Fraction of the gesture duration, 0..1. */
    val t: Double,
    val x: Double,
    val y: Double,
    /** Second finger, same frame; null for one-finger gestures. */
    val x2: Double? = null,
    val y2: Double? = null,
    val pressure: Double = 1.0,
    val contactPx: Double = 6.0,
    /** down | move | up | pointer_down | pointer_up */
    val action: String = "move",
)

/** One continuous touch segment inside a recorded manipulation. */
data class MotionSegment(
    /** Start offset from the first recorded touch, ms (gaps preserved). */
    val offsetMs: Long,
    val durationMs: Long,
    /** Points relative to the recording's first touch point. */
    val points: List<MotionPoint> = emptyList(),
)

/** The fixed profile of one recorded manipulation (one or more segments). */
data class MotionProfile(
    /** swipe | drag | tap | hold | pinch */
    val gesture: String,
    val durationMs: Long,
    /** Recorded start/end as viewport fractions — the parameter defaults. */
    val startX: Double,
    val startY: Double,
    val endX: Double,
    val endY: Double,
    val pressure: Double = 1.0,
    val contactPx: Double = 6.0,
    val points: List<MotionPoint> = emptyList(),
    val segments: List<MotionSegment> = emptyList(),
) {
    val twoFinger: Boolean get() = gesture == "pinch" ||
        segments.any { seg -> seg.points.any { it.x2 != null } }
    /** Segments to replay; legacy single-gesture profiles are one segment. */
    fun effectiveSegments(): List<MotionSegment> =
        if (segments.isNotEmpty()) segments
        else listOf(MotionSegment(0, durationMs, points))
}

/** Raw touch sample from the WebView, viewport fractions, before classification. */
data class RawTouchSample(
    val timeMs: Long,
    val pointers: List<Pair<Double, Double>>,
    val pressure: Double = 1.0,
    val contactPx: Double = 6.0,
    val action: String = "move",
)

/** One replay frame: absolute 0-1000 points for one or two fingers. */
data class PlannedMotionFrame(
    val atMs: Long,
    val x: Double,
    val y: Double,
    val x2: Double? = null,
    val y2: Double? = null,
    val pressure: Double = 1.0,
    val contactPx: Double = 6.0,
    val action: String = "move",
)

data class PlannedMotion(
    val gesture: String,
    val durationMs: Long,
    val holdMs: Long,
    val frames: List<PlannedMotionFrame>,
)

object MotionScripts {

    const val KIND_INTENT = "intent"
    const val KIND_MOTION = "motion"
    val KINDS = setOf(KIND_INTENT, KIND_MOTION)
    val GESTURES = setOf("swipe", "drag", "tap", "hold", "pinch", "sequence")

    /**
     * The only parameters: start cell, plus sub-region position
     * when the start object is smaller than the cell (Duy,
     * 21/12/2026). Everything else replays as recorded.
     */
    fun defaultParams(gesture: String): List<UserScriptParam> = listOf(
        UserScriptParam("cell", "string", false, "Cell containing the start object's centre, for example E11"),
        UserScriptParam("position", "string", false, "Sub-region within the cell containing that centre; required when the object is smaller than the cell: top-left, top-mid, top-right, centre-left, centre-mid, centre-right, bottom-left, bottom-mid, bottom-right"),
    )

    /**
     * Classify raw samples into a profile. Distance is in viewport
     * fractions: a short, quick touch is a tap; a short, long one a
     * hold; a long travel done fast is a swipe, done slowly a drag
     * (the page follows the finger); two fingers is a pinch.
     */
    fun fromSamples(samples: List<RawTouchSample>): MotionProfile? {
        if (samples.isEmpty()) return null
        val first = samples.first()
        val last = samples.last()
        val duration = (last.timeMs - first.timeMs).coerceAtLeast(1)
        val twoFinger = samples.any { it.pointers.size >= 2 }
        val start = first.pointers.firstOrNull() ?: return null
        val end = last.pointers.firstOrNull() ?: start
        val distance = hypot(end.first - start.first, end.second - start.second)
        val gesture = when {
            twoFinger -> "pinch"
            distance < 0.03 && duration < 350 -> "tap"
            distance < 0.03 -> "hold"
            duration <= 600 -> "swipe"
            else -> "drag"
        }
        val points = downsample(samples).map { s ->
            val p = s.pointers.first()
            val q = s.pointers.getOrNull(1)
            MotionPoint(
                t = ((s.timeMs - first.timeMs).toDouble() / duration).coerceIn(0.0, 1.0),
                x = p.first - start.first,
                y = p.second - start.second,
                x2 = q?.let { it.first - start.first },
                y2 = q?.let { it.second - start.second },
                pressure = s.pressure.coerceIn(0.1, 1.0),
                contactPx = s.contactPx.coerceIn(1.0, 40.0),
                action = s.action,
            )
        }
        return MotionProfile(
            gesture = gesture,
            durationMs = duration,
            startX = start.first.coerceIn(0.0, 1.0),
            startY = start.second.coerceIn(0.0, 1.0),
            endX = end.first.coerceIn(0.0, 1.0),
            endY = end.second.coerceIn(0.0, 1.0),
            pressure = samples.map { it.pressure }.average().coerceIn(0.1, 1.0),
            contactPx = samples.map { it.contactPx }.average().coerceIn(1.0, 40.0),
            points = points,
            segments = listOf(MotionSegment(0, duration, points)),
        )
    }

    /**
     * Append another touch segment to a recording in progress, so
     * the whole manipulation (taps, pauses, drags, pinch) is kept,
     * not just the last gesture. [offsetMs] is this segment's start
     * relative to the first recorded touch; gaps replay as recorded.
     */
    fun appendSegment(
        existing: MotionProfile,
        samples: List<RawTouchSample>,
        offsetMs: Long,
    ): MotionProfile? {
        val segmentProfile = fromSamples(samples) ?: return null
        val dx = segmentProfile.startX - existing.startX
        val dy = segmentProfile.startY - existing.startY
        val points = segmentProfile.points.map { p ->
            p.copy(
                x = p.x + dx, y = p.y + dy,
                x2 = p.x2?.plus(dx), y2 = p.y2?.plus(dy),
            )
        }
        val segments = existing.effectiveSegments() +
            MotionSegment(offsetMs.coerceAtLeast(0), segmentProfile.durationMs, points)
        return existing.copy(
            gesture = "sequence",
            durationMs = maxOf(existing.durationMs, offsetMs + segmentProfile.durationMs),
            endX = segmentProfile.endX,
            endY = segmentProfile.endY,
            segments = segments,
        )
    }

    /** Cap size while preserving every action boundary (down/up/pointer). */
    private fun downsample(samples: List<RawTouchSample>): List<RawTouchSample> {
        if (samples.size <= 240) return samples
        val keep = sortedSetOf(0, samples.lastIndex)
        samples.forEachIndexed { i, sample ->
            if (sample.action != "move") keep += i
        }
        val step = samples.size / 239.0
        for (i in 0 until 240) keep += (i * step).toInt().coerceAtMost(samples.lastIndex)
        return keep.map { samples[it] }
    }

    fun encode(profile: MotionProfile): String = buildJsonObject {
        put("gesture", profile.gesture)
        put("durationMs", profile.durationMs)
        put("start", buildJsonArray { add(JsonPrimitive(round4(profile.startX))); add(JsonPrimitive(round4(profile.startY))) })
        put("end", buildJsonArray { add(JsonPrimitive(round4(profile.endX))); add(JsonPrimitive(round4(profile.endY))) })
        put("pressure", round4(profile.pressure))
        put("contactPx", round4(profile.contactPx))
        put("points", buildJsonArray {
            profile.points.forEach { p ->
                add(buildJsonArray {
                    add(JsonPrimitive(round4(p.t)))
                    add(JsonPrimitive(round4(p.x)))
                    add(JsonPrimitive(round4(p.y)))
                    add(p.x2?.let { JsonPrimitive(round4(it)) } ?: JsonNull)
                    add(p.y2?.let { JsonPrimitive(round4(it)) } ?: JsonNull)
                    add(JsonPrimitive(round4(p.pressure)))
                    add(JsonPrimitive(round4(p.contactPx)))
                    add(JsonPrimitive(p.action))
                })
            }
        })
        put("segments", buildJsonArray {
            profile.effectiveSegments().forEach { segment ->
                add(buildJsonObject {
                    put("offsetMs", segment.offsetMs)
                    put("durationMs", segment.durationMs)
                    put("points", buildJsonArray {
                        segment.points.forEach { p ->
                            add(buildJsonArray {
                                add(JsonPrimitive(round4(p.t)))
                                add(JsonPrimitive(round4(p.x)))
                                add(JsonPrimitive(round4(p.y)))
                                add(p.x2?.let { JsonPrimitive(round4(it)) } ?: JsonNull)
                                add(p.y2?.let { JsonPrimitive(round4(it)) } ?: JsonNull)
                                add(JsonPrimitive(round4(p.pressure)))
                                add(JsonPrimitive(round4(p.contactPx)))
                                add(JsonPrimitive(p.action))
                            })
                        }
                    })
                })
            }
        })
    }.toString()

    /** Parse an edited profile; null (with the cause in [error]) when it cannot replay. */
    fun decode(code: String): Pair<MotionProfile?, String?> {
        val o = runCatching { Json.parseToJsonElement(code) as? JsonObject }.getOrNull()
            ?: return null to "The motion profile is not readable JSON. Record the gesture again, or fix the profile text."
        fun num(key: String): Double? = (o[key] as? JsonPrimitive)?.doubleOrNull
        fun pair(key: String): Pair<Double, Double>? {
            val a = o[key] as? JsonArray ?: return null
            val x = (a.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
            val y = (a.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
            return x to y
        }
        val gesture = (o["gesture"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            ?: return null to "The motion profile has no gesture (swipe, drag, tap, hold or pinch)."
        if (gesture !in GESTURES) {
            return null to "Gesture \"$gesture\" is not one of swipe, drag, tap, hold, pinch."
        }
        val start = pair("start") ?: return null to "The motion profile has no start point."
        val end = pair("end") ?: start
        val rawPoints = o["points"] as? JsonArray
            ?: return null to "The motion profile has no recorded points."
        if (rawPoints.isEmpty()) return null to "The motion profile has no recorded points."
        val points = rawPoints.mapNotNull { el ->
            val a = el as? JsonArray ?: return@mapNotNull null
            fun at(i: Int): Double? = (a.getOrNull(i) as? JsonPrimitive)?.doubleOrNull
            val t = at(0) ?: return@mapNotNull null
            val x = at(1) ?: return@mapNotNull null
            val y = at(2) ?: return@mapNotNull null
            MotionPoint(
                t = t.coerceIn(0.0, 1.0), x = x, y = y,
                x2 = if (gesture == "pinch" || gesture == "sequence") at(3) else null,
                y2 = if (gesture == "pinch" || gesture == "sequence") at(4) else null,
                pressure = (at(5) ?: 1.0).coerceIn(0.1, 1.0),
                contactPx = (at(6) ?: 6.0).coerceIn(1.0, 40.0),
                action = (a.getOrNull(7) as? JsonPrimitive)?.contentOrNull ?: "move",
            )
        }
        if (points.isEmpty()) return null to "The motion profile points are not readable."
        val segments = (o["segments"] as? JsonArray)?.mapNotNull { el ->
            val seg = el as? JsonObject ?: return@mapNotNull null
            fun segNum(key: String): Double? = (seg[key] as? JsonPrimitive)?.doubleOrNull
            val segPoints = (seg["points"] as? JsonArray)?.mapNotNull { pel ->
                val a = pel as? JsonArray ?: return@mapNotNull null
                fun at(i: Int): Double? = (a.getOrNull(i) as? JsonPrimitive)?.doubleOrNull
                val t = at(0) ?: return@mapNotNull null
                val x = at(1) ?: return@mapNotNull null
                val y = at(2) ?: return@mapNotNull null
                MotionPoint(
                    t = t.coerceIn(0.0, 1.0), x = x, y = y,
                    x2 = at(3), y2 = at(4),
                    pressure = (at(5) ?: 1.0).coerceIn(0.1, 1.0),
                    contactPx = (at(6) ?: 6.0).coerceIn(1.0, 40.0),
                    action = (a.getOrNull(7) as? JsonPrimitive)?.contentOrNull ?: "move",
                )
            } ?: return@mapNotNull null
            if (segPoints.isEmpty()) return@mapNotNull null
            MotionSegment(
                offsetMs = (segNum("offsetMs")?.toLong() ?: 0L).coerceIn(0, 120_000),
                durationMs = (segNum("durationMs")?.toLong() ?: 300L).coerceIn(1, 120_000),
                points = segPoints.sortedBy { it.t },
            )
        } ?: emptyList()
        return MotionProfile(
            gesture = gesture,
            durationMs = (num("durationMs")?.toLong() ?: 300L).coerceIn(16, 120_000),
            startX = start.first.coerceIn(0.0, 1.0),
            startY = start.second.coerceIn(0.0, 1.0),
            endX = end.first.coerceIn(0.0, 1.0),
            endY = end.second.coerceIn(0.0, 1.0),
            pressure = (num("pressure") ?: 1.0).coerceIn(0.1, 1.0),
            contactPx = (num("contactPx") ?: 6.0).coerceIn(1.0, 40.0),
            points = points.sortedBy { it.t },
            segments = segments,
        ) to null
    }

    /**
     * Fixed replay (Duy, 20/12/2026): translate the whole recorded
     * manipulation to the requested start coordinate and replay it
     * exactly — same segments, gaps, timing, path, pressure and
     * contact. No end point, speed, hold or scale parameters, and
     * no variation: the recording is the program.
     */
    fun plan(
        profile: MotionProfile,
        values: JsonObject,
        random: Random = Random,
    ): Pair<PlannedMotion?, String?> {
        // Legacy from_x/from_y still accepted for stored intent
        // scripts calling motion, never shown to the model.
        val extra = values.keys - setOf("cell", "position", "from_x", "from_y")
        if (extra.isNotEmpty()) {
            return null to "Recorded scripts take only the start cell " +
                "(plus position when the start object is smaller than the cell); " +
                "${extra.joinToString(", ")} cannot change a fixed recording."
        }
        fun given(name: String): Double? =
            (values[name] as? JsonPrimitive)?.doubleOrNull
        fun coord(name: String, fallback: Double): Pair<Double?, String?> {
            val v = given(name) ?: return fallback to null
            if (v < 0.0 || v > 1000.0) {
                return null to "Parameter \"$name\" must be between 0 and 1000; $v was given."
            }
            return v to null
        }
        val cellName = (values["cell"] as? JsonPrimitive)?.contentOrNull
        val positionName = (values["position"] as? JsonPrimitive)?.contentOrNull
        val fromX: Double?
        val fromY: Double?
        if (cellName != null) {
            val posIndex = if (positionName == null) null
                else CellGrid.positionIndex(positionName)
                    ?: return null to "Position \"$positionName\" is not one of the nine sub-regions: " +
                        CellGrid.POSITION_NAMES.joinToString(", ") + "."
            when (val parsed = CellGrid.parse(cellName, posIndex)) {
                is CellGrid.Parsed.Error -> return null to parsed.cause
                is CellGrid.Parsed.Ok -> {
                    fromX = parsed.centreX.toDouble(); fromY = parsed.centreY.toDouble()
                }
            }
        } else {
            if (positionName != null) {
                return null to "Position was given without a cell. Give the cell " +
                    "containing the start object's centre, plus its sub-region " +
                    "position when the object is smaller than the cell."
            }
            val (lx, e1) = coord("from_x", profile.startX * 1000); if (e1 != null) return null to e1
            val (ly, e2) = coord("from_y", profile.startY * 1000); if (e2 != null) return null to e2
            fromX = lx; fromY = ly
        }
        val frames = mutableListOf<PlannedMotionFrame>()
        for (segment in profile.effectiveSegments()) {
            segment.points.forEachIndexed { index, p ->
                val x = fromX!! + p.x * 1000.0
                val y = fromY!! + p.y * 1000.0
                val x2 = p.x2?.let { fromX + it * 1000.0 }
                val y2 = p.y2?.let { fromY + it * 1000.0 }
                val coords = listOfNotNull(x, y, x2, y2)
                if (coords.any { it < 0.0 || it > 1000.0 }) {
                    return null to "Start (${fromX.toInt()}, ${fromY.toInt()}) would place part " +
                        "of this fixed recording outside the viewport, so it was not run. " +
                        "Choose a start where the whole recorded manipulation fits."
                }
                val action = when {
                    p.action != "move" -> p.action
                    index == 0 -> "down"
                    index == segment.points.lastIndex -> "up"
                    else -> "move"
                }
                frames += PlannedMotionFrame(
                    atMs = segment.offsetMs + (p.t * segment.durationMs).toLong(),
                    x = x, y = y, x2 = x2, y2 = y2,
                    pressure = p.pressure,
                    contactPx = p.contactPx,
                    action = action,
                )
            }
        }
        if (frames.isEmpty()) return null to "The motion profile has no points to replay."
        frames.sortBy { it.atMs }
        return PlannedMotion(profile.gesture, profile.durationMs, 0, frames) to null
    }

    fun suggestedName(profile: MotionProfile, host: String): String {
        val dir = when {
            profile.gesture == "pinch" -> "pinch"
            abs(profile.endY - profile.startY) >= abs(profile.endX - profile.startX) ->
                if (profile.endY < profile.startY) "up" else "down"
            else -> if (profile.endX < profile.startX) "left" else "right"
        }
        val base = when (profile.gesture) {
            "sequence" -> "Recorded manipulation"
            "swipe" -> "Swipe $dir"
            "drag" -> "Drag $dir"
            "tap" -> "Tap"
            "hold" -> "Hold"
            else -> "Pinch"
        }
        return if (host.isBlank()) base else "$base on $host"
    }

    fun suggestedDescription(profile: MotionProfile): String =
        "Fixed recorded manipulation (${profile.durationMs} ms, " +
            "${profile.effectiveSegments().size} touch segment(s)). " +
            "Run it with cell only, plus position when the start object is smaller than the cell; it replays exactly as recorded."

    fun uniqueName(base: String, existing: List<String>): String {
        if (existing.none { it.equals(base, ignoreCase = true) }) return base
        var n = 2
        while (existing.any { it.equals("$base $n", ignoreCase = true) }) n++
        return "$base $n"
    }

    private fun round4(v: Double): Double = kotlin.math.round(v * 10_000) / 10_000
}

/** A motion recording in progress / awaiting review. Whole manipulation, segment by segment. */
data class MotionRecording(
    val tabId: String,
    val startUrl: String,
    val profile: MotionProfile? = null,
    val notice: String? = null,
    val noticeSeq: Long = 0L,
    val startedAtMs: Long = 0L,
    /** Event time of the first recorded touch; segment offsets anchor here. */
    val firstSampleMs: Long? = null,
)
