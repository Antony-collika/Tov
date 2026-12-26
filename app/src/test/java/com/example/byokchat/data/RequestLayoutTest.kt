package com.example.byokchat.data

import com.example.byokchat.ai.ToolDef
import com.example.byokchat.chat.SystemPart
import com.example.byokchat.chat.SystemSource
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestLayoutTest {

    private fun defs() = listOf(
        ToolDef("current_time", "Get the current date and time", buildJsonObject {}),
        ToolDef("calculator", "Evaluate a math expression", buildJsonObject {}),
    )

    @Test
    fun defaultLayoutReproducesTheOldRequest() {
        val layout = RequestLayout.layoutFromSettings("Be helpful")
        assertEquals(
            listOf(CardKind.METADATA, CardKind.SYSTEM, CardKind.TIME, CardKind.TOOLS, CardKind.HISTORY, CardKind.LAST_TURN),
            layout.cards.map { it.kind },
        )
        assertTrue(layout.cards.all { it.enabled })
        assertTrue(layout.isValid())
        assertEquals(emptyList<String>(), layout.validate())
        assertEquals("Be helpful", layout.systemCard()?.text)
        val vars = mapOf("date" to "2026-11-10", "time" to "14:32")
        assertEquals("Be helpful\n\nCurrent time: 2026-11-10 14:32", layout.systemText(vars))
        assertEquals(
            listOf(
                SystemPart("Be helpful", SystemSource.USER_PROMPT),
                SystemPart("Current time: 2026-11-10 14:32", SystemSource.APP_ADDED),
            ),
            layout.systemParts(vars),
        )
    }

    @Test
    fun historyBelowLastTurnIsAnError() {
        val layout = RequestLayout.defaultLayout("x").copy(
            cards = listOf(
                RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, text = "x"),
                RequestCard(RequestLayout.LAST_TURN_ID, CardKind.LAST_TURN),
                RequestCard(RequestLayout.HISTORY_ID, CardKind.HISTORY),
            )
        )
        val errors = layout.validate()
        assertFalse(layout.isValid())
        assertTrue(errors.any { it.contains("History") && it.contains("above") })
    }

    @Test
    fun duplicateFixedCardsAreErrors() {
        val base = RequestLayout.defaultLayout("x").cards
        val dup = RequestLayout(base + RequestCard("history-2", CardKind.HISTORY))
        assertTrue(dup.validate().any { it.contains("History") && it.contains("exactly once") })
        val noHistory = RequestLayout(base.filter { it.kind != CardKind.HISTORY })
        assertTrue(noHistory.validate().any { it.contains("History") })
    }

    @Test
    fun fixedCardsCannotBeTurnedOff() {
        val layout = RequestLayout.defaultLayout("x").copy(
            cards = RequestLayout.defaultLayout("x").cards.map {
                if (it.kind == CardKind.HISTORY) it.copy(enabled = false) else it
            }
        )
        assertTrue(layout.validate().any { it.contains("History") && it.contains("turned off") })
    }

    @Test
    fun emptyFreeCardIsAnErrorNamingTheCard() {
        val layout = RequestLayout.defaultLayout("x").copy(
            cards = RequestLayout.defaultLayout("x").cards +
                RequestCard("free-1", CardKind.FREE, label = "My note", text = "  ")
        )
        assertTrue(layout.validate().any { it.contains("My note") })
    }

    @Test
    fun timeCardOffKeepsTimeTool() {
        val layout = RequestLayout.defaultLayout("x").copy(
            cards = RequestLayout.defaultLayout("x").cards.map {
                if (it.kind == CardKind.TIME) it.copy(enabled = false) else it
            }
        )
        assertEquals(defs(), layout.effectiveToolDefs(defs()))
    }

    @Test
    fun timeCardOnAppendsTimeLineAtEndOfSystem() {
        val layout = RequestLayout.defaultLayout("Be helpful")
        val vars = mapOf("date" to "2026-11-10", "time" to "14:32")
        val parts = layout.systemParts(vars)
        assertEquals(SystemPart("Current time: 2026-11-10 14:32", SystemSource.APP_ADDED), parts.last())
        assertEquals("Be helpful\n\nCurrent time: 2026-11-10 14:32", layout.systemText(vars))
    }

    @Test
    fun timeCardOffAddsNoTimeLine() {
        val layout = RequestLayout.defaultLayout("Be helpful").copy(
            cards = RequestLayout.defaultLayout("Be helpful").cards.map {
                if (it.kind == CardKind.TIME) it.copy(enabled = false) else it
            }
        )
        val vars = mapOf("date" to "2026-11-10", "time" to "14:32")
        assertEquals(
            listOf(SystemPart("Be helpful", SystemSource.USER_PROMPT)),
            layout.systemParts(vars),
        )
        assertEquals("Be helpful", layout.systemText(vars))
    }

    @Test
    fun noTimeCardAddsNoTimeLine() {
        val layout = RequestLayout(
            listOf(
                RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, text = "Be helpful"),
                RequestCard(RequestLayout.HISTORY_ID, CardKind.HISTORY),
                RequestCard(RequestLayout.LAST_TURN_ID, CardKind.LAST_TURN),
            )
        )
        assertEquals(
            listOf(SystemPart("Be helpful", SystemSource.USER_PROMPT)),
            layout.systemParts(mapOf("date" to "2026-11-10", "time" to "14:32")),
        )
    }

    @Test
    fun timeLineHasDateAndTimeOnly() {
        assertEquals(
            "Current time: 2026-11-10 14:32",
            RequestLayout.currentTimeLine(mapOf("date" to "2026-11-10", "time" to "14:32")),
        )
    }

    @Test
    fun toolsCardOffRemovesAllTools() {
        val layout = RequestLayout.defaultLayout("x").copy(
            cards = RequestLayout.defaultLayout("x").cards.map {
                if (it.kind == CardKind.TOOLS) it.copy(enabled = false) else it
            }
        )
        assertEquals(emptyList<ToolDef>(), layout.effectiveToolDefs(defs()))
    }

    @Test
    fun noTimeOrToolsCardKeepsTools() {
        val layout = RequestLayout(
            listOf(
                RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, text = "x"),
                RequestCard(RequestLayout.HISTORY_ID, CardKind.HISTORY),
                RequestCard(RequestLayout.LAST_TURN_ID, CardKind.LAST_TURN),
            )
        )
        assertEquals(defs(), layout.effectiveToolDefs(defs()))
    }

    @Test
    fun variablesAreSubstitutedInCardText() {
        val layout = RequestLayout.defaultLayout("You are {model} from {provider}").copy(
            cards = RequestLayout.defaultLayout("You are {model} from {provider}").cards +
                RequestCard("free-1", CardKind.FREE, text = "Today is {date} {time}.", role = FreeRole.SYSTEM)
        )
        val vars = mapOf("date" to "2026-11-10", "time" to "14:32", "model" to "claude-x", "provider" to "Anthropic")
        assertEquals("You are claude-x from Anthropic", layout.systemParts(vars)[0].text)
        assertEquals("Today is 2026-11-10 14:32.", layout.systemParts(vars)[1].text)
        assertEquals("Current time: 2026-11-10 14:32", layout.systemParts(vars)[2].text)
        assertEquals(SystemSource.APP_ADDED, layout.systemParts(vars)[2].source)
        assertEquals(
            "You are claude-x from Anthropic\n\nToday is 2026-11-10 14:32.\n\nCurrent time: 2026-11-10 14:32",
            layout.systemText(vars),
        )
    }

    @Test
    fun resolveFilesReplacesTextAndReportsErrors() {
        val layout = RequestLayout.defaultLayout("typed").copy(
            cards = RequestLayout.defaultLayout("typed").cards.map {
                if (it.kind == CardKind.SYSTEM) it.copy(file = "folder_01/prompts/system.md") else it
            } + RequestCard("free-1", CardKind.FREE, text = "old", file = "folder_01/prompts/missing.md")
        )
        val (resolved, errors) = layout.resolveFiles { path ->
            if (path == "folder_01/prompts/system.md") Result.success("from file")
            else Result.failure(Exception("Not found: $path"))
        }
        assertEquals("from file", resolved.systemCard()?.text)
        assertEquals("old", resolved.card("free-1")?.text)
        assertEquals(1, errors.size)
        assertTrue(errors[0].contains("missing.md"))
    }

    @Test
    fun fileMayHaveAnyExtension() {
        val layout = RequestLayout.defaultLayout("x").copy(
            cards = RequestLayout.defaultLayout("x").cards.map {
                if (it.kind == CardKind.SYSTEM) it.copy(file = "folder_01/prompts/system.txt") else it
            }
        )
        assertTrue(layout.validate().none { it.contains(".md") })
    }

    @Test
    fun freeSystemCardSitsInOrderWithSystem() {
        val layout = RequestLayout.defaultLayout("Base").copy(
            cards = listOf(
                RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, text = "Base"),
                RequestCard("free-1", CardKind.FREE, text = "Extra rules", role = FreeRole.SYSTEM),
                RequestCard(RequestLayout.HISTORY_ID, CardKind.HISTORY),
                RequestCard(RequestLayout.LAST_TURN_ID, CardKind.LAST_TURN),
            )
        )
        assertEquals(listOf("Base", "Extra rules"), layout.systemParts(emptyMap()).map { it.text })
    }

    @Test
    fun noSavedToolsSelectionDefaultsToAllTools() {
        val all = listOf("time.now", "txt.read_set", "web.search")
        assertEquals(all, RequestLayout.defaultLayout("x").toolsCard()?.effectiveSelectedToolUids(all))
        assertNull(RequestLayout.defaultLayout("x").toolsCard()?.selectedToolUids)
    }

    @Test
    fun savedEmptyToolsSelectionMeansZeroTools() {
        val card = RequestCard(RequestLayout.TOOLS_ID, CardKind.TOOLS, selectedToolUids = emptyList())
        assertEquals(emptyList<String>(), card.effectiveSelectedToolUids(listOf("time.now", "txt.read_set", "web.search")))
    }

    @Test
    fun savedToolsSelectionIsKeptAsIs() {
        val card = RequestCard(RequestLayout.TOOLS_ID, CardKind.TOOLS, selectedToolUids = listOf("txt.read_set"))
        assertEquals(listOf("txt.read_set"), card.effectiveSelectedToolUids(listOf("time.now", "txt.read_set", "web.search")))
    }

    @Test
    fun subOnlyToolsAreNeverOfferedToMain() {
        val all = listOf("time.now", "sub.wake", "sub.send", "web.search")
        assertEquals(
            listOf("time.now", "web.search"),
            RequestLayout.defaultLayout("x").toolsCard()?.effectiveSelectedToolUids(all),
        )
        val card = RequestCard(
            RequestLayout.TOOLS_ID, CardKind.TOOLS,
            selectedToolUids = listOf("sub.wake", "web.search", "sub.send"),
        )
        assertEquals(listOf("web.search"), card.effectiveSelectedToolUids(all))
    }

    @Test
    fun selectedToolUidsRoundTripThroughJson() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val card = RequestCard(
            RequestLayout.TOOLS_ID, CardKind.TOOLS,
            selectedToolUids = listOf("time.now", "txt.read"),
        )
        val decoded = json.decodeFromString(
            RequestCard.serializer(),
            json.encodeToString(RequestCard.serializer(), card),
        )
        assertEquals(listOf("time.now", "txt.read"), decoded.selectedToolUids)
    }

    @Test
    fun savedEmptyToolsSelectionRoundTripsAsEmptyNotNull() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val card = RequestCard(RequestLayout.TOOLS_ID, CardKind.TOOLS, selectedToolUids = emptyList())
        val decoded = json.decodeFromString(
            RequestCard.serializer(),
            json.encodeToString(RequestCard.serializer(), card),
        )
        assertEquals(emptyList<String>(), decoded.selectedToolUids)
        assertEquals(emptyList<String>(), decoded.effectiveSelectedToolUids(listOf("time.now")))
    }

    @Test
    fun toolsSelectionMissingFromJsonMeansNoSavedChoice() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString(
            RequestCard.serializer(),
            """{"id":"tools","kind":"TOOLS"}""",
        )
        assertNull(decoded.selectedToolUids)
        assertEquals(listOf("time.now"), decoded.effectiveSelectedToolUids(listOf("time.now")))
    }

    @Test
    fun metadataCardMustBeExactlyOnceFirstAndAlwaysOn() {
        val base = RequestLayout.defaultLayout("x").cards
        val noMetadata = RequestLayout(base.filter { it.kind != CardKind.METADATA })
        assertTrue(noMetadata.validate().any { it.contains("Metadata") && it.contains("exactly once") })
        val dup = RequestLayout(base + RequestCard("metadata-2", CardKind.METADATA))
        assertTrue(dup.validate().any { it.contains("Metadata") && it.contains("exactly once") })
        val notFirst = RequestLayout(base.filter { it.kind != CardKind.METADATA } + RequestCard(RequestLayout.METADATA_ID, CardKind.METADATA))
        assertTrue(notFirst.validate().any { it.contains("Metadata") && it.contains("first") })
        val off = RequestLayout(base.map { if (it.kind == CardKind.METADATA) it.copy(enabled = false) else it })
        assertTrue(off.validate().any { it.contains("Metadata") && it.contains("turned off") })
        assertTrue(RequestLayout.defaultLayout("x").metadataCard()?.isFixed() == true)
    }

    @Test
    fun systemDisplayNameUsesLabelWhenSet() {
        assertEquals("System", RequestLayout.defaultLayout("x").systemCard()?.displayName())
        val named = RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, label = "My rules", text = "x")
        assertEquals("My rules", named.displayName())
        val blank = RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, label = "   ", text = "x")
        assertEquals("System", blank.displayName())
        assertEquals("Free card", RequestCard("f", CardKind.FREE).displayName())
        assertEquals("Note", RequestCard("f", CardKind.FREE, label = "Note").displayName())
    }
}
