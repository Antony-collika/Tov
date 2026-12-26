package com.example.byokchat.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

internal class MenuAction(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
internal fun MessageMenuDropdown(actions: List<MenuAction>, lockedNote: String?, offset: DpOffset = DpOffset.Zero, onDismiss: () -> Unit) {
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        offset = offset,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 8.dp,
    ) {
        if (lockedNote != null && actions.any { !it.enabled }) {
            Text(
                lockedNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        actions.forEach { a ->
            val color = when {
                !a.enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                a.destructive -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            }
            DropdownMenuItem(
                text = { Text(a.label, color = color) },
                onClick = { onDismiss(); a.onClick() },
                leadingIcon = { Icon(a.icon, contentDescription = null, tint = color) },
                enabled = a.enabled,
            )
        }
    }
}
