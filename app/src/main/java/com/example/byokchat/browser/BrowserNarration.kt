package com.example.byokchat.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class BrowserNarrationGate(
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    data class Pop(val key: String, val text: String, val at: Long, val owner: String = "main")

    private val lock = Any()
    private val _visible = MutableStateFlow<Map<String, Pop>>(emptyMap())

    val visible: StateFlow<Map<String, Pop>> = _visible.asStateFlow()

    fun roundText(conversationId: String, owner: String, key: String, text: String) {
        synchronized(lock) {
            if (text.isBlank()) {
                _visible.update { map ->
                    if (map[conversationId]?.key == key) map - conversationId else map
                }
                return
            }
            val current = _visible.value[conversationId]
            val at = if (current?.key == key) current.at else nowMs()
            _visible.update { it + (conversationId to Pop(key, text, at, owner)) }
        }
    }

    fun roundFinished(conversationId: String, owner: String, key: String, text: String) =
        roundText(conversationId, owner, key, text)

    fun toolStarting(conversationId: String) {
        synchronized(lock) {
            val current = _visible.value[conversationId] ?: return
            _visible.update { it + (conversationId to current.copy(at = nowMs())) }
        }
    }

    fun actionExecuted(conversationId: String) = Unit

    fun toolFinished(conversationId: String, owner: String, completed: Boolean) = Unit

    fun isExpired(pop: Pop): Boolean =
        nowMs() - pop.at >= AUTO_DISMISS_MS

    fun dismiss(conversationId: String, key: String, at: Long) {
        synchronized(lock) {
            _visible.update { map ->
                val current = map[conversationId]
                if (current != null && current.key == key && current.at == at) {
                    map - conversationId
                } else {
                    map
                }
            }
        }
    }

    companion object {
        const val AUTO_DISMISS_MS = 5_000L
    }
}
