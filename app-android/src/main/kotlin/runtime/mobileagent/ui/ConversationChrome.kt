// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import runtime.mobileagent.AppContainer
import runtime.mobileagent.R
import runtime.mobileagent.readChatContextModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import runtime.mobileagent.feature.chat.ChatActions
import runtime.mobileagent.feature.chat.ChatDetailsSheet
import runtime.mobileagent.feature.chat.ChatUiState
import runtime.mobileagent.feature.chat.ConversationTopBar
import runtime.mobileagent.feature.chat.ConversationFindState

/** Draft edits and partial tokens do not change the navigation chrome or trigger a history search. */
@Composable
internal fun rememberChatChrome(source: State<ChatUiState>): State<ChatUiState> = remember(source) {
    derivedStateOf(structuralEqualityPolicy()) {
        val state = source.value
        ChatUiState(
            sessions = state.sessions,
            archivedSessions = state.archivedSessions,
            selectedSessionId = state.selectedSessionId,
            selectedSessionArchived = state.selectedSessionArchived,
            sessionActions = state.sessionActions,
            hasMoreSessions = state.hasMoreSessions,
            agents = state.agents,
            selectedAgentId = state.selectedAgentId,
            workspaces = state.workspaces,
            selectedWorkspaceId = state.selectedWorkspaceId,
            workspaceAccess = state.workspaceAccess,
            currentAuthorityLabel = state.currentAuthorityLabel,
            modelLabel = state.modelLabel,
            loading = state.loading,
            streaming = state.streaming,
            textDegradation = state.textDegradation,
            pendingTool = state.pendingTool,
        )
    }
}

@Composable
internal fun ConversationChrome(
    container: AppContainer,
    state: ChatUiState,
    actions: ChatActions,
    chinese: Boolean,
    find: ConversationFindState,
    onRoute: (String) -> Unit,
) {
    var booksOpen by rememberSaveable(state.selectedSessionId, state.pendingTool == null) { mutableStateOf(false) }
    ConversationTopBar(
        state = state,
        actions = actions,
        onOpenDrawer = {},
        onOpenWorkspace = actions.onOpenWorkspacePicker,
        showGlobalMenu = false,
        shellTitle = appShellTitle(AppRoutes.CHAT, chinese),
        find = find,
        onOpenWorldBooks = { booksOpen = true },
        onPhoneSettings = { onRoute(AppRoutes.SETTINGS) },
        contextModelLabel = { modelForCurrentContext(container, state) },
    )
    // Loading every book and the full previous receipt on every message was unnecessary.
    if (booksOpen && state.selectedSessionId != null && state.pendingTool == null) {
        ChatDetailsSheet(onDismissRequest = { booksOpen = false }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("conversation.worldBooks.sheet")) {
                Text(stringResource(R.string.chat_world_books_title), style = MaterialTheme.typography.titleLarge)
                WorldBookChatBar(container, state.selectedSessionId, state.streaming, chinese) {
                    booksOpen = false
                    onRoute(AppRoutes.WORLD_BOOKS)
                }
            }
        }
    }
}

/** A switched or dismissed sheet cannot display a late label from a different chat. */
@Composable
private fun modelForCurrentContext(container: AppContainer, state: ChatUiState): String {
    val sessionId = state.selectedSessionId
    val agentId = state.selectedAgentId
    if (sessionId == null && agentId == null) return ""
    val loading = stringResource(R.string.chat_model_reading)
    if (state.loading) return loading
    val unavailable = stringResource(R.string.chat_model_unavailable)
    return key(container, sessionId, agentId, state.language) {
        val label by produceState(loading) {
            value = try {
                withContext(Dispatchers.IO) { container.readChatContextModel(sessionId, agentId) } ?: unavailable
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A damaged or removed snapshot must never borrow the live model label.
                unavailable
            }
        }
        label
    }
}
