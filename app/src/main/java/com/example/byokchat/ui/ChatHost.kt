package com.example.byokchat.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import kotlinx.coroutines.launch

/**
 * Home screen: the chat, with the conversation list in a drawer.
 * - Swipe right (or tap the menu icon) opens the drawer.
 * - Swipe left opens the browser (Duy, 22/12/2026).
 * - Back on the chat opens the drawer; Back again while it was opened that way leaves the app.
 * - Conversations (including branches) are all equal: switching just shows another one, there is no back stack of chats.
 */
@Composable
fun ChatHost(
    conversationId: String,
    focusMessageId: String?,
    initialQuery: String?,
    branchFrom: String?,
    openNonce: Int,
    onOpenChat: (id: String, branchFrom: String?) -> Unit,
    onOpenSearchResult: (conversationId: String, messageId: String?, query: String?) -> Unit,
    onNewChat: () -> Unit,
    onBranchNoticeShown: () -> Unit,
    onSettings: () -> Unit,
    onOnboarding: () -> Unit,
    onProvider: (String?) -> Unit,
    onInspector: () -> Unit,
    onRequestLog: () -> Unit,
    onPanel: () -> Unit,
    /** Opens the Messages screen (chat history) for this chat. */
    onOpenMessages: () -> Unit,
    /** Opens the Members screen for this chat. */
    onOpenMembers: () -> Unit,
    /** Opens the Main↔sub conversation for a whole session (tapping a sub's avatar on the chat screen). */
    onOpenSubConversation: (agentId: String) -> Unit,
    /** Opens Main's inbox for a whole session (tapping Main's avatar on the chat screen). */
    onOpenMainConversation: () -> Unit,
    onOpenStorage: () -> Unit,
    /** Opens the browser screen for this chat. */
    onOpenBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.container
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var openedByBack by remember { mutableStateOf(false) }
    val drawerOpen = drawerState.currentValue == DrawerValue.Open

    // Hide the keyboard whenever the drawer opens
    LaunchedEffect(drawerOpen) {
        if (drawerOpen) {
            keyboard?.hide()
            focus.clearFocus()
        } else {
            openedByBack = false
        }
    }

    // Registered before the content so that handlers inside the chat (e.g. closing in-chat search) win.
    BackHandler(enabled = !drawerOpen) {
        openedByBack = true
        scope.launch { drawerState.open() }
    }
    BackHandler(enabled = drawerOpen) {
        if (openedByBack) (context as? Activity)?.finish() else scope.launch { drawerState.close() }
    }

    fun closeDrawer() = scope.launch { drawerState.close() }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            // The drawer is 90% of the screen width (the chat screen peeks out
            // behind it). Its container follows the theme (surfaceContainerLow),
            // so it stays readable in both Light and Dark.
            ModalDrawerSheet(
                modifier = Modifier.fillMaxWidth(0.9f),
                drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                drawerTonalElevation = 0.dp,
            ) {
                ConversationDrawerContent(
                    isOpen = drawerOpen,
                    currentId = conversationId,
                    onSelect = { id ->
                        closeDrawer()
                        if (id != conversationId) onOpenChat(id, null)
                    },
                    onNewChat = {
                        closeDrawer()
                        scope.launch {
                            // Already on an empty chat: nothing to create.
                            val empty = container.db.messages().maxSeq(conversationId) == null
                            if (!empty) onNewChat()
                        }
                    },
                    onDeleted = { id -> if (id == conversationId) onNewChat() },
                    onOpenResult = { cid, mid, q ->
                        closeDrawer()
                        onOpenSearchResult(cid, mid, q)
                    },
                    onSettings = { closeDrawer(); onSettings() },
                )
            }
        },
    ) {
        // key(): every conversation (and every "open from search") gets its own fresh screen state (search, editing, scroll position...)
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize().chatSwipeLeftToBrowser(
                enabled = !drawerOpen,
                onSwipeLeft = onOpenBrowser,
            ),
        ) {
        key(conversationId, openNonce) {
            ChatScreen(
                conversationId = conversationId,
                focusMessageId = focusMessageId,
                initialQuery = initialQuery,
                branchFrom = branchFrom,
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenSettings = onSettings,
                onOpenBranch = { id -> onOpenChat(id, conversationId) },
                onOpenOriginal = { id -> onOpenChat(id, null) },
                onBranchNoticeShown = onBranchNoticeShown,
                onOnboarding = onOnboarding,
                onOpenProvider = onProvider,
                onNewChat = onNewChat,
                onOpenInspector = onInspector,
                onOpenMessages = onOpenMessages,
                onOpenMembers = onOpenMembers,
                onOpenSubConversation = onOpenSubConversation,
                onOpenMainConversation = onOpenMainConversation,
                onOpenRequestLog = onRequestLog,
                onOpenRequestPanel = onPanel,
                onOpenStorage = onOpenStorage,
                onOpenBrowser = onOpenBrowser,
            )
        }
        }
    }
}

/**
 * Swipe left anywhere on the chat opens the browser. It only watches
 * in the Initial pass and consumes nothing until a clear, mostly
 * horizontal leftward swipe crosses the threshold, so taps, vertical
 * scrolling and the drawer's own swipe-right keep working. A swipe
 * starting at the left edge is left to the drawer gesture.
 */
@androidx.compose.runtime.Composable
private fun Modifier.chatSwipeLeftToBrowser(
    enabled: Boolean,
    onSwipeLeft: () -> Unit,
): Modifier {
    val density = LocalDensity.current
    val callback = androidx.compose.runtime.rememberUpdatedState(onSwipeLeft)
    return this.pointerInput(enabled, density) {
        if (!enabled) return@pointerInput
        val thresholdPx = with(density) { 72.dp.toPx() }
        val edgePx = with(density) { 32.dp.toPx() }
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.changedToDown() }
                    ?: continue
                if (down.position.x < edgePx) continue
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
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    if (dx <= -thresholdPx && -dx > kotlin.math.abs(dy) * 1.5f) {
                        fired = true
                        event.changes.forEach { it.consume() }
                        callback.value()
                    }
                }
            }
        }
    }
}
