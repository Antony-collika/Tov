package com.example.byokchat.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

enum class SiteAction(val label: String) {
    ACCESS("Access"),
    CLICK("Click"),
    FILL("Fill"),
    SEND("Send"),
    UPLOAD("Upload"),
    DOWNLOAD("Download"),
    SCRIPTS("Scripts"),
    CLOSE_TAB("Close tab"),
}

enum class PermissionLevel(val label: String) {
    THIS_SITE("This site"),
    THIS_TURN("This turn"),
    ONCE("Always ask"),
    BLOCK("Block"),
    ;

    companion object {
        fun fromName(name: String?): PermissionLevel? =
            entries.firstOrNull { it.name == name }
    }
}

enum class SiteMode(val label: String) {
    RELAXED("Relaxed"),
    BALANCED("Balanced"),
    STRICT("Strict"),
    CUSTOM("Custom"),
    ;

    companion object {
        fun fromName(name: String?): SiteMode? =
            entries.firstOrNull { it.name == name }
    }
}

object SiteModeTable {
    fun levels(mode: SiteMode): Map<SiteAction, PermissionLevel> =
        when (mode) {
            SiteMode.RELAXED -> SiteAction.entries.associateWith {
                PermissionLevel.THIS_SITE
            }
            SiteMode.BALANCED -> mapOf(
                SiteAction.ACCESS to PermissionLevel.THIS_SITE,
                SiteAction.CLICK to PermissionLevel.THIS_SITE,
                SiteAction.FILL to PermissionLevel.THIS_SITE,
                SiteAction.SEND to PermissionLevel.THIS_SITE,
                SiteAction.UPLOAD to PermissionLevel.THIS_TURN,
                SiteAction.DOWNLOAD to PermissionLevel.THIS_TURN,
                SiteAction.SCRIPTS to PermissionLevel.THIS_TURN,
                SiteAction.CLOSE_TAB to PermissionLevel.THIS_TURN,
            )
            SiteMode.STRICT -> mapOf(
                SiteAction.ACCESS to PermissionLevel.THIS_TURN,
                SiteAction.CLICK to PermissionLevel.THIS_TURN,
                SiteAction.FILL to PermissionLevel.THIS_TURN,
                SiteAction.SEND to PermissionLevel.THIS_TURN,
                SiteAction.UPLOAD to PermissionLevel.ONCE,
                SiteAction.DOWNLOAD to PermissionLevel.ONCE,
                SiteAction.SCRIPTS to PermissionLevel.ONCE,
                SiteAction.CLOSE_TAB to PermissionLevel.THIS_TURN,
            )
            SiteMode.CUSTOM -> levels(SiteMode.BALANCED)
        }

    fun modeFor(levels: Map<SiteAction, PermissionLevel>): SiteMode =
        listOf(SiteMode.RELAXED, SiteMode.BALANCED, SiteMode.STRICT)
            .firstOrNull { levels(it) == complete(levels) }
            ?: SiteMode.CUSTOM

    fun closestMode(
        levels: Map<SiteAction, PermissionLevel>,
    ): SiteMode {
        val complete = complete(levels)
        return listOf(
            SiteMode.RELAXED,
            SiteMode.BALANCED,
            SiteMode.STRICT,
        ).minBy { mode ->
            SiteAction.entries.count { action ->
                levels(mode)[action] != complete[action]
            }
        }
    }

    fun complete(
        levels: Map<SiteAction, PermissionLevel>,
    ): Map<SiteAction, PermissionLevel> {
        val fallback = levels(SiteMode.BALANCED)
        return SiteAction.entries.associateWith { action ->
            levels[action] ?: fallback.getValue(action)
        }
    }
}

data class SitePermissionProfile(
    val host: String,
    val mode: SiteMode,
    val customLevels: Map<SiteAction, PermissionLevel>? = null,
    val includeSubdomains: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val expiresAt: Long = 0L,
    val durationDays: Int =
        SitePermissionProfiles.DEFAULT_DURATION_DAYS,
) {
    val levels: Map<SiteAction, PermissionLevel>
        get() = if (mode == SiteMode.CUSTOM) {
            SiteModeTable.complete(customLevels.orEmpty())
        } else {
            SiteModeTable.levels(mode)
        }

    fun level(action: SiteAction): PermissionLevel =
        levels.getValue(action)

    fun isExpired(now: Long): Boolean = expiresAt > 0 && now >= expiresAt

    fun covers(host: String): Boolean {
        val target = HostFamily.bare(host)
        val root = HostFamily.bare(this.host)
        if (target.isBlank() || root.isBlank()) return false
        if (target == root) return true
        return includeSubdomains && target.endsWith(".$root")
    }

    fun thisTurnActions(): List<SiteAction> =
        SiteAction.entries.filter {
            level(it) == PermissionLevel.THIS_TURN
        }
}

data class SiteModeChoice(
    val mode: SiteMode,
    val customLevels: Map<SiteAction, PermissionLevel>? = null,
    val includeSubdomains: Boolean = true,
    val durationDays: Int? = null,
) {
    val levels: Map<SiteAction, PermissionLevel>
        get() = if (mode == SiteMode.CUSTOM) {
            SiteModeTable.complete(customLevels.orEmpty())
        } else {
            SiteModeTable.levels(mode)
        }
}

object SitePermissionProfiles {
    val DURATION_DAYS = listOf(30, 60, 90)
    const val DEFAULT_DURATION_DAYS = 30

    fun normalizeDurationDays(days: Int): Int =
        if (days in DURATION_DAYS) days else DEFAULT_DURATION_DAYS

    fun expiryFrom(now: Long, durationDays: Int): Long =
        now + normalizeDurationDays(durationDays).toLong() *
            24L * 60L * 60L * 1000L

    fun inferDurationDays(updatedAt: Long, expiresAt: Long): Int {
        if (updatedAt <= 0L || expiresAt <= updatedAt) {
            return DEFAULT_DURATION_DAYS
        }
        val spanDays =
            (expiresAt - updatedAt).toDouble() / 86_400_000.0
        return DURATION_DAYS.minBy { kotlin.math.abs(it - spanDays) }
    }

    fun find(
        profiles: List<SitePermissionProfile>,
        host: String,
        now: Long,
        includeExpired: Boolean = false,
    ): SitePermissionProfile? {
        val covering = profiles.filter { it.covers(host) }
        val exact = covering.filter {
            HostFamily.bare(it.host) == HostFamily.bare(host)
        }
        val ordered = exact + covering.filterNot { it in exact }
            .sortedByDescending { it.host.length }
        return ordered.firstOrNull {
            includeExpired || !it.isExpired(now)
        }
    }

    fun upsert(
        profiles: List<SitePermissionProfile>,
        profile: SitePermissionProfile,
    ): List<SitePermissionProfile> {
        val root = HostFamily.bare(profile.host)
        val kept = profiles.filterNot { HostFamily.bare(it.host) == root }
        return (kept + profile.copy(host = root)).sortedBy { it.host }
    }

    fun encode(profiles: List<SitePermissionProfile>): String =
        buildJsonArray {
            profiles.forEach { profile ->
                add(buildJsonObject {
                    put("host", HostFamily.bare(profile.host))
                    put("mode", profile.mode.name)
                    put("includeSubdomains", profile.includeSubdomains)
                    put("createdAt", profile.createdAt)
                    put("updatedAt", profile.updatedAt)
                    put("expiresAt", profile.expiresAt)
                    put(
                        "durationDays",
                        normalizeDurationDays(profile.durationDays),
                    )
                    if (profile.mode == SiteMode.CUSTOM) {
                        put("levels", buildJsonObject {
                            profile.levels.forEach { (action, level) ->
                                put(action.name, level.name)
                            }
                        })
                    }
                })
            }
        }.toString()

    fun decode(raw: String?): List<SitePermissionProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching {
            Json.parseToJsonElement(raw) as? JsonArray
        }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val host = (obj["host"] as? JsonPrimitive)?.contentOrNull
                ?.let { HostFamily.bare(it) }
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val mode = SiteMode.fromName(
                (obj["mode"] as? JsonPrimitive)?.contentOrNull,
            ) ?: return@mapNotNull null
            val levelsObj = obj["levels"] as? JsonObject
            val custom = if (mode == SiteMode.CUSTOM) {
                SiteAction.entries.associateWith { action ->
                    PermissionLevel.fromName(
                        (levelsObj?.get(action.name) as? JsonPrimitive)
                            ?.contentOrNull,
                    ) ?: SiteModeTable.levels(SiteMode.BALANCED)
                        .getValue(action)
                }
            } else {
                null
            }
            val createdAt = (obj["createdAt"] as? JsonPrimitive)
                ?.longOrNull ?: 0L
            val updatedAt = (obj["updatedAt"] as? JsonPrimitive)
                ?.longOrNull ?: 0L
            val expiresAt = (obj["expiresAt"] as? JsonPrimitive)
                ?.longOrNull ?: 0L
            val storedDuration =
                (obj["durationDays"] as? JsonPrimitive)?.intOrNull
            SitePermissionProfile(
                host = host,
                mode = mode,
                customLevels = custom,
                includeSubdomains =
                    (obj["includeSubdomains"] as? JsonPrimitive)
                        ?.booleanOrNull ?: true,
                createdAt = createdAt,
                updatedAt = updatedAt,
                expiresAt = expiresAt,
                durationDays = if (storedDuration != null) {
                    normalizeDurationDays(storedDuration)
                } else {
                    inferDurationDays(updatedAt, expiresAt)
                },
            )
        }.sortedBy { it.host }
    }
}

enum class SiteGateDecision {
    ALLOW,
    ASK_NEW_SITE,
    ASK_THIS_TURN_GROUP,
    ASK_ONCE,
    BLOCK,
}

object SiteGate {
    fun decide(
        profile: SitePermissionProfile?,
        action: SiteAction,
        turnGranted: Boolean,
        now: Long,
    ): SiteGateDecision {
        if (profile == null || profile.isExpired(now)) {
            return SiteGateDecision.ASK_NEW_SITE
        }
        return when (profile.level(action)) {
            PermissionLevel.THIS_SITE -> SiteGateDecision.ALLOW
            PermissionLevel.THIS_TURN ->
                if (turnGranted) {
                    SiteGateDecision.ALLOW
                } else {
                    SiteGateDecision.ASK_THIS_TURN_GROUP
                }
            PermissionLevel.ONCE -> SiteGateDecision.ASK_ONCE
            PermissionLevel.BLOCK -> SiteGateDecision.BLOCK
        }
    }
}

data class TurnGrantKey(
    val conversationId: String,
    val turnId: String,
)

class TurnGrantStore {
    private data class Grant(
        val profileHost: String,
        val includeSubdomains: Boolean,
        val actions: Set<SiteAction>,
    )

    private val grants = mutableMapOf<TurnGrantKey, MutableList<Grant>>()

    @Synchronized
    fun grant(
        key: TurnGrantKey,
        profile: SitePermissionProfile,
        actions: Collection<SiteAction>,
    ) {
        if (actions.isEmpty()) return
        val list = grants.getOrPut(key) { mutableListOf() }
        list.removeAll {
            HostFamily.bare(it.profileHost) ==
                HostFamily.bare(profile.host)
        }
        list += Grant(
            profileHost = HostFamily.bare(profile.host),
            includeSubdomains = profile.includeSubdomains,
            actions = actions.toSet(),
        )
        val keys = grants.keys.toList()
        if (keys.size > MAX_KEYS) {
            keys.dropLast(MAX_KEYS).forEach { grants.remove(it) }
        }
    }

    @Synchronized
    fun has(
        key: TurnGrantKey,
        host: String,
        action: SiteAction,
    ): Boolean {
        val target = HostFamily.bare(host)
        return grants[key].orEmpty().any { grant ->
            action in grant.actions &&
                (target == grant.profileHost ||
                    grant.includeSubdomains &&
                    target.endsWith(".${grant.profileHost}"))
        }
    }

    @Synchronized
    fun clear(key: TurnGrantKey) {
        grants.remove(key)
    }

    private companion object {
        const val MAX_KEYS = 32
    }
}

enum class FixedAskKind(val label: String) {
    PAYMENT("Payment"),
    DELETION("Deletion"),
    TRANSFER("Transfer"),
}

object FixedAskClassifier {
    private val paymentLabels = setOf(
        "pay", "pay now", "payment", "make payment",
        "confirm payment", "complete payment",
        "thanh toán", "thanh toan",
    )
    private val transferLabels = setOf(
        "transfer", "send money", "wire transfer",
        "chuyển tiền", "chuyen tien",
    )
    private val deletionLabels = setOf(
        "delete", "delete account", "remove account",
        "close account", "deactivate account",
        "xóa", "xoá", "xóa tài khoản", "xoá tài khoản",
    )
    private val paymentPhrases = listOf(
        "confirm payment", "make payment", "pay now",
        "thanh toán",
    )
    private val transferPhrases = listOf(
        "send money", "wire transfer", "chuyển tiền",
    )
    private val deletionPhrases = listOf(
        "delete account", "remove account", "close account",
        "deactivate account", "xóa tài khoản", "xoá tài khoản",
    )

    fun classify(ctx: ActionContext): FixedAskKind? {
        val label = WebConventionTable.foldLabel(ctx.label)
        if (label in paymentLabels ||
            paymentPhrases.any { it in label }
        ) {
            return FixedAskKind.PAYMENT
        }
        if (label in transferLabels ||
            transferPhrases.any { it in label }
        ) {
            return FixedAskKind.TRANSFER
        }
        if (label in deletionLabels ||
            deletionPhrases.any { it in label }
        ) {
            return FixedAskKind.DELETION
        }
        val context = (ctx.formAction + " " + ctx.pagePath)
            .lowercase()
        if (ctx.action == "enter" || ctx.type.lowercase() == "submit") {
            when {
                Regex("(^|[/_\\-])(pay|payment)($|[/_\\-?])")
                    .containsMatchIn(context) ->
                    return FixedAskKind.PAYMENT
                Regex("(^|[/_\\-])(transfer|send-money)($|[/_\\-?])")
                    .containsMatchIn(context) ->
                    return FixedAskKind.TRANSFER
                Regex("(^|[/_\\-])(delete|remove-account)($|[/_\\-?])")
                    .containsMatchIn(context) ->
                    return FixedAskKind.DELETION
            }
        }
        val words = label.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
        return when {
            "pay" in words || "payment" in words ->
                FixedAskKind.PAYMENT
            "transfer" in words -> FixedAskKind.TRANSFER
            "delete" in words -> FixedAskKind.DELETION
            else -> null
        }
    }

    fun actionFor(ctx: ActionContext): SiteAction {
        val type = ctx.type.lowercase().trim()
        val role = ctx.role.lowercase().trim()
        val sendLike = WebConventionTable.isSendLabel(ctx.label) ||
            ctx.action == "enter" ||
            type == "submit" || type == "image" ||
            ctx.inForm && (role == "button" || type == "button") &&
            WebConventionTable.isSendLabel(ctx.label)
        return if (sendLike) SiteAction.SEND else SiteAction.CLICK
    }
}
