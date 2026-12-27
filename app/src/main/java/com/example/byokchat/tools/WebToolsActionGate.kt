package com.example.byokchat.tools

import com.example.byokchat.browser.ActionClass
import com.example.byokchat.browser.ActionContext
import com.example.byokchat.browser.CheckerDecision
import com.example.byokchat.browser.GrayActionChecker
import com.example.byokchat.browser.GrayActionClassifier
import com.example.byokchat.browser.WebConventionTable
import com.example.byokchat.browser.TapTarget
import java.net.URI


internal fun WebTools.pageHostAndPath(session: BrowserSessionGateway): Pair<String, String> {
    val uri = runCatching { URI(session.currentUrl()) }.getOrNull()
    return (uri?.host?.lowercase().orEmpty()) to (uri?.path.orEmpty())
}

internal fun WebTools.actionContext(
    session: BrowserSessionGateway,
    action: String,
    entry: RefEntry?,
    labelOverride: String? = null,
): ActionContext {
    val (host, path) = pageHostAndPath(session)
    val el = entry?.element
    val refs = session.currentRefs()
    val sameForm = if (el != null && el.formKey.isNotBlank()) {
        refs.map { it.element }
            .filter { it.formKey == el.formKey }
    } else {
        emptyList()
    }
    val kinds = sameForm.map { field ->
        field.sensitiveKind ?: WebConventionTable.fieldKind(
            field.type, field.autocomplete, field.label,
        )
    }.toSet()
    return ActionContext(
        host = host,
        action = action,
        label = labelOverride ?: el?.label.orEmpty(),
        role = el?.role.orEmpty(),
        type = el?.type.orEmpty(),
        autocomplete = el?.autocomplete.orEmpty(),
        formAction = el?.formAction.orEmpty(),
        pagePath = path,
        nearbyAmount = el?.nearbyAmount.orEmpty().ifBlank {
            WebConventionTable.amountIn(el?.context.orEmpty()).orEmpty()
        },
        sameFormFieldKinds = kinds,
        inForm = el?.formKey?.isNotBlank() == true,
    )
}

internal fun WebTools.tapActionContext(
    session: BrowserSessionGateway,
    action: String,
    target: TapTarget,
): ActionContext {
    val (host, path) = pageHostAndPath(session)
    return ActionContext(
        host = host,
        action = action,
        label = target.label,
        role = target.role,
        type = target.type,
        autocomplete = target.autocomplete,
        formAction = target.formAction,
        pagePath = path,
        nearbyAmount = target.nearbyAmount,
        sameFormFieldKinds = target.sameFormFieldKinds,
        inForm = target.inForm,
    )
}

internal suspend fun WebTools.sensitiveCheckpoint(
    session: BrowserSessionGateway,
    ref: Int,
    extraLine: String? = null,
    action: String = "click",
    checker: ActionCheckerDeps? = null,
): String? {
    val fresh = session.freshRef(ref)
    if (fresh != null && !fresh.exists) return staleRefMessage(ref)
    val entry = fresh?.entry
        ?: session.currentRefs().firstOrNull { it.ref == ref } ?: return null
    val label = entry.element.label
    val actionLabel = label.ifBlank { describeElement(entry.element) }
    return approvalCheckpoint(
        session,
        actionContext(session, action, entry),
        actionLabel,
        extraLine,
        checker,
    )
}

internal suspend fun WebTools.approvalCheckpoint(
    session: BrowserSessionGateway,
    ctx: ActionContext,
    actionLabel: String,
    extraLine: String? = null,
    checker: ActionCheckerDeps? = null,
    grayAsks: Boolean = true,
): String? {
    val classification = GrayActionClassifier.classify(ctx)
    val host = ctx.host
    fun detail(): String = ApprovalContent.actionDetail(
        host, actionLabel, session.currentRefs(), extraLine,
    )
    return when (classification.kind) {
        ActionClass.ORDINARY -> null
        ActionClass.SENSITIVE ->
            session.requestSensitiveApproval(actionLabel, detail())
                .resultText()
        ActionClass.SEND_SUBMIT ->
            session.requestSendApproval(host, actionLabel, detail())
                .resultText()
        ActionClass.GRAY -> {
            if (!grayAsks) return null
            if (!session.actionCheckerEnabled() || checker == null) {
                val why = if (checker == null) {
                    "This control could not be classified " +
                        "(${classification.reason}), so it needs " +
                        "your approval."
                } else {
                    "This control could not be classified " +
                        "(${classification.reason}) and the action " +
                        "checker is off, so it needs your approval."
                }
                return session.requestSensitiveApproval(
                    actionLabel, detail() + "\n" + why,
                ).resultText()
            }
            val verdict = GrayActionChecker.check(
                ctx, classification, checker.interpreter::callModel,
            )
            checker.audit.log(
                checker.auditSessionId(), "action_checker",
                mapOf(
                    "host" to host,
                    "label" to ctx.label.take(120),
                    "action" to ctx.action,
                    "gray_reason" to classification.reason,
                    "decision" to verdict.decision.name.lowercase(),
                    "reason" to verdict.reason,
                ),
            )
            when (verdict.decision) {
                CheckerDecision.BLOCK ->
                    ApprovalText.systemDenied(verdict.reason)
                CheckerDecision.ASK -> session.requestSensitiveApproval(
                    actionLabel,
                    detail() + "\nThe action checker could not " +
                        "classify this control as ordinary: " +
                        verdict.reason,
                ).resultText()
                CheckerDecision.ORDINARY -> {
                    val sendLike = ctx.type.lowercase() == "submit" ||
                        ctx.action == "enter" ||
                        (ctx.inForm && ctx.role.lowercase() == "button")
                    if (sendLike && !session.hasSendGrant(host)) {
                        session.requestSendApproval(
                            host, actionLabel, detail(),
                        ).resultText()
                    } else {
                        null
                    }
                }
            }
        }
    }
}
