package com.example.byokchat.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.byokchat.tools.WorkspaceFs

fun openFileAt(
    context: Context,
    fs: WorkspaceFs,
    path: String,
    onError: (String) -> Unit = {},
    inSessionStorage: Boolean = false,
) {
    if (path.isEmpty()) return
    val externalUri = runCatching { Uri.parse(path) }.getOrNull()
        ?.takeIf { !inSessionStorage && it.scheme == "content" }
    if (externalUri != null) {
        openUri(context, externalUri)
        return
    }
    val doc = runCatching { if (inSessionStorage) fs.findSession(path) else fs.find(path) }.getOrNull()
    if (doc == null) {
        onError("File not found: $path")
        return
    }
    openUri(context, doc.uri)
}

private fun openUri(context: Context, uri: Uri) {
    for (mime in listOf("text/markdown", "text/plain")) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            return
        } catch (e: Exception) {
        }
    }
    Toast.makeText(context, "No app can open this file.", Toast.LENGTH_SHORT).show()
}
