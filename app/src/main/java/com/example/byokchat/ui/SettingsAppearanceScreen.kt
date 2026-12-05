package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import com.example.byokchat.ui.theme.TovShapes

/**
 * Màn chi tiết "Appearance" (rebuilt 05/12/2026, Sub-agent pattern): two
 * rows in one card, each opening a choice sheet — no segmented bars
 * (the theme bar wrapped "Ember" mid-word at 360dp) and no explanation
 * paragraph. The values still come from SettingsRepository.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAppearanceScreen(onBack: () -> Unit) {
    val settings = LocalContext.current.container.settings
    val theme by settings.themeMode.collectAsState()
    // Card transparency (Duy 02/12/2026, D21): how much of the theme
    // background shows through the Settings / Members cards.
    val cardAlpha by settings.cardTransparency.collectAsState()
    var openSheet by remember { mutableStateOf<AppearanceSheet?>(null) }

    // App-owned themes (Duy 29/11/2026): only Light/Dark/Ocean/Forest/
    // Ember are offered. The old System choice is gone — the colours
    // never follow the Android system mode.
    val appModes = ThemeMode.entries.filter { it != ThemeMode.SYSTEM }
    val transparencyOptions = listOf(
        "Solid" to 1f,
        "Soft" to 0.88f,
        "Clear" to 0.72f,
    )
    val transparencyLabel =
        transparencyOptions.minByOrNull { (_, alpha) -> kotlin.math.abs(alpha - cardAlpha) }?.first ?: "Solid"

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Appearance") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SectionTitle("Appearance")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingsRow(title = "Theme", value = theme.label) {
                            openSheet = AppearanceSheet.THEME
                        }
                        SettingsRowDivider()
                        SettingsRow(title = "Card transparency", value = transparencyLabel) {
                            openSheet = AppearanceSheet.TRANSPARENCY
                        }
                    }
                }
                // Đáy cuộn (03/12/2026): khoảng trống NẰM TRONG khung cuộn,
                // như màn Members — mục cuối nằm hẳn trên dải đáy.
                Spacer(Modifier.height(16.dp))
            }
        }

        // One overlay at a time.
        when (openSheet) {
            AppearanceSheet.THEME -> SettingsChoiceSheet(
                title = "Theme",
                options = appModes.map { it.label },
                selected = theme.label,
                onSelect = { label ->
                    appModes.firstOrNull { it.label == label }?.let { settings.setThemeMode(it) }
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            AppearanceSheet.TRANSPARENCY -> SettingsChoiceSheet(
                title = "Card transparency",
                options = transparencyOptions.map { it.first },
                selected = transparencyLabel,
                onSelect = { label ->
                    transparencyOptions.firstOrNull { it.first == label }?.let { settings.setCardTransparency(it.second) }
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            null -> {}
        }
    }
}

private enum class AppearanceSheet { THEME, TRANSPARENCY }
