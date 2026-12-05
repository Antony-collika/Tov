package com.example.byokchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.example.byokchat.ui.theme.TovShapes
import com.example.byokchat.ui.theme.userBubbleBrush
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Main's inbox for a session, opened by tapping Main's avatar on the
 * chat screen (20/11/2026). The full exchange between Main and every
 * sub, in time order across the whole session: Main's briefs (full
 * text, with the recipient — "Main tới Bob" — so in one inbox it is
 * clear who Main is talking to) and each sub's messages to Main plus
 * final reports, as plain bubbles. A peer's brief (Bob→Danny,
 * Danny→Bob) is NOT here: it is neither Main's words nor addressed
 * to Main — it lives in the per-sub screens. The messages the subs
 * sent to the user are NOT here either — they already live on the
 * main chat screen. There is no per-turn split, no turn marker. The
 * title is just "Main". Main's own bubbles sit on the right, every
 * sub's on the left, under that sub's name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainConversationScreen(
    conversationId: String,
    onBack: () -> Unit,
) {
    val container = LocalContext.current.container
    val theme by container.settings.themeMode.collectAsState()
    var items by remember { mutableStateOf<List<SubConversationItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(conversationId) {
        val built = withContext(Dispatchers.IO) {
            val runs = container.db.subRuns().getAll(conversationId)
            buildMainConversation(runs)
        }
        items = built
        loaded = true
    }
    // Ocean (Duy 02/12/2026): the chat waves behind the whole screen, like
    // the main chat screen — the Box carries the scheme background so the
    // transparent parts of the art show pale blue, not the white window.
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ChatBackground(theme, isEmpty = loaded && items.isEmpty())
        Scaffold(
            containerColor = if (theme == ThemeMode.LIGHT || theme == ThemeMode.DARK || theme == ThemeMode.OCEAN || theme == ThemeMode.FOREST || theme == ThemeMode.EMBER) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    title = { Text("Main") },
                )
            },
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                // Đáy cuộn (03/12/2026): khoảng trống NẰM TRONG khung cuộn,
                // như màn Members — tin cuối nằm hẳn trên dải đáy.
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(items, key = { it.key }) { item ->
                    val isMine = item.senderId == MAIN_SENDER_ID
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
                    ) {
                        Column(
                            Modifier.widthIn(max = 340.dp),
                            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                        ) {
                            Text(
                                if (isMine && item.toName != null) "Main tới ${item.toName}" else item.senderName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // Own bubbles: diagonal gradient from the theme
                            // tokens (spec §1.8, D5), never a flat fill.
                            if (isMine) {
                                Box(
                                    Modifier.clip(TovShapes.bubbleMine)
                                        .background(userBubbleBrush(), TovShapes.bubbleMine),
                                ) {
                                    MarkdownBody(
                                        item.text,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        highlight = null,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            } else {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = TovShapes.bubbleTheirs,
                                ) {
                                    MarkdownBody(
                                        item.text,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        highlight = null,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (loaded && items.isEmpty()) {
                    item {
                        Text(
                            "Nothing between Main and the subs in this chat yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
