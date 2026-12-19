package com.minimal.pissh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalUiStateTest {

    @Test
    fun `saveSuccessMessage is null by default`() {
        val state = TerminalUiState()
        assertNull(state.saveSuccessMessage)
    }

    @Test
    fun `saveSuccessMessage stores success confirmation text`() {
        val state = TerminalUiState(saveSuccessMessage = "Saved profile \"Home Pi\"")
        assertEquals("Saved profile \"Home Pi\"", state.saveSuccessMessage)
    }

    @Test
    fun `isEditorOpen is false by default so list view is default state`() {
        val state = TerminalUiState()
        assertFalse(state.isEditorOpen)
        assertFalse(state.isCreatingNewProfile)
        assertNull(state.editingProfile)
        assertNull(state.connectingProfileId)
    }

    @Test
    fun `activeProfile returns editingProfile when editing`() {
        val draft = HostProfile(id = 99, label = "Draft Server", host = "10.0.0.99")
        val saved = HostProfile(id = 1, label = "Saved Server", host = "10.0.0.1")
        val state = TerminalUiState(
            profiles = listOf(saved),
            selectedProfileIndex = 0,
            isEditorOpen = true,
            editingProfile = draft
        )
        assertEquals("Draft Server", state.activeProfile.label)
        assertEquals("10.0.0.99", state.activeProfile.host)
    }

    @Test
    fun `activeProfile returns selected profile from list when not editing`() {
        val profileA = HostProfile(id = 1, label = "Server A", host = "10.0.0.1")
        val profileB = HostProfile(id = 2, label = "Server B", host = "10.0.0.2")
        val state = TerminalUiState(
            profiles = listOf(profileA, profileB),
            selectedProfileIndex = 1,
            isEditorOpen = false,
            editingProfile = null
        )
        assertEquals("Server B", state.activeProfile.label)
        assertEquals("10.0.0.2", state.activeProfile.host)
    }

    @Test
    fun `reordering profiles updates the list order in state`() {
        val p1 = HostProfile(id = 1, label = "P1", host = "1.1.1.1")
        val p2 = HostProfile(id = 2, label = "P2", host = "2.2.2.2")
        val p3 = HostProfile(id = 3, label = "P3", host = "3.3.3.3")
        val state = TerminalUiState(profiles = listOf(p1, p2, p3))

        val reordered = state.profiles.toMutableList().apply {
            val item = removeAt(0)
            add(1, item)
        }
        val updatedState = state.copy(profiles = reordered)
        assertEquals(listOf(2, 1, 3), updatedState.profiles.map { it.id })
    }

    @Test
    fun `deleting a profile removes it from state profiles list`() {
        val p1 = HostProfile(id = 1, label = "P1", host = "1.1.1.1")
        val p2 = HostProfile(id = 2, label = "P2", host = "2.2.2.2")
        val state = TerminalUiState(profiles = listOf(p1, p2), selectedProfileIndex = 1)

        val updatedProfiles = state.profiles.filter { it.id != 1 }
        val updatedState = state.copy(
            profiles = updatedProfiles,
            selectedProfileIndex = 0
        )
        assertEquals(1, updatedState.profiles.size)
        assertEquals(2, updatedState.profiles.first().id)
    }

    @Test
    fun `new state and profile defaults match expected terminal and connection fields`() {
        val profile = HostProfile(id = 0, label = "Pi", host = "192.168.1.50")
        assertEquals("xterm-256color", profile.terminalType)

        val state = TerminalUiState()
        assertFalse(state.isLoadingProfiles)
        assertFalse(state.isTerminalOpen)
        assertFalse(state.altLatched)
        assertNull(state.disconnectBannerMessage)
        assertNull(state.pendingHostKeyPrompt)
        assertTrue(state.tabs.isEmpty())
        assertNull(state.activeTabId)
        assertNull(state.activeTab)
        assertEquals(0, state.connectedTabCount)
        assertFalse(state.skipDisconnectConfirm)
        assertFalse(state.appUpdate.isDialogOpen)
        assertEquals(UpdatePhase.IDLE, state.appUpdate.phase)
        assertEquals(DEFAULT_GITHUB_REPO, state.appUpdate.githubRepo)
        assertFalse(state.appUpdate.hasToken)
        assertTrue(state.appUpdate.autoCheckEnabled)
        assertEquals("", profile.startupCommand)
        assertNull(profile.keyId)
        assertTrue(profile.portForwards.isEmpty())
        assertTrue(state.snippets.isEmpty())
        assertTrue(state.storedKeys.isEmpty())
        assertTrue(state.knownHosts.isEmpty())
        assertFalse(state.sftp.isOpen)
        assertTrue(state.activePortForwards.isEmpty())
        assertNull(state.pendingKeyboardInteractivePrompt)
        assertTrue(state.osc52ClipboardEnabled)
        assertEquals(MouseTrackingMode.NONE, state.mouseTrackingMode)
        assertFalse(state.sgrMouseMode)
    }

    @Test
    fun `activeTab and connectedTabCount reflect multi-tab state`() {
        val profileA = HostProfile(id = 1, label = "Pi A", host = "10.0.0.1")
        val profileB = HostProfile(id = 2, label = "Pi B", host = "10.0.0.2")
        val tab1 = TerminalTabUi(id = 1, profile = profileA, title = "Pi A", connectionStatus = ConnectionStatus.CONNECTED)
        val tab2 = TerminalTabUi(id = 2, profile = profileB, title = "Pi B", connectionStatus = ConnectionStatus.DISCONNECTED)
        val tab3 = TerminalTabUi(id = 3, profile = profileA, title = "Pi A (2)", connectionStatus = ConnectionStatus.CONNECTED)

        val state = TerminalUiState(
            profiles = listOf(profileA, profileB),
            selectedProfileIndex = 0,
            isTerminalOpen = true,
            tabs = listOf(tab1, tab2, tab3),
            activeTabId = 2
        )

        assertEquals(tab2, state.activeTab)
        assertEquals(2, state.connectedTabCount)
        assertEquals("Pi B", state.activeProfile.label)
    }

    @Test
    fun `activeProfile prefers editingProfile over activeTab and falls back to selected profile when terminal closed`() {
        val profileA = HostProfile(id = 1, label = "Pi A", host = "10.0.0.1")
        val profileB = HostProfile(id = 2, label = "Pi B", host = "10.0.0.2")
        val draft = HostProfile(id = 99, label = "Draft", host = "10.0.0.99")
        val tab = TerminalTabUi(id = 10, profile = profileB, title = "Pi B", connectionStatus = ConnectionStatus.CONNECTED)

        val editingState = TerminalUiState(
            profiles = listOf(profileA, profileB),
            selectedProfileIndex = 0,
            isTerminalOpen = true,
            editingProfile = draft,
            tabs = listOf(tab),
            activeTabId = 10
        )
        assertEquals("Draft", editingState.activeProfile.label)

        val listState = TerminalUiState(
            profiles = listOf(profileA, profileB),
            selectedProfileIndex = 0,
            isTerminalOpen = false,
            tabs = listOf(tab),
            activeTabId = 10
        )
        assertEquals("Pi A", listState.activeProfile.label)
    }

    @Test
    fun `buildUniqueTabTitle appends suffixes reuses gaps and falls back when blank`() {
        assertEquals("Pi", buildUniqueTabTitle("Pi", emptyList()))
        assertEquals("Pi (2)", buildUniqueTabTitle("Pi", listOf("Pi")))
        assertEquals("Pi (3)", buildUniqueTabTitle("Pi", listOf("Pi", "Pi (2)")))
        assertEquals("Pi (2)", buildUniqueTabTitle("Pi", listOf("Pi", "Pi (3)")))
        assertEquals("Terminal", buildUniqueTabTitle("   ", emptyList()))
        assertEquals("Terminal (2)", buildUniqueTabTitle("", listOf("Terminal")))
    }

    @Test
    fun `nextActiveTabIdAfterClose selects expected neighbor or preserves inactive active tab`() {
        assertEquals(3, nextActiveTabIdAfterClose(listOf(1, 2, 3), closedTabId = 2, currentActiveTabId = 2))
        assertEquals(2, nextActiveTabIdAfterClose(listOf(1, 2, 3), closedTabId = 3, currentActiveTabId = 3))
        assertNull(nextActiveTabIdAfterClose(listOf(1), closedTabId = 1, currentActiveTabId = 1))
        assertEquals(1, nextActiveTabIdAfterClose(listOf(1, 2, 3), closedTabId = 3, currentActiveTabId = 1))
        assertEquals(3, nextActiveTabIdAfterClose(listOf(1, 2, 3), closedTabId = 1, currentActiveTabId = 3))
    }
}

