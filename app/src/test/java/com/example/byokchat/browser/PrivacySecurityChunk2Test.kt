package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chunk 2: expanded sensitive fields and strict password autofill.
 */
class PrivacySecurityChunk2Test {

    private fun classify(
        tag: String = "input",
        type: String = "text",
        autocomplete: String = "",
        name: String = "",
        id: String = "",
        label: String = "",
        contentEditable: Boolean = false,
    ) = SensitiveFieldClassifier.classify(
        tag, type, autocomplete, name, id, label, contentEditable,
    )

    @Test
    fun cardFieldsInOrdinaryTextInputsArePayment() {
        assertEquals("payment", classify(autocomplete = "cc-number"))
        assertEquals("payment", classify(autocomplete = "cc-csc"))
        assertEquals("payment", classify(autocomplete = "section-a cc-exp"))
        assertEquals("payment", classify(label = "Card number"))
        assertEquals("payment", classify(label = "CVV"))
        assertEquals("payment", classify(label = "Expiry date"))
        assertEquals("payment", classify(name = "cardNumber"))
        assertEquals("payment", classify(name = "cc_number"))
        assertEquals("payment", classify(label = "Số thẻ"))
        assertEquals("payment", classify(label = "Ngày hết hạn"))
    }

    @Test
    fun identityFieldsAreLocked() {
        assertEquals("identity", classify(label = "CCCD"))
        assertEquals("identity", classify(label = "CMND"))
        assertEquals("identity", classify(label = "Passport number"))
        assertEquals("identity", classify(label = "National ID"))
        assertEquals("identity", classify(label = "Số căn cước"))
        assertEquals("identity", classify(label = "Hộ chiếu"))
        assertEquals("identity", classify(name = "passportNo"))
    }

    @Test
    fun sensitiveContentEditableAndTextareaAreLocked() {
        assertEquals(
            "payment",
            classify(
                tag = "div", type = "", label = "Card number",
                contentEditable = true,
            ),
        )
        assertEquals(
            "identity",
            classify(tag = "textarea", type = "", label = "CCCD"),
        )
        assertEquals(
            "otp",
            classify(tag = "div", type = "", label = "One-time code",
                contentEditable = true),
        )
    }

    @Test
    fun ordinaryFieldsStayOrdinary() {
        assertNull(classify(label = "Search"))
        assertNull(classify(label = "Name on card"))
        assertNull(classify(label = "Card"))
        assertNull(classify(label = "ID"))
        assertNull(classify(label = "Code"))
        assertNull(classify(tag = "button", type = "submit", label = "Pay"))
        assertNull(classify(tag = "div", type = "", label = "Card number"))
        assertNull(classify(type = "checkbox", label = "Save card"))
    }

    @Test
    fun shownPasswordAndMultiTokenAutocompleteAreLocked() {
        assertEquals("password", classify(type = "text", label = "Mật khẩu"))
        assertEquals(
            "password",
            classify(autocomplete = "section-login current-password"),
        )
        assertEquals(
            "payment",
            classify(autocomplete = "section-payment cc-number"),
        )
        assertEquals("password", classify(name = "mypasswordfield"))
        assertEquals(
            "otp",
            SensitiveFieldClassifier.classify(
                "input", "text", "", "pin", "", "",
                inputMode = "numeric",
            ),
        )
    }

    @Test
    fun generatedJsCarriesTheSameRuleTable() {
        val js = SensitiveFieldClassifier.jsFunction("sensitive")
        assertTrue(js.contains("function sensitive(el, label)"))
        assertTrue(js.contains("\"mat khau\"") || js.contains("mat khau"))
        assertTrue(js.contains("current-password"))
        assertTrue(js.contains("indexOf('cc-') === 0"))
        assertTrue(js.contains("label[for="))
        assertTrue(js.contains("return 'unknown'"))
    }

    // ---------- Autofill ----------

    private fun field(
        selector: String,
        type: String,
        autocomplete: String = "",
        label: String = "",
        formKey: String = "form1",
        order: Int = 0,
        hidden: Boolean = false,
    ) = AutofillFieldInfo(
        selector = selector, type = type, autocomplete = autocomplete,
        label = label, hidden = hidden, formKey = formKey, order = order,
    )

    private val loginFields = listOf(
        field("#user", "text", autocomplete = "username", order = 1),
        field("#pass", "password", autocomplete = "current-password", order = 2),
    )

    @Test
    fun shownPasswordFieldAsksInsteadOfFilling() {
        val fields = listOf(
            field("#user", "text", autocomplete = "username", order = 1),
            field(
                "#pass", "text",
                autocomplete = "section-login current-password",
                label = "Mật khẩu", order = 2,
            ),
        )
        val decision = AutofillPolicy.decide(
            "https://example.com/login", "example.com", fields,
        )
        assertTrue(decision is AutofillPolicy.Decision.Ask)
    }

    @Test
    fun exactHttpsOriginFills() {
        val decision = AutofillPolicy.decide(
            "https://example.com/login", "example.com", loginFields,
        )
        assertEquals(
            AutofillPolicy.Decision.Fill("#user", "#pass"), decision,
        )
        // Default port 443 is the same origin.
        assertEquals(
            AutofillPolicy.Decision.Fill("#user", "#pass"),
            AutofillPolicy.decide(
                "https://example.com:443/login", "example.com", loginFields,
            ),
        )
    }

    @Test
    fun httpOriginMismatchAndPortMismatchAsk() {
        val http = AutofillPolicy.decide(
            "http://example.com/login", "example.com", loginFields,
        )
        assertTrue(http is AutofillPolicy.Decision.Ask)
        val other = AutofillPolicy.decide(
            "https://evil.example/login", "example.com", loginFields,
        )
        assertTrue(other is AutofillPolicy.Decision.Ask)
        val port = AutofillPolicy.decide(
            "https://example.com:8443/login", "example.com", loginFields,
        )
        assertTrue(port is AutofillPolicy.Decision.Ask)
        val savedPort = AutofillPolicy.decide(
            "https://example.com/login", "example.com:8443", loginFields,
        )
        assertTrue(savedPort is AutofillPolicy.Decision.Ask)
    }

    @Test
    fun usernameIsNeverGuessedFromFirstTextField() {
        val fields = listOf(
            field("#search", "text", label = "Search", order = 0),
            field("#pass", "password", order = 1),
        )
        assertEquals(
            AutofillPolicy.Decision.Fill(null, "#pass"),
            AutofillPolicy.decide(
                "https://example.com/login", "example.com", fields,
            ),
        )
        // An email field is a username candidate.
        val email = listOf(
            field("#mail", "email", order = 0),
            field("#pass", "password", order = 1),
        )
        assertEquals(
            AutofillPolicy.Decision.Fill("#mail", "#pass"),
            AutofillPolicy.decide(
                "https://example.com/login", "example.com", email,
            ),
        )
        // Nearest candidate to the password wins.
        val two = listOf(
            field("#far", "email", order = 0),
            field("#near", "text", autocomplete = "username", order = 5),
            field("#pass", "password", order = 6),
        )
        assertEquals(
            AutofillPolicy.Decision.Fill("#near", "#pass"),
            AutofillPolicy.decide(
                "https://example.com/login", "example.com", two,
            ),
        )
    }

    @Test
    fun unusualFormsAskInsteadOfFilling() {
        val url = "https://example.com/login"
        val twoPasswords = loginFields +
            field("#pass2", "password", order = 3)
        assertTrue(
            AutofillPolicy.decide(url, "example.com", twoPasswords)
                is AutofillPolicy.Decision.Ask,
        )
        val hiddenPassword = listOf(
            field("#pass", "password", order = 1, hidden = true),
        )
        assertTrue(
            AutofillPolicy.decide(url, "example.com", hiddenPassword)
                is AutofillPolicy.Decision.Ask,
        )
        val newPassword = listOf(
            field("#pass", "password", autocomplete = "new-password", order = 1),
        )
        assertTrue(
            AutofillPolicy.decide(url, "example.com", newPassword)
                is AutofillPolicy.Decision.Ask,
        )
        val hiddenUser = listOf(
            field("#user", "text", autocomplete = "username",
                order = 0, hidden = true),
            field("#pass", "password", order = 1),
        )
        assertTrue(
            AutofillPolicy.decide(url, "example.com", hiddenUser)
                is AutofillPolicy.Decision.Ask,
        )
        assertEquals(
            AutofillPolicy.Decision.NoForm,
            AutofillPolicy.decide(url, "example.com", emptyList()),
        )
    }
}
