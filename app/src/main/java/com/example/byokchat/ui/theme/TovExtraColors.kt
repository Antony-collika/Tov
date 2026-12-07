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
 * gradient (two stops), the chat input box, and the
 * Settings badges (blue in Ocean, green elsewhere). Every value lives
 * here, once per theme — UI code only reads them, never hardcodes a
 * colour (TOKEN RULE, Duy 02/12/2026). Light/Dark values are chosen to
 * keep those themes pixel-identical to before this file existed.
 * FIX 02/12/2026 (D16, D21): bubble stops deepened to match the
 * approved chat image.
 */
data class TovExtraColors(
    /** User-bubble gradient stops (diagonal, pale tint → lighter tint). */
    val userBubbleStart: Color,
    val userBubbleEnd: Color,
    /** Chat input box background (pale blue in Ocean). */
    val chatInputBackground: Color,
    /** Settings badges ("9 configured", "64 enabled"). */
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
    // Forest (Duy 03/12/2026): bubble gradient from the dusk mid-hill
    // green to pale green, following Ocean's saturated-start pattern.
    userBubbleStart = Color(0xFFA9C6A0),
    userBubbleEnd = Color(0xFFE6F0E2),
    chatInputBackground = Color(0xFFEDF2E8),
    settingsBadgeBackground = Color(0xFFDCE8D2),
    settingsBadgeText = Color(0xFF28513E),
)

val TovEmberExtraColors = TovExtraColors(
    // Ember (Duy 04/12/2026): bubble gradient from light peach to the
    // theme cream, following Ocean's saturated-start pattern; input box
    // a pale peach tint; badge = primaryContainer + primary, as in
    // Ocean/Forest. (Jolly's picks from the Welcome palette, same
    // status as Forest's unapproved bubble/input colours.)
    userBubbleStart = Color(0xFFFFB17B),
    userBubbleEnd = Color(0xFFFFE7CF),
    chatInputBackground = Color(0xFFFFF3E2),
    settingsBadgeBackground = Color(0xFFFFDCC3),
    settingsBadgeText = Color(0xFF8F2D22),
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
