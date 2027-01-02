package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.BrowserStore
import com.example.byokchat.browser.SitePermissionEntry
import com.example.byokchat.browser.SitePermissionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserChromeLogicTest {

    @Test
    fun settingsGroupsAreBasicsAdvancedAgentWithTroubleTurnOff() {
        val groups = BrowserSettingsHierarchy.groups
        assertEquals(listOf("Basics", "Advanced", "Agent"), groups.map { it.title })
        assertEquals(
            listOf(
                BrowserSettingsPage.SEARCH_ENGINE,
                BrowserSettingsPage.PRIVACY,
                BrowserSettingsPage.MEDIA,
                BrowserSettingsPage.DOWNLOADS,
            ),
            groups[0].pages,
        )
        assertEquals(
            listOf(
                BrowserSettingsPage.HOMEPAGE,
                BrowserSettingsPage.TABS,
                BrowserSettingsPage.DISPLAY,
                BrowserSettingsPage.USER_AGENT,
                BrowserSettingsPage.TROUBLE,
            ),
            groups[1].pages,
        )
        assertEquals(
            listOf(
                BrowserSettingsPage.BROWSER_PREVIEW,
                BrowserSettingsPage.AGENT_PERMISSIONS,
                BrowserSettingsPage.AGENT_DOWNLOADS,
                BrowserSettingsPage.TYPING,
                BrowserSettingsPage.AGENT_EFFICIENCY,
                BrowserSettingsPage.AGENT_LOG,
            ),
            groups[2].pages,
        )
        assertEquals("Agent efficiency", BrowserSettingsPage.AGENT_EFFICIENCY.title)
        assertEquals(
            BrowserSettingsPage.ROOT,
            BrowserSettingsHierarchy.parentOf(BrowserSettingsPage.AGENT_EFFICIENCY),
        )
        val allTitles = groups.flatMap { it.pages }.map { it.title }
        assertTrue(allTitles.none { it.contains("Verification") })
        assertTrue("Trouble? Turn this off 👉" in allTitles)
        assertTrue("Agent log" in allTitles)
        assertTrue("Action checker" !in allTitles)
        assertEquals(
            listOf(
                BrowserSettingsPage.AGENT_SITES,
                BrowserSettingsPage.AGENT_FIELD_RULES,
                BrowserSettingsPage.SAVED_SCRIPTS,
            ),
            BrowserSettingsHierarchy.agentPermissionPages,
        )
        assertTrue(
            BrowserSettingsPage.SAVED_SCRIPTS in
                BrowserSettingsHierarchy.agentPermissionPages,
        )
        assertTrue(allTitles.none { it.contains("Browser log") })
        assertTrue(allTitles.none { it.contains("Typing log") })
    }

    @Test
    fun settingsBackGoesOneLevelUp() {
        for (page in BrowserSettingsHierarchy.agentPermissionPages) {
            assertEquals(
                BrowserSettingsPage.AGENT_PERMISSIONS,
                BrowserSettingsHierarchy.parentOf(page),
            )
        }
        assertEquals(
            BrowserSettingsPage.ROOT,
            BrowserSettingsHierarchy.parentOf(BrowserSettingsPage.AGENT_PERMISSIONS),
        )
        assertEquals(
            BrowserSettingsPage.ROOT,
            BrowserSettingsHierarchy.parentOf(BrowserSettingsPage.PRIVACY),
        )
        assertEquals(
            BrowserSettingsPage.ROOT,
            BrowserSettingsHierarchy.parentOf(BrowserSettingsPage.ROOT),
        )
    }

    @Test
    fun privacySubScreensBackToPrivacy() {
        for (page in BrowserSettingsHierarchy.privacyPages) {
            assertEquals(
                BrowserSettingsPage.PRIVACY,
                BrowserSettingsHierarchy.parentOf(page),
            )
        }
        assertEquals(
            BrowserSettingsPage.FILTER_LISTS,
            BrowserSettingsHierarchy.parentOf(
                BrowserSettingsPage.USER_FILTERS,
            ),
        )
        assertEquals(
            "Sites using Normal rules",
            BrowserSettingsPage.SITES_NORMAL_RULES.title,
        )
        val titles = BrowserSettingsPage.entries.map { it.title }
        assertTrue(titles.none { it.contains("Safe Browsing") })
        assertTrue(titles.none { it.contains("log", ignoreCase = true) && it.contains("Pop") })
    }

    fun sitePermissionsGroupByKindForPerSiteRevoke() {
        val entries = listOf(
            SitePermissionEntry("b.com", SitePermissionKind.CAMERA, true, "normal"),
            SitePermissionEntry("a.com", SitePermissionKind.CAMERA, false, "normal"),
            SitePermissionEntry("a.com", SitePermissionKind.LOCATION, true, "normal"),
        )
        val grouped = sitePermissionsByKind(entries)
        assertEquals(
            listOf(SitePermissionKind.CAMERA, SitePermissionKind.LOCATION),
            grouped.map { it.first },
        )
        assertEquals(listOf("a.com", "b.com"), grouped[0].second.map { it.host })
        assertTrue(sitePermissionsByKind(emptyList()).isEmpty())
    }

    @Test
    fun revokeRemovesOnlyThatHostKindAndProfile() {
        val entries = listOf(
            SitePermissionEntry("a.com", SitePermissionKind.CAMERA, true, "normal"),
            SitePermissionEntry("a.com", SitePermissionKind.CAMERA, true, "incognito"),
            SitePermissionEntry("a.com", SitePermissionKind.LOCATION, true, "normal"),
            SitePermissionEntry("b.com", SitePermissionKind.CAMERA, true, "normal"),
        )
        val left = BrowserStore.permissionsAfterRevoke(
            entries, "A.com", SitePermissionKind.CAMERA, "normal",
        )
        assertEquals(3, left.size)
        assertTrue(left.none {
            it.host == "a.com" && it.kind == SitePermissionKind.CAMERA &&
                it.profile == "normal"
        })
        assertTrue(left.any { it.profile == "incognito" })
        assertTrue(left.any { it.kind == SitePermissionKind.LOCATION })
        assertTrue(left.any { it.host == "b.com" })
    }

    @Test
    fun closedMenuSheetTravelsWholeFootprintClearOfBottomBar() {
        val footprint = 900 + 156 + 72
        assertEquals(
            footprint + 48,
            BrowserMenuSheet.offsetPx(0f, footprint, clearancePx = 48),
        )
        assertEquals(0, BrowserMenuSheet.offsetPx(1f, footprint, clearancePx = 48))
        assertEquals(
            (footprint + 48) / 2,
            BrowserMenuSheet.offsetPx(0.5f, footprint, clearancePx = 48),
        )
        assertEquals(120, BrowserMenuSheet.offsetPx(1f, footprint, dragYPx = 120f))
        assertEquals(0, BrowserMenuSheet.offsetPx(1f, footprint, dragYPx = -50f))
        assertEquals(52, BrowserMenuSheet.BOTTOM_BAR_DP)
        assertEquals(false, BrowserMenuSheet.interactive(false))
        assertEquals(true, BrowserMenuSheet.interactive(true))
    }

    @Test
    fun menuSheetReleaseClosesOnDistanceOrFlingVelocity() {
        val pos = 96f
        val vel = 400f
        assertTrue(BrowserMenuSheet.shouldCloseOnRelease(120f, 0f, pos, vel))
        assertTrue(BrowserMenuSheet.shouldCloseOnRelease(20f, 900f, pos, vel))
        assertFalse(BrowserMenuSheet.shouldCloseOnRelease(20f, 100f, pos, vel))
        assertFalse(BrowserMenuSheet.shouldCloseOnRelease(20f, -900f, pos, vel))
    }

    @Test
    fun swipeNeedsThresholdAndDominantAxis() {
        val t = 100f
        assertNull(BrowserGestures.classify(50f, 0f, t))
        assertNull(BrowserGestures.classify(0f, 0f, t))
        assertEquals(BrowserSwipe.LEFT, BrowserGestures.classify(-150f, 20f, t))
        assertEquals(BrowserSwipe.RIGHT, BrowserGestures.classify(150f, -20f, t))
        assertEquals(BrowserSwipe.DOWN, BrowserGestures.classify(10f, 150f, t))
        assertEquals(BrowserSwipe.UP, BrowserGestures.classify(-10f, -150f, t))
        assertNull(BrowserGestures.classify(150f, 140f, t))
        assertNull(BrowserGestures.classify(140f, 150f, t))
    }

    @Test
    fun adjacentTabClampsAtEnds() {
        val ids = listOf("a", "b", "c")
        assertEquals("b", BrowserGestures.adjacentTabId(ids, "a", BrowserSwipe.LEFT))
        assertEquals("b", BrowserGestures.adjacentTabId(ids, "c", BrowserSwipe.RIGHT))
        assertNull(BrowserGestures.adjacentTabId(ids, "c", BrowserSwipe.LEFT))
        assertNull(BrowserGestures.adjacentTabId(ids, "a", BrowserSwipe.RIGHT))
        assertNull(BrowserGestures.adjacentTabId(ids, "b", BrowserSwipe.DOWN))
        assertNull(BrowserGestures.adjacentTabId(ids, null, BrowserSwipe.LEFT))
        assertNull(BrowserGestures.adjacentTabId(emptyList(), "a", BrowserSwipe.LEFT))
    }

    @Test
    fun statusModesFollowRunAndWebState() {
        val sleeping = AgentStatus.mode(
            agentRunActive = false, taskActive = false,
            ownership = BrowserOwnership.Paused, takeoverActive = false,
        )
        assertEquals(AgentStatusMode.SLEEPING, sleeping)
        assertEquals(false, AgentStatus.stopVisible(sleeping))
        val working = AgentStatus.mode(
            agentRunActive = true, taskActive = false,
            ownership = BrowserOwnership.Paused, takeoverActive = false,
        )
        assertEquals(AgentStatusMode.WORKING, working)
        assertEquals(true, AgentStatus.stopVisible(working))
        assertEquals(
            AgentStatusMode.WORKING_WEB,
            AgentStatus.mode(true, true, BrowserOwnership.Paused, false),
        )
        assertEquals(
            AgentStatusMode.WORKING_WEB,
            AgentStatus.mode(true, true, BrowserOwnership.AgentDriving, false),
        )
        assertEquals(
            AgentStatusMode.WORKING_WEB,
            AgentStatus.mode(false, true, BrowserOwnership.CheckingChanges, false),
        )
        val pausing = AgentStatus.mode(
            agentRunActive = true, taskActive = true,
            ownership = BrowserOwnership.UserDriving, takeoverActive = true,
        )
        assertEquals(AgentStatusMode.PAUSING, pausing)
        assertEquals(false, AgentStatus.stopVisible(pausing))
        assertEquals(
            AgentStatusMode.SLEEPING,
            AgentStatus.mode(false, false, BrowserOwnership.UserDriving, false),
        )
        assertEquals(
            AgentStatusMode.SLEEPING,
            AgentStatus.mode(false, false, BrowserOwnership.AgentDriving, false),
        )
        assertEquals(
            AgentStatusMode.SLEEPING,
            AgentStatus.mode(false, false, BrowserOwnership.CheckingChanges, false),
        )
        assertEquals(
            AgentStatusMode.WORKING,
            AgentStatus.mode(true, false, BrowserOwnership.AgentDriving, false),
        )
        assertEquals(
            AgentStatusMode.WORKING,
            AgentStatus.mode(true, false, BrowserOwnership.CheckingChanges, false),
        )
    }

    @Test
    fun statusWordsRotateAndWrap() {
        assertEquals("I'm sleeping 😴", AgentStatus.wordAt(AgentStatusMode.SLEEPING, 0))
        assertEquals(
            AgentStatus.wordAt(AgentStatusMode.SLEEPING, 0),
            AgentStatus.wordAt(AgentStatusMode.SLEEPING, 7),
        )
        assertEquals(
            AgentStatus.workingWords[1],
            AgentStatus.wordAt(AgentStatusMode.WORKING, 1),
        )
        assertEquals(
            AgentStatus.workingWords[0],
            AgentStatus.wordAt(
                AgentStatusMode.WORKING, AgentStatus.workingWords.size,
            ),
        )
        assertEquals("I'm pausing ⏸️", AgentStatus.wordAt(AgentStatusMode.PAUSING, 7))
        assertTrue(AgentStatus.workingWords.size >= 20)
        assertTrue(AgentStatus.webWords.size >= 20)
        for (word in AgentStatus.workingWords + AgentStatus.webWords) {
            assertTrue(word, word.startsWith("I'm ") && word.contains("ing "))
        }
        val actionVerbs = listOf(
            "clicking", "scrolling", "typing", "tapping", "zooming",
            "reading", "searching", "navigating", "opening", "watching",
            "loading", "cooking", "brewing", "scribbling", "juggling",
        )
        for (word in AgentStatus.workingWords + AgentStatus.webWords) {
            for (verb in actionVerbs) {
                assertTrue("$word must not claim $verb", !word.contains(verb))
            }
        }
        assertEquals(4000L, AgentStatus.ROTATION_MS)
        assertEquals(0, AgentStatus.tickAt(0))
        assertEquals(0, AgentStatus.tickAt(3999))
        assertEquals(1, AgentStatus.tickAt(4000))
        assertEquals(2, AgentStatus.tickAt(8000))
        assertEquals(
            AgentStatus.workingWords.last(),
            AgentStatus.wordAt(AgentStatusMode.WORKING, -1),
        )
    }

    @Test
    fun pullToReloadNeedsOverscrollAndResistedDistance() {
        val threshold = 100f
        fun reload(
            resisted: Float = 120f,
            rawDy: Float = 240f,
            rawDx: Float = 10f,
            overscrolled: Boolean = true,
            loading: Boolean = false,
            enabled: Boolean = true,
        ) = PullToReloadPolicy.shouldReload(
            resistedPullPx = resisted,
            rawDyPx = rawDy, rawDxPx = rawDx,
            thresholdPx = threshold,
            overscrolledAtTop = overscrolled,
            loading = loading, enabled = enabled,
        )
        assertTrue(reload())
        assertFalse(reload(resisted = 99f))
        assertFalse(reload(overscrolled = false))
        assertTrue(reload(rawDx = 200f))
        assertFalse(reload(rawDx = 240f))
        assertFalse(reload(loading = true))
        assertFalse(reload(enabled = false))
    }

    @Test
    fun pullToReloadCancelsOnlyBelowThreshold() {
        val threshold = 100f
        assertFalse(
            PullToReloadPolicy.shouldReload(
                resistedPullPx = 75f,
                rawDyPx = 150f, rawDxPx = 0f,
                thresholdPx = threshold,
                overscrolledAtTop = true,
                loading = false, enabled = true,
            ),
        )
        assertTrue(
            PullToReloadPolicy.shouldReload(
                resistedPullPx = 105f,
                rawDyPx = 210f, rawDxPx = 0f,
                thresholdPx = threshold,
                overscrolledAtTop = true,
                loading = false, enabled = true,
            ),
        )
    }

    @Test
    fun pullToReloadAccumulatesWithResistanceAndPerUpdateCap() {
        val threshold = 90f
        assertEquals(
            25f,
            PullToReloadPolicy.accumulateResistedPullPx(
                0f, 50f, threshold,
            ),
            0.001f,
        )
        assertEquals(
            30f,
            PullToReloadPolicy.accumulateResistedPullPx(
                0f, 1000f, threshold,
            ),
            0.001f,
        )
        assertEquals(
            20f,
            PullToReloadPolicy.accumulateResistedPullPx(
                50f, -1000f, threshold,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            PullToReloadPolicy.accumulateResistedPullPx(
                10f, -1000f, threshold,
            ),
            0.001f,
        )
    }

    @Test
    fun pullToReloadResistanceCapsIndicator() {
        assertEquals(
            50f,
            PullToReloadPolicy.resistedPullPx(100f, 100f),
            0.001f,
        )
        assertEquals(
            0f,
            PullToReloadPolicy.resistedPullPx(-100f, 100f),
            0.001f,
        )
        assertEquals(
            150f,
            PullToReloadPolicy.resistedPullPx(1000f, 100f),
            0.001f,
        )
    }

    @Test
    fun minimizedApprovalKeepsSelectionAndOffset() {
        val state = MinimizedApprovalState()
        val choice = SiteModeChoiceState(
            com.example.byokchat.browser.SiteMode.BALANCED,
            null,
            true,
        )
        choice.selectedMode =
            com.example.byokchat.browser.SiteMode.STRICT
        choice.includeSubdomains = false
        choice.modifying = true
        state.minimize("site-1")
        state.offsetX = 40f
        state.offsetY = -80f
        assertTrue(state.isMinimized("site-1"))
        state.restore("site-1")
        assertFalse(state.isMinimized("site-1"))
        assertEquals(
            com.example.byokchat.browser.SiteMode.STRICT,
            choice.selectedMode,
        )
        assertFalse(choice.includeSubdomains)
        assertTrue(choice.modifying)
        assertEquals(40f, state.offsetX)
        assertEquals(-80f, state.offsetY)
    }
}
