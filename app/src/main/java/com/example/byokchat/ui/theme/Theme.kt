package com.example.byokchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.example.byokchat.data.ThemeMode

@Composable
fun ByokTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    // App-owned themes (Duy 29/11/2026): Light, Dark, Ocean, Forest
    // and Ember are chosen in-app and never follow the Android system
    // mode; dynamic color stays OFF, so the system wallpaper palette
    // can never override Tov's colours. A stored SYSTEM choice maps
    // to Light (MainActivity).
    // The schemes live in Color.kt, the extra theme colours in
    // TovExtraColors.kt.
    val (scheme, extras) = when (mode) {
        ThemeMode.DARK -> TovDarkColorScheme to TovDarkExtraColors
        ThemeMode.OCEAN -> TovOceanColorScheme to TovOceanExtraColors
        ThemeMode.FOREST -> TovForestColorScheme to TovForestExtraColors
        ThemeMode.EMBER -> TovEmberColorScheme to TovEmberExtraColors
        else -> TovLightColorScheme to TovLightExtraColors
    }
    CompositionLocalProvider(LocalTovExtraColors provides extras) {
        MaterialTheme(colorScheme = scheme, shapes = TovMaterialShapes, content = content)
    }
}
