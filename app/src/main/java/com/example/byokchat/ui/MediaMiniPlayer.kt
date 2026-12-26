package com.example.byokchat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.example.byokchat.AppContainer
import com.example.byokchat.media.MediaState
import com.example.byokchat.media.formatMediaTime
import com.example.byokchat.ui.theme.TovColors

private val GradientStart = TovColors.PlayerGradientLight
private val GradientMid = TovColors.PlayerGradientMid
private val GradientEnd = TovColors.PlayerGradientDark
private val SliderTrackUnplayed = TovColors.PlayerTrackUnplayed
private val SliderThumb = TovColors.PlayerThumb

@Composable
fun MediaMiniPlayerHost(container: AppContainer, modifier: Modifier = Modifier) {
    val mediaState by container.media.state.collectAsState()
    if (!mediaState.visible) return
    MediaMiniPlayerBar(
        state = mediaState,
        onPrevious = { container.media.previous() },
        onToggle = { container.media.toggle() },
        onNext = { container.media.next() },
        onSeek = { container.media.seekTo(it) },
        onClose = { container.media.stop() },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaMiniPlayerBar(
    state: MediaState,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragPosition by remember { mutableFloatStateOf(-1f) }
    val position = if (dragPosition >= 0f) dragPosition.toInt() else state.positionMs
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous track")
            }
            IconButton(onClick = onToggle, enabled = !state.buffering) {
                if (state.buffering) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else if (state.playing) {
                    Icon(Icons.Filled.Pause, contentDescription = "Pause")
                } else {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play")
                }
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next track")
            }
            Text(
                text = "${formatMediaTime(position)} / ${formatMediaTime(state.durationMs)}",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.widthIn(min = 76.dp),
            )
            Slider(
                value = position.toFloat(),
                onValueChange = { dragPosition = it },
                onValueChangeFinished = {
                    if (dragPosition >= 0f) {
                        onSeek(dragPosition.toInt())
                        dragPosition = -1f
                    }
                },
                valueRange = 0f..state.durationMs.toFloat().coerceAtLeast(1f),
                modifier = Modifier.weight(1f),
                thumb = {
                    Box(
                        Modifier
                            .size(20.dp)
                            .background(SliderThumb, CircleShape)
                            .border(2.dp, TovColors.RingWhite, CircleShape)
                    )
                },
                track = { sliderState ->
                    val range = sliderState.valueRange
                    val fraction = if (range.endInclusive > range.start) {
                        ((sliderState.value - range.start) /
                            (range.endInclusive - range.start)).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                        drawRoundRect(
                            color = SliderTrackUnplayed,
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                        val thumbRadiusPx = 10.dp.toPx()
                        val centerX = thumbRadiusPx + fraction * (size.width - thumbRadiusPx * 2)
                        if (centerX > 0f) {
                            drawRoundRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(GradientStart, GradientMid, GradientEnd),
                                    startX = 0f,
                                    endX = centerX,
                                ),
                                size = Size(centerX, size.height),
                                cornerRadius = CornerRadius(size.height / 2),
                            )
                        }
                    }
                },
            )
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Stop music")
            }
        }
    }
}
