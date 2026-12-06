package com.example.byokchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.byokchat.chat.AgentConfigMd
import com.example.byokchat.chat.HistoryVisibility
import com.example.byokchat.chat.ParsedAgentConfig
import com.example.byokchat.chat.SubAgentConfig
import com.example.byokchat.chat.SubAgentRunner
import com.example.byokchat.chat.agentIdSlug
import com.example.byokchat.container
import com.example.byokchat.tools.SubAgentTools
import com.example.byokchat.ui.theme.TovColors
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Agent settings screen (reorganized, 01/12/2026): a list screen — the
 * identity fields on top, then an "Agent settings" card and a "Content &
 * files" card. Every row opens one editor (a bottom sheet, or the
 * existing Model/Tool pickers). Draft + one Save button, exactly like the
 * old screen; only the layout is new. The old screen's data flow (draft,
 * validation in the store, Save, Delete, file/folder pickers, config-file
 * sync) is kept unchanged.
 *
 * Layout reference only: the approved interactive prototype (Space
 * agent-settings-prototype). Every value shown here comes from the real
 * SubAgentConfig / store defaults — nothing from the prototype is
 * hardcoded (no "Bob", no "GPT-5.2", no "8 tools", no "bob.md").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentSettingsScreen(agentId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val store = container.agentStore
    val team by store.team.collectAsState()
    val providers by container.settings.providers.collectAsState()
    val loadError by store.lastLoadError.collectAsState()
    val isNew = agentId == "new"
    val agent = if (isNew) null else team.byId(agentId)
    val key = agent?.id ?: "new"

    // Field state, keyed by the agent so switching agents resets the form.
    var name by remember(key) { mutableStateOf(agent?.name ?: "") }
    var role by remember(key) { mutableStateOf(agent?.role ?: "") }
    var description by remember(key) { mutableStateOf(agent?.description ?: "") }
    var systemPrompt by remember(key) { mutableStateOf(agent?.systemPrompt ?: "") }
    var workspaceFolder by remember(key) { mutableStateOf(agent?.workspaceFolder ?: "") }
    var roundCapText by remember(key) { mutableStateOf(agent?.roundCap?.toString() ?: SubAgentConfig.DEFAULT_ROUND_CAP.toString()) }
    var tokenBudgetText by remember(key) { mutableStateOf(agent?.tokenBudget?.toString() ?: SubAgentConfig.DEFAULT_TOKEN_BUDGET.toString()) }
    // A new agent starts with the web tools (the common case) plus
    // send_message — the sub greets the user and messages Main with it
    // (taught in its system prompt), so a new sub has it selected by
    // default, like every sub did before the send_message normalization
    // (06/12/2026). Uncheck to take any of them away.
    var toolUids by remember(key) {
        mutableStateOf(
            agent?.toolUids?.toSet()
                ?: setOf("web.search", "web.fetch", SubAgentRunner.SEND_TOOL_UID),
        )
    }
    var modelChoice by remember(key) {
        mutableStateOf<Pair<String, String>?>(
            if (agent?.hasOwnModel == true) agent.modelProviderId!! to agent.model!! else null,
        )
    }
    var history by remember(key) { mutableStateOf(agent?.historyVisibility ?: HistoryVisibility.BRIEF_ONLY) }
    var enabled by remember(key) { mutableStateOf(agent?.enabled ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    var folderError by remember { mutableStateOf<String?>(null) }
    var showDelete by remember { mutableStateOf(false) }
    // One overlay at a time: opening any sheet closes the others.
    var openSheet by remember { mutableStateOf<AgentSettingsSheet?>(null) }
    // Config file (Stage 2): an optional external file this agent's fields
    // sync with. Blank = the fields live in agents.json only.
    var configFile by remember(key) { mutableStateOf(agent?.configFile ?: "") }
    var configFileError by remember { mutableStateOf<String?>(null) }
    var syncNote by remember { mutableStateOf<String?>(null) }
    var configFileName by remember(configFile) { mutableStateOf(configFile.substringAfterLast('/').ifEmpty { configFile }) }
    val scope = rememberCoroutineScope()

    // Hộp Save | Discard | Cancel khi Back mà chưa lưu (quy tắc chung
    // 06/12/2026, như màn sửa thẻ): so nháp với agent đã lưu (mới: với
    // mặc định). Trước đây màn này bấm Back là lặng lẽ bỏ thay đổi.
    val initialModelChoice = if (agent?.hasOwnModel == true) agent.modelProviderId!! to agent.model!! else null
    val dirty = name != (agent?.name ?: "") ||
        role != (agent?.role ?: "") ||
        description != (agent?.description ?: "") ||
        systemPrompt != (agent?.systemPrompt ?: "") ||
        workspaceFolder != (agent?.workspaceFolder ?: "") ||
        roundCapText != (agent?.roundCap?.toString() ?: SubAgentConfig.DEFAULT_ROUND_CAP.toString()) ||
        tokenBudgetText != (agent?.tokenBudget?.toString() ?: SubAgentConfig.DEFAULT_TOKEN_BUDGET.toString()) ||
        toolUids != (agent?.toolUids?.toSet() ?: setOf("web.search", "web.fetch", SubAgentRunner.SEND_TOOL_UID)) ||
        modelChoice != initialModelChoice ||
        history != (agent?.historyVisibility ?: HistoryVisibility.BRIEF_ONLY) ||
        enabled != (agent?.enabled ?: true) ||
        configFile != (agent?.configFile ?: "")
    var confirmDiscard by remember { mutableStateOf(false) }
    BackHandler(enabled = dirty) { confirmDiscard = true }
    val goBack: () -> Unit = { if (dirty) confirmDiscard = true else onBack() }

    /** The agent as the form stands now (id slugged from the name for a new agent). */
    fun formConfig() = SubAgentConfig(
        id = if (isNew) agentIdSlug(name) else agent?.id ?: agentIdSlug(name),
        name = name, role = role, description = description,
        systemPrompt = systemPrompt, toolUids = toolUids.toList(),
        workspaceFolder = workspaceFolder,
        roundCap = roundCapText.toIntOrNull() ?: SubAgentConfig.DEFAULT_ROUND_CAP,
        tokenBudget = tokenBudgetText.toIntOrNull() ?: SubAgentConfig.DEFAULT_TOKEN_BUDGET,
        enabled = enabled,
        modelProviderId = modelChoice?.first, model = modelChoice?.second,
        historyVisibility = history,
        configFile = configFile.trim().ifEmpty { null },
    )

    /** Save the agent as the form stands now — the same action the old
     * bottom Save button did. It now lives as text in the top bar
     * (Duy 30/11/2026: Save is text at the top right, unified across
     * all screens, colour + bold, standard touch area). */
    fun saveAgent() {
        // Unknown agent id: nothing to save (the screen only shows an error).
        if (!isNew && agent == null) return
        val updated = formConfig()
        val result = if (isNew) store.addAgent(updated) else store.updateAgent(updated)
        if (result.isFailure) {
            error = result.exceptionOrNull()?.message
        } else {
            // Saved in agents.json. When a file is linked, write
            // the fields back to it (sync point (b)); a write
            // failure keeps the agent saved but stays on this
            // screen with the error shown.
            val path = updated.configFile
            if (path == null) {
                onBack()
            } else {
                scope.launch(Dispatchers.IO) {
                    val write = runCatching {
                        container.fs.writeCardFile(path, AgentConfigMd.serialize(updated))
                    }
                    withContext(Dispatchers.Main) {
                        write.onSuccess { onBack() }
                            .onFailure {
                                error = "Saved, but could not write back to the linked file: " +
                                    (it.message ?: it.javaClass.simpleName)
                            }
                    }
                }
            }
        }
    }

    /** Fill the form from a parsed config file (only the fields the file has). */
    fun applyParsed(p: ParsedAgentConfig) {
        p.name?.let { name = it }
        p.role?.let { role = it }
        p.description?.let { description = it }
        p.systemPrompt?.let { systemPrompt = it }
        p.workspaceFolder?.let { workspaceFolder = it }
        p.toolUids?.let { toolUids = it.toSet() }
        if (p.modelProviderId != null && p.model != null) modelChoice = p.modelProviderId to p.model
        p.roundCap?.let { roundCapText = it.toString() }
        p.tokenBudget?.let { tokenBudgetText = it.toString() }
        p.historyVisibility?.let { history = it }
        p.enabled?.let { enabled = it }
    }

    // Pick a config file: parse it at once and fill the fields with it.
    // Write access is kept so saving can write the fields back to it.
    val pickConfigFile = rememberCardFilePicker(
        onPicked = { path ->
            configFile = path
            configFileError = null
            syncNote = null
            scope.launch(Dispatchers.IO) {
                val result = runCatching { AgentConfigMd.parse(container.fs.readCardFile(path)) }
                withContext(Dispatchers.Main) {
                    result.onSuccess { parsed ->
                        applyParsed(parsed)
                        syncNote = "Filled from the linked file."
                    }.onFailure { e ->
                        configFileError = "Could not read the file: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            }
        },
        onPickError = { configFileError = it },
        writeAccess = true,
    )

    // Pick the workspace folder with the system folder picker (GĐ4
    // batch): no more typing a folder name by hand. Picking adds the
    // folder to the AI playground; the agent just stores its name.
    val pickAgentFolder = rememberAgentFolderPicker(
        onPicked = { name -> workspaceFolder = name; folderError = null },
        onPickError = { folderError = it },
    )

    // Display name of the linked file (a URI needs a provider lookup).
    LaunchedEffect(configFile) {
        if (configFile.isNotBlank()) {
            configFileName = withContext(Dispatchers.IO) { container.fs.cardFileDisplayName(configFile) }
        }
    }

    // Two-way sync, change-triggered ONLY — no file watcher, no polling,
    // no background sync (performance: the app must not slow down watching
    // a file). Only two sync points exist: (a) here, when this screen
    // opens for a linked agent — the file is re-read once, and when its
    // content differs from the stored fields the file wins and the fields
    // are filled from it; (b) on save, the fields are written back to the
    // file. Nothing else reads or writes the file.
    LaunchedEffect(key) {
        val stored = agent ?: return@LaunchedEffect
        val path = stored.configFile?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val parsed = withContext(Dispatchers.IO) {
            runCatching { AgentConfigMd.parse(container.fs.readCardFile(path)) }
        }
        parsed.onSuccess { p ->
            if (p.differsFrom(stored)) {
                applyParsed(p)
                syncNote = "Updated from the linked file."
            }
        }.onFailure { e ->
            configFileError =
                "Could not read the linked file (${e.message ?: e.javaClass.simpleName}); showing the saved fields."
        }
    }

    /**
     * Create a new template file in Storage/template/ and link this agent
     * to it. The file starts from the form when the agent already has a
     * name; otherwise from the blank template (and the form is filled
     * with it, so a new agent has a starting point).
     */
    fun createTemplate() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (container.fs.sessionRootOrNull() == null) {
                    error("Choose a Session storage folder first (Settings → Select Storage and Playground folder).")
                }
                val fromForm = name.isNotBlank()
                val content = if (fromForm) AgentConfigMd.serialize(formConfig()) else AgentConfigMd.agentTemplate()
                val relPath = "template/" + uniqueTemplateName("agent_template.md") { n ->
                    container.fs.findSession("template/$n") != null
                }
                container.fs.writeSessionText(relPath, content)
                val doc = container.fs.findSession(relPath)
                    ?: error("Could not find the created file.")
                val uriString = doc.uri.toString()
                runCatching { container.fs.takeCardFilePermission(doc.uri) }
                container.fs.readCardFile(uriString)
                uriString to fromForm
            }.onSuccess { (uriString, fromForm) ->
                withContext(Dispatchers.Main) {
                    configFile = uriString
                    configFileError = null
                    if (!fromForm) {
                        applyParsed(AgentConfigMd.parse(AgentConfigMd.agentTemplate()))
                        syncNote = "Filled from the new template file."
                    }
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { configFileError = e.message ?: "Could not create the file." }
            }
        }
    }

    // Tools a sub may use (peer mode, 19/11/2026): the whole pool, except
    // stop_subagent — stopping a running sub stays Main-only. Delegate,
    // recall and wake are pickable, so a sub can hand work to a peer, read
    // a peer's result back, and wake whoever needs its result next.
    // The send_message tool is added to every run by the runner, so it is
    // not a checkbox anywhere — it is shown as a built-in row instead
    // (always on, Main cannot use it).
    val pickableTools = container.registry.all.filter { tool ->
        !tool.uid.startsWith("sub.") ||
            tool.uid == SubAgentTools.RECRUIT_TOOL_UID ||
            tool.uid == SubAgentTools.DELEGATE_TOOL_UID ||
            tool.uid == SubAgentTools.RECALL_TOOL_UID ||
            tool.uid == SubAgentTools.WAKE_TOOL_UID
    }
    val modelLabel = modelChoice?.let { (pid, m) ->
        providers.firstOrNull { it.id == pid }?.let { "${it.name} — $m" } ?: "$pid — $m"
    } ?: "Follow Main's model"

    // Row values, derived from the draft (same fallbacks as formConfig()).
    val toolLabel = when (toolUids.size) {
        0 -> "No tools"
        1 -> "1 tool"
        else -> "${toolUids.size} tools"
    }
    val roundCap = roundCapText.toIntOrNull() ?: SubAgentConfig.DEFAULT_ROUND_CAP
    val tokenBudget = tokenBudgetText.toIntOrNull() ?: SubAgentConfig.DEFAULT_TOKEN_BUDGET
    val limitsLabel = "$roundCap rounds · ${formatTokenBudget(tokenBudget)} tokens"
    val historyLabel = history.label()
    val configFileLabel = if (configFile.isBlank()) "(no file linked)" else configFileName
    val folderLabel = if (workspaceFolder.isBlank()) "(no folder chosen)" else workspaceFolder

    // Round 2 (D26, Duy 02/12/2026): same background as Settings — the
    // Box becomes SettingsBackground so the Ocean scene shows behind
    // this sub-screen too.
    SettingsBackground { hasArtBackground ->
        Scaffold(
            containerColor = if (hasArtBackground) Color.Transparent else MaterialTheme.colorScheme.surface,
            topBar = {
                // Like the mockup: chevron-only back, "Members" centred
                // as the title, Save at the right — all on one row, with
                // room below the status bar (the old bar only left 4.dp,
                // so Save sat tight against the status bar).
                Box(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Text(
                        "Members",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = goBack) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Back")
                        }
                        TextButton(onClick = { saveAgent() }) {
                            Text(if (isNew) "Add agent" else "Save", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
        ) { padding ->
            if (!isNew && agent == null) {
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Unknown agent '$agentId'.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onBack) { Text("Back") }
                }
                return@Scaffold
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    // Đáy cuộn (03/12/2026): 16dp NẰM TRONG khung cuộn, như
                    // màn Members — mục cuối nằm hẳn trên dải đáy.
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (loadError != null) {
                    Text(loadError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                // Identity: avatar beside the Name/Role fields, like the
                // mockup. The avatar colour follows the same fixed rule
                // as the Members screen (5 colours by id hash); a new
                // agent has no id yet, so its colour follows the typed
                // name, and it is slate while the name is blank.
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AgentAvatar(
                        initial = name.trim().firstOrNull()?.uppercaseChar(),
                        color = if (!isNew) agentAvatarColor(agent!!.id)
                            else if (name.isBlank()) TovColors.AvatarSlate
                            else agentAvatarColor(name),
                        modifier = Modifier.size(64.dp),
                    )
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Hộp nhập (06/12/2026, Duy): nền là màu thẻ (cùng
                        // màu các thẻ bên dưới) để chữ luôn nằm trên nền ô
                        // nhập, không nằm thẳng trên nền background — contrast
                        // ổn định bất kể theme gì. Chỉ 2 ô này đổi, còn lại
                        // của màn giữ nguyên.
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            placeholder = { Text("Name") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        )
                        OutlinedTextField(
                            value = role, onValueChange = { role = it },
                            placeholder = { Text("Role") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            shape = TovShapes.large,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                        )
                        if (!isNew) {
                            Text(
                                "Id: ${agent!!.id} (never changes)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                SectionTitle("Agent settings")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingRow(title = "Model", value = modelLabel) { openSheet = AgentSettingsSheet.MODEL }
                        RowDivider()
                        SettingRow(title = "Tool", value = toolLabel) { openSheet = AgentSettingsSheet.TOOL }
                        RowDivider()
                        SettingRow(title = "Run limits", value = limitsLabel) { openSheet = AgentSettingsSheet.LIMITS }
                        RowDivider()
                        SettingRow(title = "History", value = historyLabel) { openSheet = AgentSettingsSheet.HISTORY }
                        RowDivider()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable { enabled = !enabled }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Enabled",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(checked = enabled, onCheckedChange = { enabled = it })
                        }
                    }
                }
                SectionTitle("Content & files")
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = TovShapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        SettingRow(title = "Description for Main", value = firstLinePreview(description)) {
                            openSheet = AgentSettingsSheet.TEXT_DESC
                        }
                        RowDivider()
                        SettingRow(title = "System prompt", value = firstLinePreview(systemPrompt)) {
                            openSheet = AgentSettingsSheet.TEXT_SYS
                        }
                        RowDivider()
                        SettingRow(title = "Config file", value = configFileLabel) { openSheet = AgentSettingsSheet.FILE }
                        RowDivider()
                        SettingRow(title = "Workspace folder", value = folderLabel) { openSheet = AgentSettingsSheet.FOLDER }
                    }
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (!isNew) {
                    TextButton(
                        onClick = { showDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Delete agent", color = MaterialTheme.colorScheme.error) }
                }
            }
        }

        // One overlay at a time.
        when (openSheet) {
            AgentSettingsSheet.MODEL -> ModelPickerSheet(
                providers = providers,
                providerId = modelChoice?.first ?: "",
                model = modelChoice?.second ?: "",
                refreshing = false,
                onSelect = { pid, m -> modelChoice = pid to m; openSheet = null },
                onTogglePin = { pid, m ->
                    val cfg = container.settings.provider(pid)
                    if (cfg != null) {
                        val pinned = if (m in cfg.pinnedModels) cfg.pinnedModels - m else cfg.pinnedModels + m
                        container.settings.saveProvider(cfg.copy(pinnedModels = pinned))
                    }
                },
                // No provider setup flow from here — connect an AI in
                // Settings, then come back to pick its models.
                onConnect = { openSheet = null },
                onDismiss = { openSheet = null },
                onFollowMain = { modelChoice = null; openSheet = null },
                followMainSelected = modelChoice == null,
            )
            AgentSettingsSheet.TOOL -> ToolPickerSheet(
                tools = pickableTools,
                selected = toolUids,
                onSelectionChange = { toolUids = it },
                onDismiss = { openSheet = null },
            )
            AgentSettingsSheet.LIMITS -> RunLimitsSheet(
                roundCapText = roundCapText,
                tokenBudgetText = tokenBudgetText,
                onDone = { rounds, budget ->
                    roundCapText = rounds
                    tokenBudgetText = budget
                    openSheet = null
                },
                onDismiss = { openSheet = null },
            )
            AgentSettingsSheet.HISTORY -> HistorySheet(
                current = history,
                onSelect = { history = it; openSheet = null },
                onDismiss = { openSheet = null },
            )
            AgentSettingsSheet.FILE -> ConfigFileSheet(
                configFile = configFile,
                configFileName = configFileName,
                configFileError = configFileError,
                syncNote = syncNote,
                onChooseFile = { pickConfigFile.launch(arrayOf("*/*")) },
                onCreateTemplate = ::createTemplate,
                onOpenFile = {
                    configFileError = null
                    openFileAt(context, container.fs, configFile.trim(), onError = { configFileError = it })
                },
                onUnlinkFile = { configFile = ""; syncNote = null },
                onDismiss = { openSheet = null },
            )
            AgentSettingsSheet.FOLDER -> WorkspaceFolderSheet(
                folderName = workspaceFolder,
                folderError = folderError,
                onChooseFolder = pickAgentFolder,
                onClearFolder = { workspaceFolder = ""; folderError = null },
                onDismiss = { openSheet = null },
            )
            AgentSettingsSheet.TEXT_DESC -> key(AgentSettingsSheet.TEXT_DESC) {
                TwoLevelTextSheet(
                    title = "Description for Main",
                    initialText = description,
                    placeholder = "Describe this agent for Main",
                    onDone = { description = it; openSheet = null },
                    onDismiss = { openSheet = null },
                )
            }
            AgentSettingsSheet.TEXT_SYS -> key(AgentSettingsSheet.TEXT_SYS) {
                TwoLevelTextSheet(
                    title = "System prompt",
                    initialText = systemPrompt,
                    placeholder = "Write the system prompt",
                    onDone = { systemPrompt = it; openSheet = null },
                    onDismiss = { openSheet = null },
                )
            }
            null -> {}
        }

        if (showDelete && agent != null) {
            AlertDialog(
                onDismissRequest = { showDelete = false },
                title = { Text("Delete ${agent.name}?") },
                text = { Text("Main will no longer be able to call this agent. Its past messages and journal entries stay.") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDelete = false
                            store.removeAgent(agent.id)
                                .onSuccess { onBack() }
                                .onFailure { error = it.message }
                        },
                    ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
            )
        }

        // Hộp hỏi khi Back mà chưa lưu (Duy, 06/12/2026): 3 lựa chọn —
        // Save (lưu rồi thoát), Discard (thoát không lưu), Cancel (ở lại
        // sửa tiếp). Chạm ngoài hộp / nút Back của máy = Cancel (ở lại).
        // Lưu từ hộp chạy đúng saveAgent() như nút Save góc phải trên
        // (lỗi thì hiện lỗi, màn hình ở lại).
        if (confirmDiscard) {
            AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                title = { Text("Discard changes?") },
                text = { Text("Your edits to this agent have not been saved.") },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { confirmDiscard = false; saveAgent() }) {
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { confirmDiscard = false; onBack() }) {
                            Text("Discard")
                        }
                        TextButton(onClick = { confirmDiscard = false }) {
                            Text("Cancel")
                        }
                    }
                },
            )
        }
    }
}

/** Which editor sheet is open on the reorganized agent settings screen. */
private enum class AgentSettingsSheet {
    MODEL, TOOL, LIMITS, HISTORY, FILE, FOLDER, TEXT_DESC, TEXT_SYS
}

/** One row in a settings card: title + current value + chevron, no description line. */
@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private fun HistoryVisibility.label(): String = when (this) {
    HistoryVisibility.BRIEF_ONLY -> "Brief only"
    HistoryVisibility.SEES_HISTORY -> "Sees Main's history"
}

/** Compact token count for the Run limits row: 50000 → "50k", 8000 → "8k", 200000 → "200k". */
private fun formatTokenBudget(n: Int): String {
    if (n < 1000) return n.toString()
    val tenths = (n + 50) / 100 // tenths of a thousand, rounded
    return if (tenths % 10 == 0) "${tenths / 10}k" else "${tenths / 10}.${tenths % 10}k"
}

/** One-line preview of a long text: its first line, or "(empty)" when blank. */
private fun firstLinePreview(text: String): String {
    val line = text.lineSequence().firstOrNull()?.trim().orEmpty()
    return line.ifEmpty { "(empty)" }
}

/** Run limits sheet: two number fields + Done. Values are clamped to their ranges on Done. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunLimitsSheet(
    roundCapText: String,
    tokenBudgetText: String,
    onDone: (rounds: String, budget: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var rounds by remember(roundCapText) { mutableStateOf(roundCapText) }
    var budget by remember(tokenBudgetText) { mutableStateOf(tokenBudgetText) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Run limits",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            OutlinedTextField(
                value = rounds,
                onValueChange = { rounds = it.filter { c -> c.isDigit() } },
                label = { Text("Max rounds (1–50)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                value = budget,
                onValueChange = { budget = it.filter { c -> c.isDigit() } },
                label = { Text("Token budget (8000–200000)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Button(
                onClick = {
                    val r = (rounds.toIntOrNull() ?: SubAgentConfig.DEFAULT_ROUND_CAP)
                        .coerceIn(SubAgentConfig.MIN_ROUND_CAP, SubAgentConfig.MAX_ROUND_CAP)
                    val b = (budget.toIntOrNull() ?: SubAgentConfig.DEFAULT_TOKEN_BUDGET)
                        .coerceIn(SubAgentConfig.MIN_TOKEN_BUDGET, SubAgentConfig.MAX_TOKEN_BUDGET)
                    onDone(r.toString(), b.toString())
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            ) { Text("Done") }
        }
    }
}

/** History sheet: two choices, the current one marked with a ✓. Tapping one applies it at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(
    current: HistoryVisibility,
    onSelect: (HistoryVisibility) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(48.dp))
                Text(
                    "History",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            listOf(HistoryVisibility.BRIEF_ONLY, HistoryVisibility.SEES_HISTORY).forEach { visibility ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(visibility) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        visibility.label(),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (visibility == current) {
                        Text(
                            "✓",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Config file sheet: the management face for the linked file. Choosing a
 * file or creating a template uses the flows from the old screen; the
 * sheet only shows the state and the actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigFileSheet(
    configFile: String,
    configFileName: String,
    configFileError: String?,
    syncNote: String?,
    onChooseFile: () -> Unit,
    onCreateTemplate: () -> Unit,
    onOpenFile: () -> Unit,
    onUnlinkFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "Config file",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Text(
                "Import agent config from file",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(8.dp))
            if (configFile.isBlank()) {
                Text(
                    "(no file linked)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SheetAction("Choose file", onClick = onChooseFile)
                SheetAction("Create template", onClick = onCreateTemplate)
            } else {
                Text(configFileName, style = MaterialTheme.typography.bodyMedium)
                SheetAction("Change file", onClick = onChooseFile)
                SheetAction("Open file", onClick = onOpenFile)
                SheetAction(
                    "Unlink file",
                    color = MaterialTheme.colorScheme.error,
                    onClick = onUnlinkFile,
                )
            }
            if (configFileError != null) {
                Text(configFileError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (syncNote != null) {
                Text(syncNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Workspace folder sheet: the management face for the agent's folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceFolderSheet(
    folderName: String,
    folderError: String?,
    onChooseFolder: () -> Unit,
    onClearFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "Workspace folder",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(8.dp))
            if (folderName.isBlank()) {
                Text(
                    "(no folder chosen)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SheetAction("Choose folder", onClick = onChooseFolder)
            } else {
                Text(folderName, style = MaterialTheme.typography.bodyMedium)
                SheetAction("Change folder", onClick = onChooseFolder)
                SheetAction(
                    "Clear folder",
                    color = MaterialTheme.colorScheme.error,
                    onClick = onClearFolder,
                )
            }
            if (folderError != null) {
                Text(folderError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** A full-width, left-aligned text action inside a management sheet. */
@Composable
private fun SheetAction(
    text: String,
    color: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
    ) {
        Text(text, color = color, modifier = Modifier.fillMaxWidth())
    }
}

// Avatar colours: the same fixed palette as the Members screen
// (GroupChat.kt) — 5 colours, picked by id hash. Duplicated here
// because GroupChat's avatarColorFor is private and only this file
// may change in this fix; keep the two lists in sync.
private val AVATAR_COLORS = listOf(
    TovColors.AvatarBlue,
    TovColors.AvatarSlate,
    TovColors.AvatarTeal,
    TovColors.AvatarOrange,
    TovColors.AvatarBrown,
)

/** Avatar colour for an agent id (or, for a new agent, its typed name). */
private fun agentAvatarColor(key: String): Color {
    val idx = (key.hashCode() and Int.MAX_VALUE) % AVATAR_COLORS.size
    return AVATAR_COLORS[idx]
}

/**
 * Round avatar with the agent's initial, like the mockup. Display-only:
 * the colour comes from the id/name rule, it is not user-editable.
 */
@Composable
private fun AgentAvatar(initial: Char?, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (initial != null) {
            Text(
                initial.toString(),
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
