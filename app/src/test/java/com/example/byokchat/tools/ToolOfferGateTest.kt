package com.example.byokchat.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolOfferGateTest {
    private val all = listOf("web.search", "fs.manage", "sub.wake", "sub.send", "sub.stop", "ask.user")

    @Test
    fun mainGateAppliesManageToolsSelectionAndBranchRules() {
        val result = ToolOfferGate.effectiveUids(
            allUids = all,
            selectedUids = listOf("web.search", "fs.manage", "sub.wake", "sub.send", "sub.stop"),
            audience = ToolAudience.MAIN,
            modeForUid = { if (it == "fs.manage") ToolMode.OFF else ToolMode.AUTO },
            availableForUid = { true },
        )
        assertEquals(listOf("web.search", "sub.stop"), result)
    }

    @Test
    fun subGateAppliesManageToolsSelectionBranchAndWorkspaceRules() {
        val result = ToolOfferGate.effectiveUids(
            allUids = all,
            selectedUids = all,
            audience = ToolAudience.SUB,
            modeForUid = { if (it == "web.search") ToolMode.OFF else ToolMode.AUTO },
            availableForUid = { it != "ask.user" },
            needsWorkspaceForUid = { it == "fs.manage" },
            hasWorkspaceFolder = false,
        )
        assertEquals(listOf("sub.wake", "sub.send"), result)
    }

    @Test
    fun unavailableToolsAreNotOffered() {
        val result = ToolOfferGate.effectiveUids(
            allUids = all,
            selectedUids = listOf("web.search"),
            audience = ToolAudience.MAIN,
            modeForUid = { ToolMode.AUTO },
            availableForUid = { false },
        )
        assertEquals(emptyList<String>(), result)
    }
}
