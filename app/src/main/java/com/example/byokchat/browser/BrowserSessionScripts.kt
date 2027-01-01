package com.example.byokchat.browser

import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.ScriptCheckpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID


internal fun BrowserSession.earlyAutoRunRegistrations(
    mode: TabMode,
): List<AutoRunScripts.EarlyRegistration> {
    if (mode == TabMode.INCOGNITO) return emptyList()
    if (!PageConveniencePolicy.effective(browserSettings()).autoRunScripts) {
        return emptyList()
    }
    val scripts = scriptStore?.list().orEmpty()
        .filter {
            it.autoRun && it.enabled &&
                ScriptApproval.state(it, System.currentTimeMillis()) ==
                ScriptApprovalState.CURRENT &&
                it.autoRunTiming == AutoRunTiming.EARLY &&
                AutoRunScripts.blocker(it) == null &&
                (it.allSites || it.sites.any { site ->
                    siteProfileFor(site)
                        ?.level(SiteAction.SCRIPTS) !=
                        PermissionLevel.BLOCK
                })
        }
    if (scripts.isEmpty()) return emptyList()
    val scopeLevel = browserSettings().scriptScope
    val allowlist = adBlockAllowlist()
    val key = buildString {
        append(scopeLevel.name).append('|')
        append(allowlist.sorted().joinToString(",")).append('|')
        scripts.forEach { script ->
            append(script.id).append(':')
                .append(script.code.hashCode()).append(':')
                .append(script.sites.joinToString(",")).append(':')
                .append(script.allSites).append(';')
        }
    }
    if (key == autoRunCacheKey) return autoRunCache
    val registrations = scripts.flatMap { script ->
        val js = AutoRunScripts.runJs(
            script = script,
            adBlockAllowlist = allowlist,
            scopeLevel = scopeLevel,
            token = autoRunToken,
            trigger = "load",
            reportStarted = true,
        )
        AutoRunScripts.originVariants(script)
            .filter { (_, origin) ->
                autoRunCheckpoint(
                    AutoRunScripts.wrappedCode(script), origin,
                ) == null
            }
            .map { (originRules, _) ->
                AutoRunScripts.EarlyRegistration(script.id, js, originRules)
            }
    }
    autoRunCacheKey = key
    autoRunCache = registrations
    return registrations
}

fun BrowserSession.refreshAutoRunScripts(stopCurrentRuns: Boolean = false) {
    drivers.values.filterIsInstance<WebViewDriver>()
        .forEach { it.applyAutoRunScripts() }
    if (!stopCurrentRuns) return
    val scripts = scriptStore?.list().orEmpty()
    val eligible = scripts.filter {
        it.autoRun && it.enabled && AutoRunScripts.blocker(it) == null
    }.associateBy { it.id }
    val allowlist = adBlockAllowlist()
    for (tab in tabsMap.values) {
        if (tab.mode == TabMode.INCOGNITO) continue
        val page = tab.autoRunPage ?: continue
        val driver = drivers[tab.id] ?: continue
        val host = AddressInput.hostOf(tab.url)
        val toStop = tab.autoRunRanIds.filter { scriptId ->
            val script = eligible[scriptId]
            script == null ||
                (script.allSites && AdBlock.isAllowlisted(host, allowlist))
        }
        if (toStop.isEmpty()) continue
        scope.launch {
            toStop.forEach { scriptId ->
                runCatching {
                    driver.evaluateJs(
                        ScriptLifetime.stopGuardJs("autorun-$scriptId|$page"),
                        3_000,
                    )
                }
            }
        }
    }
}

internal fun BrowserSession.stopAllAutoRunRuns() {
    for (tab in tabsMap.values) {
        if (tab.mode == TabMode.INCOGNITO) continue
        val page = tab.autoRunPage ?: continue
        val driver = drivers[tab.id] ?: continue
        val ids = tab.autoRunRanIds.toList()
        if (ids.isEmpty()) continue
        scope.launch {
            ids.forEach { scriptId ->
                runCatching {
                    driver.evaluateJs(
                        ScriptLifetime.stopGuardJs("autorun-$scriptId|$page"),
                        3_000,
                    )
                }
            }
        }
    }
}

internal fun BrowserSession.auditAutoRun(
    action: String,
    script: UserScript,
    host: String,
    trigger: String,
    extra: Map<String, String> = emptyMap(),
) {
    auditLog.log(
        sessionId, action,
        mapOf(
            "name" to script.name,
            "host" to host,
            "timing" to script.autoRunTiming.name.lowercase(),
            "trigger" to trigger,
        ) + extra,
    )
}

internal fun BrowserSession.logAutoRunSkips(
    tab: TabState,
    url: String,
    timing: AutoRunTiming?,
    trigger: String,
) {
    if (tab.mode == TabMode.INCOGNITO) return
    val host = AddressInput.hostOf(url)
    val decisions = AutoRunScripts.decisions(
        scripts = scriptStore?.list().orEmpty(),
        url = url,
        timing = timing,
        adBlockAllowlist = adBlockAllowlist(),
        check = autoRunCheckpoint,
    )
    for (decision in decisions) {
        if (decision.run) continue
        val reason = decision.skipReason ?: continue
        val key = "${decision.script.id}|$host|$reason"
        if (!tab.autoRunSkipLogged.add(key)) continue
        auditAutoRun(
            "auto_run.skipped", decision.script, host, trigger,
            mapOf("reason" to reason),
        )
    }
}

internal fun BrowserSession.fireAutoRunScripts(
    tab: TabState,
    url: String,
    timing: AutoRunTiming?,
    trigger: String,
) {
    if (!PageConveniencePolicy.effective(browserSettings()).autoRunScripts) return
    if (tab.mode == TabMode.INCOGNITO) return
    val decisions = AutoRunScripts.decisions(
        scripts = scriptStore?.list().orEmpty(),
        url = url,
        timing = timing,
        adBlockAllowlist = adBlockAllowlist(),
        check = autoRunCheckpoint,
    )
    if (decisions.isEmpty()) return
    val host = AddressInput.hostOf(url)
    val driver = drivers[tab.id] ?: return
    val scriptsBlocked = siteProfileFor(host)
        ?.level(SiteAction.SCRIPTS) == PermissionLevel.BLOCK
    for (decision in decisions) {
        val script = decision.script
        if (scriptsBlocked && decision.run) {
            val key = "${script.id}|$host|scripts-blocked"
            if (tab.autoRunSkipLogged.add(key)) {
                auditAutoRun(
                    "auto_run.skipped", script, host, trigger,
                    mapOf("reason" to "scripts-blocked"),
                )
            }
            continue
        }
        if (!decision.run) {
            val reason = decision.skipReason ?: continue
            val key = "${script.id}|$host|$reason"
            if (tab.autoRunSkipLogged.add(key)) {
                auditAutoRun(
                    "auto_run.skipped", script, host, trigger,
                    mapOf("reason" to reason),
                )
            }
            continue
        }
        if (!tab.autoRunRanIds.add(script.id)) continue
        val js = AutoRunScripts.runJs(
            script = script,
            adBlockAllowlist = adBlockAllowlist(),
            scopeLevel = browserSettings().scriptScope,
            token = autoRunToken,
            trigger = trigger,
            reportStarted = false,
        )
        scope.launch {
            val result = runCatching {
                unquoteJsResult(driver.evaluateJs(js, 5_000))
            }.getOrElse { e ->
                "error:${e.message ?: e.javaClass.simpleName}"
            }
            when {
                result == "started" -> auditAutoRun(
                    "auto_run.started", script, host, trigger,
                )
                result.startsWith("skipped:") -> {
                    val reason = result.removePrefix("skipped:")
                    if (reason != "already-ran") {
                        auditAutoRun(
                            "auto_run.skipped", script, host, trigger,
                            mapOf("reason" to reason),
                        )
                    }
                }
                else -> auditAutoRun(
                    "auto_run.error", script, host, trigger,
                    mapOf(
                        "error" to result.removePrefix("error:").take(200),
                    ),
                )
            }
        }
    }
}

internal fun BrowserSession.revokeScriptApproval(scriptId: String?, reason: String) {
    if (scriptId.isNullOrBlank()) return
    val script = scriptStore?.list()?.firstOrNull { it.id == scriptId }
        ?: return
    scriptStore?.upsert(ScriptApproval.revokedCopy(script))
    refreshAutoRunScripts(stopCurrentRuns = true)
    auditLog.log(
        sessionId, "script_approval_revoked",
        mapOf("name" to script.name, "reason" to reason),
    )
}

internal suspend fun BrowserSession.lockedSnapshot(driver: BrowserDriver): String? =
    runCatching {
        unquoteJsResult(driver.evaluateJs(LockedFieldGuard.snapshotJs(), 3_000))
    }.getOrNull()

internal suspend fun BrowserSession.finishLockedGuard(
    driver: BrowserDriver,
    before: String?,
    savedScriptId: String?,
): String? {
    if (before == null) return null
    val changed = runCatching {
        unquoteJsResult(
            driver.evaluateJs(LockedFieldGuard.clearChangedJs(before), 3_000),
        ).toIntOrNull() ?: 0
    }.getOrDefault(0)
    if (changed <= 0) return null
    revokeScriptApproval(savedScriptId, "locked field changed")
    _notice.value = BrowserNotice(
        "A script changed a locked field. The field was cleared" +
            if (savedScriptId.isNullOrBlank()) {
                "."
            } else {
                " and the script approval was revoked."
            },
    )
    auditLog.log(
        sessionId, "script_locked_field_changed",
        mapOf("fields" to changed.toString()),
    )
    return "Warning: the script changed $changed locked field(s). " +
        "The field was cleared" +
        if (savedScriptId.isNullOrBlank()) {
            "."
        } else {
            " and the script approval was revoked."
        }
}

internal fun BrowserSession.onAutoRunReport(tab: TabState, json: String, originHost: String) {
    if (tab.mode == TabMode.INCOGNITO) return
    val report = AutoRunScripts.parseReport(json) ?: return
    if (report.token != autoRunToken) return
    val script = scriptStore?.list()
        ?.firstOrNull { it.id == report.scriptId } ?: return
    if (report.outcome != "locked_changed" &&
        (!script.autoRun || !script.enabled)
    ) return
    if (originHost.isBlank()) return
    if (!UserScripts.matchesScope(script, "https://$originHost/")) return
    if (script.allSites) {
        if (AdBlock.isAllowlisted(originHost, adBlockAllowlist())) return
        if (AdBlock.isNeverBlock(originHost)) return
    }
    if (CloudflareChallenge.isChallengeHost(originHost)) return
    if (report.outcome == "started") {
        tab.autoRunRanIds += script.id
    }
    if (report.outcome == "locked_changed") {
        revokeScriptApproval(script.id, "locked field changed")
        _notice.value = BrowserNotice(
            "A script changed a locked field. The field was cleared " +
                "and the script approval was revoked.",
        )
    }
    auditAutoRun(
        "auto_run.${report.outcome}", script, originHost,
        report.trigger.ifBlank { "load" },
        if (report.error.isNotBlank()) {
            mapOf("error" to report.error)
        } else {
            emptyMap()
        },
    )
}

internal fun BrowserSession.scriptLifetimeViolation(
    level: ScriptScopeLevel,
    tabId: String,
    startUrl: String,
): String? {
    if (_ownership.value == BrowserOwnership.Stopped || stopGuardActive()) {
        return "the user stopped the agent"
    }
    val tab = tabsMap[tabId]
    return ScriptLifetime.violation(level, startUrl, tab != null, tab?.url ?: "")
}

suspend fun BrowserSession.runScriptApproved(
    code: String,
    continuationSites: List<String> = emptyList(),
    continuationAllSites: Boolean = false,
    continuationIncludeSubdomains: Boolean = false,
    savedScriptId: String? = null,
): String {
    awaitAgentDriving()?.let { return "Could not run the script: $it" }
    ensureAgentTask(createTabIfMissing = false)
    if (!awaitLoginGateIfNeeded()) return "Could not run the script: ${loginTimeoutMessage()}"
    awaitAgentDriving()?.let { return "Could not run the script: $it" }
    val tab = agentTab()
        ?: return "Could not run the script: no AI tab is open. " +
            "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab."
    val checkpoint = ScriptCheckpoint.check(code, originOf(tab.url))
    if (checkpoint is CheckpointResult.Blocked) {
        auditLog.log(sessionId, "script_blocked", mapOf("reason" to checkpoint.reason))
        if (checkpoint.lockedField) {
            lockedFieldGate(LockedRoute.SCRIPT, "password")
                ?.let { return it }
        }
        return "Blocked: ${checkpoint.reason}"
    }
    ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
    signalActionExecuted()
    val driver = driverFor(tab)
    val lockedBefore = lockedSnapshot(driver)
    val deadlineMs = System.currentTimeMillis() + ACTION_TIMEOUT_MS
    val scopeLevel = browserSettings().scriptScope
    val scopeStartUrl = tab.url
    val guardRunId = UUID.randomUUID().toString()
    var segmentStartUrl = tab.url
    var continuations = 0
    var resumeAt = 0
    var lastProgress: AsyncScriptRun.Progress? = null
    var guardStopped = false
    suspend fun stopGuard() {
        if (guardStopped) return
        guardStopped = true
        if (tab.id !in tabsMap) return
        runCatching {
            driver.evaluateJs(ScriptLifetime.stopGuardJs(guardRunId), 3_000)
        }
    }

    fun progressNote(): String = lastProgress?.let {
        " (it was on step ${it.step} of ${it.total}: ${it.label})"
    } ?: ""
    fun timeoutText(): String =
        "Timed out after ${ACTION_TIMEOUT_MS / 1000} seconds while " +
            "running the script${progressNote()}."

    val text: String = try {
        var outcome: String? = null
        while (outcome == null) {
            val remaining = deadlineMs - System.currentTimeMillis()
            if (remaining <= 0) {
                outcome = timeoutText()
                break
            }
            val runId = UUID.randomUUID().toString()
            if (continuations > 0) {
                runCatching {
                    driver.evaluateJs(
                        AsyncScriptRun.startAtJs(resumeAt, runId), 3_000,
                    )
                }
            }
            runCatching {
                driver.evaluateJs(
                    ScriptLifetime.installGuardJs(
                        scopeLevel, segmentStartUrl, guardRunId,
                    ),
                    3_000,
                )
            }
            val started = driver.evaluateJs(
                AsyncScriptRun.harnessJs(code, runId), remaining,
            )
            if (unquoteJsResult(started) != "started") {
                outcome = if (continuations == 0) {
                    unquoteJsResult(driver.evaluateJs(code, remaining))
                } else {
                    "Saved script stopped${progressNote()}: it could " +
                        "not continue on ${SavedScriptRun.shortUrl(tab.url)}."
                }
                break
            }
            var missingPolls = 0
            var segmentDone = false
            while (!segmentDone && outcome == null) {
                if (System.currentTimeMillis() >= deadlineMs) {
                    outcome = timeoutText()
                    break
                }
                delay(150)
                serviceMotionQueue(tab, driver, scopeLevel, scopeStartUrl)
                val poll = runCatching {
                    AsyncScriptRun.parsePoll(
                        unquoteJsResult(
                            driver.evaluateJs(AsyncScriptRun.pollJs(runId), 3_000),
                        ),
                    )
                }.getOrDefault(AsyncScriptRun.Poll.Missing)
                when (poll) {
                    is AsyncScriptRun.Poll.Running -> {
                        poll.progress?.let { lastProgress = it }
                        missingPolls = 0
                        val cause = scriptLifetimeViolation(
                            scopeLevel, tab.id, scopeStartUrl,
                        )
                        if (cause != null) {
                            stopGuard()
                            outcome = "Script stopped${progressNote()}: $cause."
                        }
                    }
                    is AsyncScriptRun.Poll.Done -> {
                        poll.progress?.let { lastProgress = it }
                        outcome = poll.value
                    }
                    is AsyncScriptRun.Poll.Failed -> {
                        poll.progress?.let { lastProgress = it }
                        stopGuard()
                        outcome = "The script failed: " +
                            poll.error.ifBlank { "unknown error in the page" }
                    }
                    AsyncScriptRun.Poll.Missing -> {
                        val cause = scriptLifetimeViolation(
                            scopeLevel, tab.id, scopeStartUrl,
                        )
                        val finishedAll = lastProgress?.let {
                            it.total > 0 && it.step >= it.total
                        } == true
                        if (cause != null && !finishedAll) {
                            stopGuard()
                            outcome = "Script stopped${progressNote()}: $cause."
                            break
                        }
                        missingPolls++
                        val navigated = tab.url != segmentStartUrl || tab.loading
                        if (!navigated && missingPolls < 10) {
                            continue
                        }
                        while (tab.loading &&
                            System.currentTimeMillis() < deadlineMs
                        ) {
                            delay(150)
                        }
                        if (System.currentTimeMillis() >= deadlineMs) {
                            outcome = timeoutText()
                            break
                        }
                        val progress = lastProgress
                        val newUrl = tab.url
                        when {
                            progress != null && progress.total > 0 &&
                                progress.step >= progress.total -> {
                                outcome = "Saved script finished all " +
                                    "${progress.total} step(s); the last " +
                                    "step opened " +
                                    "${SavedScriptRun.shortUrl(newUrl)}."
                            }
                            progress == null -> {
                                outcome = "The script opened " +
                                    "${SavedScriptRun.shortUrl(newUrl)} " +
                                    "and the page load ended it, so its " +
                                    "result is unknown. Read the page " +
                                    "to see where it landed."
                            }
                            continuations >= MAX_SCRIPT_CONTINUATIONS -> {
                                outcome = "Saved script stopped" +
                                    "${progressNote()}: it already " +
                                    "continued after " +
                                    "$MAX_SCRIPT_CONTINUATIONS page " +
                                    "loads, so the remaining steps " +
                                    "were not run."
                            }
                            !SavedScriptRun.canContinueAfterLoad(
                                newUrl, segmentStartUrl,
                                continuationSites, continuationAllSites,
                                continuationIncludeSubdomains,
                            ) -> {
                                outcome = "Saved script stopped" +
                                    "${progressNote()}: the page moved " +
                                    "to ${AddressInput.hostOf(newUrl)}, " +
                                    "outside the script's approved " +
                                    "scope, so the remaining steps " +
                                    "were not run."
                            }
                            else -> {
                                val recheck = ScriptCheckpoint.check(
                                    code, originOf(newUrl),
                                )
                                if (recheck is CheckpointResult.Blocked) {
                                    outcome = if (recheck.lockedField) {
                                        lockedFieldGate(
                                            LockedRoute.SCRIPT,
                                            "password",
                                        ) ?: "Saved script stopped" +
                                            "${progressNote()}: " +
                                            recheck.reason
                                    } else {
                                        "Saved script stopped" +
                                            "${progressNote()}: " +
                                            recheck.reason
                                    }
                                } else {
                                    continuations++
                                    resumeAt = progress.resumeAt
                                    segmentStartUrl = newUrl
                                    segmentDone = true
                                }
                            }
                        }
                    }
                }
            }
        }
        if (outcome == null || outcome == timeoutText()) stopGuard()
        outcome ?: timeoutText()
    } catch (e: TimeoutCancellationException) {
        val lockedWarning = withContext(NonCancellable) {
            stopGuard()
            finishLockedGuard(driver, lockedBefore, savedScriptId)
        }
        return timeoutText() + (lockedWarning?.let { "\n$it" } ?: "")
    } catch (e: CancellationException) {
        withContext(NonCancellable) {
            stopGuard()
            finishLockedGuard(driver, lockedBefore, savedScriptId)
        }
        throw e
    } catch (e: Exception) {
        stopGuard()
        val lockedWarning =
            finishLockedGuard(driver, lockedBefore, savedScriptId)
        return "Could not run the script: ${e.message ?: e.javaClass.simpleName}" +
            (lockedWarning?.let { "\n$it" } ?: "")
    }
    val settle = settleForRead(tab)
    auditLog.log(
        sessionId,
        "script_run",
        mapOf("result_chars" to text.length.toString(), "checkpoint" to "allowed"),
    )
    val lockedWarning = finishLockedGuard(driver, lockedBefore, savedScriptId)
    val base = if (settle != null && !settle.settled) {
        text + "\n[readiness: ${settle.reason}; page may still be changing]"
    } else text
    return base + (lockedWarning?.let { "\n$it" } ?: "")
}
