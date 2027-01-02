package com.example.byokchat.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.ui.theme.TovColors
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.delay

internal val BROWSER_PREVIEW_HEIGHT = 360.dp

internal enum class BrowserPreviewStatus { WORKING, DONE, STOPPED }

internal data class BrowserPreviewState(
    val turnId: String,
    val bytes: ByteArray,
    val url: String,
    val progress: Int,
    val loading: Boolean,
    val status: BrowserPreviewStatus,
)

internal fun browserPreviewTurnActive(
    generating: Boolean,
    subAgentsRunning: Boolean,
    browserTaskActive: Boolean,
): Boolean = generating || subAgentsRunning || browserTaskActive

internal fun browserPreviewFinalStatus(stopRequested: Boolean): BrowserPreviewStatus =
    if (stopRequested) BrowserPreviewStatus.STOPPED else BrowserPreviewStatus.DONE

@Composable
internal fun BrowserPreviewCard(
    state: BrowserPreviewState,
    onExpand: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bitmap = remember(state.bytes) {
        BitmapFactory.decodeByteArray(state.bytes, 0, state.bytes.size)
    }
    var tick by remember { mutableIntStateOf(AgentStatus.tickAt(System.currentTimeMillis())) }
    LaunchedEffect(state.status) {
        while (state.status == BrowserPreviewStatus.WORKING) {
            delay(AgentStatus.ROTATION_MS)
            tick = AgentStatus.tickAt(System.currentTimeMillis())
        }
    }
    Surface(
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = TovShapes.large,
        modifier = Modifier.fillMaxWidth().height(BROWSER_PREVIEW_HEIGHT),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TovLineIconView(TovLineIcon.Globe, null, colors.primary, Modifier.size(20.dp))
                Surface(
                    color = colors.surfaceContainerHigh,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        previewAddress(state.url),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                when (state.status) {
                    BrowserPreviewStatus.DONE -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier.size(8.dp).clip(CircleShape)
                                .background(TovColors.SemanticSuccess),
                        )
                        Text(
                            "DONE",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TovColors.SemanticSuccess,
                        )
                    }
                    BrowserPreviewStatus.STOPPED -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier.size(8.dp).clip(CircleShape)
                                .background(TovColors.SemanticError),
                        )
                        Text(
                            "Stopped",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TovColors.SemanticError,
                        )
                    }
                    BrowserPreviewStatus.WORKING -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Default.PhotoCamera,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            "SNAPSHOT",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.primary,
                        )
                    }
                }
                IconButton(onClick = onExpand, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.OpenInFull,
                        contentDescription = "Open in browser",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            if (state.status == BrowserPreviewStatus.WORKING && state.loading && state.progress in 1..99) {
                LinearProgressIndicator(
                    progress = { state.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHigh,
                )
            } else {
                HorizontalDivider(color = colors.primary, thickness = 3.dp)
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Browser preview",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            } else {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .background(colors.surfaceContainerLow),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            when (state.status) {
                BrowserPreviewStatus.DONE -> Box(
                    Modifier.fillMaxWidth().height(52.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        "Done — tap expand to open this page in the browser",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BrowserPreviewStatus.STOPPED -> Box(
                    Modifier.fillMaxWidth().height(52.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        "Stopped — tap expand to open this page in the browser",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BrowserPreviewStatus.WORKING -> Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        AgentStatus.wordAt(AgentStatusMode.WORKING_WEB, tick),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onStop) {
                        Text(
                            "Stop",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = TovColors.SemanticError,
                        )
                    }
                    Spacer(Modifier.width(72.dp))
                }
            }
        }
    }
}

private fun previewAddress(url: String): String {
    val withoutScheme = url.substringAfter("://", url)
    return withoutScheme.removePrefix("www.").trimEnd('/')
}
