package com.example.byokchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.byokchat.ui.theme.TovColors

enum class MemberStatus {
    IDLE, WORKING, WAITING, DONE, NEEDS_INPUT,
}

data class GroupMember(
    val id: String,
    val name: String,
    val role: String,
    val status: MemberStatus,
    val currentTask: String? = null,
    val isUser: Boolean = false,
    val startedAt: Long? = null,
    val roundsUsed: Int? = null,
    val roundCap: Int? = null,
    val tokensUsed: Int? = null,
    val tokenBudget: Int? = null,
    val enabled: Boolean = true,
    val isAgent: Boolean = false,
)

data class SessionInfo(
    val sessionShortId: String,
    val startedAt: Long,
    val membersAtStart: Int = 2,
    val peakMembers: Int,
    val messageCount: Int,
    val subMessageCount: Int,
    val sessionTokensUsed: Int,
    val sessionTokenBudget: Int,
    val journalPath: String?,
)

fun sessionTokenPercent(used: Int, budget: Int): Int =
    if (budget <= 0) 0 else (used * 100 / budget).coerceIn(0, 100)

fun formatElapsed(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs.coerceAtLeast(0) / 1000).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)
}

fun formatClock(epochMs: Long): String =
    java.time.Instant.ofEpochMilli(epochMs)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

fun buildSessionInfo(
    conversationId: String,
    startedAt: Long,
    peakMembers: Int,
    messageCount: Int,
    subMessageCount: Int,
    finishedSubTokens: Int,
    liveSubTokens: Int,
    teamTokenBudget: Int,
    journalPath: String?,
): SessionInfo = SessionInfo(
    sessionShortId = conversationId.take(8),
    startedAt = startedAt,
    peakMembers = peakMembers,
    messageCount = messageCount,
    subMessageCount = subMessageCount,
    sessionTokensUsed = finishedSubTokens + liveSubTokens,
    sessionTokenBudget = teamTokenBudget,
    journalPath = journalPath,
)

fun defaultMembers(): List<GroupMember> = listOf(
    GroupMember(id = "you", name = "You", role = "User", status = MemberStatus.IDLE, isUser = true),
    GroupMember(id = "main", name = "Main", role = "Main agent", status = MemberStatus.IDLE),
)

fun subAgentMember(sender: String): GroupMember {
    val agent = com.example.byokchat.chat.SubAgentStore.snapshot.byId(sender)
        ?: com.example.byokchat.chat.SubAgentStore.snapshot.byName(sender)
    return if (agent != null) {
        GroupMember(id = agent.id, name = agent.name, role = agent.role, status = MemberStatus.IDLE)
    } else {
        GroupMember(id = sender, name = sender, role = "Sub-agent", status = MemberStatus.IDLE)
    }
}

data class MemberGroup(val title: String, val members: List<GroupMember>)

fun groupMembers(members: List<GroupMember>): List<MemberGroup> {
    val order = listOf(
        MemberStatus.NEEDS_INPUT to "Needs you",
        MemberStatus.WORKING to "Working",
        MemberStatus.WAITING to "Waiting",
        MemberStatus.DONE to "Done",
        MemberStatus.IDLE to "Available",
    )
    return order.mapNotNull { (status, title) ->
        val inGroup = members.filter { it.status == status }
        if (inGroup.isEmpty()) null else MemberGroup(title, inGroup)
    }
}

fun memberStatusColor(status: MemberStatus): Color = when (status) {
    MemberStatus.WORKING -> TovColors.StatusWorking
    MemberStatus.IDLE -> TovColors.StatusAvailable
    MemberStatus.WAITING -> TovColors.StatusWaiting
    MemberStatus.DONE -> TovColors.StatusAvailable
    MemberStatus.NEEDS_INPUT -> TovColors.StatusNeedsInput
}

fun memberStatusLabel(status: MemberStatus): String = when (status) {
    MemberStatus.WORKING -> "Working"
    MemberStatus.IDLE -> "Available"
    MemberStatus.WAITING -> "Waiting"
    MemberStatus.DONE -> "Done"
    MemberStatus.NEEDS_INPUT -> "Needs you"
}

private val AVATAR_COLORS = listOf(
    TovColors.AvatarBlue,
    TovColors.AvatarSlate,
    TovColors.AvatarTeal,
    TovColors.AvatarOrange,
    TovColors.AvatarBrown,
)

private fun avatarColorFor(id: String): Color {
    val idx = (id.hashCode() and Int.MAX_VALUE) % AVATAR_COLORS.size
    return AVATAR_COLORS[idx]
}

fun memberColor(member: GroupMember): Color = avatarColorFor(member.id)

@Composable
fun MemberAvatar(
    member: GroupMember,
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Box(modifier = modifier.size(size + 4.dp)) {
        Surface(
            shape = CircleShape,
            color = avatarColorFor(member.id),
            modifier = Modifier
                .size(size)
                .align(Alignment.TopStart)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    member.name.firstOrNull()?.uppercase().orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    color = TovColors.OnAvatarColor,
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(11.dp)
                .clip(CircleShape)
                .background(memberStatusColor(member.status))
                .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
        )
    }
}
