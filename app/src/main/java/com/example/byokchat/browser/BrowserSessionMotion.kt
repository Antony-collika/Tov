package com.example.byokchat.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Call


fun BrowserSession.startMotionRecording(): String? {
    if (_motionRecording.value != null) {
        return "Already recording. Do the gesture, then tap Stop."
    }
    val tab = viewedTab()
        ?: return "Open a web page first, then tap Record script."
    if (tab.mode == TabMode.INCOGNITO) {
        return "Recording is not available in an incognito tab, " +
            "so a private visit never lands in Saved scripts. " +
            "Open the page in a normal tab to record it."
    }
    if (_ownership.value == BrowserOwnership.AgentDriving) {
        return "The agent is driving this tab, so your touches are " +
            "locked out. Take over first, then record."
    }
    val url = tab.url
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
        return "Open a web page first, then tap Record script."
    }
    val driver = driverFor(tab) as? WebViewDriver
        ?: return "Recording is not available in this browser session."
    _motionRecording.value = MotionRecording(
        tabId = tab.id,
        startUrl = url,
        startedAtMs = System.currentTimeMillis(),
    )
    driver.motionCapture = { samples -> onMotionGesture(tab.id, samples) }
    return null
}

fun BrowserSession.stopMotionRecording(): MotionRecording? {
    val recording = _motionRecording.value ?: return null
    _motionRecording.value = null
    (drivers[recording.tabId] as? WebViewDriver)?.motionCapture = null
    return recording
}

internal fun BrowserSession.onMotionGesture(tabId: String, samples: List<RawTouchSample>) {
    _motionRecording.update { current ->
        if (current == null || current.tabId != tabId) return@update current
        val firstMs = current.firstSampleMs ?: samples.firstOrNull()?.timeMs
            ?: return@update current
        val offset = (samples.first().timeMs - firstMs).coerceAtLeast(0)
        val profile = if (current.profile == null) {
            MotionScripts.fromSamples(samples)
        } else {
            MotionScripts.appendSegment(current.profile, samples, offset)
        } ?: return@update current
        val segments = profile.effectiveSegments().size
        current.copy(
            profile = profile,
            firstSampleMs = firstMs,
            notice = "Recorded $segments touch segment(s), " +
                "${profile.durationMs} ms so far. Keep going, or tap Stop to save.",
            noticeSeq = current.noticeSeq + 1,
        )
    }
}

internal fun BrowserSession.onMotionNotice(tabId: String, notice: String) {
    _motionRecording.update { current ->
        if (current == null || current.tabId != tabId) current
        else current.copy(notice = notice, noticeSeq = current.noticeSeq + 1)
    }
}

suspend fun BrowserSession.runMotion(
    script: UserScript,
    values: kotlinx.serialization.json.JsonObject,
    lifetimeLevel: ScriptScopeLevel? = null,
    lifetimeStartUrl: String? = null,
): String {
    awaitAgentDriving()?.let { return "Could not run the motion: $it" }
    ensureAgentTask(createTabIfMissing = false)
    if (!awaitLoginGateIfNeeded()) return "Could not run the motion: ${loginTimeoutMessage()}"
    val tab = agentTab()
        ?: return "Could not run the motion: no AI tab is open. " +
            "Next step: web_url (action 'current_tab' or 'new_tab') to open an AI tab."
    val (profile, decodeError) = MotionScripts.decode(script.code)
    if (profile == null) return "Motion \"${script.name}\" cannot run: $decodeError"
    val (plan, planError) = MotionScripts.plan(profile, values)
    if (plan == null) return "Motion \"${script.name}\" was not run: $planError"
    ensureTabLive(tab, agentDriven = true, timeoutMs = settleTimeoutMs)
    signalActionExecuted()
    val lockedBefore = lockedSnapshot(driverFor(tab))
    val scopeLevel = lifetimeLevel ?: browserSettings().scriptScope
    val startUrl = lifetimeStartUrl ?: tab.url
    return try {
        val stoppedCause = coroutineScope {
            val replay = async { driverFor(tab).replayMotion(plan) }
            var cause: String? = null
            while (!replay.isCompleted) {
                cause = scriptLifetimeViolation(scopeLevel, tab.id, startUrl)
                if (cause != null) {
                    replay.cancel()
                    break
                }
                delay(50)
            }
            if (cause == null) replay.await()
            cause
        }
        val lockedWarning = finishLockedGuard(
            driverFor(tab), lockedBefore, script.id,
        )
        if (stoppedCause != null) {
            return "Motion \"${script.name}\" stopped: $stoppedCause." +
                (lockedWarning?.let { "\n$it" } ?: "")
        }
        val settle = settleForRead(tab)
        auditLog.log(sessionId, "motion_run", mapOf("name" to script.name, "gesture" to plan.gesture))
        "Motion \"${script.name}\" (${plan.gesture}) done." +
            (if (settle != null && !settle.settled) {
                "\n[readiness: ${settle.reason}; page may still be changing]"
            } else "") +
            (lockedWarning?.let { "\n$it" } ?: "")
    } catch (e: CancellationException) {
        withContext(NonCancellable) {
            finishLockedGuard(driverFor(tab), lockedBefore, script.id)
        }
        throw e
    } catch (e: Exception) {
        val lockedWarning = finishLockedGuard(
            driverFor(tab), lockedBefore, script.id,
        )
        "Motion \"${script.name}\" failed: ${e.message ?: e.javaClass.simpleName}" +
            (lockedWarning?.let { "\n$it" } ?: "")
    }
}

internal suspend fun BrowserSession.serviceMotionQueue(
    tab: TabState,
    driver: BrowserDriver,
    scopeLevel: ScriptScopeLevel,
    scopeStartUrl: String,
) {
    val raw = runCatching {
        unquoteJsResult(driver.evaluateJs(MotionBridge.POLL_JS, 3_000))
    }.getOrDefault("")
    val request = MotionBridge.parseRequest(raw) ?: return
    val scriptStore = this.scriptStore
    val script = scriptStore?.find(request.name)
    val lifetimeCause = scriptLifetimeViolation(scopeLevel, tab.id, scopeStartUrl)
    val (ok, message) = when {
        lifetimeCause != null -> false to
            "Motion \"${request.name}\" was not run: $lifetimeCause."
        scriptStore == null -> false to "Saved scripts are not available in this session."
        script == null -> false to
            "There is no saved motion named \"${request.name}\"."
        script.kind != MotionScripts.KIND_MOTION -> false to
            "\"${script.name}\" is an intent script, not a motion. " +
            "Call a motion-tagged entry from motion()."
        !script.enabled -> false to
            "Motion \"${script.name}\" is disabled, so it was not run."
        ScriptApproval.state(script, System.currentTimeMillis()) !=
            ScriptApprovalState.CURRENT -> false to
            "Motion \"${script.name}\" was not run: " +
            ScriptApproval.statusLabel(
                ScriptApproval.state(
                    script, System.currentTimeMillis(),
                ),
            ).lowercase() + "."
        !UserScripts.matchesScope(script, tab.url) -> false to
            "Motion \"${script.name}\" is outside its approved scope " +
            "(${script.scopeSummary()}) on this page."
        else -> {
            val params = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(request.paramsJson)
                    as? kotlinx.serialization.json.JsonObject
            }.getOrNull() ?: kotlinx.serialization.json.JsonObject(emptyMap())
            when (val check = UserScripts.validateParams(script, params)) {
                is UserScripts.ParamCheck.Error -> false to check.cause
                is UserScripts.ParamCheck.Ok -> {
                    val result = runMotion(
                        script, check.values, scopeLevel, scopeStartUrl,
                    )
                    (!result.contains("failed") && !result.contains("Could not")) to result
                }
            }
        }
    }
    runCatching { driver.evaluateJs(MotionBridge.resolveJs(ok, message), 3_000) }
}
