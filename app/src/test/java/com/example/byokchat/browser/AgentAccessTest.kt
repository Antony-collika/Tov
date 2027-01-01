package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAccessTest {

    private fun rule(label: String, action: FieldRuleAction) =
        FieldFillingRule("id-$label-$action", label, action)

    @Test
    fun priorityLockedNeverAskSiteDefault() {
        val email = FieldIdentity(label = "Email", type = "email")
        val locked = email.copy(lockedKind = "identity")
        assertEquals(
            FillGateDecision.LOCKED,
            FieldFillingRules.decide(
                locked,
                listOf(rule("Email", FieldRuleAction.ALLOW_ON_APPROVED_SITES)),
                siteGranted = true,
            ).decision,
        )
        assertEquals(
            FillGateDecision.NEVER,
            FieldFillingRules.decide(
                email,
                listOf(
                    rule("Email", FieldRuleAction.ASK_EVERY_TIME),
                    rule("Email", FieldRuleAction.NEVER_FILL),
                ),
                siteGranted = true,
            ).decision,
        )
        assertEquals(
            FillGateDecision.ASK,
            FieldFillingRules.decide(
                email,
                listOf(rule("Email", FieldRuleAction.ASK_EVERY_TIME)),
                siteGranted = true,
            ).decision,
        )
        assertEquals(
            FillGateDecision.ALLOW,
            FieldFillingRules.decide(email, emptyList(), siteGranted = true)
                .decision,
        )
        assertEquals(
            FillGateDecision.ASK,
            FieldFillingRules.decide(email, emptyList(), siteGranted = false)
                .decision,
        )
    }

    @Test
    fun siteGrantCoversEveryNonLockedFieldKind() {
        val identities = listOf(
            FieldIdentity(label = "Email", type = "email"),
            FieldIdentity(label = "Phone", type = "tel"),
            FieldIdentity(label = "Address", type = "text"),
            FieldIdentity(type = "weird-widget"),
            FieldIdentity(label = "Country", type = "select"),
            FieldIdentity(label = "Agree", type = "checkbox"),
            FieldIdentity(label = "Choice", type = "radio"),
            FieldIdentity(label = "Date of birth", type = "date"),
            FieldIdentity(label = "Notes", type = "contenteditable"),
        )
        identities.forEach { identity ->
            assertEquals(
                identity.toString(),
                FillGateDecision.ALLOW,
                FieldFillingRules.decide(
                    identity, emptyList(), siteGranted = true,
                ).decision,
            )
        }
    }

    @Test
    fun allowOnApprovedSitesStillAsksOnNewSite() {
        val email = FieldIdentity(label = "Email", type = "email")
        val rules = listOf(
            rule("Email", FieldRuleAction.ALLOW_ON_APPROVED_SITES),
        )
        assertEquals(
            FillGateDecision.ASK,
            FieldFillingRules.decide(email, rules, siteGranted = false)
                .decision,
        )
        assertEquals(
            FillGateDecision.ALLOW,
            FieldFillingRules.decide(email, rules, siteGranted = true)
                .decision,
        )
    }

    @Test
    fun labelMatchesEveryIdentitySurface() {
        assertTrue(
            FieldFillingRules.matches(
                "Email",
                FieldIdentity(placeholder = "Your email", type = "text"),
            ),
        )
        assertTrue(
            FieldFillingRules.matches(
                "Phone",
                FieldIdentity(name = "phoneNumber", type = "tel"),
            ),
        )
        assertTrue(
            FieldFillingRules.matches(
                "Postal code",
                FieldIdentity(id = "zip-code", type = "text"),
            ),
        )
        assertTrue(
            FieldFillingRules.matches(
                "Date of birth",
                FieldIdentity(autocomplete = "bday", type = "date"),
            ),
        )
        assertTrue(
            FieldFillingRules.matches(
                "Country",
                FieldIdentity(ariaLabel = "Country name", type = "select"),
            ),
        )
        assertTrue(
            FieldFillingRules.matches(
                "Unknown field",
                FieldIdentity(type = "weird-widget"),
            ),
        )
        assertFalse(
            FieldFillingRules.matches(
                "Email",
                FieldIdentity(label = "Search", type = "search"),
            ),
        )
    }

    @Test
    fun rulesCodecAndUpsert() {
        val rules = listOf(
            rule("Email", FieldRuleAction.ASK_EVERY_TIME),
            rule("Phone", FieldRuleAction.NEVER_FILL),
        )
        assertEquals(rules, FieldFillingRules.decode(FieldFillingRules.encode(rules)))
        val updated = FieldFillingRules.upsert(
            rules,
            rule("email", FieldRuleAction.NEVER_FILL),
        )
        assertEquals(2, updated.size)
        assertEquals(FieldRuleAction.NEVER_FILL, updated[0].action)
        assertEquals(rules[0].id, updated[0].id)
    }

    @Test
    fun formApprovalCoversOnlyExactItemsHostAndForm() {
        val email = FillApprovalItem(
            FieldIdentity(
                label = "Email", type = "email",
                formKey = "f1", selector = "#email",
            ),
            "a@example.com",
        )
        val approval = FormFillApproval("example.com", "f1", listOf(email))
        assertTrue(approval.covers("example.com", email))
        assertFalse(approval.covers("other.com", email))
        assertFalse(
            approval.covers(
                "example.com",
                email.copy(value = "b@example.com"),
            ),
        )
        assertFalse(
            approval.covers(
                "example.com",
                FillApprovalItem(
                    FieldIdentity(
                        label = "Name", type = "text",
                        formKey = "f1", selector = "#name",
                    ),
                    "Ada",
                ),
            ),
        )
    }

    private fun script(
        code: String = "return 1",
        sites: List<String> = listOf("example.com"),
        params: List<UserScriptParam> = emptyList(),
    ) = UserScript(
        id = "s1",
        name = "Demo",
        description = "Demo script",
        code = code,
        params = params,
        sites = sites,
        createdAt = 1_000L,
    )

    @Test
    fun scriptApprovalLifecycle() {
        val now = 2_000L
        assertEquals(
            ScriptApprovalState.UNAPPROVED,
            ScriptApproval.state(script(), now),
        )
        val approved = ScriptApproval.approvedCopy(script(), now)
        assertEquals(
            ScriptApprovalState.CURRENT,
            ScriptApproval.state(approved, now),
        )
        assertEquals(
            ScriptApprovalState.CHANGED,
            ScriptApproval.state(approved.copy(code = "return 2"), now),
        )
        assertEquals(
            ScriptApprovalState.CHANGED,
            ScriptApproval.state(
                approved.copy(sites = listOf("other.com")), now,
            ),
        )
        assertEquals(
            ScriptApprovalState.CHANGED,
            ScriptApproval.state(
                approved.copy(
                    params = listOf(
                        UserScriptParam("q", "string", true, "Query"),
                    ),
                ),
                now,
            ),
        )
        assertEquals(
            ScriptApprovalState.EXPIRED,
            ScriptApproval.state(approved, now + ScriptApproval.TTL_MS),
        )
        val revoked = ScriptApproval.revokedCopy(approved)
        assertEquals(
            ScriptApprovalState.REVOKED,
            ScriptApproval.state(revoked, now),
        )
        assertFalse(revoked.enabled)
        assertFalse(revoked.autoRun)
        val reapproved = ScriptApproval.approvedCopy(
            revoked.copy(enabled = true), now + 1,
        )
        assertEquals(
            ScriptApprovalState.CURRENT,
            ScriptApproval.state(reapproved, now + 1),
        )
    }

    @Test
    fun keyGateClassifiesKeys() {
        assertTrue(KeyGate.isEscape("Escape"))
        assertTrue(KeyGate.isEscape("esc"))
        assertFalse(KeyGate.changesValue("Escape"))
        assertFalse(KeyGate.changesValue("Tab"))
        assertFalse(KeyGate.changesValue("Enter"))
        assertTrue(KeyGate.changesValue("Backspace"))
        assertTrue(KeyGate.changesValue("a"))
        assertTrue(KeyGate.changesValue(" "))
    }

    @Test
    fun lockedGateBlocksEveryRoute() {
        for (route in LockedRoute.entries) {
            val message = LockedFieldGate.message(
                route, "password", attempt = 1,
            )
            assertTrue(route.name, message.contains("locked"))
            assertTrue(
                route.name,
                message.contains("blocked attempt 1 of 3"),
            )
        }
        assertTrue(
            LockedFieldGate.message(
                LockedRoute.FILL_FOCUSED, "otp", attempt = 2,
            ).contains("one-time code"),
        )
        assertTrue(
            LockedFieldGate.stopMessage().contains("3 times"),
        )
    }

    @Test
    fun lockedAttemptCounterResetsOnNewRun() {
        val counter = LockedAttemptCounter()
        assertEquals(1, counter.record("run-a"))
        assertEquals(2, counter.record("run-a"))
        assertEquals(3, counter.record("run-a"))
        assertEquals(1, counter.record("run-b"))
        counter.reset("run-c")
        assertEquals(0, counter.attempts)
        assertEquals(1, counter.record("run-c"))
    }

    @Test
    fun lockedGuardJsSnapshotsAndClears() {
        assertTrue(LockedFieldGuard.snapshotJs().contains("__tovLockedFields"))
        val clear = LockedFieldGuard.clearChangedJs("[]")
        assertTrue(clear.contains("sameIdentity"))
        assertTrue(clear.contains("dispatchEvent"))
    }
}
