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

/**
 * Chạy code JS của AI (09/12/2026, Duy duyệt build) — A2 JavaScriptEngine.
 *
 * - Một tool duy nhất `js.run`: model viết code JS, app chạy trong sandbox
 *   của JavaScriptEngine (tiến trình riêng, không WebView, không mạng).
 * - Code chỉ đọc đúng file nêu trong `file` (nếu có): app đọc file qua
 *   WorkspaceFs (nhốt trong folder của agent gọi tool, chặn `..`), kiểm
 *   tra UTF-8, từ chối file > 2 MB. Nội dung file vào code dưới dạng biến
 *   chuỗi `input`. Code KHÔNG có hàm đọc file khác, không có API mạng.
 * - Timeout 60 giây tính CHỈ trên thời gian code chạy trên máy.
 * - KHÔNG ẩn tool trong code (quyết định Duy 09/12 ~10:21): ai được dùng
 *   tool là quyết định của user trong Manage tools, không phải của code —
 *   nên ở đây không có filterNot hay hardcode tên agent nào.
 */
object JsTools {
    const val JS_RUN_UID = "js.run"

    /** Mô tả tool — đúng từng chữ, Duy duyệt 09/12 ~10:23. */
    const val JS_RUN_DESCRIPTION =
        "Run a short JavaScript snippet to analyze data. Check the other available tools first and use them when they can do the job; use this tool only as a last resort. " +
            UntrustedContent.TOOL_RULE

    /** Timeout code chạy trên máy: 60 giây (Duy chốt 09/12 ~10:26, gồm dự phòng). */
    const val JS_RUN_TIMEOUT_MS = 60_000L

    /** File đưa vào code tối đa 2 MB (Duy chốt 09/12). */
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

    /**
     * Chạy một lần gọi js.run: đọc file (nếu có), dựng script, chạy trong
     * engine với timeout. [readFile] là điểm đọc file thật (WorkspaceFs);
     * tách ra để test được mà không cần Android.
     */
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

    /**
     * Kiểm tra đường dẫn file TRƯỚC khi đọc: chặn `..` (không ra khỏi
     * playground) ngay tại đây, dùng cùng hàm mà WorkspaceFs dùng nên câu
     * báo giống hệt các tool file khác.
     */
    internal fun validateFileArg(path: String) {
        parsePlaygroundSegments(path)
    }

    /**
     * Đọc file đưa vào code: qua WorkspaceFs nên đường dẫn bị nhốt trong
     * folder của agent gọi tool (sub không có folder thì không đọc được),
     * chặn `..`, báo lỗi rõ khi không thấy file hoặc là thư mục.
     */
    internal fun readInputFile(env: ToolEnv, path: String): String {
        val doc = env.fs.find(path) ?: throw ToolException("Not found: '${env.fs.display(path)}'.")
        if (doc.isDirectory) throw ToolException("'${env.fs.display(path)}' is a folder, not a file.")
        // Từ chối file quá lớn TRƯỚC khi đọc hết vào RAM (kích thước lấy
        // từ meta/length; validateInputBytes kiểm tra lại sau khi đọc).
        val size = env.fs.sizeOf(doc)
        if (size > MAX_INPUT_BYTES) {
            throw ToolException("File '${env.fs.display(path)}' is too large (${humanSize(size)}); the read limit is ${humanSize(MAX_INPUT_BYTES)}.")
        }
        val bytes = env.fs.openIn(doc).use { it.readBytes() }
        return validateInputBytes(bytes, env.fs.display(path))
    }

    /**
     * Kiểm tra bytes của file đưa vào code: quá 2 MB, có byte NUL (file nhị
     * phân), hoặc không phải UTF-8 hợp lệ thì từ chối với nguyên nhân thật.
     */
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

    /**
     * Dựng script đưa vào engine: nội dung file (nếu có) thành biến chuỗi
     * `input` đặt trước code; code chạy trong `eval` để lấy đúng giá trị
     * của biểu thức cuối cùng, rồi chuyển thành chuỗi (số, object, mảng,
     * Promise đều trả về dạng chữ; `undefined` thành "undefined").
     */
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

    /**
     * Lỗi khi chạy code: trả đúng thông báo lỗi thật của JS (syntax/runtime)
     * hoặc của engine, không placeholder chung chung. Bóc ExecutionException
     * mà Future bọc ngoài lỗi JS khi lấy kết quả.
     */
    internal fun mapEvaluationError(e: Throwable, timeoutMs: Long): ToolException {
        if (e is ToolException) return e
        if (e is TimeoutException) return ToolException(timeoutMessage(timeoutMs))
        var root: Throwable = e
        while ((root is ExecutionException || root is CompletionException) && root.cause != null) root = root.cause!!
        val msg = root.message?.trim()?.takeIf { it.isNotEmpty() } ?: root.javaClass.simpleName
        return ToolException(msg)
    }
}

/**
 * Bộ chạy JS: một lần evaluate trả về kết quả dạng chữ, hoặc ném
 * ToolException mang nguyên nhân thật (lỗi JS, sandbox chết...). Timeout
 * do phía gọi ([JsTools.executeJs]) giữ bằng withTimeout; engine chỉ cần
 * hủy được khi coroutine bị hủy (đóng sandbox giết luôn tiến trình chạy).
 */
fun interface JsEngine {
    suspend fun evaluate(script: String): String
}

/**
 * Bộ chạy thật bằng JavaScriptEngine (A2).
 *
 * Sandbox: một tiến trình riêng, độc quyền của app — code trong đó không
 * chạm được dữ liệu app trừ thứ app đưa vào (ở đây chỉ có chuỗi `input`
 * nằm trong script). Môi trường JS thuần của engine không có fetch,
 * XMLHttpRequest, WebSocket hay DOM (đó là API của trình duyệt/WebView),
 * và app không tạo message port hay JS interface nào — nên code không có
 * đường nào gọi mạng, không cần chặn thêm. `console` không gắn callback
 * nên console.log không đi đâu cả.
 */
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
            // Đóng sandbox giết luôn tiến trình chạy (kể cả khi đang chạy
            // code quá giờ bị hủy ở trên).
            runCatching { sandbox.close() }
        }
    }

    private fun createSandbox(context: Context): JavaScriptSandbox {
        // 1.1.1 (stable) chỉ có createConnectedInstanceAsync — API tạo
        // sandbox riêng (createDedicatedSandboxAsync) mới có từ 1.2.0-alpha01
        // nên không dùng được ở đây. Connected instance vẫn chạy trong
        // tiến trình riêng (isolated process); luôn đóng ở finally nên lần
        // sau tạo lại được.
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
