package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.PrivacyMode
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
    fun settingsGroupsAreBasicsAdvancedAgentWithoutDiagnostics() {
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
            ),
            groups[1].pages,
        )
        assertEquals(
            listOf(
                BrowserSettingsPage.AGENT_PERMISSIONS,
                BrowserSettingsPage.AGENT_DOWNLOADS,
                BrowserSettingsPage.SAVED_SCRIPTS,
                BrowserSettingsPage.TYPING,
                BrowserSettingsPage.AGENT_EFFICIENCY,
                BrowserSettingsPage.AGENT_ACTION_CHECKER,
                BrowserSettingsPage.AGENT_LOG,
            ),
            groups[2].pages,
        )
        // Audit item 5: verification screenshot moved under the
        // short outside name "Agent efficiency" (with Quick batch
        // action inside); no standalone Verification item remains.
        assertEquals("Agent efficiency", BrowserSettingsPage.AGENT_EFFICIENCY.title)
        assertEquals(
            BrowserSettingsPage.ROOT,
            BrowserSettingsHierarchy.parentOf(BrowserSettingsPage.AGENT_EFFICIENCY),
        )
        val allTitles = groups.flatMap { it.pages }.map { it.title }
        assertTrue(allTitles.none { it.contains("Verification") })
        assertTrue(allTitles.none { it.contains("Diagnostics") })
        // Chunk 2: the agent log is a real screen under Agent;
        // the removed diagnostics logs stay gone.
        assertTrue("Agent log" in allTitles)
        // Chunk 3: the action checker switch lives under Agent.
        assertTrue("Action checker" in allTitles)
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
        // No Safe Browsing or pop-up log screen anywhere.
        val titles = BrowserSettingsPage.entries.map { it.title }
        assertTrue(titles.none { it.contains("Safe Browsing") })
        assertTrue(titles.none { it.contains("log", ignoreCase = true) && it.contains("Pop") })
    }

    @Test
    fun forThisSiteAddsStrictRowOnlyInStrictMode() {
        assertEquals(
            listOf("Desktop site", "Block ads on this site"),
            BrowserMenuItems.forThisSiteItems(PrivacyMode.NORMAL),
        )
        assertEquals(
            listOf(
                "Desktop site", "Block ads on this site",
                "Strict for this site",
            ),
            BrowserMenuItems.forThisSiteItems(PrivacyMode.STRICT),
        )
    }

    @Test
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
        // Footprint = sheet content + 52dp bottom bar + nav inset,
        // measured before the bottom padding. Closed offset must be
        // the whole footprint (+ shadow clearance), never only the
        // content height, or the sheet top strip hides the bar.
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
        // Dragging down while open adds to the offset; never negative.
        assertEquals(120, BrowserMenuSheet.offsetPx(1f, footprint, dragYPx = 120f))
        assertEquals(0, BrowserMenuSheet.offsetPx(1f, footprint, dragYPx = -50f))
        assertEquals(52, BrowserMenuSheet.BOTTOM_BAR_DP)
        // Closed sheet takes no touches; open sheet does.
        assertEquals(false, BrowserMenuSheet.interactive(false))
        assertEquals(true, BrowserMenuSheet.interactive(true))
    }

    @Test
    fun menuSheetReleaseClosesOnDistanceOrFlingVelocity() {
        val pos = 96f
        val vel = 400f
        // Slow drag past the distance threshold closes.
        assertTrue(BrowserMenuSheet.shouldCloseOnRelease(120f, 0f, pos, vel))
        // A fast downward fling closes even over a short drag.
        assertTrue(BrowserMenuSheet.shouldCloseOnRelease(20f, 900f, pos, vel))
        // Short slow drag springs back open.
        assertFalse(BrowserMenuSheet.shouldCloseOnRelease(20f, 100f, pos, vel))
        // Upward velocity never closes by itself.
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
        // Diagonal drift fires nothing.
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
        // Idle: sleeping, no Stop.
        val sleeping = AgentStatus.mode(
            agentRunActive = false, taskActive = false,
            ownership = BrowserOwnership.Paused, takeoverActive = false,
        )
        assertEquals(AgentStatusMode.SLEEPING, sleeping)
        assertEquals(false, AgentStatus.stopVisible(sleeping))
        // Run active before any web tool: working, Stop, no lock.
        val working = AgentStatus.mode(
            agentRunActive = true, taskActive = false,
            ownership = BrowserOwnership.Paused, takeoverActive = false,
        )
        assertEquals(AgentStatusMode.WORKING, working)
        assertEquals(true, AgentStatus.stopVisible(working))
        // First web tool / agent driving: web mode.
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
        // Takeover mid-task: pausing, no Stop (Hand back instead).
        val pausing = AgentStatus.mode(
            agentRunActive = true, taskActive = true,
            ownership = BrowserOwnership.UserDriving, takeoverActive = true,
        )
        assertEquals(AgentStatusMode.PAUSING, pausing)
        assertEquals(false, AgentStatus.stopVisible(pausing))
        // User driving with no task is just sleeping.
        assertEquals(
            AgentStatusMode.SLEEPING,
            AgentStatus.mode(false, false, BrowserOwnership.UserDriving, false),
        )
    }

    @Test
    fun statusWordsRotateAndWrap() {
        // Sleeping never rotates on a timer: one fixed phrase per idle
        // stretch (AgentActivityStatus owns the choice).
        assertEquals("I'm sleeping 😴", AgentStatus.wordAt(AgentStatusMode.SLEEPING, 0))
        assertEquals(
            AgentStatus.wordAt(AgentStatusMode.SLEEPING, 0),
            AgentStatus.wordAt(AgentStatusMode.SLEEPING, 7),
        )
        // Thinking phrases still rotate and wrap.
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
        // Generic phrases are contextual thinking only: no concrete
        // page/tool action verbs a real tool call alone may claim.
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
        // Generic rotation is every 4 seconds, shared by both screens.
        assertEquals(4000L, AgentStatus.ROTATION_MS)
        assertEquals(0, AgentStatus.tickAt(0))
        assertEquals(0, AgentStatus.tickAt(3999))
        assertEquals(1, AgentStatus.tickAt(4000))
        assertEquals(2, AgentStatus.tickAt(8000))
        // Negative ticks never crash.
        assertEquals(
            AgentStatus.workingWords.last(),
            AgentStatus.wordAt(AgentStatusMode.WORKING, -1),
        )
    }

    @Test
    fun pullToReloadLockedOnlyWhileAgentBrowses() {
        // AI driving the web (incl. hand-back check): locked.
        assertFalse(PullToReloadPolicy.enabled(BrowserOwnership.AgentDriving))
        assertFalse(PullToReloadPolicy.enabled(BrowserOwnership.CheckingChanges))
        // With AI tab while the AI rests, Take over, stopped: free.
        assertTrue(PullToReloadPolicy.enabled(BrowserOwnership.Paused))
        assertTrue(PullToReloadPolicy.enabled(BrowserOwnership.UserDriving))
        assertTrue(PullToReloadPolicy.enabled(BrowserOwnership.Stopped))
    }

    @Test
    fun pullToReloadNeedsTopStartAndArmedDistance() {
        val threshold = 100f
        assertTrue(
            PullToReloadPolicy.shouldReload(
                pullDyPx = 120f, pullDxPx = 10f, thresholdPx = threshold,
                startedAtTop = true, pageScrolledDuringPull = false,
                loading = false,
            ),
        )
        // Short pull, not at top, page scrolled, sideways, loading.
        for ((dy, dx, top, scrolled, loading) in listOf(
            listOf(60f, 0f, 1f, 0f, 0f),
            listOf(120f, 0f, 0f, 0f, 0f),
            listOf(120f, 0f, 1f, 1f, 0f),
            listOf(120f, 100f, 1f, 0f, 0f),
            listOf(120f, 0f, 1f, 0f, 1f),
        )) {
            assertFalse(
                PullToReloadPolicy.shouldReload(
                    pullDyPx = dy, pullDxPx = dx,
                    thresholdPx = threshold,
                    startedAtTop = top == 1f,
                    pageScrolledDuringPull = scrolled == 1f,
                    loading = loading == 1f,
                ),
            )
        }
    }
}
