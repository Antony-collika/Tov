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
        if (!settings().offerToSavePasswords) return
        if (isNeverSave(candidate.host, candidate.incognito)) return
        if (isHarnessFill(candidate)) return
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
            awaitingCandidates.clear()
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

    private val SCRIPT = """
        (function(){
          if (location.protocol !== 'https:') return;
          if (window.__tovPasswordCapture) return;
          try {
            Object.defineProperty(window, '__tovPasswordCapture', {value:true});
          } catch (e) { window.__tovPasswordCapture = true; }
          var token = '__TOKEN__';
          var captureSubmit = __CAPTURE_SUBMIT__;
          var docId = Math.random().toString(36).slice(2) + Date.now().toString(36);
          var lastSignature = '';
          var lastHasPassword = false;
          var lastCandidate = '';
          var lastCandidateAt = 0;
          var timer = null;
          function post(data) {
            try {
              data.token = token;
              data.doc = docId;
              data.url = location.href;
              window.tovPasswords.postMessage(JSON.stringify(data));
            } catch (e) {}
          }
          function escapeId(id) {
            if (window.CSS && CSS.escape) return CSS.escape(id);
            return id.replace(/[^a-zA-Z0-9_-]/g, function(ch) {
              return '\\' + ch;
            });
          }
          function selector(el) {
            if (el.id) return '#' + escapeId(el.id);
            var parts = [];
            var node = el;
            while (node && node.nodeType === 1 && node !== document.body) {
              var part = node.tagName.toLowerCase();
              var parent = node.parentElement;
              if (parent) {
                var same = [];
                for (var i = 0; i < parent.children.length; i++) {
                  if (parent.children[i].tagName === node.tagName) {
                    same.push(parent.children[i]);
                  }
                }
                if (same.length > 1) {
                  part += ':nth-of-type(' + (same.indexOf(node) + 1) + ')';
                }
              }
              parts.unshift(part);
              node = parent;
            }
            return parts.join(' > ');
          }
          function visible(el) {
            if (!el) return false;
            var style = window.getComputedStyle(el);
            if (style.display === 'none' || style.visibility === 'hidden') {
              return false;
            }
            var rect = el.getBoundingClientRect();
            return rect.width > 0 && rect.height > 0;
          }
          function labelOf(el) {
            var text = '';
            if (el.id) {
              var label = document.querySelector(
                'label[for="' + escapeId(el.id) + '"]'
              );
              if (label) text = label.textContent || '';
            }
            if (!text) text = el.getAttribute('aria-label') || '';
            if (!text) text = el.getAttribute('placeholder') || '';
            return text.trim().slice(0, 120);
          }
          function passwordInputs(scope) {
            var all = scope.querySelectorAll('input[type="password"]');
            var result = [];
            for (var i = 0; i < all.length; i++) {
              if (visible(all[i]) && !all[i].disabled) result.push(all[i]);
            }
            return result;
          }
          function hasError() {
            var nodes = document.querySelectorAll(
              '[role="alert"], [aria-invalid="true"]'
            );
            for (var i = 0; i < nodes.length; i++) {
              if (visible(nodes[i]) &&
                  (nodes[i].textContent || '').trim().length > 0) {
                return true;
              }
              if (nodes[i].getAttribute('aria-invalid') === 'true' &&
                  visible(nodes[i])) {
                return true;
              }
            }
            return false;
          }
          function scan() {
            if (!document.querySelector('input[type="password"]') &&
                !lastHasPassword) {
              if (lastSignature !== 'none') {
                lastSignature = 'none';
                post({
                  k: 'form', fields: [], hasPassword: false, error: false,
                  focused: null
                });
              }
              return;
            }
            var inputs = document.querySelectorAll('input');
            var fields = [];
            var hasPassword = false;
            for (var i = 0; i < inputs.length; i++) {
              var el = inputs[i];
              var type = (el.getAttribute('type') || 'text').toLowerCase();
              if (['hidden','button','submit','checkbox','radio','file',
                   'image','reset'].indexOf(type) >= 0) {
                continue;
              }
              var isPassword = type === 'password';
              var shown = visible(el);
              if (isPassword && shown) hasPassword = true;
              fields.push({
                selector: selector(el),
                type: type,
                autocomplete: el.getAttribute('autocomplete') || '',
                label: labelOf(el),
                hidden: !shown,
                formKey: el.form ? selector(el.form) : '',
                order: fields.length
              });
            }
            lastHasPassword = hasPassword;
            var error = hasError();
            var active = document.activeElement;
            var focused = (active && active.tagName === 'INPUT')
              ? selector(active) : null;
            var signature = JSON.stringify([fields, hasPassword, error,
              focused, location.href]);
            if (signature === lastSignature) return;
            lastSignature = signature;
            post({
              k: 'form',
              fields: fields,
              hasPassword: hasPassword,
              error: error,
              focused: focused
            });
          }
          function scheduleScan() {
            if (timer) clearTimeout(timer);
            timer = setTimeout(scan, 150);
          }
          function autocompleteTokens(el) {
            return (el.getAttribute('autocomplete') || '').toLowerCase()
              .split(/\s+/);
          }
          function usernameValue(scope, firstPassword) {
            var inputs = scope.querySelectorAll('input');
            var fallback = '';
            for (var i = 0; i < inputs.length; i++) {
              var el = inputs[i];
              var type = (el.getAttribute('type') || 'text').toLowerCase();
              if (type === 'password' || !visible(el)) continue;
              var tokens = autocompleteTokens(el);
              var value = (el.value || '').trim();
              if (!value) continue;
              if (tokens.indexOf('username') >= 0 ||
                  tokens.indexOf('email') >= 0 || type === 'email') {
                return value;
              }
              if (!fallback &&
                  ['text','tel','search'].indexOf(type) >= 0 &&
                  (!firstPassword ||
                   (el.compareDocumentPosition(firstPassword) &
                    Node.DOCUMENT_POSITION_FOLLOWING))) {
                fallback = value;
              }
            }
            return fallback;
          }
          function capture(scope) {
            if (!scope || !scope.querySelectorAll) scope = document;
            var passwords = passwordInputs(scope);
            if (!passwords.length && scope !== document) {
              passwords = passwordInputs(document);
              scope = document;
            }
            if (!passwords.length) return;
            var newPasswords = [];
            var currentPasswords = [];
            for (var i = 0; i < passwords.length; i++) {
              if (autocompleteTokens(passwords[i]).indexOf('new-password') >= 0) {
                newPasswords.push(passwords[i]);
              } else {
                currentPasswords.push(passwords[i]);
              }
            }
            var password = '';
            var formKind = 'login';
            if (newPasswords.length) {
              for (var j = newPasswords.length - 1; j >= 0; j--) {
                if (newPasswords[j].value) {
                  password = newPasswords[j].value;
                  break;
                }
              }
              formKind = currentPasswords.length ? 'change' : 'create';
            } else if (currentPasswords.length) {
              password = currentPasswords[0].value || '';
            }
            if (!password) return;
            var username = usernameValue(scope, passwords[0]);
            if (!username && scope !== document) {
              username = usernameValue(document, passwords[0]);
            }
            var key = username + '\n' + password + '\n' + formKind;
            var now = Date.now();
            if (key === lastCandidate && now - lastCandidateAt < 1500) return;
            lastCandidate = key;
            lastCandidateAt = now;
            post({
              k: 'submit',
              username: username,
              password: password,
              formKind: formKind
            });
          }
          if (captureSubmit) document.addEventListener('submit', function(event) {
            capture(event.target);
          }, true);
          if (captureSubmit) document.addEventListener('click', function(event) {
            var target = event.target;
            if (!target || !target.closest) return;
            var button = target.closest(
              'button, input[type="submit"], input[type="image"]'
            );
            if (!button) return;
            var type = (button.getAttribute('type') || '').toLowerCase();
            var form = button.form || button.closest('form');
            if (button.tagName === 'INPUT' || type === 'submit' ||
                (!type && form)) {
              capture(form || document);
            }
          }, true);
          if (captureSubmit) document.addEventListener('keydown', function(event) {
            if (event.key !== 'Enter') return;
            var target = event.target;
            if (target && target.tagName === 'INPUT' &&
                (target.getAttribute('type') || '').toLowerCase() ===
                  'password') {
              capture(target.form || document);
            }
          }, true);
          document.addEventListener('focusin', scheduleScan, true);
          document.addEventListener('focusout', scheduleScan, true);
          window.addEventListener('popstate', scheduleScan);
          window.addEventListener('hashchange', scheduleScan);
          if (window.MutationObserver && document.documentElement) {
            new MutationObserver(scheduleScan).observe(
              document.documentElement,
              {childList:true, subtree:true, attributes:true,
               attributeFilter:['type','autocomplete',
                 'aria-invalid','hidden']}
            );
          }
          if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', scan);
          } else {
            scan();
          }
          window.addEventListener('load', scan);
        })();
    """.trimIndent()
}
