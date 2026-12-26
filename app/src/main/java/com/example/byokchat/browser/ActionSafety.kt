package com.example.byokchat.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object WebConventionTable {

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

    fun fieldKind(
        type: String,
        autocomplete: String,
        label: String = "",
    ): String {
        val t = type.lowercase().trim()
        val tag = if (t == "textarea" || t == "select") t else "input"
        SensitiveFieldClassifier.classify(
            tag, t, autocomplete, "", "", label,
        )?.let { return it }
        val ac = autocomplete.lowercase().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        return when {
            t in PERSONAL_FIELD_TYPES ||
                ac.any { it in PERSONAL_AUTOCOMPLETE } -> "personal"
            t in ORDINARY_FIELD_TYPES -> "ordinary"
            t.isBlank() -> "ordinary"
            else -> "unknown"
        }
    }

    val BUTTON_TYPES = setOf("submit", "button", "reset", "image")
    val BUTTON_ROLES = setOf("button", "menuitem", "tab", "switch")
    val LINK_ROLES = setOf("link")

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
        "tìm kiếm", "tiếp tục", "lưu", "hủy", "huỷ", "quay lại",
        "đóng", "xong", "áp dụng", "xem thêm", "đọc thêm",
        "phát", "tạm dừng", "trang chủ", "cài đặt", "đăng nhập",
        "đăng ký", "chỉnh sửa", "thêm", "tạo", "sao chép",
        "chia sẻ", "tải xuống", "thích", "theo dõi", "làm mới",
        "bỏ qua", "đồng ý", "xác nhận", "kiểm tra", "hiển thị",
        "ẩn", "bình luận", "trả lời", "trước", "sau",
    )

    val SEND_LABELS = setOf(
        "send", "submit", "publish", "post", "send message",
        "submit form", "send now", "post comment", "reply now",
        "gửi", "đăng bài", "gửi tin nhắn", "nộp",
    )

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

    val SENSITIVE_CONTEXT_WORDS = listOf(
        "checkout", "payment", "pay", "billing", "order/confirm",
        "confirm-order", "transfer", "send-money", "withdraw",
        "delete", "remove-account", "close-account",
        "subscribe", "purchase", "donate",
    )

    val AMOUNT_PATTERN = Regex(
        """(?i)(?:[$€£¥]|USD|EUR|GBP|VND|VNĐ|đ)\s?[\d][\d.,]*|[\d][\d.,]*\s?(?:[$€£¥]|USD|EUR|GBP|VND|VNĐ|đ)\b""",
    )

    fun amountIn(text: String): String? =
        AMOUNT_PATTERN.find(text)?.value?.trim()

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
        val first = l.split(' ').firstOrNull().orEmpty()
        return first in setOf(
            "search", "show", "view", "open", "load", "see",
            "read", "play", "edit", "add", "create", "copy",
            "share", "download", "filter", "sort",
        ) && !isSensitiveLabel(l)
    }

    fun sensitiveContext(actionOrPath: String): Boolean {
        val s = actionOrPath.lowercase()
        if (s.isBlank()) return false
        return SENSITIVE_CONTEXT_WORDS.any { word ->
            Regex("(^|[/_\\-])" + Regex.escape(word) + "($|[/_\\-?])")
                .containsMatchIn(s) || s.contains("/$word")
        }
    }
}

data class ActionContext(
    val host: String = "",
    val action: String = "click",
    val label: String = "",
    val role: String = "",
    val type: String = "",
    val autocomplete: String = "",
    val formAction: String = "",
    val pagePath: String = "",
    val nearbyAmount: String = "",
    val sameFormFieldKinds: Set<String> = emptySet(),
    val inForm: Boolean = false,
)

enum class ActionClass { ORDINARY, SEND_SUBMIT, SENSITIVE, GRAY }

data class ActionClassification(
    val kind: ActionClass,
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

        val harmlessLabel = WebConventionTable.isOrdinaryLabel(ctx.label) &&
            label !in setOf("continue", "next", "confirm", "ok", "yes")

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

        if (WebConventionTable.isSendLabel(ctx.label) ||
            ctx.action == "enter"
        ) {
            return ActionClassification(
                ActionClass.SEND_SUBMIT, "known send/submit label",
            )
        }

        if (ctx.action == "select") {
            return ActionClassification(
                ActionClass.ORDINARY, "select choice",
            )
        }

        val buttonLike = type in WebConventionTable.BUTTON_TYPES ||
            role in WebConventionTable.BUTTON_ROLES ||
            type == "button" || type == "a" ||
            role in WebConventionTable.LINK_ROLES

        if (WebConventionTable.isOrdinaryLabel(ctx.label) &&
            !sensitiveCtx && !paymentInForm
        ) {
            if (type == "reset") {
                return ActionClassification(
                    ActionClass.GRAY, "reset control clears the form",
                )
            }
            return ActionClassification(
                ActionClass.ORDINARY, "known ordinary label",
            )
        }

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

enum class CheckerDecision { ORDINARY, ASK, BLOCK }

data class CheckerVerdict(
    val decision: CheckerDecision,
    val reason: String,
)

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
