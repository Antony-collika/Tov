package com.example.byokchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitPointerEventScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.browser.TouchGesture
import com.example.byokchat.browser.TouchPathPoint
import com.example.byokchat.browser.TouchProfile
import com.example.byokchat.browser.TouchSample
import com.example.byokchat.browser.TouchSignature
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Touch Playground (Duy, 18/12/2026): short realistic scenes that
 * learn the user's hand signature per gesture type, 10 valid
 * samples each, targets and context changing so the hand stays
 * natural. Core tap/swipe/drag unlock web_motion; there is no
 * default template. Progress is x/10 only — no stars, no streaks,
 * no countdown (decisions 1, 2, 9). Haptics on by default, toggle
 * here (decision 10). Raw samples stay on device, capped per type,
 * deletable as a whole, never exported (decision 13).
 */
@Composable
fun TouchPlaygroundSheet(
    loadProfile: () -> TouchProfile,
    saveProfile: (TouchProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    var profile by remember { mutableStateOf(loadProfile()) }
    var playing by remember { mutableStateOf<TouchGesture?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current

    fun update(next: TouchProfile) {
        profile = next
        saveProfile(next)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Touch Playground", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Teach the app how your hand moves. " +
                                "Hold the phone the way you normally do.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
                if (TouchSignature.needsReminder(profile, System.currentTimeMillis())) {
                    Text(
                        "Your touch signature is not learned yet. A few minutes here " +
                            "unlocks hand gestures for the agent.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                val coreDone = TouchGesture.CORE.sumOf {
                    minOf(profile.count(it), TouchSignature.REQUIRED_SAMPLES)
                }
                Text(
                    if (profile.motionUnlocked) {
                        "Motion tool: unlocked with your signature."
                    } else {
                        "Motion tool: locked. Learn Tap, Swipe and Drag " +
                            "($coreDone/${TouchGesture.CORE.size * TouchSignature.REQUIRED_SAMPLES}) to unlock it."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                LinearProgressIndicator(
                    progress = {
                        coreDone.toFloat() /
                            (TouchGesture.CORE.size * TouchSignature.REQUIRED_SAMPLES)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                val current = playing
                if (current == null) {
                    TouchGesture.entries.forEach { gesture ->
                        val count = profile.count(gesture)
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { playing = gesture }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    gesture.label + if (gesture.core) "  ·  core" else "",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    when {
                                        profile.learned(gesture) -> "Your signature"
                                        count > 0 -> "Learning"
                                        else -> "Not started"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                "${minOf(count, TouchSignature.REQUIRED_SAMPLES)}/${TouchSignature.REQUIRED_SAMPLES}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = { playing = gesture }) {
                                Text(if (profile.learned(gesture)) "Practise" else "Play")
                            }
                        }
                        HorizontalDivider()
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Haptics", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "A small buzz when a sample counts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = profile.hapticsEnabled,
                            onCheckedChange = { update(profile.copy(hapticsEnabled = it)) },
                        )
                    }
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Delete learned signature")
                    }
                    Text(
                        "Samples stay on this device and are never sent to the model. " +
                            "At most ${TouchSignature.MAX_RAW_SAMPLES} recent samples per gesture are kept.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    PlaygroundScene(
                        gesture = current,
                        count = profile.count(current),
                        onSample = { sample ->
                            update(TouchSignature.addSample(profile, sample))
                            if (profile.hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        },
                        onBack = { playing = null },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete learned signature?") },
            text = {
                Text(
                    "All touch samples are deleted and web_motion locks again " +
                        "until Tap, Swipe and Drag are learned again.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    update(TouchSignature.clear(profile))
                    confirmDelete = false
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

// ---------- scenes ----------

private data class RawPoint(
    val atMs: Long, val x: Double, val y: Double,
    val x2: Double? = null, val y2: Double? = null,
    val pressure: Double = 1.0, val contactPx: Double = 6.0,
)

private data class Stroke(val points: List<RawPoint>) {
    val downAt: Long get() = points.first().atMs
    val upAt: Long get() = points.last().atMs
    val durationMs: Long get() = (upAt - downAt).coerceAtLeast(1)
    val start: RawPoint get() = points.first()
    val end: RawPoint get() = points.last()
    val travel: Double get() = hypot(end.x - start.x, end.y - start.y)
    val maxTravel: Double
        get() = points.maxOfOrNull { hypot(it.x - start.x, it.y - start.y) } ?: 0.0
}

/** Target rectangle on the 0-1000 scene scale. */
private data class Target(val label: String, val cx: Double, val cy: Double, val w: Double, val h: Double) {
    fun contains(x: Double, y: Double): Boolean =
        abs(x - cx) <= w / 2 && abs(y - cy) <= h / 2
}

private val TAP_TARGETS = listOf(
    Target("Subscribe", 500.0, 820.0, 760.0, 130.0),
    Target("Pay", 720.0, 830.0, 420.0, 120.0),
    Target("♥ Like", 180.0, 560.0, 240.0, 110.0),
    Target("Settings", 500.0, 430.0, 900.0, 110.0),
    Target("Search", 880.0, 110.0, 170.0, 110.0),
    Target("✕", 840.0, 300.0, 120.0, 110.0),
    Target("☑", 130.0, 520.0, 130.0, 110.0),
    Target("read more", 420.0, 470.0, 360.0, 80.0),
    Target("Share", 500.0, 900.0, 220.0, 100.0),
    Target("Save", 830.0, 640.0, 190.0, 90.0),
)

private val LONG_TARGETS = listOf(
    Target("Sure, bring the file", 620.0, 400.0, 560.0, 140.0),
    Target("Hello, see you at 7", 380.0, 300.0, 560.0, 140.0),
    Target("Photo", 250.0, 380.0, 380.0, 300.0),
    Target("Photo", 740.0, 380.0, 380.0, 300.0),
    Target("App", 180.0, 300.0, 170.0, 170.0),
    Target("report.pdf", 500.0, 460.0, 900.0, 110.0),
    Target("open link", 400.0, 500.0, 340.0, 80.0),
    Target("Video card", 500.0, 420.0, 820.0, 300.0),
    Target("OK", 820.0, 620.0, 240.0, 120.0),
    Target("Thanks!", 700.0, 350.0, 420.0, 130.0),
)

/** Swipe directions per variant: (task, dx sign, dy sign). */
private val SWIPE_VARIANTS = listOf(
    Triple("Swipe up for the next video", 0, -1),
    Triple("Swipe up for the next video", 0, -1),
    Triple("Swipe left for the next photo", -1, 0),
    Triple("Swipe right for the previous photo", 1, 0),
    Triple("Swipe left to reveal Delete", -1, 0),
    Triple("Swipe right to reveal Save", 1, 0),
    Triple("Swipe down for the previous video", 0, 1),
    Triple("Swipe left to dismiss the card", -1, 0),
    Triple("Swipe left for the next photo", -1, 0),
    Triple("Swipe up for the next video", 0, -1),
)

/** Scroll variants: (task, content direction, amount in screens). */
private val SCROLL_VARIANTS = listOf(
    Triple("Scroll the feed a little (content up)", "up", 0.5),
    Triple("Scroll the feed a little (content up)", "up", 0.5),
    Triple("Scroll far to the starred post (content up)", "up", 2.0),
    Triple("Scroll far down the list (content up)", "up", 2.0),
    Triple("Scroll back to the top (content down)", "down", 1.0),
    Triple("Scroll one screen of cards (content up)", "up", 1.0),
    Triple("Scroll far through the list (content up)", "up", 2.0),
    Triple("Scroll the row sideways (content left)", "left", 1.0),
    Triple("Scroll the feed (content up)", "up", 1.0),
    Triple("Scroll to the starred post (content up)", "up", 1.5),
)

/** Drag variants: (task, start, target zone). */
private val DRAG_VARIANTS = listOf(
    Triple("Drag the volume handle to the mark", 200.0 to 500.0, Target("mark", 650.0, 500.0, 220.0, 220.0)),
    Triple("Drag the brightness handle left", 800.0 to 500.0, Target("mark", 300.0, 500.0, 220.0, 220.0)),
    Triple("Drag the photo into the folder", 250.0 to 750.0, Target("Folder", 750.0, 280.0, 300.0, 240.0)),
    Triple("Drag the card to the other column", 250.0 to 500.0, Target("Done", 750.0, 500.0, 340.0, 420.0)),
    Triple("Drag the handle down", 500.0 to 250.0, Target("mark", 500.0, 700.0, 220.0, 220.0)),
    Triple("Drag the item around the others", 200.0 to 800.0, Target("Here", 800.0, 250.0, 280.0, 240.0)),
    Triple("Drag the price handle to the mark", 300.0 to 500.0, Target("mark", 720.0, 500.0, 220.0, 220.0)),
    Triple("Hold, then drag the item down", 500.0 to 300.0, Target("Here", 500.0, 760.0, 320.0, 240.0)),
    Triple("Drag the crop corner to the mark", 250.0 to 300.0, Target("mark", 700.0, 680.0, 220.0, 220.0)),
    Triple("Drag the handle to the end", 150.0 to 500.0, Target("mark", 860.0, 500.0, 200.0, 220.0)),
)

@Composable
private fun PlaygroundScene(
    gesture: TouchGesture,
    count: Int,
    onSample: (TouchSample) -> Unit,
    onBack: () -> Unit,
) {
    var feedback by remember(gesture) { mutableStateOf<String?>(null) }
    var attempt by remember(gesture) { mutableStateOf(0) }
    val variant = (count + attempt) % 10
    val strokes = remember(gesture) { mutableListOf<Stroke>() }

    val task = when (gesture) {
        TouchGesture.TAP -> "Tap \"${TAP_TARGETS[variant].label}\""
        TouchGesture.DOUBLE_TAP ->
            if (variant in 3..5) "Double-tap the photo to like it" else "Double-tap to like"
        TouchGesture.LONG_PRESS -> "Press and hold \"${LONG_TARGETS[variant].label}\""
        TouchGesture.SWIPE -> SWIPE_VARIANTS[variant].first
        TouchGesture.SCROLL -> SCROLL_VARIANTS[variant].first
        TouchGesture.DRAG -> DRAG_VARIANTS[variant].first
        TouchGesture.PINCH ->
            if (variant in listOf(2, 3, 6)) "Pinch in to zoom out" else "Pinch out to zoom in"
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text("‹ All gestures") }
        Spacer(Modifier.weight(1f))
        Text(
            "${gesture.label}  ${minOf(count, TouchSignature.REQUIRED_SAMPLES)}/${TouchSignature.REQUIRED_SAMPLES}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Text(task, style = MaterialTheme.typography.titleMedium)
    feedback?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
    if (count >= TouchSignature.REQUIRED_SAMPLES) {
        Text(
            "Learned. Keep practising any time to refresh your signature.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    BoxWithConstraints(
        Modifier.fillMaxWidth().height(460.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(gesture, variant) {
                val sceneW = size.width.toDouble().coerceAtLeast(1.0)
                val sceneH = size.height.toDouble().coerceAtLeast(1.0)
                awaitPointerEventScope {
                    var current = mutableListOf<RawPoint>()
                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes.filter { it.pressed || it.previousPressed }
                        if (changes.isEmpty()) continue
                        val first = changes.first()
                        val second = changes.getOrNull(1)
                        current += RawPoint(
                            atMs = first.uptimeMillis,
                            x = first.position.x / sceneW * 1000,
                            y = first.position.y / sceneH * 1000,
                            x2 = second?.let { it.position.x / sceneW * 1000 },
                            y2 = second?.let { it.position.y / sceneH * 1000 },
                            pressure = first.pressure.toDouble().coerceIn(0.1, 1.0),
                            contactPx = maxOf(first.size.width, first.size.height)
                                .toDouble().coerceIn(1.0, 40.0),
                        )
                        val anyPressed = event.changes.any { it.pressed }
                        if (!anyPressed && event.type == PointerEventType.Release ||
                            !anyPressed && current.isNotEmpty() &&
                            event.changes.none { it.pressed }
                        ) {
                            if (current.size >= 2) {
                                val stroke = Stroke(current.toList())
                                val result = judge(gesture, variant, strokes, stroke)
                                when (result) {
                                    is Judge.Valid -> {
                                        strokes.clear()
                                        feedback = "Counted. ${minOf(count + 1, 10)}/10"
                                        attempt++
                                        onSample(result.sample)
                                    }
                                    is Judge.Waiting -> feedback = result.hint
                                    is Judge.Invalid -> {
                                        strokes.clear()
                                        feedback = result.hint
                                        attempt++
                                    }
                                }
                            }
                            current = mutableListOf()
                        }
                    }
                }
            },
    ) {
        SceneArt(gesture, variant, maxWidth, maxHeight)
    }
    Text(
        "No timer, no score. Just use your hand the usual way.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SceneArt(
    gesture: TouchGesture,
    variant: Int,
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
) {
    fun x(frac: Double) = maxWidth * (frac / 1000).toFloat()
    fun y(frac: Double) = maxHeight * (frac / 1000).toFloat()
    when (gesture) {
        TouchGesture.TAP, TouchGesture.LONG_PRESS -> {
            val target = if (gesture == TouchGesture.TAP) TAP_TARGETS[variant] else LONG_TARGETS[variant]
            // A little fake page context behind the target.
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Video title goes here", style = MaterialTheme.typography.titleMedium)
                Text("Channel name · 12K views", style = MaterialTheme.typography.bodySmall)
                Text("Comment text …", style = MaterialTheme.typography.bodySmall)
                Text("Comment text …", style = MaterialTheme.typography.bodySmall)
            }
            Box(
                Modifier.offset(x(target.cx - target.w / 2), y(target.cy - target.h / 2))
                    .size(x(target.w), y(target.h))
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    target.label,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        TouchGesture.DOUBLE_TAP -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (variant in 3..5) "🖼" else "▶",
                    style = MaterialTheme.typography.displayLarge,
                )
            }
            Column(
                Modifier.align(Alignment.BottomStart).padding(20.dp),
            ) {
                Text("@channel", fontWeight = FontWeight.SemiBold)
                Text("Video caption text …", style = MaterialTheme.typography.bodySmall)
            }
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("♥", style = MaterialTheme.typography.titleLarge)
                Text("12.4K", style = MaterialTheme.typography.bodySmall)
            }
        }
        TouchGesture.SWIPE -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("▶", style = MaterialTheme.typography.displayLarge)
            }
            val (_, dx, dy) = SWIPE_VARIANTS[variant]
            val arrow = when {
                dy < 0 -> "↑"
                dy > 0 -> "↓"
                dx < 0 -> "←"
                else -> "→"
            }
            Text(
                arrow,
                style = MaterialTheme.typography.displayMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            )
        }
        TouchGesture.SCROLL -> {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Feed", style = MaterialTheme.typography.titleMedium)
                repeat(5) { i ->
                    Box(
                        Modifier.fillMaxWidth().height(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(12.dp),
                    ) {
                        Text(
                            if (i == 4) "★ Starred post" else "Post title ${i + 1}\nText text text …",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        TouchGesture.DRAG -> {
            val (_, start, zone) = DRAG_VARIANTS[variant]
            Box(
                Modifier.offset(x(zone.cx - zone.w / 2), y(zone.cy - zone.h / 2))
                    .size(x(zone.w), y(zone.h))
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(zone.label, style = MaterialTheme.typography.bodySmall) }
            Box(
                Modifier.offset(x(start.first) - 28.dp, y(start.second) - 28.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) { Text("●", color = MaterialTheme.colorScheme.onPrimary) }
        }
        TouchGesture.PINCH -> {
            Box(
                Modifier.fillMaxSize().padding(28.dp)
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🗺", style = MaterialTheme.typography.displayLarge)
                    Text(
                        if (variant in listOf(2, 3, 6)) "Zoom out to the frame" else "Zoom in on the detail",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

// ---------- judging ----------

private sealed interface Judge {
    data class Valid(val sample: TouchSample) : Judge
    data class Waiting(val hint: String) : Judge
    data class Invalid(val hint: String) : Judge
}

private fun sampleOf(
    gesture: TouchGesture,
    strokes: List<Stroke>,
    deviationX: Double = 0.0,
    deviationY: Double = 0.0,
    intervalMs: Long = 0,
): TouchSample {
    val all = strokes.flatMap { it.points }
    val start = all.first().atMs
    val duration = (all.last().atMs - start).coerceAtLeast(1)
    val step = maxOf(1, all.size / 60)
    val path = all.filterIndexed { i, _ -> i % step == 0 || i == all.lastIndex }.map { p ->
        TouchPathPoint(
            t = ((p.atMs - start).toDouble() / duration).coerceIn(0.0, 1.0),
            x = p.x, y = p.y, x2 = p.x2, y2 = p.y2,
        )
    }
    return TouchSample(
        gesture = gesture,
        recordedAtMs = System.currentTimeMillis(),
        durationMs = duration,
        pressure = all.map { it.pressure }.average().coerceIn(0.1, 1.0),
        contactPx = all.map { it.contactPx }.average().coerceIn(1.0, 40.0),
        deviationX = deviationX,
        deviationY = deviationY,
        intervalMs = intervalMs,
        path = path,
    )
}

private fun judge(
    gesture: TouchGesture,
    variant: Int,
    pending: MutableList<Stroke>,
    stroke: Stroke,
): Judge = when (gesture) {
    TouchGesture.TAP -> {
        val target = TAP_TARGETS[variant]
        when {
            stroke.durationMs > 400 -> Judge.Invalid("That was a hold. Tap quickly.")
            stroke.maxTravel > 60 -> Judge.Invalid("That slid away. Tap in one spot.")
            !target.contains(stroke.start.x, stroke.start.y) ->
                Judge.Invalid("Tap \"${target.label}\".")
            else -> Judge.Valid(
                sampleOf(
                    gesture, listOf(stroke),
                    deviationX = stroke.start.x - target.cx,
                    deviationY = stroke.start.y - target.cy,
                ),
            )
        }
    }
    TouchGesture.DOUBLE_TAP -> {
        if (stroke.maxTravel > 80) {
            pending.clear()
            Judge.Invalid("Double-tap in one spot to like.")
        } else if (pending.isEmpty()) {
            pending += stroke
            Judge.Waiting("Once more, quickly — double-tap.")
        } else {
            val first = pending.first()
            val gap = stroke.downAt - first.upAt
            val near = hypot(stroke.start.x - first.start.x, stroke.start.y - first.start.y) < 160
            pending.clear()
            when {
                gap > 450 -> Judge.Invalid("A little faster — double-tap.")
                !near -> Judge.Invalid("Double-tap in the same spot.")
                else -> Judge.Valid(
                    sampleOf(gesture, listOf(first, stroke), intervalMs = gap.coerceAtLeast(0)),
                )
            }
        }
    }
    TouchGesture.LONG_PRESS -> {
        val target = LONG_TARGETS[variant]
        when {
            !target.contains(stroke.start.x, stroke.start.y) ->
                Judge.Invalid("Press and hold \"${target.label}\".")
            stroke.maxTravel > 70 -> Judge.Invalid("Keep your finger still while holding.")
            stroke.durationMs < 500 -> Judge.Invalid("Hold a little longer.")
            else -> Judge.Valid(
                sampleOf(
                    gesture, listOf(stroke),
                    deviationX = stroke.start.x - target.cx,
                    deviationY = stroke.start.y - target.cy,
                ),
            )
        }
    }
    TouchGesture.SWIPE -> {
        val (_, dxSign, dySign) = SWIPE_VARIANTS[variant]
        val dx = stroke.end.x - stroke.start.x
        val dy = stroke.end.y - stroke.start.y
        val along = dx * dxSign + dy * dySign
        val across = abs(dx * dySign - dy * dxSign)
        when {
            stroke.travel < 180 -> Judge.Invalid("Swipe a bit further.")
            along < stroke.travel * 0.6 || across > along ->
                Judge.Invalid("Swipe in the direction shown.")
            stroke.durationMs > 800 -> Judge.Invalid("That was a drag. Swipe quicker and let go.")
            else -> Judge.Valid(sampleOf(gesture, listOf(stroke)))
        }
    }
    TouchGesture.SCROLL -> {
        val (_, direction, amount) = SCROLL_VARIANTS[variant]
        // Content direction -> finger direction is opposite.
        val finger = when (direction) {
            "up" -> 0 to 1
            "down" -> 0 to -1
            "left" -> 1 to 0
            else -> -1 to 0
        }
        val along = (stroke.end.x - stroke.start.x) * finger.first +
            (stroke.end.y - stroke.start.y) * finger.second
        if (along < 60) {
            Judge.Invalid("Scroll the other way — content moves $direction.")
        } else {
            pending += stroke
            val total = pending.sumOf { s ->
                (s.end.x - s.start.x) * finger.first + (s.end.y - s.start.y) * finger.second
            }
            val needed = amount * 450
            if (total < needed) {
                Judge.Waiting("Keep scrolling…")
            } else {
                val gaps = pending.zipWithNext { a, b -> b.downAt - a.upAt }
                    .filter { it in 0..5_000 }
                val sample = sampleOf(
                    gesture, pending.toList(),
                    intervalMs = if (gaps.isEmpty()) 0 else gaps.sorted()[gaps.size / 2],
                )
                pending.clear()
                Judge.Valid(sample)
            }
        }
    }
    TouchGesture.DRAG -> {
        val (_, start, zone) = DRAG_VARIANTS[variant]
        val nearStart = hypot(stroke.start.x - start.first, stroke.start.y - start.second) < 220
        when {
            !nearStart -> Judge.Invalid("Start on the round handle.")
            !zone.contains(stroke.end.x, stroke.end.y) ->
                Judge.Invalid("Drag it into the outlined area, then let go.")
            stroke.durationMs < 180 && stroke.travel > 200 ->
                Judge.Invalid("That was a swipe. Drag with control and let go at the mark.")
            else -> Judge.Valid(
                sampleOf(
                    gesture, listOf(stroke),
                    deviationX = stroke.start.x - start.first,
                    deviationY = stroke.start.y - start.second,
                ),
            )
        }
    }
    TouchGesture.PINCH -> {
        val twoFinger = stroke.points.filter { it.x2 != null && it.y2 != null }
        if (twoFinger.size < 3) {
            Judge.Invalid("Use two fingers.")
        } else {
            fun gap(p: RawPoint) = hypot(p.x2!! - p.x, p.y2!! - p.y)
            val ratio = gap(twoFinger.last()) / gap(twoFinger.first()).coerceAtLeast(1.0)
            val zoomOut = variant in listOf(2, 3, 6)
            when {
                zoomOut && ratio > 0.78 -> Judge.Invalid("Pinch in further to zoom out.")
                !zoomOut && ratio < 1.3 -> Judge.Invalid("Spread your fingers further to zoom in.")
                else -> Judge.Valid(sampleOf(gesture, listOf(stroke)))
            }
        }
    }
}
