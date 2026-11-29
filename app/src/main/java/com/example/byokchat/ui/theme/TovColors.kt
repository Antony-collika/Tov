package com.example.byokchat.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Tov colour tokens (trial mobile-app-design, 29/11/2026).
 *
 * Every colour the app used to write as a hex literal lives here, with the
 * exact value it already had — tokenising changes no colour at all.
 * Out-of-palette values found by the lumo audit are kept as-is
 * (ContextRingUsed / ContextRingAvailable, NeedsInputRed, the search
 * highlight pair, the one-off greys) — deciding their palette values is
 * separate work, not this trial. The 3 low-contrast pairs Duy decided to
 * keep (see the lumo report §4) are untouched.
 *
 * Local colour blocks in Settings / Members / MediaMiniPlayer now point
 * at these tokens instead of their own literals; inlining them is a later
 * clean-up, not this trial.
 */
object TovColors {
    val White = Color(0xFFFFFFFF)
    val Ink = Color(0xFF191C20)
    val SummaryGrey = Color(0xFF6B7280)
    val SectionPurple = Color(0xFF7E57C2)
    val CardBorder = Color(0xFFE6E4EA)
    val TopBarDivider = Color(0xFFF0F0F3)
    val MutedGrey = Color(0xFF8A8D94)
    val BadgeBackground = Color(0xFFE6F4EA)
    val BadgeText = Color(0xFF137333)
    val RowDivider = Color(0xFFF2F2F5)
    val BrandBlue = Color(0xFF2563EB)
    val StopRed = Color(0xFFD32F2F)
    val TokenCardBackground = Color(0xFFEEF2FF)
    val TokenTrack = Color(0xFFDCE3F5)
    val RoundsText = Color(0xFF33383F)
    val MemberBarTrack = Color(0xFFECECF1)
    val WorkingYellow = Color(0xFFF9A825)
    val AvailableGreen = Color(0xFF43A047)
    val NeedsInputRed = Color(0xFFE53935)
    val AvatarBlue = Color(0xFF5B8DEF)
    val AvatarTeal = Color(0xFF26A69A)
    val AvatarOrange = Color(0xFFEF6C00)
    val AvatarBrown = Color(0xFF8D6E63)
    val DrawerIconGrey = Color(0xFF4B5563)
    val SelectedChipText = Color(0xFFC2410C)
    val UnselectedChipText = Color(0xFF33353A)
    val CurrentRowBackground = Color(0xFFFFF1E6)
    val DrawerDivider = Color(0xFFE8E8EC)
    val SearchHighlight = Color(0x99FFEB3B)
    val SearchCurrentHighlight = Color(0xFFFF9800)
    val FileIconBackground = Color(0xFFEAF2FF)
    val FileIconBlue = Color(0xFF2B7FFF)
    val PlayerGradientPink = Color(0xFFEC4899)
    val PlayerGradientPurple = Color(0xFF8B5CF6)
    val PlayerGradientBlue = Color(0xFF4F46E5)
    val PlayerTrackUnplayed = Color(0xFFE4E1F0)
    val ContextRingUsed = Color(0xFFE85D5D)
    val ContextRingAvailable = Color(0xFFBFE6F2)
}
