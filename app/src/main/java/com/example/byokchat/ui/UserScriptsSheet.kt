package com.example.byokchat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.browser.AutoRunScripts
import com.example.byokchat.browser.AutoRunTiming
import com.example.byokchat.browser.MotionScripts
import com.example.byokchat.browser.ScriptApproval
import com.example.byokchat.browser.ScriptApprovalState
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.ScriptCheckpoint
import java.util.UUID

private fun staticBlocker(draft: UserScriptDraft): String? {
    if (draft.kind == MotionScripts.KIND_MOTION) return null
    val origins = if (draft.allSites) {
        listOf("")
    } else {
        UserScripts.normalizeSites(draft.sites).flatMap { site ->
            listOf("https://$site", "https://www.$site") +
                if (draft.includeSubdomains) listOf("") else emptyList()
        }
    }
    var firstReason: String? = null
    for (origin in origins) {
        val reason =
            (ScriptCheckpoint.check(draft.code, origin) as? CheckpointResult.Blocked)
                ?.reason
        if (reason == null) return null
        if (firstReason == null) firstReason = reason
    }
    return firstReason
}

private fun autoRunBlocker(script: UserScript): String? =
    AutoRunScripts.eligibilityBlocker(script) { code, origin ->
        (ScriptCheckpoint.check(code, origin) as? CheckpointResult.Blocked)?.reason
    }

@Composable
private fun ScriptScreenHeader(
    title: String,
    onBack: () -> Unit,
    saveLabel: String? = null,
    onSave: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = PermissionTokens.ink)
        }
        PermissionText(
            title,
            PermissionTokens.title,
            Modifier.weight(1f),
        )
        if (saveLabel != null && onSave != null) {
            TextButton(onClick = onSave, modifier = Modifier.height(48.dp)) {
                PermissionText(
                    saveLabel,
                    PermissionTokens.body,
                    color = PermissionTokens.teal,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun UserScriptsSheet(store: UserScriptStore, onDismiss: () -> Unit) {
    var tick by remember { mutableStateOf(0) }
    val scripts = remember(tick) { store.list() }
    var editingId by remember { mutableStateOf<String?>(null) }
    var createNonce by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<UserScript?>(null) }
    val editing = scripts.firstOrNull { it.id == editingId }

    Dialog(
        onDismissRequest = {
            if (editing == null && createNonce == null) onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = PermissionTokens.surface) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding()
                    .navigationBarsPadding().imePadding(),
            ) {
                if (editing == null && createNonce == null) {
                    BackHandler { onDismiss() }
                    ScriptScreenHeader(title = "Saved scripts", onBack = onDismiss)
                    Column(
                        Modifier.fillMaxWidth().weight(1f)
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PermissionText(
                            "The agent runs an enabled script without asking " +
                                "again, only on the sites listed for it.",
                            PermissionTokens.caption,
                        )
                        PermissionPillButton(
                            label = "New script",
                            onClick = { createNonce = (createNonce ?: 0) + 1 },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (scripts.isEmpty()) {
                            PermissionText(
                                "No saved scripts yet. Create one yourself, or " +
                                    "ask the agent to save a repeatable action " +
                                    "and approve it.",
                                PermissionTokens.bodySmall,
                            )
                        }
                        scripts.forEach { script ->
                            PermissionSettingsCard(horizontalPadding = 0.dp) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { editingId = script.id }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    PermissionText(
                                        script.name,
                                        PermissionTokens.body,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (script.description.isNotBlank()) {
                                        PermissionText(
                                            script.description,
                                            PermissionTokens.caption,
                                        )
                                    }
                                    PermissionText(
                                        "Sites: ${script.scopeSummary()}" +
                                            if (script.enabled) "" else " · Off",
                                        PermissionTokens.caption,
                                    )
                                    PermissionText(
                                        ScriptApproval.statusLabel(
                                            ScriptApproval.state(
                                                script,
                                                System.currentTimeMillis(),
                                            ),
                                        ),
                                        PermissionTokens.caption,
                                    )
                                }
                                TextButton(onClick = { deleting = script }) {
                                    PermissionText(
                                        "Delete",
                                        PermissionTokens.bodySmall,
                                        color = PermissionTokens.red,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                val approvalState = ScriptApproval.state(
                                    script, System.currentTimeMillis(),
                                )
                                if (approvalState ==
                                    ScriptApprovalState.CURRENT
                                ) {
                                    TextButton(onClick = {
                                        store.upsert(
                                            ScriptApproval.revokedCopy(script),
                                        )
                                        tick++
                                    }) {
                                        PermissionText(
                                            "Revoke approval",
                                            PermissionTokens.bodySmall,
                                            color = PermissionTokens.red,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                } else {
                                    TextButton(onClick = {
                                        store.upsert(
                                            ScriptApproval.approvedCopy(
                                                script.copy(enabled = true),
                                                System.currentTimeMillis(),
                                            ),
                                        )
                                        tick++
                                    }) {
                                        PermissionText(
                                            "Reapprove",
                                            PermissionTokens.bodySmall,
                                            color = PermissionTokens.teal,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                } else if (editing != null) {
                    key("edit-${editing.id}") {
                        UserScriptForm(
                            title = "Edit script",
                            saveLabel = "Save",
                            initial = editing,
                            onCancel = { editingId = null },
                            onSave = { draft, enabled, autoRun, autoRunTiming ->
                                val cause = UserScripts.validateDraft(
                                    draft,
                                    scripts.filter { it.id != editing.id }
                                        .map { it.name },
                                    forUser = true,
                                )
                                val blocked = if (cause == null) {
                                    staticBlocker(draft)
                                } else {
                                    null
                                }
                                if (cause != null) {
                                    cause
                                } else if (blocked != null) {
                                    blocked
                                } else {
                                    val updated = editing.copy(
                                            kind = draft.kind,
                                            name = draft.name.trim(),
                                            description = draft.description.trim(),
                                            code = draft.code,
                                            params = draft.params,
                                            sites = if (draft.allSites) emptyList()
                                            else UserScripts.normalizeSites(draft.sites),
                                            allSites = draft.allSites,
                                            includeSubdomains =
                                                !draft.allSites &&
                                                    draft.includeSubdomains,
                                            enabled = enabled,
                                            autoRun = autoRun,
                                            autoRunTiming = autoRunTiming,
                                        )
                                    store.upsert(
                                        if (ScriptApproval.hash(updated) !=
                                            ScriptApproval.hash(editing)
                                        ) {
                                            ScriptApproval.approvedCopy(
                                                updated,
                                                System.currentTimeMillis(),
                                            )
                                        } else {
                                            updated
                                        },
                                    )
                                    editingId = null
                                    tick++
                                    null
                                }
                            },
                        )
                    }
                } else {
                    key("new-$createNonce") {
                        UserScriptForm(
                            title = "New script",
                            saveLabel = "Save",
                            initial = null,
                            onCancel = { createNonce = null },
                            onSave = { draft, enabled, autoRun, autoRunTiming ->
                                val blocked = staticBlocker(draft)
                                if (blocked != null) {
                                    blocked
                                } else {
                                val (script, cause) = UserScripts.buildManualScript(
                                    draft = draft,
                                    existingNames = scripts.map { it.name },
                                    enabled = enabled,
                                    id = UUID.randomUUID().toString(),
                                    createdAt = System.currentTimeMillis(),
                                    autoRun = autoRun,
                                    autoRunTiming = autoRunTiming,
                                )
                                if (script == null) {
                                    cause
                                } else {
                                    store.upsert(script)
                                    createNonce = null
                                    tick++
                                    null
                                }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    deleting?.let { script ->
        PermissionDialogShell(
            dismissible = true,
            onDismiss = { deleting = null },
            footer = {
                PermissionDecisionButtons(
                    denyLabel = "Cancel",
                    allowLabel = "Delete",
                    onDeny = { deleting = null },
                    onAllow = {
                        store.delete(script.id)
                        deleting = null
                        tick++
                    },
                    allowDanger = true,
                    denyDanger = false,
                )
            },
        ) {
            PermissionDialogHeader(title = "Delete this script?")
            PermissionText(
                "\"${script.name}\" will be removed from " +
                    "Saved scripts. The agent will no longer " +
                    "be able to run it.",
                PermissionTokens.bodySmall,
            )
        }
    }
}

@Composable
internal fun AutoRunTimingSelector(
    timing: AutoRunTiming,
    onTimingChange: (AutoRunTiming) -> Unit,
) {
    Column {
        AutoRunTiming.entries.forEach { option ->
            PermissionChoiceRow(
                title = option.label,
                selected = timing == option,
                onClick = { onTimingChange(option) },
            )
        }
    }
}

@Composable
internal fun UserScriptForm(
    title: String,
    saveLabel: String,
    initial: UserScript?,
    onCancel: () -> Unit,
    onSave: (UserScriptDraft, Boolean, Boolean, AutoRunTiming) -> String?,
    fullScreen: Boolean = true,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var description by remember { mutableStateOf(initial?.description ?: "") }
    var allSites by remember { mutableStateOf(initial?.allSites ?: false) }
    var includeSubdomains by remember {
        mutableStateOf(initial?.includeSubdomains ?: false)
    }
    var sitesText by remember { mutableStateOf(initial?.sites?.joinToString("\n") ?: "") }
    var code by remember { mutableStateOf(initial?.code ?: "") }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }
    var autoRun by remember { mutableStateOf(initial?.autoRun ?: false) }
    var autoRunTiming by remember {
        mutableStateOf(initial?.autoRunTiming ?: AutoRunTiming.EARLY)
    }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiscardPrompt by remember { mutableStateOf(false) }
    val kind = initial?.kind ?: MotionScripts.KIND_INTENT
    val params = initial?.params ?: emptyList()

    val dirty = name != (initial?.name ?: "") ||
        description != (initial?.description ?: "") ||
        allSites != (initial?.allSites ?: false) ||
        includeSubdomains != (initial?.includeSubdomains ?: false) ||
        sitesText != (initial?.sites?.joinToString("\n") ?: "") ||
        code != (initial?.code ?: "") ||
        enabled != (initial?.enabled ?: true) ||
        autoRun != (initial?.autoRun ?: false) ||
        autoRunTiming != (initial?.autoRunTiming ?: AutoRunTiming.EARLY)

    fun attemptSave(): Boolean {
        val draft = UserScriptDraft(
            name = name.trim(),
            description = description.trim(),
            code = code,
            params = params,
            sites = sitesText.lines().map { it.trim() }.filter { it.isNotEmpty() },
            allSites = allSites,
            kind = kind,
            includeSubdomains = includeSubdomains,
        )
        error = onSave(
            draft, enabled,
            autoRun && kind == MotionScripts.KIND_INTENT, autoRunTiming,
        )
        return error == null
    }

    fun attemptBack() {
        if (dirty) showDiscardPrompt = true else onCancel()
    }
    BackHandler { attemptBack() }

    val autoRunBlockerReason = remember(code, sitesText, allSites) {
        if (kind != MotionScripts.KIND_INTENT) {
            null
        } else {
            autoRunBlocker(
                UserScript(
                    id = initial?.id ?: "",
                    name = name,
                    description = description,
                    code = code,
                    params = params,
                    sites = if (allSites) emptyList() else UserScripts.normalizeSites(
                        sitesText.lines().map { it.trim() }.filter { it.isNotEmpty() },
                    ),
                    allSites = allSites,
                    includeSubdomains = includeSubdomains,
                    enabled = enabled,
                    kind = kind,
                    autoRun = autoRun,
                    autoRunTiming = autoRunTiming,
                ),
            )
        }
    }

    Column(if (fullScreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        ScriptScreenHeader(
            title = title,
            onBack = { attemptBack() },
            saveLabel = saveLabel,
            onSave = { attemptSave() },
        )
        Column(
            (if (fullScreen) {
                Modifier.weight(1f).verticalScroll(rememberScrollState())
            } else {
                Modifier
            }).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PermissionTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = "Name",
            )
            PermissionTextField(
                value = description,
                onValueChange = { description = it },
                label = "Description",
            )
            UserScriptScopeEditor(
                allSites = allSites,
                onAllSitesChange = { allSites = it },
                sitesText = sitesText,
                onSitesTextChange = { sitesText = it },
                includeSubdomains = includeSubdomains,
                onIncludeSubdomainsChange = { includeSubdomains = it },
            )
            PermissionTextField(
                value = code,
                onValueChange = { code = it },
                label = if (kind == MotionScripts.KIND_MOTION) {
                    "Motion profile"
                } else {
                    "Code"
                },
                minLines = 6,
                monospace = true,
            )
            PermissionSwitchRow(
                title = "Enabled",
                description =
                    "Off: saved, but the agent cannot run it",
                checked = enabled,
                onChange = { enabled = it },
            )
            if (kind == MotionScripts.KIND_INTENT) {
                PermissionSwitchRow(
                    title = "Auto-run",
                    description = "Runs by itself on every " +
                        "matching page load, without asking again",
                    checked = autoRun,
                    enabled = autoRunBlockerReason == null || autoRun,
                    onChange = { autoRun = it },
                )
                if (autoRunBlockerReason != null) {
                    PermissionText(
                        if (autoRun) {
                            "Auto-run is on but this script will not run: " +
                                autoRunBlockerReason
                        } else {
                            "Cannot auto-run: $autoRunBlockerReason"
                        },
                        PermissionTokens.bodySmall,
                        color = PermissionTokens.red,
                    )
                }
                if (autoRun) {
                    AutoRunTimingSelector(
                        timing = autoRunTiming,
                        onTimingChange = { autoRunTiming = it },
                    )
                }
            }
            error?.let {
                PermissionText(
                    it,
                    PermissionTokens.bodySmall,
                    color = PermissionTokens.red,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDiscardPrompt) {
        PermissionDialogShell(
            dismissible = true,
            onDismiss = { showDiscardPrompt = false },
            footer = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PermissionDecisionButtons(
                        denyLabel = "Discard",
                        allowLabel = "Save",
                        onDeny = {
                            showDiscardPrompt = false
                            onCancel()
                        },
                        onAllow = {
                            showDiscardPrompt = false
                            attemptSave()
                        },
                    )
                    PermissionPillButton(
                        label = "Cancel",
                        onClick = { showDiscardPrompt = false },
                        modifier = Modifier.fillMaxWidth(),
                        filled = false,
                        danger = false,
                    )
                }
            },
        ) {
            PermissionDialogHeader(title = "Unsaved changes")
            PermissionText(
                "Save your changes before leaving?",
                PermissionTokens.bodySmall,
            )
        }
    }
}

@Composable
internal fun UserScriptScopeEditor(
    allSites: Boolean,
    onAllSitesChange: (Boolean) -> Unit,
    sitesText: String,
    onSitesTextChange: (String) -> Unit,
    includeSubdomains: Boolean = false,
    onIncludeSubdomainsChange: (Boolean) -> Unit = {},
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(
            PermissionTokens.sectionGap,
        ),
    ) {
        PermissionSwitchRow(
            title = "Allow on all sites",
            description = "Off: only the sites listed below",
            checked = allSites,
            onChange = onAllSitesChange,
        )
        if (!allSites) {
            PermissionTextField(
                value = sitesText,
                onValueChange = onSitesTextChange,
                label = "Sites",
                placeholder = "youtube.com",
                supportingText =
                    "One site per line, exact host only.",
                minLines = 2,
            )
            PermissionSwitchRow(
                title = "Include subdomains",
                description = "Off: only the exact hosts " +
                    "above. On: also addresses like " +
                    "m.youtube.com for youtube.com",
                checked = includeSubdomains,
                onChange = onIncludeSubdomainsChange,
            )
        }
    }
}
