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
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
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
import com.example.byokchat.ui.theme.membersBackgroundBrush
import com.example.byokchat.ui.theme.tovExtraColors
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
 * top bar with an Invite text action, a Session card, two tabs
 * (Available first and open by default, Working second), one member
 * row per agent in the open tab, and a Token budget card at the bottom.
 * Journal UI and the Safety ceilings block are gone. Tapping anywhere
 * on a member's row opens that agent's settings — except Main, whose
 * whole row opens the session's Request Control Panel instead (Main is
 * not a sub-agent, so it has no agent-settings screen; 28/11/2026, Duy:
 * tapping Main's row used to open agent-settings/main and show
 * "Unknown agent 'main'.").
 *
 * Ocean theme (Duy 02/12/2026, D17): as the sample — dark on top,
 * light below. A dark header (top bar + Session card) on a navy
 * gradient, then a light panel (pale blue) with the tabs, the member
 * list and the Token budget card inside it. The Session card is in the
 * fixed dark header and the list scrolls in the light panel, so the
 * dark/light split stays correct while scrolling. Member text is dark
 * on the light panel (scheme onSurface / onSurfaceVariant); the header
 * keeps the Members page tokens (white text on dark).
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
    // Ocean (Duy 02/12/2026, D17): dark header + light list panel. The
    // header (top bar + Session card) uses the Members page tokens
    // (white text on the navy gradient); the list panel uses the scheme
    // roles (dark text on the pale panel). Light/Dark values equal the
    // scheme roles used before, so those themes are pixel-identical.
    val extras = tovExtraColors()

    Box(Modifier.fillMaxSize().background(membersBackgroundBrush())) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text("Members", fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = extras.membersOnBackground)
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        // Invite is text only (Duy 30/11/2026): no pill
                        // container, just the accent colour + semibold text.
                        // TextButton keeps the standard 48dp touch target.
                        TextButton(
                            onClick = onAddAgent,
                            colors = ButtonDefaults.textButtonColors(contentColor = extras.membersAccent),
                            modifier = Modifier.padding(end = 12.dp),
                        ) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Invite", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        navigationIconContentColor = extras.membersOnBackground,
                        actionIconContentColor = extras.membersOnBackground,
                    ),
                )
                HorizontalDivider(color = extras.membersDivider, thickness = 1.dp)
            }
        },
    ) { padding ->
        // Round 2 (D27, Duy 02/12/2026): ONE scrolling list — the Session
        // card scrolls WITH the content, it is NOT fixed. The user asked
        // for the top part to drift along when scrolling. The list itself
        // carries the light panel background, so when the Session card
        // scrolls away the light panel fills the screen; the card sits on
        // its own dark gradient Box, as in the sample.
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).background(extras.membersListBackground),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            sessionInfo?.let { info ->
                item {
                    Box(
                        Modifier.fillMaxWidth().background(membersBackgroundBrush())
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                    ) {
                        SessionCard(info = info, memberCount = members.size, now = now, anyWorking = anyWorking)
                    }
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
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
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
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
                    item {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            TokenBudgetCard(info = info)
                        }
                    }
                }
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
    // scope is not, so the colour must be read here first. The tabs sit
    // on the LIGHT list panel (D17), so they use the scheme roles —
    // primary for the active tab, onSurfaceVariant otherwise — NOT the
    // dark-header Members tokens (pale blue would be unreadable here).
    val primary = MaterialTheme.colorScheme.primary
    Text(
        title,
        fontSize = 16.sp,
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
    // Card text keeps the scheme roles (dark navy on the pale Ocean
    // card, same as on the white Light card); only the card surface,
    // border and internal dividers come from the Members tokens.
    // The card is slightly translucent (D21), like the Settings cards.
    val extras = tovExtraColors()
    val cardAlpha by LocalContext.current.container.settings.cardTransparency.collectAsState()
    Surface(
        color = extras.membersCardBackground.copy(alpha = cardAlpha),
        shape = TovShapes.large,
        border = androidx.compose.foundation.BorderStroke(1.dp, extras.membersCardDivider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Session ID", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (anyWorking) {
                    Spacer(Modifier.width(8.dp))
                    Surface(color = RunningBg, shape = TovShapes.medium) {
                        Text(
                            "● Running",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RunningText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Text(
                info.sessionShortId,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Started ${formatClock(info.startedAt)} · $memberCount members · Peak: ${info.peakMembers} members",
                fontSize = 13.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            HorizontalDivider(Modifier.padding(vertical = 12.dp), thickness = 1.dp, color = extras.membersCardDivider)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SessionStat(
                    value = "${info.messageCount}",
                    label = "Messages",
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).height(40.dp).background(extras.membersCardDivider))
                SessionStat(
                    value = "$memberCount",
                    label = "Members",
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).height(40.dp).background(extras.membersCardDivider))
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
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    // Row text sits on the LIGHT list panel (D17), so it reads the
    // scheme roles (dark text on pale panel in Ocean), NOT the dark
    // header Members tokens — white text would be unreadable here.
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
                Text(member.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                if (!member.enabled) {
                    Spacer(Modifier.width(8.dp))
                    Text("Off", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (member.startedAt != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        formatElapsed(now - member.startedAt),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (isWorkingTab) {
                if (member.currentTask != null) {
                    Text(member.currentTask, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text(member.role, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (member.roundsUsed != null && member.roundCap != null &&
                member.tokensUsed != null && member.tokenBudget != null
            ) {
                Text(
                    "Round ${member.roundsUsed}/${member.roundCap} · Tokens ~${formatGrouped(member.tokensUsed)} / ${formatGrouped(member.tokenBudget)}",
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(TovShapes.extraSmall)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(
                                (member.tokensUsed.toFloat() / member.tokenBudget.coerceAtLeast(1)).coerceIn(0f, 1f),
                            )
                            .fillMaxHeight()
                            .clip(TovShapes.extraSmall)
                            .background(memberColor(member)),
                    )
                }
            }
        }
        if (isWorkingTab) {
            // Stop is text only (Duy 30/11/2026), like Invite: no pill
            // container, just red + bold text. TextButton keeps the
            // standard 48dp touch target.
            TextButton(
                onClick = onStop,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
                modifier = Modifier.align(Alignment.CenterVertically),
            ) {
                Text(
                    "Stop",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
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
                    fontSize = 18.sp,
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
    // Card text keeps the scheme roles (dark navy on the pale Ocean
    // card); only the card surface and the progress track come from
    // the Members tokens. The card is slightly translucent (D21).
    val extras = tovExtraColors()
    val cardAlpha by LocalContext.current.container.settings.cardTransparency.collectAsState()
    Surface(
        color = extras.membersCardBackground.copy(alpha = cardAlpha),
        shape = TovShapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoinsIcon()
                Spacer(Modifier.width(8.dp))
                Text("Token budget", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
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
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        " / ${formatGrouped(info.sessionTokenBudget)} tokens",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text("no agent budget set", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(TovShapes.extraSmall)
                    .background(extras.membersCardTrack),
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
                        .clip(TovShapes.extraSmall)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}
