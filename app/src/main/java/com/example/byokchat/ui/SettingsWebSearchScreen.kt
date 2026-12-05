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
import com.example.byokchat.ui.theme.TovShapes

/**
 * Màn chi tiết "Web search" (rebuilt 05/12/2026, Sub-agent pattern): a
 * short list of cards — rows only, no inline fields, no explanation
 * paragraphs. Tapping a row opens a bottom sheet to edit. Data flow
 * unchanged: the engine switch and the keys still come from
 * SettingsRepository, and the key shown always belongs to the engine
 * currently selected (DuckDuckGo needs no key).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsWebSearchScreen(onBack: () -> Unit) {
    val settings = LocalContext.current.container.settings
    val searchProvider by settings.searchProvider.collectAsState()
    // The key flow always holds the key of the engine currently
    // selected — switching engine swaps the key shown, as before.
    val searchKey by settings.searchApiKey.collectAsState()
    val youtubeKey by settings.youtubeApiKey.collectAsState()
    var openSheet by remember { mutableStateOf<WebSearchSheet?>(null) }

    val engines = listOf("BRAVE" to "Brave", "TAVILY" to "Tavily", "DUCKDUCKGO" to "DuckGo", "SERPER" to "Serper")
    val engineLabel = engines.firstOrNull { it.first == searchProvider }?.second ?: searchProvider
    val keyValue = when {
        searchProvider == "DUCKDUCKGO" -> "Not needed"
        searchKey.isBlank() -> "Not set"
        else -> "Set · ••••••••"
    }
    val youtubeValue = if (youtubeKey.isBlank()) "Not set" else "Set · ••••••••"

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Web search") },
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
                SectionTitle("Search")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingsRow(title = "Search engine", value = engineLabel) {
                            openSheet = WebSearchSheet.ENGINE
                        }
                        SettingsRowDivider()
                        if (searchProvider == "DUCKDUCKGO") {
                            // DuckDuckGo needs no API key, so there is
                            // nothing to edit — the row is not tappable.
                            SettingsRow(title = "Search API key", value = keyValue, onClick = null)
                        } else {
                            SettingsRow(title = "Search API key", value = keyValue) {
                                openSheet = WebSearchSheet.KEY
                            }
                        }
                    }
                }
                SectionTitle("YouTube")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingsRow(title = "YouTube Data API key", value = youtubeValue) {
                            openSheet = WebSearchSheet.YOUTUBE_KEY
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
            WebSearchSheet.ENGINE -> SettingsChoiceSheet(
                title = "Search engine",
                options = engines.map { it.second },
                selected = engineLabel,
                onSelect = { label ->
                    engines.firstOrNull { it.second == label }?.let { settings.setSearchProvider(it.first) }
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            WebSearchSheet.KEY -> SettingsTextFieldSheet(
                title = "Search API key",
                initialText = searchKey,
                label = "Your search service API key",
                password = true,
                onSave = { settings.setSearchApiKey(it.trim()); openSheet = null },
                onDismiss = { openSheet = null },
            )
            WebSearchSheet.YOUTUBE_KEY -> SettingsTextFieldSheet(
                title = "YouTube Data API key",
                initialText = youtubeKey,
                label = "Your YouTube Data API v3 key",
                password = true,
                onSave = { settings.setYoutubeApiKey(it.trim()); openSheet = null },
                onDismiss = { openSheet = null },
            )
            null -> {}
        }
    }
}

private enum class WebSearchSheet { ENGINE, KEY, YOUTUBE_KEY }
