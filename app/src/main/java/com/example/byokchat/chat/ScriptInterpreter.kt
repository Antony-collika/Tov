package com.example.byokchat.chat

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Script interpreter — cửa kiểm tra script ở web-session MVP, brief
 * §4 (11/12/2026). Chạy DUY NHẤT lúc duyệt script (web.script), trước
 * khi code được chạy trong WebView, và KHÔNG phải decider đã park
 * (decider xét từng bước thành/bại — interpreter chỉ dịch + kiểm tra
 * script TRƯỚC khi chạy).
 *
 * Luồng (brief §4): checkpoint cứng (regex, wave khác) chạy trước trên
 * code đầy đủ; interpreter là lớp thứ hai, dùng model/provider HIỆN
 * TẠI (BYOK) qua một lambda [callModel] do caller cung cấp — nên nó
 * chạy được với mọi provider mà không cần biết provider nào. Caller
 * (harness, wave khác) xây lambda đó theo đúng mẫu request phụ đặt tên
 * (ChatEngine.launchNamingRequest): AiRequest với system =
 * [INTERPRETER_SYSTEM_PROMPT], messages = một AiMessage USER từ
 * [interpreterUserPrompt], tools = emptyList(), rồi gom AiEvent.Text
 * từ ProviderFactory.create(cfg, requestLog).stream(request).
 *
 * Ngữ cảnh đưa vào là MỨC GIỮA (brief §4): code + các ref script chạm
 * tới (đã resolve, có mô tả) + các ref locked/nhạy cảm có trên trang +
 * task/brief + URL/title trang. KHÔNG đưa toàn bộ ref map, KHÔNG đưa
 * nội dung trang, KHÔNG đưa giá trị nào của field (mật khẩu/OTP/thanh
 * toán chỉ xuất hiện dưới dạng mục locked, không có value — mô tả của
 * [ResolvedRef] cũng không bao giờ được chứa value).
 *
 * Fail-closed: parse lỗi, explanation rỗng, thiếu cờ clean, hay
 * callModel ném lỗi đều trả clean=false với reason
 * [UNVERIFIED_REASON] — không bao giờ mặc định là sạch.
 *
 * Mọi hàm ở đây đều thuần (không đọc DB, không gọi mạng) để test được,
 * trừ [interpret] nhận lambda gọi model từ ngoài vào.
 */

/**
 * Thời gian chờ mặc định cho một lần gọi interpreter (30 giây, brief
 * §2: web.script timeout khởi điểm 30s). KHÔNG ép ở đây: caller áp
 * bằng withTimeout khi gọi [callModel], vì caller mới sở hữu request
 * mạng và job của nó.
 */
const val DEFAULT_TIMEOUT_MS = 30_000L

/** Code script tối đa đưa vào prompt (11/12/2026): đủ cho script trang thường, chặn script dài phình token. Checkpoint cứng vẫn chạy trên code đầy đủ trước đó, nên cắt ở đây chỉ thu hẹp tầm nhìn của model, không bỏ qua kiểm tra. */
const val SCRIPT_CODE_MAX_CHARS = 8_000

/** Task/brief tối đa đưa vào prompt — cùng mức với nội dung đặt tên (ConversationNaming, 500 code point). */
const val SCRIPT_TASK_MAX_CHARS = 500

/** Lý do trả về khi không kiểm chứng được script (fail-closed). */
const val UNVERIFIED_REASON = "Could not verify this script."

/**
 * Một phần tử trang đã resolve từ cùng snapshot mà script được viết
 * theo (brief §4 bước 3). [description] chỉ là nhãn/loại/văn bản ngắn
 * của phần tử — KHÔNG BAO GIỜ chứa giá trị đã nhập (mật khẩu, OTP,
 * số thẻ...). [locked] = phần tử bị khóa (mật khẩu/OTP/thanh toán):
 * script không được chạm vào.
 */
data class ResolvedRef(
    val ref: Int,
    val role: String,
    val label: String,
    val description: String,
    /** Mặc định false: ref chạm tới thường không bị khóa; ref locked luôn truyền true rõ ràng. */
    val locked: Boolean = false,
)

/** Đầu vào của interpreter: code + các ref liên quan + task + trang. */
data class ScriptCheckInput(
    val code: String,
    val touchedRefs: List<ResolvedRef>,
    val lockedRefs: List<ResolvedRef>,
    val task: String,
    val pageUrl: String,
    val pageTitle: String,
)

/**
 * Kết luận của interpreter, hiển thị trong dialog duyệt script (brief
 * §4): [explanation] bằng ngôn ngữ thường, không tên tool, không số
 * ref, không câu spec; [clean] = true thì dialog cho Run, false thì
 * chặn hoặc chỉ cho Skip kèm [reason].
 */
data class InterpreterVerdict(
    val explanation: String,
    val clean: Boolean,
    val reason: String?,
)

/**
 * System prompt cố định của interpreter (builder-owned, user không sửa
 * — brief §8). Dặn model: dịch script ra ngôn ngữ thường cho người
 * không biết lập trình; xét xem script có chạm phần tử locked, đọc
 * secret, gọi địa chỉ mạng, hay làm gì ngoài task không; trả đúng một
 * JSON nhỏ; KHÔNG BAO GIỜ hỏi hay đưa giá trị mật khẩu/secret.
 */
const val INTERPRETER_SYSTEM_PROMPT =
    "You are a script checker for a web browser agent. You translate a short script into plain language and judge whether it is safe to run on the page it was written for.\n" +
        "\n" +
        "You are given:\n" +
        "- the task the user asked the browser agent to do,\n" +
        "- the page (URL and title only),\n" +
        "- the script the agent wants to run,\n" +
        "- the page elements the script touches, each with a reference number, a role, a label and a short description,\n" +
        "- the locked elements on the page, which the script must never touch (for example password, one-time-code and payment fields). Their descriptions never contain a value.\n" +
        "\n" +
        "Rules:\n" +
        "- Explain in plain, non-technical language what the script WILL do to the listed elements. Write for someone who does not know programming: no reference numbers, no tool names, no code words, no jargon. For example: \"It will read the quote and the stats table on this page, nothing else. It will not touch the password field.\"\n" +
        "- The reference numbers in the element lists are only there so you can tell the elements apart. Never repeat them in your explanation.\n" +
        "- Judge whether the script: touches any locked element; reads any secret (a password, a code, a token, a card number); sends anything to a network address; or does anything beyond the stated task.\n" +
        "- Never ask for, repeat, or invent a password, secret or value. The element descriptions never contain values, and neither must your answer.\n" +
        "- Answer with ONLY a JSON object in exactly this shape, no code fence, no extra text:\n" +
        "{\"explanation\": \"...\", \"clean\": true, \"reason\": null}\n" +
        "- \"explanation\" is one or two short plain-language sentences saying what the script will do.\n" +
        "- \"clean\" is true only when the script does nothing beyond the stated task and touches no locked element, reads no secret and calls no network address. Otherwise false.\n" +
        "- \"reason\" is null when clean is true. When clean is false, \"reason\" is one short plain-language sentence saying what is wrong."

/** JSON object model trả về trong lần gọi interpreter. */
@Serializable
private data class InterpreterVerdictJson(
    val explanation: String? = null,
    val clean: Boolean? = null,
    val reason: String? = null,
)

private val interpreterJson = Json { ignoreUnknownKeys = true }

/** Fallback khi model kết luận không sạch mà không đưa lý do: dialog luôn cần một câu để hiện. */
private const val FLAGGED_NO_REASON = "The script does something outside the task described."

/** Số ref dạng "ref 12" / "ref #12" / "[ref=12]" — dọn khỏi chữ hiện cho user (brief §4: không số ref trên màn hình điện thoại). Hai nhánh riêng để không nuốt chữ thường ("reference" không khớp vì sau "ref" phải là khoảng trắng/#/= rồi số). */
private val refNumberPattern = Regex("(?i)(?:\\[ref\\s*=\\s*\\d+\\]|ref\\s*#?\\s*\\d+)")

/** Dọn chữ hiện cho user: bỏ số ref model lỡ viết ra, gộp khoảng trắng thừa. */
private fun sanitizePlainText(text: String): String =
    refNumberPattern.replace(text, "").replace(Regex("\\s+"), " ").trim()

/** Cắt code script ở [SCRIPT_CODE_MAX_CHARS], ghi chú khi bị cắt để model biết nó không thấy hết. */
private fun truncatedCode(code: String): String {
    val trimmed = code.trim()
    if (trimmed.length <= SCRIPT_CODE_MAX_CHARS) return trimmed
    return trimmed.take(SCRIPT_CODE_MAX_CHARS).trimEnd() +
        "\n... (script truncated to $SCRIPT_CODE_MAX_CHARS characters)"
}

/** Một dòng mô tả ref trong user content: số ref chỉ để model phân biệt các phần tử, không hiện ra dialog. */
private fun refLine(ref: ResolvedRef): String {
    val lockedMark = if (ref.locked) " [locked — never touch, no value included]" else ""
    return "- [ref=${ref.ref}] ${ref.role} \"${ref.label}\" — ${ref.description}$lockedMark"
}

/**
 * User content của lần gọi interpreter: task + trang + code + các ref
 * chạm tới + các ref locked. Chỉ chứa đúng những gì [ScriptCheckInput]
 * mang theo — không full ref map, không nội dung trang, không secret.
 */
fun interpreterUserPrompt(input: ScriptCheckInput): String {
    val touched = if (input.touchedRefs.isEmpty()) {
        "None — the script touches no listed element."
    } else {
        input.touchedRefs.joinToString("\n") { refLine(it) }
    }
    val locked = if (input.lockedRefs.isEmpty()) {
        "None on this page."
    } else {
        input.lockedRefs.joinToString("\n") { refLine(it) }
    }
    return "Task the user asked the browser agent to do:\n" +
        "<task>" + input.task.trim().take(SCRIPT_TASK_MAX_CHARS) + "</task>\n" +
        "\n" +
        "Page:\n" +
        "URL: " + input.pageUrl.trim() + "\n" +
        "Title: " + input.pageTitle.trim() + "\n" +
        "\n" +
        "Script the agent wants to run on this page:\n" +
        "<code>\n" + truncatedCode(input.code) + "\n</code>\n" +
        "\n" +
        "Elements the script touches (from the current page):\n" +
        touched + "\n" +
        "\n" +
        "Locked elements on this page (the script must not touch these):\n" +
        locked + "\n" +
        "\n" +
        "Respond with ONLY a JSON object in exactly this shape, no code fence, no extra text: " +
        "{\"explanation\": \"...\", \"clean\": true, \"reason\": null}"
}

/**
 * Toàn bộ prompt (system + user) dưới dạng một chuỗi — để test và ghi
 * log, không phải để gọi model: lần gọi thật truyền system và user
 * content riêng qua [interpret]/[callModel].
 */
fun buildPrompt(input: ScriptCheckInput): String =
    INTERPRETER_SYSTEM_PROMPT + "\n\n" + interpreterUserPrompt(input)

/**
 * Parse JSON kết luận của interpreter. Dung sai tối thiểu như
 * parseAutoNameJson: lột code fence nếu model vẫn trả fence, chỉ lấy
 * phần từ '{' đầu tới '}' cuối. Fail-closed: parse lỗi, explanation
 * rỗng/sau khi dọn số ref, hay thiếu cờ clean đều trả không sạch với
 * [UNVERIFIED_REASON]. Verdict không sạch mà thiếu reason thì nhận
 * reason mặc định, để dialog luôn có câu để hiện.
 */
fun parseInterpreterVerdict(text: String): InterpreterVerdict {
    val unverified = InterpreterVerdict(explanation = "", clean = false, reason = UNVERIFIED_REASON)
    var raw = text.trim()
    if (raw.isEmpty()) return unverified
    // Lột code fence ```json ... ``` nếu model vẫn trả fence.
    if (raw.startsWith("```")) {
        raw = raw.removePrefix("```")
            .removePrefix("json").removePrefix("JSON")
            .trim()
            .removeSuffix("```").trim()
    }
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) return unverified
    val parsed = runCatching {
        interpreterJson.decodeFromString<InterpreterVerdictJson>(raw.substring(start, end + 1))
    }.getOrNull() ?: return unverified
    val clean = parsed.clean ?: return unverified
    val explanation = sanitizePlainText(parsed.explanation.orEmpty())
    if (explanation.isBlank()) return unverified
    return if (clean) {
        InterpreterVerdict(explanation = explanation, clean = true, reason = null)
    } else {
        val reason = sanitizePlainText(parsed.reason.orEmpty()).takeIf { it.isNotBlank() }
            ?: FLAGGED_NO_REASON
        InterpreterVerdict(explanation = explanation, clean = false, reason = reason)
    }
}

/**
 * Chạy interpreter với model/provider hiện tại: [callModel] là lambda
 * do caller cung cấp, chạy MỘT request model (system prompt +
 * user content, không tool, không history) và trả về chữ thô.
 * [DEFAULT_TIMEOUT_MS] do caller áp quanh [callModel] (xem hằng trên).
 * Lỗi gọi model (mạng, provider...) trả verdict không sạch — script
 * chưa kiểm chứng được thì không chạy. Cancellation vẫn lan ra ngoài
 * như thường (không nuốt).
 */
suspend fun interpret(
    input: ScriptCheckInput,
    callModel: suspend (systemPrompt: String, userContent: String) -> String,
): InterpreterVerdict {
    val raw = try {
        callModel(INTERPRETER_SYSTEM_PROMPT, interpreterUserPrompt(input))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return InterpreterVerdict(explanation = "", clean = false, reason = UNVERIFIED_REASON)
    }
    return parseInterpreterVerdict(raw)
}
