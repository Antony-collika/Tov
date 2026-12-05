package com.example.byokchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.example.byokchat.data.MAX_CONSECUTIVE_TOOL_ERRORS_LIMIT
import com.example.byokchat.data.MAX_TOOL_ROUNDS_LIMIT
import com.example.byokchat.data.MIN_CONSECUTIVE_TOOL_ERRORS
import com.example.byokchat.data.MIN_TOOL_ROUNDS
import com.example.byokchat.data.MIN_TOOL_ROUND_TIMEOUT_MINUTES
import com.example.byokchat.container
import com.example.byokchat.tools.Risk
import com.example.byokchat.tools.Tool
import com.example.byokchat.tools.ToolGroup
import com.example.byokchat.tools.ToolMode
import com.example.byokchat.tools.ToolRegistry
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** First sentence of a tool description, cut to [max] characters: the short line shown in the tool list. */
fun shortDescription(description: String, max: Int = 110): String {
    val flat = description.trim().replace(Regex("\\s+"), " ")
    val end = Regex("[.!?](\\s|$)").find(flat)?.range?.first
    val sentence = if (end != null) flat.substring(0, end + 1) else flat
    return if (sentence.length > max) sentence.take(max - 1).trimEnd() + "…" else sentence
}

/** What "Set all" does to every tool of a group. */
private enum class GroupChoice(val label: String) {
    DEFAULTS("Reset to defaults"),
    AUTO("All Auto (delete tools still ask)"),
    ASK("All Ask first"),
    OFF("All Off"),
}

private fun applyToGroup(registry: ToolRegistry, tools: List<Tool>, choice: GroupChoice) {
    tools.forEach { t ->
        val mode = when (choice) {
            GroupChoice.DEFAULTS -> t.defaultMode
            GroupChoice.AUTO -> if (t.risk == Risk.DELETE) ToolMode.ASK else ToolMode.AUTO
            GroupChoice.ASK -> ToolMode.ASK
            GroupChoice.OFF -> ToolMode.OFF
        }
        registry.setMode(t, mode)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    // onOpen is kept for the call site but no longer used: tapping a
    // tool now opens a bottom sheet instead of the tool detail screen
    // (05/12/2026). The detail screen and its route stay in the code
    // for now — see the open point in the report.
    val container = LocalContext.current.container
    val registry = container.registry
    val prefs by container.toolPrefs.prefs.collectAsState()
    val workspaceOk by container.fs.accessible.collectAsState()
    val searchKey by container.settings.searchApiKey.collectAsState()
    val maxToolRounds by container.settings.maxToolRounds.collectAsState()
    val maxConsecutiveToolErrors by container.settings.maxConsecutiveToolErrors.collectAsState()
    val maxToolRoundTimeoutMinutes by container.settings.maxToolRoundTimeoutMinutes.collectAsState()
    var query by remember { mutableStateOf("") }
    var openSheet by remember { mutableStateOf<ToolsSheet?>(null) }

    // The registry reads its data from plain flows, so touch the values that can change to refresh the list.
    @Suppress("UNUSED_VARIABLE") val touch = prefs.size + (if (workspaceOk) 1 else 0) + searchKey.length
    val q = query.trim()
    val groups = ToolGroup.entries.map { group ->
        group to registry.all.filter { t ->
            t.group == group && (q.isEmpty() ||
                registry.effectiveName(t).contains(q, ignoreCase = true) ||
                registry.effectiveDescription(t).contains(q, ignoreCase = true) ||
                t.uid.contains(q, ignoreCase = true))
        }
    }.filter { it.second.isNotEmpty() }

    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text("Manage tools") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                item {
                    // Search is a live filter, not a setting: a solid
                    // card with a borderless field, like the mockup.
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        shape = TovShapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Box(Modifier.weight(1f)) {
                                if (query.isEmpty()) {
                                    Text("Search tools", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                }
                            }
                        }
                    }
                    SectionTitle("Limits")
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                        shape = TovShapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column {
                            SettingsRow(title = "Max tool rounds", value = maxToolRounds.toString()) {
                                openSheet = ToolsSheet.ROUNDS
                            }
                            SettingsRowDivider()
                            SettingsRow(title = "Max consecutive tool errors", value = maxConsecutiveToolErrors.toString()) {
                                openSheet = ToolsSheet.ERRORS
                            }
                            SettingsRowDivider()
                            SettingsRow(title = "Max tool-round timeout", value = "$maxToolRoundTimeoutMinutes min") {
                                openSheet = ToolsSheet.TIMEOUT
                            }
                        }
                    }
                }
                if (groups.isEmpty()) {
                    item {
                        Text(
                            "No tools match.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                groups.forEach { (group, tools) ->
                    item(key = "h_" + group.name) {
                        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { SectionTitle("${group.label} (${tools.size})") }
                            TextButton(onClick = { openSheet = ToolsSheet.SetAll(group) }) { Text("Set all") }
                        }
                    }
                    item(key = "c_" + group.name) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                            shape = TovShapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column {
                                tools.forEachIndexed { index, t ->
                                    val mode = registry.mode(t)
                                    SettingsRow(
                                        title = registry.effectiveName(t),
                                        value = mode.label,
                                        titleFontFamily = FontFamily.Monospace,
                                    ) { openSheet = ToolsSheet.Tool(t.uid) }
                                    if (index != tools.lastIndex) SettingsRowDivider()
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }

        // One overlay at a time.
        when (val sheet = openSheet) {
            ToolsSheet.ROUNDS -> SettingsStepperSheet(
                title = "Max tool rounds",
                value = maxToolRounds,
                min = MIN_TOOL_ROUNDS,
                max = MAX_TOOL_ROUNDS_LIMIT,
                unit = "",
                onDone = { container.settings.setMaxToolRounds(it); openSheet = null },
                onDismiss = { openSheet = null },
            )
            ToolsSheet.ERRORS -> SettingsStepperSheet(
                title = "Max consecutive tool errors",
                value = maxConsecutiveToolErrors,
                min = MIN_CONSECUTIVE_TOOL_ERRORS,
                max = MAX_CONSECUTIVE_TOOL_ERRORS_LIMIT,
                unit = "",
                onDone = { container.settings.setMaxConsecutiveToolErrors(it); openSheet = null },
                onDismiss = { openSheet = null },
            )
            ToolsSheet.TIMEOUT -> SettingsStepperSheet(
                title = "Max tool-round timeout",
                value = maxToolRoundTimeoutMinutes,
                min = MIN_TOOL_ROUND_TIMEOUT_MINUTES,
                // The setting has no upper limit (25/11/2026); the
                // stepper stops at 60 minutes, or at the stored value
                // when that is higher, so an existing value is never
                // clamped away by opening the sheet.
                max = if (maxToolRoundTimeoutMinutes > 60) maxToolRoundTimeoutMinutes else 60,
                unit = "minutes",
                onDone = { container.settings.setMaxToolRoundTimeoutMinutes(it); openSheet = null },
                onDismiss = { openSheet = null },
            )
            is ToolsSheet.SetAll -> {
                val groupTools = groups.firstOrNull { it.first == sheet.group }?.second.orEmpty()
                SettingsChoiceSheet(
                    title = "Set all — ${sheet.group.label}",
                    options = GroupChoice.entries.map { it.label },
                    selected = null,
                    onSelect = { label ->
                        GroupChoice.entries.firstOrNull { it.label == label }?.let { applyToGroup(registry, groupTools, it) }
                        openSheet = null
                    },
                    onDismiss = { openSheet = null },
                )
            }
            is ToolsSheet.Tool -> {
                val tool = registry.tool(sheet.uid)
                if (tool == null) {
                    LaunchedEffect(sheet.uid) { openSheet = null }
                } else {
                    ToolSheet(
                        tool = tool,
                        onEditDescription = { openSheet = ToolsSheet.EditDescription(tool.uid) },
                        onDismiss = { openSheet = null },
                    )
                }
            }
            is ToolsSheet.EditDescription -> {
                val tool = registry.tool(sheet.uid)
                if (tool == null) {
                    LaunchedEffect(sheet.uid) { openSheet = null }
                } else {
                    key(tool.uid) {
                        TwoLevelTextSheet(
                            title = "Description",
                            initialText = registry.effectiveDescription(tool),
                            placeholder = "Description",
                            onDone = { registry.setDescription(tool, it); openSheet = null },
                            onDismiss = { openSheet = null },
                        )
                    }
                }
            }
            null -> {}
        }
    }
}

/** Which overlay is open on the Manage tools screen. */
private sealed class ToolsSheet {
    data object ROUNDS : ToolsSheet()
    data object ERRORS : ToolsSheet()
    data object TIMEOUT : ToolsSheet()
    data class SetAll(val group: ToolGroup) : ToolsSheet()
    data class Tool(val uid: String) : ToolsSheet()
    data class EditDescription(val uid: String) : ToolsSheet()
}

/**
 * One tool: its permission (Auto / Ask / Off — delete tools can only
 * Ask or stay Off, as before), its blocked state, and its description,
 * which can be edited or reset to the original.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolSheet(
    tool: Tool,
    onEditDescription: () -> Unit,
    onDismiss: () -> Unit,
) {
    val container = LocalContext.current.container
    val registry = container.registry
    val prefs by container.toolPrefs.prefs.collectAsState()
    val workspaceOk by container.fs.accessible.collectAsState()
    val mode = registry.mode(tool)
    val hasOverride = prefs[tool.uid]?.description != null
    val blocked = mode != ToolMode.OFF && !registry.isAvailable(tool)
    val blockedReason = if (tool.needsWorkspace && !workspaceOk) "no AI playground folder"
        else tool.unavailableHint ?: "not ready"
    val options = if (tool.risk == Risk.DELETE) listOf(ToolMode.ASK, ToolMode.OFF)
        else ToolMode.entries.toList()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SettingsSheetHeader(registry.effectiveName(tool), onDismiss)
            options.forEach { m ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { registry.setMode(tool, m); onDismiss() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        m.label,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (m == mode) {
                        Text(
                            "✓",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (tool.risk == Risk.DELETE) {
                Text(
                    "Delete tools always ask you first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (blocked) {
                Text(
                    "Blocked: $blockedReason",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Text("Description", style = MaterialTheme.typography.titleSmall)
            Text(
                registry.effectiveDescription(tool),
                style = MaterialTheme.typography.bodyMedium,
            )
            SettingsSheetAction("Edit description", onClick = onEditDescription)
            if (hasOverride) {
                SettingsSheetAction("Use original description") {
                    registry.setDescription(tool, tool.defaultDescription)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ModeBadge(mode: ToolMode, risk: Risk) {
    val color = when (mode) {
        ToolMode.AUTO -> MaterialTheme.colorScheme.primary
        ToolMode.ASK -> MaterialTheme.colorScheme.tertiary
        ToolMode.OFF -> MaterialTheme.colorScheme.outline
    }
    Text(
        mode.label + if (risk == Risk.DELETE && mode != ToolMode.OFF) " (always)" else "",
        style = MaterialTheme.typography.labelMedium,
        color = color,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolDetailScreen(uid: String, onBack: () -> Unit) {
    val container = LocalContext.current.container
    val registry = container.registry
    val tool: Tool? = registry.tool(uid)
    val prefs by container.toolPrefs.prefs.collectAsState()
    // RCP (17/11/2026): mô tả model thấy sửa được tại đây (không còn qua
    // file tools.md). Lưu khi ô mất focus hoặc khi rời màn hình — màn này
    // không có nút Save, như chế độ Auto/Ask/Off lưu ngay khi bấm.
    var descText by remember(uid) { mutableStateOf(tool?.let { registry.effectiveDescription(it) }.orEmpty()) }
    var descFocused by remember(uid) { mutableStateOf(false) }
    fun saveDescription() {
        val t = tool ?: return
        if (descText != registry.effectiveDescription(t)) registry.setDescription(t, descText)
    }

    BackHandler { saveDescription(); onBack() }
    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = { Text(if (tool == null) "Tool" else tool.defaultName) },
                    navigationIcon = {
                        IconButton(onClick = { saveDescription(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
            },
        ) { padding ->
            if (tool == null) {
                Text("This tool was not found.", modifier = Modifier.padding(padding).padding(16.dp))
                return@Scaffold
            }
            // Read prefs so the screen refreshes when the mode changes.
            val mode = remember(prefs) { registry.mode(tool) }
            val hasOverride = prefs[tool.uid]?.description != null

            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("UID (fixed, set by the app)", style = MaterialTheme.typography.labelLarge)
                Text(tool.uid, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                Text("Original name", style = MaterialTheme.typography.labelLarge)
                Text(tool.defaultName, style = MaterialTheme.typography.bodyLarge)
                Text("Original description (read-only)", style = MaterialTheme.typography.labelLarge)
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
                    Text(tool.defaultDescription, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "Type: " + when (tool.risk) {
                        Risk.READ -> "read-only"
                        Risk.WRITE -> "writes, edits or moves"
                        Risk.DELETE -> "deletes (always asks first)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()
                Text("Control", style = MaterialTheme.typography.labelLarge)
                // One control for everything: Auto / Ask first / Off. Delete tools can never run on their own.
                // A tool that is turned off is still offered to the model (Đợt E, quyết định 8) —
                // the model is told it is turned off only when it tries to call it.
                val options = if (tool.risk == Risk.DELETE) listOf(ToolMode.ASK, ToolMode.OFF) else ToolMode.entries.toList()
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    options.forEachIndexed { index, m ->
                        SegmentedButton(
                            selected = mode == m,
                            onClick = { registry.setMode(tool, m) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                            label = { Text(m.label) },
                        )
                    }
                }
                if (tool.risk == Risk.DELETE) {
                    Text("Delete tools always ask you first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
                Text("What the AI sees", style = MaterialTheme.typography.titleSmall)
                Text("Name", style = MaterialTheme.typography.labelLarge)
                Text(tool.defaultName, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "The name is fixed — it cannot be changed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Description (what the AI sees)", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = descText,
                    onValueChange = { descText = it },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { focus ->
                            if (descFocused && !focus.isFocused) saveDescription()
                            descFocused = focus.isFocused
                        },
                )
                if (hasOverride) {
                    TextButton(onClick = {
                        descText = tool.defaultDescription
                        registry.setDescription(tool, tool.defaultDescription)
                    }) { Text("Use original description") }
                }
                Text(
                    "The description the AI sees.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()
                Text("Parameters", style = MaterialTheme.typography.labelLarge)
                Text(
                    "What each parameter means to the AI.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ParametersSection(tool)
                Spacer(Modifier.height(24.dp))
            }
    }
    }
}

/** Danh sách tham số của công cụ, chỉ xem (Đợt E: bỏ sửa mô tả tham số). */
@Composable
private fun ParametersSection(tool: Tool) {
    val container = LocalContext.current.container
    val registry = container.registry
    val props = remember(tool) {
        (tool.schema["properties"] as? JsonObject)?.entries?.toList().orEmpty()
    }
    if (props.isEmpty()) {
        Text(
            "This tool takes no parameters.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val required = remember(tool) {
        (tool.schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().toSet()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        props.forEach { (paramName, schemaEl) ->
            val paramObj = schemaEl as? JsonObject
            val type = (paramObj?.get("type") as? JsonPrimitive)?.contentOrNull
            val desc = registry.paramDescription(tool, paramName)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    paramName + (if (paramName in required) " (required)" else "") + (type?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    if (desc.isBlank()) "(no description)" else desc,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
