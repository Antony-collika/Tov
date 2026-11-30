package com.example.byokchat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.byokchat.container
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay
import com.example.byokchat.ui.theme.TovColors

// Palette for the redesigned Members screen (dac-ta-members.md).
private val RunningBg = TovColors.BadgeBackground
private val RunningText = TovColors.BadgeText

private fun formatGrouped(value: Int): String =
    NumberFormat.getNumberInstance(Locale.US).format(value)

private enum class MemberTab { Available, Working }

/**
 * Members screen (UI/UX redesign 27/11/2026, per dac-ta-members.md):
 * top bar with a blue Invite button, a Session card, two tabs
 * (Available first and open by default, Working second), one member
 * row per agent in the open tab, and a Token budget card at the bottom.
 * Journal UI and the Safety ceilings block are gone. Tapping anywhere
 * on a member's row opens that agent's settings — except Main, whose
 * whole row opens the session's Request Control Panel instead (Main is
 * not a sub-agent, so it has no agent-settings screen; 28/11/2026, Duy:
 * tapping Main's row used to open agent-settings/main and show
 * "Unknown agent 'main'.").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersScreen(
    conversationId: String,
    onBack: () -> Unit,
    onAgentSettings: (String) -> Unit,
    onAddAgent: () -> Unit,
    onRequestPanel: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.container
    val vm: ChatViewModel = viewModel(key = conversationId, factory = viewModelFactory {
        initializer { ChatViewModel(container, conversationId) }
    })
    val members by vm.members.collectAsState()
    val sessionInfo by vm.sessionInfo.collectAsState()
    // Ticking clock for the session elapsed time and the per-sub timers.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    var selectedTab by remember { mutableStateOf(MemberTab.Available) }
    val workingMembers = members.filter { it.status == MemberStatus.WORKING }
    val availableMembers = members.filter { it.status != MemberStatus.WORKING }
    val visibleMembers = if (selectedTab == MemberTab.Available) availableMembers else workingMembers
    val anyWorking = workingMembers.isNotEmpty()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text("Members", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        Button(
                            onClick = onAddAgent,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier.padding(end = 12.dp),
                        ) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Invite", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        ) {
            sessionInfo?.let { info ->
                item {
                    SessionCard(info = info, memberCount = members.size, now = now, anyWorking = anyWorking)
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
            item {
                Box(Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        Modifier.align(Alignment.BottomCenter),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        MemberTabItem(
                            title = "Available (${availableMembers.size})",
                            selected = selectedTab == MemberTab.Available,
                            onClick = { selectedTab = MemberTab.Available },
                        )
                        Spacer(Modifier.width(28.dp))
                        MemberTabItem(
                            title = "Working (${workingMembers.size})",
                            selected = selectedTab == MemberTab.Working,
                            onClick = { selectedTab = MemberTab.Working },
                        )
                    }
                }
            }
            items(visibleMembers, key = { it.id }) { member ->
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(13.dp))
                    MemberRow(
                        member = member,
                        now = now,
                        isWorkingTab = selectedTab == MemberTab.Working,
                        // Main has no agent-settings screen (it is not in
                        // agents.json, so agent-settings/main shows
                        // "Unknown agent 'main'"): its whole row opens the
                        // Request Control Panel instead. Subs keep opening
                        // their agent settings.
                        onOpenSettings = {
                            if (member.id == "main") onRequestPanel()
                            else onAgentSettings(member.id)
                        },
                        onOpenRequestPanel = onRequestPanel,
                        // Main has no sub-run, so stopSub("main") would be a no-op:
                        // Main's Stop stops Main's current streaming reply only
                        // (ChatViewModel.stop), never the subs.
                        onStop = { if (member.id == "main") vm.stop() else vm.stopSub(member.id) },
                    )
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            sessionInfo?.let { info ->
                item { Spacer(Modifier.height(16.dp)) }
                item { TokenBudgetCard(info = info) }
            }
        }
    }
}

/**
 * One tab: the text itself is the tab (wrap-content width). The active
 * underline is drawn under the text with drawBehind — never a fillMaxWidth
 * child: that made the first tab stretch full-width, pushed the Working
 * tab off-screen (working agents "disappeared"), and stretched the tab
 * row tall, leaving the big blank gap above the list.
 */
@Composable
private fun MemberTabItem(title: String, selected: Boolean, onClick: () -> Unit) {
    // Hoisted out of drawBehind: MaterialTheme is @Composable, the draw
    // scope is not, so the colour must be read here first.
    val primary = MaterialTheme.colorScheme.primary
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(bottom = 10.dp)
            .drawBehind {
                if (selected) {
                    val stroke = 2.dp.toPx()
                    val y = size.height - stroke / 2
                    drawLine(
                        color = primary,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = stroke,
                    )
                }
            },
    )
}

@Composable
private fun SessionCard(info: SessionInfo, memberCount: Int, now: Long, anyWorking: Boolean) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Session ID", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.Outlined.AccessTime,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    formatElapsed(now - info.startedAt),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (anyWorking) {
                    Spacer(Modifier.width(8.dp))
                    Surface(color = RunningBg, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            "● Running",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = RunningText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Text(
                info.sessionShortId,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Started ${formatClock(info.startedAt)} · $memberCount members · Peak: ${info.peakMembers} members",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp), thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SessionStat(
                    value = "${info.messageCount}",
                    label = "Messages",
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant))
                SessionStat(
                    value = "$memberCount",
                    label = "Members",
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant))
                SessionStat(
                    value = "${sessionTokenPercent(info.sessionTokensUsed, info.sessionTokenBudget)}%",
                    label = "Token budget",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SessionStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MemberRow(
    member: GroupMember,
    now: Long,
    isWorkingTab: Boolean,
    onOpenSettings: () -> Unit,
    onOpenRequestPanel: () -> Unit,
    onStop: () -> Unit,
) {
    val tappable = !member.isUser
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (tappable) Modifier.clickable(onClick = onOpenSettings) else Modifier),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MemberRowAvatar(
            member = member,
            onAvatarClick = if (member.id == "main") onOpenRequestPanel else null,
        )
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(member.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                if (!member.enabled) {
                    Spacer(Modifier.width(8.dp))
                    Text("Off", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (member.startedAt != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        formatElapsed(now - member.startedAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (isWorkingTab) {
                if (member.currentTask != null) {
                    Text(member.currentTask, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text(member.role, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (member.roundsUsed != null && member.roundCap != null &&
                member.tokensUsed != null && member.tokenBudget != null
            ) {
                Text(
                    "Round ${member.roundsUsed}/${member.roundCap} · Tokens ~${formatGrouped(member.tokensUsed)} / ${formatGrouped(member.tokenBudget)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(
                                (member.tokensUsed.toFloat() / member.tokenBudget.coerceAtLeast(1)).coerceIn(0f, 1f),
                            )
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(memberColor(member)),
                    )
                }
            }
        }
        if (isWorkingTab) {
            Surface(
                onClick = onStop,
                color = MaterialTheme.colorScheme.error,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.CenterVertically),
            ) {
                Text(
                    "Stop",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Round avatar with the member's initial and a status dot at the bottom right. */
@Composable
private fun MemberRowAvatar(member: GroupMember, onAvatarClick: (() -> Unit)?) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .then(if (onAvatarClick != null) Modifier.clickable(onClick = onAvatarClick) else Modifier),
    ) {
        Surface(
            shape = CircleShape,
            color = memberColor(member),
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.TopStart),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    member.name.firstOrNull()?.uppercase().orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(12.dp)
                .clip(CircleShape)
                .background(memberStatusColor(member.status))
                .border(2.dp, TovColors.RingWhite, CircleShape),
        )
    }
}

/** Stack of three coins, drawn with Canvas (no such icon in Material). */
@Composable
private fun CoinsIcon(modifier: Modifier = Modifier) {
    // Hoisted out of the Canvas draw scope (not a @Composable context).
    val coinFill = MaterialTheme.colorScheme.surfaceContainerLow
    val coinStroke = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.size(18.dp, 16.dp)) {
        val coinWidth = size.width
        val coinHeight = 6.dp.toPx()
        val stroke = 1.6.dp.toPx()
        // Bottom coin first, so each upper coin covers the top arc of the one below.
        for (i in 2 downTo 0) {
            val top = i * 5.dp.toPx()
            drawOval(
                color = coinFill,
                topLeft = Offset(0f, top),
                size = Size(coinWidth, coinHeight),
            )
            drawOval(
                color = coinStroke,
                topLeft = Offset(0f, top),
                size = Size(coinWidth, coinHeight),
                style = Stroke(width = stroke),
            )
        }
    }
}

@Composable
private fun TokenBudgetCard(info: SessionInfo) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoinsIcon()
                Spacer(Modifier.width(8.dp))
                Text("Token budget", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (info.sessionTokenBudget > 0) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        formatGrouped(info.sessionTokensUsed),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        " / ${formatGrouped(info.sessionTokenBudget)} tokens",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text("no agent budget set", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                val fraction = if (info.sessionTokenBudget > 0) {
                    (info.sessionTokensUsed.toFloat() / info.sessionTokenBudget).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}
