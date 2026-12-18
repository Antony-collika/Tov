package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.example.byokchat.browser.AutoRunScripts
import com.example.byokchat.browser.AutoRunTiming
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.browser.MotionScripts
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.ScriptCheckpoint
import java.util.UUID

/** Why a script cannot auto-run, in the user's wording; null when it can. */
private fun autoRunBlocker(script: UserScript): String? =
    AutoRunScripts.eligibilityBlocker(script) { code, origin ->
        (ScriptCheckpoint.check(code, origin) as? CheckpointResult.Blocked)?.reason
    }

/**
 * Saved scripts in Browser settings (16/12/2026): the store the user
 * approved into, manageable by hand — create a script yourself,
 * enable/disable, edit the code, description, parameters and site
 * scope, delete. A script created here goes through the same
 * validation and scope rules as one the agent proposes; the only
 * difference is there is no approval dialog, because the user typing
 * and saving it is the approval. Same bottom-sheet pattern and theme
 * tokens as the Browser settings sheet it opens from.
 */
@OptIn(ExperimentalMaterial3Api::class)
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (editing == null && createNonce == null) {
                Text("Saved scripts", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Scripts saved for repeatable actions. The agent can run an enabled " +
                        "script without asking again, only on the sites listed for it. " +
                        "Auto-run is off unless you switch it on for a script: then it " +
                        "runs by itself on every matching page load, without the agent " +
                        "and without asking again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { createNonce = (createNonce ?: 0) + 1 },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("New script") }
                if (scripts.isEmpty()) {
                    Text(
                        "No saved scripts yet. Create one yourself, or ask the " +
                            "agent to save a repeatable action and approve it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                scripts.forEach { script ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "[${script.kind}] ${script.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (script.description.isNotBlank()) {
                                Text(
                                    script.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                "Sites: ${script.scopeSummary()}" +
                                    if (script.params.isEmpty()) ""
                                    else " · Parameters: " + script.params.joinToString(", ") {
                                        "${it.name} (${it.type}" +
                                            (if (it.required) ", required" else "") + ")"
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = script.enabled,
                            onCheckedChange = {
                                store.setEnabled(script.id, it)
                                tick++
                            },
                        )
                    }
                    AutoRunControls(
                        script = script,
                        onChange = { autoRun, timing ->
                            store.setAutoRun(script.id, autoRun, timing)
                            tick++
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editingId = script.id }) { Text("Edit") }
                        TextButton(onClick = { deleting = script }) { Text("Delete") }
                    }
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
                                scripts.filter { it.id != editing.id }.map { it.name },
                                forUser = true,
                            )
                            if (cause != null) {
                                cause
                            } else {
                                store.upsert(
                                    editing.copy(
                                        kind = draft.kind,
                                        name = draft.name.trim(),
                                        description = draft.description.trim(),
                                        code = draft.code,
                                        params = draft.params,
                                        sites = if (draft.allSites) emptyList()
                                        else UserScripts.normalizeSites(draft.sites),
                                        allSites = draft.allSites,
                                        enabled = enabled,
                                        autoRun = autoRun,
                                        autoRunTiming = autoRunTiming,
                                    ),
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
                        saveLabel = "Create script",
                        initial = null,
                        onCancel = { createNonce = null },
                        onSave = { draft, enabled, autoRun, autoRunTiming ->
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
                        },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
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

/**
 * Auto-run switch + timing for one script in the list. Only
 * intent scripts can auto-run; a script that cannot (required
 * parameters, a motion step, the safety checkpoint) says why
 * instead of offering a switch that would silently do nothing.
 */
@Composable
private fun AutoRunControls(
    script: UserScript,
    onChange: (Boolean, AutoRunTiming) -> Unit,
) {
    if (script.kind == MotionScripts.KIND_MOTION) return
    val blocker = autoRunBlocker(script)
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = blocker == null || script.autoRun) {
                onChange(!script.autoRun, script.autoRunTiming)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Auto-run", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Runs by itself on every matching page load, " +
                    "without asking again. Takes effect from the next load.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = script.autoRun,
            enabled = blocker == null || script.autoRun,
            onCheckedChange = { onChange(it, script.autoRunTiming) },
        )
    }
    if (script.autoRun) {
        AutoRunTimingSelector(
            timing = script.autoRunTiming,
            onTimingChange = { onChange(true, it) },
        )
        Text(
            "It stays off Cloudflare check pages. On all sites it also stays " +
                "off sites where ad blocking is off, and off sign-in, captcha " +
                "and payment sites.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (blocker != null) {
        Text(
            if (script.autoRun) {
                "Auto-run is on but this script will not run: $blocker"
            } else {
                "Cannot auto-run: $blocker"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** Early (default) or after load, with what each means. */
@Composable
internal fun AutoRunTimingSelector(
    timing: AutoRunTiming,
    onTimingChange: (AutoRunTiming) -> Unit,
) {
    Column {
        AutoRunTiming.entries.forEach { option ->
            Row(
                Modifier.fillMaxWidth().clickable { onTimingChange(option) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (timing == option) "●" else "○",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
                Column {
                    Text(option.label, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        option.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Create or edit one saved script: name, description, parameters,
 * scope, enabled and code. [initial] null = a new script, blank with
 * no sites allowed until the user lists some (or allows all sites)
 * and enabled by default, like an approved agent-created script.
 * [onSave] receives the typed draft, the enabled choice and the
 * auto-run choice, and returns the specific cause when it cannot
 * be saved, null on success. Auto-run starts off for a new
 * script; only the user switches it on here or in the list.
 */
@Composable
internal fun UserScriptForm(
    title: String,
    saveLabel: String,
    initial: UserScript?,
    onCancel: () -> Unit,
    onSave: (UserScriptDraft, Boolean, Boolean, AutoRunTiming) -> String?,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var description by remember { mutableStateOf(initial?.description ?: "") }
    var paramsText by remember {
        mutableStateOf(UserScripts.formatParams(initial?.params ?: emptyList()))
    }
    var allSites by remember { mutableStateOf(initial?.allSites ?: false) }
    var sitesText by remember { mutableStateOf(initial?.sites?.joinToString("\n") ?: "") }
    var code by remember { mutableStateOf(initial?.code ?: "") }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }
    var autoRun by remember { mutableStateOf(initial?.autoRun ?: false) }
    var autoRunTiming by remember {
        mutableStateOf(initial?.autoRunTiming ?: AutoRunTiming.EARLY)
    }
    var kind by remember { mutableStateOf(initial?.kind ?: MotionScripts.KIND_INTENT) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(title, style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(MotionScripts.KIND_INTENT, MotionScripts.KIND_MOTION).forEach { option ->
            TextButton(onClick = { kind = option }) {
                Text(
                    if (kind == option) "● $option" else "○ $option",
                    fontWeight = if (kind == option) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
    Text(
        if (kind == MotionScripts.KIND_MOTION) {
            "Motion: a recorded hand movement. The profile below is its fixed shape; " +
                "from/to points are chosen each run."
        } else {
            "Intent: a sequenced program in JavaScript. It can call a motion as a step: " +
                "await motion(\"Swipe up\", {from_x: 500, from_y: 800, to_x: 500, to_y: 300})"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
        supportingText = { Text("What the script does, in one short line.") },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = paramsText,
        onValueChange = { paramsText = it },
        label = { Text("Parameters") },
        placeholder = { Text("seconds | number | required | Second to seek to") },
        supportingText = {
            Text("One per line: name | type | required or optional | what it means. Types: string, number, boolean. Leave empty for none.")
        },
        minLines = 2,
        modifier = Modifier.fillMaxWidth(),
    )
    UserScriptScopeEditor(
        allSites = allSites,
        onAllSitesChange = { allSites = it },
        sitesText = sitesText,
        onSitesTextChange = { sitesText = it },
    )
    OutlinedTextField(
        value = code,
        onValueChange = { code = it },
        label = {
            Text(if (kind == MotionScripts.KIND_MOTION) "Motion profile" else "Code")
        },
        supportingText = {
            Text(
                if (kind == MotionScripts.KIND_MOTION) {
                    "Recorded movement profile (JSON). Edit with care; record again to replace it."
                } else {
                    "JavaScript. Read inputs from args, for example args.seconds. You can use await; the script waits for it. Return a value to report it."
                },
            )
        },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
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
            Modifier.fillMaxWidth().clickable { autoRun = !autoRun },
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
            Switch(checked = autoRun, onCheckedChange = { autoRun = it })
        }
        if (autoRun) {
            AutoRunTimingSelector(
                timing = autoRunTiming,
                onTimingChange = { autoRunTiming = it },
            )
        }
    }
    error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            val (params, paramsError) = UserScripts.parseParams(paramsText)
            if (paramsError != null) {
                error = paramsError
                return@Button
            }
            val draft = UserScriptDraft(
                name = name.trim(),
                description = description.trim(),
                code = code,
                params = params,
                sites = sitesText.lines().map { it.trim() }.filter { it.isNotEmpty() },
                allSites = allSites,
                kind = kind,
            )
            error = onSave(
                draft, enabled,
                autoRun && kind == MotionScripts.KIND_INTENT, autoRunTiming,
            )
        }) { Text(saveLabel) }
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

/**
 * The site-scope editor shared by the approval dialog and the edit
 * form: every site, or a list of hosts (one per line, subdomains
 * included).
 */
@Composable
internal fun UserScriptScopeEditor(
    allSites: Boolean,
    onAllSitesChange: (Boolean) -> Unit,
    sitesText: String,
    onSitesTextChange: (String) -> Unit,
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
            supportingText = { Text("One site per line. Subdomains are included.") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
