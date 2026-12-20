// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import androidx.compose.runtime.mutableStateOf
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShellDraftStateTest {
    private val shell = ShellDraftState(mutableStateOf(false), mutableStateOf(null), mutableStateOf(null),
        mutableStateOf(null), mutableStateOf(false), mutableStateOf(null))

    @Test fun aRestoredPendingRequestCannotOutliveAnExpiredDraft() {
        shell.register(AppRoutes.SETTINGS, true, {}, AppRoutes.SETTINGS)
        shell.requestChat(DrawerChatRequest.New, AppRoutes.SETTINGS) { error("premature navigation") }
        assertTrue(shell.unsavedDialog)
        shell.register(AppRoutes.SETTINGS, false, null, AppRoutes.SETTINGS)
        assertFalse(shell.unsavedDialog)
        shell.discard({ error("Expired navigation") }, { error("Expired chat") })
    }

    @Test fun startedSaveCannotBeDiscardedOrLeaveADeferredDrawerChange() {
        val saving = mutableStateOf(true)
        val routes = mutableListOf<String>()
        val opened = mutableListOf<DrawerChatRequest>()
        var discarded = 0
        shell.watchWrite(saving)
        shell.register(AppRoutes.AGENTS, true, { discarded++ }, AppRoutes.AGENTS)
        shell.requestRoute(AppRoutes.SETTINGS, AppRoutes.AGENTS, routes::add)
        shell.requestChat(DrawerChatRequest.New, AppRoutes.AGENTS, opened::add)
        shell.requestClose(AppRoutes.AGENTS)
        assertFalse(shell.unsavedDialog)
        assertNull(shell.pendingRoute)
        shell.discard(routes::add, opened::add)
        assertTrue(routes.isEmpty() && opened.isEmpty())
        assertEquals(0, discarded)
        saving.value = false
        shell.requestChat(DrawerChatRequest.Session("a"), AppRoutes.AGENTS, opened::add)
        assertTrue(shell.unsavedDialog)
        shell.keepEditing()
        shell.requestRoute(AppRoutes.SETTINGS, AppRoutes.AGENTS, routes::add)
        shell.discard(routes::add, opened::add)
        shell.discard(routes::add, opened::add)
        assertEquals(listOf(AppRoutes.SETTINGS), routes)
        assertTrue(opened.isEmpty())
        assertEquals(1, discarded)
    }

    @Test fun drawerChatRequestsRejectDeletedAgentIdsWhileKeepingEmptyShellQuickStart() {
        val liveAgent = runtime.mobileagent.feature.chat.ChatAgentOptionUi("live-1", "Travel")
        val emptyShell = runtime.mobileagent.feature.chat.ChatUiState()
        assertTrue(DrawerChatRequest.New.isEligible(emptyShell))
        assertFalse(DrawerChatRequest.Workspaces.isEligible(emptyShell))
        assertFalse(DrawerChatRequest.NewInWorkspace("w1").isEligible(emptyShell))

        val deletedSession = runtime.mobileagent.feature.chat.ChatUiState(
            agents = listOf(liveAgent),
            selectedSessionId = "s-old",
            selectedAgentId = "deleted-1",
        )
        assertTrue(DrawerChatRequest.Session("s-old").isEligible(deletedSession))
        assertFalse(DrawerChatRequest.New.isEligible(deletedSession))
        assertFalse(DrawerChatRequest.Workspaces.isEligible(deletedSession))
        assertFalse(DrawerChatRequest.NewInWorkspace("w1").isEligible(deletedSession))
        assertFalse(DrawerChatRequest.Agent("deleted-1").isEligible(deletedSession))
        assertFalse(DrawerChatRequest.NewForAgent("deleted-1").isEligible(deletedSession))
        assertFalse(DrawerChatRequest.AgentWorkspaces("deleted-1").isEligible(deletedSession))
        assertTrue(DrawerChatRequest.Agent("live-1").isEligible(deletedSession))
        assertTrue(DrawerChatRequest.NewForAgent("live-1").isEligible(deletedSession))
        assertTrue(DrawerChatRequest.AgentWorkspaces("live-1").isEligible(deletedSession))

        val liveSession = deletedSession.copy(selectedAgentId = "live-1")
        assertTrue(DrawerChatRequest.New.isEligible(liveSession))
        assertTrue(DrawerChatRequest.Workspaces.isEligible(liveSession))
        assertTrue(DrawerChatRequest.NewInWorkspace("w1").isEligible(liveSession))
    }

    @Test fun wiredPairingOverlayCancelRequiresBothOverlayAndActiveToken() {
        assertTrue(shouldCancelWiredPairingOnOverlay(coveredByOverlay = true, hasPendingToken = true))
        assertFalse(shouldCancelWiredPairingOnOverlay(coveredByOverlay = true, hasPendingToken = false))
        assertFalse(shouldCancelWiredPairingOnOverlay(coveredByOverlay = false, hasPendingToken = true))
        assertFalse(shouldCancelWiredPairingOnOverlay(coveredByOverlay = false, hasPendingToken = false))
    }

    @Test fun workspacePickerOverlayTitleTakesPrecedenceOverUnderlyingRouteDetail() {
        assertEquals(
            "选择工作区",
            resolveShellTitle(
                route = AppRoutes.SETTINGS,
                chinese = true,
                pickerOpen = true,
                shellDetailOpen = true,
                detailTitle = "权限与通道",
            ),
        )
        assertEquals(
            "Choose workspace",
            resolveShellTitle(
                route = AppRoutes.SETTINGS,
                chinese = false,
                pickerOpen = true,
                shellDetailOpen = true,
                detailTitle = "Channel",
            ),
        )
        assertEquals(
            "权限与通道",
            resolveShellTitle(
                route = AppRoutes.SETTINGS,
                chinese = true,
                pickerOpen = false,
                shellDetailOpen = true,
                detailTitle = "权限与通道",
            ),
        )
        assertEquals(
            "Settings",
            resolveShellTitle(
                route = AppRoutes.SETTINGS,
                chinese = false,
                pickerOpen = false,
                shellDetailOpen = false,
                detailTitle = "Channel",
            ),
        )
    }

    @Test fun openDrawerDestinationClosesWorkspacePickerEvenOnSameRouteUnlessBlocked() {
        val picker = ShellWorkspacePickerState(
            mutableStateOf(true), mutableStateOf("agent-1"), mutableStateOf("thread-1"), mutableStateOf("Travel"),
        )
        val routes = mutableListOf<String>()
        var phoneShortcutCleared = 0

        // Already on CHAT with WorkspacePicker open: tapping Chat closes overlay even when navigation is a no-op.
        openShellDrawerDestination(
            target = AppRoutes.CHAT,
            currentRoute = AppRoutes.CHAT,
            draftState = shell,
            pickerState = picker,
            hasPhoneShortcut = false,
            onClosePicker = picker::close,
            onClearPhoneShortcut = { phoneShortcutCleared++ },
            onNavigate = routes::add,
        )
        assertFalse(picker.isOpen)
        assertTrue(routes.isEmpty())

        // Already on SETTINGS with phone shortcut and WorkspacePicker open: closes overlay and clears shortcut.
        picker.open("agent-1", null, "Travel")
        openShellDrawerDestination(
            target = AppRoutes.SETTINGS,
            currentRoute = AppRoutes.SETTINGS,
            draftState = shell,
            pickerState = picker,
            hasPhoneShortcut = true,
            onClosePicker = picker::close,
            onClearPhoneShortcut = { phoneShortcutCleared++ },
            onNavigate = routes::add,
        )
        assertFalse(picker.isOpen)
        assertEquals(1, phoneShortcutCleared)
        assertTrue(routes.isEmpty())

        // Unknown route must not close WorkspacePicker or navigate.
        picker.open("agent-1", null, "Travel")
        openShellDrawerDestination(
            target = "unknown-route",
            currentRoute = AppRoutes.CHAT,
            draftState = shell,
            pickerState = picker,
            hasPhoneShortcut = false,
            onClosePicker = picker::close,
            onClearPhoneShortcut = { phoneShortcutCleared++ },
            onNavigate = routes::add,
        )
        assertTrue(picker.isOpen)
        assertTrue(routes.isEmpty())

        // Navigating to a different route closes WorkspacePicker and navigates.
        openShellDrawerDestination(
            target = AppRoutes.PROVIDERS,
            currentRoute = AppRoutes.CHAT,
            draftState = shell,
            pickerState = picker,
            hasPhoneShortcut = false,
            onClosePicker = picker::close,
            onClearPhoneShortcut = { phoneShortcutCleared++ },
            onNavigate = routes::add,
        )
        assertFalse(picker.isOpen)
        assertEquals(listOf(AppRoutes.PROVIDERS), routes)

        // Dirty editor blocks overlay dismissal and defers navigation to the unsaved-changes dialog.
        picker.open("agent-1", null, "Travel")
        shell.register(AppRoutes.SETTINGS, true, {}, AppRoutes.SETTINGS)
        openShellDrawerDestination(
            target = AppRoutes.AGENTS,
            currentRoute = AppRoutes.SETTINGS,
            draftState = shell,
            pickerState = picker,
            hasPhoneShortcut = false,
            onClosePicker = picker::close,
            onClearPhoneShortcut = { phoneShortcutCleared++ },
            onNavigate = routes::add,
        )
        assertTrue(picker.isOpen)
        assertTrue(shell.unsavedDialog)
        assertEquals(listOf(AppRoutes.PROVIDERS), routes)
    }

    @Test fun acceptingDrawerChatClosesWorkspacePickerOnlyWhenShowingChatRoute() {
        val picker = ShellWorkspacePickerState(
            mutableStateOf(true), mutableStateOf("agent-1"), mutableStateOf("thread-1"), mutableStateOf("Travel"),
        )
        var closeCalls = 0
        var chatRouteCalls = 0

        // Workspaces / AgentWorkspaces or ineligible deleted-agent requests return false and keep overlay untouched.
        finishDrawerChatAcceptance(
            showChatRoute = false,
            pickerState = picker,
            onClosePicker = { closeCalls++; picker.close() },
            onRequestChatRoute = { chatRouteCalls++ },
        )
        assertTrue(picker.isOpen)
        assertEquals(0, closeCalls)
        assertEquals(0, chatRouteCalls)

        // Selecting a chat/agent returns true: closes WorkspacePicker even when already on AppRoutes.CHAT.
        finishDrawerChatAcceptance(
            showChatRoute = true,
            pickerState = picker,
            onClosePicker = { closeCalls++; picker.close() },
            onRequestChatRoute = { chatRouteCalls++ },
        )
        assertFalse(picker.isOpen)
        assertEquals(1, closeCalls)
        assertEquals(1, chatRouteCalls)

        // Already closed: routes to Chat without redundant close calls.
        finishDrawerChatAcceptance(
            showChatRoute = true,
            pickerState = picker,
            onClosePicker = { closeCalls++; picker.close() },
            onRequestChatRoute = { chatRouteCalls++ },
        )
        assertEquals(1, closeCalls)
        assertEquals(2, chatRouteCalls)
    }

    @Test fun agentEditorDetailOpensOnlyForLiveMatchingAgentId() {
        assertTrue(shouldOpenAgentEditorDetail("agent-1", editorOpen = true, editorId = "agent-1"))
        assertFalse(shouldOpenAgentEditorDetail("deleted-1", editorOpen = false, editorId = null))
        assertFalse(shouldOpenAgentEditorDetail("deleted-1", editorOpen = true, editorId = "agent-other"))
        assertFalse(shouldOpenAgentEditorDetail(null, editorOpen = true, editorId = null))
        assertFalse(shouldOpenAgentEditorDetail("   ", editorOpen = true, editorId = "   "))
    }

    @Test fun providerDeleteCountsKeepsSameProviderPreviewAndNeverLeaksAcrossProviderSwitch() {
        assertEquals(2 to 0, providerDeleteCounts("p1", selectedModelCount = 2, preview = null))

        val p1Preview = runtime.mobileagent.domain.ProviderDeletePreview(
            providerId = "p1",
            modelCount = 2,
            snapshotCount = 4,
            secretRef = "secret:p1",
            secretStatus = runtime.mobileagent.domain.SecretStatus.ACTIVE,
            canDelete = false,
        )
        assertEquals(2 to 4, providerDeleteCounts("p1", selectedModelCount = 2, preview = p1Preview))
        // Switching to p2 before async deletePreview completes must not leak p1's counts or flicker p2's models to 0.
        assertEquals(1 to 0, providerDeleteCounts("p2", selectedModelCount = 1, preview = p1Preview))
        assertEquals(0 to 0, providerDeleteCounts(null, selectedModelCount = 0, preview = p1Preview))
    }
}
