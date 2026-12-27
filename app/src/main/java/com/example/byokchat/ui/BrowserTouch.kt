package com.example.byokchat.ui

import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

internal fun Modifier.swipeToDismissHeadsUp(
    key: Any?,
    onDismiss: () -> Unit,
): Modifier {
    var offsetX by remember(key) { mutableFloatStateOf(0f) }
    val dismiss = rememberUpdatedState(onDismiss)
    return this
        .offset { IntOffset(offsetX.roundToInt(), 0) }
        .pointerInput(key) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    if (abs(offsetX) > 120f) dismiss.value() else offsetX = 0f
                },
                onDragCancel = { offsetX = 0f },
            ) { change, dragAmount ->
                change.consume()
                offsetX += dragAmount
            }
        }
}

internal fun browserToast(context: Context, msg: String) {
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

internal fun dispatchTouch(view: WebView, action: Int, downTime: Long, eventTime: Long, pos: Offset) {
    val ev = MotionEvent.obtain(downTime, eventTime, action, pos.x, pos.y, 0)
    try {
        view.dispatchTouchEvent(ev)
    } finally {
        ev.recycle()
    }
}

internal fun dispatchTouchMulti(
    view: WebView,
    action: Int,
    downTime: Long,
    eventTime: Long,
    pointers: List<Pair<Int, Offset>>,
) {
    if (pointers.isEmpty()) return
    val properties = pointers.map { (id, _) ->
        MotionEvent.PointerProperties().apply {
            this.id = id
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }.toTypedArray()
    val coords = pointers.map { (_, pos) ->
        MotionEvent.PointerCoords().apply {
            x = pos.x
            y = pos.y
            pressure = 1f
            size = 1f
        }
    }.toTypedArray()
    val ev = MotionEvent.obtain(
        downTime, eventTime, action, pointers.size,
        properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0,
    )
    try {
        view.dispatchTouchEvent(ev)
    } finally {
        ev.recycle()
    }
}

@Composable

@Composable
internal fun Modifier.browserSwipe(
    enabled: Boolean,
    onSwipe: (BrowserSwipe) -> Unit,
): Modifier {
    val callback by rememberUpdatedState(onSwipe)
    return this.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val thresholdPx = BrowserGestures.THRESHOLD_DP.dp.toPx()
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.changedToDown() }
                    ?: continue
                var fired = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: break
                    if (fired) {
                        event.changes.forEach { it.consume() }
                        if (!change.pressed) break
                        continue
                    }
                    if (!change.pressed) break
                    val swipe = BrowserGestures.classify(
                        change.position.x - down.position.x,
                        change.position.y - down.position.y,
                        thresholdPx,
                    )
                    if (swipe != null) {
                        fired = true
                        event.changes.forEach { it.consume() }
                        callback(swipe)
                    }
                }
            }
        }
    }
}
