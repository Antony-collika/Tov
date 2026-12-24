package com.example.byokchat.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Privacy & security chunk 3 (23/12/2026): the web convention
 * table, gray-action classification, the AI action checker, and
 * the redirect gate decision. Pure Kotlin (the model call is a
 * lambda) so every rule is unit-tested; WebTools, BrowserSession
 * and WebViewDriver only apply these decisions.
 *
 * Three groups for a send / submit / potentially sensitive click:
 * - ORDINARY / SEND_SUBMIT: known convention, runs inside the
 *   rights already granted (a send/submit still needs its per-site
 *   send grant; without one the user is asked, checker or not).
 * - SENSITIVE: certainly sensitive, always asks the user.
 * - GRAY: outside the table (unknown label, icon with no text,
 *   unfamiliar language, unusual context). The AI checker judges
 *   it from a short secret-free summary and answers ordinary /
 *   ask / block. It never grants rights: an "ordinary" verdict on
 *   a site with no send grant still asks the user, and any error,
 *   timeout or unclear answer asks the user.
 */

/**
 * The convention table: field kinds, button types and roles,
 * ordinary labels, send labels, sensitive labels, and the form
 * context words that make an action sensitive. English and
 * Vietnamese labels are listed; anything else is gray by design.
 */
object WebConventionTable {

    /** Editable field kinds by input type / autocomplete token. */
    val LOCKED_FIELD_TYPES = setOf("password")
    val LOCKED_AUTOCOMPLETE = setOf(
        "current-password", "new-password", "one-time-code",
    )
    val PERSONAL_FIELD_TYPES = setOf("email", "tel")
    val PERSONAL_AUTOCOMPLETE = setOf(
        "email", "tel", "username", "name", "given-name",
        "family-name", "street-address", "postal-code",
        "bday", "organization",
    )
    val ORDINARY_FIELD_TYPES = setOf(
        "text", "search", "url", "number", "date", "time",
        "datetime-local", "month", "week", "color", "range",
        "textarea", "select", "checkbox", "radio", "hidden",
        "file",
    )

    /** Field kind of one editable field, for same-form context. */
    fun fieldKind(type: String, autocomplete: String): String {
        val t = type.lowercase().trim()
        val ac = autocomplete.lowercase().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        return when {
            ac.any { it == "one-time-code" } -> "otp"
            t in LOCKED_FIELD_TYPES ||
                ac.any { it in LOCKED_AUTOCOMPLETE } -> "password"
            ac.any { it.startsWith("cc-") } -> "payment"
            t in PERSONAL_FIELD_TYPES ||
                ac.any { it in PERSONAL_AUTOCOMPLETE } -> "personal"
            t in ORDINARY_FIELD_TYPES -> "ordinary"
            t.isBlank() -> "ordinary"
            else -> "unknown"
        }
    }

    /** Button input types and ARIA roles that act like a button. */
    val BUTTON_TYPES = setOf("submit", "button", "reset", "image")
    val BUTTON_ROLES = setOf("button", "menuitem", "tab", "switch")
    val LINK_ROLES = setOf("link")

    /**
     * Known ordinary labels: navigation, reading, media and form
     * housekeeping. Clicking one runs without asking, unless the
     * surrounding context is sensitive (then it is gray or
     * sensitive, never silently ordinary).
     */
    val ORDINARY_LABELS = setOf(
        "search", "next", "continue", "save", "cancel", "back",
        "close", "ok", "done", "apply", "filter", "sort", "more",
        "show more", "load more", "see more", "read more",
        "show less", "expand", "collapse", "open", "view",
        "details", "play", "pause", "stop", "mute", "unmute",
        "fullscreen", "exit fullscreen", "previous", "prev",
        "first", "last", "home", "menu", "settings", "help",
        "sign in", "log in", "login", "sign up", "register",
        "forgot password", "reset", "clear", "edit", "add",
        "create", "new", "copy", "share", "download", "upload",
        "attach", "like", "dislike", "follow", "unfollow",
        "subscribe free", "notifications", "profile", "account",
        "refresh", "reload", "retry", "skip", "dismiss",
        "accept", "agree", "decline", "no thanks", "not now",
        "yes", "no", "confirm", "verify", "check", "show",
        "hide", "replies", "comments", "comment", "reply",
        // Vietnamese
        "tìm kiếm", "tiếp tục", "lưu", "hủy", "huỷ", "quay lại",
        "đóng", "xong", "áp dụng", "xem thêm", "đọc thêm",
        "phát", "tạm dừng", "trang chủ", "cài đặt", "đăng nhập",
        "đăng ký", "chỉnh sửa", "thêm", "tạo", "sao chép",
        "chia sẻ", "tải xuống", "thích", "theo dõi", "làm mới",
        "bỏ qua", "đồng ý", "xác nhận", "kiểm tra", "hiển thị",
        "ẩn", "bình luận", "trả lời", "trước", "sau",
    )

    /** Labels that send or submit content: per-site send grant. */
    val SEND_LABELS = setOf(
        "send", "submit", "publish", "post", "send message",
        "submit form", "send now", "post comment", "reply now",
        "gửi", "đăng bài", "gửi tin nhắn", "nộp",
    )

    /** Labels that are certainly sensitive: always ask. */
    val SENSITIVE_LABELS = setOf(
        "pay", "pay now", "payment", "make payment",
        "confirm payment", "checkout", "check out",
        "place order", "buy now", "buy", "purchase",
        "complete purchase", "confirm order", "order now",
        "transfer", "send money", "wire transfer",
        "delete", "delete account", "remove account",
        "close account", "deactivate account",
        "subscribe", "start subscription", "upgrade",
        "book now", "reserve", "confirm booking",
        "withdraw", "deposit", "donate", "tip",
        "thanh toán", "đặt hàng", "mua ngay", "mua",
        "chuyển tiền", "xóa", "xoá", "xóa tài khoản",
        "xác nhận đơn", "đăng ký trả phí", "đặt vé",
        "rút tiền", "nạp tiền",
    )

    /** Words inside a sensitive label that still count. */
    val SENSITIVE_WORDS = setOf(
        "pay", "payment", "checkout", "purchase", "transfer",
        "delete", "withdraw", "donate",
    )
    val SENSITIVE_PHRASES = listOf(
        "place order", "buy now", "confirm payment",
        "remove account", "delete account", "close account",
        "send money", "complete purchase", "confirm order",
        "book now", "thanh toán", "đặt hàng", "mua ngay",
        "chuyển tiền", "xóa tài khoản", "xoá tài khoản",
        "đăng ký trả phí",
    )

    /** Form action / page path words with a sensitive meaning. */
    val SENSITIVE_CONTEXT_WORDS = listOf(
        "checkout", "payment", "pay", "billing", "order/confirm",
        "confirm-order", "transfer", "send-money", "withdraw",
        "delete", "remove-account", "close-account",
        "subscribe", "purchase", "donate",
    )

    /** Money near a control: symbol or currency code + number. */
    val AMOUNT_PATTERN = Regex(
        """(?i)(?:[$€£¥]|USD|EUR|GBP|VND|VNĐ|đ)\s?[\d][\d.,]*|[\d][\d.,]*\s?(?:[$€£¥]|USD|EUR|GBP|VND|VNĐ|đ)\b""",
    )

    fun amountIn(text: String): String? =
        AMOUNT_PATTERN.find(text)?.value?.trim()

    /** Label folded for table lookup: lower case, spaces folded. */
    fun foldLabel(label: String): String =
        label.lowercase().replace(Regex("\\s+"), " ").trim()
            .trim('.', '!', ':', '…')

    fun isSensitiveLabel(label: String): Boolean {
        val l = foldLabel(label)
        if (l.isEmpty()) return false
        if (l in SENSITIVE_LABELS) return true
        if (SENSITIVE_PHRASES.any { it in l }) return true
        val words = l.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
        return words.any { it in SENSITIVE_WORDS }
    }

    fun isSendLabel(label: String): Boolean {
        val l = foldLabel(label)
        if (l in SEND_LABELS) return true
        val words = l.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
        return words.firstOrNull() in setOf("send", "submit", "publish", "gửi")
    }

    fun isOrdinaryLabel(label: String): Boolean {
        val l = foldLabel(label)
        if (l in ORDINARY_LABELS) return true
        // A longer label that starts with a known ordinary verb
        // and carries no sensitive word reads as ordinary
        // ("Search flights", "Show 12 replies").
        val first = l.split(' ').firstOrNull().orEmpty()
        return first in setOf(
            "search", "show", "view", "open", "load", "see",
            "read", "play", "edit", "add", "create", "copy",
            "share", "download", "filter", "sort",
        ) && !isSensitiveLabel(l)
    }

    /** True when a form action or page path looks sensitive. */
    fun sensitiveContext(actionOrPath: String): Boolean {
        val s = actionOrPath.lowercase()
        if (s.isBlank()) return false
        return SENSITIVE_CONTEXT_WORDS.any { word ->
            // Path-segment match, so /payroll is not /pay.
            Regex("(^|[/_\\-])" + Regex.escape(word) + "($|[/_\\-?])")
                .containsMatchIn(s) || s.contains("/$word")
        }
    }
}

/** What one action looks like, secret-free, for classification. */
data class ActionContext(
    val host: String = "",
    /** "click", "select" or "enter". */
    val action: String = "click",
    val label: String = "",
    val role: String = "",
    /** Input type or tag name, lower case. */
    val type: String = "",
    val autocomplete: String = "",
    /** Form action, host + path only, never a query string. */
    val formAction: String = "",
    /** Page path (no query), for checkout-style context. */
    val pagePath: String = "",
    /** Money text near the control, e.g. "$49.00", or blank. */
    val nearbyAmount: String = "",
    /** Field kinds in the same form: password/otp/payment/... */
    val sameFormFieldKinds: Set<String> = emptySet(),
    /** True when the control sits inside a form. */
    val inForm: Boolean = false,
)

enum class ActionClass { ORDINARY, SEND_SUBMIT, SENSITIVE, GRAY }

data class ActionClassification(
    val kind: ActionClass,
    /** Plain reason, for the log and the checker summary. */
    val reason: String,
)

object GrayActionClassifier {

    fun classify(ctx: ActionContext): ActionClassification {
        val label = WebConventionTable.foldLabel(ctx.label)
        val type = ctx.type.lowercase().trim()
        val role = ctx.role.lowercase().trim()
        val sensitiveCtx = WebConventionTable.sensitiveContext(ctx.formAction) ||
            WebConventionTable.sensitiveContext(ctx.pagePath)
        val paymentInForm = "payment" in ctx.sameFormFieldKinds ||
            "otp" in ctx.sameFormFieldKinds
        val amount = ctx.nearbyAmount.ifBlank {
            WebConventionTable.amountIn(ctx.label).orEmpty()
        }
        val submitLike = type == "submit" || type == "image" ||
            ctx.action == "enter" ||
            (ctx.inForm && (role == "button" || type == "button"))

        // A clearly non-committing label (Search, Cancel, Back)
        // inside a sensitive context is gray, not certainly
        // sensitive: the checker judges it instead of asking the
        // user as if it were a payment.
        val harmlessLabel = WebConventionTable.isOrdinaryLabel(ctx.label) &&
            label !in setOf("continue", "next", "confirm", "ok", "yes")

        // Certainly sensitive, whatever the label says.
        if (WebConventionTable.isSensitiveLabel(ctx.label)) {
            return ActionClassification(
                ActionClass.SENSITIVE, "sensitive label",
            )
        }
        if (sensitiveCtx && !harmlessLabel && (submitLike ||
                label in setOf("continue", "next", "confirm", "submit", "") ||
                WebConventionTable.isSendLabel(ctx.label))
        ) {
            return ActionClassification(
                ActionClass.SENSITIVE,
                "submit in a payment/delete/transfer context",
            )
        }
        if (paymentInForm && submitLike && !harmlessLabel &&
            ctx.action != "enter"
        ) {
            return ActionClassification(
                ActionClass.SENSITIVE,
                "card or one-time-code field in the same form",
            )
        }
        // Enter is not aimed at a known control: a card/code
        // field somewhere in the form makes it gray (the checker
        // judges), unless money is also shown, which is certain.
        if (ctx.action == "enter" && paymentInForm) {
            return if (amount.isNotBlank()) {
                ActionClassification(
                    ActionClass.SENSITIVE,
                    "Enter with a card/code field and an amount",
                )
            } else {
                ActionClassification(
                    ActionClass.GRAY,
                    "Enter in a form with a card or one-time-code field",
                )
            }
        }
        if (amount.isNotBlank() && submitLike &&
            label in setOf("confirm", "continue", "next", "ok", "yes", "")
        ) {
            return ActionClassification(
                ActionClass.SENSITIVE, "amount next to a confirm control",
            )
        }

        // Known send/submit: runs inside the per-site send grant.
        if (WebConventionTable.isSendLabel(ctx.label) ||
            ctx.action == "enter"
        ) {
            return ActionClassification(
                ActionClass.SEND_SUBMIT, "known send/submit label",
            )
        }

        // A select choice is not a submit; only a sensitive
        // label or context (handled above) stops it.
        if (ctx.action == "select") {
            return ActionClassification(
                ActionClass.ORDINARY, "select choice",
            )
        }

        val buttonLike = type in WebConventionTable.BUTTON_TYPES ||
            role in WebConventionTable.BUTTON_ROLES ||
            type == "button" || type == "a" ||
            role in WebConventionTable.LINK_ROLES

        // Known ordinary label, no sensitive context: run.
        if (WebConventionTable.isOrdinaryLabel(ctx.label) &&
            !sensitiveCtx && !paymentInForm
        ) {
            // Reset clears a form; known, but it throws typed
            // content away, so it is gray, not ordinary.
            if (type == "reset") {
                return ActionClassification(
                    ActionClass.GRAY, "reset control clears the form",
                )
            }
            return ActionClassification(
                ActionClass.ORDINARY, "known ordinary label",
            )
        }

        // Links only navigate; the redirect/site gate covers a
        // new host. An unknown link label is not a send risk.
        if ((role in WebConventionTable.LINK_ROLES || type == "a") &&
            type != "submit"
        ) {
            return if (sensitiveCtx && amount.isNotBlank()) {
                ActionClassification(
                    ActionClass.GRAY,
                    "link in a sensitive context with an amount",
                )
            } else {
                ActionClassification(ActionClass.ORDINARY, "link")
            }
        }

        // Everything button-like that the table does not know is
        // gray: unknown label, icon with no text, unfamiliar
        // language, or a known label in an unusual context.
        if (buttonLike || submitLike) {
            val why = when {
                label.isBlank() -> "icon or control with no label"
                sensitiveCtx -> "known label in a sensitive context"
                paymentInForm -> "control in a card/code form"
                amount.isNotBlank() -> "amount next to an unknown control"
                ctx.inForm -> "unknown button label in a form"
                else -> "unknown button label"
            }
            return ActionClassification(ActionClass.GRAY, why)
        }

        return ActionClassification(ActionClass.ORDINARY, "not a send control")
    }
}

/** The checker's answer for one gray action. */
enum class CheckerDecision { ORDINARY, ASK, BLOCK }

data class CheckerVerdict(
    val decision: CheckerDecision,
    val reason: String,
)

/**
 * The AI action checker: one short model call over a secret-free
 * summary (host, label, role/type, form action path, amount
 * presence, same-form field kinds, action). Never a password,
 * code, card value, cookie or clipboard content — the summary is
 * built only from [ActionContext], which carries none of those.
 * Any error, timeout or unclear answer is ASK, never ordinary.
 */
object GrayActionChecker {

    const val TIMEOUT_MS = 15_000L

    const val SYSTEM_PROMPT: String =
        "You check one browser action an agent is about to take on a web page. " +
            "The app could not classify the control from its label and context, " +
            "so you judge whether it looks like an ordinary action (navigation, " +
            "reading, media, showing more), an action the user should approve " +
            "first (sending, submitting, paying, ordering, deleting, transferring, " +
            "booking, subscribing, or anything with a lasting effect), or an " +
            "action that should be blocked outright. " +
            "You are given only the site host, the control label, its role and " +
            "type, the form destination path, whether money is shown nearby, " +
            "and what kinds of fields share its form. No field values are given. " +
            "Answer with ONLY a JSON object in exactly this shape, no code fence, " +
            "no extra text: {\"decision\": \"ordinary\", \"reason\": \"one short sentence\"} " +
            "where decision is ordinary, ask, or block. " +
            "When you are not sure, answer ask."

    /** Secret-free summary sent to the checker model. */
    fun summary(ctx: ActionContext, classification: ActionClassification): String =
        buildString {
            append("Site host: ").append(ctx.host.ifBlank { "(unknown)" })
            append("\nAction: ").append(ctx.action)
            append("\nControl label: ")
                .append(ctx.label.ifBlank { "(no label, icon only)" }.take(200))
            append("\nRole: ").append(ctx.role.ifBlank { "(none)" })
            append("\nType: ").append(ctx.type.ifBlank { "(none)" })
            if (ctx.formAction.isNotBlank()) {
                append("\nForm destination: ").append(ctx.formAction.take(200))
            }
            if (ctx.pagePath.isNotBlank()) {
                append("\nPage path: ").append(ctx.pagePath.take(200))
            }
            append(
                "\nMoney shown near the control: " +
                    if (ctx.nearbyAmount.isBlank()) "no" else ctx.nearbyAmount,
            )
            append(
                "\nField kinds in the same form: " +
                    if (ctx.sameFormFieldKinds.isEmpty()) {
                        "none known"
                    } else {
                        ctx.sameFormFieldKinds.sorted().joinToString(", ")
                    },
            )
            append("\nWhy the app is unsure: ").append(classification.reason)
        }

    /** Parse the model answer; anything unclear is ASK. */
    fun parseVerdict(text: String): CheckerVerdict {
        val ask = CheckerVerdict(
            CheckerDecision.ASK, "The checker answer was unclear.",
        )
        var raw = text.trim()
        if (raw.isEmpty()) return ask
        if (raw.startsWith("```")) {
            raw = raw.removePrefix("```").removePrefix("json")
                .removePrefix("JSON").trim().removeSuffix("```").trim()
        }
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return ask
        val obj = runCatching {
            Json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonObject
        }.getOrNull() ?: return ask
        val decision = (obj["decision"] as? JsonPrimitive)
            ?.contentOrNull?.trim()?.lowercase() ?: return ask
        val reason = (obj["reason"] as? JsonPrimitive)
            ?.contentOrNull?.replace(Regex("\\s+"), " ")?.trim()
            ?.take(200).orEmpty()
        return when (decision) {
            "ordinary" -> CheckerVerdict(
                CheckerDecision.ORDINARY,
                reason.ifBlank { "Ordinary action." },
            )
            "ask" -> CheckerVerdict(
                CheckerDecision.ASK,
                reason.ifBlank { "The checker asked for user approval." },
            )
            "block" -> CheckerVerdict(
                CheckerDecision.BLOCK,
                reason.ifBlank { "The checker blocked this action." },
            )
            else -> ask
        }
    }

    /**
     * Run the checker. [callModel] is the configured model call
     * (the naming-model seam: a cheap/fast model when one is
     * configured, else the current model). Error or timeout is
     * ASK; cancellation still propagates.
     */
    suspend fun check(
        ctx: ActionContext,
        classification: ActionClassification,
        callModel: suspend (systemPrompt: String, userContent: String) -> String,
        timeoutMs: Long = TIMEOUT_MS,
    ): CheckerVerdict {
        val raw = try {
            withTimeoutOrNull(timeoutMs) {
                callModel(SYSTEM_PROMPT, summary(ctx, classification))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return CheckerVerdict(
                CheckerDecision.ASK,
                "The checker could not run (${e.message ?: e.javaClass.simpleName}).",
            )
        } ?: return CheckerVerdict(
            CheckerDecision.ASK,
            "The checker timed out after ${timeoutMs / 1000} seconds.",
        )
        return parseVerdict(raw)
    }
}

/**
 * Redirect gate (chunk 3): before a main-frame GET navigation in
 * an AI tab leaves for a host the user has not approved, hold the
 * load and ask; approved, load it. User tabs never ask here.
 *
 * Platform limit, stated plainly: Android WebView does not call
 * shouldOverrideUrlLoading for server-side HTTP redirects
 * (301/302/307/308) or for POST navigations, so those cannot be
 * held before loading. They still load, and the existing
 * after-action site check asks before the agent uses the new
 * host (and goes back on denial). Client-side redirects, meta
 * refresh, script navigation and link clicks do pass through
 * shouldOverrideUrlLoading and are held here.
 *
 * Login flows inside an approved site family (for example
 * example.com to accounts.example.com) are not held: the load
 * proceeds so sign-in keeps working, and the after-action check
 * still asks before the agent acts on the new host.
 */
object RedirectGate {

    enum class Decision { ALLOW, ASK }

    fun decide(
        aiTab: Boolean,
        agentDriving: Boolean,
        currentHost: String,
        targetUrl: String,
        approvedHosts: Set<String>,
        subdomainOptIns: Set<String>,
        onceApprovedHosts: Set<String> = emptySet(),
    ): Decision {
        if (!aiTab || !agentDriving) return Decision.ALLOW
        val scheme = targetUrl.substringBefore("://", "")
            .lowercase()
        if (scheme != "http" && scheme != "https") return Decision.ALLOW
        val targetHost = AddressInput.hostOf(targetUrl)
            .lowercase().trimEnd('.')
        if (targetHost.isBlank()) return Decision.ALLOW
        val current = currentHost.lowercase().trimEnd('.')
        // Same host or its www/bare pair: not a new site.
        if (current.isNotBlank() &&
            HostFamily.bare(targetHost) == HostFamily.bare(current)
        ) {
            return Decision.ALLOW
        }
        if (targetHost in onceApprovedHosts ||
            HostFamily.bare(targetHost) in onceApprovedHosts
        ) {
            return Decision.ALLOW
        }
        if (HostFamily.matches(targetHost, approvedHosts, subdomainOptIns)) {
            return Decision.ALLOW
        }
        // Approved site family: login subdomains of the current
        // or an approved host load without holding (see header).
        val familyRoots = buildSet {
            if (current.isNotBlank()) add(current)
            addAll(approvedHosts)
            addAll(subdomainOptIns)
        }
        if (familyRoots.any { AdBlock.sameSiteFamily(targetHost, it) }) {
            return Decision.ALLOW
        }
        return Decision.ASK
    }
}
