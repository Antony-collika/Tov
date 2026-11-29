package com.example.byokchat.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Tov colour schemes (fresh Light & Dark, 30/11/2026).
 *
 * Built from scratch from the v2 mockup — the old palette was never a design
 * intent (there has never been a UI spec in this project's history), so all
 * old values are ignored here. One accent only: a restrained steel blue.
 * No purple anywhere — purple was only inherited from the old app.
 *
 * Light: page #F3F4F5, cards white, text #1F2225.
 * Dark: page #17191C, cards #212428, text #F0F1F2.
 * Dark roles are chosen per role (design-tokens Rule 3: shift, don't invert)
 * — the accent lightens in Dark (#8FB3CC) instead of staying dark (#3D5A73),
 * so it keeps contrast on the dark page.
 *
 * These are app-owned themes: they never follow the Android system mode and
 * dynamic color stays OFF (see Theme.kt).
 */
val TovLightColorScheme = lightColorScheme(
    primary = Color(0xFF3D5A73),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7E3EC),
    onPrimaryContainer = Color(0xFF1B3245),
    secondary = Color(0xFF5B7285),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E9ED),
    onSecondaryContainer = Color(0xFF243441),
    tertiary = Color(0xFF4A6B7C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDCE6EC),
    onTertiaryContainer = Color(0xFF1E303C),
    background = Color(0xFFF3F4F5),
    onBackground = Color(0xFF1F2225),
    surface = Color(0xFFF3F4F5),
    onSurface = Color(0xFF1F2225),
    surfaceVariant = Color(0xFFE4E7EA),
    onSurfaceVariant = Color(0xFF5B6470),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEDEFF1),
    surfaceContainerHigh = Color(0xFFE7EAEC),
    surfaceContainerHighest = Color(0xFFDFE3E6),
    outline = Color(0xFFC9CFD6),
    outlineVariant = Color(0xFFE0E4E8),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF2E3134),
    inverseOnSurface = Color(0xFFF0F1F2),
    inversePrimary = Color(0xFF8FB3CC),
)

val TovDarkColorScheme = darkColorScheme(
    primary = Color(0xFF8FB3CC),
    onPrimary = Color(0xFF0F2231),
    primaryContainer = Color(0xFF24455C),
    onPrimaryContainer = Color(0xFFD7E3EC),
    secondary = Color(0xFFA9BFCF),
    onSecondary = Color(0xFF12222E),
    secondaryContainer = Color(0xFF2C3E4C),
    onSecondaryContainer = Color(0xFFD5E1E9),
    tertiary = Color(0xFF93B0C2),
    onTertiary = Color(0xFF0F2231),
    tertiaryContainer = Color(0xFF243C4A),
    onTertiaryContainer = Color(0xFFDCE6EC),
    background = Color(0xFF17191C),
    onBackground = Color(0xFFF0F1F2),
    surface = Color(0xFF17191C),
    onSurface = Color(0xFFF0F1F2),
    surfaceVariant = Color(0xFF2A2E33),
    onSurfaceVariant = Color(0xFFA7AEB6),
    surfaceContainerLowest = Color(0xFF101214),
    surfaceContainerLow = Color(0xFF212428),
    surfaceContainer = Color(0xFF26292E),
    surfaceContainerHigh = Color(0xFF2C3036),
    surfaceContainerHighest = Color(0xFF33373D),
    outline = Color(0xFF454C55),
    outlineVariant = Color(0xFF2C3138),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    inverseSurface = Color(0xFFE8EAED),
    inverseOnSurface = Color(0xFF1F2225),
    inversePrimary = Color(0xFF3D5A73),
)
