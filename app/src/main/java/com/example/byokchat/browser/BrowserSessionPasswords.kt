package com.example.byokchat.browser

import com.example.byokchat.data.BrowserLogin
import com.example.byokchat.data.isLookalikeHost
import com.example.byokchat.tools.LoginFieldInfo
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI


internal fun BrowserSession.onPasswordPageMessage(
    tabId: String,
    raw: String,
    token: String,
    scheme: String,
    host: String,
    port: Int,
) {
    val tab = tabsMap[tabId] ?: return
    if (!scheme.equals("https", ignoreCase = true)) return
    val cleanHost = host.trim().lowercase().trimEnd('.')
    if (cleanHost.isBlank()) return
    val originHost = if (port == -1 || port == 443) {
        cleanHost
    } else {
        "$cleanHost:$port"
    }
    val message = PasswordPageMessages.parse(raw, token) ?: return
    if (AutofillPolicy.httpsOriginHost(message.url) != originHost) return
    when (message) {
        is PasswordPageMessage.Form -> passwordController.onFormState(
            PasswordFormState(
                tabId = tabId,
                host = originHost,
                url = message.url,
                documentId = message.documentId,
                fields = message.fields,
                hasPasswordForm = message.hasPasswordForm,
                hasError = message.hasError,
                focusedSelector = message.focusedSelector,
            ),
            incognito = tab.mode == TabMode.INCOGNITO,
        )
        is PasswordPageMessage.Submit -> passwordController.onCandidate(
            PasswordCandidate(
                tabId = tabId,
                host = originHost,
                username = message.username,
                password = message.password,
                formKind = message.formKind,
                url = message.url,
                documentId = message.documentId,
                incognito = tab.mode == TabMode.INCOGNITO,
            ),
        )
    }
}

internal fun BrowserSession.onPasswordPageMessage(
    tab: TabState,
    raw: String,
    token: String,
    scheme: String,
    host: String,
    port: Int,
) {
    onPasswordPageMessage(tab.id, raw, token, scheme, host, port)
}

internal suspend fun BrowserSession.detectLogin(
    tab: TabState,
    entries: List<RefEntry>,
    url: String,
    loginFields: List<LoginFieldInfo> = emptyList(),
) {
    val locked = entries.firstOrNull {
        it.element.isLocked || it.element.isPassword
    }
    if (locked == null) {
        if (loginGate != null) {
            loginGate?.complete(LoginResolution.Skipped)
            loginGate = null
            passwordController.agentStopped()
            passwordController.removeLoginBox(tab.id)
        }
        return
    }
    val host = hostOf(url)
    if (host.isBlank()) return
    val formKind = locked.element.sensitiveKind ?: "password"
    val key = loginResolvedKey(url, formKind)
    if (key in loginResolvedKeys) return
    val originHost = AutofillPolicy.httpsOriginHost(url)
    val accounts = originHost?.let { vault.getLogins(it) }
        ?: vault.getLogins(host)
    val fields = autofillFields(entries, loginFields)
    val decision = accounts.firstOrNull()?.let {
        AutofillPolicy.decide(url, it.host, fields)
    }
    val warning = when (decision) {
        is AutofillPolicy.Decision.Ask -> decision.reason
        AutofillPolicy.Decision.NoForm ->
            "No sign-in password field was found on this page, " +
                "so the saved login was not filled."
        else -> null
    }
    val agentRunning = _ownership.value == BrowserOwnership.AgentDriving &&
        _taskBrief.value != null
    if (agentRunning && hasSitePermissionProfile(host) && accounts.size == 1 &&
        browserSettings().passwordAutofill &&
        decision is AutofillPolicy.Decision.Fill
    ) {
        val login = accounts.single()
        if (fillLoginHarness(tab, login, decision)) {
            passwordController.removeBox(tab.id)
            loginResolvedKeys += key
            auditLog.log(
                sessionId, "vault_fill",
                mapOf(
                    "host" to (originHost ?: host),
                    "username" to maskUsername(login.username),
                ),
            )
            return
        }
    }
    if (!agentRunning) return
    passwordController.showLoginBox(
        tabId = tab.id,
        host = originHost ?: host,
        usernames = accounts.map { it.username },
        warning = warning,
        lookalike = isLookalikeHost(
            host,
            sitePermissionProfiles().map { it.host }.toSet(),
        ),
        incognito = tab.mode == TabMode.INCOGNITO,
    )
    if (loginGate == null) {
        loginGate = CompletableDeferred()
    }
}

internal fun BrowserSession.autofillFields(
    entries: List<RefEntry>,
    loginFields: List<LoginFieldInfo>,
): List<AutofillFieldInfo> =
    if (loginFields.isNotEmpty()) {
        loginFields.map {
            AutofillFieldInfo(
                selector = it.selector, type = it.type,
                autocomplete = it.autocomplete, label = it.label,
                hidden = it.hidden, formKey = it.formKey, order = it.order,
            )
        }
    } else {
        entries.mapIndexedNotNull { index, entry ->
            val el = entry.element
            when {
                el.isPassword || el.sensitiveKind == "password" ->
                    AutofillFieldInfo(el.selector, "password", order = index)
                el.type == "email" ->
                    AutofillFieldInfo(el.selector, "email", order = index)
                else -> null
            }
        }
    }

internal suspend fun BrowserSession.fillLoginHarness(
    tab: TabState,
    login: BrowserLogin,
    decision: AutofillPolicy.Decision.Fill,
): Boolean {
    val driver = driverFor(tab)
    return try {
        if (decision.usernameSelector != null) {
            driver.fillSavedLoginField(
                decision.usernameSelector, login.username,
            )
        }
        driver.fillSavedLoginField(decision.passwordSelector, login.password)
        passwordController.noteHarnessFill(
            tab.id, login.host, login.username, login.password,
        )
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }
}

internal suspend fun BrowserSession.awaitLoginGateIfNeeded(): Boolean {
    val gate = loginGate ?: return true
    if (gate.isCompleted) return true
    val done = awaitingUser {
        withTimeoutOrNull(approvalTimeoutMs) { gate.await() }
    }
    if (done == null) {
        if (loginGate == gate) loginGate = null
        passwordController.agentStopped()
        _loginManualTyping.value = false
        auditLog.log(sessionId, "login_gate_timeout", emptyMap())
        return false
    }
    return true
}

internal fun BrowserSession.loginTimeoutMessage(): String =
    "The agent waited ${approvalTimeoutMs / 60000} minutes for the sign-in to be " +
        "finished and stopped waiting, so this step was not done. Ask the user to " +
        "sign in, then try again."

internal fun BrowserSession.completeLoginGate(
    resolution: LoginResolution,
    url: String? = null,
    tabId: String? = agentTab()?.id,
) {
    loginGate?.complete(resolution)
    loginGate = null
    _loginManualTyping.value = false
    if (url != null) {
        val kind = agentTab()?.lastEntries
            ?.firstOrNull { it.element.isLocked || it.element.isPassword }
            ?.element?.sensitiveKind ?: "password"
        loginResolvedKeys += loginResolvedKey(url, kind)
    }
    if (tabId != null) passwordController.removeBox(tabId)
}

internal fun BrowserSession.loginResolvedKey(url: String, kind: String): String {
    val path = try {
        URI(url).path?.ifBlank { "/" } ?: "/"
    } catch (e: Exception) {
        "/"
    }
    return "${hostOf(url)}|$path|$kind"
}

fun BrowserSession.beginManualLogin() {
    if (passwordController.agentWaitingBox() == null) return
    _loginManualTyping.value = true
    takeoverActive = true
    if (takeoverPause == null) {
        takeoverPause = TakeoverPause(
            browserOwnerRunKey ?: lastAgentRunKey,
            manualLogin = true,
            tabId = agentTab()?.id,
            agentName = _liveBrowserTask.value?.agentName,
        )
    }
    _ownership.value = BrowserOwnership.UserDriving
    syncAgentWebSessionTouchLock()
    auditLog.log(sessionId, "login_manual_typing", emptyMap())
}

suspend fun BrowserSession.fillPasswordBox(tabId: String, username: String): String? {
    val box = passwordController.box(tabId)
        ?: return "This password box is no longer open."
    val tab = tabsMap[tabId] ?: return "This tab is no longer open."
    if (!browserSettings().passwordAutofill) {
        return "Autofill is off in Privacy and security."
    }
    val login = vault.getLogin(box.host, username)
        ?: return "No saved login for ${box.host}."
    if (AutofillPolicy.httpsOriginHost(tab.url) != box.host) {
        return "This page is not on the exact HTTPS origin " +
            "the login was saved for, so it was not filled."
    }
    val fields = passwordController.formFields(tabId).ifEmpty {
        autofillFields(tab.lastEntries, tab.lastLoginFields)
    }
    val decision = AutofillPolicy.decide(tab.url, login.host, fields)
    when (decision) {
        is AutofillPolicy.Decision.Ask -> return decision.reason
        AutofillPolicy.Decision.NoForm ->
            return "No sign-in password field was found on this page, " +
                "so the saved login was not filled."
        is AutofillPolicy.Decision.Fill -> {
            if (!fillLoginHarness(tab, login, decision)) {
                return "Could not fill the sign-in form on this page."
            }
        }
    }
    auditLog.log(
        sessionId, "vault_fill",
        mapOf(
            "host" to box.host,
            "username" to maskUsername(login.username),
        ),
    )
    if (box.agentWaiting) {
        completeLoginGate(LoginResolution.Filled, tab.url, tabId)
        val pause = takeoverPause
        if (pause != null && !pause.manualLogin) {
            return null
        }
        if (pause?.manualLogin == true) takeoverPause = null
        if (_ownership.value == BrowserOwnership.UserDriving &&
            _taskBrief.value != null && takeoverPause == null
        ) {
            takeoverActive = false
            _ownership.value = BrowserOwnership.AgentDriving
            syncAgentWebSessionTouchLock()
        }
        if (agentTab()?.id == tabId) scanCurrentTab(null)
    } else {
        passwordController.removeBox(tabId)
    }
    return null
}

fun BrowserSession.savePasswordBox(tabId: String, chosenUsername: String?) {
    val box = passwordController.box(tabId) ?: return
    val candidate = passwordController.consumeSaveCandidate(
        tabId, chosenUsername,
    ) ?: return
    vault.saveLogin(candidate.host, candidate.username, candidate.password)
    auditLog.log(
        sessionId, "vault_save",
        mapOf(
            "host" to candidate.host,
            "username" to maskUsername(candidate.username),
        ),
    )
    if (box.agentWaiting) {
        completeLoginGate(LoginResolution.Manual, tabsMap[tabId]?.url, tabId)
        restoreAgentDrivingAfterBox()
    }
}

fun BrowserSession.neverSavePasswordBox(tabId: String) {
    val box = passwordController.box(tabId) ?: return
    passwordController.neverSave(tabId)
    if (box.agentWaiting) {
        completeLoginGate(LoginResolution.Manual, tabsMap[tabId]?.url, tabId)
        restoreAgentDrivingAfterBox()
    }
}

fun BrowserSession.dismissPasswordBox(tabId: String) {
    val box = passwordController.box(tabId) ?: return
    if (box.agentWaiting) {
        passwordController.removeBox(tabId)
        completeLoginGate(LoginResolution.Manual, tabsMap[tabId]?.url, tabId)
        restoreAgentDrivingAfterBox()
    } else {
        passwordController.dismissBox(tabId)
    }
}

internal fun BrowserSession.restoreAgentDrivingAfterBox() {
    if (takeoverPause?.manualLogin == true) takeoverPause = null
    if (_ownership.value == BrowserOwnership.UserDriving &&
        _taskBrief.value != null && takeoverPause == null
    ) {
        takeoverActive = false
        _ownership.value = BrowserOwnership.AgentDriving
        syncAgentWebSessionTouchLock()
    }
}

suspend fun BrowserSession.resolveLogin(resolution: LoginResolution): BrowserSnapshot {
    val tab = agentTab()
    completeLoginGate(resolution, tab?.url, tab?.id)
    val pause = takeoverPause
    if (pause != null && !pause.manualLogin) {
        return errorSnapshot(
            "The user is driving the browser, so the page was not read. " +
                "Hand back to let the agent continue.",
        )
    }
    auditLog.log(
        sessionId, "login_resolved",
        mapOf("resolution" to resolution.name),
    )
    restoreAgentDrivingAfterBox()
    return scanCurrentTab(null)
}
