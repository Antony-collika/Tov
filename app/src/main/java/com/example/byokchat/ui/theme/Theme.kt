package com.example.byokchat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

@Composable
fun ByokTheme(dark: Boolean, content: @Composable () -> Unit) {
    // Dynamic color is OFF (trial mobile-app-design, 29/11/2026): the app
    // uses fixed Material3 schemes, so the system wallpaper palette can
    // no longer override Tov's settled Light colours on Android 12+.
    // Mapping the full Tov palette into a custom ColorScheme is separate
    // work (the Dark mapping is not settled yet — see design report §4.3),
    // not this trial.
    val scheme = if (dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = scheme, content = content)
}
