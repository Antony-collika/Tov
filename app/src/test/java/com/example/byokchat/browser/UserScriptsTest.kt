package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** User script store core (16/12/2026): params, scope, persistence codec. */
class UserScriptsTest {

    private fun seekScript() = UserScript(
        id = "seek-1",
        name = "YouTube seek",
        description = "Seek the YouTube video to an exact second.",
        code = "var v = document.querySelector('video');\n" +
            "if (!v) return 'no video';\n" +
            "v.currentTime = args.seconds;\n" +
            "return v.currentTime;",
        params = listOf(
            UserScriptParam("seconds", "number", required = true, description = "Second to seek to"),
        ),
        sites = listOf("youtube.com"),
        createdAt = 123L,
    )

    private fun json(text: String): JsonObject =
        Json.parseToJsonElement(text) as JsonObject

    // ---------------------------------------------------------- params

    @Test
    fun `valid params pass and keep declared order`() {
        val script = seekScript().copy(
            params = listOf(
                UserScriptParam("seconds", "number", required = true),
                UserScriptParam("label", "string"),
                UserScriptParam("play", "boolean"),
            ),
        )
        val check = UserScripts.validateParams(
            script, json("""{"play":true,"seconds":90,"label":"intro"}"""),
        )
        val ok = check as UserScripts.ParamCheck.Ok
        assertEquals(listOf("seconds", "label", "play"), ok.values.keys.toList())
        assertEquals("""{"seconds":90,"label":"intro","play":true}""", ok.values.toString())
    }

    @Test
    fun `missing required param names the cause`() {
        val check = UserScripts.validateParams(seekScript(), json("{}"))
        val error = check as UserScripts.ParamCheck.Error
        assertTrue(error.cause.contains("\"seconds\""))
        assertTrue(error.cause.contains("Second to seek to"))
    }

    @Test
    fun `unknown param is rejected with the declared list`() {
        val check = UserScripts.validateParams(seekScript(), json("""{"seconds":5,"speed":2}"""))
        val error = check as UserScripts.ParamCheck.Error
        assertTrue(error.cause.contains("\"speed\""))
        assertTrue(error.cause.contains("seconds (number, required)"))
    }

    @Test
    fun `wrong types are rejected, never converted`() {
        val asText = UserScripts.validateParams(seekScript(), json("""{"seconds":"90"}"""))
        assertTrue((asText as UserScripts.ParamCheck.Error).cause.contains("must be a number"))
        val asBool = UserScripts.validateParams(seekScript(), json("""{"seconds":true}"""))
        assertTrue(asBool is UserScripts.ParamCheck.Error)
        val asObject = UserScripts.validateParams(seekScript(), json("""{"seconds":{"x":1}}"""))
        assertTrue((asObject as UserScripts.ParamCheck.Error).cause.contains("not an object or list"))
    }

    @Test
    fun `optional param may be omitted or null`() {
        val script = seekScript().copy(
            params = listOf(
                UserScriptParam("seconds", "number", required = true),
                UserScriptParam("label", "string"),
            ),
        )
        val omitted = UserScripts.validateParams(script, json("""{"seconds":1}"""))
        assertEquals("""{"seconds":1}""", (omitted as UserScripts.ParamCheck.Ok).values.toString())
        val nulled = UserScripts.validateParams(script, json("""{"seconds":1,"label":null}"""))
        assertEquals("""{"seconds":1}""", (nulled as UserScripts.ParamCheck.Ok).values.toString())
    }

    // ----------------------------------------------------------- scope

    @Test
    fun `site scope covers bare and www, subdomains only with the tick`() {
        val script = seekScript()
        assertTrue(UserScripts.matchesScope(script, "https://youtube.com/watch?v=x"))
        assertTrue(UserScripts.matchesScope(script, "https://www.youtube.com/watch?v=x"))
        // Chunk 3: no subdomain tick, no subdomain scope.
        assertFalse(UserScripts.matchesScope(script, "https://m.youtube.com/watch?v=x"))
        val ticked = script.copy(includeSubdomains = true)
        assertTrue(UserScripts.matchesScope(ticked, "https://m.youtube.com/watch?v=x"))
        assertTrue(UserScripts.matchesScope(ticked, "https://www.youtube.com/watch?v=x"))
        assertFalse(UserScripts.matchesScope(script, "https://example.com/"))
        assertFalse(UserScripts.matchesScope(script, "https://notyoutube.com/"))
        assertFalse(UserScripts.matchesScope(script, "https://youtube.com.evil.example/"))
        assertFalse(UserScripts.matchesScope(script, "about:blank"))
        assertFalse(UserScripts.matchesScope(script, ""))
    }

    @Test
    fun `all sites scope still needs a real page`() {
        val script = seekScript().copy(sites = emptyList(), allSites = true)
        assertTrue(UserScripts.matchesScope(script, "https://anything.example/page"))
        assertFalse(UserScripts.matchesScope(script, "about:blank"))
        assertFalse(UserScripts.matchesScope(script, ""))
    }

    @Test
    fun `site entries normalize from urls and wildcards`() {
        assertEquals("youtube.com", UserScripts.normalizeSite("https://www.youtube.com/watch"))
        assertEquals("youtube.com", UserScripts.normalizeSite("*.youtube.com"))
        assertEquals("youtube.com", UserScripts.normalizeSite(" WWW.YouTube.com "))
        assertNull(UserScripts.normalizeSite("not a host"))
        assertNull(UserScripts.normalizeSite(""))
        assertEquals(
            listOf("youtube.com", "example.com"),
            UserScripts.normalizeSites(listOf("www.youtube.com", "youtube.com", "example.com")),
        )
    }

    // ----------------------------------------------------------- draft

    @Test
    fun `draft validation names each specific cause`() {
        val good = UserScriptDraft(
            name = "YouTube seek", description = "Seek.", code = "return 1;",
            params = listOf(UserScriptParam("seconds", "number", required = true)),
            sites = listOf("youtube.com"),
        )
        assertNull(UserScripts.validateDraft(good))
        assertNotNull(UserScripts.validateDraft(good.copy(name = " ")))
        assertNotNull(UserScripts.validateDraft(good, existingNames = listOf("youtube SEEK")))
        assertNotNull(UserScripts.validateDraft(good.copy(description = "")))
        assertNotNull(UserScripts.validateDraft(good.copy(code = "")))
        assertNotNull(UserScripts.validateDraft(good.copy(sites = emptyList())))
        assertNull(UserScripts.validateDraft(good.copy(sites = emptyList(), allSites = true)))
        assertNotNull(UserScripts.validateDraft(good.copy(sites = listOf("not a host"))))
        assertNotNull(
            UserScripts.validateDraft(
                good.copy(params = listOf(UserScriptParam("1bad", "number"))),
            ),
        )
        assertNotNull(
            UserScripts.validateDraft(
                good.copy(params = listOf(UserScriptParam("x", "date"))),
            ),
        )
        assertNotNull(
            UserScripts.validateDraft(
                good.copy(
                    params = listOf(
                        UserScriptParam("x", "number"),
                        UserScriptParam("x", "string"),
                    ),
                ),
            ),
        )
    }

    // ------------------------------------------------- manual creation

    @Test
    fun `manual create builds a stored script under the same rules`() {
        val draft = UserScriptDraft(
            name = "  YouTube seek  ",
            description = "  Seek to a second.  ",
            code = "return args.seconds;",
            params = listOf(UserScriptParam("seconds", "number", required = true)),
            sites = listOf("https://www.youtube.com/watch", "*.youtube.com", "m.youtube.com"),
        )
        val (script, error) = UserScripts.buildManualScript(
            draft, existingNames = emptyList(), enabled = false,
            id = "manual-1", createdAt = 456L,
        )
        assertNull(error)
        assertEquals("manual-1", script!!.id)
        assertEquals("YouTube seek", script.name)
        assertEquals("Seek to a second.", script.description)
        assertEquals(listOf("youtube.com", "m.youtube.com"), script.sites)
        assertFalse(script.allSites)
        // Created disabled stays disabled: saved, but not runnable.
        assertFalse(script.enabled)
        assertEquals(456L, script.createdAt)
        // And it round-trips through persistence like an approved one.
        assertEquals(listOf(script), UserScripts.decode(UserScripts.encode(listOf(script))))
    }

    @Test
    fun `manual create all-sites stores no site list`() {
        val (script, error) = UserScripts.buildManualScript(
            UserScriptDraft(
                name = "Anywhere", description = "Runs anywhere.", code = "return 1;",
                sites = listOf("youtube.com"), allSites = true,
            ),
            existingNames = emptyList(), enabled = true, id = "m2", createdAt = 1L,
        )
        assertNull(error)
        assertTrue(script!!.allSites)
        assertEquals(emptyList<String>(), script.sites)
        assertTrue(script.enabled)
    }

    @Test
    fun `manual create rejects what the agent path rejects, worded for the user`() {
        val good = UserScriptDraft(
            name = "YouTube seek", description = "Seek.", code = "return 1;",
            sites = listOf("youtube.com"),
        )
        fun cause(draft: UserScriptDraft, existing: List<String> = emptyList()): String {
            val (script, error) = UserScripts.buildManualScript(
                draft, existing, enabled = true, id = "m3", createdAt = 1L,
            )
            assertNull(script)
            return error!!
        }
        // Duplicate name, case-insensitive — and no model-facing wording.
        val duplicate = cause(good, existing = listOf("youtube SEEK"))
        assertTrue(duplicate.contains("already exists"))
        assertFalse(duplicate.contains("ask the user"))
        assertTrue(cause(good.copy(name = " ")).contains("needs a name"))
        assertTrue(cause(good.copy(description = "")).contains("description"))
        assertTrue(cause(good.copy(code = "")).contains("code is empty"))
        val noScope = cause(good.copy(sites = emptyList()))
        assertTrue(noScope.contains("Allow on all sites"))
        assertFalse(noScope.contains("all_sites"))
        assertTrue(cause(good.copy(sites = listOf("not a host"))).contains("not site hosts"))
        assertTrue(
            cause(good.copy(params = listOf(UserScriptParam("1bad", "number"))))
                .contains("not a valid name"),
        )
        assertTrue(
            cause(
                good.copy(
                    params = listOf(
                        UserScriptParam("x", "number"),
                        UserScriptParam("x", "string"),
                    ),
                ),
            ).contains("declared twice"),
        )
    }

    // ------------------------------------------------------ persistence

    @Test
    fun `codec round-trips a script exactly`() {
        val script = seekScript()
        val decoded = UserScripts.decode(UserScripts.encode(listOf(script)))
        assertEquals(listOf(script), decoded)
    }

    @Test
    fun `codec skips corrupt entries instead of crashing`() {
        assertEquals(emptyList<UserScript>(), UserScripts.decode(null))
        assertEquals(emptyList<UserScript>(), UserScripts.decode("not json"))
        assertEquals(emptyList<UserScript>(), UserScripts.decode("""[{"id":"x"}]"""))
        val mixed = """[{"bad":true},${UserScripts.encode(listOf(seekScript())).trim('[', ']')}]"""
        assertEquals(listOf(seekScript()), UserScripts.decode(mixed))
    }

    @Test
    fun `in-memory store upserts toggles and deletes`() {
        val store = InMemoryUserScriptStore()
        store.upsert(seekScript())
        assertEquals("YouTube seek", store.find("seek-1")?.name)
        assertEquals("seek-1", store.find("youtube seek")?.id)
        store.setEnabled("seek-1", false)
        assertEquals(false, store.list().single().enabled)
        store.upsert(seekScript().copy(description = "Edited."))
        assertEquals(1, store.list().size)
        assertEquals("Edited.", store.list().single().description)
        store.delete("seek-1")
        assertTrue(store.list().isEmpty())
        assertNull(store.find("YouTube seek"))
    }

    // --------------------------------------------------------- wrapping

    @Test
    fun `seek example wraps params as a JSON args object`() {
        val script = seekScript()
        val check = UserScripts.validateParams(script, json("""{"seconds":90}"""))
        val wrapped = UserScripts.wrapCode(script, (check as UserScripts.ParamCheck.Ok).values)
        assertTrue(wrapped.startsWith("(async function (args) {"))
        assertTrue(wrapped.contains("v.currentTime = args.seconds;"))
        assertTrue(wrapped.endsWith("""})({"seconds":90})"""))
    }

    @Test
    fun `text params stay data inside the JSON object`() {
        val script = seekScript().copy(
            code = "return args.label;",
            params = listOf(UserScriptParam("label", "string", required = true)),
        )
        val check = UserScripts.validateParams(
            script, json("""{"label":"\"; evilCode();//"}"""),
        )
        val wrapped = UserScripts.wrapCode(script, (check as UserScripts.ParamCheck.Ok).values)
        // The quote is JSON-escaped inside the args object, so the value
        // can never break out and become code.
        assertTrue(wrapped.contains("""{"label":"\"; evilCode();//"}"""))
    }

    @Test
    fun `params text round-trips for the edit form`() {
        val params = listOf(
            UserScriptParam("seconds", "number", required = true, description = "Second | to seek to"),
            UserScriptParam("label", "string"),
        )
        val (parsed, error) = UserScripts.parseParams(UserScripts.formatParams(params))
        assertNull(error)
        assertEquals(params, parsed)
        val (_, badError) = UserScripts.parseParams("seconds | number | maybe | x")
        assertTrue(badError!!.contains("required or optional"))
        val (_, shortError) = UserScripts.parseParams("seconds")
        assertTrue(shortError!!.contains("name and a type"))
    }
}
