package com.example.byokchat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.container
import com.example.byokchat.ui.theme.TovColors
import kotlinx.coroutines.delay

/** Topbar globe states approved by Duy (mockup-globe-browser-states). */
enum class BrowserGlobeState { IDLE, BROWSING, WAITING, DONE }

const val GLOBE_DONE_MS = 2_500L

/** Pure state mapping, unit-tested. Waiting wins over browsing; done only briefly after a normal finish. */
internal fun browserGlobeState(
    taskActive: Boolean,
    ownership: BrowserOwnership,
    waiting: Boolean,
    lastFinishedAt: Long?,
    now: Long,
): BrowserGlobeState = when {
    waiting -> BrowserGlobeState.WAITING
    taskActive && (ownership == BrowserOwnership.AgentDriving ||
        ownership == BrowserOwnership.CheckingChanges) -> BrowserGlobeState.BROWSING
    lastFinishedAt != null && now - lastFinishedAt in 0..GLOBE_DONE_MS ->
        BrowserGlobeState.DONE
    else -> BrowserGlobeState.IDLE
}

/**
 * Standard globe icon with a status ring/badge. The globe itself is
 * never redrawn and no animation library is added: only a geometric
 * arc around it rotates while the agent browses.
 */
@Composable
fun BrowserGlobeIcon() {
    val session = LocalContext.current.container.browserSession
    val taskActive by session.taskActive.collectAsState()
    val ownership by session.ownership.collectAsState()
    val waiting by session.waitingForUser.collectAsState()
    val lastFinishedAt by session.lastTaskFinishedAt.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lastFinishedAt) {
        now = System.currentTimeMillis()
        if (lastFinishedAt != null) {
            delay(GLOBE_DONE_MS + 50)
            now = System.currentTimeMillis()
        }
    }
    val state = browserGlobeState(
        taskActive = taskActive,
        ownership = ownership,
        waiting = waiting != null,
        lastFinishedAt = lastFinishedAt,
        now = now,
    )
    val idleColor = LocalContentColor.current
    val ringColor = when (state) {
        BrowserGlobeState.IDLE -> Color.Transparent
        BrowserGlobeState.BROWSING -> TovColors.SemanticInfo
        BrowserGlobeState.WAITING -> TovColors.SemanticWarning
        BrowserGlobeState.DONE -> TovColors.SemanticSuccess
    }
    val globeColor = if (state == BrowserGlobeState.IDLE) idleColor else ringColor
    // Animate only while browsing; idle/waiting/done stay still.
    var angle by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(state) {
        if (state == BrowserGlobeState.BROWSING) {
            val start = System.currentTimeMillis()
            while (true) {
                angle = ((System.currentTimeMillis() - start) % 1_200L) / 1_200f * 360f
                delay(16)
            }
        } else {
            angle = 0f
        }
    }
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        if (state != BrowserGlobeState.IDLE) {
            Canvas(Modifier.size(32.dp)) {
                val stroke = 2.5.dp.toPx()
                val inset = stroke / 2
                val arcSize = Size(size.width - stroke, size.height - stroke)
                if (state == BrowserGlobeState.BROWSING) {
                    drawArc(
                        color = ringColor.copy(alpha = 0.25f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = angle - 90f,
                        sweepAngle = 270f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                } else {
                    drawArc(
                        color = ringColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke),
                    )
                }
            }
        }
        Icon(
            Icons.Default.Public,
            contentDescription = when (state) {
                BrowserGlobeState.IDLE -> "Browser"
                BrowserGlobeState.BROWSING -> "Browser, agent is browsing"
                BrowserGlobeState.WAITING -> "Browser, waiting for your approval"
                BrowserGlobeState.DONE -> "Browser, agent just finished"
            },
            tint = globeColor,
            modifier = Modifier.size(24.dp),
        )
        when (state) {
            BrowserGlobeState.WAITING -> Box(
                Modifier.size(14.dp).align(Alignment.TopEnd)
                    .background(TovColors.SemanticError, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "!",
                    color = MaterialTheme.colorScheme.onError,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            BrowserGlobeState.DONE -> Box(
                Modifier.size(14.dp).align(Alignment.TopEnd)
                    .background(TovColors.SemanticSuccess, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = TovColors.OnAvatarColor,
                    modifier = Modifier.size(10.dp),
                )
            }
            else -> Unit
        }
    }
}
