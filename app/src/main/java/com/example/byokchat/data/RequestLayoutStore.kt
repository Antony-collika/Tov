package com.example.byokchat.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.util.UUID

class RequestLayoutStore(context: Context, private val settings: SettingsRepository) {
    private val plain = context.applicationContext.getSharedPreferences("request_layout", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _stored = MutableStateFlow(load())
    val storedLayout: StateFlow<RequestLayout> = _stored.asStateFlow()

    private val _effective = MutableStateFlow(effectiveOf(_stored.value))
    val effectiveLayout: StateFlow<RequestLayout> = _effective.asStateFlow()

    private val _layoutError = MutableStateFlow<String?>(errorOf(_stored.value))
    val layoutError: StateFlow<String?> = _layoutError.asStateFlow()

    private val _fileErrors = MutableStateFlow<List<String>>(emptyList())
    val fileErrors: StateFlow<List<String>> = _fileErrors.asStateFlow()

    fun setFileErrors(errors: List<String>) {
        _fileErrors.value = errors
    }

    private fun effectiveOf(layout: RequestLayout): RequestLayout {
        if (layout.isValid()) return layout
        return RequestLayout.defaultLayout(currentSystemText(layout))
    }

    private fun errorOf(layout: RequestLayout): String? = layout.validate().firstOrNull()

    private fun currentSystemText(layout: RequestLayout): String =
        layout.systemCard()?.text ?: settings.defaultSystemPrompt.value

    fun set(layout: RequestLayout) {
        _stored.value = layout
        _effective.value = effectiveOf(layout)
        _layoutError.value = errorOf(layout)
        plain.edit().putString("layout_json", json.encodeToString(RequestLayout.serializer(), layout)).apply()
    }

    fun update(transform: (RequestLayout) -> RequestLayout) = set(transform(_stored.value))

    fun updateCard(id: String, change: (RequestCard) -> RequestCard) {
        update { layout -> layout.copy(cards = layout.cards.map { if (it.id == id) change(it) else it }) }
    }

    fun moveCard(id: String, up: Boolean) {
        update { layout ->
            val cards = layout.cards.toMutableList()
            val i = cards.indexOfFirst { it.id == id }
            val j = if (up) i - 1 else i + 1
            if (i < 0 || j < 0 || j >= cards.size) layout
            else {
                val tmp = cards[i]; cards[i] = cards[j]; cards[j] = tmp
                layout.copy(cards = cards)
            }
        }
    }

    fun deleteCard(id: String) {
        update { layout -> layout.copy(cards = layout.cards.filter { it.id != id }) }
    }

    fun insertCard(card: RequestCard, index: Int) {
        update { layout ->
            if (layout.cards.any { it.id == card.id }) return@update layout
            val cards = layout.cards.toMutableList()
            cards.add(index.coerceIn(0, cards.size), card)
            layout.copy(cards = cards)
        }
    }

    fun addCard(kind: CardKind): String {
        if (kind == CardKind.SYSTEM || kind == CardKind.TIME || kind == CardKind.TOOLS) {
            _stored.value.cards.firstOrNull { it.kind == kind }?.let { return it.id }
        }
        val id = UUID.randomUUID().toString()
        update { layout ->
            val cards = layout.cards.toMutableList()
            val card = when (kind) {
                CardKind.SYSTEM -> RequestCard(id = id, kind = kind, text = currentSystemText(layout))
                CardKind.TIME -> RequestCard(id = id, kind = kind)
                CardKind.TOOLS -> RequestCard(id = id, kind = kind)
                else -> RequestCard(id = id, kind = CardKind.FREE, label = "Free card")
            }
            val historyIndex = cards.indexOfFirst { it.kind == CardKind.HISTORY }
            val lastTurnIndex = cards.indexOfFirst { it.kind == CardKind.LAST_TURN }
            val at = when {
                historyIndex >= 0 -> historyIndex
                lastTurnIndex >= 0 -> lastTurnIndex
                else -> cards.size
            }
            cards.add(at, card)
            layout.copy(cards = cards)
        }
        return id
    }

    fun reset() {
        set(RequestLayout.defaultLayout(currentSystemText(_stored.value)))
    }

    private fun load(): RequestLayout {
        val raw = plain.getString("layout_json", null)
            ?: return RequestLayout.layoutFromSettings(settings.defaultSystemPrompt.value)
        var decoded = runCatching { json.decodeFromString(RequestLayout.serializer(), raw) }
            .getOrDefault(RequestLayout.layoutFromSettings(settings.defaultSystemPrompt.value))
        var changed = false
        if (decoded.cards.none { it.kind == CardKind.METADATA }) {
            decoded = decoded.copy(
                cards = listOf(RequestCard(RequestLayout.METADATA_ID, CardKind.METADATA)) + decoded.cards
            )
            changed = true
        }
        if (changed) {
            plain.edit().putString("layout_json", json.encodeToString(RequestLayout.serializer(), decoded)).apply()
        }
        return decoded
    }
}
