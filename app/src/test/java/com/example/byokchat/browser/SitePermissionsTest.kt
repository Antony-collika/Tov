package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SitePermissionsTest {

    @Test
    fun modeTableMatchesApprovedMockup() {
        assertTrue(
            SiteModeTable.levels(SiteMode.RELAXED).values
                .all { it == PermissionLevel.THIS_SITE },
        )
        val balanced = SiteModeTable.levels(SiteMode.BALANCED)
        listOf(
            SiteAction.ACCESS, SiteAction.CLICK,
            SiteAction.FILL, SiteAction.SEND,
        ).forEach {
            assertEquals(PermissionLevel.THIS_SITE, balanced[it])
        }
        listOf(
            SiteAction.UPLOAD, SiteAction.DOWNLOAD,
            SiteAction.SCRIPTS, SiteAction.CLOSE_TAB,
        ).forEach {
            assertEquals(PermissionLevel.THIS_TURN, balanced[it])
        }
        val strict = SiteModeTable.levels(SiteMode.STRICT)
        listOf(
            SiteAction.ACCESS, SiteAction.CLICK, SiteAction.FILL,
            SiteAction.SEND, SiteAction.CLOSE_TAB,
        ).forEach {
            assertEquals(PermissionLevel.THIS_TURN, strict[it])
        }
        listOf(
            SiteAction.UPLOAD, SiteAction.DOWNLOAD, SiteAction.SCRIPTS,
        ).forEach {
            assertEquals(PermissionLevel.ONCE, strict[it])
        }
    }

    @Test
    fun editedLevelBecomesCustom() {
        val edited = SiteModeTable.levels(SiteMode.BALANCED) +
            (SiteAction.UPLOAD to PermissionLevel.BLOCK)
        assertEquals(SiteMode.CUSTOM, SiteModeTable.modeFor(edited))
        assertEquals(
            SiteMode.BALANCED,
            SiteModeTable.modeFor(SiteModeTable.levels(SiteMode.BALANCED)),
        )
    }

    @Test
    fun thisTurnGrantEndsWithTurnAndCoversGroup() {
        val store = TurnGrantStore()
        val profile = SitePermissionProfile(
            host = "example.com",
            mode = SiteMode.BALANCED,
            includeSubdomains = true,
            expiresAt = Long.MAX_VALUE,
        )
        val turnOne = TurnGrantKey("conversation", "turn-1")
        val turnTwo = TurnGrantKey("conversation", "turn-2")
        store.grant(turnOne, profile, profile.thisTurnActions())
        assertTrue(store.has(turnOne, "example.com", SiteAction.UPLOAD))
        assertTrue(store.has(turnOne, "m.example.com", SiteAction.DOWNLOAD))
        assertFalse(store.has(turnTwo, "example.com", SiteAction.UPLOAD))
        assertEquals(
            SiteGateDecision.ASK_THIS_TURN_GROUP,
            SiteGate.decide(profile, SiteAction.UPLOAD, false, 0L),
        )
        assertEquals(
            SiteGateDecision.ALLOW,
            SiteGate.decide(profile, SiteAction.UPLOAD, true, 0L),
        )
    }

    @Test
    fun onceAsksEveryTimeAndBlockBlocks() {
        val once = SitePermissionProfile(
            host = "example.com",
            mode = SiteMode.STRICT,
            expiresAt = Long.MAX_VALUE,
        )
        assertEquals(
            SiteGateDecision.ASK_ONCE,
            SiteGate.decide(once, SiteAction.UPLOAD, true, 0L),
        )
        val blocked = SitePermissionProfile(
            host = "example.com",
            mode = SiteMode.CUSTOM,
            customLevels = SiteModeTable.levels(SiteMode.BALANCED) +
                (SiteAction.CLICK to PermissionLevel.BLOCK),
            expiresAt = Long.MAX_VALUE,
        )
        assertEquals(
            SiteGateDecision.BLOCK,
            SiteGate.decide(blocked, SiteAction.CLICK, true, 0L),
        )
    }

    @Test
    fun subdomainCoverageFollowsCheckbox() {
        val withSubdomains = SitePermissionProfile(
            host = "example.com",
            mode = SiteMode.BALANCED,
            includeSubdomains = true,
            expiresAt = Long.MAX_VALUE,
        )
        val without = withSubdomains.copy(includeSubdomains = false)
        assertTrue(withSubdomains.covers("m.example.com"))
        assertTrue(withSubdomains.covers("www.example.com"))
        assertFalse(without.covers("m.example.com"))
        assertTrue(without.covers("www.example.com"))
        assertFalse(withSubdomains.covers("example.com.evil.test"))
    }

    @Test
    fun expiredProfileAsksAsNewSite() {
        val profile = SitePermissionProfile(
            host = "example.com",
            mode = SiteMode.RELAXED,
            expiresAt = 100L,
        )
        assertNull(
            SitePermissionProfiles.find(
                listOf(profile), "example.com", now = 100L,
            ),
        )
        assertEquals(
            SiteGateDecision.ASK_NEW_SITE,
            SiteGate.decide(profile, SiteAction.ACCESS, true, 100L),
        )
    }

    @Test
    fun durationDefaultsToThirtyDays() {
        assertEquals(30, SitePermissionProfiles.DEFAULT_DURATION_DAYS)
        assertEquals(
            30,
            SitePermissionProfiles.normalizeDurationDays(45),
        )
        assertEquals(
            60,
            SitePermissionProfiles.normalizeDurationDays(60),
        )
        assertEquals(
            30L * 24 * 60 * 60 * 1000,
            SitePermissionProfiles.expiryFrom(0L, 30),
        )
    }

    @Test
    fun profileRoundTripKeepsCustomTable() {
        val profile = SitePermissionProfile(
            host = "www.example.com",
            mode = SiteMode.CUSTOM,
            customLevels = SiteModeTable.levels(SiteMode.STRICT) +
                (SiteAction.ACCESS to PermissionLevel.BLOCK),
            includeSubdomains = false,
            createdAt = 1L,
            updatedAt = 2L,
            expiresAt = 3L,
        )
        val decoded = SitePermissionProfiles.decode(
            SitePermissionProfiles.encode(listOf(profile)),
        ).single()
        assertEquals("example.com", decoded.host)
        assertEquals(SiteMode.CUSTOM, decoded.mode)
        assertEquals(
            PermissionLevel.BLOCK,
            decoded.level(SiteAction.ACCESS),
        )
        assertFalse(decoded.includeSubdomains)
        assertEquals(3L, decoded.expiresAt)
    }

    @Test
    fun profileRoundTripKeepsOwnDuration() {
        val profile = SitePermissionProfile(
            host = "example.com",
            mode = SiteMode.BALANCED,
            createdAt = 1_000L,
            updatedAt = 1_000L,
            expiresAt = SitePermissionProfiles.expiryFrom(1_000L, 90),
            durationDays = 90,
        )
        val decoded = SitePermissionProfiles.decode(
            SitePermissionProfiles.encode(listOf(profile)),
        ).single()
        assertEquals(90, decoded.durationDays)
        assertEquals(profile.expiresAt, decoded.expiresAt)
    }

    @Test
    fun legacyProfileInfersNearestDuration() {
        val day = 24L * 60 * 60 * 1000
        fun legacy(spanDays: Long): Int =
            SitePermissionProfiles.decode(
                "[{\"host\":\"example.com\",\"mode\":\"BALANCED\"," +
                    "\"includeSubdomains\":true,\"createdAt\":1000," +
                    "\"updatedAt\":1000,\"expiresAt\":" +
                    (1_000L + spanDays * day) + "}]",
            ).single().durationDays
        assertEquals(30, legacy(29))
        assertEquals(60, legacy(58))
        assertEquals(90, legacy(91))
        assertEquals(
            30,
            SitePermissionProfiles.inferDurationDays(0L, 0L),
        )
        assertEquals(
            30,
            SitePermissionProfiles.inferDurationDays(5_000L, 4_000L),
        )
    }

    @Test
    fun fixedAskOnlyPaymentDeletionTransfer() {
        fun ctx(label: String) = ActionContext(
            host = "shop.example",
            action = "click",
            label = label,
            type = "submit",
            inForm = true,
        )
        assertEquals(
            FixedAskKind.PAYMENT,
            FixedAskClassifier.classify(ctx("Pay now")),
        )
        assertEquals(
            FixedAskKind.DELETION,
            FixedAskClassifier.classify(ctx("Delete account")),
        )
        assertEquals(
            FixedAskKind.TRANSFER,
            FixedAskClassifier.classify(ctx("Transfer")),
        )
        listOf(
            "Checkout", "Place order", "Subscribe", "Book now",
            "Donate", "Withdraw", "Gases",
        ).forEach { label ->
            assertNull(label, FixedAskClassifier.classify(ctx(label)))
        }
    }

    @Test
    fun checkoutUsesSendAndUnknownButtonUsesClick() {
        val checkout = ActionContext(
            host = "shop.example",
            action = "click",
            label = "Checkout",
            type = "submit",
            inForm = true,
        )
        assertEquals(
            SiteAction.SEND,
            FixedAskClassifier.actionFor(checkout),
        )
        val gases = ActionContext(
            host = "shop.example",
            action = "click",
            label = "Gases",
            type = "button",
            role = "button",
            inForm = true,
        )
        assertEquals(
            SiteAction.CLICK,
            FixedAskClassifier.actionFor(gases),
        )
        val send = gases.copy(label = "Send")
        assertEquals(
            SiteAction.SEND,
            FixedAskClassifier.actionFor(send),
        )
    }
}
