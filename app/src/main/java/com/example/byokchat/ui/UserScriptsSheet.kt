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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.browser.UserScripts

/**
 * Saved scripts in Browser settings (16/12/2026): the store the user
 * approved into, manageable by hand — enable/disable, edit the code,
 * description, parameters and site scope, delete. New scripts arrive
 * only through the agent's create tool and its approval dialog; this
 * sheet never creates one silently. Same bottom-sheet pattern and
 * theme tokens as the Browser settings sheet it opens from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserScriptsSheet(store: UserScriptStore, onDismiss: () -> Unit) {
    var tick by remember { mutableStateOf(0) }
    val scripts = remember(tick) { store.list() }
    var editingId by remember { mutableStateOf<String?>(null) }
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
            if (editing == null) {
                Text("Saved scripts", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Scripts you approved once. The agent can run an enabled script " +
                        "without asking again, only on the sites listed for it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (scripts.isEmpty()) {
                    Text(
                        "No saved scripts yet. Ask the agent to save a repeatable " +
                            "action, and it will appear here after you approve it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                scripts.forEach { script ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editingId = script.id }) { Text("Edit") }
                        TextButton(onClick = { deleting = script }) { Text("Delete") }
                    }
                }
            } else {
                UserScriptEditForm(
                    script = editing,
                    otherNames = scripts.filter { it.id != editing.id }.map { it.name },
                    onCancel = { editingId = null },
                    onSave = { updated ->
                        store.upsert(updated)
                        editingId = null
                        tick++
                    },
                )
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

/** Edit one saved script: name, description, parameters, scope and code. */
@Composable
private fun UserScriptEditForm(
    script: UserScript,
    otherNames: List<String>,
    onCancel: () -> Unit,
    onSave: (UserScript) -> Unit,
) {
    var name by remember(script.id) { mutableStateOf(script.name) }
    var description by remember(script.id) { mutableStateOf(script.description) }
    var paramsText by remember(script.id) {
        mutableStateOf(UserScripts.formatParams(script.params))
    }
    var allSites by remember(script.id) { mutableStateOf(script.allSites) }
    var sitesText by remember(script.id) { mutableStateOf(script.sites.joinToString("\n")) }
    var code by remember(script.id) { mutableStateOf(script.code) }
    var error by remember(script.id) { mutableStateOf<String?>(null) }

    Text("Edit script", style = MaterialTheme.typography.titleMedium)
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
    OutlinedTextField(
        value = paramsText,
        onValueChange = { paramsText = it },
        label = { Text("Parameters") },
        placeholder = { Text("seconds | number | required | Second to seek to") },
        supportingText = {
            Text("One per line: name | type | required or optional | what it means. Types: string, number, boolean.")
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
        label = { Text("Code") },
        supportingText = {
            Text("JavaScript. Read inputs from args, for example args.seconds, and return a value to report it.")
        },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        minLines = 6,
        modifier = Modifier.fillMaxWidth(),
    )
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
            val rawSites = sitesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val draft = UserScriptDraft(
                name = name.trim(),
                description = description.trim(),
                code = code,
                params = params,
                sites = rawSites,
                allSites = allSites,
            )
            val cause = UserScripts.validateDraft(draft, otherNames)
            if (cause != null) {
                error = cause
                return@Button
            }
            onSave(
                script.copy(
                    name = draft.name,
                    description = draft.description,
                    code = draft.code,
                    params = draft.params,
                    sites = if (allSites) emptyList() else UserScripts.normalizeSites(rawSites),
                    allSites = allSites,
                ),
            )
        }) { Text("Save") }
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
