package com.example.byokchat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode

/** Màn chi tiết "Appearance" (Đợt 7): nút chọn theme dời nguyên từ SettingsScreen cũ. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAppearanceScreen(onBack: () -> Unit) {
    val settings = LocalContext.current.container.settings
    val theme by settings.themeMode.collectAsState()
    // Card transparency (Duy 02/12/2026, D21): how much of the theme
    // background shows through the Settings / Members cards.
    val cardAlpha by settings.cardTransparency.collectAsState()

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
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("Theme", style = MaterialTheme.typography.titleSmall)
                // App-owned themes (Duy 29/11/2026): only Light/Dark/
                // Ocean/Forest/Ember are offered. The old System choice
                // is gone — the colours never follow the Android system
                // mode. A stored SYSTEM value still maps to Light in
                // MainActivity, so existing installs keep working.
                val appModes = ThemeMode.entries.filter { it != ThemeMode.SYSTEM }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    appModes.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = theme == mode,
                            onClick = { settings.setThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = appModes.size),
                            label = { Text(mode.label) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("Card transparency", style = MaterialTheme.typography.titleSmall)
                Text(
                    "How much of the theme background shows through the cards.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                val transparencyOptions = listOf(
                    "Solid" to 1f,
                    "Soft" to 0.88f,
                    "Clear" to 0.72f,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    transparencyOptions.forEachIndexed { index, (label, alpha) ->
                        SegmentedButton(
                            selected = cardAlpha == alpha,
                            onClick = { settings.setCardTransparency(alpha) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = transparencyOptions.size),
                            label = { Text(label) },
                        )
                    }
                }
                // Đáy cuộn (03/12/2026): khoảng trống NẰM TRONG khung cuộn,
                // như màn Members — mục cuối nằm hẳn trên dải đáy.
                Spacer(Modifier.height(16.dp))
            }
    }
    }
}
