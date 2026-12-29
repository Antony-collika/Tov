package com.example.byokchat.browser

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

object RedirectGate {

    enum class Decision { ALLOW, ASK }

    fun decide(
        aiTab: Boolean,
        agentDriving: Boolean,
        currentHost: String,
        targetUrl: String,
        profiles: List<SitePermissionProfile>,
        turnAccessGranted: Boolean = false,
        now: Long = System.currentTimeMillis(),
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
        val profile = SitePermissionProfiles.find(
            profiles, targetHost, now,
        ) ?: return Decision.ASK
        return when (profile.level(SiteAction.ACCESS)) {
            PermissionLevel.THIS_SITE -> Decision.ALLOW
            PermissionLevel.THIS_TURN ->
                if (turnAccessGranted) Decision.ALLOW else Decision.ASK
            PermissionLevel.ONCE, PermissionLevel.BLOCK -> Decision.ASK
        }
    }
}
