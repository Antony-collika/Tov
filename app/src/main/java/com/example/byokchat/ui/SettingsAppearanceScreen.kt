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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAppearanceScreen(onBack: () -> Unit) {
    val settings = LocalContext.current.container.settings
    val theme by settings.themeMode.collectAsState()
    val cardAlpha by settings.cardTransparency.collectAsState()
    var openSheet by remember { mutableStateOf<AppearanceSheet?>(null) }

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
                TovTopBar(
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
                Spacer(Modifier.height(16.dp))
            }
        }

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
