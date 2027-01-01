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
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import kotlinx.coroutines.launch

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
    onOpenHistoryEdit: () -> Unit,
    onOpenMessages: () -> Unit,
    onOpenMembers: () -> Unit,
    onOpenSubConversation: (agentId: String) -> Unit,
    onOpenMainConversation: () -> Unit,
    onOpenStorage: () -> Unit,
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

    LaunchedEffect(drawerOpen) {
        if (drawerOpen) {
            keyboard?.hide()
            focus.clearFocus()
        } else {
            openedByBack = false
        }
    }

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
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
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
                onOpenHistoryEdit = onOpenHistoryEdit,
                onOpenStorage = onOpenStorage,
                onOpenBrowser = onOpenBrowser,
            )
        }
        }
    }
}
