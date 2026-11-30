package com.example.byokchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

@Composable
fun ByokTheme(dark: Boolean, content: @Composable () -> Unit) {
    // App-owned themes (Duy 29/11/2026): Light & Dark are chosen in-app and
    // never follow the Android system mode; dynamic color stays OFF, so the
    // system wallpaper palette can never override Tov's colours.
    // The schemes live in Color.kt (TovLightColorScheme / TovDarkColorScheme).
    val scheme = if (dark) TovDarkColorScheme else TovLightColorScheme
    MaterialTheme(colorScheme = scheme, typography = TovTypography, shapes = TovMaterialShapes, content = content)
}
