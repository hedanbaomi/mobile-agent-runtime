// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun ChatUiState.selectedSession(): ChatSessionUi? =
    selectedSessionId?.let { id ->
        sessions.firstOrNull { it.id == id } ?: archivedSessions.firstOrNull { it.id == id }
    }

internal fun ChatUiState.liveSelectedAgent(): ChatAgentOptionUi? =
    selectedAgentId?.let { id -> agents.firstOrNull { it.id == id } }

internal fun ChatUiState.selectedAgentLabel(): String? =
    selectedSession()?.agentName?.takeIf(String::isNotBlank)
        ?: liveSelectedAgent()?.label?.takeIf(String::isNotBlank)

/** Empty first-run shell keeps drawer "New" enabled to expand Quick Start; deleted-agent sessions disable it. */
internal fun ChatUiState.canStartNewFromDrawer(): Boolean =
    !streaming && !loading && (liveSelectedAgent() != null || (selectedSessionId == null && selectedAgentId == null))

internal fun ChatUiState.canCreateInCurrentContext(): Boolean =
    !streaming && !loading && liveSelectedAgent() != null

/** Preserve minimal test fixtures with no selectedAgentId while blocking known deleted-agent IDs. */
internal fun ChatUiState.canRecoverContextToNewSession(): Boolean =
    !streaming && !loading && (selectedAgentId == null || liveSelectedAgent() != null)

/** The host supplies a title when this row occupies the shell's only app bar. */
@Composable
fun ConversationTopBar(
    state: ChatUiState,
    actions: ChatActions,
    onOpenDrawer: () -> Unit,
    onOpenWorkspace: () -> Unit,
    showGlobalMenu: Boolean = true,
    modifier: Modifier = Modifier,
    shellTitle: String? = null,
    onOpenWorldBooks: (() -> Unit)? = null,
    onPhoneSettings: (() -> Unit)? = null,
    contextModelLabel: (@Composable () -> String)? = null,
    find: ConversationFindState? = null,
) {
    val zh = state.language.equals("zh-CN", true)
    val activeSession = state.sessions.firstOrNull { it.id == state.selectedSessionId }
    val liveAgent = state.liveSelectedAgent()
    val hasLiveAgent = liveAgent != null
    val agent = state.selectedAgentLabel()
    val workspace = state.workspaceAccess.localizedWorkspaceSummary(zh)
    val interactive = state.pendingTool == null
    var contextOpen by rememberSaveable(state.selectedSessionId, state.selectedAgentId, interactive) { mutableStateOf(false) }
    var overflowOpen by remember(state.selectedSessionId, interactive) { mutableStateOf(false) }
    val ready = !state.loading && !state.streaming && interactive
    val detail = stringResource(R.string.chat_context_label)
    val title = when {
        shellTitle == null -> "${agent ?: stringResource(R.string.chat_no_agent_selected)} · $workspace"
        else -> agent ?: shellTitle
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("conversation.topBar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showGlobalMenu) {
            IconButton(onClick = onOpenDrawer, enabled = interactive, modifier = Modifier.size(48.dp).testTag("conversation.drawer.open")) {
                Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.chat_open_menu))
            }
        }
        if (shellTitle != null && agent == null && state.selectedSessionId == null) {
            Text(shellTitle, Modifier.weight(1f).padding(start = 6.dp).semantics { heading() }.testTag("global.shell.title"),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Row(
            Modifier.weight(1f).heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = detail, enabled = interactive) { contextOpen = true }
                .padding(start = 6.dp, end = 4.dp).testTag("conversation.context"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() }
                        .then(if (shellTitle != null) Modifier.testTag("global.shell.title") else Modifier),
                )
                val secondary = if (shellTitle != null && state.workspaceAccess.threadWorkspaceState != ChatThreadWorkspaceState.UNBOUND_NO_AGENT_DEFAULT)
                    workspaceHeaderLabel(workspace) else state.workspaceAccess.systemAccessLabel.takeIf { shellTitle == null }.orEmpty()
                if (secondary.isNotBlank()) {
                    Text(secondary, style = MaterialTheme.typography.labelSmall,
                        color = LocalContentColor.current.copy(alpha = 0.74f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(painterResource(R.drawable.chat_chevron), null, Modifier.padding(start = 4.dp).size(16.dp))
        }
        if (state.selectedAgentId != null || state.selectedSessionId != null) {
            IconButton(onClick = actions.onNewSession, enabled = ready && hasLiveAgent,
                modifier = Modifier.size(48.dp).testTag("conversation.new")) {
                Icon(painterResource(R.drawable.chat_new), stringResource(R.string.ui_new_conversation_9878af0c))
            }
        }
        Box {
            IconButton(onClick = { overflowOpen = true }, enabled = interactive,
                modifier = Modifier.size(48.dp).testTag("conversation.more")) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.chat_more_options))
            }
            if (interactive) DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                if (find != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_find_title)) },
                    onClick = { overflowOpen = false; find.open = true },
                    enabled = !state.loading && state.selectedSessionId != null && !find.open,
                    modifier = Modifier.testTag("conversation.find.open"),
                )
                if (!state.selectedSessionArchived && activeSession != null && SessionAction.RENAME in state.sessionActions) DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_rename)) },
                    onClick = { overflowOpen = false; actions.onSessionAction(activeSession.id, SessionAction.RENAME) },
                    modifier = Modifier.testTag("conversation.rename"),
                )
                if (onPhoneSettings != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_phone_settings)) },
                    onClick = { overflowOpen = false; onPhoneSettings() },
                    modifier = Modifier.testTag("conversation.phoneSettings"),
                )
                if (onOpenWorldBooks != null && state.selectedSessionId != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_world_books)) },
                    onClick = { overflowOpen = false; onOpenWorldBooks() },
                    modifier = Modifier.testTag("conversation.worldBooks"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ui_inspect_request_dd0adbf1)) },
                    onClick = { overflowOpen = false; actions.onOpenRequestInspector() },
                    modifier = Modifier.testTag("conversation.requestInspector.open"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(if (state.textDegradation) R.string.chat_turn_off_text else R.string.chat_turn_on_text)) },
                    onClick = { overflowOpen = false; actions.onToggleDegradation(!state.textDegradation) },
                    enabled = ready,
                    modifier = Modifier.testTag("conversation.textMode"),
                )
            }
        }
    }
    if (interactive && contextOpen) {
        ConversationContextSheet(
            state = if (contextModelLabel != null) state.copy(modelLabel = contextModelLabel()) else state,
            onDismiss = { contextOpen = false },
            onOpenWorkspace = { contextOpen = false; onOpenWorkspace() },
            onOpenAgentSettings = { contextOpen = false; actions.onOpenAgentSettings(liveAgent?.id) },
            onNewSession = { contextOpen = false; actions.onNewSession() },
            onNewSessionAtDefault = { workspaceId ->
                contextOpen = false
                actions.onNewSessionForWorkspace(workspaceId)
            },
            onSwitchAgent = { id -> contextOpen = false; actions.onSelectAgent(id) },
        )
    }
}

/** Show the distinguishing folder on narrow phones. Details retain the full local display path. */
private fun workspaceHeaderLabel(summary: String): String {
    if (!summary.startsWith('/')) return summary
    return summary.trimEnd('/').substringAfterLast('/').ifBlank { summary }
}
