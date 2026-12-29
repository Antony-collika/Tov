package com.example.byokchat.tools

import com.example.byokchat.browser.ActionContext
import com.example.byokchat.browser.FixedAskClassifier
import com.example.byokchat.browser.TapTarget
import com.example.byokchat.browser.WebConventionTable
import java.net.URI


internal fun WebTools.pageHostAndPath(
    session: BrowserSessionGateway,
): Pair<String, String> {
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
    skipOrdinaryClick: Boolean = false,
): String? {
    val fresh = session.freshRef(ref)
    if (fresh != null && !fresh.exists) return staleRefMessage(ref)
    val entry = fresh?.entry
        ?: session.currentRefs().firstOrNull { it.ref == ref }
        ?: return null
    val label = entry.element.label
    val actionLabel = label.ifBlank { describeElement(entry.element) }
    return approvalCheckpoint(
        session,
        actionContext(session, action, entry),
        actionLabel,
        extraLine,
        skipOrdinaryClick = skipOrdinaryClick,
    )
}

internal suspend fun WebTools.approvalCheckpoint(
    session: BrowserSessionGateway,
    ctx: ActionContext,
    actionLabel: String,
    extraLine: String? = null,
    skipOrdinaryClick: Boolean = false,
): String? {
    if (skipOrdinaryClick &&
        FixedAskClassifier.classify(ctx) == null &&
        FixedAskClassifier.actionFor(ctx) ==
        com.example.byokchat.browser.SiteAction.CLICK
    ) {
        return null
    }
    val detail = ApprovalContent.actionDetail(
        ctx.host, actionLabel, session.currentRefs(), extraLine,
    )
    return session.requestClickOrSendApproval(
        ctx, actionLabel, detail,
    ).resultText()
}
