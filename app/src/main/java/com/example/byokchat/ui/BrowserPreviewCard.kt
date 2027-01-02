package com.example.byokchat.ui

import android.graphics.BitmapFactory
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.byokchat.browser.BrowserSession
import com.example.byokchat.browser.attachAgentPreview
import com.example.byokchat.browser.detachAgentPreview
import com.example.byokchat.ui.theme.TovColors
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.delay

internal val BROWSER_PREVIEW_HEIGHT = 360.dp

internal enum class BrowserPreviewStatus { WORKING, DONE, STOPPED }

internal data class BrowserPreviewState(
    val turnId: String,
    val tabId: String,
    val url: String,
    val progress: Int,
    val loading: Boolean,
    val status: BrowserPreviewStatus,
    val finalBytes: ByteArray? = null,
)

internal fun browserPreviewTurnActive(
    generating: Boolean,
    subAgentsRunning: Boolean,
    browserTaskActive: Boolean,
): Boolean = generating || subAgentsRunning || browserTaskActive

internal fun browserPreviewFinalStatus(stopRequested: Boolean): BrowserPreviewStatus =
    if (stopRequested) BrowserPreviewStatus.STOPPED else BrowserPreviewStatus.DONE

internal fun browserPreviewStatusLabel(status: BrowserPreviewStatus): String =
    when (status) {
        BrowserPreviewStatus.WORKING -> "LIVE"
        BrowserPreviewStatus.DONE -> "DONE"
        BrowserPreviewStatus.STOPPED -> "Stopped"
    }

@Composable
internal fun BrowserPreviewCard(
    session: BrowserSession,
    state: BrowserPreviewState,
    liveEnabled: Boolean = true,
    onExpand: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val overlaysHidden by session.pageOverlaysHiddenForScreenshot.collectAsState()
    val bitmap = remember(state.finalBytes) {
        state.finalBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when (state.status) {
                                BrowserPreviewStatus.DONE -> TovColors.SemanticSuccess
                                BrowserPreviewStatus.STOPPED,
                                BrowserPreviewStatus.WORKING -> TovColors.SemanticError
                            },
                        ),
                    )
                    Text(
                        browserPreviewStatusLabel(state.status),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = when (state.status) {
                            BrowserPreviewStatus.DONE -> TovColors.SemanticSuccess
                            BrowserPreviewStatus.STOPPED,
                            BrowserPreviewStatus.WORKING -> TovColors.SemanticError
                        },
                    )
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
            if (state.status == BrowserPreviewStatus.WORKING) {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .background(colors.surfaceContainerLow),
                ) {
                    key(state.tabId) {
                        var frameReady by remember { mutableStateOf(false) }
                        val attachListener = remember {
                            mutableStateOf<Pair<WebView, View.OnAttachStateChangeListener>?>(null)
                        }
                        AndroidView(
                            factory = { factoryContext ->
                                FrameLayout(factoryContext).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    clipChildren = true
                                    clipToPadding = true
                                    val host = this
                                    val wv = if (liveEnabled) {
                                        session.attachAgentPreview(
                                            host,
                                            state.tabId,
                                        ) { frameReady = true }
                                    } else {
                                        null
                                    }
                                    if (wv != null) {
                                        val listener =
                                            object : View.OnAttachStateChangeListener {
                                                override fun onViewAttachedToWindow(v: View) {
                                                    if (wv.parent === host) {
                                                        session.attachAgentPreview(
                                                            host,
                                                            state.tabId,
                                                        ) { frameReady = true }
                                                    }
                                                }

                                                override fun onViewDetachedFromWindow(v: View) {
                                                    frameReady = false
                                                }
                                            }
                                        wv.addOnAttachStateChangeListener(listener)
                                        attachListener.value = wv to listener
                                    }
                                }
                            },
                            update = { host ->
                                if (liveEnabled && host.childCount == 0) {
                                    session.attachAgentPreview(host, state.tabId) {
                                        frameReady = true
                                    }
                                }
                            },
                            onRelease = { host ->
                                attachListener.value?.let { (wv, listener) ->
                                    wv.removeOnAttachStateChangeListener(listener)
                                }
                                attachListener.value = null
                                session.detachAgentPreview(host, state.tabId)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (!frameReady && !overlaysHidden) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(colors.surfaceContainerLow),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                            }
                        }
                        Box(
                            Modifier.fillMaxSize().pointerInput(state.tabId) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(
                                            PointerEventPass.Initial,
                                        )
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            },
                        )
                    }
                }
            } else if (bitmap != null) {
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
