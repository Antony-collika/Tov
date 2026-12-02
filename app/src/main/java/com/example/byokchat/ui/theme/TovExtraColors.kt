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
 * gradient (two stops), the Members screen (dark header + light list in
 * Ocean, plain page colour in Light/Dark), the chat input box, and the
 * Settings badges (blue in Ocean, green elsewhere). Every value lives
 * here, once per theme — UI code only reads them, never hardcodes a
 * colour (TOKEN RULE, Duy 02/12/2026). Light/Dark values are chosen to
 * keep those themes pixel-identical to before this file existed.
 * FIX 02/12/2026 (D16–D17, D21): bubble stops deepened to match the
 * approved chat image; Members header gradient starts at the sample's
 * medium blue (#245286); the list panel is pale blue in Ocean.
 */
data class TovExtraColors(
    /** User-bubble gradient stops (diagonal, pale tint → lighter tint). */
    val userBubbleStart: Color,
    val userBubbleEnd: Color,
    /** Members screen header background gradient (dark navy in Ocean). */
    val membersBackgroundStart: Color,
    val membersBackgroundEnd: Color,
    /** Members list panel background (pale blue in Ocean). */
    val membersListBackground: Color,
    /** Chat input box background (pale blue in Ocean). */
    val chatInputBackground: Color,
    /** Primary text on the Members background. */
    val membersOnBackground: Color,
    /** Secondary text on the Members background. */
    val membersOnBackgroundSecondary: Color,
    /** Dividers on the Members background. */
    val membersDivider: Color,
    /** Progress-track background on the Members background. */
    val membersTrack: Color,
    /** Active tab + Invite on the Members background. */
    val membersAccent: Color,
    /** Session card + Token budget card on the Members screen. */
    val membersCardBackground: Color,
    /** Dividers inside the Members cards. */
    val membersCardDivider: Color,
    /** Progress-track background inside the Token budget card. */
    val membersCardTrack: Color,
    /** Settings badges ("9 configured", "64 enabled"). */
    val settingsBadgeBackground: Color,
    val settingsBadgeText: Color,
)

val TovLightExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFFEAF1F8),
    userBubbleEnd = Color(0xFFD7E3EC),
    membersBackgroundStart = Color(0xFFFFFFFF),
    membersBackgroundEnd = Color(0xFFFFFFFF),
    membersListBackground = Color(0xFFFFFFFF),
    chatInputBackground = Color(0xFFF4F4F4),
    membersOnBackground = Color(0xFF1F2225),
    membersOnBackgroundSecondary = Color(0xFF5B6470),
    membersDivider = Color(0xFFE6E6E6),
    membersTrack = Color(0xFFE8E8E8),
    membersAccent = Color(0xFF3D5A73),
    membersCardBackground = Color(0xFFFFFFFF),
    membersCardDivider = Color(0xFFE6E6E6),
    membersCardTrack = Color(0xFFE8E8E8),
    settingsBadgeBackground = Color(0xFFE6F4EA),
    settingsBadgeText = Color(0xFF137333),
)

val TovDarkExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFF2A2E3A),
    userBubbleEnd = Color(0xFF1F1F26),
    membersBackgroundStart = Color(0xFF17191C),
    membersBackgroundEnd = Color(0xFF17191C),
    membersListBackground = Color(0xFF17191C),
    chatInputBackground = Color(0xFF2C3036),
    membersOnBackground = Color(0xFFF0F1F2),
    membersOnBackgroundSecondary = Color(0xFFA7AEB6),
    membersDivider = Color(0xFF2C3138),
    membersTrack = Color(0xFF33373D),
    membersAccent = Color(0xFF8FB3CC),
    membersCardBackground = Color(0xFF212428),
    membersCardDivider = Color(0xFF2C3138),
    membersCardTrack = Color(0xFF33373D),
    settingsBadgeBackground = Color(0xFFE6F4EA),
    settingsBadgeText = Color(0xFF137333),
)

val TovOceanExtraColors = TovExtraColors(
    userBubbleStart = Color(0xFF9FD3F3),
    userBubbleEnd = Color(0xFFE8EFFD),
    membersBackgroundStart = Color(0xFF245286),
    membersBackgroundEnd = Color(0xFF0D3F64),
    membersListBackground = Color(0xFFE3EDF9),
    chatInputBackground = Color(0xFFE5ECF9),
    membersOnBackground = Color(0xFFFFFFFF),
    membersOnBackgroundSecondary = Color(0xB3FFFFFF),
    membersDivider = Color(0x40FFFFFF),
    membersTrack = Color(0x26FFFFFF),
    membersAccent = Color(0xFFAFC9EA),
    membersCardBackground = Color(0xFFE7EFFA),
    membersCardDivider = Color(0xFFC9D6E4),
    membersCardTrack = Color(0xFFC9D6E4),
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
