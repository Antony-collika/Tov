package com.example.byokchat.ui

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.example.byokchat.container
import com.example.byokchat.tools.ToolException
import java.io.FileNotFoundException

@Composable
internal fun rememberCardFilePicker(
    onPicked: (String) -> Unit,
    onPickError: (String) -> Unit,
): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val fs = LocalContext.current.container.fs
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val relative = fs.relativePathForDocument(uri)
        if (relative != null) {
            onPicked(relative)
            return@rememberLauncherForActivityResult
        }
        val kept = fs.takeCardFilePermission(uri)
        if (!kept) {
            onPickError("Could not keep access to this file. Pick it again, or copy it into one of the playground folders.")
            return@rememberLauncherForActivityResult
        }
        onPicked(uri.toString())
    }
}

internal fun friendlyCardFileReadError(e: Throwable): String = when (e) {
    is SecurityException -> "Tov no longer has access to this file. Pick it again to restore access."
    is FileNotFoundException -> "This file could not be found. It may have been moved or deleted. Pick it again."
    is ToolException -> e.message ?: "Could not read this file."
    else -> "Could not read this file. Pick it again or choose another file."
}
