package com.example.byokchat.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Theme-dependent colours that do NOT fit a Material3 scheme role.
 *
 * The M3 roles cover most of the screen, but a few places need a colour
 * that differs per theme without a matching role: the user-bubble
 * gradient (two stops), the dark Members screen (navy in Ocean, plain
 * page colour in Light/Dark), and the Settings badges (blue in Ocean,
 * green elsewhere). Every value lives here, once per theme — UI code
 * only reads them, never hardcodes a colour (TOKEN RULE, Duy
 * 02/12/2026). Light/Dark values are chosen to keep those themes
 * pixel-identical to before this file existed.
 */
data class TovExtraColors(
    /** User-bubble gradient stops (diagonal, pale tint → lighter tint). */
    val userBubbleStart: Color,
    val userBubbleEnd: Color,
    /** Members screen background gradient (dark navy in Ocean). */
    val membersBackgroundStart: Color,
    val membersBackgroundEnd: Color,
    /** Primary text on the Members background. */
    val membersOnBackground: Color,
    /** Active tab + Invite on the Members background. */
    val membersAccent: Color,
    /** Session card + Token budget card on the Members screen. */
    val membersCardBackground: Color,
    /** Settings badges ("9 configured", "64 enabled"). */
    val settingsBadgeBackground: Color,
    val settingsBadgeText: Color,
)

val TovLightExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFFEAF1F8),
    userBubbleEnd = Color(0xFFD7E3EC),
    membersBackgroundStart = Color(0xFFFFFFFF),
    membersBackgroundEnd = Color(0xFFFFFFFF),
    membersOnBackground = Color(0xFF1F2225),
    membersAccent = Color(0xFF3D5A73),
    membersCardBackground = Color(0xFFFFFFFF),
    settingsBadgeBackground = Color(0xFFE6F4EA),
    settingsBadgeText = Color(0xFF137333),
)

val TovDarkExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFF2A2E3A),
    userBubbleEnd = Color(0xFF1F1F26),
    membersBackgroundStart = Color(0xFF17191C),
    membersBackgroundEnd = Color(0xFF17191C),
    membersOnBackground = Color(0xFFF0F1F2),
    membersAccent = Color(0xFF8FB3CC),
    membersCardBackground = Color(0xFF212428),
    settingsBadgeBackground = Color(0xFFE6F4EA),
    settingsBadgeText = Color(0xFF137333),
)

val TovOceanExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFFB7D9F2),
    userBubbleEnd = Color(0xFFE4F0FB),
    membersBackgroundStart = Color(0xFF0D3F64),
    membersBackgroundEnd = Color(0xFF16324A),
    membersOnBackground = Color(0xFFFFFFFF),
    membersAccent = Color(0xFFAFC9EA),
    membersCardBackground = Color(0xFFE7EFFA),
    settingsBadgeBackground = Color(0xFFDCE8F7),
    settingsBadgeText = Color(0xFF3160A8),
)

val LocalTovExtraColors = staticCompositionLocalOf { TovLightExtraColors }

/** The current theme's extra colours. */
@Composable
fun tovExtraColors(): TovExtraColors = LocalTovExtraColors.current

/**
 * The user-bubble gradient (spec §1.8, D5): diagonal, theme bubble
 * colours, dark text (onPrimaryContainer). One helper so the three
 * bubble sites (ChatMessages, Main/SubConversation) can never drift.
 */
@Composable
fun userBubbleBrush(): Brush {
    val extras = LocalTovExtraColors.current
    return remember(extras) { Brush.linearGradient(listOf(extras.userBubbleStart, extras.userBubbleEnd)) }
}

/** Background brush for the Members screen (navy gradient in Ocean). */
@Composable
fun membersBackgroundBrush(): Brush {
    val extras = LocalTovExtraColors.current
    return remember(extras) {
        Brush.verticalGradient(listOf(extras.membersBackgroundStart, extras.membersBackgroundEnd))
    }
}
