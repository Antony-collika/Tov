package com.example.byokchat.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Grouped tool sets (Duy, 21/12/2026): the 13 approved sets, closed
 * action enums, specific validation errors, per-action risk, and
 * migration of stored member uids / prefs.
 */
class ToolSetsTest {

    private fun args(json: String): JsonObject =
        Json.parseToJsonElement(json).jsonObject

    private fun groupedTools(): List<Tool> =
        (FsTools.build() + TextTools.build() + DataTools.build() + DailyTools.build())
            .filter { it.isGrouped }

    @Test
    fun thirteenApprovedSetsWithApprovedNames() {
        val names = groupedTools().map { it.defaultName }.toSet()
        assertEquals(
            setOf(
                "file_manage", "file_archive", "text_read", "text_edit_lines",
                "csv_analyze", "csv_edit", "json_read", "convert_format",
                "note", "todo",
            ),
            names,
        )
        // The three web sets are asserted in WebToolsTest (they need
        // browser deps to build); their uids are in WEB_TOOL_UIDS.
        assertTrue(
            WebTools.WEB_TOOL_UIDS.containsAll(
                listOf("web.url", "web.navigation", "web.tab"),
            ),
        )
    }

    @Test
    fun everySetHasClosedActionEnumMatchingItsActions() {
        for (tool in groupedTools()) {
            val props = tool.schema["properties"]!!.jsonObject
            val action = props["action"]!!.jsonObject
            val enum = (action["enum"] as JsonArray).map { it.jsonPrimitive.content }
            assertEquals(
                "${tool.defaultName} action enum",
                tool.actionRisks.keys.toSet(),
                enum.toSet(),
            )
            val required = tool.schema["required"]!!.jsonArray
                .map { it.jsonPrimitive.content }
            assertEquals(listOf("action"), required)
        }
    }

    @Test
    fun missingActionNamesTheClosedList() {
        val note = groupedTools().first { it.uid == "note" }
        val cause = note.validateArgs!!.invoke(args("""{"title":"x"}"""))!!
        assertTrue(
            cause.contains(
                "note needs an 'action'. Actions are: save, list, read, update, delete.",
            ),
        )
    }

    @Test
    fun unknownActionIsRefusedWithTheClosedList() {
        val note = groupedTools().first { it.uid == "note" }
        val cause = note.validateArgs!!.invoke(args("""{"action":"archive"}"""))!!
        assertTrue(cause.contains("\"archive\" is not an action of note"))
        assertTrue(cause.contains("save, list, read, update, delete"))
    }

    @Test
    fun foreignParameterIsRefusedByName() {
        val manage = groupedTools().first { it.uid == "fs.manage" }
        // new_name belongs to rename, not delete.
        val cause = manage.validateArgs!!.invoke(
            args("""{"action":"delete","path":"folder_01/a.txt","new_name":"b.txt"}"""),
        )!!
        assertTrue(
            cause.contains(
                "file_manage action \"delete\" does not take 'new_name'; it takes only: path.",
            ),
        )
    }

    @Test
    fun missingRequiredParameterNamesActionAndParameter() {
        val manage = groupedTools().first { it.uid == "fs.manage" }
        val cause = manage.validateArgs!!.invoke(
            args("""{"action":"copy","source":"folder_01/a.txt"}"""),
        )!!
        assertTrue(cause.contains("file_manage action \"copy\" needs 'dest'."))
    }

    @Test
    fun validCallPassesValidation() {
        val manage = groupedTools().first { it.uid == "fs.manage" }
        assertNull(
            manage.validateArgs!!.invoke(
                args("""{"action":"copy","source":"folder_01/a.txt","dest":"folder_01/b.txt"}"""),
            ),
        )
    }

    @Test
    fun everySetDescriptionCarriesCompactExample() {
        // Audit item 3: one few-shot example per set teaching
        // "only that action's parameters, never nulls".
        for (tool in groupedTools()) {
            assertTrue(
                "${tool.defaultName} description has no example",
                tool.defaultDescription.contains(" Example: {\"action\":\""),
            )
            assertTrue(
                "${tool.defaultName} example does not teach the shape",
                tool.defaultDescription.contains(
                    "Only that action's parameters — never nulls for other actions.",
                ),
            )
        }
    }

    @Test
    fun foreignNullAndEmptyAreRefusedByName() {
        // Audit item 3: a foreign null/empty is never silently
        // ignored — the error names the wrong field and the fields
        // this action actually takes.
        val manage = groupedTools().first { it.uid == "fs.manage" }
        val nullCause = manage.validateArgs!!.invoke(
            args("""{"action":"delete","path":"folder_01/a.txt","new_name":null}"""),
        )!!
        assertTrue(nullCause.contains("'new_name'"))
        assertTrue(nullCause.contains("it takes only: path"))
        val emptyCause = manage.validateArgs!!.invoke(
            args("""{"action":"delete","path":"folder_01/a.txt","dest":""}"""),
        )!!
        assertTrue(emptyCause.contains("'dest'"))
        assertTrue(emptyCause.contains("it takes only: path"))
    }

    @Test
    fun riskIsPerActionAndDeleteAlwaysAsks() {
        val manage = groupedTools().first { it.uid == "fs.manage" }
        assertEquals(Risk.DELETE, manage.riskFor(args("""{"action":"delete"}""")))
        assertEquals(Risk.WRITE, manage.riskFor(args("""{"action":"copy"}""")))
        // The set itself is never DELETE, so Manage tools can offer
        // Auto for the safe actions; modeFor still asks for delete.
        assertEquals(Risk.WRITE, manage.risk)
        val analyze = groupedTools().first { it.uid == "csv.analyze" }
        assertEquals(Risk.READ, analyze.risk)
        // json format overwrites in place: a write inside json_read.
        val json = groupedTools().first { it.uid == "json.read" }
        assertEquals(Risk.WRITE, json.riskFor(args("""{"action":"format"}""")))
        assertEquals(Risk.READ, json.riskFor(args("""{"action":"get"}""")))
        assertEquals("json.format", json.memberUidFor(args("""{"action":"format"}""")))
    }

    @Test
    fun descriptionsNameNoOldMemberTools() {
        val oldNames = listOf(
            "read_file", "read_many_files", "insert_lines",
            "delete_lines", "csv_read", "csv_filter", "csv_sort", "csv_stats",
            "csv_add_row", "csv_set_cell", "json_validate", "json_format",
            "json_get", "save_note", "list_notes", "read_note", "update_note",
            "delete_note", "add_todo", "list_todos", "complete_todo",
            "delete_todo", "web_navigate", "web_new_tab", "web_back",
            "web_forward", "web_reload", "web_stop", "web_list_tabs",
            "web_switch_tab", "web_close_tab",
        )
        val all = FsTools.build() + TextTools.build() + DataTools.build() +
            DailyTools.build()
        for (tool in all) {
            for (old in oldNames) {
                assertFalse(
                    "${tool.defaultName} description mentions $old",
                    tool.defaultDescription.contains(old),
                )
            }
        }
    }

    @Test
    fun storedMemberUidsMigrateToTheirSets() {
        assertEquals(
            listOf("note", "todo", "web.url", "txt.read_set", "fs.manage"),
            migrateToolUids(
                listOf(
                    "note.list", "note.save", "todo.add", "web.new_tab",
                    "txt.read_many", "fs.delete",
                ),
            ),
        )
        assertEquals("web.search", migrateToolUid("web.search"))
    }

    @Test
    fun prefsMigrationKeepsMostRestrictiveModeAndDropsMemberDescription() {
        val migrated = migrateToolPrefs(
            mapOf(
                "note.list" to ToolPref(mode = "AUTO", description = "List only."),
                "note.delete" to ToolPref(mode = "ASK"),
                "web.search" to ToolPref(mode = "OFF", description = "Search."),
            ),
        )
        assertEquals("ASK", migrated["note"]!!.mode)
        assertNull(migrated["note"]!!.description)
        assertEquals("OFF", migrated["web.search"]!!.mode)
        assertEquals("Search.", migrated["web.search"]!!.description)
    }
}
