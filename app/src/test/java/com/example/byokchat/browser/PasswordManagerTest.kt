package com.example.byokchat.browser

import com.example.byokchat.data.BrowserLogin
import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.BrowserVaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class PasswordFakeVaultStore : BrowserVaultStore {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }

    override fun keys(): Set<String> = map.keys.toSet()
}

class PasswordManagerTest {

    private var settings = BrowserSettings()
    private val vault = BrowserVault(PasswordFakeVaultStore())
    private val controller = PasswordBoxController(vault) { settings }

    private fun fields(): List<AutofillFieldInfo> = listOf(
        AutofillFieldInfo(
            selector = "#user",
            type = "email",
            autocomplete = "username",
            order = 0,
        ),
        AutofillFieldInfo(
            selector = "#pw",
            type = "password",
            autocomplete = "current-password",
            order = 1,
        ),
    )

    private fun formState(
        documentId: String = "doc1",
        hasPasswordForm: Boolean = true,
        hasError: Boolean = false,
        url: String = "https://example.com/login",
        focusedSelector: String? = "#user",
    ): PasswordFormState = PasswordFormState(
        tabId = "tab1",
        host = "example.com",
        url = url,
        documentId = documentId,
        fields = if (hasPasswordForm) fields() else emptyList(),
        hasPasswordForm = hasPasswordForm,
        hasError = hasError,
        focusedSelector = focusedSelector,
    )

    private fun candidate(
        username: String = "alice",
        password: String = "secret",
        incognito: Boolean = false,
    ): PasswordCandidate = PasswordCandidate(
        tabId = "tab1",
        host = "example.com",
        username = username,
        password = password,
        formKind = "login",
        url = "https://example.com/login",
        documentId = "doc1",
        incognito = incognito,
    )

    @Test
    fun savePolicyDecidesSaveUpdateAndSilent() {
        val existing = listOf(
            BrowserLogin("example.com", "alice", "old"),
            BrowserLogin("example.com", "bob", "bob-pw"),
        )
        assertEquals(
            SaveOfferDecision.SILENT,
            PasswordSavePolicy.decide(
                "alice", "old", existing,
                neverSave = false, offerEnabled = true,
                harnessFilled = false,
            ),
        )
        assertEquals(
            SaveOfferDecision.UPDATE,
            PasswordSavePolicy.decide(
                "alice", "new", existing,
                neverSave = false, offerEnabled = true,
                harnessFilled = false,
            ),
        )
        assertEquals(
            SaveOfferDecision.SAVE,
            PasswordSavePolicy.decide(
                "carol", "pw", existing,
                neverSave = false, offerEnabled = true,
                harnessFilled = false,
            ),
        )
        assertEquals(
            SaveOfferDecision.SILENT,
            PasswordSavePolicy.decide(
                "carol", "pw", existing,
                neverSave = true, offerEnabled = true,
                harnessFilled = false,
            ),
        )
        assertEquals(
            SaveOfferDecision.SILENT,
            PasswordSavePolicy.decide(
                "carol", "pw", existing,
                neverSave = false, offerEnabled = false,
                harnessFilled = false,
            ),
        )
        assertEquals(
            SaveOfferDecision.SILENT,
            PasswordSavePolicy.decide(
                "alice", "new", existing,
                neverSave = false, offerEnabled = true,
                harnessFilled = true,
            ),
        )
    }

    @Test
    fun manualFillSuggestionShowsAllAccountsAndDismissSticks() {
        vault.saveLogin("example.com", "alice", "pw1")
        vault.saveLogin("example.com", "bob", "pw2")
        controller.onFormState(formState(), incognito = false)
        val box = controller.box("tab1")
        assertNotNull(box)
        assertEquals(PasswordBoxKind.FILL, box?.kind)
        assertEquals(listOf("alice", "bob"), box?.usernames)
        assertFalse(box!!.agentWaiting)

        controller.dismissBox("tab1")
        assertNull(controller.box("tab1"))
        controller.onFormState(formState(), incognito = false)
        assertNull(controller.box("tab1"))
    }

    @Test
    fun fillSuggestionOnlyShowsWhileCredentialFieldFocused() {
        vault.saveLogin("example.com", "alice", "pw")
        controller.onFormState(
            formState(focusedSelector = null),
            incognito = false,
        )
        assertNull(controller.box("tab1"))

        controller.onFormState(
            formState(focusedSelector = "#search"),
            incognito = false,
        )
        assertNull(controller.box("tab1"))

        controller.onFormState(
            formState(focusedSelector = "#user"),
            incognito = false,
        )
        assertEquals(PasswordBoxKind.FILL, controller.box("tab1")?.kind)

        controller.onFormState(
            formState(focusedSelector = "#pw"),
            incognito = false,
        )
        assertEquals(PasswordBoxKind.FILL, controller.box("tab1")?.kind)

        controller.onFormState(
            formState(focusedSelector = null),
            incognito = false,
        )
        assertNull(controller.box("tab1"))
    }

    @Test
    fun fillSuggestionNeedsExactHttpsOriginAndAutofillOn() {
        vault.saveLogin("example.com", "alice", "pw")
        controller.onFormState(
            formState(url = "https://example.com:8443/login"),
            incognito = false,
        )
        assertNull(controller.box("tab1"))

        settings = BrowserSettings(passwordAutofill = false)
        controller.onFormState(formState(), incognito = true)
        assertNull(controller.box("tab1"))

        settings = BrowserSettings()
        controller.onFormState(formState(), incognito = true)
        assertEquals(true, controller.box("tab1")?.incognito)
    }

    @Test
    fun saveBoxWaitsUntilPasswordFormIsGone() {
        controller.onCandidate(candidate())
        controller.onFormState(formState(), incognito = false)
        assertNull(controller.box("tab1"))

        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        val box = controller.box("tab1")
        assertEquals(PasswordBoxKind.SAVE, box?.kind)
        assertEquals("alice", box?.saveUsername)
        assertFalse(box!!.update)

        val consumed = controller.consumeSaveCandidate("tab1", null)
        assertEquals("secret", consumed?.password)
        assertNull(controller.box("tab1"))
    }

    @Test
    fun saveCandidateCancelsWhenFormShowsError() {
        controller.onCandidate(candidate())
        controller.onFormState(formState(hasError = true), incognito = false)
        assertNull(controller.box("tab1"))

        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        assertNull(controller.box("tab1"))
    }

    @Test
    fun saveCandidateCancelsWhenLoginFormReloads() {
        controller.onCandidate(candidate())
        controller.onFormState(formState(documentId = "doc2"), incognito = false)
        assertNull(controller.box("tab1"))
    }

    @Test
    fun identicalAndHarnessFilledCandidatesStaySilent() {
        vault.saveLogin("example.com", "alice", "secret")
        controller.onCandidate(candidate())
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        assertNull(controller.box("tab1"))

        controller.noteHarnessFill("tab1", "example.com", "alice", "secret")
        controller.onCandidate(candidate(password = "secret"))
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        assertNull(controller.box("tab1"))
    }

    @Test
    fun loginSuccessFiresEvenWhenSaveOfferIsSilent() {
        val successes = mutableListOf<String>()
        controller.onLoginSuccess = { _, host, _ ->
            successes += host
        }
        settings = BrowserSettings(offerToSavePasswords = false)
        controller.onCandidate(candidate())
        controller.onFormState(
            formState(
                hasPasswordForm = false,
                url = "https://example.com/home",
            ),
            incognito = false,
        )
        assertNull(controller.box("tab1"))
        assertEquals(listOf("example.com"), successes)

        settings = BrowserSettings()
        vault.saveLogin("example.com", "alice", "secret")
        controller.onCandidate(candidate())
        controller.onFormState(
            formState(
                hasPasswordForm = false,
                url = "https://example.com/home",
            ),
            incognito = false,
        )
        assertNull(controller.box("tab1"))
        assertEquals(2, successes.size)

        controller.noteHarnessFill(
            "tab1", "example.com", "alice", "secret",
        )
        controller.onCandidate(candidate())
        controller.onFormState(
            formState(
                hasPasswordForm = false,
                url = "https://example.com/home",
            ),
            incognito = false,
        )
        assertEquals(3, successes.size)

        controller.onCandidate(candidate(password = "wrong"))
        controller.onFormState(
            formState(hasError = true),
            incognito = false,
        )
        controller.onFormState(
            formState(
                hasPasswordForm = false,
                url = "https://example.com/home",
            ),
            incognito = false,
        )
        assertEquals(3, successes.size)
    }

    @Test
    fun changedPasswordOffersUpdateAndNeverSticksPerSite() {
        vault.saveLogin("example.com", "alice", "old")
        controller.onCandidate(candidate(password = "new"))
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        assertEquals(true, controller.box("tab1")?.update)

        controller.neverSave("tab1")
        assertTrue(vault.isNeverSave("example.com"))
        controller.onCandidate(candidate(password = "newer"))
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        assertNull(controller.box("tab1"))
    }

    @Test
    fun incognitoNeverIsMemoryOnly() {
        controller.onCandidate(candidate(incognito = true))
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = true,
        )
        assertNotNull(controller.box("tab1"))
        controller.neverSave("tab1")
        assertFalse(vault.isNeverSave("example.com"))

        controller.onCandidate(candidate(incognito = true))
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = true,
        )
        assertNull(controller.box("tab1"))
    }

    @Test
    fun boxSurvivesAgentStopAndGateReattachesToSameBox() {
        vault.saveLogin("example.com", "alice", "pw")
        controller.onFormState(formState(), incognito = false)
        val manualBox = controller.box("tab1")
        assertEquals(PasswordBoxKind.FILL, manualBox?.kind)

        val waitingBox = controller.showLoginBox(
            tabId = "tab1",
            host = "example.com",
            usernames = listOf("alice"),
            warning = null,
            lookalike = false,
            incognito = false,
        )
        assertTrue(waitingBox.agentWaiting)
        assertEquals(PasswordBoxKind.LOGIN, waitingBox.kind)

        controller.agentStopped()
        val stoppedBox = controller.box("tab1")
        assertNotNull(stoppedBox)
        assertFalse(stoppedBox!!.agentWaiting)

        val reattached = controller.showLoginBox(
            tabId = "tab1",
            host = "example.com",
            usernames = listOf("alice"),
            warning = null,
            lookalike = false,
            incognito = false,
        )
        assertTrue(reattached.agentWaiting)
        assertEquals("tab1", reattached.tabId)
    }

    @Test
    fun settingsOffRemovesFillAndSaveBoxes() {
        vault.saveLogin("example.com", "alice", "pw")
        controller.onFormState(formState(), incognito = false)
        assertNotNull(controller.box("tab1"))
        settings = BrowserSettings(passwordAutofill = false)
        controller.settingsChanged(settings)
        assertNull(controller.box("tab1"))

        settings = BrowserSettings()
        controller.onCandidate(candidate(username = "bob"))
        controller.onFormState(
            formState(hasPasswordForm = false, url = "https://example.com/home"),
            incognito = false,
        )
        assertEquals(PasswordBoxKind.SAVE, controller.box("tab1")?.kind)
        settings = BrowserSettings(offerToSavePasswords = false)
        controller.settingsChanged(settings)
        assertNull(controller.box("tab1"))
    }

    @Test
    fun pageMessagesRequireTokenAndParseFields() {
        val formJson = """
            {"k":"form","token":"tok","doc":"d1",
             "url":"https://example.com/login","hasPassword":true,
             "error":false,"focused":"#pw",
             "fields":[{"selector":"#pw","type":"password",
               "autocomplete":"current-password","label":"Password",
               "hidden":false,"formKey":"#form","order":0}]}
        """.trimIndent()
        val form = PasswordPageMessages.parse(formJson, "tok")
        assertTrue(form is PasswordPageMessage.Form)
        assertEquals(
            "#pw",
            (form as PasswordPageMessage.Form).fields.single().selector,
        )
        assertEquals("#pw", form.focusedSelector)
        assertNull(PasswordPageMessages.parse(formJson, "wrong"))

        val submitJson = """
            {"k":"submit","token":"tok","doc":"d1",
             "url":"https://example.com/login","username":" alice ",
             "password":"secret","formKind":"login"}
        """.trimIndent()
        val submit = PasswordPageMessages.parse(submitJson, "tok")
        assertTrue(submit is PasswordPageMessage.Submit)
        assertEquals("alice", (submit as PasswordPageMessage.Submit).username)
        assertFalse(submit.toString().contains("secret"))
    }
}
