package com.example.byokchat.tools

import com.example.byokchat.util.humanSize
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.coroutines.CoroutineContext

data class ToolProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?,
) {
    val percent: Int?
        get() = if (totalBytes != null && totalBytes > 0) {
            (downloadedBytes * 100L / totalBytes).toInt().coerceIn(0, 100)
        } else {
            null
        }

    fun label(): String = when {
        percent != null -> "Running. Progress $percent%"
        downloadedBytes > 0 -> "Running. Downloaded ${humanSize(downloadedBytes)}…"
        else -> "Running…"
    }
}

class ToolProgressBroker {
    private val _progress = MutableStateFlow<Map<String, ToolProgress>>(emptyMap())
    val progress: StateFlow<Map<String, ToolProgress>> = _progress.asStateFlow()

    fun report(callId: String, downloadedBytes: Long, totalBytes: Long?) {
        _progress.update { it + (callId to ToolProgress(downloadedBytes, totalBytes)) }
    }

    fun clear(callId: String) {
        _progress.update { it - callId }
    }
}

class ToolProgressScope(val callId: String) : CoroutineContext.Element {
    companion object Key : CoroutineContext.Key<ToolProgressScope>

    override val key: CoroutineContext.Key<*> get() = Key
}

suspend fun ToolEnv.reportProgress(downloadedBytes: Long, totalBytes: Long?) {
    val scope = currentCoroutineContext()[ToolProgressScope] ?: return
    progress.report(scope.callId, downloadedBytes, totalBytes)
}
