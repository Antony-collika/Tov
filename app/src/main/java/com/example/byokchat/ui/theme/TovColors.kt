package com.example.byokchat.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Tov colour tokens that do NOT change with the theme (fresh themes v2,
 * 30/11/2026).
 *
 * Everything that differs between Light and Dark lives in the Material3
 * colour scheme in Color.kt and is read via `MaterialTheme.colorScheme` —
 * that is what makes the two themes stay in sync. This object only keeps
 * colours that mean the same thing in both themes: member colours, status
 * colours, the search highlight, and the mini-player steel gradient.
 *
 * No purple anywhere (Duy 29/11/2026: purple was only inherited from the
 * old app, never a design choice). Main's old purple avatar colour is now
 * slate grey ([AvatarSlate]).
 *
 * The old 38-token palette from the mobile-app-design trial is gone here on
 * purpose: those values were the old colours, kept verbatim only so the
 * trial changed nothing visible. The fresh themes replace them.
 */
object TovColors {
    // Semantic colours — theme-independent (spec §2.6, same 4 values in
    // all 5 themes). The M3 error role in each light scheme maps to
    // SemanticError; the tokens below are for places that need the
    // semantic meaning directly (badges, status lines) instead of a
    // scheme role.
    val SemanticSuccess = Color(0xFF16A34A)
    val SemanticWarning = Color(0xFFF59E0B)
    val SemanticError = Color(0xFFEF4444)
    val SemanticInfo = Color(0xFF3B82F6)

    // Member colours — one per member, stable across runs (hash of id).
    val AvatarBlue = Color(0xFF5B8DEF)
    val AvatarTeal = Color(0xFF26A69A)
    val AvatarOrange = Color(0xFFEF6C00)
    val AvatarBrown = Color(0xFF8D6E63)
    val AvatarSlate = Color(0xFF5F6B76)

    // Status colours (design-tokens Rule 5: semantic colours for status).
    val StatusWorking = Color(0xFFF9A825)
    val StatusAvailable = Color(0xFF43A047)
    val StatusNeedsInput = Color(0xFFE53935)
    // Waiting: a mid steel tone that reads on both the light and the dark
    // page. memberStatusColor is a plain function (not @Composable), so it
    // cannot read MaterialTheme — hence one fixed value for both themes.
    val StatusWaiting = Color(0xFF6E93AD)

    // "Running" pill — success semantics, same in both themes.
    val BadgeBackground = Color(0xFFE6F4EA)
    val BadgeText = Color(0xFF137333)

    // Search highlight — functional, same in both themes.
    val SearchHighlight = Color(0x99FFEB3B)
    val SearchCurrentHighlight = Color(0xFFFF9800)
    // Text on the search highlight — the highlight itself is a fixed
    // yellow/orange, so the text on it stays black in both themes (no
    // scheme role is black in Light and Dark).
    val OnSearchHighlight = Color(0xFF000000)

    // Image viewer — full-screen photo backdrop, black in both themes: no
    // scheme role is pure black in Light and Dark (Light inverseSurface
    // is #2E3134, Dark background #17191C), and a photo viewer is black
    // by convention. The close icon on it stays white for the same reason.
    val ViewerBackground = Color(0xFF000000)
    val OnViewerBackground = Color(0xFFFFFFFF)

    // Initial letter on a member's fixed avatar colour — stays white in
    // both themes (the avatar colours are theme-independent).
    val OnAvatarColor = Color(0xFFFFFFFF)

    // White ring separating a small coloured element from what sits
    // behind it (slider thumb, status dot, context-ring thumb) — stays
    // white in both themes.
    val RingWhite = Color(0xFFFFFFFF)

    // Mini-player slider — a steel tonal gradient (was pink → purple → blue;
    // purple is gone). Values are fixed because the gradient is drawn from
    // top-level constants.
    val PlayerGradientLight = Color(0xFF8FB3CC)
    val PlayerGradientMid = Color(0xFF5B84A6)
    val PlayerGradientDark = Color(0xFF3D5A73)
    val PlayerTrackUnplayed = Color(0xFF9AA3AD)
    val PlayerThumb = Color(0xFF8FB3CC)
}
