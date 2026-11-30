package com.example.byokchat.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Tov type scale (30/11/2026, Duy picked from the visual preview).
 *
 * Only the 8 sizes the app actually uses — similar sizes merged into one.
 * The full 15-style M3 scale was rejected: the biggest display sizes and
 * the rarely-used ones are not used anywhere in the app.
 *
 * Values are the M3 defaults for these slots, so wiring this in changes
 * nothing on screen at first; the point is that every size now has one
 * named home, and changing a size here changes it everywhere it is used.
 *
 * 1. Big title 28sp — headlineMedium — "Hi, Welcome"
 * 2. Screen name 22sp — titleLarge — "Members", "Settings"
 * 3. Card title 16sp — titleMedium — card headings (bold at the call site)
 * 4. Large body 16sp — bodyLarge — long readable text
 * 5. Bold label 14sp — labelLarge — button text, tab labels
 * 6. Medium body 14sp — bodyMedium — subtitles, secondary text
 * 7. Small body 12sp — bodySmall — notes, secondary numbers
 * 8. Smallest label 11sp — labelSmall — the tiniest text in the app
 *
 * Odd sizes round to the nearest in-scale size (13.5/13/15 -> 14,
 * 18 -> 16, 20/21 -> 22, 10 -> 11).
 */
val TovTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = 0.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
    ),
)
