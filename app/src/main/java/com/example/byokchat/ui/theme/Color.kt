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
 * Light: page #FFFFFF, cards white, text #1F2225.
 * Light is bright white like ChatGPT / DeepSeek / Claude (Duy 30/11/2026,
 * from pixel samples of the three apps — near-pure white, no blue tint):
 * page and surface are #FFFFFF, containers are neutral grey (R=G=B),
 * input box #F4F4F4 like ChatGPT. Cards stay white and stay readable
 * because they already carry a 1dp outlineVariant border.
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
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1F2225),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2225),
    surfaceVariant = Color(0xFFE9E9E9),
    onSurfaceVariant = Color(0xFF5B6470),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF5F5F5),
    surfaceContainerHigh = Color(0xFFF4F4F4),
    surfaceContainerHighest = Color(0xFFE8E8E8),
    outline = Color(0xFFD1D1D1),
    outlineVariant = Color(0xFFE6E6E6),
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

/**
 * Forest theme ("Natural & Balanced", Duy 01/12/2026): the green theme.
 * Built the same way as Ocean (light scheme, tinted neutrals, one
 * dominant colour used selectively — principles A–D, 01/12/2026).
 * Page #F4F6EB (the pale green from the Welcome sample), white surfaces,
 * near-black text like Light, dark-green primary #28513E with mid-green
 * secondary #4E6E52 and light-green tertiary #9DB493. Semantic colours
 * stay the same across themes (principle C): error #EF4444 as in Ocean.
 * Only the Welcome background art exists so far (welcome_forest, Duy
 * 03/12/2026); a chat with messages is the plain scheme background.
 */
val TovForestColorScheme = lightColorScheme(
    primary = Color(0xFF28513E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE8D2),
    onPrimaryContainer = Color(0xFF1E3D2E),
    secondary = Color(0xFF4E6E52),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3EDE0),
    onSecondaryContainer = Color(0xFF1E3D2E),
    tertiary = Color(0xFF9DB493),
    onTertiary = Color(0xFF1E3D2E),
    tertiaryContainer = Color(0xFFE9F1E4),
    onTertiaryContainer = Color(0xFF243D2A),
    background = Color(0xFFF4F6EB),
    onBackground = Color(0xFF1F2225),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2225),
    surfaceVariant = Color(0xFFE9EEE5),
    onSurfaceVariant = Color(0xFF5A6B5E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFBF7),
    surfaceContainer = Color(0xFFF5F8F1),
    surfaceContainerHigh = Color(0xFFE9EFE4),
    surfaceContainerHighest = Color(0xFFDCE8D2),
    outline = Color(0xFFC9D6C6),
    outlineVariant = Color(0xFFE2EAE0),
    error = Color(0xFFEF4444),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDECEA),
    onErrorContainer = Color(0xFF7A1F1A),
    inverseSurface = Color(0xFF1E3D2E),
    inverseOnSurface = Color(0xFFE9F1E4),
    inversePrimary = Color(0xFF9DB493),
)

/**
 * Ember theme ("Warm & Energetic", Duy 01/12/2026): the red theme.
 * Built the same way as Ocean/Forest (light scheme, tinted neutrals,
 * one dominant colour used selectively — principles A–D, 01/12/2026).
 * Page #FFE7CF (the cream from the Welcome fire art), white surfaces,
 * near-black text like Light. Polychromatic, not monochrome (Duy
 * 01/12/2026): deep terracotta-brown primary #8F2D22 with dusty-blue
 * secondary and warm-amber tertiary, plus the flame oranges in the art.
 * Primary is the DARKEST Ember tone, browned (#D93420 mixed 40% toward
 * #1F2225) so it stays visibly distinct from Error #EF4444 (principle
 * C — Ember is easy to confuse with Error). Semantic colours stay the
 * same across themes (principle C): error #EF4444 as in Ocean/Forest.
 * Secondary #647687 is the dusty blue darkened from #7A8BA0 so white
 * on it passes WCAG AA (4.68:1; #7A8BA0 was 3.48:1).
 * Only the Welcome background art exists so far (welcome_ember, Duy
 * 04/12/2026); a chat with messages is the plain scheme background.
 */
val TovEmberColorScheme = lightColorScheme(
    primary = Color(0xFF8F2D22),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDCC3),
    onPrimaryContainer = Color(0xFF5C1F16),
    secondary = Color(0xFF647687),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E8EE),
    onSecondaryContainer = Color(0xFF33404F),
    tertiary = Color(0xFFC08A3E),
    onTertiary = Color(0xFF2E2110),
    tertiaryContainer = Color(0xFFF7E8C8),
    onTertiaryContainer = Color(0xFF4A3410),
    background = Color(0xFFFFE7CF),
    onBackground = Color(0xFF1F2225),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2225),
    surfaceVariant = Color(0xFFFBEEDF),
    onSurfaceVariant = Color(0xFF7A6A5E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFBF5),
    surfaceContainer = Color(0xFFFFF7EC),
    surfaceContainerHigh = Color(0xFFFBEEDC),
    surfaceContainerHighest = Color(0xFFF5E3CE),
    outline = Color(0xFFE5CDB8),
    outlineVariant = Color(0xFFF2E3D2),
    error = Color(0xFFEF4444),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDECEA),
    onErrorContainer = Color(0xFF7A1F1A),
    inverseSurface = Color(0xFF8F2D22),
    inverseOnSurface = Color(0xFFFFE7CF),
    inversePrimary = Color(0xFFFFB17B),
)

/**
 * Ocean theme ("Calm & Trustworthy", Duy 01–02/12/2026): the blue theme.
 * Sampled from the reference images (medium confidence, ±3 — spec §2.3).
 * Light scheme: pale blue-white page, white surfaces, navy text, blue
 * primary with teal secondary and amber tertiary. The chat background is
 * LIGHT like Welcome (Duy 02/12/2026, spec D15): the dark navy chat bg
 * in the reference was an AI inconsistency — only the bubble + wave
 * ideas come from the chat sample. Members is a plain themed screen
 * (Duy 02/12/2026: all Ocean Members changes reverted).
 * FIX 02/12/2026 (D16): background is sampled from the sample PAGE
 * (#E8EEFC, clear pale blue), NOT from a card background (#F3F6FD was
 * near-white and wrong). Input box #E5ECF9 matches the approved chat
 * image's input area.
 */
val TovOceanColorScheme = lightColorScheme(
    primary = Color(0xFF3160A8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE8F7),
    onPrimaryContainer = Color(0xFF0D3F64),
    secondary = Color(0xFF237C78),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8EDEB),
    onSecondaryContainer = Color(0xFF0F3D3A),
    tertiary = Color(0xFFD49A48),
    onTertiary = Color(0xFF2E2110),
    tertiaryContainer = Color(0xFFF7E8C8),
    onTertiaryContainer = Color(0xFF4A3410),
    background = Color(0xFFE8EEFC),
    onBackground = Color(0xFF16324A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF16324A),
    surfaceVariant = Color(0xFFE7EFFA),
    onSurfaceVariant = Color(0xFF5B7285),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    // Round 2 (02/12/2026): a very pale blue tint, not pure white — the
    // sample's cards are pale blue-white, and pure white cards looked
    // flat against the pale blue page.
    surfaceContainerLow = Color(0xFFF4F8FE),
    surfaceContainer = Color(0xFFF5F8FD),
    surfaceContainerHigh = Color(0xFFE5ECF9),
    surfaceContainerHighest = Color(0xFFDCE8F7),
    outline = Color(0xFFC9D6E4),
    outlineVariant = Color(0xFFE2EAF3),
    error = Color(0xFFEF4444),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDECEA),
    onErrorContainer = Color(0xFF7A1F1A),
    inverseSurface = Color(0xFF0D3F64),
    inverseOnSurface = Color(0xFFEAF1F8),
    inversePrimary = Color(0xFFAFC9EA),
)
