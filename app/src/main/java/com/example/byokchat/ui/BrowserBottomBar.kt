package com.example.byokchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.byokchat.ui.theme.TovColors
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.BrowserBottomBar(
    onOpenChat: () -> Unit,
    activeTab: com.example.byokchat.browser.TabInfo?,
    agentDriving: Boolean,
    showMenuSheetState: MutableState<Boolean>,
    showBriefSheetState: MutableState<Boolean>,
    showHistorySheetState: MutableState<Boolean>,
    goBack: () -> Unit,
    goForward: () -> Unit,
) {
    var showMenuSheet by showMenuSheetState
    var showBriefSheet by showBriefSheetState
    var showHistorySheet by showHistorySheetState
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .height(52.dp)
                .browserSwipe(enabled = true) { swipe ->
                    if (swipe == BrowserSwipe.RIGHT) onOpenChat()
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(48.dp).combinedClickable(
                        onClick = { goBack() },
                        onLongClick = { showHistorySheet = true },
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Previous page. Long press for history",
                        modifier = Modifier.size(26.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                            .copy(
                                alpha = if (activeTab?.canGoBack == true) {
                                    1f
                                } else {
                                    0.35f
                                },
                            ),
                    )
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(onClick = { goForward() }) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Next page",
                        modifier = Modifier.size(26.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                            .copy(
                                alpha = if (activeTab?.canGoForward == true) {
                                    1f
                                } else {
                                    0.35f
                                },
                            ),
                    )
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(width = 52.dp, height = 36.dp)
                        .clickable { showBriefSheet = true },
                ) {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.EditNote,
                            contentDescription = "Brief for Main",
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(onClick = onOpenChat) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Back to chat",
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Box(
                Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Box {
                    IconButton(onClick = { showMenuSheet = !showMenuSheet }) {
                        Icon(
                            Icons.Default.Menu,
                            contentDescription = "Browser menu",
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    if (agentDriving) {
                        Box(
                            Modifier.size(10.dp)
                                .align(Alignment.TopEnd)
                                .background(
                                    TovColors.StatusAvailable,
                                    CircleShape,
                                ),
                        )
                    }
                }
            }
        }
    }
}
