package com.example.byokchat.browser

import com.example.byokchat.data.BrowserLogin
import com.example.byokchat.data.BrowserVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

enum class PasswordBoxKind { FILL, LOGIN, SAVE }

data class PasswordBox(
    val tabId: String,
    val host: String,
    val kind: PasswordBoxKind,
    val usernames: List<String> = emptyList(),
    val warning: String? = null,
    val lookalike: Boolean = false,
    val agentWaiting: Boolean = false,
    val fillAvailable: Boolean = false,
    val update: Boolean = false,
    val saveUsername: String? = null,
    val incognito: Boolean = false,
) {
    val hasVaultLogin: Boolean get() = usernames.isNotEmpty()
}

data class PasswordFormState(
    val tabId: String,
    val host: String,
    val url: String,
    val documentId: String,
    val fields: List<AutofillFieldInfo>,
    val hasPasswordForm: Boolean,
    val hasError: Boolean,
    val focusedSelector: String? = null,
)

class PasswordCandidate(
    val tabId: String,
    val host: String,
    val username: String,
    val password: String,
    val formKind: String,
    val url: String,
    val documentId: String,
    val incognito: Boolean,
    val createdAt: Long = System.currentTimeMillis(),
) {
    override fun toString(): String =
        "PasswordCandidate(host=$host, username=***, password=***)"
}

enum class SaveOfferDecision { SILENT, SAVE, UPDATE }

object PasswordSavePolicy {
    fun decide(
        username: String,
        password: String,
        existing: List<BrowserLogin>,
        neverSave: Boolean,
        offerEnabled: Boolean,
        harnessFilled: Boolean,
    ): SaveOfferDecision {
        if (!offerEnabled || neverSave || harnessFilled || password.isEmpty()) {
            return SaveOfferDecision.SILENT
        }
        val sameAccount = existing.firstOrNull { it.username == username }
        if (sameAccount != null) {
            return if (sameAccount.password == password) {
                SaveOfferDecision.SILENT
            } else {
                SaveOfferDecision.UPDATE
            }
        }
        if (username.isBlank() && existing.isNotEmpty()) {
            return if (existing.any { it.password == password }) {
                SaveOfferDecision.SILENT
            } else {
                SaveOfferDecision.UPDATE
            }
        }
        return SaveOfferDecision.SAVE
    }
}

class PasswordBoxController(
    private val vault: BrowserVault,
    private val settings: () -> BrowserSettings,
) {
    private val boxes = linkedMapOf<String, PasswordBox>()
    private val formStates = mutableMapOf<String, PasswordFormState>()
    private val awaitingCandidates = mutableMapOf<String, PasswordCandidate>()
    private val saveCandidates = mutableMapOf<String, PasswordCandidate>()
    private val dismissedKeys = mutableMapOf<String, String>()
    private val harnessFills = mutableMapOf<String, PasswordCandidate>()
    private val incognitoNeverHosts = mutableSetOf<String>()

    private val _boxes = MutableStateFlow<Map<String, PasswordBox>>(emptyMap())
    val boxesFlow: StateFlow<Map<String, PasswordBox>> = _boxes.asStateFlow()

    var onLoginSuccess: ((String, String, Boolean) -> Unit)? = null

    @Synchronized
    fun box(tabId: String): PasswordBox? = boxes[tabId]

    @Synchronized
    fun agentWaitingBox(): PasswordBox? =
        boxes.values.firstOrNull { it.agentWaiting }

    @Synchronized
    fun hasBoxOrPending(tabId: String): Boolean =
        tabId in boxes || tabId in awaitingCandidates || tabId in saveCandidates

    @Synchronized
    fun formFields(tabId: String): List<AutofillFieldInfo> =
        formStates[tabId]?.fields.orEmpty()

    @Synchronized
    fun onFormState(state: PasswordFormState, incognito: Boolean) {
        formStates[state.tabId] = state
        val awaiting = awaitingCandidates[state.tabId]
            ?.takeIf { !isExpired(it) }
        if (awaitingCandidates[state.tabId] != null && awaiting == null) {
            awaitingCandidates.remove(state.tabId)
        }
        if (awaiting != null && awaiting.host == state.host) {
            when {
                !state.hasPasswordForm -> {
                    awaitingCandidates.remove(state.tabId)
                    offerSave(awaiting)
                    notifyLoginSuccess(awaiting)
                    return
                }
                state.documentId != awaiting.documentId || state.hasError -> {
                    awaitingCandidates.remove(state.tabId)
                    dismissedKeys[state.tabId] = dismissKey(state)
                    return
                }
                else -> return
            }
        }
        if (!state.hasPasswordForm) {
            val existing = boxes[state.tabId]
            if (existing != null && existing.kind == PasswordBoxKind.FILL &&
                !existing.agentWaiting
            ) {
                boxes.remove(state.tabId)
                publish()
            }
            return
        }
        maybeShowFill(state, incognito)
    }

    @Synchronized
    fun onCandidate(candidate: PasswordCandidate) {
        awaitingCandidates[candidate.tabId] = candidate
    }

    @Synchronized
    fun onPageFinished(tabId: String, url: String) {
        val awaiting = awaitingCandidates[tabId] ?: return
        if (isExpired(awaiting)) {
            awaitingCandidates.remove(tabId)
            return
        }
        val originHost = AutofillPolicy.httpsOriginHost(url)
        if (originHost != awaiting.host) {
            awaitingCandidates.remove(tabId)
            offerSave(awaiting)
            notifyLoginSuccess(awaiting)
        }
    }

    @Synchronized
    fun onNavigationStarted(tabId: String, url: String) {
        if (AutofillPolicy.httpsOriginHost(url) != null) return
        val existing = boxes[tabId]
        if (existing != null && existing.kind == PasswordBoxKind.FILL &&
            !existing.agentWaiting
        ) {
            boxes.remove(tabId)
            publish()
        }
    }

    @Synchronized
    fun showLoginBox(
        tabId: String,
        host: String,
        usernames: List<String>,
        warning: String?,
        lookalike: Boolean,
        incognito: Boolean,
    ): PasswordBox {
        val existing = boxes[tabId]
        val box = when {
            existing != null && existing.kind == PasswordBoxKind.SAVE &&
                existing.host == host ->
                existing.copy(agentWaiting = true)
            existing != null && existing.host == host ->
                existing.copy(
                    kind = PasswordBoxKind.LOGIN,
                    usernames = usernames,
                    warning = warning,
                    lookalike = lookalike,
                    agentWaiting = true,
                    fillAvailable = warning == null &&
                        usernames.isNotEmpty() &&
                        settings().passwordAutofill,
                    incognito = incognito,
                )
            else -> PasswordBox(
                tabId = tabId,
                host = host,
                kind = PasswordBoxKind.LOGIN,
                usernames = usernames,
                warning = warning,
                lookalike = lookalike,
                agentWaiting = true,
                fillAvailable = warning == null &&
                    usernames.isNotEmpty() &&
                    settings().passwordAutofill,
                incognito = incognito,
            )
        }
        boxes[tabId] = box
        publish()
        return box
    }

    @Synchronized
    fun agentStopped() {
        var changed = false
        for ((tabId, box) in boxes.toMap()) {
            if (box.agentWaiting) {
                boxes[tabId] = box.copy(agentWaiting = false)
                changed = true
            }
        }
        if (changed) publish()
    }

    @Synchronized
    fun dismissBox(tabId: String) {
        val box = boxes[tabId] ?: return
        if (box.agentWaiting) return
        formStates[tabId]?.let { dismissedKeys[tabId] = dismissKey(it) }
        boxes.remove(tabId)
        saveCandidates.remove(tabId)
        publish()
    }

    @Synchronized
    fun removeLoginBox(tabId: String) {
        val existing = boxes[tabId]
        if (existing != null && existing.kind != PasswordBoxKind.SAVE) {
            boxes.remove(tabId)
            publish()
        }
    }

    @Synchronized
    fun removeBox(tabId: String) {
        boxes.remove(tabId)
        saveCandidates.remove(tabId)
        publish()
    }

    @Synchronized
    fun removeTab(tabId: String) {
        boxes.remove(tabId)
        formStates.remove(tabId)
        awaitingCandidates.remove(tabId)
        saveCandidates.remove(tabId)
        dismissedKeys.remove(tabId)
        harnessFills.remove(tabId)
        publish()
    }

    @Synchronized
    fun consumeSaveCandidate(
        tabId: String,
        chosenUsername: String?,
    ): PasswordCandidate? {
        val candidate = saveCandidates.remove(tabId) ?: return null
        boxes.remove(tabId)
        publish()
        val username = chosenUsername ?: candidate.username
        return PasswordCandidate(
            tabId = candidate.tabId,
            host = candidate.host,
            username = username,
            password = candidate.password,
            formKind = candidate.formKind,
            url = candidate.url,
            documentId = candidate.documentId,
            incognito = candidate.incognito,
        )
    }

    @Synchronized
    fun neverSave(tabId: String) {
        val box = boxes[tabId] ?: return
        if (box.incognito) {
            incognitoNeverHosts += box.host
        } else {
            vault.setNeverSave(box.host, true)
        }
        boxes.remove(tabId)
        saveCandidates.remove(tabId)
        awaitingCandidates.remove(tabId)
        publish()
    }

    @Synchronized
    fun noteHarnessFill(
        tabId: String,
        host: String,
        username: String,
        password: String,
    ) {
        harnessFills[tabId] = PasswordCandidate(
            tabId = tabId,
            host = host,
            username = username,
            password = password,
            formKind = "login",
            url = "",
            documentId = "",
            incognito = false,
        )
    }

    @Synchronized
    fun settingsChanged(updated: BrowserSettings) {
        if (!updated.offerToSavePasswords) {
            saveCandidates.clear()
            boxes.entries.removeAll { it.value.kind == PasswordBoxKind.SAVE }
        }
        if (!updated.passwordAutofill) {
            boxes.entries.removeAll {
                it.value.kind == PasswordBoxKind.FILL && !it.value.agentWaiting
            }
            for ((tabId, box) in boxes.toMap()) {
                if (box.fillAvailable) {
                    boxes[tabId] = box.copy(fillAvailable = false)
                }
            }
        }
        publish()
    }

    private fun maybeShowFill(state: PasswordFormState, incognito: Boolean) {
        if (!settings().passwordAutofill) return
        val existing = boxes[state.tabId]
        if (existing?.kind == PasswordBoxKind.SAVE) return
        val accounts = vault.getLogins(state.host)
        if (accounts.isEmpty()) return
        val decision = AutofillPolicy.decide(state.url, state.host, state.fields)
        if (decision !is AutofillPolicy.Decision.Fill) return
        if (!isCredentialFocused(state, decision)) {
            if (existing != null && existing.kind == PasswordBoxKind.FILL &&
                !existing.agentWaiting
            ) {
                boxes.remove(state.tabId)
                publish()
            }
            return
        }
        if (existing != null && existing.host == state.host &&
            existing.fillAvailable
        ) {
            return
        }
        if (dismissedKeys[state.tabId] == dismissKey(state) &&
            existing?.agentWaiting != true
        ) {
            return
        }
        val usernames = accounts.map { it.username }
        boxes[state.tabId] = if (existing != null && existing.host == state.host) {
            existing.copy(
                usernames = usernames,
                fillAvailable = true,
                incognito = incognito,
            )
        } else {
            PasswordBox(
                tabId = state.tabId,
                host = state.host,
                kind = PasswordBoxKind.FILL,
                usernames = usernames,
                fillAvailable = true,
                incognito = incognito,
            )
        }
        publish()
    }

    private fun isCredentialFocused(
        state: PasswordFormState,
        decision: AutofillPolicy.Decision.Fill,
    ): Boolean {
        val focused = state.focusedSelector ?: return false
        if (focused == decision.passwordSelector) return true
        if (focused == decision.usernameSelector) return true
        if (decision.usernameSelector != null) return false
        val password = state.fields.firstOrNull {
            it.selector == decision.passwordSelector
        } ?: return false
        val field = state.fields.firstOrNull { it.selector == focused }
            ?: return false
        return !field.hidden &&
            field.type.lowercase() in setOf("", "text", "email", "tel", "search") &&
            field.order < password.order &&
            (field.formKey.isBlank() || password.formKey.isBlank() ||
                field.formKey == password.formKey)
    }

    private fun notifyLoginSuccess(candidate: PasswordCandidate) {
        if (candidate.formKind != "login") {
            return
        }
        onLoginSuccess?.invoke(
            candidate.tabId, candidate.host, candidate.incognito,
        )
    }

    private fun offerSave(candidate: PasswordCandidate) {
        val existing = vault.getLogins(candidate.host)
        val decision = PasswordSavePolicy.decide(
            username = candidate.username,
            password = candidate.password,
            existing = existing,
            neverSave = isNeverSave(candidate.host, candidate.incognito),
            offerEnabled = settings().offerToSavePasswords,
            harnessFilled = isHarnessFill(candidate),
        )
        if (decision == SaveOfferDecision.SILENT) return
        saveCandidates[candidate.tabId] = candidate
        val saveUsername = when {
            candidate.username.isNotBlank() -> candidate.username
            existing.size == 1 -> existing.single().username
            else -> null
        }
        val agentWaiting = boxes[candidate.tabId]?.agentWaiting == true
        boxes[candidate.tabId] = PasswordBox(
            tabId = candidate.tabId,
            host = candidate.host,
            kind = PasswordBoxKind.SAVE,
            usernames = existing.map { it.username },
            agentWaiting = agentWaiting,
            update = decision == SaveOfferDecision.UPDATE,
            saveUsername = saveUsername,
            incognito = candidate.incognito,
        )
        publish()
    }

    private fun isNeverSave(host: String, incognito: Boolean): Boolean =
        if (incognito) host in incognitoNeverHosts else vault.isNeverSave(host)

    private fun isHarnessFill(candidate: PasswordCandidate): Boolean {
        val fill = harnessFills[candidate.tabId] ?: return false
        return fill.host == candidate.host &&
            fill.username == candidate.username &&
            fill.password == candidate.password
    }

    private fun dismissKey(state: PasswordFormState): String =
        "${state.host}|${state.documentId}"

    private fun isExpired(candidate: PasswordCandidate): Boolean =
        System.currentTimeMillis() - candidate.createdAt > CANDIDATE_TTL_MS

    private fun publish() {
        _boxes.value = boxes.toMap()
    }

    private companion object {
        const val CANDIDATE_TTL_MS: Long = 120_000L
    }
}

sealed interface PasswordPageMessage {
    val documentId: String
    val url: String

    data class Form(
        override val documentId: String,
        override val url: String,
        val fields: List<AutofillFieldInfo>,
        val hasPasswordForm: Boolean,
        val hasError: Boolean,
        val focusedSelector: String? = null,
    ) : PasswordPageMessage

    data class Submit(
        override val documentId: String,
        override val url: String,
        val username: String,
        val password: String,
        val formKind: String,
    ) : PasswordPageMessage {
        override fun toString(): String =
            "Submit(documentId=$documentId, url=$url, username=***, " +
                "password=***, formKind=$formKind)"
    }
}

object PasswordPageMessages {
    fun parse(raw: String, expectedToken: String): PasswordPageMessage? {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }
            .getOrNull() ?: return null
        if (root.string("token") != expectedToken) return null
        val documentId = root.string("doc") ?: return null
        val url = root.string("url") ?: return null
        return when (root.string("k")) {
            "form" -> PasswordPageMessage.Form(
                documentId = documentId,
                url = url,
                fields = parseFields(root["fields"] as? JsonArray),
                hasPasswordForm = root.boolean("hasPassword"),
                hasError = root.boolean("error"),
                focusedSelector = root.string("focused"),
            )
            "submit" -> {
                val password = root.string("password") ?: return null
                if (password.isEmpty()) return null
                PasswordPageMessage.Submit(
                    documentId = documentId,
                    url = url,
                    username = root.string("username").orEmpty().trim(),
                    password = password,
                    formKind = root.string("formKind") ?: "login",
                )
            }
            else -> null
        }
    }

    private fun parseFields(array: JsonArray?): List<AutofillFieldInfo> {
        if (array == null) return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val selector = obj.string("selector") ?: return@mapNotNull null
            AutofillFieldInfo(
                selector = selector,
                type = obj.string("type").orEmpty(),
                autocomplete = obj.string("autocomplete").orEmpty(),
                label = obj.string("label").orEmpty(),
                hidden = obj.boolean("hidden"),
                formKey = obj.string("formKey").orEmpty(),
                order = obj.int("order"),
            )
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.boolean(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun JsonObject.int(key: String): Int =
        (this[key] as? JsonPrimitive)?.intOrNull ?: 0
}

object PasswordCaptureScript {
    fun script(token: String, captureSubmit: Boolean = true): String =
        SCRIPT.replace("__TOKEN__", token)
            .replace("__CAPTURE_SUBMIT__", captureSubmit.toString())

        private val SCRIPT: String by lazy {
        JsAssets.load("js/password-capture.js").trimIndent()
    }
}
