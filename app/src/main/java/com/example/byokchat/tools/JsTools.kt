package com.example.byokchat.tools

import android.content.Context
import androidx.javascriptengine.JavaScriptSandbox
import com.example.byokchat.util.humanSize
import com.google.common.util.concurrent.ListenableFuture
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object JsTools {
    const val JS_RUN_UID = "js.run"

    const val JS_RUN_DESCRIPTION =
        "Run a short JavaScript snippet to analyze data. Check the other available tools first and use them when they can do the job; use this tool only as a last resort. " +
            UntrustedContent.TOOL_RULE

    const val JS_RUN_TIMEOUT_MS = 60_000L

    const val MAX_INPUT_BYTES = 2_000_000L

    fun build(engine: JsEngine? = null, timeoutMs: Long = JS_RUN_TIMEOUT_MS): List<Tool> = listOf(
        jsTool(
            JS_RUN_UID, Risk.READ, "js_run", JS_RUN_DESCRIPTION,
            schema {
                str(
                    "code",
                    "JavaScript code to run (required unless 'marker' is given). The file content is available as the string variable 'input' when 'file' is given. The value of the last expression is returned as the result. Long output is sent about 20,000 characters at a time with a marker to read on.",
                )
                str("file", "Path of the file to analyze, relative to this agent's folder. Leave empty to run code with no file.")
                str("marker", "Marker from a partial output, to read the held remainder without running code again.")
                int("offset", "With marker, the character offset the partial result named.")
            },
        ) { env, a ->
            LongContent.markerPage(a)?.let { return@jsTool it }
            if (a.str("code").isNullOrBlank()) {
                throw ToolException("Missing parameter 'code' (or give a marker from a partial output).")
            }
            val output = executeJs(a, timeoutMs, engine ?: AndroidJsEngine(env.app.applicationContext)) { path -> readInputFile(env, path) }
            "JavaScript output: ${output.length} characters.\n" + LongContent.page(
                label = "JavaScript output",
                text = output,
                continuation = ContinuationCall("js_run"),
                noScopeNote = "Run code that returns a smaller result (for example a summary or a slice).",
                untrusted = UntrustedKind.SCRIPT_OUTPUT,
            )
        },
    )

    private fun jsTool(
        uid: String,
        risk: Risk,
        name: String,
        description: String,
        schema: JsonObject,
        run: suspend (ToolEnv, JsonObject) -> String,
    ) = Tool(uid, ToolGroup.DATA, risk, name, description, schema, needsWorkspace = true, run = run)

    internal suspend fun executeJs(
        args: JsonObject,
        timeoutMs: Long,
        engine: JsEngine,
        readFile: (String) -> String,
    ): String {
        val code = args.reqStr("code")
        val file = args.str("file")?.trim().orEmpty()
        val input = if (file.isEmpty()) null else {
            validateFileArg(file)
            readFile(file)
        }
        val script = buildScript(code, input)
        return try {
            withTimeout(timeoutMs) { engine.evaluate(script) }
        } catch (e: TimeoutCancellationException) {
            throw ToolException(timeoutMessage(timeoutMs))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw mapEvaluationError(e, timeoutMs)
        }
    }

    internal fun timeoutMessage(timeoutMs: Long): String =
        "JavaScript execution timed out after ${timeoutMs / 1000} seconds. Simplify the code and try again."

    internal fun validateFileArg(path: String) {
        parsePlaygroundSegments(path)
    }

    internal fun readInputFile(env: ToolEnv, path: String): String {
        val doc = env.fs.find(path) ?: throw ToolException("Not found: '${env.fs.display(path)}'.")
        if (doc.isDirectory) throw ToolException("'${env.fs.display(path)}' is a folder, not a file.")
        val size = env.fs.sizeOf(doc)
        if (size > MAX_INPUT_BYTES) {
            throw ToolException("File '${env.fs.display(path)}' is too large (${humanSize(size)}); the read limit is ${humanSize(MAX_INPUT_BYTES)}.")
        }
        val bytes = env.fs.openIn(doc).use { it.readBytes() }
        return validateInputBytes(bytes, env.fs.display(path))
    }

    internal fun validateInputBytes(bytes: ByteArray, label: String, maxBytes: Long = MAX_INPUT_BYTES): String {
        if (bytes.size > maxBytes) {
            throw ToolException("File '$label' is too large (${humanSize(bytes.size.toLong())}); the read limit is ${humanSize(maxBytes)}.")
        }
        if (bytes.any { it == 0.toByte() }) {
            throw ToolException("'$label' is not a text file.")
        }
        return try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
                .removePrefix("\uFEFF")
        } catch (e: CharacterCodingException) {
            throw ToolException("'$label' is not valid UTF-8 text.")
        }
    }

    internal fun buildScript(code: String, input: String?): String {
        val prefix = if (input != null) "const input = ${JsonPrimitive(input)};\n" else ""
        val codeJson = JsonPrimitive(code).toString()
        return "(function() {\n" +
            prefix +
            "  function __stringify(v) {\n" +
            "    if (typeof v === 'string') return v;\n" +
            "    try { var j = JSON.stringify(v); return j === undefined ? String(v) : j; }\n" +
            "    catch (e) { return String(v); }\n" +
            "  }\n" +
            "  var __result = eval($codeJson);\n" +
            "  if (__result !== null && (typeof __result === 'object' || typeof __result === 'function') && typeof __result.then === 'function') {\n" +
            "    return __result.then(__stringify, function(e) { throw e; });\n" +
            "  }\n" +
            "  return __stringify(__result);\n" +
            "})()"
    }

    internal fun mapEvaluationError(e: Throwable, timeoutMs: Long): ToolException {
        if (e is ToolException) return e
        if (e is TimeoutException) return ToolException(timeoutMessage(timeoutMs))
        var root: Throwable = e
        while ((root is ExecutionException || root is CompletionException) && root.cause != null) root = root.cause!!
        val msg = root.message?.trim()?.takeIf { it.isNotEmpty() } ?: root.javaClass.simpleName
        return ToolException(msg)
    }
}

fun interface JsEngine {
    suspend fun evaluate(script: String): String
}

class AndroidJsEngine(private val appContext: Context) : JsEngine {
    override suspend fun evaluate(script: String): String {
        if (!JavaScriptSandbox.isSupported()) {
            throw ToolException("JavaScript execution is not supported on this device (Android System WebView is too old or unavailable).")
        }
        val sandbox = withContext(Dispatchers.IO) { createSandbox(appContext) }
        try {
            val isolate = sandbox.createIsolate()
            try {
                return try {
                    isolate.evaluateJavaScriptAsync(script).awaitCancellable()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw JsTools.mapEvaluationError(e, JsTools.JS_RUN_TIMEOUT_MS)
                }
            } finally {
                runCatching { isolate.close() }
            }
        } finally {
            runCatching { sandbox.close() }
        }
    }

    private fun createSandbox(context: Context): JavaScriptSandbox {
        val future = JavaScriptSandbox.createConnectedInstanceAsync(context)
        return try {
            future.get(SANDBOX_SETUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TimeoutException) {
            throw ToolException("Could not start the JavaScript sandbox within ${SANDBOX_SETUP_TIMEOUT_MS / 1000} seconds. Try again.")
        } catch (e: Exception) {
            throw JsTools.mapEvaluationError(e, JsTools.JS_RUN_TIMEOUT_MS)
        }
    }

    companion object {
        private const val SANDBOX_SETUP_TIMEOUT_MS = 30_000L
    }
}

private suspend fun <T> ListenableFuture<T>.awaitCancellable(): T =
    suspendCancellableCoroutine { cont ->
        addListener(
            {
                try {
                    if (!cont.isCompleted) cont.resume(get())
                } catch (e: Exception) {
                    if (!cont.isCompleted) cont.resumeWithException(e)
                }
            },
            Executor { it.run() },
        )
        cont.invokeOnCancellation { cancel(false) }
    }
