package com.example.byokchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.example.byokchat.data.ThemeMode

@Composable
fun ByokTheme(mode: ThemeMode, content: @Composable () -> Unit) {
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
