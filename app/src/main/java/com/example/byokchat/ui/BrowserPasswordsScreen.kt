package com.example.byokchat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.normalizeBrowserHost
import com.example.byokchat.ui.theme.TovShapes

@Composable
fun BrowserPasswordsScreen(
    vault: BrowserVault,
    nav: PasswordsNav,
    onNavChange: (PasswordsNav) -> Unit,
    faviconForHost: (String) -> Bitmap?,
) {
    var query by remember { mutableStateOf("") }
    key(nav) {
        when (nav) {
            PasswordsNav.List -> PasswordList(
                vault = vault,
                query = query,
                onQueryChange = { query = it },
                onOpenHost = { onNavChange(PasswordsNav.Detail(it)) },
                onAdd = { onNavChange(PasswordsNav.Add) },
                faviconForHost = faviconForHost,
            )
            PasswordsNav.Add -> AddPassword(
                vault = vault,
                onDone = { onNavChange(PasswordsNav.List) },
            )
            is PasswordsNav.Detail -> PasswordSiteDetail(
                vault = vault,
                host = nav.host,
                favicon = faviconForHost(nav.host),
                onOpenAccount = { username ->
                    onNavChange(PasswordsNav.Account(nav.host, username))
                },
                onBackToList = { onNavChange(PasswordsNav.List) },
            )
            is PasswordsNav.Account -> PasswordDetail(
                vault = vault,
                host = nav.host,
                username = nav.username,
                favicon = faviconForHost(nav.host),
                onEdit = {
                    onNavChange(PasswordsNav.Edit(nav.host, nav.username))
                },
                onDeleted = {
                    onNavChange(
                        if (vault.usernames(nav.host).isEmpty()) {
                            PasswordsNav.List
                        } else {
                            PasswordsNav.Detail(nav.host)
                        },
                    )
                },
                onBackToList = { onNavChange(PasswordsNav.Detail(nav.host)) },
            )
            is PasswordsNav.Edit -> EditPassword(
                vault = vault,
                host = nav.host,
                username = nav.username,
                onDone = { editedUsername ->
                    onNavChange(PasswordsNav.Account(nav.host, editedUsername))
                },
            )
        }
    }
}

@Composable
private fun PasswordsCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = TovShapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column { content() } }
}

@Composable
private fun HostAvatar(host: String, favicon: Bitmap?) {
    Box(
        Modifier.size(40.dp).background(
            MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape,
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (favicon != null) {
            Image(
                bitmap = favicon.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(25.dp),
            )
        } else {
            Text(
                host.trim().firstOrNull()?.uppercase() ?: "?",
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun PasswordList(
    vault: BrowserVault,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenHost: (String) -> Unit,
    onAdd: () -> Unit,
    faviconForHost: (String) -> Bitmap?,
) {
    var refreshTick by remember { mutableStateOf(0) }
    val sites = remember(refreshTick) { vault.listSites() }
    val shown = filterPasswordSites(sites, query)
    val neverHosts = remember(refreshTick) { vault.neverSaveHosts() }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text("Search passwords") },
        singleLine = true,
        leadingIcon = {
            Icon(Icons.Default.Search, contentDescription = null)
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = "Clear search")
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    PasswordsCard {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable { onAdd() }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "Add password",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
    PasswordsCard {
        if (shown.isEmpty()) {
            Text(
                if (sites.isEmpty()) {
                    "No saved passwords yet. Add one above, or save a " +
                        "password when a site asks."
                } else {
                    "No saved sites match \"${query.trim()}\"."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        shown.forEachIndexed { index, site ->
            if (index > 0) SettingsRowDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .clickable { onOpenHost(site.host) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HostAvatar(
                    site.host,
                    remember(site.host) { faviconForHost(site.host) },
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        site.host,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        accountCountLabel(site.usernames.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
    if (neverHosts.isNotEmpty()) {
        SectionTitle("Never saved for")
        PasswordsCard {
            neverHosts.forEachIndexed { index, host ->
                if (index > 0) SettingsRowDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        host,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        vault.setNeverSave(host, false)
                        refreshTick++
                    }) { Text("Remove") }
                }
            }
        }
    }
    Text(
        "Passwords are stored encrypted on this device. The agent " +
            "can fill a saved password on its site but cannot read it.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun PasswordSiteDetail(
    vault: BrowserVault,
    host: String,
    favicon: Bitmap?,
    onOpenAccount: (String) -> Unit,
    onBackToList: () -> Unit,
) {
    val usernames = remember(host) { vault.usernames(host) }
    if (usernames.isEmpty()) {
        PasswordsCard {
            Text(
                "No saved passwords for this site.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        Button(
            onClick = onBackToList,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) { Text("Back to list") }
        return
    }
    PasswordsCard {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HostAvatar(host, favicon)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    host,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    accountCountLabel(usernames.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        usernames.forEachIndexed { index, username ->
            if (index > 0) SettingsRowDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .clickable { onOpenAccount(username) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    username.ifBlank { "No username" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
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
private fun PasswordDetail(
    vault: BrowserVault,
    host: String,
    username: String,
    favicon: Bitmap?,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onBackToList: () -> Unit,
) {
    val context = LocalContext.current
    val accountExists = remember(host, username) {
        vault.getLogin(host, username) != null
    }
    var unlockedPassword by remember(host, username) {
        mutableStateOf<String?>(null)
    }
    var revealed by remember(host, username) { mutableStateOf(false) }
    var authMessage by remember(host, username) {
        mutableStateOf<String?>(null)
    }
    var showDeleteDialog by remember(host, username) {
        mutableStateOf(false)
    }

    fun unlock(subtitle: String, onUnlocked: (String) -> Unit) {
        val already = unlockedPassword
        if (already != null) {
            authMessage = null
            onUnlocked(already)
            return
        }
        authenticateDevice(context, subtitle) { error ->
            if (error != null) {
                authMessage = error
            } else {
                val password = vault.getLogin(host, username)?.password
                if (password == null) {
                    authMessage = "This saved password no longer exists."
                } else {
                    authMessage = null
                    unlockedPassword = password
                    onUnlocked(password)
                }
            }
        }
    }

    if (!accountExists) {
        PasswordsCard {
            Text(
                "This saved password no longer exists.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        Button(
            onClick = onBackToList,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) { Text("Back to list") }
        return
    }

    PasswordsCard {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HostAvatar(host, favicon)
            Spacer(Modifier.width(12.dp))
            Text(
                host,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Username",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    username.ifBlank { "No username" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = {
                    copySensitive(context, "Username", username)
                    toast(context, "Username copied")
                },
                enabled = username.isNotBlank(),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy username")
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Password",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (revealed && unlockedPassword != null) {
                        unlockedPassword.orEmpty()
                    } else {
                        "••••••••"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = {
                if (revealed) {
                    revealed = false
                } else {
                    unlock("to view the password for $host") { revealed = true }
                }
            }) {
                Icon(
                    if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (revealed) "Hide password" else "Show password",
                )
            }
            IconButton(onClick = {
                unlock("to copy the password for $host") { password ->
                    copySensitive(context, "Password", password)
                    toast(context, "Password copied")
                }
            }) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy password")
            }
        }
    }
    authMessage?.let { message ->
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(
            onClick = { unlock("to edit the password for $host") { onEdit() } },
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Edit")
        }
        OutlinedButton(
            onClick = { showDeleteDialog = true },
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
            modifier = Modifier.weight(1f),
        ) {
            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Delete")
        }
    }
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete password?") },
            text = {
                Text(
                    "The saved password for $host will be deleted. " +
                        "Autofill for this site will stop.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        vault.deleteLogin(host, username)
                        toast(context, "Password deleted")
                        onDeleted()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text("Password") },
        singleLine = true,
        visualTransformation = if (shown) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(
                    if (shown) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (shown) "Hide password" else "Show password",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SaveDiscardRow(onSave: () -> Unit, onDiscard: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedButton(onClick = onDiscard, modifier = Modifier.weight(1f)) {
            Text("Discard")
        }
        Button(onClick = onSave, modifier = Modifier.weight(1f)) {
            Text("Save")
        }
    }
}

@Composable
private fun AddPassword(vault: BrowserVault, onDone: () -> Unit) {
    val context = LocalContext.current
    var host by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun save() {
        val problem = validateNewPassword(
            host,
            username,
            password,
            vault.usernames(normalizeBrowserHost(host)),
        )
        if (problem != null) {
            error = problem
            return
        }
        vault.saveLogin(normalizeBrowserHost(host), username.trim(), password)
        toast(context, "Password saved")
        onDone()
    }

    SectionTitle("Add password")
    PasswordsCard {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("Website") },
                placeholder = { Text("example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            PasswordField(password, { password = it }, ::save)
            error?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
    SaveDiscardRow(onSave = ::save, onDiscard = onDone)
}

@Composable
private fun EditPassword(
    vault: BrowserVault,
    host: String,
    username: String,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val login = remember(host, username) { vault.getLogin(host, username) }
    var editedUsername by remember(host, username) {
        mutableStateOf(login?.username.orEmpty())
    }
    var password by remember(host, username) {
        mutableStateOf(login?.password.orEmpty())
    }
    var error by remember(host, username) { mutableStateOf<String?>(null) }

    fun save() {
        val problem = validateEditedPassword(
            editedUsername,
            password,
            vault.usernames(host).filterNot { it == username },
        )
        if (problem != null) {
            error = problem
            return
        }
        val trimmedUsername = editedUsername.trim()
        if (trimmedUsername != username) {
            vault.deleteLogin(host, username)
        }
        vault.saveLogin(host, trimmedUsername, password)
        toast(context, "Password updated")
        onDone(trimmedUsername)
    }

    SectionTitle("Edit password")
    PasswordsCard {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = host,
                onValueChange = {},
                label = { Text("Website") },
                singleLine = true,
                enabled = false,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = editedUsername,
                onValueChange = { editedUsername = it },
                label = { Text("Username") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            PasswordField(password, { password = it }, ::save)
            error?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
    SaveDiscardRow(
        onSave = ::save,
        onDiscard = { onDone(username) },
    )
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun copySensitive(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
        as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply {
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    clipboard.setPrimaryClip(clip)
}
