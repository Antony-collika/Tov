package com.example.byokchat.tools

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException

/** js.run (09/12/2026): logic thuần, test được trên JVM (engine thật cần Android nên dùng fake). */
class JsToolsTest {

    private fun args(code: String, file: String? = null) = buildJsonObject {
        put("code", JsonPrimitive(code))
        if (file != null) put("file", JsonPrimitive(file))
    }

    private fun paramDescription(tool: Tool, name: String): String {
        val props = tool.schema["properties"]!!.jsonObject
        return props[name]!!.jsonObject["description"]!!.jsonPrimitive.content
    }

    // ---------- Định nghĩa tool: đúng từng chữ đã duyệt ----------

    @Test
    fun toolDefinitionMatchesApprovedSpec() {
        val tools = JsTools.build()
        assertEquals(1, tools.size)
        val tool = tools.single()
        assertEquals("js.run", tool.uid)
        assertEquals("js_run", tool.defaultName)
        assertEquals(ToolGroup.DATA, tool.group)
        assertEquals(Risk.READ, tool.risk)
        assertTrue(tool.needsWorkspace)
        assertEquals(
            "Run a short JavaScript snippet to analyze data. Check the other available tools first and use them when they can do the job; use this tool only as a last resort. " +
                UntrustedContent.TOOL_RULE,
            tool.defaultDescription,
        )
        assertEquals(
            "JavaScript code to run (required unless 'marker' is given). The file content is available as the string variable 'input' when 'file' is given. The value of the last expression is returned as the result. Long output is sent about 20,000 characters at a time with a marker to read on.",
            paramDescription(tool, "code"),
        )
        assertEquals(
            "Path of the file to analyze, relative to this agent's folder. Leave empty to run code with no file.",
            paramDescription(tool, "file"),
        )
        assertEquals(
            "Marker from a partial output, to read the held remainder without running code again.",
            paramDescription(tool, "marker"),
        )
        assertEquals(
            "With marker, the character offset the partial result named.",
            paramDescription(tool, "offset"),
        )
        // Continuation is the alternative to a normal call, so no
        // parameter is unconditionally required; 'code' states its
        // conditional requirement above and the handler refuses a
        // normal call without it by name.
        assertEquals(null, tool.schema["required"])
        assertEquals(
            setOf("code", "file", "marker", "offset"),
            tool.schema["properties"]!!.jsonObject.keys,
        )
    }

    @Test
    fun toolUsesDefaultTimeoutOf60Seconds() {
        assertEquals(60_000L, JsTools.JS_RUN_TIMEOUT_MS)
        assertEquals(2_000_000L, JsTools.MAX_INPUT_BYTES)
    }

    // ---------- Tách nhóm TEXT -> TEXT + DATA ----------

    @Test
    fun groupSplitMovesDataToolsToDataAndKeepsTextTools() {
        // Grouped sets (21/12/2026): csv/json/convert members are
        // actions inside sets now.
        val data = DataTools.build()
        assertEquals(5, data.size)
        assertTrue(data.all { it.group == ToolGroup.DATA })
        assertEquals(
            setOf("csv.analyze", "csv.edit", "json.read", "json.set", "convert.format"),
            data.map { it.uid }.toSet(),
        )
        val text = TextTools.build()
        assertEquals(9, text.size)
        assertTrue(text.all { it.group == ToolGroup.TEXT })
        assertEquals(
            setOf(
                "txt.read_set", "txt.create", "txt.write", "txt.append",
                "txt.replace", "txt.replace_many", "txt.edit_lines",
                "txt.count", "txt.diff",
            ),
            text.map { it.uid }.toSet(),
        )
        assertEquals(ToolGroup.DATA, JsTools.build().single().group)
    }

    // ---------- Chạy code đúng trả kết quả ----------

    @Test
    fun correctCodeReturnsEngineResult() = runBlocking {
        val seen = mutableListOf<String>()
        val engine = JsEngine { script ->
            seen.add(script)
            "3"
        }
        val result = JsTools.executeJs(args("1 + 2"), JsTools.JS_RUN_TIMEOUT_MS, engine) { error("must not read a file") }
        assertEquals("3", result)
        assertEquals(1, seen.size)
        assertTrue(seen.single().contains("eval(\"1 + 2\")"))
    }

    @Test
    fun fileContentIsInjectedAsInputVariable() = runBlocking {
        val seen = mutableListOf<String>()
        val engine = JsEngine { script ->
            seen.add(script)
            "2"
        }
        var readPaths = listOf<String>()
        val result = JsTools.executeJs(args("input.length", "data.csv"), JsTools.JS_RUN_TIMEOUT_MS, engine) { path ->
            readPaths = readPaths + path
            "a,b\n1,2"
        }
        assertEquals("2", result)
        assertEquals(listOf("data.csv"), readPaths)
        assertTrue(seen.single().contains("const input = \"a,b\\n1,2\";"))
    }

    @Test
    fun noFileMeansNoInputAndNoRead() = runBlocking {
        var reads = 0
        val result = JsTools.executeJs(args("40 + 2"), JsTools.JS_RUN_TIMEOUT_MS, JsEngine { "42" }) {
            reads++
            ""
        }
        assertEquals("42", result)
        assertEquals(0, reads)
    }

    // ---------- Dựng script ----------

    @Test
    fun buildScriptEscapesInputAsJson() {
        val script = JsTools.buildScript("input.length", "a\nb\"c")
        assertTrue(script.contains("const input = \"a\\nb\\\"c\";"))
        assertTrue(script.contains("eval(\"input.length\")"))
        assertTrue(script.contains("JSON.stringify"))
    }

    @Test
    fun buildScriptWithoutFileHasNoInput() {
        val script = JsTools.buildScript("1 + 1", null)
        assertFalse(script.contains("const input"))
        assertTrue(script.contains("eval(\"1 + 1\")"))
    }

    // ---------- Lỗi JS trả đúng lỗi thật ----------

    @Test
    fun syntaxErrorReturnsRealMessage() {
        val engine = JsEngine { throw ExecutionException(RuntimeException("SyntaxError: Unexpected token '}'")) }
        val e = assertThrows(ToolException::class.java) {
            runBlocking { JsTools.executeJs(args("}"), JsTools.JS_RUN_TIMEOUT_MS, engine) { "" } }
        }
        assertTrue(e.message!!.contains("SyntaxError: Unexpected token '}'"))
    }

    @Test
    fun errorMappingUnwrapsExecutionException() {
        val mapped = JsTools.mapEvaluationError(
            ExecutionException(RuntimeException("ReferenceError: foo is not defined")),
            JsTools.JS_RUN_TIMEOUT_MS,
        )
        assertTrue(mapped.message!!.contains("ReferenceError: foo is not defined"))
        val plain = JsTools.mapEvaluationError(RuntimeException("boom"), JsTools.JS_RUN_TIMEOUT_MS)
        assertEquals("boom", plain.message)
    }

    // ---------- Timeout dừng đúng giờ ----------

    @Test
    fun timeoutStopsTheRun() {
        val engine = JsEngine {
            delay(10_000)
            "never"
        }
        val e = assertThrows(ToolException::class.java) {
            runBlocking { JsTools.executeJs(args("while (true) {}"), 2_000L, engine) { "" } }
        }
        assertEquals(
            "JavaScript execution timed out after 2 seconds. Simplify the code and try again.",
            e.message,
        )
        assertEquals(
            "JavaScript execution timed out after 60 seconds. Simplify the code and try again.",
            JsTools.mapEvaluationError(TimeoutException(), JsTools.JS_RUN_TIMEOUT_MS).message,
        )
    }

    // ---------- Đọc file ngoài folder bị chặn ----------

    @Test
    fun pathWithDotDotIsBlockedBeforeAnyRead() {
        var reads = 0
        val engine = JsEngine { "never" }
        val e = assertThrows(ToolException::class.java) {
            runBlocking {
                JsTools.executeJs(args("input", "../secret.csv"), JsTools.JS_RUN_TIMEOUT_MS, engine) {
                    reads++
                    ""
                }
            }
        }
        assertTrue(e.message!!.contains("must not contain '..'"))
        assertEquals(0, reads)
        assertThrows(ToolException::class.java) { JsTools.validateFileArg("a/../../b.csv") }
    }

    // ---------- File quá 2 MB / không phải text bị từ chối ----------

    @Test
    fun fileOver2MBIsRejected() {
        val e = assertThrows(ToolException::class.java) {
            JsTools.validateInputBytes(ByteArray(2_000_001) { 'a'.code.toByte() }, "big.csv")
        }
        assertTrue(e.message!!.contains("too large"))
        assertTrue(e.message!!.contains("read limit is"))
        // Đúng 2 MB vẫn được.
        assertEquals(2_000_000, JsTools.validateInputBytes(ByteArray(2_000_000) { 'a'.code.toByte() }, "big.csv").length)
    }

    @Test
    fun nonTextFileIsRejected() {
        val nul = assertThrows(ToolException::class.java) {
            JsTools.validateInputBytes(byteArrayOf('a'.code.toByte(), 0, 'b'.code.toByte()), "bin.dat")
        }
        assertTrue(nul.message!!.contains("is not a text file"))
        val badUtf8 = assertThrows(ToolException::class.java) {
            JsTools.validateInputBytes(byteArrayOf('a'.code.toByte(), 0xFF.toByte(), 'b'.code.toByte()), "bad.txt")
        }
        assertTrue(badUtf8.message!!.contains("is not valid UTF-8 text"))
    }

    @Test
    fun validUtf8PassesAndBomIsStripped() {
        assertEquals("café ☕", JsTools.validateInputBytes("café ☕".toByteArray(Charsets.UTF_8), "notes.txt"))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "hi".toByteArray(Charsets.UTF_8)
        assertEquals("hi", JsTools.validateInputBytes(bom, "notes.txt"))
    }
}
