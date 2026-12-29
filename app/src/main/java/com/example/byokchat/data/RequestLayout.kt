package com.example.byokchat.data

import com.example.byokchat.chat.SystemPart
import com.example.byokchat.chat.SystemSource
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

enum class CardKind { METADATA, SYSTEM, TIME, FREE, HISTORY, LAST_TURN, TOOLS }

enum class FreeRole { SYSTEM, USER }

enum class HistoryPolicy { BUDGET, LAST_N, NO_CUT }

@Serializable
data class RequestCard(
    val id: String,
    val kind: CardKind,
    val enabled: Boolean = true,
    val label: String = "",
    val text: String = "",
    val role: FreeRole = FreeRole.SYSTEM,
    val policy: HistoryPolicy = HistoryPolicy.BUDGET,
    val lastTurns: Int = 10,
    val compactToolResults: Boolean = false,
    val compactToolResultsAfterTurns: Int = 5,
    val turnTags: Boolean = false,
    val includeErrorTurns: Boolean = false,
    val file: String? = null,
    val selectedToolUids: List<String>? = null,
) {
    fun effectiveSelectedToolUids(allUids: List<String>): List<String> =
        (selectedToolUids ?: allUids).distinct()
    fun displayName(): String = when (kind) {
        CardKind.METADATA -> "Metadata"
        CardKind.SYSTEM -> label.ifBlank { "System" }
        CardKind.TIME -> "Time"
        CardKind.FREE -> label.ifBlank { "Free card" }
        CardKind.HISTORY -> "History"
        CardKind.LAST_TURN -> "Last turn"
        CardKind.TOOLS -> "Main's Toolbox"
    }

    fun isFixed(): Boolean =
        kind == CardKind.METADATA || kind == CardKind.HISTORY || kind == CardKind.LAST_TURN
}

@Serializable
data class RequestLayout(val cards: List<RequestCard>) {

    companion object {
        const val METADATA_ID = "metadata"
        const val SYSTEM_ID = "system"
        const val TIME_ID = "time"
        const val TOOLS_ID = "tools"
        const val HISTORY_ID = "history"
        const val LAST_TURN_ID = "last-turn"

        const val TIME_NOW_UID = "time.now"

        fun currentTimeLine(vars: Map<String, String>): String {
            val now = LocalDateTime.now()
            val date = vars["date"] ?: now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
            val time = vars["time"] ?: now.format(DateTimeFormatter.ofPattern("HH:mm"))
            return "Current time: $date $time"
        }

        fun requestVars(model: String, provider: String): Map<String, String> {
            val now = LocalDateTime.now()
            return mapOf(
                "date" to now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
                "time" to now.format(DateTimeFormatter.ofPattern("HH:mm")),
                "model" to model,
                "provider" to provider,
            )
        }

        fun defaultLayout(systemPrompt: String): RequestLayout = RequestLayout(
            listOf(
                RequestCard(METADATA_ID, CardKind.METADATA),
                RequestCard(SYSTEM_ID, CardKind.SYSTEM, text = systemPrompt),
                RequestCard(TIME_ID, CardKind.TIME),
                RequestCard(TOOLS_ID, CardKind.TOOLS),
                RequestCard(HISTORY_ID, CardKind.HISTORY),
                RequestCard(LAST_TURN_ID, CardKind.LAST_TURN),
            )
        )

        fun layoutFromSettings(systemPrompt: String): RequestLayout = defaultLayout(systemPrompt)

        fun layoutWithNoTools(systemPrompt: String): RequestLayout {
            val fallback = defaultLayout(systemPrompt)
            return fallback.copy(cards = fallback.cards.map { card ->
                if (card.kind == CardKind.TOOLS) card.copy(selectedToolUids = emptyList()) else card
            })
        }
    }

    fun card(id: String): RequestCard? = cards.firstOrNull { it.id == id }
    fun metadataCard(): RequestCard? = cards.firstOrNull { it.kind == CardKind.METADATA }
    fun systemCard(): RequestCard? = cards.firstOrNull { it.kind == CardKind.SYSTEM }
    fun timeCard(): RequestCard? = cards.firstOrNull { it.kind == CardKind.TIME }
    fun toolsCard(): RequestCard? = cards.firstOrNull { it.kind == CardKind.TOOLS }

    fun safeEffectiveLayout(systemPrompt: String): RequestLayout {
        if (isValid()) return this
        val storedTools = cards.filter { it.kind == CardKind.TOOLS }
        val selected = when {
            storedTools.isEmpty() || storedTools.any { !it.enabled } -> emptyList()
            storedTools.any { it.selectedToolUids == null } &&
                storedTools.all { it.selectedToolUids == null } -> null
            else -> storedTools.mapNotNull { it.selectedToolUids }
                .reduceOrNull { acc, uids -> acc.intersect(uids.toSet()).toList() }
                ?: emptyList()
        }
        val fallback = defaultLayout(systemPrompt)
        return fallback.copy(cards = fallback.cards.map { card ->
            if (card.kind == CardKind.TOOLS) card.copy(selectedToolUids = selected) else card
        })
    }

    fun historyCard(): RequestCard? = cards.firstOrNull { it.kind == CardKind.HISTORY }
    fun lastTurnCard(): RequestCard? = cards.firstOrNull { it.kind == CardKind.LAST_TURN }

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        val metadata = cards.filter { it.kind == CardKind.METADATA }
        val history = cards.filter { it.kind == CardKind.HISTORY }
        val lastTurn = cards.filter { it.kind == CardKind.LAST_TURN }
        if (metadata.size != 1) errors += "The Metadata card must appear exactly once (found ${metadata.size})."
        if (metadata.size == 1) {
            if (cards.indexOf(metadata[0]) != 0) errors += "The Metadata card must be first."
            if (!metadata[0].enabled) errors += "The Metadata card cannot be turned off."
        }
        if (history.size != 1) errors += "The History card must appear exactly once (found ${history.size})."
        if (lastTurn.size != 1) errors += "The Last turn card must appear exactly once (found ${lastTurn.size})."
        if (history.size == 1 && lastTurn.size == 1) {
            if (cards.indexOf(history[0]) > cards.indexOf(lastTurn[0])) {
                errors += "The History card must be above the Last turn card."
            }
        }
        if (history.size == 1 && !history[0].enabled) errors += "The History card cannot be turned off."
        if (lastTurn.size == 1 && !lastTurn[0].enabled) errors += "The Last turn card cannot be turned off."
        if (cards.count { it.kind == CardKind.SYSTEM } > 1) errors += "The System card must appear at most once."
        if (cards.count { it.kind == CardKind.TIME } > 1) errors += "The Time card must appear at most once."
        if (cards.count { it.kind == CardKind.TOOLS } > 1) errors += "The Tools card must appear at most once."
        cards.filter { it.kind == CardKind.FREE && it.text.isBlank() && it.file.isNullOrBlank() }.forEach {
            errors += "The Free card \"${it.displayName()}\" is empty — write something, link a file, or delete it."
        }
        return errors
    }

    fun isValid(): Boolean = validate().isEmpty()

    fun substitute(text: String, vars: Map<String, String>): String {
        var out = text
        vars.forEach { (k, v) -> out = out.replace("{$k}", v) }
        return out
    }

    fun systemParts(vars: Map<String, String>): List<SystemPart> {
        val parts = mutableListOf<SystemPart>()
        for (card in cards) {
            if (!card.enabled) continue
            when (card.kind) {
                CardKind.SYSTEM ->
                    if (card.text.isNotBlank()) parts += SystemPart(substitute(card.text, vars), SystemSource.USER_PROMPT)
                CardKind.FREE ->
                    if (card.role == FreeRole.SYSTEM && card.text.isNotBlank()) {
                        parts += SystemPart(substitute(card.text, vars), SystemSource.USER_PROMPT)
                    }
                else -> { }
            }
        }
        if (timeCard()?.enabled == true) {
            parts += SystemPart(currentTimeLine(vars), SystemSource.APP_ADDED)
        }
        return parts
    }

    fun systemText(vars: Map<String, String>): String = systemParts(vars).joinToString("\n\n") { it.text }

    fun resolveFiles(readFile: (String) -> Result<String>): Pair<RequestLayout, List<String>> {
        val errors = mutableListOf<String>()
        val cards = this.cards.map { card ->
            val file = card.file
            if ((card.kind == CardKind.SYSTEM || card.kind == CardKind.FREE) && !file.isNullOrBlank()) {
                readFile(file).fold(
                    onSuccess = { content -> card.copy(text = content) },
                    onFailure = { e ->
                        errors += "Could not read the ${card.displayName()} card from '$file': ${e.message}"
                        card
                    },
                )
            } else card
        }
        return copy(cards = cards) to errors
    }

}
