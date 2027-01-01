package com.example.byokchat.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.byokchat.browser.TabMode
import com.example.byokchat.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.byokchat.browser.navigate
import com.example.byokchat.browser.openUserTab

@Composable
fun AppNav() {
    val nav = rememberNavController()
    val context = LocalContext.current
    val container = context.container
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val markwon = remember { createMarkwon(context) }

    var chatId by rememberSaveable { mutableStateOf<String?>(null) }
    var focusMsg by rememberSaveable { mutableStateOf<String?>(null) }
    var initialQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var branchFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var openNonce by rememberSaveable { mutableIntStateOf(0) }

    fun openChat(id: String, msg: String? = null, q: String? = null, from: String? = null) {
        chatId = id
        focusMsg = msg
        initialQuery = q
        branchFrom = from
        openNonce++
    }

    fun newChat() {
        scope.launch { openChat(container.conversations.create()) }
    }

    LaunchedEffect(Unit) {
        val cur = chatId
        if (cur == null || container.db.conversations().get(cur) == null) {
            val fresh = container.conversations.create()
            if (chatId == null || chatId == cur) openChat(fresh)
        }
    }

    fun leaveOnboarding(id: String?) {
        if (id != null) openChat(id)
        if (!nav.popBackStack("chat", inclusive = false)) {
            nav.navigate("chat") { popUpTo("onboarding") { inclusive = true } }
        }
    }

    val ready by settings.ready.collectAsState()
    if (!ready) {
        Box(Modifier.fillMaxSize())
        return
    }

    val start = remember { if (settings.providers.value.isEmpty() && !settings.onboardingDone.value) "onboarding" else "chat" }

    CompositionLocalProvider(LocalMarkwon provides markwon) {
        NavHost(navController = nav, startDestination = start) {
            composable("onboarding") {
                OnboardingScreen(onExit = { id -> leaveOnboarding(id) })
            }
            composable(
                "chat",
                enterTransition = {
                    if (initialState.destination.route
                            ?.startsWith("browser") == true
                    ) fadeIn(tween(180)) else fadeIn()
                },
                exitTransition = {
                    if (targetState.destination.route
                            ?.startsWith("browser") == true
                    ) fadeOut(tween(180)) else fadeOut()
                },
                popEnterTransition = {
                    if (initialState.destination.route
                            ?.startsWith("browser") == true
                    ) fadeIn(tween(180)) else fadeIn()
                },
                popExitTransition = {
                    if (targetState.destination.route
                            ?.startsWith("browser") == true
                    ) fadeOut(tween(180)) else fadeOut()
                },
            ) {
                val id = chatId
                if (id == null) {
                    Box(Modifier.fillMaxSize())
                } else {
                    ChatHost(
                        conversationId = id,
                        focusMessageId = focusMsg,
                        initialQuery = initialQuery,
                        branchFrom = branchFrom,
                        openNonce = openNonce,
                        onOpenChat = { newId, from -> openChat(newId, from = from) },
                        onOpenSearchResult = { cid, mid, q -> openChat(cid, msg = mid, q = q) },
                        onNewChat = { newChat() },
                        onBranchNoticeShown = { branchFrom = null },
                        onSettings = {
                            scope.launch {
                                val hasTurns = withContext(Dispatchers.IO) {
                                    container.db.messages().maxSeq(id) != null
                                }
                                nav.navigate(if (hasTurns) "settings?id=$id" else "settings")
                            }
                        },
                        onOnboarding = { nav.navigate("onboarding") },
                        onProvider = { pid -> nav.navigate(if (pid == null) "providers" else "provider?id=$pid") },
                        onInspector = { nav.navigate("inspector/$id") },
                        onRequestLog = { nav.navigate("request-log?id=$id") },
                        onOpenMessages = { nav.navigate("messages/$id") },
                        onOpenMembers = { nav.navigate("members/$id") },
                        onOpenSubConversation = { agentId ->
                            nav.navigate("sub-conversation/$id?agent=${Uri.encode(agentId)}")
                        },
                        onOpenMainConversation = {
                            nav.navigate("main-conversation/$id")
                        },
                        onPanel = { nav.navigate("panel?id=$id") },
                        onOpenHistoryEdit = { nav.navigate("card-edit/history?cid=$id") },
                        onOpenStorage = { nav.navigate("settings-storage") },
                        onOpenBrowser = { nav.navigate("browser?cid=$id") },
                    )
                }
            }
            composable(
                "browser?cid={cid}",
                arguments = listOf(navArgument("cid") { type = NavType.StringType; nullable = true; defaultValue = null }),
                enterTransition = { fadeIn(tween(180)) },
                exitTransition = { fadeOut(tween(180)) },
                popEnterTransition = { fadeIn(tween(180)) },
                popExitTransition = { fadeOut(tween(180)) },
            ) { entry ->
                BrowserScreen(
                    conversationId = entry.arguments?.getString("cid"),
                    onBack = { nav.popBackStack() },
                    onOpenChat = { nav.popBackStack("chat", inclusive = false) },
                    lifecycleOwner = entry,
                )
            }
            composable(
                "settings?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                val sid = entry.arguments?.getString("id")
                SettingsScreen(
                    onBack = { nav.popBackStack() },
                    onProviders = { nav.navigate("providers") },
                    onTools = { nav.navigate("tools") },
                    onNotes = { nav.navigate("notes") },
                    onRequestPanel = { nav.navigate(if (sid != null) "panel?id=$sid" else "panel") },
                    onWebSearch = { nav.navigate("settings-web-search") },
                    onStorage = { nav.navigate("settings-storage") },
                    onAppearance = { nav.navigate("settings-appearance") },
                    onBackup = { nav.navigate("backup") },
                )
            }
            composable("backup") {
                BackupScreen(
                    onBack = { nav.popBackStack() },
                    onOpenArchived = { nav.navigate("backup-archived") },
                )
            }
            composable("backup-archived") {
                ArchivedChatsScreen(
                    onBack = { nav.popBackStack() },
                    onOpenConversation = { id ->
                        openChat(id)
                        nav.navigate("chat")
                    },
                )
            }
            composable("settings-web-search") { SettingsWebSearchScreen(onBack = { nav.popBackStack() }) }
            composable("settings-storage") { SettingsStorageScreen(onBack = { nav.popBackStack() }) }
            composable("settings-appearance") { SettingsAppearanceScreen(onBack = { nav.popBackStack() }) }
            composable(
                "panel?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                val id = entry.arguments?.getString("id")
                RequestPanelScreen(
                    conversationId = id,
                    onBack = { nav.popBackStack() },
                    onEditCard = { cardId -> nav.navigate("card-edit/$cardId" + if (id != null) "?cid=$id" else "") },
                    onOpenTools = { nav.navigate("tools") },
                    onOpenInspector = id?.let { { nav.navigate("inspector/$id") } },
                    onOpenRequestLog = { nav.navigate(if (id != null) "request-log?id=$id" else "request-log") },
                )
            }
            composable(
                "card-edit/{cardId}?cid={cid}",
                arguments = listOf(
                    navArgument("cardId") { type = NavType.StringType },
                    navArgument("cid") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                CardEditScreen(
                    cardId = entry.arguments?.getString("cardId") ?: "",
                    conversationId = entry.arguments?.getString("cid"),
                    onBack = { nav.popBackStack() },
                    onOpenMessages = entry.arguments?.getString("cid")?.let { cid -> { nav.navigate("messages/$cid") } },
                )
            }
            composable("messages/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                MessagesScreen(
                    conversationId = entry.arguments?.getString("id") ?: "",
                    onBack = { nav.popBackStack(); nav.popBackStack() },
                )
            }
            composable("members/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                MembersScreen(
                    conversationId = entry.arguments?.getString("id") ?: "",
                    onBack = { nav.popBackStack() },
                    onAgentSettings = { agentId -> nav.navigate("agent-settings/" + Uri.encode(agentId)) },
                    onAddAgent = { nav.navigate("agent-settings/new") },
                    onRequestPanel = { nav.navigate("panel?id=" + Uri.encode(entry.arguments?.getString("id") ?: "")) },
                )
            }
            composable(
                "sub-conversation/{id}?agent={agent}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("agent") { type = NavType.StringType },
                ),
            ) { entry ->
                SubConversationScreen(
                    conversationId = entry.arguments?.getString("id") ?: "",
                    agentId = entry.arguments?.getString("agent") ?: "",
                    onBack = { nav.popBackStack() },
                )
            }
            composable("main-conversation/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                MainConversationScreen(
                    conversationId = entry.arguments?.getString("id") ?: "",
                    onBack = { nav.popBackStack() },
                )
            }
            composable("agent-settings/{agentId}", arguments = listOf(navArgument("agentId") { type = NavType.StringType })) { entry ->
                AgentSettingsScreen(
                    agentId = entry.arguments?.getString("agentId") ?: "",
                    onBack = { nav.popBackStack() },
                )
            }
            composable("tools") {
                ToolsScreen(onBack = { nav.popBackStack() })
            }
            composable("notes") { NotesScreen(onBack = { nav.popBackStack() }) }
            composable("inspector/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                RequestInspectorScreen(
                    conversationId = entry.arguments?.getString("id") ?: "",
                    onBack = { nav.popBackStack() },
                )
            }
            composable(
                "request-log?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                RequestLogScreen(
                    conversationId = entry.arguments?.getString("id"),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("providers") {
                ProvidersScreen(
                    onBack = { nav.popBackStack() },
                    onAdd = { type -> nav.navigate("provider?type=${type.name}") },
                    onEdit = { id -> nav.navigate("provider?id=$id") },
                )
            }
            composable(
                "provider?id={id}&type={type}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("type") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                ProviderEditScreen(
                    providerId = entry.arguments?.getString("id"),
                    newType = entry.arguments?.getString("type"),
                    onDone = { nav.popBackStack() },
                )
            }
        }
    }

    val pending by container.pendingConversation.collectAsState()
    LaunchedEffect(pending) {
        val id = pending ?: return@LaunchedEffect
        container.pendingConversation.value = null
        if (container.db.conversations().get(id) == null) return@LaunchedEffect
        openChat(id)
        nav.popBackStack("chat", inclusive = false)
    }
    val pendingBrowserUrl by container.pendingBrowserUrl.collectAsState()
    LaunchedEffect(pendingBrowserUrl) {
        val url = pendingBrowserUrl ?: return@LaunchedEffect
        container.pendingBrowserUrl.value = null
        if (nav.currentDestination?.route?.startsWith("browser") != true) {
            val cid = chatId
            nav.navigate(if (cid != null) "browser?cid=$cid" else "browser")
        }
        scope.launch { container.browserSession.openUserTab(TabMode.USER, url) }
    }
    ConfirmationHost()
    AskUserHost()
    BrowserApprovalHost(
        onOpenBrowser = {
            if (nav.currentDestination?.route?.startsWith("browser") != true) {
                val cid = chatId
                nav.navigate(if (cid != null) "browser?cid=$cid" else "browser")
            }
        },
    )
}
