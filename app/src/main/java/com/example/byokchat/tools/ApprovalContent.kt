package com.example.byokchat.tools

/**
 * What an approval box shows (chunk 2): the actual content behind
 * the action, not just its label. A fill ask shows the text about
 * to be typed; a send/sensitive ask shows the main content, the
 * recipient or destination, and the amount or consequence when
 * they can be recognised from the page's fields. Sensitive values
 * (card numbers, codes, tokens, emails, phone numbers) are masked
 * in the preview. Pure, so extraction and masking are unit-tested.
 * This detail is for the user's eyes only: it is never logged and
 * never sent to the model.
 */
object ApprovalContent {

    private val CARD = Regex("""\b(?:\d[ -]?){12,18}\d\b""")
    private val EMAIL = Regex("""[\w.+-]+@[\w-]+(?:\.[\w-]+)+""")
    private val LONG_DIGITS = Regex("""\b\d{9,}\b""")
    private val SECRET_PAIR = Regex(
        """(?i)\b(password|passwd|token|secret|otp|cvv|cvc|api[_-]?key)\b\s*[:=]\s*\S+""",
    )
    private val BEARER = Regex("""(?i)\bBearer\s+\S+""")
    private val AMOUNT = Regex(
        """(?i)(?:[$€£¥]|USD|EUR|GBP|VND|VNĐ|đ)\s?[\d][\d.,]*|[\d][\d.,]*\s?(?:[$€£¥]|USD|EUR|GBP|VND|VNĐ|đ)\b""",
    )

    /** Mask secrets inside preview text; ordinary text stays readable. */
    fun maskSensitiveText(text: String): String {
        var out = SECRET_PAIR.replace(text) { "${it.groupValues[1]}=***" }
        out = BEARER.replace(out, "Bearer ***")
        out = CARD.replace(out) { match ->
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19) "•••• ${digits.takeLast(4)}" else match.value
        }
        out = EMAIL.replace(out) { match ->
            val at = match.value.indexOf('@')
            val local = match.value.substring(0, at)
            val shown = local.take(1)
            "$shown***${match.value.substring(at)}"
        }
        out = LONG_DIGITS.replace(out) { match ->
            val digits = match.value
            digits.take(2) + "•••" + digits.takeLast(2)
        }
        return out
    }

    private fun preview(text: String, maxChars: Int = 600): String {
        val masked = maskSensitiveText(text)
        return if (masked.length <= maxChars) masked
        else masked.take(maxChars) +
            "\n… (${text.length} characters in full)"
    }

    /** Detail lines for a fill ask: site, field, text about to be typed. */
    fun fillDetail(
        host: String,
        fieldLabel: String,
        text: String,
    ): String = buildString {
        append("Site: ${host.ifBlank { "this site" }}")
        append("\nField: ${fieldLabel.ifBlank { "text field" }}")
        append("\nText to fill:\n")
        append(if (text.isEmpty()) "(empty)" else preview(text))
    }

    fun formFillDetail(
        host: String,
        items: List<com.example.byokchat.browser.FillApprovalItem>,
    ): String = buildString {
        append("Site: ${host.ifBlank { "this site" }}")
        items.forEach { item ->
            append("\n${item.identity.displayLabel}: ")
            append(if (item.value.isEmpty()) "(empty)" else preview(item.value, 200))
        }
    }

    private fun labelMatches(el: DistilledElement, words: List<String>): Boolean {
        val label = el.label.lowercase()
        return words.any { it in label }
    }

    private val RECIPIENT_WORDS = listOf(
        "recipient", "receiver", "send to", "to:", "email", "e-mail",
        "phone", "mobile", "người nhận", "số điện thoại",
    )
    private val AMOUNT_WORDS = listOf(
        "amount", "total", "price", "payment", "số tiền", "tổng",
        "thanh toán", "giá",
    )
    private val CONTENT_WORDS = listOf(
        "message", "body", "subject", "content", "comment", "reply",
        "nội dung", "tiêu đề", "tin nhắn",
    )

    /** Consequence line for a sensitive label, or null when unclear. */
    fun consequenceOf(actionLabel: String): String? {
        val label = actionLabel.lowercase()
        return when {
            listOf("pay", "payment", "checkout", "place order", "buy",
                "purchase", "thanh toán", "đặt hàng", "mua").any { it in label } ->
                "This may charge you or place an order."
            listOf("transfer", "chuyển tiền").any { it in label } ->
                "This may move money to the recipient."
            listOf("delete", "remove account", "xóa", "xoá").any { it in label } ->
                "This may permanently delete data."
            listOf("subscribe", "đăng ký trả phí").any { it in label } ->
                "This may start a paid subscription."
            listOf("book", "reserve", "đặt vé").any { it in label } ->
                "This may book and charge for a reservation."
            listOf("send", "submit", "publish", "post", "gửi", "đăng")
                .any { it in label } ->
                "This sends or submits the content shown to the site."
            else -> null
        }
    }

    /**
     * Detail lines for a send/sensitive ask, extracted from the
     * current page fields: recipient/destination, amount, main
     * content, consequence. Lines that cannot be recognised are
     * left out rather than guessed.
     */
    fun actionDetail(
        host: String,
        actionLabel: String,
        entries: List<RefEntry>,
        extraLine: String? = null,
    ): String {
        val fields = entries.map { it.element }
            .filter { !it.isLocked && !it.value.isNullOrBlank() }
        val recipient = fields.firstOrNull {
            it.role == "textbox" && labelMatches(it, RECIPIENT_WORDS)
        }
        val amountField = fields.firstOrNull {
            labelMatches(it, AMOUNT_WORDS) &&
                (AMOUNT.containsMatchIn(it.value ?: "") ||
                    (it.value ?: "").any { c -> c.isDigit() })
        }
        val amount = amountField?.let { field ->
            AMOUNT.find(field.value ?: "")?.value ?: field.value
        } ?: AMOUNT.find(actionLabel)?.value
            ?: fields.firstNotNullOfOrNull { field ->
                AMOUNT.find(field.label)?.value
                    ?: AMOUNT.find(field.context)?.value
            }
        val content = fields.firstOrNull {
            it !== recipient && it !== amountField &&
                labelMatches(it, CONTENT_WORDS)
        } ?: fields.firstOrNull {
            it !== recipient && it !== amountField &&
                (it.type == "textarea" || it.role == "textbox") &&
                (it.value?.length ?: 0) >= 2
        }
        return buildString {
            append("Site: ${host.ifBlank { "this site" }}")
            append("\nAction: ${actionLabel.ifBlank { "this step" }}")
            if (recipient != null) {
                append(
                    "\nRecipient: " +
                        preview(recipient.value!!.trim(), 120),
                )
            }
            if (!amount.isNullOrBlank()) {
                append("\nAmount: ${amount.trim()}")
            }
            if (content != null) {
                val name = content.label.ifBlank { "Content" }
                append("\n$name:\n")
                append(preview(content.value!!.trim()))
                if (content.valueLength > content.value.length) {
                    append("\n… (${content.valueLength} characters in full)")
                }
            }
            if (!extraLine.isNullOrBlank()) append("\n$extraLine")
            consequenceOf(actionLabel)?.let { append("\n$it") }
        }
    }
}
