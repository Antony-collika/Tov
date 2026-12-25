package com.example.byokchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.ProviderType
import com.example.byokchat.ui.theme.TovShapes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(onBack: () -> Unit, onAdd: (ProviderType) -> Unit, onEdit: (String) -> Unit) {
    val settings = LocalContext.current.container.settings
    val providers by settings.providers.collectAsState()
    val cardAlpha by settings.cardTransparency.collectAsState()
    var addMenu by remember { mutableStateOf(false) }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TovTopBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("AI providers") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { addMenu = true }) {
                                Icon(Icons.Default.Add, contentDescription = "Add provider")
                            }
                            DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                                ProviderType.entries.forEach { t ->
                                    DropdownMenuItem(text = { Text(t.label) }, onClick = { addMenu = false; onAdd(t) })
                                }
                            }
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                if (providers.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            Text("Tap + in the top corner to add an AI provider.")
                        }
                    }
                } else {
                    items(providers, key = { it.id }) { p: ProviderConfig ->
                        Surface(
                            onClick = { onEdit(p.id) },
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                            shape = TovShapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = cardAlpha),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            ListItem(
                                modifier = Modifier.fillMaxWidth(),
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                headlineContent = { Text(p.name) },
                                supportingContent = {
                                    Text(
                                        p.type.label +
                                            if (p.apiKey.isBlank() && p.type != ProviderType.CUSTOM) " · missing API key" else ""
                                    )
                                },
                            )
                        }
                    }
                }
            }
    }
    }
}
