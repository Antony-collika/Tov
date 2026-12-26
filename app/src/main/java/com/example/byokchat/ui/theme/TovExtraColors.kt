package com.example.byokchat.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

data class TovExtraColors(
    val userBubbleStart: Color,
    val userBubbleEnd: Color,
    val chatInputBackground: Color,
    val settingsBadgeBackground: Color,
    val settingsBadgeText: Color,
)

val TovLightExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFFEAF1F8),
    userBubbleEnd = Color(0xFFD7E3EC),
    chatInputBackground = Color(0xFFF4F4F4),
    settingsBadgeBackground = Color(0xFFE6F4EA),
    settingsBadgeText = Color(0xFF137333),
)

val TovDarkExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFF2A2E3A),
    userBubbleEnd = Color(0xFF1F1F26),
    chatInputBackground = Color(0xFF2C3036),
    settingsBadgeBackground = Color(0xFFE6F4EA),
    settingsBadgeText = Color(0xFF137333),
)

val TovOceanExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFF9FD3F3),
    userBubbleEnd = Color(0xFFE8EFFD),
    chatInputBackground = Color(0xFFE5ECF9),
    settingsBadgeBackground = Color(0xFFDCE8F7),
    settingsBadgeText = Color(0xFF3160A8),
)

val TovForestExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFFA9C6A0),
    userBubbleEnd = Color(0xFFE6F0E2),
    chatInputBackground = Color(0xFFEDF2E8),
    settingsBadgeBackground = Color(0xFFDCE8D2),
    settingsBadgeText = Color(0xFF28513E),
)

val TovEmberExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFFFFB17B),
    userBubbleEnd = Color(0xFFFFE7CF),
    chatInputBackground = Color(0xFFFFF3E2),
    settingsBadgeBackground = Color(0xFFFFDCC3),
    settingsBadgeText = Color(0xFF8F2D22),
)

val LocalTovExtraColors = staticCompositionLocalOf { TovLightExtraColors }

@Composable
fun tovExtraColors(): TovExtraColors = LocalTovExtraColors.current

@Composable
fun userBubbleBrush(): Brush {
    val extras = LocalTovExtraColors.current
    return remember(extras) { Brush.linearGradient(listOf(extras.userBubbleStart, extras.userBubbleEnd)) }
}
