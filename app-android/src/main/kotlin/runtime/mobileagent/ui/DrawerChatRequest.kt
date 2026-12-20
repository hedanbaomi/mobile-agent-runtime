// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import androidx.compose.runtime.saveable.Saver
import runtime.mobileagent.ChatViewModel
import runtime.mobileagent.ShellViewModel

/** Store only the requested destination until the user has decided about the current draft. */
internal sealed interface DrawerChatRequest {
    data object New : DrawerChatRequest
    data object Workspaces : DrawerChatRequest
    data class Session(val id: String) : DrawerChatRequest
    data class Agent(val id: String) : DrawerChatRequest
    data class NewForAgent(val id: String) : DrawerChatRequest
    data class NewInWorkspace(val id: String) : DrawerChatRequest
    data class AgentWorkspaces(val id: String) : DrawerChatRequest

    /** Reject deleted/missing agent IDs before mutating chat or workspace-picker state. */
    fun isEligible(state: runtime.mobileagent.feature.chat.ChatUiState): Boolean = when (this) {
        is Session -> true
        is Agent -> state.agents.any { it.id == id }
        is NewForAgent -> state.agents.any { it.id == id }
        New -> (state.selectedAgentId == null && state.selectedSessionId == null) ||
            state.agents.any { it.id == state.selectedAgentId }
        is NewInWorkspace, Workspaces -> state.agents.any { it.id == state.selectedAgentId }
        is AgentWorkspaces -> state.agents.any { it.id == id }
    }

    /** Returns true when the chat route should become visible. The picker is a shell overlay. */
    fun open(
        chat: ChatViewModel,
        shell: ShellViewModel,
        chinese: Boolean,
        showPicker: (String?, String?, String) -> Unit,
    ): Boolean {
        val state = chat.state.value
        if (!isEligible(state)) return false
        when (this) {
            is Session -> if (state.selectedSessionId != id) chat.selectSession(id)
            is Agent -> chat.selectAgent(id)
            New -> if (state.selectedAgentId == null && state.selectedSessionId == null) {
                shell.setQuickStartCollapsed(false)
            } else chat.newSessionAsync()
            is NewForAgent -> {
                chat.selectAgent(id)
                chat.newSessionAsync()
            }
            is NewInWorkspace -> chat.newSessionAsync(id, useAgentDefault = false)
            Workspaces, is AgentWorkspaces -> {
                val agent = if (this is AgentWorkspaces) id else state.selectedAgentId
                val liveAgent = state.agents.firstOrNull { it.id == agent } ?: return false
                showPicker(liveAgent.id, state.selectedSessionId.takeIf { this == Workspaces }, liveAgent.label)
                return false
            }
        }
        return true
    }
}

// Neither user-entered text nor an Activity callback belongs in the saved navigation state.
internal val drawerChatRequestSaver = Saver<DrawerChatRequest?, List<String>>(
    save = { target ->
        when (target) {
            null -> null
            DrawerChatRequest.New -> listOf("new")
            DrawerChatRequest.Workspaces -> listOf("workspaces")
            is DrawerChatRequest.Agent -> listOf("agent", target.id)
            is DrawerChatRequest.Session -> listOf("session", target.id)
            is DrawerChatRequest.NewForAgent -> listOf("newForAgent", target.id)
            is DrawerChatRequest.NewInWorkspace -> listOf("newInWorkspace", target.id)
            is DrawerChatRequest.AgentWorkspaces -> listOf("agentWorkspaces", target.id)
        }
    },
    restore = { values ->
        val id = values.getOrNull(1)?.takeIf { it.isNotBlank() }
        when (values.firstOrNull()) {
            "new" -> DrawerChatRequest.New
            "workspaces" -> DrawerChatRequest.Workspaces
            "agent" -> id?.let { DrawerChatRequest.Agent(it) }
            "session" -> id?.let { DrawerChatRequest.Session(it) }
            "newForAgent" -> id?.let { DrawerChatRequest.NewForAgent(it) }
            "newInWorkspace" -> id?.let { DrawerChatRequest.NewInWorkspace(it) }
            "agentWorkspaces" -> id?.let { DrawerChatRequest.AgentWorkspaces(it) }
            else -> null
        }
    },
)
