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
import com.example.byokchat.ui.theme.TovShapes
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
import androidx.compose.material3.TextButton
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
import com.example.byokchat.R
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay
import com.example.byokchat.ui.theme.TovColors

private val RunningBg = TovColors.BadgeBackground
private val RunningText = TovColors.BadgeText

private fun formatGrouped(value: Int): String =
    NumberFormat.getNumberInstance(Locale.US).format(value)

private enum class MemberTab { Available, Working }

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

    val theme by container.settings.themeMode.collectAsState()
    val membersBackgroundRes = when (theme) {
        ThemeMode.LIGHT -> R.drawable.bg_light_members
        ThemeMode.OCEAN -> R.drawable.bg_ocean_members
        ThemeMode.FOREST -> R.drawable.bg_forest_members
        ThemeMode.EMBER -> R.drawable.bg_ember_members
        ThemeMode.DARK -> R.drawable.bg_dark_members
        else -> null
    }
    val hasArtBackground = membersBackgroundRes != null
    val hasDarkArtBackground = theme == ThemeMode.OCEAN || theme == ThemeMode.FOREST || theme == ThemeMode.EMBER || theme == ThemeMode.DARK

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (membersBackgroundRes != null) {
            CachedVectorImage(
                drawableRes = membersBackgroundRes,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                Column {
                    TovTopBar(
                        title = {
                            Text("Members", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (hasDarkArtBackground) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface)
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = if (hasDarkArtBackground) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        },
                        actions = {
                            TextButton(
                                onClick = onAddAgent,
                                modifier = Modifier.padding(end = 12.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = if (hasDarkArtBackground) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.primary),
                            ) {
                                Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Invite", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface),
                    )
                }
            },
        ) { padding ->
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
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
                            onOpenSettings = {
                                if (member.id == "main") onRequestPanel()
                                else onAgentSettings(member.id)
                            },
                            onOpenRequestPanel = onRequestPanel,
                            onStop = { if (member.id == "main") vm.stop() else vm.stopSub(member.id) },
                        )
                        Spacer(Modifier.height(4.dp))
                        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                if (selectedTab == MemberTab.Working && workingMembers.isNotEmpty()) {
                    item { Spacer(Modifier.height(16.dp)) }
                    item {
                        Button(
                            onClick = { vm.stopAll() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            shape = TovShapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Box(
                                Modifier
                                    .size(14.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.onError),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Stop all",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                sessionInfo?.let { info ->
                    item { Spacer(Modifier.height(16.dp)) }
                    item { TokenBudgetCard(info = info) }
                }
            }
        }
    }
}

@Composable
private fun MemberTabItem(title: String, selected: Boolean, onClick: () -> Unit) {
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
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = TovShapes.large,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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

@Composable
private fun CoinsIcon(modifier: Modifier = Modifier) {
    val coinFill = MaterialTheme.colorScheme.surfaceContainerLow
    val coinStroke = MaterialTheme.colorScheme.onSurface
    Canvas(modifier.size(18.dp, 16.dp)) {
        val coinWidth = size.width
        val coinHeight = 6.dp.toPx()
        val stroke = 1.6.dp.toPx()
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
                        .clip(TovShapes.extraSmall)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}
