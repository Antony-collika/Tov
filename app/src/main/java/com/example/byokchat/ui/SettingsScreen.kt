package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.R
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import com.example.byokchat.tools.ToolMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.byokchat.ui.theme.tovExtraColors

/**
 * Settings (UI round 27/11/2026, per dac-ta-settings.md): grouped cards —
 * Connections, Intelligence, Capabilities, Data & Storage, Appearance —
 * each card opens its detail screen; no controls inline on this screen.
 * Badge counts and summaries are real data from the device, never the
 * mockup's sample values. Diagnostics was removed 27/11/2026 (spec §3).
 * Notes & to-dos sits in Intelligence, below the System prompt card
 * (Duy's decision 27/11/2026).
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onProviders: () -> Unit,
    onTools: () -> Unit,
    onNotes: () -> Unit,
    onRequestPanel: () -> Unit,
    onWebSearch: () -> Unit,
    onStorage: () -> Unit,
    onAppearance: () -> Unit,
    onBackup: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.container
    val settings = container.settings
    val theme by settings.themeMode.collectAsState()
    // Theme -> asset mapping (renamed 03/12/2026, was `isOcean`): Ocean,
    // Forest, Ember and Light all draw art behind Settings, same as
    // SettingsBackground.
    val backgroundRes = when (theme) {
        ThemeMode.LIGHT -> R.drawable.band_light
        ThemeMode.OCEAN -> R.drawable.band_ocean
        ThemeMode.FOREST -> R.drawable.band_forest
        ThemeMode.EMBER -> R.drawable.band_ember
        else -> null
    }
    val hasArtBackground = backgroundRes != null
    val surface = MaterialTheme.colorScheme.surface
    val providers by settings.providers.collectAsState()
    val searchProvider by settings.searchProvider.collectAsState()
    val searchKey by settings.searchApiKey.collectAsState()
    val youtubeKey by settings.youtubeApiKey.collectAsState()
    val playgroundUris by settings.playgroundUris.collectAsState()
    val sessionStorageUri by settings.sessionStorageUri.collectAsState()
    // Reading the folder name touches the document provider, so it is done off the main thread.
    // Giá trị đầu lấy từ URI đã lưu (tên suy từ URI) để dòng tóm tắt
    // "Playground: ./tên" hiện ngay từ khung hình đầu thay vì trống rồi
    // mới nhảy ra; tên thật về sau qua IO.
    val playgroundPaths by produceState<List<String>>(
        playgroundUris.map { "./${container.fs.fallbackRootName(it)}" }.filter { it != "./" },
        playgroundUris,
    ) {
        value = withContext(Dispatchers.IO) { container.fs.playgroundDisplayPaths() }
    }
    val sessionPath by produceState<String?>(null, sessionStorageUri) {
        value = withContext(Dispatchers.IO) { container.fs.displaySessionPath() }
    }
    // Enabled tools = every registered tool whose mode is not Off. The
    // registry reads the live prefs, so touch the collected map to
    // recompose when a tool is toggled in Manage tools.
    val toolPrefs by container.toolPrefs.prefs.collectAsState()
    @Suppress("UNUSED_VARIABLE") val touchToolPrefs = toolPrefs.size
    val enabledToolCount = container.registry.all.count { container.registry.mode(it) != ToolMode.OFF }

    // Ocean (spec §4, D16): the waves ARE the screen's background — the
    // full-height image fills the whole screen behind the Scaffold, so
    // it shows behind the top bar and the scrolling cards too. There is
    // NO top band and NO scrim fading to white: the content scrolls ON
    // the waves, so no text is ever covered by a band. The page
    // background behind the waves is the theme background token (pale
    // blue for Ocean), NOT plain white. Forest is the same with its
    // hills and two pines (band_forest, Duy 03/12/2026). Light/Dark are
    // identical to before (no waves, opaque surface everywhere).
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (backgroundRes != null) {
            // CachedVectorImage (ChatBackground.kt, Duy 05/12/2026):
            // every screen that draws a band background goes through the
            // RAM + disk bitmap cache, so the heavy Ember art (band_ember,
            // 41 gradients) is rendered once and reused — never
            // re-rasterised on every entry. Same helper the Settings
            // sub-screens use (SettingsBackground).
            CachedVectorImage(
                drawableRes = backgroundRes,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else surface,
            topBar = {
            // Status-bar inset: the title row must not sit tight against
            // the phone status bar (on-device check 27/11/2026).
            Column(Modifier.statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Text(
                        "Settings",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                // Không có vạch ngăn dưới tiêu đề (Duy 03/12/2026): vạch mỏng
                // làm thẻ cuộn lên trông như bị nuốt xuống dưới nó.
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().background(Color.Transparent).padding(padding)
                // Không chừa hở trên (Duy 03/12/2026): thẻ cuộn lên bị cắt
                // trực tiếp ở mép trên như ở mép dưới, không vạch ngăn, không khoảng hở.
                .padding(start = 16.dp, end = 16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // Round 2 (D28, Duy 02/12/2026): the first section sits
            // closer to the title — 8dp above its label instead of 18dp.
            SettingsSectionTitle("Connections", hasArtBackground, topPadding = 8.dp)
            SettingsCard(
                title = "AI providers",
                icon = Icons.Filled.AutoAwesome,
                badge = "${providers.size} configured",
                summary = if (providers.isEmpty()) "No providers yet" else providers.joinToString(", ") { it.name },
                onClick = onProviders,
            )
            SettingsCard(
                title = "Web search",
                icon = Icons.Filled.Search,
                summary = (when (searchProvider) {
                    "TAVILY" -> "Tavily"
                    "DUCKDUCKGO" -> "DuckDuckGo"
                    "SERPER" -> "Serper"
                    else -> "Brave Search"
                }) +
                    when {
                        searchProvider == "DUCKDUCKGO" -> " · No API key needed"
                        searchKey.isBlank() -> " · No API key — web search is not offered"
                        else -> " · API key saved"
                    } +
                    if (youtubeKey.isBlank()) " · No YouTube key" else " · YouTube key saved",
                onClick = onWebSearch,
            )
            SettingsCard(
                title = "Storage & AI workspace",
                icon = Icons.Filled.Folder,
                summary = when {
                    playgroundUris.isEmpty() -> "No folder chosen"
                    playgroundUris.size > 3 -> "Playground: ${playgroundUris.size} folders · Storage: ${sessionPath ?: "not chosen"}"
                    sessionStorageUri == null -> "Playground: ${playgroundPaths.joinToString(", ")} · Storage: not chosen"
                    else -> "Playground: ${playgroundPaths.joinToString(", ")} · Storage: ${sessionPath ?: "Folder selected"}"
                },
                onClick = onStorage,
            )
            SettingsSectionTitle("Intelligence", hasArtBackground)
            SettingsCard(
                title = "System prompt & request panel",
                icon = Icons.Filled.Description,
                summary = "System prompt, context and history",
                onClick = onRequestPanel,
            )
            SettingsCard(
                title = "Notes & to-dos",
                icon = Icons.Filled.CheckCircle,
                summary = "See what the AI has saved for you",
                onClick = onNotes,
            )
            SettingsSectionTitle("Capabilities", hasArtBackground)
            SettingsCard(
                title = "Manage tools",
                icon = Icons.Filled.Settings,
                badge = "$enabledToolCount enabled",
                summary = "Enable/Disable tools and permission.",
                onClick = onTools,
            )
            SettingsSectionTitle("Data & Storage", hasArtBackground)
            SettingsCard(
                title = "Backup",
                icon = Icons.Filled.Backup,
                summary = "Save your providers and keys, sub-agents, chats and tool edits into one encrypted file",
                onClick = onBackup,
            )
            SettingsSectionTitle("Appearance", hasArtBackground)
            SettingsCard(
                title = "Appearance",
                icon = Icons.Filled.Palette,
                summary = "Theme: ${theme.label}",
                onClick = onAppearance,
            )
            // Đáy cuộn (03/12/2026): khoảng trống NẰM TRONG khung cuộn, như
            // màn Members — thẻ cuối nằm hẳn trên dải đáy, không bị nuốt.
            Spacer(Modifier.height(16.dp))
        }
    }
    }
}

/**
 * A Settings group title: 13sp bold, 16dp above (8dp for the first
 * group, so the first card sits closer to the title), 6dp below.
 * Ocean (D16): dark navy (onSurface), as in the sample — NOT the bright
 * primary blue the old code used. Other themes keep primary.
 * Round 2 (D28, Duy 02/12/2026): the old 18dp above every group made
 * the gap from the "Settings" title to the first card far larger than
 * the 8dp the other screens use — tightened for consistency.
 */
@Composable
private fun SettingsSectionTitle(text: String, hasArtBackground: Boolean = false, topPadding: Dp = 16.dp) {
    Text(
        text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp,
        color = if (hasArtBackground) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = topPadding, bottom = 6.dp),
    )
}

/**
 * One Settings card, per the mockup: 1dp #E6E4EA border, 16dp corners,
 * 14dp vertical / 16dp left inner padding, 10dp below; title 16sp bold
 * on one line, summary 13sp #6B7280 / 1.3 line height, 2dp below the
 * title, optional badge right after the title (green in Light/Dark,
 * blue in Ocean — from the theme's extra tokens, never hardcoded).
 *
 * The chevron lives in its own fixed 32dp zone at the card's right edge,
 * vertically centred across the full card height. The text column
 * (weight 1f) ends before that zone, so text never runs under the
 * chevron or gets cut mid-word (on-device bug 27/11/2026: "how mu[ch]",
 * "sub-agen[ts]", "encrypted f[ile]").
 */
/**
 * Round 2 (02/12/2026): the sample cards have a small leading icon —
 * the old cards had none, which made them look plain next to the sample.
 * The icon sits in its own fixed 36dp zone at the card's left edge,
 * vertically centred, tinted onSurfaceVariant like the sample.
 */
@Composable
private fun SettingsCard(title: String, summary: String, badge: String? = null, icon: ImageVector, onClick: () -> Unit) {
    val extras = tovExtraColors()
    // Card transparency (Duy 02/12/2026, D21): the card is slightly
    // translucent, so the theme background shows through a little as in
    // the sample. The user can adjust it in Appearance.
    val cardAlpha by LocalContext.current.container.settings.cardTransparency.collectAsState()
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        shape = TovShapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = cardAlpha),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp)) {
            Box(
                modifier = Modifier.width(36.dp).align(Alignment.CenterVertically),
                contentAlignment = Alignment.CenterStart,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (badge != null) {
                        Text(
                            badge,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = extras.settingsBadgeText,
                            maxLines = 1,
                            modifier = Modifier.background(extras.settingsBadgeBackground, TovShapes.button)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    summary,
                    fontSize = 13.sp,
                    lineHeight = 16.9.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Box(
                modifier = Modifier.width(32.dp).align(Alignment.CenterVertically),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}
