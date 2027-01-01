package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.security.MessageDigest

enum class FieldRuleAction(val label: String) {
    ASK_EVERY_TIME("Ask every time"),
    ALLOW_ON_APPROVED_SITES("Allow on approved sites"),
    NEVER_FILL("Never fill"),
    ;

    companion object {
        fun fromName(name: String?): FieldRuleAction? =
            entries.firstOrNull { it.name == name }
    }
}

data class FieldFillingRule(
    val id: String,
    val label: String,
    val action: FieldRuleAction,
    val createdAt: Long = 0L,
)

data class FieldIdentity(
    val label: String = "",
    val placeholder: String = "",
    val name: String = "",
    val id: String = "",
    val autocomplete: String = "",
    val ariaLabel: String = "",
    val type: String = "",
    val lockedKind: String? = null,
    val formKey: String = "",
    val selector: String = "",
) {
    val displayLabel: String
        get() = listOf(label, ariaLabel, placeholder, name, id, autocomplete)
            .firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            .ifBlank { "Unknown field" }

    val isLocked: Boolean get() = lockedKind != null

    val isUnknown: Boolean
        get() = listOf(label, placeholder, name, id, autocomplete, ariaLabel)
            .all { it.isBlank() } ||
            type.lowercase().trim() !in KNOWN_TYPES

    companion object {
        val KNOWN_TYPES = setOf(
            "", "text", "search", "url", "email", "tel", "number",
            "date", "time", "datetime-local", "month", "week", "color",
            "range", "textarea", "select", "checkbox", "radio",
            "contenteditable", "password", "hidden", "file", "textbox",
            "combobox", "button", "submit", "link", "a",
        )
    }
}

enum class FillGateDecision { LOCKED, NEVER, ASK, ALLOW }

data class FillGateResult(
    val decision: FillGateDecision,
    val rule: FieldFillingRule? = null,
)

object FieldFillingRules {
    val SUGGESTIONS = listOf(
        "Email", "Phone", "Address", "Name", "Date of birth",
        "Unknown field", "Postal code", "Country",
    )

    private val ALIASES = mapOf(
        "email" to setOf("email", "e mail", "mail"),
        "phone" to setOf("phone", "telephone", "tel", "mobile", "phone number"),
        "address" to setOf(
            "address", "street address", "street", "address line1",
            "address line2",
        ),
        "name" to setOf("name", "full name", "given name", "family name"),
        "date of birth" to setOf("date of birth", "bday", "birth date", "dob"),
        "postal code" to setOf("postal code", "zip", "zip code", "postcode"),
        "country" to setOf("country", "country name"),
    )

    fun normalize(text: String): String =
        SensitiveFieldClassifier.fold(
            text.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2"),
        ).replace(Regex("[^a-z0-9]+"), " ").trim()
            .replace(Regex("\\s+"), " ")

    fun matches(ruleLabel: String, identity: FieldIdentity): Boolean {
        val wanted = normalize(ruleLabel)
        if (wanted.isBlank()) return false
        if (wanted == "unknown field" || wanted == "unknown") {
            return identity.isUnknown
        }
        val candidates = listOf(
            identity.label, identity.placeholder, identity.name,
            identity.id, identity.autocomplete, identity.ariaLabel,
        ).map { normalize(it) }.filter { it.isNotBlank() }
        val wantedForms = ALIASES[wanted] ?: setOf(wanted)
        return candidates.any { candidate ->
            wantedForms.any { form ->
                candidate == form ||
                    candidate.split(' ').containsAll(form.split(' ')) ||
                    form.split(' ').containsAll(candidate.split(' ')) &&
                    candidate.length >= 3
            }
        }
    }

    fun decide(
        identity: FieldIdentity,
        rules: List<FieldFillingRule>,
        siteGranted: Boolean,
    ): FillGateResult {
        if (identity.isLocked) return FillGateResult(FillGateDecision.LOCKED)
        val matching = rules.filter { matches(it.label, identity) }
        matching.firstOrNull { it.action == FieldRuleAction.NEVER_FILL }
            ?.let { return FillGateResult(FillGateDecision.NEVER, it) }
        matching.firstOrNull { it.action == FieldRuleAction.ASK_EVERY_TIME }
            ?.let { return FillGateResult(FillGateDecision.ASK, it) }
        if (siteGranted) {
            return FillGateResult(
                FillGateDecision.ALLOW,
                matching.firstOrNull {
                    it.action == FieldRuleAction.ALLOW_ON_APPROVED_SITES
                },
            )
        }
        return FillGateResult(
            FillGateDecision.ASK,
            matching.firstOrNull {
                it.action == FieldRuleAction.ALLOW_ON_APPROVED_SITES
            },
        )
    }

    fun encode(rules: List<FieldFillingRule>): String = buildJsonArray {
        rules.forEach { rule ->
            add(buildJsonObject {
                put("id", rule.id)
                put("label", rule.label)
                put("action", rule.action.name)
                put("createdAt", rule.createdAt)
            })
        }
    }.toString()

    fun decode(raw: String?): List<FieldFillingRule> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching {
            Json.parseToJsonElement(raw) as? JsonArray
        }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val label = (obj["label"] as? JsonPrimitive)?.contentOrNull
                ?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val action = FieldRuleAction.fromName(
                (obj["action"] as? JsonPrimitive)?.contentOrNull,
            ) ?: return@mapNotNull null
            FieldFillingRule(
                id = id,
                label = label,
                action = action,
                createdAt = (obj["createdAt"] as? JsonPrimitive)
                    ?.contentOrNull?.toLongOrNull() ?: 0L,
            )
        }
    }

    fun upsert(
        rules: List<FieldFillingRule>,
        rule: FieldFillingRule,
    ): List<FieldFillingRule> {
        val same = rules.firstOrNull {
            normalize(it.label) == normalize(rule.label)
        }
        return if (same == null) {
            rules + rule
        } else {
            rules.map { if (it.id == same.id) rule.copy(id = same.id) else it }
        }
    }
}

data class FillApprovalItem(
    val identity: FieldIdentity,
    val value: String,
) {
    val signature: String
        get() = listOf(
            identity.selector, identity.formKey, identity.type,
            FieldFillingRules.normalize(identity.displayLabel),
            value,
        ).joinToString("\u0000")
}

class FormFillApproval(
    host: String,
    private val formKey: String,
    items: List<FillApprovalItem>,
) {
    private val approvedHost: String = host.lowercase()
    private val approved: Set<String> = items.map { it.signature }.toSet()

    fun covers(host: String, item: FillApprovalItem): Boolean =
        approved.isNotEmpty() &&
            approvedHost == host.lowercase() &&
            formKey == item.identity.formKey &&
            item.signature in approved
}

enum class ScriptApprovalState {
    CURRENT, UNAPPROVED, CHANGED, EXPIRED, REVOKED,
}

object ScriptApproval {
    const val TTL_MS: Long = GrantExpiry.TTL_MS

    fun hash(script: UserScript): String {
        val material = buildString {
            append(script.code)
            append('\u0000')
            append(script.kind)
            append('\u0000')
            append(script.allSites)
            append('\u0000')
            append(script.includeSubdomains)
            append('\u0000')
            append(UserScripts.normalizeSites(script.sites).sorted()
                .joinToString(","))
            append('\u0000')
            append(script.params.joinToString(",") { param ->
                listOf(
                    param.name, param.type, param.required.toString(),
                    param.description,
                ).joinToString(":")
            })
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun approvedCopy(script: UserScript, now: Long): UserScript =
        script.copy(
            approvedHash = hash(script),
            approvedAt = now,
            approvalRevoked = false,
        )

    fun revokedCopy(script: UserScript): UserScript =
        script.copy(enabled = false, autoRun = false, approvalRevoked = true)

    fun state(script: UserScript, now: Long): ScriptApprovalState {
        if (script.approvalRevoked) return ScriptApprovalState.REVOKED
        if (script.approvedHash.isBlank() || script.approvedAt <= 0) {
            return ScriptApprovalState.UNAPPROVED
        }
        if (script.approvedHash != hash(script)) {
            return ScriptApprovalState.CHANGED
        }
        if (now >= script.approvedAt + TTL_MS) {
            return ScriptApprovalState.EXPIRED
        }
        return ScriptApprovalState.CURRENT
    }

    fun isCurrent(script: UserScript, now: Long): Boolean =
        state(script, now) == ScriptApprovalState.CURRENT

    fun statusLabel(script: UserScript, now: Long): String =
        statusLabel(state(script, now))

    fun statusLabel(state: ScriptApprovalState): String =
        when (state) {
            ScriptApprovalState.CURRENT -> "Approved"
            ScriptApprovalState.UNAPPROVED -> "Not approved"
            ScriptApprovalState.CHANGED -> "Changed since approval"
            ScriptApprovalState.EXPIRED -> "Approval expired"
            ScriptApprovalState.REVOKED -> "Approval revoked"
        }
}

object LockedFields {
    fun kindLabel(kind: String?): String = when (kind) {
        "otp" -> "One-time code"
        "payment" -> "Payment"
        "identity" -> "Identity document"
        else -> "Password"
    }

    fun summary(kinds: List<String>): String =
        if (kinds.isEmpty()) {
            "Locked fields on this page: none."
        } else {
            "Locked fields on this page: ${kinds.size} (" +
                kinds.map { kindLabel(it) }.distinct()
                    .joinToString(", ") +
                "). The code must not read or change these."
        }
}

enum class LockedRoute {
    REF_TAP, POINT_TAP, FILL, SELECT, DRAG_START, DRAG_END,
    SWIPE, KEY, SCRIPT, FILL_FOCUSED,
}

object LockedFieldGate {
    const val MAX_ATTEMPTS = 3

    fun message(
        route: LockedRoute,
        lockedKind: String?,
        attempt: Int,
    ): String {
        val kind = LockedFields.kindLabel(lockedKind).lowercase()
        val base = when (route) {
            LockedRoute.REF_TAP ->
                "That field is locked ($kind). Locked fields " +
                    "cannot be tapped — ask the user to type it."
            LockedRoute.POINT_TAP ->
                "That point is on a locked field ($kind). " +
                    "Locked fields cannot be tapped — ask the " +
                    "user to type it."
            LockedRoute.FILL, LockedRoute.FILL_FOCUSED ->
                "That field is locked ($kind). Password, " +
                    "one-time-code, payment and identity fields " +
                    "cannot be filled. Ask the user to type it."
            LockedRoute.SELECT ->
                "That field is locked ($kind), so it cannot " +
                    "be changed. Ask the user to type it."
            LockedRoute.DRAG_START ->
                "That drag starts on a locked field ($kind), " +
                    "so it was not performed."
            LockedRoute.DRAG_END ->
                "That drag ends on a locked field ($kind), " +
                    "so it was not performed."
            LockedRoute.SWIPE ->
                "That swipe starts on a locked field ($kind), " +
                    "so it was not performed."
            LockedRoute.KEY ->
                "That field is locked ($kind), so keys were " +
                    "not sent. Ask the user to type it."
            LockedRoute.SCRIPT ->
                "That script touches a locked $kind field. " +
                    "Locked fields cannot be read or changed " +
                    "by code."
        }
        return if (attempt in 1 until MAX_ATTEMPTS) {
            "$base This is blocked attempt $attempt of " +
                "$MAX_ATTEMPTS in this run; a third blocked " +
                "attempt stops the run."
        } else {
            base
        }
    }

    fun stopMessage(): String =
        "The agent tried to use a locked field " +
            "$MAX_ATTEMPTS times in this run, so the run was " +
            "stopped. Locked fields (password, one-time code, " +
            "payment or identity) can only be typed by the user."
}

class LockedAttemptCounter {
    private var runKey: String? = null
    private var count: Int = 0

    val attempts: Int get() = count

    fun record(key: String?): Int {
        if (key != runKey) {
            runKey = key
            count = 0
        }
        count++
        return count
    }

    fun reset(key: String? = null) {
        runKey = key
        count = 0
    }
}

object LockedFieldGuard {
    fun snapshotJs(): String =
        JsAssets.fill(
            "js/locked-field-snapshot.js",
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            "lockedFields" to (lockedFieldsJs()).toString(),
        )

    fun clearChangedJs(beforeJson: String): String =
        JsAssets.fill(
            "js/locked-field-clear-changed.js",
            "sensitiveFunction" to (SensitiveFieldClassifier.jsFunction("__tovSensitive")).toString(),
            "lockedFields" to (lockedFieldsJs()).toString(),
            "beforeJson" to (JsonPrimitive(beforeJson).toString()).toString(),
        )

    private fun lockedFieldsJs(): String =
        JsAssets.load("js/locked-fields.js")
}

object KeyGate {
    private val NAVIGATION_KEYS = setOf(
        "tab", "escape", "esc", "arrowup", "arrowdown", "arrowleft",
        "arrowright", "pageup", "pagedown", "home", "end",
        "shift", "control", "alt", "meta", "capslock", "numlock",
        "scrolllock", "pause", "insert", "printscreen", "contextmenu",
        "f1", "f2", "f3", "f4", "f5", "f6", "f7", "f8", "f9", "f10",
        "f11", "f12",
    )

    fun isEscape(keys: String): Boolean =
        keys.trim().lowercase() in setOf("escape", "esc")

    fun changesValue(keys: String): Boolean {
        val key = keys.trim().lowercase()
        return key !in NAVIGATION_KEYS && key != "enter"
    }
}
