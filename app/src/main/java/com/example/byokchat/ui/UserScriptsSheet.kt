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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * Why a draft cannot be saved at all (chunk 3): the same static
 * checkpoint an agent-proposed script gets, against the origins
 * in its scope. A script the checkpoint blocks everywhere could
 * never run, so saving it is refused with the specific cause.
 * Motion entries carry a recording, not code, and skip this.
 */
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

/** Why a script cannot auto-run, in the user's wording; null when it can. */
private fun autoRunBlocker(script: UserScript): String? =
    AutoRunScripts.eligibilityBlocker(script) { code, origin ->
        (ScriptCheckpoint.check(code, origin) as? CheckpointResult.Blocked)?.reason
    }

/** Top bar shared by the saved-scripts screens: back, title, optional Save. */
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
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(
            title,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (saveLabel != null && onSave != null) {
            TextButton(onClick = onSave, modifier = Modifier.height(48.dp)) {
                Text(saveLabel, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Saved scripts (Duy, 19/12/2026): full screens, not bottom sheets.
 * The list is plain — name, description, sites; tapping a script
 * opens its modify screen, where the Enabled and auto-run switches
 * live (no toggle in the list, Duy 22/12/2026).
 * A script created here goes through the same validation and scope
 * rules as one the agent proposes; there is no approval dialog,
 * because the user typing and saving it is the approval. Scripts
 * are intent scripts: no intent/motion choice and no parameters
 * field in the form. Kind and parameters of an existing entry are
 * preserved untouched underneath, so editing an agent-created
 * script (or an old recorded motion) never silently drops them.
 */
@Composable
fun UserScriptsSheet(store: UserScriptStore, onDismiss: () -> Unit) {
    var tick by remember { mutableStateOf(0) }
    val scripts = remember(tick) { store.list() }
    var editingId by remember { mutableStateOf<String?>(null) }
    // Nonce so reopening the create form after a cancel starts blank
    // instead of resurrecting the abandoned draft.
    var createNonce by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<UserScript?>(null) }
    val editing = scripts.firstOrNull { it.id == editingId }

    Dialog(
        onDismissRequest = {
            // The form handles its own back (unsaved-changes prompt);
            // a dismiss from the list closes the whole screen.
            if (editing == null && createNonce == null) onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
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
                        Text(
                            "The agent runs an enabled script without asking " +
                                "again, only on the sites listed for it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { createNonce = (createNonce ?: 0) + 1 },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("New script") }
                        if (scripts.isEmpty()) {
                            Text(
                                "No saved scripts yet. Create one yourself, or " +
                                    "ask the agent to save a repeatable action " +
                                    "and approve it.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        scripts.forEach { script ->
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            // Tap a script to modify it (Duy,
                            // 22/12/2026): no Enabled toggle in the
                            // list — that switch lives inside the
                            // modify screen only.
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { editingId = script.id }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        script.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (script.description.isNotBlank()) {
                                        Text(
                                            script.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        "Sites: ${script.scopeSummary()}" +
                                            if (script.enabled) "" else " · Off",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                    Text(
                                        ScriptApproval.statusLabel(
                                            ScriptApproval.state(
                                                script,
                                                System.currentTimeMillis(),
                                            ),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { deleting = script }) {
                                    Text("Delete")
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
                                    }) { Text("Revoke approval") }
                                } else {
                                    TextButton(onClick = {
                                        store.upsert(
                                            ScriptApproval.approvedCopy(
                                                script.copy(enabled = true),
                                                System.currentTimeMillis(),
                                            ),
                                        )
                                        tick++
                                    }) { Text("Reapprove") }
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
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this script?") },
            text = {
                Text(
                    "\"${script.name}\" will be removed from Saved scripts. " +
                        "The agent will no longer be able to run it.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    store.delete(script.id)
                    deleting = null
                    tick++
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel") }
            },
        )
    }
}

/** Early (default) or after load — labels only, no notes. */
@Composable
internal fun AutoRunTimingSelector(
    timing: AutoRunTiming,
    onTimingChange: (AutoRunTiming) -> Unit,
) {
    Column {
        AutoRunTiming.entries.forEach { option ->
            Row(
                Modifier.fillMaxWidth().clickable { onTimingChange(option) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = timing == option,
                    onClick = { onTimingChange(option) },
                )
                Text(option.label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/**
 * Create or edit one saved script, full screen with Save at the
 * top right: name, description, site scope, code, enabled and
 * auto-run. No intent/motion choice and no parameters field —
 * scripts are intent scripts; an existing entry's kind and
 * parameters ride along unchanged. [initial] null = a new script.
 * [onSave] returns the specific cause when it cannot be saved,
 * null on success. Auto-run starts off for a new script; only the
 * user switches it on here. Leaving with unsaved changes asks
 * Save / Discard / Cancel, never silently discards.
 */
@Composable
internal fun UserScriptForm(
    title: String,
    saveLabel: String,
    initial: UserScript?,
    onCancel: () -> Unit,
    onSave: (UserScriptDraft, Boolean, Boolean, AutoRunTiming) -> String?,
    // False only inside the recorded-motion sheet, whose own column
    // already scrolls; the Saved scripts screens are full screen.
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
    // Preserved underneath, never edited here (see file header).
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

    // Why this draft cannot auto-run, recomputed as the user edits,
    // so the warning sits with the switch in this form.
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
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description") },
                modifier = Modifier.fillMaxWidth(),
            )
            UserScriptScopeEditor(
                allSites = allSites,
                onAllSitesChange = { allSites = it },
                sitesText = sitesText,
                onSitesTextChange = { sitesText = it },
                includeSubdomains = includeSubdomains,
                onIncludeSubdomainsChange = { includeSubdomains = it },
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = {
                    Text(
                        if (kind == MotionScripts.KIND_MOTION) "Motion profile"
                        else "Code",
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall
                    .copy(fontFamily = FontFamily.Monospace),
                minLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().clickable { enabled = !enabled },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Enabled", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Off: saved, but the agent cannot run it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
            if (kind == MotionScripts.KIND_INTENT) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = autoRunBlockerReason == null || autoRun) {
                            autoRun = !autoRun
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-run", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Runs by itself on every matching page load, " +
                                "without asking again",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoRun,
                        enabled = autoRunBlockerReason == null || autoRun,
                        onCheckedChange = { autoRun = it },
                    )
                }
                if (autoRunBlockerReason != null) {
                    Text(
                        if (autoRun) {
                            "Auto-run is on but this script will not run: " +
                                autoRunBlockerReason
                        } else {
                            "Cannot auto-run: $autoRunBlockerReason"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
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
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDiscardPrompt) {
        AlertDialog(
            onDismissRequest = { showDiscardPrompt = false },
            title = { Text("Unsaved changes") },
            text = { Text("Save your changes before leaving?") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardPrompt = false
                    attemptSave()
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showDiscardPrompt = false
                        onCancel()
                    }) { Text("Discard") }
                    TextButton(onClick = { showDiscardPrompt = false }) {
                        Text("Cancel")
                    }
                }
            },
        )
    }
}

/**
 * The site-scope editor shared by the approval dialog and the edit
 * form: every site, or a list of hosts (one per line). Each host
 * covers its exact address and the www pair; subdomains are a
 * separate tick, off by default (chunk 3).
 */
@Composable
internal fun UserScriptScopeEditor(
    allSites: Boolean,
    onAllSitesChange: (Boolean) -> Unit,
    sitesText: String,
    onSitesTextChange: (String) -> Unit,
    includeSubdomains: Boolean = false,
    onIncludeSubdomainsChange: (Boolean) -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().clickable { onAllSitesChange(!allSites) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Allow on all sites", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Off: only the sites listed below",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = allSites, onCheckedChange = onAllSitesChange)
    }
    if (!allSites) {
        OutlinedTextField(
            value = sitesText,
            onValueChange = onSitesTextChange,
            label = { Text("Sites") },
            placeholder = { Text("youtube.com") },
            supportingText = {
                Text("One site per line, exact host only.")
            },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth()
                .clickable { onIncludeSubdomainsChange(!includeSubdomains) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Include subdomains",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Off: only the exact hosts above. On: also " +
                        "addresses like m.youtube.com for youtube.com",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = includeSubdomains,
                onCheckedChange = onIncludeSubdomainsChange,
            )
        }
    }
}
